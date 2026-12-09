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

/**
 * Returns money from a payment: a leg allocation's share, or the whole payment for a LATE_PAYMENT refund (no
 * allocation). The provider command id is UUIDv5(commandId, executionNo). Once {@code lastOutcome} is UNKNOWN the
 * refund is resolved only through RefundProvider.query with that provider command id, never a second execute;
 * executionNo grows only when an admin deliberately re-executes a FAILED refund.
 */
@Getter
@Setter
@Entity
@Table(name = "refunds")
public class Refund extends AuditedEntity {

    @Column(name = "command_id", nullable = false, updatable = false)
    private UUID commandId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "allocation_id", updatable = false)
    private UUID allocationId;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "execution_no", nullable = false)
    private int executionNo = 1;

    @Column(name = "amount", nullable = false, updatable = false)
    private long amount;

    @Column(name = "points_returned", nullable = false)
    private long pointsReturned;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, updatable = false, length = 32)
    private RefundReason reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 32)
    private RefundState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_outcome", length = 16)
    private RefundOutcome lastOutcome;

    @Column(name = "external_ref", length = 200)
    private String externalRef;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "retry_attempts", nullable = false)
    private int retryAttempts;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "previous_failure", length = 500)
    private String previousFailure;

    @Column(name = "reexecuted_at")
    private Instant reexecutedAt;

    @Column(name = "reexecuted_by")
    private UUID reexecutedBy;
}
