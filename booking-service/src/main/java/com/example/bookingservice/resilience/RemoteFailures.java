package com.example.bookingservice.resilience;

import java.io.IOException;
import org.springframework.dao.DataAccessException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/**
 * Decides which outcomes count against a circuit breaker. Business answers (every 4xx) never count, so a sold-out
 * room type or an unpublished hotel cannot open a breaker.
 */
public final class RemoteFailures {
    private RemoteFailures() {}

    public static boolean isFailure(Throwable error) {
        if (error instanceof CircuitOpenException) return false;
        if (error instanceof ResourceAccessException || error instanceof HttpServerErrorException) return true;
        if (error instanceof IOException) return true;
        if (error instanceof feign.RetryableException) return true;
        if (error instanceof feign.FeignException feign) return feign.status() >= 500 || feign.status() < 0;
        // Only Redis calls are wrapped among data-access operations; database calls never go through a breaker.
        if (error instanceof DataAccessException) return true;
        return false;
    }

    /**
     * What a load-balanced RestTemplate throws when discovery has no instance left, e.g. while the service is down.
     * spring-retry is on the classpath (via AMQP), so the retrying interceptor's IllegalArgumentException is the usual form.
     */
    public static boolean isMissingInstance(Throwable error) {
        String message = error.getMessage();
        if (message == null) return false;
        return error instanceof IllegalStateException && message.startsWith("No instances available for")
                || error instanceof IllegalArgumentException && message.startsWith("Service Instance cannot be null");
    }

    public static boolean isServerError(int status) {
        return status >= 500;
    }
}
