package com.example.aiagent.tools;

import java.util.Objects;

/**
 * Phase 8: the verified bearer token of the HTTP request being handled, passed by value to the personal booking calls of
 * that request only. Never stored (no field of conversation state, Redis, cache or static), never logged, never put in a
 * metric, trace attribute, exception message, response or prompt. {@link #toString()} is redacted; the value is readable
 * only inside this package, where it becomes the {@code Authorization} header of one gateway exchange.
 */
public final class UserBearer {
    private final String token;
    private UserBearer(String token) { this.token = token; }

    /** From {@code Jwt.getTokenValue()} of the authenticated request; the JWT filter already verified signature and session. */
    public static UserBearer of(String token) {
        if (token == null || token.isBlank() || token.length() > 8192 || token.chars().anyMatch(c -> c <= ' ' || c > '~'))
            throw new IllegalArgumentException("Invalid bearer");
        return new UserBearer(token);
    }

    String header() { return "Bearer " + token; }

    @Override public String toString() { return "UserBearer[redacted]"; }
    @Override public boolean equals(Object other) { return this == other; }
    @Override public int hashCode() { return Objects.hashCode(System.identityHashCode(this)); }
}
