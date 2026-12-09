package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.model.UnavailableNluProvider;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** v4: HYBRID requested but no usable Gemini provider (missing key) → the orchestrator and public API run DETERMINISTIC. */
class HybridStartupFallbackTest {
    static AgentProperties hybrid() {
        return new AgentProperties(true, AgentProperties.Provider.GEMINI, "gemini-3.5-flash-lite", "GEMINI_API_KEY",
                Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(30), 6, 6, 3, 2, 0, false)
                .withNlu(AgentProperties.Nlu.HYBRID);
    }
    @Test void anUnavailableProviderTurnsHybridIntoDeterministic() {
        var effective = OrchestrationConfiguration.effective(hybrid(), new UnavailableNluProvider(ProviderException.Category.CONFIGURATION));
        assertThat(effective.nlu()).isEqualTo(AgentProperties.Nlu.DETERMINISTIC);
        assertThat(effective.provider()).isEqualTo(AgentProperties.Provider.GEMINI);
        assertThat(effective.isWithinApprovedLimits()).isTrue();
    }
    @Test void aUsableProviderKeepsHybrid() {
        LlmProviderAdapter usable = (request, control) -> { throw new ProviderException(ProviderException.Category.UNAVAILABLE); };
        assertThat(OrchestrationConfiguration.effective(hybrid(), usable).nlu()).isEqualTo(AgentProperties.Nlu.HYBRID);
    }
}
