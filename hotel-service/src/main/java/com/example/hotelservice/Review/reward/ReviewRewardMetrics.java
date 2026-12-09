package com.example.hotelservice.Review.reward;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

@Component
public class ReviewRewardMetrics {
    public static final String COUNTER = "hotel.review_rewards";
    public static final String STALE_GAUGE = "hotel.review_rewards.pending_stale";
    private static final Duration STALE_AFTER = Duration.ofHours(1);

    private final MeterRegistry registry;

    public ReviewRewardMetrics(MeterRegistry registry, ReviewRewardTaskRepository tasks) {
        this.registry = registry;
        Clock clock = Clock.systemUTC();
        Gauge.builder(STALE_GAUGE, tasks, repo -> repo.countPendingCreatedBefore(clock.instant().minus(STALE_AFTER)))
                .description("PENDING review reward tasks older than one hour")
                .register(registry);
    }

    public void record(ReviewRewardKind kind, String result) {
        registry.counter(COUNTER, "kind", kind.name(), "result", result).increment();
    }
}
