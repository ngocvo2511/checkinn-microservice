package com.example.aiagent.model;

import com.example.aiagent.config.AgentProperties;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@org.springframework.boot.context.properties.EnableConfigurationProperties({GeminiProperties.class, GeminiRuntimeProperties.class})
public class ProviderConfiguration {
    private final GeminiRuntimeProperties runtime;
    public ProviderConfiguration() { this(new GeminiRuntimeProperties(false, "", false)); }
    @org.springframework.beans.factory.annotation.Autowired
    public ProviderConfiguration(GeminiRuntimeProperties runtime) { this.runtime = runtime; }
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ProviderConfiguration.class);
    @Bean
    public LlmProviderAdapter llmProviderAdapter(AgentProperties properties, GeminiProperties gemini, MeterRegistry meters) {
        // DETERMINISTIC never calls a model, so it needs no key and builds no transport: neither the hotel NLU nor the itinerary can
        // reach the network through this adapter, whatever the environment holds.
        if (runtime.enabled() && properties.nlu() == AgentProperties.Nlu.DETERMINISTIC && properties.provider() == AgentProperties.Provider.GEMINI) {
            LOG.info("AGENT_NLU=DETERMINISTIC: chỉ dùng regex, không gọi Gemini và không cần {}.", properties.apiKeyEnvironmentVariable());
            return new UnavailableNluProvider(ProviderException.Category.DISABLED);
        }
        if (properties.nlu() != AgentProperties.Nlu.HYBRID || properties.provider() != AgentProperties.Provider.GEMINI)
            return configuredAdapter(properties, gemini, meters);
        try { return configuredAdapter(properties, gemini, meters); }
        catch (ProviderException unusable) {
            // v4: HYBRID without a usable Gemini provider (no key, or a gate not met) starts as DETERMINISTIC instead of
            // failing; OrchestrationConfiguration sees this adapter and routes every turn through the regex grammar.
            LOG.warn("AGENT_NLU=HYBRID nhưng không dùng được Gemini ({}): {} chưa đặt hoặc cấu hình chưa đạt; service chạy "
                    + "ở chế độ DETERMINISTIC (chỉ regex). Đặt key rồi khởi động lại để bật HYBRID.",
                    unusable.category(), properties.apiKeyEnvironmentVariable());
            return new UnavailableNluProvider(unusable.category());
        }
    }
    private LlmProviderAdapter configuredAdapter(AgentProperties properties, GeminiProperties gemini, MeterRegistry meters) {
        if (runtime.enabled() && properties.provider() != AgentProperties.Provider.GEMINI)
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
        if (properties.provider() == AgentProperties.Provider.GEMINI) {
            if (runtime.enabled()) {
                gemini.validateRuntime(properties);
                String key = apiKey(properties.apiKeyEnvironmentVariable());
                // v4 chat runtime: per-day count per key fingerprint and model, no 60-request / one-hour batch. The USD
                // exposure ceiling (maxExposureUsd / per-request reservation) stays per process only while the daily
                // limit is unknown; with AGENT_GEMINI_RPD_LIMIT set, the provider's own daily quota is the bound.
                Integer exposureCeiling = runtime.rpdLimit() > 0 ? null
                        : gemini.maxExposureUsd().divideToIntegralValue(gemini.reservation()).intValueExact();
                var accounting = GeminiDailyQuota.production(java.nio.file.Path.of(runtime.rpdDirectory()), key, properties.modelId(),
                        runtime.rpdLimit(), runtime.rpdWarnRatio(), gemini.maxConcurrentRequests(), exposureCeiling);
                return new GeminiLlmProviderAdapter(properties, gemini, meters, key,
                        exchange(), GeminiBudget.PROCESS, null, new GeminiSmokeDiagnostics(), accounting);
            }
            gemini.validate(properties); // Missing gates fail initialization BEFORE secret lookup/transport construction.
            return new GeminiLlmProviderAdapter(properties, gemini, meters, System.getenv(properties.apiKeyEnvironmentVariable()));
        }
        if (properties.provider() != AgentProperties.Provider.FAKE || !properties.isWithinApprovedLimits())
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
        return llmProviderAdapter(properties, meters);
    }
    /**
     * v5 package-owned seams for the offline start-up smoke (a same-package test subclass supplies a synthetic key and
     * transport). Production: the configured environment variable and the real transport. Not a property, endpoint or bean.
     */
    String apiKey(String variable) { return System.getenv(variable); }
    GeminiLlmProviderAdapter.Exchange exchange() { return new GeminiHttpTransport(); }
    /** Existing fake-only factory retained for internal foundation tests. */
    public LlmProviderAdapter llmProviderAdapter(AgentProperties properties, MeterRegistry meters) {
        if (properties.provider() != AgentProperties.Provider.FAKE || !properties.isWithinApprovedLimits())
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
        LlmProviderAdapter fake = new FakeLlmProviderAdapter();
        return (request, control) -> {
            if (!properties.enabled()) throw new ProviderException(ProviderException.Category.DISABLED);
            control.check();
            var sample = io.micrometer.core.instrument.Timer.start(meters);
            meters.counter("agent.model.calls", "provider", "FAKE").increment();
            try {
                var response = fake.generate(request, control);
                if (response.tokenUsage() != null && response.tokenUsage().totalTokenCount() != null) {
                    meters.counter("agent.model.tokens", "provider", "FAKE")
                            .increment(response.tokenUsage().totalTokenCount());
                }
                return response;
            } catch (ProviderException error) {
                meters.counter("agent.model.errors", "category", error.category().name()).increment();
                throw error;
            } finally {
                sample.stop(meters.timer("agent.model.duration", "provider", "FAKE"));
            }
        };
    }
}
