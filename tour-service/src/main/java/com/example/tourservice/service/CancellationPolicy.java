package com.example.tourservice.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Optional;

/** Code-defined and versioned; the code and version are captured on each hold so later edits never change a sale. */
public enum CancellationPolicy {
    /** Full refund up to 7 days before start, half up to 2 days, then nothing. */
    TOUR_FLEX_V1("TOUR_FLEX", 1) {
        @Override
        long guestRefundable(long paid, long daysLeft) {
            if (daysLeft >= 7) return paid;
            if (daysLeft >= 2) return paid / 2;
            return 0;
        }
    },
    /** Full refund up to 14 days before start, then nothing. */
    TOUR_STRICT_V1("TOUR_STRICT", 1) {
        @Override
        long guestRefundable(long paid, long daysLeft) {
            return daysLeft >= 14 ? paid : 0;
        }
    };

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

    abstract long guestRefundable(long paid, long daysLeft);

    public long guestRefundable(long paid, LocalDate startDate, LocalDate today) {
        return guestRefundable(paid, ChronoUnit.DAYS.between(today, startDate));
    }

    public static Optional<CancellationPolicy> find(String code, int version) {
        return Arrays.stream(values()).filter(p -> p.code.equals(code) && p.version == version).findFirst();
    }

    public static Optional<CancellationPolicy> latest(String code) {
        return Arrays.stream(values()).filter(p -> p.code.equals(code)).reduce((a, b) -> a.version >= b.version ? a : b);
    }
}
