package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.itinerary.GatewayPlanningPlaces;
import com.example.aiagent.itinerary.ItineraryPlanner;
import com.example.aiagent.itinerary.PlanningPlaces;
import com.example.aiagent.itinerary.TripCatalog;
import com.example.aiagent.knowledge.GatewayKnowledge;
import com.example.aiagent.knowledge.KnowledgeSource;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.UnavailableNluProvider;
import com.example.aiagent.nlu.CatalogCities;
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
            @Value("${checkinn.hybrid-v3.enabled:false}") boolean hybridV3,
            // Phase 10 step 2: HYBRID extraction contract v4 (computed relative changes, partial apply with a stated unsupported
            // part, masked two-line history); default off. Environment: CHECKINN_HYBRID_V4_ENABLED. Takes precedence over v3.
            @Value("${checkinn.hybrid-v4.enabled:false}") boolean hybridV4,
            @Value("${checkinn.itinerary.chat.enabled:false}") boolean itineraryEnabled,
            @Value("${checkinn.preference-search.enabled:false}") boolean preferenceSearch,
            // Answers from help articles and hotel content; needs contract v4. Environment: CHECKINN_AGENT_KNOWLEDGE_ENABLED.
            @Value("${checkinn.knowledge.enabled:false}") boolean knowledge, KnowledgeSource passages,
            ItineraryPlanner planner, PlanningPlaces places, TripCatalog catalog, Supplier<CatalogCities> cityNames) {
        var effective = effective(properties, provider);
        var itinerary = itineraryEnabled ? new ItineraryFlow(planner, places, catalog, clock, effective.nlu() == AgentProperties.Nlu.HYBRID, meters) : null;
        return new AgentOrchestrator(effective, provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, hybridV3, hybridV4, itinerary, true, preferenceSearch, cityNames,
                knowledge ? passages : null);
    }
    @Bean(destroyMethod = "close") GatewayKnowledge knowledgeSource(@Value("${checkinn.read-tools.gateway-origin:http://127.0.0.1:8080}") java.net.URI gatewayOrigin,
            @Value("${checkinn.read-tools.connect-timeout:PT3S}") java.time.Duration connectTimeout) {
        return new GatewayKnowledge(gatewayOrigin, connectTimeout);
    }
    /** Read once at startup, so the first guest already has the names. Off: only the reviewed labels need no model. */
    @Bean Supplier<CatalogCities> cityNames(AgentProperties properties, GatewayPlanningPlaces gateway, Clock clock,
            @Value("${checkinn.catalog-cities.enabled:false}") boolean enabled) {
        if (!enabled || !properties.enabled()) return () -> CatalogCities.NONE;
        var cache = new CityNameCache(gateway::cityNames, clock, Thread::startVirtualThread);
        cache.get();
        return cache;
    }
    /**
     * Phase 8 personal booking transport (same trusted Gateway origin as the READ tools, caller's bearer per call). The write
     * flag {@code checkinn.agent.write.enabled} (CHECKINN_AGENT_WRITE_ENABLED, default false) gates the cancellation
     * buttons/commands and the booking handoff link; personal READ (my bookings) is available whenever the agent is.
     */
    @Bean(destroyMethod = "close") com.example.aiagent.tools.GatewayPersonalBookings personalBookings(AgentProperties properties,
            @Value("${checkinn.read-tools.gateway-origin:http://127.0.0.1:8080}") java.net.URI gatewayOrigin,
            @Value("${checkinn.read-tools.connect-timeout:PT3S}") java.time.Duration connectTimeout,
            @Value("${checkinn.agent-personal.max-concurrent-calls:10}") int maxConcurrentCalls) {
        return new com.example.aiagent.tools.GatewayPersonalBookings(gatewayOrigin, connectTimeout, properties.toolTimeout(), maxConcurrentCalls);
    }
    @Bean PublicAgentApplication publicAgentApplication(AgentProperties properties, LlmProviderAdapter provider,
            AgentOrchestrator orchestrator, ConversationStore store, Clock clock, MeterRegistry meters,
            com.example.aiagent.tools.PersonalBookings personalBookings, ToolRegistry registry) {
        var policy = new PolicyExecutor(registry);
        PersonalBookingFlows.RoomReads rooms = properties.write().createsBookings() ? (room, criteria, evidence, cancelled) ->
                policy.executeBookingRound(room, criteria, evidence, new TurnBudget(properties, cancelled)) : null;
        return new PublicAgentApplication(effective(properties, provider), orchestrator, store, clock,
                new PersonalBookingFlows(store, personalBookings, clock, meters, properties.write().enabled(), rooms));
    }
    /** v4: HYBRID requested without a usable Gemini provider (see ProviderConfiguration) runs as DETERMINISTIC. */
    static AgentProperties effective(AgentProperties properties, LlmProviderAdapter provider) {
        return provider instanceof UnavailableNluProvider ? properties.withNlu(AgentProperties.Nlu.DETERMINISTIC) : properties;
    }
}
