package com.example.aiagent.model;

import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Durable one-batch accounting. Resume requires complete known usage; counters/deadline never reset. */
final class GeminiRuntimeBudget implements GeminiRuntimeAccounting {
    private final FileChannel file;
    private final FileLock lock;
    private final Deque<Instant> recent = new ArrayDeque<>();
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
            if (fresh) append("OPEN|" + maximum + "|16384|1024|3600\n");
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
        if (!raw.endsWith("\n") || !lines[0].equals("OPEN|" + maximum + "|16384|1024|3600")) throw denied();
        boolean pending = false;
        for (int i = 1; i < lines.length; i++) {
            String[] fields = lines[i].split("\\|", -1);
            switch (fields[0]) {
                case "RESERVED" -> {
                    if (pending || fields.length != 4 || Integer.parseInt(fields[1]) != attempts + 1 || !fields[3].equals("17408")) throw denied();
                    Instant at = Instant.parse(fields[2]);
                    if (last != null && at.isBefore(last.plusSeconds(5))) throw denied();
                    if (first == null) first = at;
                    last = at; recent.addLast(at); attempts++; pending = true;
                }
                case "USAGE" -> {
                    if (!pending || fields.length != 5 || Integer.parseInt(fields[1]) != attempts) throw denied();
                    int input = Integer.parseInt(fields[2]), output = Integer.parseInt(fields[3]), total = Integer.parseInt(fields[4]);
                    if (input < 0 || input > 16384 || output < 0 || output > 1024 || total < input + output || total > 17408) throw denied();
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
    @Override public void reserve(LlmProviderAdapter.CallControl control) {
        while (true) {
            control.check();
            synchronized (this) {
                Instant now = clock.instant();
                if (stopped || active || attempts >= maximum || first != null
                        && (!now.isBefore(first.plusSeconds(3600)) || System.nanoTime() - firstNanos >= Duration.ofHours(1).toNanos())) throw denied();
                while (!recent.isEmpty() && !recent.peekFirst().isAfter(now.minusSeconds(60))) recent.removeFirst();
                // Each call reserves the full token caps. 11 * 17408 = 191488 < 200000.
                if ((last == null || !now.isBefore(last.plusSeconds(5))) && recent.size() < 11) {
                    if (first == null) { first = now; firstNanos = System.nanoTime(); }
                    attempts++; active = true; last = now; recent.addLast(now);
                    append("RESERVED|" + attempts + "|" + now + "|17408\n");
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
