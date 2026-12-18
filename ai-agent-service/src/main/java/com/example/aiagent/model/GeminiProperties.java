package com.example.aiagent.model;

import com.example.aiagent.config.AgentProperties;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Operator-only configuration. Attestations are NOT substitutes for external project verification. */
@ConfigurationProperties(prefix = "checkinn.gemini", ignoreUnknownFields = false)
public record GeminiProperties(
        @DefaultValue("false") boolean liveEnabled,
        @DefaultValue("false") boolean syntheticOnly,
        @DefaultValue("") String reviewedModelId,
        @DefaultValue("NOT_VERIFIED") Verification modelVerification,
        @DefaultValue("NOT_VERIFIED") Verification accountRegionFreeTierVerification,
        @DefaultValue("NOT_VERIFIED") Verification dataTermsVerification,
        @DefaultValue("NOT_VERIFIED") Verification quotaBillingVerification,
        @DefaultValue("NOT_VERIFIED") Verification transportAcceptance,
        @DefaultValue("0") int maxInputTokens,
        @DefaultValue("0") int maxOutputTokens,
        @DefaultValue("0") int maxRunRequests,
        @DefaultValue("0") int maxProcessRequests,
        @DefaultValue("0") int maxConcurrentRequests,
        @DefaultValue("0") BigDecimal maxExposureUsd,
        @DefaultValue("0") BigDecimal inputUsdPerMillionUpperBound,
        @DefaultValue("0") BigDecimal outputUsdPerMillionUpperBound) {
    public enum Verification { NOT_VERIFIED, VERIFIED, OPERATOR_CONFIRMED }
    void validateFirstCall(AgentProperties agent) {
        if (!agent.enabled() || agent.provider() != AgentProperties.Provider.GEMINI || !agent.isWithinApprovedLimits()
                || !GeminiSmokeApproval.MODEL.equals(agent.modelId()) || !agent.modelId().equals(reviewedModelId)
                || !"GEMINI_API_KEY".equals(agent.apiKeyEnvironmentVariable())
                || !liveEnabled || !syntheticOnly || modelVerification != Verification.VERIFIED
                || accountRegionFreeTierVerification != Verification.OPERATOR_CONFIRMED
                || dataTermsVerification != Verification.OPERATOR_CONFIRMED || quotaBillingVerification != Verification.OPERATOR_CONFIRMED
                || transportAcceptance != Verification.NOT_VERIFIED || !validBudgets()
                || maxInputTokens != 8192 || maxOutputTokens != 128 || maxRunRequests != 1 || maxProcessRequests != 1
                || maxExposureUsd.compareTo(new BigDecimal("0.01")) != 0
                || agent.modelTimeout().compareTo(java.time.Duration.ofSeconds(10)) > 0
                || inputUsdPerMillionUpperBound.compareTo(BigDecimal.ONE) != 0
                || outputUsdPerMillionUpperBound.compareTo(new BigDecimal("3")) != 0
                || reservation().compareTo(maxExposureUsd) > 0)
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
    }
    public void validate(AgentProperties agent) {
        if (!agent.enabled() || agent.provider() != AgentProperties.Provider.GEMINI || !agent.isWithinApprovedLimits()
                || !liveEnabled || !syntheticOnly || !agent.modelId().equals(reviewedModelId)
                || modelVerification != Verification.VERIFIED || accountRegionFreeTierVerification != Verification.VERIFIED
                || dataTermsVerification != Verification.VERIFIED || quotaBillingVerification != Verification.VERIFIED
                || transportAcceptance != Verification.VERIFIED || !validBudgets())
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
    }
    /**
     * Phase 10 step 4 v4-r4 (decision 2026-12-18): the runtime input cap is exactly 32768 tokens (was 16384). The admission
     * bound is unchanged (UTF-8 wire bytes + 1024 framing tokens); every request is also capped at
     * {@link GeminiLlmProviderAdapter#MAX_WIRE_BYTES} so the prompt cannot grow without limit.
     */
    public static final int RUNTIME_INPUT_TOKENS = 32768;
    public boolean validBudgets() {
        return maxInputTokens >= 1024 && maxInputTokens <= RUNTIME_INPUT_TOKENS && maxOutputTokens >= 1 && maxOutputTokens <= 1024
                && maxRunRequests >= 1 && maxRunRequests <= 3 && maxProcessRequests >= maxRunRequests && maxProcessRequests <= 9
                && maxConcurrentRequests == 1 && positive(maxExposureUsd) && maxExposureUsd.compareTo(BigDecimal.ONE) <= 0
                && positive(inputUsdPerMillionUpperBound) && positive(outputUsdPerMillionUpperBound)
                && inputUsdPerMillionUpperBound.compareTo(new BigDecimal("1000")) <= 0
                && outputUsdPerMillionUpperBound.compareTo(new BigDecimal("1000")) <= 0;
    }
    void validateRuntime(AgentProperties agent) { validateRuntime(agent, java.util.Set.of(GeminiSmokeApproval.MODEL)); }
    /**
     * Same gates; {@code models} is the reviewed runtime allowlist. Production wiring passes only the pinned model; the
     * opt-in local live-evaluation harness may pass {@link GeminiLlmProviderAdapter#EVALUATION_MODELS}.
     */
    void validateRuntime(AgentProperties agent, java.util.Set<String> models) {
        // Retain all existing verification/privacy gates; only the batch-wide request ceiling differs.
        new GeminiProperties(liveEnabled, syntheticOnly, reviewedModelId, modelVerification,
                accountRegionFreeTierVerification, dataTermsVerification, quotaBillingVerification, transportAcceptance,
                maxInputTokens, maxOutputTokens, maxRunRequests, Math.min(maxProcessRequests, 9), maxConcurrentRequests,
                maxExposureUsd, inputUsdPerMillionUpperBound, outputUsdPerMillionUpperBound).validate(agent);
        if (!GeminiLlmProviderAdapter.EVALUATION_MODELS.containsAll(models) || !models.contains(agent.modelId()) || maxInputTokens != RUNTIME_INPUT_TOKENS || maxOutputTokens != 1024
                || maxProcessRequests < maxRunRequests || maxProcessRequests > 60
                || agent.modelTimeout().compareTo(java.time.Duration.ofSeconds(10)) > 0)
            throw new ProviderException(ProviderException.Category.CONFIGURATION);
    }
    BigDecimal reservation() {
        return inputUsdPerMillionUpperBound.multiply(BigDecimal.valueOf(maxInputTokens))
                .add(outputUsdPerMillionUpperBound.multiply(BigDecimal.valueOf(maxOutputTokens)))
                .divide(BigDecimal.valueOf(1_000_000));
    }
    private static boolean positive(BigDecimal value) { return value != null && value.signum() > 0; }
    @Override public String toString() { return "GeminiProperties[liveEnabled=" + liveEnabled + ", payloads=omitted]"; }
}
