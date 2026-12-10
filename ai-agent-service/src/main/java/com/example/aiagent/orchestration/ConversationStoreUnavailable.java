package com.example.aiagent.orchestration;

/**
 * Typed conversation-store dependency failure (Redis timeout, lost connection, script error). Mapped to HTTP 503
 * {@code DEPENDENCY_UNAVAILABLE}; never a 2xx, never NOT_FOUND and never a silent fallback to process memory.
 * Carries a fixed category only: no key, conversation ID, owner, state or driver message.
 */
public final class ConversationStoreUnavailable extends RuntimeException {
    private final String category;
    ConversationStoreUnavailable(String category) { super(category, null, false, false); this.category = category; }
    public String category() { return category; }
}
