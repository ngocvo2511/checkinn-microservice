package com.example.orderservice.admin;

import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PaymentState;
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
        COMPENSATION_STUCK, CONFIRM_STUCK, REFUND_FAILED, REFUND_REVIEW_REQUIRED, PAYMENT_REVIEW_REQUIRED,
        GUEST_CANCEL_STUCK, PROVIDER_CANCELLED_WHILE_CONFIRMING, LOYALTY_REVIEW_REQUIRED
    }

    public enum PaymentResolution {
        CONFIRM_PAID, REFUND
    }

    public record RefundPayment(UUID paymentId, Instant paidAt, long amount, String providerTransactionNo) {}

    public record AdminRefundItem(UUID requestId, UUID refundId, UUID orderId, UUID legId, UUID ownerUserId, long amount,
                                  String currency, RefundReason reason, ManualRefundState state, RefundState refundState,
                                  String externalRef, String failureReason, RefundPayment payment, int executionNo,
                                  Instant createdAt,
                                  Instant decidedAt, UUID decidedBy) {}

    public record AdminAttentionOrder(UUID orderId, UUID ownerUserId, String title, OrderState state,
                                      List<AttentionReason> reasons, String reviewReason, long netAmount,
                                      long refundedAmount, long openRefundAmount, Instant updatedAt) {}

    public record SucceedRequest(String externalRef) {}

    public record FailRequest(String reason) {}

    public record ResolvePaymentRequest(String resolution, String note) {}

    public record AdminPaymentResolution(UUID orderId, UUID paymentId, PaymentResolution resolution, String note,
                                         UUID refundId, Instant resolvedAt, UUID resolvedBy, PaymentState paymentState,
                                         boolean late, OrderState orderState, boolean reviewCleared) {}

    public record ReexecuteRefundRequest(Integer executionNo) {}

    public record AdminRefundExecution(UUID refundId, UUID orderId, UUID legId, long amount, String currency,
                                       RefundReason reason, RefundState state, int executionNo, String previousFailure,
                                       Instant reexecutedAt, UUID reexecutedBy, boolean reviewCleared) {}

    public record AdminLoyaltyCommand(UUID commandId, LoyaltyCommandKind kind, UUID legId, UUID refundId, long points,
                                      int attempts, String lastError) {}

    public record AdminLoyaltyRedrive(UUID orderId, List<AdminLoyaltyCommand> commands, boolean reviewCleared) {}

    public record AcknowledgeRequest(String note) {}

    public record AdminAttentionAck(UUID orderId, List<AttentionReason> acknowledged, List<UUID> legIds, String note,
                                    Instant acknowledgedAt, UUID acknowledgedBy, boolean reviewCleared) {}
}
