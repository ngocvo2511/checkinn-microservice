package com.example.aiagent.model;

/** Fixed messages only: never retain raw SDK errors, provider bodies or credentials. */
public final class ProviderException extends RuntimeException {
    public enum Category { DISABLED, CONFIGURATION, SYNTHETIC_BOUNDARY, BUDGET_EXCEEDED,
        TIMEOUT, PROVIDER_TIMEOUT, CANCELLED, UNAVAILABLE, MALFORMED_RESPONSE, SAFETY_REFUSAL,
        QUOTA_EXCEEDED, UNKNOWN_USAGE, UNSUPPORTED_PROTOCOL }
    private final Category category;
    private final int httpStatus;
    public ProviderException(Category category) { this(category, 0); }
    /** @param httpStatus the provider's HTTP status, or 0 when no error status was received; never part of the message */
    public ProviderException(Category category, int httpStatus) {
        super("Model call rejected: " + category.name());
        this.category = category; this.httpStatus = httpStatus;
    }
    public Category category() { return category; }
    public int httpStatus() { return httpStatus; }
}
