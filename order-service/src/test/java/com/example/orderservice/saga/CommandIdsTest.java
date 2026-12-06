package com.example.orderservice.saga;

import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.SagaStep;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CommandIdsTest {

    @Test
    void matchesTheRfc4122Version5Algorithm() {
        UUID dns = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
        assertThat(CommandIds.v5(dns, "www.example.com")).isEqualTo(UUID.fromString("2ed6657d-e927-568b-95e1-2665a8aea6a2"));
    }

    @Test
    void legCommandsAreDeterministicAndVersion5() {
        UUID leg = UUID.fromString("7b0c5f9e-1d2a-4c3b-8e4f-5a6b7c8d9e0f");
        UUID id = CommandIds.legCommand(leg, SagaStep.HOLD, 1);
        assertThat(CommandIds.legCommand(leg, SagaStep.HOLD, 1)).isEqualTo(id);
        assertThat(id.version()).isEqualTo(5);
        assertThat(id.variant()).isEqualTo(2);
    }

    @Test
    void stepGenerationAndLegEachChangeTheId() {
        UUID leg = UUID.randomUUID();
        Set<UUID> ids = new HashSet<>();
        for (SagaStep step : SagaStep.values()) {
            ids.add(CommandIds.legCommand(leg, step, 1));
            ids.add(CommandIds.legCommand(leg, step, 2));
            ids.add(CommandIds.legCommand(UUID.randomUUID(), step, 1));
        }
        assertThat(ids).hasSize(SagaStep.values().length * 3);
    }

    @Test
    void refundIdsAreKeyedByTargetAndReason() {
        UUID allocation = UUID.randomUUID();
        assertThat(CommandIds.refund(allocation, RefundReason.COMPENSATION)).isEqualTo(CommandIds.refund(allocation, RefundReason.COMPENSATION))
                .isNotEqualTo(CommandIds.refund(allocation, RefundReason.CONFIRM_FAILED));
    }
}
