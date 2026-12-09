package com.example.orderservice.trip;

import com.example.orderservice.web.ApiException;
import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Map;

public final class TripErrors {

    private TripErrors() {
    }

    public static ApiException validation(Map<String, String> fields) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is invalid", new LinkedHashMap<>(fields));
    }

    public static ApiException listingNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "LISTING_NOT_FOUND",
                "The listing does not exist or is not publicly available", null);
    }

    public static ApiException catalogUnavailable() {
        return ApiException.unavailable("DEPENDENCY_UNAVAILABLE", "The catalog is temporarily unavailable. Try again shortly.");
    }

    public static ApiException staleVersion() {
        return ApiException.conflict("STALE_VERSION", "This item changed since you read it. Reload and try again.");
    }

    public static ApiException tripTooLong() {
        return ApiException.badRequest("TRIP_TOO_LONG", "A trip can span at most " + TripValidator.MAX_TRIP_DAYS + " days");
    }

    public static ApiException itemOutsideTripDates() {
        return ApiException.badRequest("ITEM_OUTSIDE_TRIP_DATES", "The item falls outside the trip dates");
    }
}
