package com.example.notificationservice.model.order;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

/** Routing key order.leg.reminder, eventType OrderLegReminder. orderUrlPath is /orders/{orderId}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderLegReminderNotification(
        String eventId,
        String eventType,
        Instant occurredAt,
        String orderId,
        String userId,
        String userEmail,
        String userName,
        String orderTitle,
        String orderUrlPath,
        OrderLegReminderLine leg) {}
