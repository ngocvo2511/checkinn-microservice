package com.example.userservice.dto.order;

import com.example.userservice.contract.UuidContract;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.UUID;

/**
 * POST /api/loyalty-points/orders/reservations/{reservationId}/returns. One call per order-service refund;
 * {@code refundCommandId} is the correlation key (loyalty_commands.booking_id). order-service computes
 * {@code points} from the leg's allocated points; user-service only enforces that the total returned for the
 * reservation never exceeds its committed points.
 */
public record OrderPointsReturnRequest(
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID commandId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID userId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID orderId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID legId,
        @JsonDeserialize(using = UuidContract.Deserializer.class) UUID refundCommandId,
        Long points,
        Long discountAmount) {}
