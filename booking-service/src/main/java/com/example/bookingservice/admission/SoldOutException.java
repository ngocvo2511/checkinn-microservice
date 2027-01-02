package com.example.bookingservice.admission;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** hotel-service has no room left for the stay; unlike its other 409 answers, this one holds for every guest. */
public class SoldOutException extends ResponseStatusException {
    public SoldOutException() {
        super(HttpStatus.CONFLICT, "Requested inventory cannot be reserved; refresh availability or request review");
    }
}
