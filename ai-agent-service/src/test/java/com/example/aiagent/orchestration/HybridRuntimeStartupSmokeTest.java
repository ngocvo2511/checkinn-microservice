package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.GeminiProperties;
import com.example.aiagent.model.GeminiRuntimeProperties;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.OfflineSmokeProviderConfiguration;
import com.example.aiagent.model.UnavailableNluProvider;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.slot;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.v2;
import static org.assertj.core.api.Assertions.*;

/**
 * v5 step 4, offline start-up smoke: the README "bật HYBRID" checklist is applied literally as environment variables on
 * top of the real application.yml, the production provider wiring starts (gates, RPD accounting, Gemini adapter) with a
 * synthetic key and a synthetic transport, and one HYBRID chat turn goes through GeminiDailyQuota: the counter becomes 1,
 * the .state file is written, the absolute counter directory is logged and the key never is. No network, no real key.
 */
@ExtendWith(OutputCaptureExtension.class)
class HybridRuntimeStartupSmokeTest {
    /** The README checklist (step 4), except GEMINI_API_KEY, which the synthetic seam supplies. */
    static Map<String, Object> checklist(Path rpdDirectory) {
        var env = new LinkedHashMap<String, Object>();
        env.put("AGENT_ENABLED", "true");
        env.put("AGENT_PROVIDER", "GEMINI");
        env.put("GEMINI_MODEL_ID", "gemini-3.5-flash-lite");
        env.put("AGENT_NLU", "HYBRID");
        env.put("CHECKINN_GEMINIRUNTIME_ENABLED", "true");
        env.put("AGENT_GEMINI_LIVE_ENABLED", "true");
        env.put("AGENT_GEMINI_SYNTHETIC_ONLY", "true");
        env.put("AGENT_GEMINI_REVIEWED_MODEL_ID", "gemini-3.5-flash-lite");
        for (String gate : List.of("MODEL", "ACCOUNT_REGION_FREE_TIER", "DATA_TERMS", "QUOTA_BILLING")) env.put("AGENT_GEMINI_" + gate + "_VERIFICATION", "VERIFIED");
        env.put("AGENT_GEMINI_TRANSPORT_ACCEPTANCE", "VERIFIED");
        env.put("AGENT_GEMINI_MAX_INPUT_TOKENS", "32768");
        env.put("AGENT_GEMINI_MAX_OUTPUT_TOKENS", "1024");
        env.put("AGENT_GEMINI_MAX_RUN_REQUESTS", "1");
        env.put("AGENT_GEMINI_MAX_PROCESS_REQUESTS", "60");
        env.put("AGENT_GEMINI_MAX_CONCURRENT_REQUESTS", "1");
        env.put("AGENT_GEMINI_MAX_EXPOSURE_USD", "1");
        env.put("AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND", "0.30");
        env.put("AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND", "2.50");
        env.put("AGENT_GEMINI_RPD_LIMIT", "500");
        env.put("AGENT_GEMINI_RPD_DIR", rpdDirectory.toString());
        return env;
    }

    static OfflineSmokeProviderConfiguration providers;
    static java.util.function.IntUnaryOperator statuses = n -> 200;
    static String key = OfflineSmokeProviderConfiguration.SYNTHETIC_KEY;
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({AgentProperties.class, GeminiProperties.class, GeminiRuntimeProperties.class})
    static class Smoke {
        @Bean MeterRegistry meters() { return new SimpleMeterRegistry(); }
        @Bean LlmProviderAdapter llmProviderAdapter(AgentProperties agent, GeminiProperties gemini, GeminiRuntimeProperties runtime, MeterRegistry meters) {
            providers = new OfflineSmokeProviderConfiguration(runtime, body -> v2("{\"cityName\":" + slot("Nha Trang", "Nha Trang", false)
                    + ",\"maxPrice\":" + slot(800000, "tầm 800k/đêm", false) + "}", "null", "[]"), key);
            providers.statuses = statuses;
            return providers.llmProviderAdapter(agent, gemini, meters);
        }
    }

    Path directory;
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void setup() throws Exception {
        Files.createDirectories(Path.of(".local"));
        directory = Files.createTempDirectory(Path.of(".local"), "rpd-smoke-").toAbsolutePath().normalize();
        f.start(); key = OfflineSmokeProviderConfiguration.SYNTHETIC_KEY; statuses = n -> 200;
    }
    @AfterEach void cleanup() throws Exception {
        f.close();
        try (var files = Files.list(directory)) { for (Path file : files.toList()) Files.delete(file); }
        Files.delete(directory);
    }

    /**
     * Closing fix P3: all four combinations start, each in the right mode. DETERMINISTIC reads no key and calls no model even
     * when the environment holds one, and with the attestations missing too (the Docker default).
     */
    @ParameterizedTest @CsvSource({"HYBRID,true,HYBRID", "HYBRID,false,DETERMINISTIC", "DETERMINISTIC,true,DETERMINISTIC", "DETERMINISTIC,false,DETERMINISTIC"})
    void everyModeStartsWithAndWithoutAKey(String nlu, boolean hasKey, AgentProperties.Nlu running, CapturedOutput output) {
        if (!hasKey) key = null;
        var environment = new HashMap<>(checklist(directory));
        environment.put("AGENT_NLU", nlu);
        if (!hasKey) environment.replaceAll((name, value) -> "VERIFIED".equals(value) ? "NOT_VERIFIED" : value);
        runner(environment).run(context -> {
            assertThat(context).hasNotFailed();
            var adapter = context.getBean(LlmProviderAdapter.class);
            var effective = OrchestrationConfiguration.effective(context.getBean(AgentProperties.class), adapter);
            assertThat(effective.nlu()).isEqualTo(running);
            boolean model = running == AgentProperties.Nlu.HYBRID;
            var result = f.agent(adapter, effective).turnVietnameseWithContext("mode", 0, "Tìm chỗ nghỉ ở Nha Trang giúp mình, tầm 800k/đêm", new AtomicBoolean());
            assertThat(result.budget().modelRequests()).isEqualTo(model ? 1 : 0);
            assertThat(providers.exchanges).hasValue(model ? 1 : 0);
            if (nlu.equals("DETERMINISTIC")) assertThat(providers.keyVariablesRequested).isEmpty();
            if (model) return;
            assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION"); // asked back by the regex grammar
            // The itinerary shares this adapter: whatever reaches it is refused before any transport.
            assertThatThrownBy(() -> adapter.generate(null, null)).isInstanceOfSatisfying(com.example.aiagent.model.ProviderException.class,
                    refused -> assertThat(refused.category()).isEqualTo(com.example.aiagent.model.ProviderException.Category.DISABLED));
            assertThat(providers.exchanges).hasValue(0);
        });
        assertThat(output.getAll()).doesNotContain(OfflineSmokeProviderConfiguration.SYNTHETIC_KEY);
        if (nlu.equals("DETERMINISTIC")) assertThat(output.getAll()).contains("AGENT_NLU=DETERMINISTIC: chỉ dùng regex").doesNotContain("không dùng được Gemini");
    }

    /** Closing fix P4: every request on the wire counts, so a retried 503 costs two; without quota for it there is no retry. */
    @ParameterizedTest @CsvSource({"500,503,2,2,NEED_DATES", "1,503,1,1,NLU_CLARIFICATION", "500,500,1,1,NLU_CLARIFICATION", "500,429,1,1,NLU_CLARIFICATION"})
    void aRetryIsChargedToTheDailyQuota(int limit, int firstStatus, int exchanges, int used, String answer) {
        statuses = n -> n == 1 ? firstStatus : 200;
        var environment = checklist(directory);
        environment.put("AGENT_GEMINI_RPD_LIMIT", "" + limit);
        runner(environment).run(context -> {
            assertThat(context).hasNotFailed();
            var adapter = context.getBean(LlmProviderAdapter.class);
            var effective = OrchestrationConfiguration.effective(context.getBean(AgentProperties.class), adapter);
            try (var agent = ModelRetryTest.agent(f, adapter, effective, true)) {
                var result = agent.turnVietnameseWithContext("retry", 0, "Tìm chỗ nghỉ ở Nha Trang giúp mình, tầm 800k/đêm", new AtomicBoolean());
                assertThat(result.answer().category()).isEqualTo(answer);
            }
            assertThat(providers.exchanges).hasValue(exchanges);
            try (var files = Files.list(directory)) {
                assertThat(Files.readString(files.filter(p -> p.toString().endsWith(".state")).findFirst().orElseThrow())).contains("used=" + used + "\n");
            }
        });
    }

    static ApplicationContextRunner runner(Map<String, Object> environment) {
        return new ApplicationContextRunner()
                .withInitializer(context -> {
                    try {
                        var sources = context.getEnvironment().getPropertySources();
                        for (var yaml : new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))) sources.addLast(yaml);
                        // "-systemEnvironment" suffix: Spring then binds env names the way a real process environment does
                        // (CHECKINN_GEMINIRUNTIME_ENABLED → checkinn.gemini-runtime.enabled).
                        sources.addFirst(new SystemEnvironmentPropertySource("smoke-checklist-systemEnvironment", environment));
                    } catch (java.io.IOException unreadable) { throw new IllegalStateException(unreadable); }
                })
                .withUserConfiguration(Smoke.class);
    }

    @Test void theChecklistStartsHybridAndOneTurnIsCountedWithoutLoggingTheKey(CapturedOutput output) {
        runner(checklist(directory)).run(context -> {
                    assertThat(context).hasNotFailed();
                    var agent = context.getBean(AgentProperties.class);
                    var adapter = context.getBean(LlmProviderAdapter.class);
                    assertThat(adapter).isNotInstanceOf(UnavailableNluProvider.class); // the gates passed: no DETERMINISTIC fallback
                    var effective = OrchestrationConfiguration.effective(agent, adapter);
                    assertThat(effective.nlu()).isEqualTo(AgentProperties.Nlu.HYBRID);
                    assertThat(providers.keyVariablesRequested).containsExactly("GEMINI_API_KEY");

                    var result = f.agent(adapter, effective).turnVietnameseWithContext("smoke", 0, "Tìm chỗ nghỉ ở Nha Trang giúp mình, tầm 800k/đêm", new AtomicBoolean());
                    assertThat(result.budget().modelRequests()).isEqualTo(1);
                    assertThat(providers.exchanges.get()).isEqualTo(1);
                    assertThat(f.store.findById("smoke").orElseThrow().criteria().confirmed("minPrice").decimalValue()).isEqualByComparingTo("640000");

                    Path state;
                    try (var files = Files.list(directory)) { state = files.filter(p -> p.toString().endsWith(".state")).findFirst().orElseThrow(); }
                    String content = Files.readString(state, StandardCharsets.UTF_8);
                    assertThat(content).contains("used=1").doesNotContain(OfflineSmokeProviderConfiguration.SYNTHETIC_KEY).doesNotContain("Nha Trang");
                    assertThat(state.getFileName().toString()).endsWith("-gemini-3.5-flash-lite.state");
                });
        assertThat(output.getAll()).contains("Thư mục đếm Gemini RPD: " + directory)
                .contains("Gemini RPD (key ")
                .doesNotContain(OfflineSmokeProviderConfiguration.SYNTHETIC_KEY);
    }
}
