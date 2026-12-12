package com.example.bookingservice.resilience;

import java.time.Duration;

final class RetryAfter {
    private RetryAfter() {}

    static long seconds(Duration wait) {
        if (wait == null || wait.isNegative() || wait.isZero()) return 1;
        long millis = wait.toMillis();
        return Math.max(1, (millis + 999) / 1000);
    }
}
