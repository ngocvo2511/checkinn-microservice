package com.example.bookingservice.admission;

import com.example.bookingservice.resilience.TestBreakers;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;

public final class TestAdmission {
    private TestAdmission() {}

    public static HoldAdmission disabled() {
        return new HoldAdmission(new InMemoryLockStore(), TestBreakers.disabled(), new SimpleMeterRegistry(), false,
                Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(1));
    }
}
