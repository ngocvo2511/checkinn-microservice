package com.example.userservice.dto.order;

import com.example.userservice.contract.UuidContract;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.UUID;

/**
 * POST /api/loyalty-points/orders/reservations/{reservationId}/commit. {@code points} and
 * {@code discountAmount} echo the reserve result; any difference is RESERVATION_MISMATCH.
 */
public record OrderPointsCommitRequest(
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID commandId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID userId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID orderId,
        Long points,
        Long discountAmount) {}
