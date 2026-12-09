package com.example.userservice.dto.order;

import com.example.userservice.contract.UuidContract;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.time.Instant;
import java.util.UUID;

/**
 * POST /api/loyalty-points/orders/reservations. {@code reservationId} is chosen by order-service and is the
 * correlation key stored in points_reservations.booking_id; a new one is used each time points are re-applied.
 * {@code orderAmount} is the order gross in whole VND and bounds the discount like a booking total does.
 */
public record OrderPointsReserveRequest(
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID commandId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID userId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID orderId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID reservationId,
        Long pointsToUse,
        Long orderAmount,
        Instant holdExpiresAt) {}
