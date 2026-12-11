package com.example.bookingservice.resilience;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;

/**
 * Runs remote calls through named breakers. Classification is done here rather than in the breaker config so the
 * same rules apply to REST, Feign and Redis, and so a result (an HTTP 5xx response object) can count as a failure.
 */
@Slf4j
@Component
public class CircuitBreakers {
    public static final String HOTEL_CATALOG = "hotel-catalog";
    public static final String HOTEL_INVENTORY = "hotel-inventory";
    public static final String USER_LOYALTY = "user-loyalty";
    public static final String HOLD_ADMISSION_STORE = "hold-admission-store";

    @FunctionalInterface
    public interface IoSupplier<T> {
        T get() throws IOException;
    }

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

    public boolean enabled() { return enabled; }

    public <T> T call(String name, Supplier<T> work) {
        return call(name, work, result -> false);
    }

    public <T> T call(String name, Supplier<T> work, Predicate<T> failedResult) {
        if (!enabled) return work.get();
        CircuitBreaker breaker = admit(name);
        long started = System.nanoTime();
        T result;
        try {
            result = work.get();
        } catch (RuntimeException | Error error) {
            RuntimeException outage = asTransportFailure(error);
            record(breaker, started, outage == null ? error : outage);
            if (outage != null) throw outage;
            throw error;
        }
        recordResult(breaker, started, failedResult.test(result));
        return result;
    }

    /** Callers already treat {@link ResourceAccessException} as "retry later"; a missing instance is the same outage. */
    private static RuntimeException asTransportFailure(Throwable error) {
        if (!RemoteFailures.isMissingInstance(error)) return null;
        ResourceAccessException failure = new ResourceAccessException(error.getMessage());
        failure.initCause(error);
        return failure;
    }

    public <T> T callIo(String name, IoSupplier<T> work, Predicate<T> failedResult) throws IOException {
        if (!enabled) return work.get();
        CircuitBreaker breaker;
        try {
            breaker = admit(name);
        } catch (CircuitOpenException open) {
            throw new IOException(open.getMessage(), open);
        }
        long started = System.nanoTime();
        T result;
        try {
            result = work.get();
        } catch (IOException | RuntimeException | Error error) {
            record(breaker, started, error);
            throw error;
        }
        recordResult(breaker, started, failedResult.test(result));
        return result;
    }

    private CircuitBreaker admit(String name) {
        CircuitBreaker breaker = registry.circuitBreaker(name);
        try {
            breaker.acquirePermission();
        } catch (CallNotPermittedException rejected) {
            throw new CircuitOpenException(name, openDuration(breaker));
        }
        return breaker;
    }

    private static void record(CircuitBreaker breaker, long started, Throwable error) {
        long elapsed = System.nanoTime() - started;
        if (RemoteFailures.isFailure(error)) breaker.onError(elapsed, TimeUnit.NANOSECONDS, error);
        else breaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
    }

    private static void recordResult(CircuitBreaker breaker, long started, boolean failed) {
        long elapsed = System.nanoTime() - started;
        if (failed) breaker.onError(elapsed, TimeUnit.NANOSECONDS, new RemoteServerError());
        else breaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
    }

    static Duration openDuration(CircuitBreaker breaker) {
        return Duration.ofMillis(breaker.getCircuitBreakerConfig().getWaitIntervalFunctionInOpenState().apply(1));
    }

    private static void logTransitions(CircuitBreaker breaker) {
        breaker.getEventPublisher().onStateTransition(event ->
                log.warn("Circuit breaker {} changed state {}", breaker.getName(), event.getStateTransition()));
    }

    static final class RemoteServerError extends RuntimeException {
        RemoteServerError() { super("Remote server error", null, false, false); }
    }
}
