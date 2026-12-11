package com.example.bookingservice.resilience;

import java.time.Duration;
import java.util.Optional;
import org.springframework.web.client.ResourceAccessException;

/**
 * The call was rejected by an open breaker and never sent. It is an I/O-style {@link ResourceAccessException} on
 * purpose: every existing caller already treats that as "dependency unavailable, retry later", so recovery jobs
 * defer instead of recording a final failure.
 */
public class CircuitOpenException extends ResourceAccessException {
    private final String breaker;
    private final Duration retryAfter;

    public CircuitOpenException(String breaker, Duration retryAfter) {
        super("Circuit breaker " + breaker + " is open");
        this.breaker = breaker;
        this.retryAfter = retryAfter;
    }

    public String breaker() { return breaker; }

    public Duration retryAfter() { return retryAfter; }

    public DependencyUnavailableException toResponse() {
        return new DependencyUnavailableException(retryAfter);
    }

    public static Optional<CircuitOpenException> in(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CircuitOpenException open) return Optional.of(open);
        }
        return Optional.empty();
    }
}
