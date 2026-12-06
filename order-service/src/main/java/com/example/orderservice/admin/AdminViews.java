package com.example.orderservice.admin;

import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.RefundState;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Admin response shapes of api-contract section 5. */
public final class AdminViews {

    private AdminViews() {
    }

    public enum AttentionReason {
        COMPENSATION_STUCK, CONFIRM_STUCK, REFUND_FAILED, REFUND_REVIEW_REQUIRED, PAYMENT_REVIEW_REQUIRED
    }

    public record RefundPayment(UUID paymentId, Instant paidAt, long amount, String providerTransactionNo) {}

    public record AdminRefundItem(UUID requestId, UUID refundId, UUID orderId, UUID legId, UUID ownerUserId, long amount,
                                  String currency, RefundReason reason, ManualRefundState state, RefundState refundState,
                                  String externalRef, String failureReason, RefundPayment payment, Instant createdAt,
                                  Instant decidedAt, UUID decidedBy) {}

    public record AdminAttentionOrder(UUID orderId, UUID ownerUserId, String title, OrderState state,
                                      List<AttentionReason> reasons, String reviewReason, long netAmount,
                                      long refundedAmount, long openRefundAmount, Instant updatedAt) {}

    public record SucceedRequest(String externalRef) {}

    public record FailRequest(String reason) {}
}
