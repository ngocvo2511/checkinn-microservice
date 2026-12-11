package com.example.orderservice.resilience;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Runs provider calls through named breakers. While a breaker is open the call is not sent and {@code whenOpen}
 * answers instead, so callers keep their own "unavailable, retry later" outcome and the saga retries as usual.
 */
@Slf4j
@Component
public class CircuitBreakers {
    public static final String LISTING_CATALOG = "listing-catalog";
    public static final String USER_LOYALTY = "user-loyalty";

    private final CircuitBreakerRegistry registry;
    private final boolean enabled;

    public CircuitBreakers(CircuitBreakerRegistry registry,
                           @Value("${checkinn.resilience.circuit-breakers.enabled:true}") boolean enabled) {
        this.registry = registry;
        this.enabled = enabled;
        registry.getAllCircuitBreakers().forEach(CircuitBreakers::logTransitions);
        registry.getEventPublisher().onEntryAdded(event -> logTransitions(event.getAddedEntry()));
        log.info("Circuit breakers {}", enabled ? "enabled" : "disabled");
    }

    public static CircuitBreakers disabled() {
        return new CircuitBreakers(CircuitBreakerRegistry.ofDefaults(), false);
    }

    public <T> T call(String name, Supplier<T> attempt, Predicate<T> failedResult, Predicate<RuntimeException> failedError,
                      Supplier<T> whenOpen) {
        if (!enabled) return attempt.get();
        CircuitBreaker breaker = registry.circuitBreaker(name);
        try {
            breaker.acquirePermission();
        } catch (CallNotPermittedException rejected) {
            return whenOpen.get();
        }
        long started = System.nanoTime();
        T result;
        try {
            result = attempt.get();
        } catch (RuntimeException error) {
            long elapsed = System.nanoTime() - started;
            if (failedError.test(error)) breaker.onError(elapsed, TimeUnit.NANOSECONDS, error);
            else breaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
            throw error;
        }
        long elapsed = System.nanoTime() - started;
        if (failedResult.test(result)) breaker.onError(elapsed, TimeUnit.NANOSECONDS, new RemoteFailure());
        else breaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
        return result;
    }

    private static void logTransitions(CircuitBreaker breaker) {
        breaker.getEventPublisher().onStateTransition(event ->
                log.warn("Circuit breaker {} changed state {}", breaker.getName(), event.getStateTransition()));
    }

    static final class RemoteFailure extends RuntimeException {
        RemoteFailure() { super("Remote failure", null, false, false); }
    }
}
