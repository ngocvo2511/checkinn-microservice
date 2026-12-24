package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningProblem.Day;
import com.example.aiagent.itinerary.PlanningRejected.Code;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Validated planner input. Times are minutes after midnight; {@code firstDayStart} and {@code lastDayEnd} may be null. */
public record PlanRequest(Base base, LocalDate startDate, LocalDate endDate, int dayStart, int dayEnd, Integer firstDayStart,
                          Integer lastDayEnd, Pace pace, Set<Theme> interests, Set<UUID> mustVisit, Set<UUID> excluded,
                          Set<UUID> locked, boolean meals, double radiusKm) {

    public static final int MAX_DAYS = 5;
    public static final int MAX_MUST_VISIT = 10;
    public static final int MAX_LOCKED = 30;
    public static final int MAX_EXCLUDED = 100;
    public static final int MAX_STOPS = 40;
    public static final int DEFAULT_DAY_START = 8 * 60;
    public static final int DEFAULT_DAY_END = 21 * 60;
    public static final double DEFAULT_RADIUS_KM = 20;
    static final int MAX_LABEL = 200;

    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> FIELDS = Set.of("base", "startDate", "endDate", "dayStart", "dayEnd", "firstDayStart",
            "lastDayEnd", "pace", "interests", "mustVisitPlaceIds", "excludedPlaceIds", "lockedPlaceIds", "meals", "radiusKm");

    /** {@code label} is echoed to the caller and never interpreted. */
    public record Base(double latitude, double longitude, String label) {
    }

    public record OrderedStop(UUID placeId, boolean meal, MealType mealType) {
    }

    public record Evaluation(PlanRequest request, List<List<OrderedStop>> days) {
    }

    public PlanRequest {
        interests = interests.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(interests));
        mustVisit = ordered(mustVisit);
        excluded = ordered(excluded);
        locked = ordered(locked);
        var errors = new LinkedHashMap<String, String>();
        if (!(Math.abs(base.latitude()) <= 90) || !(Math.abs(base.longitude()) <= 180)) errors.put("base", "must be a valid coordinate");
        if (base.label() != null && base.label().length() > MAX_LABEL) errors.put("base.label", "must have at most 200 characters");
        long length = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        if (length < 1) errors.put("endDate", "must not be before startDate");
        else if (length > MAX_DAYS) errors.put("endDate", "a trip can span at most 5 days");
        else {
            int first = firstDayStart == null ? dayStart : firstDayStart;
            int last = lastDayEnd == null ? dayEnd : lastDayEnd;
            if (dayEnd <= dayStart) errors.put("dayEnd", "must be after dayStart");
            else if ((length == 1 ? last : dayEnd) <= first) errors.put("firstDayStart", "must be before the end of the first day");
            else if (last <= (length == 1 ? first : dayStart)) errors.put("lastDayEnd", "must be after the start of the last day");
        }
        if (mustVisit.size() > MAX_MUST_VISIT) errors.put("mustVisitPlaceIds", "must have at most 10 places");
        else if (mustVisit.stream().anyMatch(excluded::contains)) errors.put("mustVisitPlaceIds", "must not contain an excluded place");
        if (locked.size() > MAX_LOCKED) errors.put("lockedPlaceIds", "must have at most 30 places");
        else if (locked.stream().anyMatch(excluded::contains)) errors.put("lockedPlaceIds", "must not contain an excluded place");
        if (excluded.size() > MAX_EXCLUDED) errors.put("excludedPlaceIds", "must have at most 100 places");
        if (!(radiusKm > 0 && radiusKm <= 50)) errors.put("radiusKm", "must be above 0 and at most 50");
        if (!errors.isEmpty()) throw new PlanningRejected(Code.VALIDATION_ERROR, errors);
    }

    /** The defaults of the public contract. */
    public static PlanRequest of(Base base, LocalDate startDate, LocalDate endDate) {
        return new PlanRequest(base, startDate, endDate, DEFAULT_DAY_START, DEFAULT_DAY_END, null, null, Pace.BALANCED, Set.of(),
                Set.of(), Set.of(), Set.of(), true, DEFAULT_RADIUS_KM);
    }

    public PlanRequest with(LocalDate newEnd, Pace newPace, Set<Theme> newInterests, Set<UUID> newMustVisit, Set<UUID> newExcluded, boolean newMeals) {
        return new PlanRequest(base, startDate, newEnd, dayStart, dayEnd, firstDayStart, lastDayEnd, newPace, newInterests,
                newMustVisit, newExcluded, locked, newMeals, radiusKm);
    }

    public int dayCount() {
        return (int) ChronoUnit.DAYS.between(startDate, endDate) + 1;
    }

    /** Must-visit and locked places: both have to be in the plan when they fit. */
    Set<UUID> required() {
        var all = new LinkedHashSet<>(mustVisit);
        all.addAll(locked);
        return all;
    }

    List<Day> days() {
        var days = new ArrayList<Day>();
        int count = dayCount();
        for (int i = 0; i < count; i++) {
            days.add(new Day(startDate.plusDays(i), i == 0 && firstDayStart != null ? firstDayStart : dayStart,
                    i == count - 1 && lastDayEnd != null ? lastDayEnd : dayEnd));
        }
        return days;
    }

    public static PlanRequest parse(byte[] body) {
        return parse(object(body), Set.of());
    }

    public static PlanRequest fromJson(JsonNode node) {
        return parse(node, Set.of());
    }

    public static Evaluation parseEvaluation(byte[] body) {
        JsonNode root = object(body);
        PlanRequest request = parse(root, Set.of("days"));
        JsonNode days = root.get("days");
        if (days == null || !days.isArray() || days.size() != request.dayCount()) throw PlanningRejected.field("days", "must list every date of the trip once");
        var result = new ArrayList<List<OrderedStop>>();
        var seen = new LinkedHashSet<UUID>();
        for (int i = 0; i < days.size(); i++) {
            JsonNode day = days.get(i);
            if (!request.startDate().plusDays(i).toString().equals(day.path("date").asText()) || !day.path("stops").isArray()) {
                throw PlanningRejected.field("days", "must list every date of the trip once, in order, with its stops");
            }
            var stops = new ArrayList<OrderedStop>();
            for (JsonNode stop : day.path("stops")) {
                UUID id = uuid(stop.path("placeId"));
                String kind = stop.path("kind").asText();
                MealType mealType = constant(MealType.class, stop.path("mealType"));
                boolean mealTypeGiven = stop.hasNonNull("mealType");
                if (id == null || !kind.equals("SIGHT") && !kind.equals("MEAL") || mealTypeGiven && (mealType == null || kind.equals("SIGHT"))) {
                    throw PlanningRejected.field("days", "has an invalid stop");
                }
                if (!seen.add(id)) throw PlanningRejected.field("days", "must not contain a place twice");
                stops.add(new OrderedStop(id, kind.equals("MEAL"), mealType));
            }
            result.add(List.copyOf(stops));
        }
        if (seen.size() > MAX_STOPS) throw PlanningRejected.field("days", "must have at most 40 stops");
        return new Evaluation(request, List.copyOf(result));
    }

    /** The request in the shape {@link #parse} accepts. */
    public ObjectNode toJson() {
        ObjectNode node = JSON.createObjectNode();
        ObjectNode point = node.putObject("base").put("latitude", base.latitude()).put("longitude", base.longitude());
        if (base.label() != null) point.put("label", base.label());
        node.put("startDate", startDate.toString()).put("endDate", endDate.toString())
                .put("dayStart", ItineraryView.time(dayStart)).put("dayEnd", ItineraryView.time(dayEnd));
        if (firstDayStart != null) node.put("firstDayStart", ItineraryView.time(firstDayStart));
        if (lastDayEnd != null) node.put("lastDayEnd", ItineraryView.time(lastDayEnd));
        node.put("pace", pace.name());
        node.set("interests", JSON.valueToTree(interests));
        node.set("mustVisitPlaceIds", JSON.valueToTree(mustVisit));
        node.set("excludedPlaceIds", JSON.valueToTree(excluded));
        node.set("lockedPlaceIds", JSON.valueToTree(locked));
        return node.put("meals", meals).put("radiusKm", radiusKm);
    }

    private static JsonNode object(byte[] body) {
        try {
            JsonNode root = JSON.readTree(body);
            if (root != null && root.isObject()) return root;
        } catch (IOException malformed) {
            // Falls through: the parser message may quote the body, so it is dropped.
        }
        throw new PlanningRejected(Code.MALFORMED_JSON);
    }

    private static PlanRequest parse(JsonNode root, Set<String> alsoAllowed) {
        var errors = new LinkedHashMap<String, String>();
        root.fieldNames().forEachRemaining(name -> {
            if (!FIELDS.contains(name) && !alsoAllowed.contains(name)) errors.put(name.length() > 40 ? "body" : name, "is not supported");
        });
        JsonNode point = root.path("base");
        if (!point.path("latitude").isNumber() || !point.path("longitude").isNumber()
                || point.hasNonNull("label") && !point.path("label").isTextual()) {
            errors.put("base", "must have a latitude, a longitude and an optional label");
        }
        LocalDate start = required(root, "startDate", PlanRequest::date, "must be a date yyyy-MM-dd", errors);
        LocalDate end = required(root, "endDate", PlanRequest::date, "must be a date yyyy-MM-dd", errors);
        Integer dayStart = optional(root, "dayStart", PlanRequest::time, DEFAULT_DAY_START, "must be a time HH:mm", errors);
        Integer dayEnd = optional(root, "dayEnd", PlanRequest::time, DEFAULT_DAY_END, "must be a time HH:mm", errors);
        Integer firstDayStart = optional(root, "firstDayStart", PlanRequest::time, null, "must be a time HH:mm", errors);
        Integer lastDayEnd = optional(root, "lastDayEnd", PlanRequest::time, null, "must be a time HH:mm", errors);
        Pace pace = optional(root, "pace", n -> constant(Pace.class, n), Pace.BALANCED, "must be RELAXED, BALANCED or PACKED", errors);
        Set<Theme> interests = set(root, "interests", n -> constant(Theme.class, n), "must be a list of known themes", errors);
        Set<UUID> mustVisit = set(root, "mustVisitPlaceIds", PlanRequest::uuid, "must be a list of place ids", errors);
        Set<UUID> excluded = set(root, "excludedPlaceIds", PlanRequest::uuid, "must be a list of place ids", errors);
        Set<UUID> locked = set(root, "lockedPlaceIds", PlanRequest::uuid, "must be a list of place ids", errors);
        Boolean meals = optional(root, "meals", n -> n.isBoolean() ? n.booleanValue() : null, true, "must be true or false", errors);
        Double radius = optional(root, "radiusKm", n -> n.isNumber() ? n.doubleValue() : null, DEFAULT_RADIUS_KM, "must be a number", errors);
        if (!errors.isEmpty()) throw new PlanningRejected(Code.VALIDATION_ERROR, errors);
        String label = point.hasNonNull("label") ? point.path("label").textValue() : null;
        return new PlanRequest(new Base(point.path("latitude").doubleValue(), point.path("longitude").doubleValue(), label), start, end,
                dayStart, dayEnd, firstDayStart, lastDayEnd, pace, interests, mustVisit, excluded, locked, meals, radius);
    }

    private static <T> T required(JsonNode root, String name, Function<JsonNode, T> reader, String message, Map<String, String> errors) {
        T value = root.hasNonNull(name) ? reader.apply(root.get(name)) : null;
        if (value == null) errors.put(name, message);
        return value;
    }

    private static <T> T optional(JsonNode root, String name, Function<JsonNode, T> reader, T fallback, String message, Map<String, String> errors) {
        return root.hasNonNull(name) ? required(root, name, reader, message, errors) : fallback;
    }

    private static <T> Set<T> set(JsonNode root, String name, Function<JsonNode, T> reader, String message, Map<String, String> errors) {
        var values = new LinkedHashSet<T>();
        if (!root.hasNonNull(name)) return values;
        if (!root.get(name).isArray()) {
            errors.put(name, message);
            return values;
        }
        for (JsonNode item : root.get(name)) {
            T value = reader.apply(item);
            if (value == null) errors.put(name, message);
            else values.add(value);
        }
        return values;
    }

    private static LocalDate date(JsonNode node) {
        try {
            return node.isTextual() ? LocalDate.parse(node.textValue(), DATE) : null;
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    private static Integer time(JsonNode node) {
        if (!node.isTextual() || !node.textValue().matches("([01]\\d|2[0-3]):[0-5]\\d")) return null;
        return Integer.parseInt(node.textValue().substring(0, 2)) * 60 + Integer.parseInt(node.textValue().substring(3));
    }

    private static UUID uuid(JsonNode node) {
        return node.isTextual() && node.textValue().matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}") ? UUID.fromString(node.textValue()) : null;
    }

    private static <T extends Enum<T>> T constant(Class<T> type, JsonNode node) {
        for (T value : type.getEnumConstants()) {
            if (value.name().equals(node.textValue())) return value;
        }
        return null;
    }

    private static <T> Set<T> ordered(Collection<T> values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }
}
