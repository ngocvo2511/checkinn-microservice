package com.example.tourservice.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class CancellationPolicyTest {

    private final LocalDate start = LocalDate.of(2027, 3, 20);

    @Test
    void flexRefundsFullHalfThenNothing() {
        var flex = CancellationPolicy.TOUR_FLEX_V1;
        assertThat(flex.guestRefundable(1_000_000, start, start.minusDays(7))).isEqualTo(1_000_000);
        assertThat(flex.guestRefundable(1_000_000, start, start.minusDays(6))).isEqualTo(500_000);
        assertThat(flex.guestRefundable(1_000_000, start, start.minusDays(2))).isEqualTo(500_000);
        assertThat(flex.guestRefundable(1_000_000, start, start.minusDays(1))).isZero();
    }

    @Test
    void strictRefundsOnlyTwoWeeksAhead() {
        var strict = CancellationPolicy.TOUR_STRICT_V1;
        assertThat(strict.guestRefundable(1_000_000, start, start.minusDays(14))).isEqualTo(1_000_000);
        assertThat(strict.guestRefundable(1_000_000, start, start.minusDays(13))).isZero();
    }

    @Test
    void policiesResolveByCode() {
        assertThat(CancellationPolicy.latest("TOUR_STRICT")).contains(CancellationPolicy.TOUR_STRICT_V1);
        assertThat(CancellationPolicy.latest("BUS_STANDARD")).isEmpty();
    }
}
