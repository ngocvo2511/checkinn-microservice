package com.example.orderservice.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** A provider command written in the same transaction as the state change that implies it. */
@Getter
@Setter
@Entity
@Table(name = "saga_outbox")
public class SagaOutboxEntry extends AuditedEntity {

    @Column(name = "command_id", nullable = false, updatable = false)
    private UUID commandId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "leg_id", nullable = false, updatable = false)
    private UUID legId;

    @Enumerated(EnumType.STRING)
    @Column(name = "step", nullable = false, updatable = false, length = 16)
    private SagaStep step;

    @Column(name = "generation", nullable = false, updatable = false)
    private int generation = 1;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private JsonNode payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OutboxStatus status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "outcome", length = 64)
    private String outcome;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "outcome_payload", columnDefinition = "jsonb")
    private JsonNode outcomePayload;

    @Column(name = "completed_at")
    private Instant completedAt;
}
