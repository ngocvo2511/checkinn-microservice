package com.example.bookingservice.resilience;

import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 503 DEPENDENCY_UNAVAILABLE with Retry-After; the API advice copies the headers of a ResponseStatusException. */
public class DependencyUnavailableException extends ResponseStatusException {
    private final long retryAfterSeconds;

    public DependencyUnavailableException(Duration retryAfter) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "Service temporarily unavailable");
        this.retryAfterSeconds = RetryAfter.seconds(retryAfter);
    }

    public long retryAfterSeconds() { return retryAfterSeconds; }

    @Override
    public HttpHeaders getHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        return headers;
    }
}
