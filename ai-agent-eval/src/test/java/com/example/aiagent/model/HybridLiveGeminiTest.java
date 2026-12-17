package com.example.aiagent.model;

import com.example.aiagent.config.AgentProperties;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Offline tests of the live-evaluation bridge: guards, allowlist, retry hints. No transport is constructed. */
class HybridLiveGeminiTest {
    static Map<String, String> env(String model) {
        var env = new HashMap<String, String>();
        env.put("AGENT_GEMINI_LIVE_ENABLED", "true"); env.put("AGENT_GEMINI_SYNTHETIC_ONLY", "true"); env.put("AGENT_GEMINI_REVIEWED_MODEL_ID", model);
        for (String v : List.of("MODEL_VERIFICATION", "ACCOUNT_REGION_FREE_TIER_VERIFICATION", "DATA_TERMS_VERIFICATION", "QUOTA_BILLING_VERIFICATION", "TRANSPORT_ACCEPTANCE"))
            env.put("AGENT_GEMINI_" + v, "VERIFIED");
        env.put("AGENT_GEMINI_MAX_INPUT_TOKENS", "32768"); env.put("AGENT_GEMINI_MAX_OUTPUT_TOKENS", "1024"); env.put("AGENT_GEMINI_MAX_RUN_REQUESTS", "1");
        env.put("AGENT_GEMINI_MAX_PROCESS_REQUESTS", "60"); env.put("AGENT_GEMINI_MAX_CONCURRENT_REQUESTS", "1"); env.put("AGENT_GEMINI_MAX_EXPOSURE_USD", "1");
        // v4-r4: the operational price bounds of run-hybrid-dev.ps1 and the live runner. With the 32768 input cap the per-request
        // exposure reservation doubles; at 0.30/2.50 USD per million it still admits the 60-request journal (1 / 0.0124 = 80).
        env.put("AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND", "0.30"); env.put("AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND", "2.50");
        return env;
    }
    static AgentProperties agent(String model) {
        return new AgentProperties(true, AgentProperties.Provider.GEMINI, model, "GEMINI_API_KEY", Duration.ofSeconds(10), Duration.ofSeconds(10),
                Duration.ofSeconds(30), 6, 6, 3, 2, 0, false, AgentProperties.Nlu.HYBRID);
    }
    @Test void evaluationAllowlistAdmitsOnlyTheTwoReviewedModelsAndProductionStaysPinned() {
        for (String model : List.of("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"))
            assertThatCode(() -> HybridLiveGemini.validate(agent(model), HybridLiveGemini.properties(env(model)::get))).doesNotThrowAnyException();
        assertThatThrownBy(() -> HybridLiveGemini.validate(agent("gemini-2.5-flash-lite"), HybridLiveGemini.properties(env("gemini-2.5-flash-lite")::get)))
                .isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.category()).isEqualTo(ProviderException.Category.CONFIGURATION));
        // Production runtime validation (ProviderConfiguration) keeps the single pinned model.
        assertThatThrownBy(() -> HybridLiveGemini.properties(env("gemini-3.1-flash-lite")::get).validateRuntime(agent("gemini-3.1-flash-lite")))
                .isInstanceOf(ProviderException.class);
        assertThatThrownBy(() -> HybridLiveGemini.properties(env("gemini-3.1-flash-lite")::get).validateRuntime(agent("gemini-3.1-flash-lite"), Set.of("gemini-3.1-flash-lite", "gemini-9-ultra")))
                .isInstanceOf(ProviderException.class);
        assertThat(HybridLiveGemini.journalMaximum(HybridLiveGemini.properties(env("gemini-3.5-flash-lite")::get))).isEqualTo(60);
    }
    @Test void missingOrMalformedGuardsFailClosed() {
        var missing = env("gemini-3.5-flash-lite"); missing.remove("AGENT_GEMINI_DATA_TERMS_VERIFICATION");
        assertThatThrownBy(() -> HybridLiveGemini.validate(agent("gemini-3.5-flash-lite"), HybridLiveGemini.properties(missing::get))).isInstanceOf(ProviderException.class);
        var malformed = env("gemini-3.5-flash-lite"); malformed.put("AGENT_GEMINI_LIVE_ENABLED", "yes");
        assertThatThrownBy(() -> HybridLiveGemini.properties(malformed::get)).isInstanceOf(ProviderException.class);
        var tooMany = env("gemini-3.5-flash-lite"); tooMany.put("AGENT_GEMINI_MAX_PROCESS_REQUESTS", "61");
        assertThatThrownBy(() -> HybridLiveGemini.validate(agent("gemini-3.5-flash-lite"), HybridLiveGemini.properties(tooMany::get))).isInstanceOf(ProviderException.class);
    }
    @Test void retryHintsAreReadFromRetryInfoOrRetryAfterOnly() {
        String body = "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.QuotaFailure\","
                + "\"violations\":[{\"quotaMetric\":\"m\",\"quotaId\":\"GenerateRequestsPerMinutePerProjectPerModel-FreeTier\"}]},"
                + "{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"36.4s\"}]}}";
        assertThat(HybridLiveGemini.retryDelay(body, null)).isEqualTo(37L);
        assertThat(HybridLiveGemini.quotaId(body)).isEqualTo("GenerateRequestsPerMinutePerProjectPerModel-FreeTier");
        assertThat(new HybridLiveGemini.Failure(ProviderException.Category.QUOTA_EXCEEDED, 429, 37L, HybridLiveGemini.quotaId(body)).daily()).isFalse();
        assertThat(new HybridLiveGemini.Failure(ProviderException.Category.QUOTA_EXCEEDED, 429, 37L, "GenerateRequestsPerDayPerProjectPerModel-FreeTier").daily()).isTrue();
        assertThat(HybridLiveGemini.retryDelay("not json", "12")).isEqualTo(12L);
        assertThat(HybridLiveGemini.retryDelay(null, "Wed, 21 Oct 2026 07:28:00 GMT")).isNull();
        assertThat(new HybridLiveGemini.Failure(ProviderException.Category.UNAVAILABLE, 503, null, null).retryable()).isTrue();
        assertThat(new HybridLiveGemini.Failure(ProviderException.Category.UNAVAILABLE, 400, null, null).retryable()).isFalse();
        assertThat(new HybridLiveGemini.Failure(ProviderException.Category.PROVIDER_TIMEOUT, 0, null, null).retryable()).isFalse();
    }
    @Test void throttleReusesTheLimiterWindow() throws Exception {
        long[] now = {0};
        var throttle = new HybridLiveGemini.Throttle(() -> now[0], n -> now[0] += n, Duration.ofSeconds(6), 10, 250_000, Duration.ofHours(1));
        var starts = new ArrayList<Long>();
        for (int i = 0; i < 25; i++) { throttle.reserve(); starts.add(now[0]); }
        for (int i = 1; i < starts.size(); i++) assertThat(starts.get(i) - starts.get(i - 1)).isGreaterThanOrEqualTo(Duration.ofSeconds(6).toNanos());
        for (long s : starts) assertThat(starts.stream().filter(t -> t >= s && t < s + Duration.ofMinutes(1).toNanos()).count()).isLessThanOrEqualTo(10);
    }

    @Test void budgetDiagnosticRecordsTheThrowSiteOnAnInterruptedThreadAndRestoresTheInterrupt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var denied = new ProviderException(ProviderException.Category.BUDGET_EXCEEDED);
        Thread.currentThread().interrupt();
        try { HybridLiveGemini.budgetDiagnostic(dir, 7, denied); }
        finally { assertThat(Thread.interrupted()).as("interrupt restored").isTrue(); }
        String line = java.nio.file.Files.readString(dir.resolve("budget-diagnostics.log"));
        assertThat(line).contains("|segment=7|interrupted=true|frames=")
                .contains("model.HybridLiveGeminiTest.budgetDiagnosticRecordsTheThrowSiteOnAnInterruptedThreadAndRestoresTheInterrupt:");
    }
}
