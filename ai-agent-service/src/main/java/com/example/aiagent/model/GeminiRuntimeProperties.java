package com.example.aiagent.model;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Process-local opt-in for the Gemini chat runtime. No public activation endpoint.
 * <ul>
 *   <li>{@code journal}: kept for the earlier controlled batches; the v4 chat runtime counts per day instead.</li>
 *   <li>{@code rpdLimit} ({@code AGENT_GEMINI_RPD_LIMIT}): requests per day of the key's model as shown in AI Studio;
 *       0 = unknown (WARN once, still counted, per-process exposure ceiling kept).</li>
 *   <li>{@code rpdWarnRatio} ({@code AGENT_GEMINI_RPD_WARN_RATIO}, default 0.8): one WARN per key/model/day.</li>
 *   <li>{@code rpdDirectory} ({@code AGENT_GEMINI_RPD_DIR}): counter files, must lie below {@code .local/}.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "checkinn.gemini-runtime", ignoreUnknownFields = false)
public record GeminiRuntimeProperties(@DefaultValue("false") boolean enabled,
                                      @DefaultValue("") String journal,
                                      @DefaultValue("false") boolean syntheticDiagnostics,
                                      @DefaultValue("0") int rpdLimit,
                                      @DefaultValue("0.8") double rpdWarnRatio,
                                      @DefaultValue(".local/gemini-rpd") String rpdDirectory) {
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public GeminiRuntimeProperties { }
    public GeminiRuntimeProperties(boolean enabled, String journal, boolean syntheticDiagnostics) {
        this(enabled, journal, syntheticDiagnostics, 0, 0.8, ".local/gemini-rpd");
    }
}
