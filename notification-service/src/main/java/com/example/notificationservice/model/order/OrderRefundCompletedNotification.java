package com.example.notificationservice.model.order;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

/**
 * Routing key order.refund.completed. Sent when a refund reaches SUCCEEDED. leg is null for a whole-payment
 * refund (late payment). reason is GUEST_CANCEL, PROVIDER_CANCELLED, COMPENSATION, CONFIRM_FAILED or LATE_PAYMENT.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderRefundCompletedNotification(
        String eventId,
        String eventType,
        Instant occurredAt,
        String orderId,
        String userId,
        String userEmail,
        String userName,
        String orderTitle,
        String refundId,
        OrderLegLine leg,
        String reason,
        String currency,
        long amount,
        long pointsReturned,
        String externalRef,
        Instant completedAt) {}
