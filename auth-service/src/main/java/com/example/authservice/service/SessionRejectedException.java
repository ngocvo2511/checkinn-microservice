package com.example.authservice.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class SessionRejectedException extends ResponseStatusException {

    private final boolean clearCookie;

    public SessionRejectedException(HttpStatus status, String reason, boolean clearCookie) {
        super(status, reason);
        this.clearCookie = clearCookie;
    }

    /** True when the presented refresh token can never work again, so the browser should drop it. */
    public boolean clearCookie() {
        return clearCookie;
    }
}
