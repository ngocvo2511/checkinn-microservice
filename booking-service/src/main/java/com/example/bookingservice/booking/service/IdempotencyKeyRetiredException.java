package com.example.bookingservice.booking.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The inventory hold behind this idempotency key is already released, expired or cancelled; the client must use a new key. */
public class IdempotencyKeyRetiredException extends ResponseStatusException {
    public static final String CODE = "IDEMPOTENCY_KEY_RETIRED";

    public IdempotencyKeyRetiredException() {
        super(HttpStatus.CONFLICT, "This booking attempt is no longer valid; please start a new booking");
    }
}
