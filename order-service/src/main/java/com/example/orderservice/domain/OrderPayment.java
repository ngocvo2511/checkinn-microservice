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

/** One VNPay attempt. At most one OPEN attempt per order (partial unique index). */
@Getter
@Setter
@Entity
@Table(name = "order_payments")
public class OrderPayment extends AuditedEntity {

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "txn_ref", nullable = false, updatable = false, length = 64)
    private String txnRef;

    @Column(name = "amount", nullable = false, updatable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 32)
    private PaymentState state;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "provider_transaction_no", length = 64)
    private String providerTransactionNo;

    @Column(name = "response_code", length = 16)
    private String responseCode;

    @Column(name = "transaction_status", length = 16)
    private String transactionStatus;

    @Column(name = "bank_code", length = 32)
    private String bankCode;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "late", nullable = false)
    private boolean late;

    @Column(name = "review_reason", length = 200)
    private String reviewReason;

    /** Null unless the provider reported a success for another amount; then what it captured, in VND. */
    @Column(name = "captured_amount")
    private Long capturedAmount;

    /** At most what the provider captured: a success for a smaller amount must not be refunded in full. */
    public long refundableAmount() {
        return capturedAmount == null ? amount : Math.min(amount, capturedAmount);
    }

    @Column(name = "resolution", length = 16)
    private String resolution;

    @Column(name = "resolution_note", length = 500)
    private String resolutionNote;

    @Column(name = "resolution_refund_id")
    private UUID resolutionRefundId;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by")
    private UUID resolvedBy;
}
