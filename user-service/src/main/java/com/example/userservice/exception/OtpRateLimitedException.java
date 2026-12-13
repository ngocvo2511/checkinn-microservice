package com.example.userservice.exception;

public class OtpRateLimitedException extends RuntimeException {
    private final long retryAfterSeconds;

    public OtpRateLimitedException(long retryAfterSeconds) {
        super("OTP rate limited");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() { return retryAfterSeconds; }
}
