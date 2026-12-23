package com.example.orderservice.trip;

import com.example.orderservice.domain.TripItemType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class TripItemValidator {

    static final ZoneId LOCAL_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Pattern SEAT_CODE = Pattern.compile("^[A-Z0-9]{1,8}$");
    private static final int MAX_NIGHTS = 30;
    private static final int MAX_NOTE_LENGTH = 2000;

    private final ObjectMapper mapper;

    public TripItemValidator(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public record HotelSelection(UUID hotelId, UUID roomTypeId, LocalDate checkInDate, LocalDate checkOutDate,
                                 Integer quantity, Integer adults, Integer children) {}

    public record BusSelection(UUID departureId, List<String> seatCodes) {}

    public record TourSelection(UUID departureId, Integer slots) {}

    public record PlaceSelection(UUID placeId) {}

    /** The selection re-serialised from the typed form, so unknown client properties are never stored. */
    public record Parsed(Object typed, JsonNode selection, UUID listingId) {}

    public TripItemType parseType(String type) {
        if (type == null || type.isBlank()) throw TripErrors.validation(Map.of("type", "is required"));
        try {
            return TripItemType.valueOf(type);
        } catch (IllegalArgumentException unknown) {
            throw TripErrors.validation(Map.of("type", "must be one of PLACE, HOTEL_STAY, BUS_DEPARTURE, TOUR_DEPARTURE, NOTE"));
        }
    }

    public void validateText(String title, String note) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (title != null && title.length() > TripValidator.MAX_TITLE_LENGTH) fields.put("title", "must be at most 200 characters");
        if (note != null && note.length() > MAX_NOTE_LENGTH) fields.put("note", "must be at most 2000 characters");
        if (!fields.isEmpty()) throw TripErrors.validation(fields);
    }

    /** Null means "keep the item's current flag" on update and "use the default" on create. */
    public Boolean resolveRequired(TripItemType type, Boolean given, Boolean fallback) {
        if (!type.sellable()) {
            if (given != null) throw TripErrors.validation(Map.of("required", "is only allowed on sellable items"));
            return null;
        }
        if (given != null) return given;
        if (fallback != null) return fallback;
        return type != TripItemType.TOUR_DEPARTURE;
    }

    public void validateNote(TripItemType type, String note) {
        if (type == TripItemType.NOTE && (note == null || note.isBlank())) {
            throw TripErrors.validation(Map.of("note", "must not be blank"));
        }
    }

    public void validatePlannedTimes(TripItemType type, LocalTime start, LocalTime end) {
        if (start == null && end == null) return;
        if (type != TripItemType.PLACE) throw TripErrors.validation(Map.of("plannedStart", "is only allowed on places"));
        if (start == null || end == null) {
            throw TripErrors.validation(Map.of(start == null ? "plannedStart" : "plannedEnd", "is required together with the other planned time"));
        }
        if (!end.isAfter(start)) throw TripErrors.validation(Map.of("plannedEnd", "must be after plannedStart"));
    }

    public Parsed parseSelection(TripItemType type, JsonNode selection, LocalDate tripStart, LocalDate tripEnd) {
        return switch (type) {
            case NOTE -> new Parsed(null, mapper.createObjectNode(), null);
            case PLACE -> {
                PlaceSelection place = read(selection, PlaceSelection.class);
                Map<String, String> fields = new LinkedHashMap<>();
                require(fields, "selection.placeId", place.placeId());
                fail(fields);
                yield new Parsed(place, mapper.valueToTree(place), place.placeId());
            }
            case HOTEL_STAY -> parseHotel(read(selection, HotelSelection.class), tripStart, tripEnd);
            case BUS_DEPARTURE -> parseBus(read(selection, BusSelection.class));
            case TOUR_DEPARTURE -> parseTour(read(selection, TourSelection.class));
        };
    }

    private Parsed parseHotel(HotelSelection raw, LocalDate tripStart, LocalDate tripEnd) {
        Map<String, String> fields = new LinkedHashMap<>();
        require(fields, "selection.hotelId", raw.hotelId());
        require(fields, "selection.roomTypeId", raw.roomTypeId());
        require(fields, "selection.checkInDate", raw.checkInDate());
        require(fields, "selection.checkOutDate", raw.checkOutDate());
        if (raw.quantity() == null || raw.quantity() < 1 || raw.quantity() > 10) fields.put("selection.quantity", "must be between 1 and 10");
        if (raw.adults() == null || raw.adults() < 1) fields.put("selection.adults", "must be at least 1");
        if (raw.children() != null && raw.children() < 0) fields.put("selection.children", "must not be negative");
        if (raw.checkInDate() != null && raw.checkOutDate() != null) {
            if (!raw.checkOutDate().isAfter(raw.checkInDate())) {
                fields.put("selection.checkOutDate", "must be after checkInDate");
            } else if (raw.checkOutDate().isAfter(raw.checkInDate().plusDays(MAX_NIGHTS))) {
                fields.put("selection.checkOutDate", "at most " + MAX_NIGHTS + " nights");
            }
        }
        fail(fields);
        HotelSelection hotel = new HotelSelection(raw.hotelId(), raw.roomTypeId(), raw.checkInDate(), raw.checkOutDate(),
                raw.quantity(), raw.adults(), raw.children() == null ? 0 : raw.children());
        if (!nightsWithin(hotel.checkInDate(), hotel.checkOutDate(), tripStart, tripEnd)) throw TripErrors.itemOutsideTripDates();
        return new Parsed(hotel, mapper.valueToTree(hotel), hotel.roomTypeId());
    }

    private Parsed parseBus(BusSelection raw) {
        Map<String, String> fields = new LinkedHashMap<>();
        require(fields, "selection.departureId", raw.departureId());
        List<String> seats = raw.seatCodes();
        if (seats == null || seats.isEmpty() || seats.size() > 10) {
            fields.put("selection.seatCodes", "must contain 1 to 10 seats");
        } else if (seats.stream().anyMatch(code -> code == null || !SEAT_CODE.matcher(code).matches())) {
            fields.put("selection.seatCodes", "contains an invalid seat code");
        } else if (new HashSet<>(seats).size() != seats.size()) {
            fields.put("selection.seatCodes", "must be distinct");
        }
        fail(fields);
        return new Parsed(raw, mapper.valueToTree(raw), raw.departureId());
    }

    private Parsed parseTour(TourSelection raw) {
        Map<String, String> fields = new LinkedHashMap<>();
        require(fields, "selection.departureId", raw.departureId());
        if (raw.slots() == null || raw.slots() < 1 || raw.slots() > 20) fields.put("selection.slots", "must be between 1 and 20");
        fail(fields);
        return new Parsed(raw, mapper.valueToTree(raw), raw.departureId());
    }

    public static boolean nightsWithin(LocalDate checkIn, LocalDate checkOut, LocalDate tripStart, LocalDate tripEnd) {
        return !checkIn.isBefore(tripStart) && !checkOut.minusDays(1).isAfter(tripEnd);
    }

    public static LocalDate localDate(Instant departureAt) {
        return departureAt.atZone(LOCAL_ZONE).toLocalDate();
    }

    public static boolean within(LocalDate date, LocalDate tripStart, LocalDate tripEnd) {
        return !date.isBefore(tripStart) && !date.isAfter(tripEnd);
    }

    // Uses the stored display dates: a provider call inside the trip-row lock would hold it across the network.
    /** Whether a stored sellable item still fits a (changed) trip range; places and notes always do. */
    public boolean fitsTrip(TripItemType type, JsonNode selection, JsonNode display, LocalDate tripStart, LocalDate tripEnd) {
        return switch (type) {
            case HOTEL_STAY -> nightsWithin(LocalDate.parse(selection.path("checkInDate").asText()),
                    LocalDate.parse(selection.path("checkOutDate").asText()), tripStart, tripEnd);
            case BUS_DEPARTURE -> within(localDate(Instant.parse(display.path("departureAt").asText())), tripStart, tripEnd);
            case TOUR_DEPARTURE -> within(LocalDate.parse(display.path("startDate").asText()), tripStart, tripEnd);
            case PLACE, NOTE -> true;
        };
    }

    private <T> T read(JsonNode selection, Class<T> type) {
        if (selection == null || selection.isNull() || !selection.isObject()) {
            throw TripErrors.validation(Map.of("selection", "is required"));
        }
        try {
            return mapper.treeToValue(selection, type);
        } catch (JsonProcessingException | IllegalArgumentException malformed) {
            throw TripErrors.validation(Map.of("selection", "is malformed"));
        }
    }

    private static void require(Map<String, String> fields, String name, Object value) {
        if (value == null) fields.put(name, "is required");
    }

    private static void fail(Map<String, String> fields) {
        if (!fields.isEmpty()) throw TripErrors.validation(fields);
    }
}
