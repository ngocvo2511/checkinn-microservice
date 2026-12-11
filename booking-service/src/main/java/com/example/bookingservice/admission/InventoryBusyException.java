package com.example.bookingservice.admission;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Nothing was created: the request gave up waiting for its room type before touching any database. */
public class InventoryBusyException extends ResponseStatusException {
    public static final String CODE = "INVENTORY_BUSY";
    public static final long RETRY_AFTER_SECONDS = 1;

    public InventoryBusyException() {
        super(HttpStatus.TOO_MANY_REQUESTS, "This room type is busy; retry shortly");
    }

    @Override
    public HttpHeaders getHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, Long.toString(RETRY_AFTER_SECONDS));
        return headers;
    }
}
