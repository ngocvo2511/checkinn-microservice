package com.example.userservice.exception;

import com.example.userservice.dto.order.OrderLoyaltyErrorCode;

/** Rejection of an order-service loyalty command; the code is the contract's machine code. */
public class OrderLoyaltyException extends RuntimeException {
    private final OrderLoyaltyErrorCode code;

    public OrderLoyaltyException(OrderLoyaltyErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public OrderLoyaltyErrorCode code() { return code; }
}
