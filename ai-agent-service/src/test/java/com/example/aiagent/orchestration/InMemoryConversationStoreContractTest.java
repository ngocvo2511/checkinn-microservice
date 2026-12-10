package com.example.aiagent.orchestration;

import java.time.Duration;

/** Shared store contract against the in-memory store (always runs). */
class InMemoryConversationStoreContractTest extends ConversationStoreContract {
    @Override ConversationStore freshStore(int capacity) { return new InMemoryConversationStore(clock, Duration.ofMinutes(30), capacity); }
    @Override long generation(ConversationStore s, String id) { return ((InMemoryConversationStore) s).ingressGeneration(id); }
    @Override boolean pending(ConversationStore s, String id) { return ((InMemoryConversationStore) s).messagePending(id); }
}
