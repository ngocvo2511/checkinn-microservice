package com.example.aiagent.model;

import dev.langchain4j.http.client.SuccessfulHttpResponse;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

/**
 * v5 offline start-up smoke only: the production {@link ProviderConfiguration} wiring (gates, RPD accounting, adapter)
 * with a synthetic key and a synthetic transport. Never reads an environment variable, never reaches the provider.
 */
public final class OfflineSmokeProviderConfiguration extends ProviderConfiguration {
    public static final String SYNTHETIC_KEY = "synthetic-smoke-key-never-a-real-key-0005";
    private final UnaryOperator<String> modelText;
    public final AtomicInteger exchanges = new AtomicInteger();
    public final java.util.List<String> keyVariablesRequested = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** @param modelText model text (a v2 extraction JSON) for the request body sent to the synthetic transport */
    public OfflineSmokeProviderConfiguration(GeminiRuntimeProperties runtime, UnaryOperator<String> modelText) {
        super(runtime);
        this.modelText = modelText;
    }
    @Override String apiKey(String variable) { keyVariablesRequested.add(variable); return SYNTHETIC_KEY; }
    @Override GeminiLlmProviderAdapter.Exchange exchange() {
        return (wire, control, timeout) -> {
            exchanges.incrementAndGet();
            String text = com.fasterxml.jackson.databind.node.TextNode.valueOf(modelText.apply(wire.body())).toString();
            return SuccessfulHttpResponse.builder().statusCode(200).body(GeminiProviderTest.response("[{\"text\":" + text + "}]")).build();
        };
    }
}
