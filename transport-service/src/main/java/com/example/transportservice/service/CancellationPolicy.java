package com.example.transportservice.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;

/** Code-defined and versioned; the code and version are captured on each hold so later edits never change a sale. */
public enum CancellationPolicy {
    BUS_STANDARD_V1("BUS_STANDARD", 1);

    private final String code;
    private final int version;

    CancellationPolicy(String code, int version) {
        this.code = code;
        this.version = version;
    }

    public String code() {
        return code;
    }

    public int version() {
        return version;
    }

    public static CancellationPolicy current() {
        return BUS_STANDARD_V1;
    }

    public static Optional<CancellationPolicy> find(String code, int version) {
        return Arrays.stream(values()).filter(p -> p.code.equals(code) && p.version == version).findFirst();
    }

    /** Full refund up to 24 h before departure, half up to 4 h, then nothing. */
    public long guestRefundable(long paid, Instant departureAt, Instant now) {
        Duration left = Duration.between(now, departureAt);
        if (left.compareTo(Duration.ofHours(24)) >= 0) return paid;
        if (left.compareTo(Duration.ofHours(4)) >= 0) return paid / 2;
        return 0;
    }
}
