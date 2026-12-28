package com.example.hotelservice.Hotel.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RejectionReasonTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void refusesAMissingReason(String reason) {
        assertThatThrownBy(() -> RejectionReason.require(reason))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Cần lý do từ chối (1–1000 ký tự)");
    }

    @Test
    void acceptsOneToOneThousandCharactersAfterTrimming() {
        assertThat(RejectionReason.require("a")).isEqualTo("a");
        assertThat(RejectionReason.require("  " + "a".repeat(1000) + "  ")).isEqualTo("a".repeat(1000));
        assertThatThrownBy(() -> RejectionReason.require("a".repeat(1001))).isInstanceOf(IllegalArgumentException.class);
    }
}
