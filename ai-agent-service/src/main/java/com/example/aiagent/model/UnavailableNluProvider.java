package com.example.aiagent.model;

import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

/**
 * No model for this process: AGENT_NLU=DETERMINISTIC (reason DISABLED), or v4: AGENT_NLU=HYBRID was requested but the Gemini
 * provider could not be built (no key, or a configuration gate not met). The service still starts; the orchestration
 * configuration switches the NLU to DETERMINISTIC (regex only) and this adapter refuses every model call as DISABLED, so nothing reaches the network.
 */
public final class UnavailableNluProvider implements LlmProviderAdapter {
    private final ProviderException.Category reason;
    public UnavailableNluProvider(ProviderException.Category reason) { this.reason = reason; }
    public ProviderException.Category reason() { return reason; }
    @Override public ChatResponse generate(ChatRequest request, CallControl control) {
        throw new ProviderException(ProviderException.Category.DISABLED);
    }
}
