package com.example.orderservice.loyalty;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Ok: user-service applied the command (or replayed it). Rejected: a business answer with its machine code.
 * Unknown: no usable answer (transport, 5xx, auth); the command may have been applied and is retried as is.
 */
public sealed interface LoyaltyCallResult {

    record Ok(JsonNode body) implements LoyaltyCallResult {}

    record Rejected(int status, String code) implements LoyaltyCallResult {}

    record Unknown(String reason) implements LoyaltyCallResult {}
}
