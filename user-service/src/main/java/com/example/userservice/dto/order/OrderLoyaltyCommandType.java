package com.example.userservice.dto.order;

/**
 * loyalty_commands.command_type values for order-service commands. They extend the CHECK constraint in a
 * migration after V7; booking-service types (EARN, USE, CANCEL) and review types are never reused for orders.
 */
public enum OrderLoyaltyCommandType {
    ORDER_RESERVE,
    ORDER_COMMIT,
    ORDER_RELEASE,
    ORDER_EARN,
    ORDER_RETURN
}
