package com.example.aiagent.model;

import java.time.Duration;

/**
 * Accounting of the runtime Gemini path, called by {@link GeminiLlmProviderAdapter} around each wire request.
 * <ul>
 *   <li>{@link GeminiRuntimeBudget}: the durable one-batch journal of the live-evaluation harness and the earlier
 *       controlled sessions (60 requests, one hour, any failure closes the batch).</li>
 *   <li>{@link GeminiDailyQuota}: the chat runtime (v4): requests per Pacific day per key fingerprint and model; a
 *       failure affects only its own turn, except a quota answer from Google, which stops calls until the next day.</li>
 * </ul>
 */
interface GeminiRuntimeAccounting extends AutoCloseable {
    /**
     * Admits one wire request right before it is sent (counted even if it later fails); throws BUDGET_EXCEEDED otherwise.
     * {@code tokenBound} is the request's own provable token upper bound: wire bytes + 1024 framing + max output tokens.
     */
    void reserve(LlmProviderAdapter.CallControl control, long tokenBound);
    /** Known usage of the admitted request. */
    void complete(int input, int output, int total);
    /** Raw successful response (diagnostics only). */
    void response(String raw);
    /** Upper bound for the request timeout. */
    Duration remaining();
    /** The call failed with this category (after or before dispatch). */
    void failed(ProviderException.Category category);
    /** End of the call on this thread, success or failure. */
    default void release() { }
    @Override void close();
}
