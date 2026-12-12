package com.example.authservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class OtpRateLimitedException extends ResponseStatusException {
    public static final String CODE = "OTP_RATE_LIMITED";
    private final long retryAfterSeconds;

    public OtpRateLimitedException(long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, "Too many OTP requests. Please try again later");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() { return retryAfterSeconds; }
}
