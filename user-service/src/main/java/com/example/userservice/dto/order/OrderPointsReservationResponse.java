package com.example.userservice.dto.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Result of reserve, commit and release, and of GET .../reservations/{reservationId}. {@code state} is the
 * points_reservations state: HELD, COMMITTED or CANCELLED (released). Amounts are whole VND.
 */
public record OrderPointsReservationResponse(
        UUID reservationId,
        UUID orderId,
        UUID userId,
        long points,
        long discountAmount,
        BigDecimal redemptionRate,
        Instant holdExpiresAt,
        String state,
        long returnedPoints) {}
