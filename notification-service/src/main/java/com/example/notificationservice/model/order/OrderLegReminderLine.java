package com.example.notificationservice.model.order;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

/** The leg a reminder is about. Unlike {@link OrderLegLine} it carries no amount, because the reminder shows none. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderLegReminderLine(
        String legId,
        String legType,
        String state,
        boolean required,
        String title,
        String subtitle,
        Instant startsAt,
        Instant endsAt) {}
