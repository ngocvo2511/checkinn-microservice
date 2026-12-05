package com.example.orderservice.saga;

import com.example.orderservice.domain.OrderLeg;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * Service window of a leg, used for display and by the completion scheduler. Hotel nights come from the selection;
 * bus and tour times exist only in the display snapshot taken from the catalog.
 */
public final class LegSchedule {

    /** Calendar dates in selections and displays are Vietnamese local dates. */
    public static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private LegSchedule() {
    }

    public static void apply(OrderLeg leg) {
        JsonNode selection = leg.getProviderItem();
        JsonNode display = leg.getDisplay();
        switch (leg.getLegType()) {
            case HOTEL -> {
                leg.setServiceStartsAt(startOfDay(text(selection, "checkInDate")));
                leg.setServiceEndsAt(startOfDay(text(selection, "checkOutDate")));
            }
            case BUS -> {
                leg.setServiceStartsAt(SagaEngine.instant(text(display, "departureAt")));
                leg.setServiceEndsAt(SagaEngine.instant(text(display, "arrivalAt")));
            }
            case TOUR -> {
                Instant start = startOfDay(text(display, "startDate"));
                leg.setServiceStartsAt(start);
                int days = display == null ? 0 : display.path("durationDays").asInt(0);
                leg.setServiceEndsAt(start == null || days < 1 ? null : start.plusSeconds(86_400L * days));
            }
        }
    }

    private static Instant startOfDay(String date) {
        if (date == null) return null;
        try {
            return LocalDate.parse(date).atStartOfDay(SERVICE_ZONE).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }
}
