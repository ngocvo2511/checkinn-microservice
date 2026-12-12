package com.example.bookingservice.payment.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Nothing was created: too little hold time is left for the guest to finish a VNPay payment. */
public class HoldTooShortException extends ResponseStatusException {
    public static final String CODE = "HOLD_TOO_SHORT";

    public HoldTooShortException() {
        super(HttpStatus.CONFLICT, "Not enough hold time left to complete payment; please book again");
    }
}
