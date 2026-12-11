package com.example.bookingservice.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;

public final class TestBreakers {
    private TestBreakers() {}

    public static CircuitBreakers disabled() {
        return new CircuitBreakers(CircuitBreakerRegistry.ofDefaults(), false);
    }

    /** Same thresholds as application.yml: window 20, minimum 10 calls, 50 % failures, 15 s open, 3 half-open calls. */
    public static CircuitBreakers enabled() {
        return new CircuitBreakers(registry(), true);
    }

    public static CircuitBreakerRegistry registry() {
        return CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20).minimumNumberOfCalls(10).failureRateThreshold(50)
                .slowCallDurationThreshold(Duration.ofSeconds(3)).slowCallRateThreshold(80)
                .waitDurationInOpenState(Duration.ofSeconds(15)).permittedNumberOfCallsInHalfOpenState(3)
                .build());
    }
}
