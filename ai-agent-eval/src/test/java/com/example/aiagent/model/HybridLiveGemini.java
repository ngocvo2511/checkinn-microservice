package com.example.aiagent.model;

import com.example.aiagent.config.AgentProperties;
import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.function.*;

/**
 * Test-source bridge for the opt-in HYBRID live-evaluation harness ({@code orchestration.HybridLiveEvaluation}). It only
 * reuses package-private production pieces: the runtime adapter gates and durable journal, the single-attempt transport
 * and the rolling-window {@link GeminiLocalEvaluation.Limiter}. Nothing here is reachable from the service runtime.
 */
public final class HybridLiveGemini {
    private HybridLiveGemini() {}
    public static final Set<String> MODELS = GeminiLlmProviderAdapter.EVALUATION_MODELS;
    public static final String KEY_VARIABLE = "GEMINI_API_KEY";

    /** Last provider failure, without any body, header or URL: category, HTTP status, server retry hint and quota id. */
    public record Failure(ProviderException.Category category, int httpStatus, Long retryDelaySeconds, String quotaId) {
        public boolean retryable() {
            return category == ProviderException.Category.QUOTA_EXCEEDED || httpStatus == 429
                    || category == ProviderException.Category.UNAVAILABLE && httpStatus >= 500 && httpStatus <= 599;
        }
        public boolean quota() { return category == ProviderException.Category.QUOTA_EXCEEDED || httpStatus == 429; }
        /** Per-day quota ids end with PerDay... (e.g. GenerateRequestsPerDayPerProjectPerModel-FreeTier). */
        public boolean daily() { return quotaId != null && quotaId.contains("PerDay"); }
    }
    /** One model port: a provider plus the last failure detail and a key-leak probe. */
    public interface LiveModel extends LlmProviderAdapter, AutoCloseable {
        Failure lastFailure();
        boolean leaks(String text);
        @Override void close();
    }

    /** {@code AGENT_GEMINI_*} guards read the same way application.yml binds them; any malformed value fails closed. */
    public static GeminiProperties properties(Function<String, String> env) {
        try {
            return new GeminiProperties(bool(env, "AGENT_GEMINI_LIVE_ENABLED"), bool(env, "AGENT_GEMINI_SYNTHETIC_ONLY"),
                    text(env, "AGENT_GEMINI_REVIEWED_MODEL_ID"), verification(env, "AGENT_GEMINI_MODEL_VERIFICATION"),
                    verification(env, "AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION"), verification(env, "AGENT_GEMINI_DATA_TERMS_VERIFICATION"),
                    verification(env, "AGENT_GEMINI_QUOTA_BILLING_VERIFICATION"), verification(env, "AGENT_GEMINI_TRANSPORT_ACCEPTANCE"),
                    integer(env, "AGENT_GEMINI_MAX_INPUT_TOKENS"), integer(env, "AGENT_GEMINI_MAX_OUTPUT_TOKENS"),
                    integer(env, "AGENT_GEMINI_MAX_RUN_REQUESTS"), integer(env, "AGENT_GEMINI_MAX_PROCESS_REQUESTS"),
                    integer(env, "AGENT_GEMINI_MAX_CONCURRENT_REQUESTS"), decimal(env, "AGENT_GEMINI_MAX_EXPOSURE_USD"),
                    decimal(env, "AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND"), decimal(env, "AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND"));
        } catch (RuntimeException invalid) { throw new ProviderException(ProviderException.Category.CONFIGURATION); }
    }
    private static String text(Function<String, String> env, String name) { var v = env.apply(name); return v == null ? "" : v.strip(); }
    private static boolean bool(Function<String, String> env, String name) {
        String v = text(env, name); if (v.isEmpty() || v.equalsIgnoreCase("false")) return false;
        if (v.equalsIgnoreCase("true")) return true; throw new IllegalArgumentException();
    }
    private static GeminiProperties.Verification verification(Function<String, String> env, String name) {
        String v = text(env, name); return v.isEmpty() ? GeminiProperties.Verification.NOT_VERIFIED : GeminiProperties.Verification.valueOf(v);
    }
    private static int integer(Function<String, String> env, String name) { String v = text(env, name); return v.isEmpty() ? 0 : Integer.parseInt(v); }
    private static BigDecimal decimal(Function<String, String> env, String name) { String v = text(env, name); return v.isEmpty() ? BigDecimal.ZERO : new BigDecimal(v); }

    /** Same runtime gates as production, with the evaluation model allowlist. Throws CONFIGURATION, never calls out. */
    public static void validate(AgentProperties agent, GeminiProperties gemini) { gemini.validateRuntime(agent, MODELS); }
    /** Requests one durable journal admits: min(max process requests, exposure / per-request reservation), as production. */
    public static int journalMaximum(GeminiProperties gemini) {
        return Math.min(gemini.maxProcessRequests(), gemini.maxExposureUsd().divideToIntegralValue(gemini.reservation()).intValueExact());
    }
    /** v4-r4 (decision 2026-12-18): the runtime input cap (32768), not the historical extraction-protocol cap. */
    public static int inputCap() { return GeminiProperties.RUNTIME_INPUT_TOKENS; }
    public static int outputCap() { return GeminiExtractionProtocol.OUTPUT_CAP; }

    /**
     * Real Gemini port: {@link GeminiLlmProviderAdapter} (runtime gates, journal under {@code .local}) over a fresh
     * single-attempt {@link GeminiHttpTransport}. The production adapter stops its journal after any failure, so a
     * failed segment is closed and the next call opens a new journal segment; the harness owns the request ceiling.
     * The key is looked up only when a segment opens and is never stored in a field.
     */
    public static LiveModel open(AgentProperties agent, GeminiProperties gemini, MeterRegistry meters, Path journalDirectory,
                                 Supplier<String> key) {
        validate(agent, gemini);
        return new LiveModel() {
            GeminiLlmProviderAdapter adapter; GeminiHttpTransport transport; int segment; Failure failure;
            @Override public ChatResponse generate(ChatRequest request, CallControl control) {
                if (adapter == null) {
                    var journal = new GeminiRuntimeBudget(journalDirectory.resolve("journal-" + (++segment) + ".log").toString(),
                            journalMaximum(gemini), Clock.systemUTC(), false);
                    transport = new GeminiHttpTransport().localDiagnostics();
                    try { adapter = GeminiLlmProviderAdapter.evaluation(agent, gemini, meters, key.get(), transport, journal); }
                    catch (RuntimeException denied) { journal.close(); throw denied; }
                }
                failure = null;
                try { return adapter.generate(request, control); }
                catch (ProviderException typed) {
                    String body = transport.errorBody();
                    failure = new Failure(typed.category(), transport.observedStatus(), retryDelay(body, transport.retryAfter()), quotaId(body));
                    if (typed.category() == ProviderException.Category.BUDGET_EXCEEDED) budgetDiagnostic(journalDirectory, segment, typed);
                    close(); // the adapter already wrote STOP; a new journal segment opens on the next call
                    throw typed;
                }
            }
            @Override public Failure lastFailure() { return failure; }
            @Override public boolean leaks(String text) { String k = key.get(); return text != null && k != null && !k.isBlank() && text.contains(k); }
            @Override public void close() { if (adapter != null) { try { adapter.close(); } finally { adapter = null; } } }
        };
    }

    /**
     * Phase 10 step 3b r2 diagnosis (eval only): where a BUDGET_EXCEEDED was thrown. Records the wall time, the journal
     * segment, whether the model thread was interrupted, and the application stack frames of the exception. No key, header,
     * URL, request or response content is written.
     */
    static void budgetDiagnostic(Path journalDirectory, int segment, ProviderException typed) {
        // An interrupted thread would close an interruptible file channel; clear the flag for this write and restore it after.
        boolean interrupted = Thread.interrupted();
        try {
            var frames = new StringBuilder();
            for (var frame : typed.getStackTrace())
                if (frame.getClassName().startsWith("com.example.aiagent."))
                    frames.append(frame.getClassName().substring("com.example.aiagent.".length())).append('.').append(frame.getMethodName())
                            .append(':').append(frame.getLineNumber()).append(' ');
            String line = java.time.Instant.now() + "|segment=" + segment + "|interrupted=" + interrupted
                    + "|frames=" + frames.toString().strip() + System.lineSeparator();
            java.nio.file.Files.writeString(journalDirectory.resolve("budget-diagnostics.log"), line, java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) { /* diagnosis must never change the call outcome */ }
        finally { if (interrupted) Thread.currentThread().interrupt(); }
    }

    /** google.rpc.RetryInfo retryDelay ("37s", "1.5s") from a sanitized error body, else a numeric Retry-After header. */
    public static Long retryDelay(String sanitizedBody, String retryAfter) {
        try {
            if (sanitizedBody != null) for (JsonNode detail : GeminiLlmProviderAdapter.JSON.readTree(sanitizedBody).path("error").path("details")) {
                String delay = detail.path("retryDelay").asText("");
                if (delay.matches("[0-9]{1,5}(\\.[0-9]{1,9})?s")) return (long) Math.ceil(Double.parseDouble(delay.substring(0, delay.length() - 1)));
            }
        } catch (Exception ignored) { /* no hint */ }
        if (retryAfter != null && retryAfter.matches("[0-9]{1,5}")) return Long.parseLong(retryAfter);
        return null;
    }
    /** google.rpc.QuotaFailure violations[].quotaId (identifier only, e.g. GenerateRequestsPerMinutePerProjectPerModel-FreeTier). */
    public static String quotaId(String sanitizedBody) {
        try {
            if (sanitizedBody != null) for (JsonNode detail : GeminiLlmProviderAdapter.JSON.readTree(sanitizedBody).path("error").path("details"))
                for (JsonNode violation : detail.path("violations")) {
                    String id = violation.path("quotaId").asText("");
                    if (id.matches("[A-Za-z0-9_-]{1,120}")) return id;
                }
        } catch (Exception ignored) { /* no detail */ }
        return null;
    }

    /**
     * Client-side pacing reusing {@link GeminiLocalEvaluation.Limiter}: minimum gap, rolling RPM and TPM. v4-r4: each request
     * reserves the largest bound the adapter can admit (24576 wire bytes + 1024 framing + 1024 output = 26624 tokens), a
     * provable upper bound that no longer grows with the 32768 token cap; the exact per-request bound is in the journal.
     */
    public static final long REQUEST_TOKEN_BOUND = GeminiLlmProviderAdapter.MAX_WIRE_BYTES + GeminiLlmProviderAdapter.FRAMING_TOKENS
            + GeminiExtractionProtocol.OUTPUT_CAP;
    public static final class Throttle {
        private final GeminiLocalEvaluation.Limiter limiter;
        public interface Pause { void sleep(long nanos) throws InterruptedException; }
        public Throttle(LongSupplier time, Pause pause, Duration gap, int requestsPerMinute, long tokensPerMinute, Duration lifetime) {
            limiter = new GeminiLocalEvaluation.Limiter(time, pause::sleep, gap, requestsPerMinute, tokensPerMinute,
                    REQUEST_TOKEN_BOUND, lifetime);
        }
        /** Waits until one more request may start now (no reservation). */
        public void awaitSlot() throws InterruptedException { limiter.awaitSlot(); }
        /** Records a request start (waits first if the window is still full). */
        public void reserve() throws InterruptedException { limiter.reserve(Integer.MAX_VALUE); }
        public long waitedMillis() { return limiter.waited / 1_000_000; }
    }

    /** supported60 (FROZEN40 + FRESH): id, utterance, expected extraction, evaluation clock instant. */
    public record Supported(String id, String utterance, JsonNode expected) {}
    public static List<Supported> supported60() throws Exception {
        var out = new ArrayList<Supported>();
        for (var p : GeminiHybridEvaluation.supported())
            out.add(new Supported(p.sample().id(), p.sample().input().utterance(), p.sample().expected().deepCopy()));
        return out;
    }
    public static Instant supportedClock() { return GeminiQualityEvaluation.EVALUATION_CLOCK.instant(); }
}
