package com.example.orderservice.trip;

import com.example.orderservice.trip.dto.TripDtos.TripRequest;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

public final class TripValidator {

    public static final int MAX_TRIP_DAYS = 30;
    public static final int MAX_TITLE_LENGTH = 200;

    private TripValidator() {
    }

    /** Field errors win over TRIP_TOO_LONG, which is only reported for an otherwise valid range. */
    public static void validate(TripRequest request, boolean versionRequired) {
        Map<String, String> fields = new LinkedHashMap<>();
        requireText(fields, "title", request.title());
        requireText(fields, "destination", request.destination());
        if (request.startDate() == null) fields.put("startDate", "is required");
        if (request.endDate() == null) fields.put("endDate", "is required");
        if (request.startDate() != null && request.endDate() != null && request.endDate().isBefore(request.startDate())) {
            fields.put("endDate", "must not be before startDate");
        }
        if (versionRequired && request.version() == null) fields.put("version", "is required");
        if (!fields.isEmpty()) throw TripErrors.validation(fields);
        if (dayCount(request.startDate(), request.endDate()) > MAX_TRIP_DAYS) throw TripErrors.tripTooLong();
    }

    public static int dayCount(LocalDate start, LocalDate end) {
        return (int) ChronoUnit.DAYS.between(start, end) + 1;
    }

    private static void requireText(Map<String, String> fields, String name, String value) {
        if (value == null || value.isBlank()) {
            fields.put(name, "must not be blank");
        } else if (value.strip().length() > MAX_TITLE_LENGTH) {
            fields.put(name, "must be at most " + MAX_TITLE_LENGTH + " characters");
        }
    }
}
