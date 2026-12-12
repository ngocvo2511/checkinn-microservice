package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.UnavailableNluProvider;
import com.example.aiagent.tools.ToolRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.data.redis.core.StringRedisTemplate;

@Configuration(proxyBeanMethods = false)
class OrchestrationConfiguration {
    @Bean Clock agentClock() { return Clock.systemUTC(); }
    @Bean ConversationStore conversationStore(AgentProperties properties, Clock clock, ObjectProvider<StringRedisTemplate> redis) {
        return conversationStore(properties.conversationStoreType(), clock, redis::getObject);
    }
    /** IN_MEMORY by default; REDIS uses Boot's StringRedisTemplate (same connection, database 0 and 2 s timeouts as sessions). */
    static ConversationStore conversationStore(AgentProperties.ConversationStoreType type, Clock clock, Supplier<StringRedisTemplate> redis) {
        return switch (type) {
            case IN_MEMORY -> new InMemoryConversationStore(clock);
            case REDIS -> {
                LoggerFactory.getLogger(OrchestrationConfiguration.class).info(
                        "agent_conversation_store store=REDIS keyPrefix={} instances=single (one ai-agent-service instance only)", RedisConversationStore.KEY_PREFIX);
                yield new RedisConversationStore(redis.get(), clock);
            }
        };
    }
    @Bean(destroyMethod = "close") AgentOrchestrator agentOrchestrator(AgentProperties properties, LlmProviderAdapter provider,
            ToolRegistry registry, ConversationStore store, MeterRegistry meters, io.micrometer.tracing.Tracer tracer, Clock clock,
            @Value("${checkinn.model-calls.max-concurrent:" + AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS + "}") int maxConcurrentModelCalls,
            // Phase 7: HYBRID extraction contract v3 (question types, catalog filters); false = contract v2 unchanged.
            // Environment: CHECKINN_HYBRID_V3_ENABLED. Only read when checkinn.agent.nlu=HYBRID (DETERMINISTIC never calls a model).
            @Value("${checkinn.hybrid-v3.enabled:false}") boolean hybridV3) {
        return new AgentOrchestrator(effective(properties, provider), provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, hybridV3);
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
