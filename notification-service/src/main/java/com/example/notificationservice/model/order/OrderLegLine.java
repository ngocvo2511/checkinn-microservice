package com.example.notificationservice.model.order;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

/** One leg as shown in an email. {@code legType} is HOTEL, BUS or TOUR; amounts are whole VND. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderLegLine(
        String legId,
        String legType,
        String state,
        boolean required,
        String title,
        String subtitle,
        Instant startsAt,
        Instant endsAt,
        long netAmount) {}
