package com.example.transportservice.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class CancellationPolicyTest {

    private final Instant departure = Instant.parse("2027-01-12T22:00:00Z");
    private final CancellationPolicy policy = CancellationPolicy.BUS_STANDARD_V1;

    @Test
    void refundsByTimeLeftBeforeDeparture() {
        assertThat(policy.guestRefundable(700_000, departure, departure.minus(Duration.ofHours(24)))).isEqualTo(700_000);
        assertThat(policy.guestRefundable(700_000, departure, departure.minus(Duration.ofHours(23)))).isEqualTo(350_000);
        assertThat(policy.guestRefundable(700_000, departure, departure.minus(Duration.ofHours(4)))).isEqualTo(350_000);
        assertThat(policy.guestRefundable(700_000, departure, departure.minus(Duration.ofHours(3)))).isZero();
    }

    @Test
    void capturedCodeAndVersionResolve() {
        assertThat(CancellationPolicy.find("BUS_STANDARD", 1)).contains(CancellationPolicy.BUS_STANDARD_V1);
        assertThat(CancellationPolicy.find("BUS_STANDARD", 2)).isEmpty();
    }
}
