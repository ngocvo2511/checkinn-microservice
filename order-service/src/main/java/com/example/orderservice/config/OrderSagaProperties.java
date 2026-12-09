package com.example.orderservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * holdingDeadline: how long a new or replacing order may stay HOLDING before it is abandoned.
 * expiryMargin: subtracted from the earliest hold expiry so payment closes before any provider hold lapses (D6).
 * maxAttempts/retryBase/retryMax: backoff for provider calls whose outcome is unknown; the same command id is resent.
 * lease: how long a claimed outbox row is hidden from other dispatchers; must exceed the gRPC deadline.
 */
@ConfigurationProperties(prefix = "order.saga")
public record OrderSagaProperties(
        @DefaultValue("10m") Duration holdingDeadline,
        @DefaultValue("2m") Duration expiryMargin,
        @DefaultValue("10") int maxAttempts,
        @DefaultValue("2s") Duration retryBase,
        @DefaultValue("5m") Duration retryMax,
        @DefaultValue("60s") Duration lease,
        @DefaultValue("50") int batchSize) {

    public OrderSagaProperties {
        if (maxAttempts < 1 || batchSize < 1) throw new IllegalArgumentException("order.saga attempts and batch size must be positive");
    }

    public static OrderSagaProperties defaults() {
        return new OrderSagaProperties(Duration.ofMinutes(10), Duration.ofMinutes(2), 10, Duration.ofSeconds(2),
                Duration.ofMinutes(5), Duration.ofSeconds(60), 50);
    }

    public Duration backoff(int attempts) {
        int exponent = Math.max(0, Math.min(attempts - 1, 20));
        Duration delay = retryBase.multipliedBy(1L << exponent);
        return delay.compareTo(retryMax) > 0 ? retryMax : delay;
    }
}
