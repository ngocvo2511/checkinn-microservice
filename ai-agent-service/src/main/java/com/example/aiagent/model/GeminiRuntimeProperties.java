package com.example.aiagent.model;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Process-local opt-in for the controlled synthetic runtime. No public activation endpoint. */
@ConfigurationProperties(prefix = "checkinn.gemini-runtime", ignoreUnknownFields = false)
public record GeminiRuntimeProperties(@DefaultValue("false") boolean enabled,
                                      @DefaultValue("") String journal,
                                      @DefaultValue("false") boolean syntheticDiagnostics) { }
