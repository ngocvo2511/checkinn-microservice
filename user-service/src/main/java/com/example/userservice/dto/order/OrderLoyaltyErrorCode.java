package com.example.userservice.dto.order;

/** Machine codes in the {@code code} field of the standard error envelope for /api/loyalty-points/orders/**. */
public enum OrderLoyaltyErrorCode {
    INVALID_REQUEST(400),
    UNAUTHORIZED(401),
    FORBIDDEN(403),
    RESERVATION_NOT_FOUND(404),
    IDEMPOTENCY_CONFLICT(409),
    INSUFFICIENT_POINTS(409),
    HOLD_DEADLINE_PASSED(409),
    ORDER_HAS_HELD_RESERVATION(409),
    ORDER_POINTS_ALREADY_COMMITTED(409),
    RESERVATION_MISMATCH(409),
    RESERVATION_RELEASED(409),
    RESERVATION_COMMITTED(409),
    RESERVATION_NOT_COMMITTED(409),
    RETURN_EXCEEDS_REDEEMED(409),
    ACCOUNT_RECONCILIATION_REQUIRED(409),
    DEPENDENCY_UNAVAILABLE(503);

    private final int status;

    OrderLoyaltyErrorCode(int status) { this.status = status; }

    public int status() { return status; }
}
