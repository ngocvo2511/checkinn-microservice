package com.example.orderservice.loyalty;

import java.time.Instant;
import java.util.UUID;

/** One user-service order loyalty call (api-contract 6.2), rebuilt from the stored command on every retry. */
public sealed interface LoyaltyRequest {

    UUID commandId();

    UUID userId();

    UUID orderId();

    record Reserve(UUID commandId, UUID userId, UUID orderId, UUID reservationId, long pointsToUse, long orderAmount,
                   Instant holdExpiresAt) implements LoyaltyRequest {}

    record Commit(UUID commandId, UUID userId, UUID orderId, UUID reservationId, long points, long discountAmount)
            implements LoyaltyRequest {}

    record Release(UUID commandId, UUID userId, UUID orderId, UUID reservationId) implements LoyaltyRequest {}

    record Return(UUID commandId, UUID userId, UUID orderId, UUID reservationId, UUID legId, UUID refundCommandId,
                  long points, long discountAmount) implements LoyaltyRequest {}

    record Earn(UUID commandId, UUID userId, UUID orderId, UUID legId, long netAmount) implements LoyaltyRequest {}
}
