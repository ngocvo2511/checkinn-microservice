package com.example.notificationservice.model.order;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.List;

/**
 * Routing key order.confirmed. Sent once when an order reaches CONFIRMED or PARTIALLY_CONFIRMED; for a partial
 * confirmation the failed optional legs are listed with state CONFIRM_FAILED and refundAmount covers them.
 * userEmail/userName are the checkout contact snapshot, the same recipient source as booking emails.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderConfirmedNotification(
        String eventId,
        String eventType,
        Instant occurredAt,
        String orderId,
        String userId,
        String userEmail,
        String userName,
        String orderState,
        String title,
        String currency,
        long grossAmount,
        long discountAmount,
        long netAmount,
        long pointsUsed,
        long refundAmount,
        Instant paidAt,
        List<OrderLegLine> legs) {}
