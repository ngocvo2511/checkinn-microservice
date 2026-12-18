package com.example.aiagent.model;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * v4 chat-runtime accounting (demo on free-tier keys, operator swaps keys): requests per day, per API-key fingerprint and
 * model, with the day of Google's quota (America/Los_Angeles midnight).
 * <ul>
 *   <li>Every request admitted to the wire counts, also when it later fails or times out (never refunded).</li>
 *   <li>A failure affects only its turn (the orchestrator answers from the regex grammar); there is no process cap and no
 *       one-hour window. A quota answer from Google (429 / QUOTA_EXCEEDED) marks the day exhausted for this key and model,
 *       even below the configured limit (the key may be used elsewhere).</li>
 *   <li>Limit {@code AGENT_GEMINI_RPD_LIMIT}: WARN once per key/model/day at the warn ratio, ERROR once at the limit, then
 *       no more calls until the next Pacific day. Unset: WARN once that no limit is known, still counted; the per-process
 *       exposure ceiling then stays as before.</li>
 *   <li>Persisted under {@code .local/} (git-ignored): only day, count and flags per {@code <fingerprint>-<model>} file;
 *       never the key or any user text. The fingerprint is the first 8 hex digits of SHA-256(key).</li>
 *   <li>Concurrency: at most {@code maxConcurrent} requests in flight and at most 11 per rolling minute (the journal's
 *       full-cap token bound); beyond either, the call is refused and that turn falls back.</li>
 * </ul>
 * Swapping keys = set the new key and restart the service: the new fingerprint counts from 0, an earlier key continues.
 */
final class GeminiDailyQuota implements GeminiRuntimeAccounting {
    static final ZoneId QUOTA_ZONE = ZoneId.of("America/Los_Angeles");
    static final int PER_MINUTE = 11;
    private static final Logger LOG = LoggerFactory.getLogger(GeminiDailyQuota.class);
    /** Current state for operators (log only; no endpoint). */
    record Status(String fingerprint, String model, LocalDate pacificDay, int used, int limit, boolean exhausted) {
        int percent() { return limit <= 0 ? -1 : (int) Math.floor(100.0 * used / limit); }
        @Override public String toString() {
            return "Gemini RPD (key " + fingerprint + ", " + model + ", ngày Pacific " + pacificDay + "): " + used + "/"
                    + (limit <= 0 ? "?" : limit + " (" + percent() + "%)") + (exhausted ? " — đã hết quota ngày" : "");
        }
    }
    private final Path file;
    private final String fingerprint, model;
    private final int limit;
    private final double warnRatio;
    private final Integer processCeiling;
    private final Clock clock;
    private final BiConsumer<String, String> log;
    private final Semaphore inFlight;
    private final ThreadLocal<Boolean> held = new ThreadLocal<>();
    private final Deque<Instant> recent = new ArrayDeque<>();
    private LocalDate day;
    private int used, processRequests;
    private boolean exhausted, warned, errored, persistWarned;

    /**
     * @param processCeiling per-process request ceiling from the exposure bound, or null (no process cap) when a limit is set
     * @param log level ("WARN"/"ERROR"/"INFO") and message; production logs through SLF4J
     */
    GeminiDailyQuota(Path directory, String fingerprint, String model, int limit, double warnRatio, int maxConcurrent,
                     Integer processCeiling, Clock clock, BiConsumer<String, String> log) {
        if (fingerprint == null || !fingerprint.matches("[0-9a-f]{8}") || model == null || !model.matches("[A-Za-z0-9.-]{1,100}")
                || limit < 0 || !(warnRatio > 0 && warnRatio <= 1) || maxConcurrent < 1 || processCeiling != null && processCeiling < 0)
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
        this.fingerprint = fingerprint; this.model = model; this.limit = limit; this.warnRatio = warnRatio;
        this.processCeiling = processCeiling; this.clock = clock; this.log = log;
        this.inFlight = new Semaphore(maxConcurrent);
        this.file = directory(directory).resolve(fingerprint + "-" + model + ".state");
        // v5: the absolute counter directory, so an operator sees whether IntelliJ and the terminal share one counter
        // (a relative AGENT_GEMINI_RPD_DIR resolves against the working directory). Never the key.
        log.accept("INFO", "Thư mục đếm Gemini RPD: " + file.getParent());
        load();
        if (limit == 0) log.accept("WARN", "Chưa đặt AGENT_GEMINI_RPD_LIMIT: không biết giới hạn request/ngày của " + model
                + " (key " + fingerprint + "); vẫn đếm, không cảnh báo theo ngưỡng. Lấy con số từ AI Studio rồi đặt biến này.");
        log.accept("INFO", status().toString());
    }
    static GeminiDailyQuota production(Path directory, String apiKey, String model, int limit, double warnRatio, int maxConcurrent, Integer processCeiling) {
        return new GeminiDailyQuota(directory, fingerprint(apiKey), model, limit, warnRatio, maxConcurrent, processCeiling, Clock.systemUTC(),
                (level, message) -> {
                    switch (level) { case "ERROR" -> LOG.error(message); case "WARN" -> LOG.warn(message); default -> LOG.info(message); }
                });
    }
    /** First 8 hex digits of SHA-256(key); never the key itself. */
    static String fingerprint(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) throw new ProviderException(ProviderException.Category.CONFIGURATION);
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(apiKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 4);
        } catch (Exception failure) { throw new ProviderException(ProviderException.Category.CONFIGURATION); }
    }
    /** Same rule as the runtime journal: a directory below {@code .local/}, no symbolic link on the way. */
    private static Path directory(Path configured) {
        try {
            Path target = configured.toAbsolutePath().normalize();
            if (!target.startsWith(Path.of(".local").toAbsolutePath().normalize())) throw new IllegalArgumentException();
            Files.createDirectories(target);
            for (Path part = target; part != null; part = part.getParent())
                if (Files.isSymbolicLink(part)) throw new IllegalArgumentException();
            return target;
        } catch (Exception invalid) { throw new ProviderException(ProviderException.Category.CONFIGURATION); }
    }

    synchronized Status status() { roll(); return new Status(fingerprint, model, day, used, limit, exhausted); }

    /** Counts requests only (per Pacific day, per minute, in flight); the token bound does not change this accounting. */
    @Override public void reserve(LlmProviderAdapter.CallControl control, long tokenBound) {
        control.check();
        synchronized (this) {
            roll();
            if (exhausted) throw denied();
            if (limit > 0 && used >= limit) { exhaust(null); throw denied(); }
            if (processCeiling != null && processRequests >= processCeiling) throw denied();
            Instant now = clock.instant();
            while (!recent.isEmpty() && !recent.peekFirst().isAfter(now.minusSeconds(60))) recent.removeFirst();
            if (recent.size() >= PER_MINUTE) throw denied();
            if (!inFlight.tryAcquire()) throw denied();
            held.set(Boolean.TRUE);
            used++; processRequests++; recent.addLast(now);
            if (limit > 0 && !warned && used >= Math.ceil(limit * warnRatio) && used < limit) {
                warned = true;
                log.accept("WARN", "Gemini RPD " + (int) Math.floor(100.0 * used / limit) + "% (key " + fingerprint + ", " + model + "): "
                        + used + "/" + limit + " — sắp hết quota ngày, chuẩn bị đổi key");
            }
            if (limit > 0 && used >= limit) exhaust(null); else persist();
        }
    }
    /** Marks the day exhausted for this key and model; ERROR once per key/model/day. Caller holds the lock. */
    private void exhaust(String quotaAnswer) {
        exhausted = true;
        if (!errored) {
            errored = true;
            log.accept("ERROR", (quotaAnswer == null ? "Gemini RPD 100% (key " + fingerprint + ", " + model + "): " + used + "/" + limit
                    : "Gemini trả " + quotaAnswer + " (key " + fingerprint + ", " + model + ") ở " + used + "/" + (limit <= 0 ? "?" : limit))
                    + " — hết quota ngày Pacific " + day + "; ngừng gọi Gemini cho key/model này tới hết ngày, mọi lượt dùng regex. "
                    + "Đổi GEMINI_API_KEY rồi khởi động lại service.");
        }
        persist();
    }
    @Override public void complete(int input, int output, int total) { }
    @Override public void response(String raw) { }
    @Override public Duration remaining() { return Duration.ofHours(1); } // no aggregate window; the 10 s model timeout applies
    @Override public void failed(ProviderException.Category category) {
        if (category != ProviderException.Category.QUOTA_EXCEEDED) return; // timeout, provider error, malformed: this turn only
        synchronized (this) { roll(); exhaust("429/QUOTA_EXCEEDED"); }
    }
    @Override public void release() {
        if (held.get() != null) { held.remove(); inFlight.release(); }
    }
    @Override public void close() { }

    private void roll() {
        LocalDate today = LocalDate.now(clock.withZone(QUOTA_ZONE));
        if (today.equals(day)) return;
        day = today; used = 0; exhausted = false; warned = false; errored = false;
    }
    private void load() {
        roll();
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
            var values = new HashMap<String, String>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq > 0) values.put(line.substring(0, eq), line.substring(eq + 1));
            }
            if (!day.toString().equals(values.get("day"))) return; // another Pacific day: counting starts again at 0
            int stored = Integer.parseInt(values.get("used"));
            if (stored < 0) throw new IllegalArgumentException();
            used = stored;
            exhausted = Boolean.parseBoolean(values.get("exhausted"));
            warned = Boolean.parseBoolean(values.get("warned"));
            errored = Boolean.parseBoolean(values.get("errored"));
        } catch (Exception unreadable) {
            log.accept("WARN", "Không đọc được bộ đếm Gemini RPD (key " + fingerprint + ", " + model + "); đếm lại từ 0 cho ngày " + day);
        }
    }
    private void persist() {
        String content = "day=" + day + "\nused=" + used + "\nexhausted=" + exhausted + "\nwarned=" + warned + "\nerrored=" + errored + "\n";
        try {
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception failure) {
            if (!persistWarned) { persistWarned = true; log.accept("WARN", "Không ghi được bộ đếm Gemini RPD (key " + fingerprint + ", " + model + "); vẫn đếm trong bộ nhớ"); }
        }
    }
    private static ProviderException denied() { return new ProviderException(ProviderException.Category.BUDGET_EXCEEDED); }
}
