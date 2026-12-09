package com.example.notificationservice.model.order;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

/**
 * Routing key order.leg.cancelled_by_provider. reasonCode is the provider's code (for example
 * DEPARTURE_CANCELLED or MIN_GROUP_NOT_MET); refundAmount is the leg's full net allocation.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderLegCancelledNotification(
        String eventId,
        String eventType,
        Instant occurredAt,
        String orderId,
        String userId,
        String userEmail,
        String userName,
        String orderTitle,
        OrderLegLine leg,
        String reasonCode,
        String currency,
        long refundAmount,
        long pointsReturned) {}
