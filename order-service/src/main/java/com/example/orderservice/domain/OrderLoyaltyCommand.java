package com.example.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** A user-service loyalty command; user-service deduplicates on {@code "order:" + commandId}. */
@Getter
@Setter
@Entity
@Table(name = "order_loyalty_commands")
public class OrderLoyaltyCommand extends AuditedEntity {

    @Column(name = "command_id", nullable = false, updatable = false)
    private UUID commandId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "leg_id", updatable = false)
    private UUID legId;

    @Column(name = "refund_id", updatable = false)
    private UUID refundId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private LoyaltyCommandKind kind;

    @Column(name = "points", nullable = false)
    private long points;

    @Column(name = "amount", nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private LoyaltyCommandStatus status;

    @Column(name = "reservation_ref", length = 100)
    private String reservationRef;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "completed_at")
    private Instant completedAt;
}
