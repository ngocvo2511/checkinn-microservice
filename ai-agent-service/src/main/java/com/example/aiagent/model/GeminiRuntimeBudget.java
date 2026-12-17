package com.example.aiagent.model;

import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/**
 * Durable one-batch accounting. Resume requires complete known usage; counters/deadline never reset.
 * <p>Journal v2 (phase 10 v4-r4, decision 2026-12-18): each RESERVED line carries the request's own provable token bound
 * (wire bytes + 1024 framing + max output tokens, at most {@link #MAX_RESERVATION}) instead of the full caps (17408), and
 * the reserved bounds of the last 60 s never exceed {@link #TOKENS_PER_MINUTE}. A v1 journal (header {@code OPEN|n|16384|...})
 * is never resumed under v2 rules: it is refused, not reinterpreted.
 */
final class GeminiRuntimeBudget implements GeminiRuntimeAccounting {
    static final int INPUT_CAP = GeminiProperties.RUNTIME_INPUT_TOKENS, OUTPUT_CAP = 1024;
    static final long MAX_RESERVATION = INPUT_CAP + OUTPUT_CAP, TOKENS_PER_MINUTE = 200_000;
    private record Reservation(Instant at, long tokens) {}
    private final FileChannel file;
    private final FileLock lock;
    private final Deque<Reservation> recent = new ArrayDeque<>();
    private Instant first, last;
    private long firstNanos;
    private int attempts;
    private final int maximum;
    private final Clock clock;
    private final Path diagnostics;
    private boolean active, stopped;
    GeminiRuntimeBudget(String path) { this(path, 60); }
    GeminiRuntimeBudget(String path, int maximum) { this(path, maximum, Clock.systemUTC()); }
    GeminiRuntimeBudget(String path, int maximum, Clock clock) { this(path, maximum, clock, false); }
    GeminiRuntimeBudget(String path, int maximum, Clock clock, boolean syntheticDiagnostics) {
        this.maximum = maximum;
        this.clock = clock;
        FileChannel opened = null;
        try {
            Path target = Path.of(path).toAbsolutePath().normalize();
            diagnostics = syntheticDiagnostics ? target : null;
            if (maximum < 1 || maximum > 60 || path.isBlank() || !target.startsWith(Path.of(".local").toAbsolutePath().normalize())
                    || !Files.isDirectory(target.getParent())) throw new IllegalArgumentException();
            for (Path part = target.getParent(); part != null; part = part.getParent())
                if (Files.isSymbolicLink(part)) throw new IllegalArgumentException();
            boolean fresh;
            try { opened = FileChannel.open(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE); fresh = true; }
            catch (FileAlreadyExistsException existing) {
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException();
                opened = FileChannel.open(target, StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS); fresh = false;
            }
            lock = opened.tryLock(); if (lock == null) throw new IllegalArgumentException();
            file = opened;
            if (fresh) append(header() + "\n");
            else { restore(); append("RESUMED|" + attempts + "\n"); }
        } catch (Exception failure) {
            try { if (opened != null) opened.close(); } catch (Exception ignored) { }
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
        }
    }
    private void restore() throws Exception {
        if (file.size() < 1 || file.size() > 65536) throw denied();
        var bytes = ByteBuffer.allocate((int) file.size()); file.position(0);
        while (bytes.hasRemaining()) if (file.read(bytes) < 0) throw denied();
        String raw = new String(bytes.array(), StandardCharsets.UTF_8);
        String[] lines = raw.split("\n");
        if (!raw.endsWith("\n") || !lines[0].equals(header())) throw denied();
        boolean pending = false;
        long reservedTokens = 0;
        for (int i = 1; i < lines.length; i++) {
            String[] fields = lines[i].split("\\|", -1);
            switch (fields[0]) {
                case "RESERVED" -> {
                    if (pending || fields.length != 4 || Integer.parseInt(fields[1]) != attempts + 1) throw denied();
                    Instant at = Instant.parse(fields[2]);
                    reservedTokens = Long.parseLong(fields[3]);
                    if (reservedTokens < 1 || reservedTokens > MAX_RESERVATION) throw denied();
                    if (last != null && at.isBefore(last.plusSeconds(5))) throw denied();
                    while (!recent.isEmpty() && !recent.peekFirst().at().isAfter(at.minusSeconds(60))) recent.removeFirst();
                    if (window() + reservedTokens > TOKENS_PER_MINUTE) throw denied();
                    if (first == null) first = at;
                    last = at; recent.addLast(new Reservation(at, reservedTokens)); attempts++; pending = true;
                }
                case "USAGE" -> {
                    if (!pending || fields.length != 5 || Integer.parseInt(fields[1]) != attempts) throw denied();
                    int input = Integer.parseInt(fields[2]), output = Integer.parseInt(fields[3]), total = Integer.parseInt(fields[4]);
                    if (input < 0 || input > INPUT_CAP || input > reservedTokens || output < 0 || output > OUTPUT_CAP
                            || total < input + output || total > MAX_RESERVATION) throw denied();
                    pending = false;
                }
                case "CLOSED" -> {
                    if (pending || fields.length != 3 || Integer.parseInt(fields[1]) != attempts || !fields[2].equals("TERMINATED")) throw denied();
                }
                case "RESUMED" -> { if (pending || fields.length != 2 || Integer.parseInt(fields[1]) != attempts) throw denied(); }
                default -> throw denied(); // STOP, unknown in-flight, corruption and partial writes are terminal.
            }
        }
        if (pending || attempts < 1 || attempts >= maximum || first == null || clock.instant().isBefore(last)
                || !clock.instant().isBefore(first.plusSeconds(3600))) throw denied();
        firstNanos = System.nanoTime() - Duration.between(first, clock.instant()).toNanos();
        file.position(file.size());
    }
    private String header() { return "OPEN2|" + maximum + "|" + INPUT_CAP + "|" + OUTPUT_CAP + "|3600|" + TOKENS_PER_MINUTE; }
    private long window() { long sum = 0; for (var r : recent) sum += r.tokens(); return sum; }
    @Override public void reserve(LlmProviderAdapter.CallControl control, long tokenBound) {
        if (tokenBound < 1 || tokenBound > MAX_RESERVATION) throw denied();
        while (true) {
            control.check();
            synchronized (this) {
                Instant now = clock.instant();
                if (stopped || active || attempts >= maximum || first != null
                        && (!now.isBefore(first.plusSeconds(3600)) || System.nanoTime() - firstNanos >= Duration.ofHours(1).toNanos())) throw denied();
                while (!recent.isEmpty() && !recent.peekFirst().at().isAfter(now.minusSeconds(60))) recent.removeFirst();
                // v2: each call reserves its own bound; the bounds of the last minute stay within 200000 (never refunded).
                if ((last == null || !now.isBefore(last.plusSeconds(5))) && window() + tokenBound <= TOKENS_PER_MINUTE) {
                    if (first == null) { first = now; firstNanos = System.nanoTime(); }
                    attempts++; active = true; last = now; recent.addLast(new Reservation(now, tokenBound));
                    append("RESERVED|" + attempts + "|" + now + "|" + tokenBound + "\n");
                    return;
                }
            }
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new ProviderException(ProviderException.Category.CANCELLED); }
        }
    }
    @Override public synchronized void complete(int input, int output, int total) {
        append("USAGE|" + attempts + "|" + input + "|" + output + "|" + total + "\n"); active = false;
    }
    @Override public synchronized void response(String raw) {
        if (diagnostics == null) return;
        if (!active || raw == null || raw.getBytes(StandardCharsets.UTF_8).length > GeminiHttpTransport.MAX_RESPONSE_BYTES) throw denied();
        Path target = diagnostics.resolveSibling(diagnostics.getFileName() + ".response-" + attempts + ".json");
        try (var output = FileChannel.open(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var bytes = StandardCharsets.UTF_8.encode(raw);
            while (bytes.hasRemaining()) output.write(bytes);
            output.force(true);
        } catch (Exception failure) { stopped = true; throw denied(); }
    }
    @Override public synchronized Duration remaining() {
        if (stopped || first == null) throw denied();
        long nanos = Math.min(Duration.between(clock.instant(), first.plusSeconds(3600)).toNanos(),
                Duration.ofHours(1).toNanos() - (System.nanoTime() - firstNanos));
        if (nanos <= 0) throw denied();
        return Duration.ofNanos(nanos);
    }
    /** Batch semantics: any unaccounted or error outcome closes this journal, no retry. */
    @Override public void failed(ProviderException.Category category) { stop(); }
    synchronized void stop() { if (!stopped) { stopped = true; append("STOP|" + attempts + "\n"); } }
    /**
     * Phase 10 PR A: a FileChannel closes itself when written on an interrupted thread (ClosedByInterruptException). The turn
     * deadline interrupts the model thread, which then records STOP here, so the flag is cleared for the write and restored
     * afterwards; the journal still fails closed on any real write error.
     */
    private void append(String line) {
        boolean interrupted = Thread.interrupted();
        try {
            ByteBuffer bytes = StandardCharsets.UTF_8.encode(line);
            while (bytes.hasRemaining()) file.write(bytes);
            file.force(true);
        } catch (Exception failure) { stopped = true; throw denied(); }
        finally { if (interrupted) Thread.currentThread().interrupt(); }
    }
    private static ProviderException denied() { return new ProviderException(ProviderException.Category.BUDGET_EXCEEDED); }
    @Override public synchronized void close() {
        try { append("CLOSED|" + attempts + "|" + (active ? "UNKNOWN_IN_FLIGHT" : "TERMINATED") + "\n"); }
        finally { try { lock.release(); file.close(); } catch (Exception ignored) { } }
    }
}
