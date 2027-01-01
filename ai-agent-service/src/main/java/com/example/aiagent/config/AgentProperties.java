package com.example.aiagent.config;

import jakarta.validation.constraints.AssertTrue;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;
import java.time.Duration;

/** Approved turn limits. Selected Gemini additionally requires GeminiProperties/startup gates. No secret value is bound. */
@Validated
@ConfigurationProperties(prefix = "checkinn.agent", ignoreUnknownFields = false)
public record AgentProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("FAKE") Provider provider,
        @DefaultValue("fake-v1") String modelId,
        @DefaultValue("GEMINI_API_KEY") String apiKeyEnvironmentVariable,
        @DefaultValue("10s") Duration modelTimeout,
        @DefaultValue("10s") Duration toolTimeout,
        @DefaultValue("30s") Duration turnDeadline,
        @DefaultValue("6") int httpAttempts,
        @DefaultValue("6") int toolProposals,
        @DefaultValue("3") int modelRequests,
        @DefaultValue("2") int toolRounds,
        @DefaultValue("0") int automaticRetries,
        @DefaultValue("false") boolean logPayloads,
        @DefaultValue("DETERMINISTIC") Nlu nlu,
        @DefaultValue("IN_MEMORY") String conversationStore,
        @DefaultValue Write write) {
    /**
     * Phase 8 {@code checkinn.agent.write.enabled} (CHECKINN_AGENT_WRITE_ENABLED): the cancellation buttons/commands and the
     * {@code /booking} handoff link. Default false; Docker dev and run-hybrid-dev.ps1 set it true.
     */
    public record Write(@DefaultValue("false") boolean enabled,
                        /* CHECKINN_AGENT_BOOKING_CREATE_ENABLED: booking from a confirmation card; no effect unless {@code enabled}. */
                        @DefaultValue("false") boolean bookingEnabled) {
        @ConstructorBinding public Write {}
        public Write(boolean enabled) { this(enabled, false); }
        public boolean createsBookings() { return enabled && bookingEnabled; }
    }
    public enum Provider { FAKE, GEMINI, OPENAI }
    /**
     * Phase 4 NLU routing. DETERMINISTIC (default): regex grammar only, no model call on the public path. HYBRID: the
     * regex safety filter and fast path first; only an utterance the grammar could not fully interpret is sent (current
     * sentence only, phone/e-mail masked) to the v2 extraction contract, whose output is re-checked by code.
     */
    public enum Nlu { DETERMINISTIC, HYBRID }
    /**
     * Phase 5 step 1: where conversations live. IN_MEMORY (default) loses them on restart; REDIS keeps them in the CheckInn
     * Redis (single service instance only). Any other value, including other spellings, stops startup: never guessed.
     */
    public enum ConversationStoreType { IN_MEMORY, REDIS }

    @ConstructorBinding
    public AgentProperties {
        if (nlu == null) nlu = Nlu.DETERMINISTIC;
        if (conversationStore == null) conversationStore = ConversationStoreType.IN_MEMORY.name();
        if (write == null) write = new Write(false);
        if (!conversationStore.equals(ConversationStoreType.IN_MEMORY.name()) && !conversationStore.equals(ConversationStoreType.REDIS.name()))
            throw new IllegalArgumentException("checkinn.agent.conversation-store must be IN_MEMORY or REDIS");
    }

    /** Phase 5-7 shape: write disabled. */
    public AgentProperties(boolean enabled, Provider provider, String modelId, String apiKeyEnvironmentVariable,
                           Duration modelTimeout, Duration toolTimeout, Duration turnDeadline, int httpAttempts,
                           int toolProposals, int modelRequests, int toolRounds, int automaticRetries, boolean logPayloads, Nlu nlu,
                           String conversationStore) {
        this(enabled, provider, modelId, apiKeyEnvironmentVariable, modelTimeout, toolTimeout, turnDeadline, httpAttempts,
                toolProposals, modelRequests, toolRounds, automaticRetries, logPayloads, nlu, conversationStore, new Write(false));
    }

    /** Phase 4 shape: in-memory conversations. */
    public AgentProperties(boolean enabled, Provider provider, String modelId, String apiKeyEnvironmentVariable,
                           Duration modelTimeout, Duration toolTimeout, Duration turnDeadline, int httpAttempts,
                           int toolProposals, int modelRequests, int toolRounds, int automaticRetries, boolean logPayloads, Nlu nlu) {
        this(enabled, provider, modelId, apiKeyEnvironmentVariable, modelTimeout, toolTimeout, turnDeadline, httpAttempts,
                toolProposals, modelRequests, toolRounds, automaticRetries, logPayloads, nlu, ConversationStoreType.IN_MEMORY.name());
    }

    public ConversationStoreType conversationStoreType() { return ConversationStoreType.valueOf(conversationStore); }

    /** Pre-Phase-4 shape: deterministic NLU. */
    public AgentProperties(boolean enabled, Provider provider, String modelId, String apiKeyEnvironmentVariable,
                           Duration modelTimeout, Duration toolTimeout, Duration turnDeadline, int httpAttempts,
                           int toolProposals, int modelRequests, int toolRounds, int automaticRetries, boolean logPayloads) {
        this(enabled, provider, modelId, apiKeyEnvironmentVariable, modelTimeout, toolTimeout, turnDeadline, httpAttempts,
                toolProposals, modelRequests, toolRounds, automaticRetries, logPayloads, Nlu.DETERMINISTIC, ConversationStoreType.IN_MEMORY.name());
    }

    /** Same limits with another NLU mode. */
    public AgentProperties withNlu(Nlu mode) {
        return new AgentProperties(enabled, provider, modelId, apiKeyEnvironmentVariable, modelTimeout, toolTimeout, turnDeadline,
                httpAttempts, toolProposals, modelRequests, toolRounds, automaticRetries, logPayloads, mode, conversationStore, write);
    }

    @AssertTrue(message = "Agent configuration violates approved limits or provider/model selection")
    public boolean isWithinApprovedLimits() {
        return (provider == Provider.FAKE || provider == Provider.GEMINI && modelId != null && modelId.matches("gemini-[a-zA-Z0-9.-]{1,90}"))
                && modelId != null && modelId.matches("[A-Za-z0-9._/-]{1,100}")
                && apiKeyEnvironmentVariable != null && apiKeyEnvironmentVariable.matches("[A-Z][A-Z0-9_]{0,63}")
                && positive(modelTimeout) && positive(toolTimeout) && positive(turnDeadline)
                && toolTimeout.compareTo(Duration.ofSeconds(10)) <= 0
                && turnDeadline.compareTo(Duration.ofSeconds(30)) <= 0
                && modelTimeout.compareTo(turnDeadline) <= 0 && toolTimeout.compareTo(turnDeadline) <= 0
                && httpAttempts >= 1 && httpAttempts <= 6
                && toolProposals >= 1 && toolProposals <= 6
                && modelRequests >= 1 && modelRequests <= 3
                && toolRounds >= 1 && toolRounds <= 2 && automaticRetries == 0 && !logPayloads;
    }

    private static boolean positive(Duration value) {
        return value != null && !value.isNegative() && !value.isZero();
    }

    @Override public String toString() {
        return "AgentProperties[enabled=" + enabled + ", provider=" + provider + ", nlu=" + nlu + ", write=" + write.enabled() + ", payloadLogging=false]";
    }
}
