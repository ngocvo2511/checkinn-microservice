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

/** Admin queue behind ManualRefundProvider, keyed by the provider command id of one execution so execute is idempotent. */
@Getter
@Setter
@Entity
@Table(name = "manual_refund_requests")
public class ManualRefundRequest extends AuditedEntity {

    @Column(name = "command_id", nullable = false, updatable = false)
    private UUID commandId;

    @Column(name = "refund_id", nullable = false, updatable = false)
    private UUID refundId;

    @Column(name = "execution_no", nullable = false, updatable = false)
    private int executionNo;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "amount", nullable = false, updatable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private ManualRefundState state;

    @Column(name = "external_ref", length = 200)
    private String externalRef;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;
}
