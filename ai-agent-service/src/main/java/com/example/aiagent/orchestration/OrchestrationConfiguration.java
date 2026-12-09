package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.UnavailableNluProvider;
import com.example.aiagent.tools.ToolRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods = false)
class OrchestrationConfiguration {
    @Bean Clock agentClock() { return Clock.systemUTC(); }
    @Bean ConversationStore conversationStore(Clock clock) { return new InMemoryConversationStore(clock); }
    @Bean(destroyMethod = "close") AgentOrchestrator agentOrchestrator(AgentProperties properties, LlmProviderAdapter provider,
            ToolRegistry registry, ConversationStore store, MeterRegistry meters, io.micrometer.tracing.Tracer tracer, Clock clock,
            @Value("${checkinn.model-calls.max-concurrent:" + AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS + "}") int maxConcurrentModelCalls) {
        return new AgentOrchestrator(effective(properties, provider), provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls);
    }
    @Bean PublicAgentApplication publicAgentApplication(AgentProperties properties, LlmProviderAdapter provider,
            AgentOrchestrator orchestrator, ConversationStore store, Clock clock) {
        return new PublicAgentApplication(effective(properties, provider), orchestrator, store, clock);
    }
    /** v4: HYBRID requested without a usable Gemini provider (see ProviderConfiguration) runs as DETERMINISTIC. */
    static AgentProperties effective(AgentProperties properties, LlmProviderAdapter provider) {
        return provider instanceof UnavailableNluProvider ? properties.withNlu(AgentProperties.Nlu.DETERMINISTIC) : properties;
    }
}
