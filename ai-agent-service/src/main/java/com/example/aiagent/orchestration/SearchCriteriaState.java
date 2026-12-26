package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.VietnameseParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Explicit internal updates only. Model proposals cannot promote themselves into confirmed criteria. */
public record SearchCriteriaState(Map<String, Slot> slots, long revision) {
    public enum Origin { USER_PROVIDED, USER_CONFIRMED, MODEL_PROPOSED, BACKEND_DERIVED }
    public record Slot(JsonNode value, Origin origin) {
        public Slot { Objects.requireNonNull(value); Objects.requireNonNull(origin); value = value.deepCopy(); }
        @Override public JsonNode value() { return value.deepCopy(); }
        @Override public String toString() { return "Slot[origin=" + origin + "]"; }
    }
    private static final Set<String> FIELDS = Set.of("cityId", "provinceId", "cityName", "hotelName", "checkIn", "checkOut",
            "rooms", "adults", "children", "minPrice", "maxPrice", "referencePriceExclusive", "accommodationTypes", "amenityCodes", "starRatings", "guestRatings", "preferences");
    /** Wishes with no exact filter, in the guest's own words; they only order the results. */
    public static final String PREFERENCES = "preferences";
    static final int MAX_PREFERENCES = 5, MAX_PREFERENCE_LENGTH = 100, MAX_TEXT_QUERY = 300;
    private static final List<String> LOCATION = List.of("cityId", "provinceId", "cityName");
    private static final List<String> PRICE = List.of("minPrice", "maxPrice");
    public SearchCriteriaState { slots = Map.copyOf(slots); if (revision < 0) throw new IllegalArgumentException("Invalid revision"); }
    @Override public String toString() { return "SearchCriteriaState[revision=" + revision + ", fields=" + slots.keySet() + "]"; }
    public static SearchCriteriaState empty() { return new SearchCriteriaState(Map.of(), 0); }
    public SearchCriteriaState update(Map<String, Slot> patch, Clock clock) {
        var next = new HashMap<>(slots);
        if (patch.containsKey("maxPrice")) next.remove("referencePriceExclusive");
        if (!FIELDS.containsAll(patch.keySet())) throw new IllegalArgumentException("Unsupported criteria");
        // An occupancy edit replaces the whole group: no silent old adults/children/rooms.
        if (patch.keySet().stream().anyMatch(Set.of("rooms", "adults", "children")::contains))
            List.of("rooms", "adults", "children").forEach(next::remove);
        if (patch.keySet().stream().anyMatch(Set.of("cityId", "provinceId", "cityName")::contains))
            List.of("cityId", "provinceId", "cityName").forEach(next::remove);
        if (patch.containsKey("checkIn") || patch.containsKey("checkOut")) {
            next.remove("checkIn"); next.remove("checkOut");
        }
        patch.forEach((key, value) -> { if (value == null || value.value().isNull()) next.remove(key); else next.put(key, value); });
        if (!patch.containsKey(PREFERENCES) && newDestination(next)) next.remove(PREFERENCES);
        // Prices differ too much between cities for the old bound to be a safe guess.
        if (otherCity(next)) {
            for (String bound : PRICE) if (!patch.containsKey(bound)) next.remove(bound);
            if (!next.containsKey("maxPrice")) next.remove("referencePriceExclusive");
        }
        validate(next, clock);
        return new SearchCriteriaState(next, next.equals(slots) ? revision : revision + 1);
    }
    /** Naming the first destination refines the same search; replacing one, or naming a hotel, starts another. */
    private boolean newDestination(Map<String, Slot> next) {
        var hotel = next.get("hotelName");
        if (hotel != null && (slots.get("hotelName") == null || !slots.get("hotelName").value().equals(hotel.value()))) return true;
        return otherCity(next);
    }
    private boolean otherCity(Map<String, Slot> next) {
        var before = location(slots); var after = location(next);
        return !before.isEmpty() && !after.isEmpty() && !before.equals(after);
    }
    /** This turn moved the search from {@code previous} to another city without stating a price again. */
    boolean droppedPriceOf(SearchCriteriaState previous) {
        return PRICE.stream().anyMatch(previous.slots::containsKey) && PRICE.stream().noneMatch(slots::containsKey) && previous.otherCity(slots);
    }
    /** Case and accents are ignored: "da nang" restates "Đà Nẵng". */
    private static Map<String, String> location(Map<String, Slot> slots) {
        var result = new HashMap<String, String>();
        for (String key : LOCATION) if (slots.containsKey(key)) result.put(key, VietnameseParser.normalize(slots.get(key).value().asText()));
        return result;
    }
    /** Current wishes plus the stated ones without repeats; the newest stay when there is no room for all. */
    static Slot preferences(JsonNode current, List<String> stated) {
        var wishes = new LinkedHashMap<String, String>();
        if (current != null) current.forEach(w -> wishes.put(w.textValue().toLowerCase(Locale.ROOT), w.textValue()));
        for (String wish : stated) {
            String text = wish.strip().replaceAll("\\s+", " ");
            if (text.length() > MAX_PREFERENCE_LENGTH) text = text.substring(0, MAX_PREFERENCE_LENGTH).strip();
            wishes.putIfAbsent(text.toLowerCase(Locale.ROOT), text);
        }
        var kept = new ArrayDeque<>(wishes.values());
        while (kept.size() > MAX_PREFERENCES || String.join(", ", kept).length() > MAX_TEXT_QUERY) kept.removeFirst();
        var array = new ObjectMapper().createArrayNode(); kept.forEach(array::add);
        return new Slot(array, Origin.USER_PROVIDED);
    }
    private static void validate(Map<String, Slot> slots, Clock clock) {
        var mapper = new ObjectMapper();
        var schema = mapper.createObjectNode(); slots.forEach((k, v) -> schema.set(k, v.value()));
        if (schema.toString().length() > 8192) throw new IllegalArgumentException("Criteria too large");
        if (List.of("cityId", "provinceId", "cityName").stream().filter(schema::has).count() > 1) throw new IllegalArgumentException("Ambiguous location");
        for (var entry : slots.entrySet()) {
            String key = entry.getKey(); var value = entry.getValue().value();
            if (key.equals("referencePriceExclusive")) {
                if (!value.isBoolean() || !value.booleanValue() || !schema.has("maxPrice")) throw new IllegalArgumentException("Invalid price");
            } else if (Set.of("rooms", "adults", "children").contains(key)) {
                int min = key.equals("children") ? 0 : 1, max = key.equals("rooms") ? 20 : 40;
                if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max)
                    throw new IllegalArgumentException("Invalid occupancy");
            } else if (Set.of("minPrice", "maxPrice").contains(key)) {
                if (!value.isNumber() || value.decimalValue().signum() < 0) throw new IllegalArgumentException("Invalid price");
            } else if (Set.of("accommodationTypes", "amenityCodes", "starRatings", "guestRatings").contains(key)) {
                int max = key.equals("starRatings") ? 5 : key.equals("amenityCodes") ? 10 : 20;
                if (!value.isArray() || value.size() > max) throw new IllegalArgumentException("Invalid filters");
                var unique = new HashSet<JsonNode>();
                for (var item : value) {
                    if (!unique.add(item)) throw new IllegalArgumentException("Duplicate filter");
                    boolean valid = switch (key) {
                        case "starRatings" -> item.isIntegralNumber() && item.canConvertToInt() && item.intValue() >= 1 && item.intValue() <= 5;
                        case "guestRatings" -> item.isNumber() && item.decimalValue().signum() >= 0 && item.decimalValue().compareTo(java.math.BigDecimal.TEN) <= 0;
                        case "amenityCodes" -> item.isTextual() && item.textValue().matches("[A-Z][A-Z0-9_]{0,63}");
                        default -> item.isTextual() && !item.textValue().isBlank() && item.textValue().length() <= 64;
                    };
                    if (!valid) throw new IllegalArgumentException("Invalid filter");
                }
            } else if (key.equals(PREFERENCES)) {
                if (!value.isArray() || value.isEmpty() || value.size() > MAX_PREFERENCES) throw new IllegalArgumentException("Invalid preferences");
                for (var wish : value) if (!wish.isTextual() || wish.textValue().strip().length() < 2 || wish.textValue().length() > MAX_PREFERENCE_LENGTH)
                    throw new IllegalArgumentException("Invalid preferences");
                if (textQuery(value).length() > MAX_TEXT_QUERY) throw new IllegalArgumentException("Invalid preferences");
            } else if (!value.isTextual() || value.textValue().isBlank() || value.textValue().length() > 200) {
                throw new IllegalArgumentException("Invalid criteria");
            }
            if (Set.of("cityId", "provinceId").contains(key) && !value.textValue().matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
                throw new IllegalArgumentException("Invalid location ID");
            if (key.equals("cityName") && value.textValue().length() > 120) throw new IllegalArgumentException("Invalid destination");
            if (Set.of("checkIn", "checkOut").contains(key) && !value.textValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
                throw new IllegalArgumentException("Invalid civil date");
        }
        if (schema.has("checkIn") || schema.has("checkOut")) {
            // Partial dates are retained for clarification, never admitted to a dated tool call.
            for (String key : List.of("checkIn", "checkOut")) if (schema.has(key)) LocalDate.parse(schema.get(key).textValue());
            if (schema.has("checkIn") && LocalDate.parse(schema.get("checkIn").textValue()).isBefore(LocalDate.now(clock.withZone(ZoneId.of("Asia/Ho_Chi_Minh")))))
                throw new IllegalArgumentException("Past stay");
            if (schema.has("checkIn") && schema.has("checkOut")) {
                long nights = ChronoUnit.DAYS.between(LocalDate.parse(schema.get("checkIn").textValue()), LocalDate.parse(schema.get("checkOut").textValue()));
                if (nights < 1 || nights > 30) throw new IllegalArgumentException("Invalid stay");
            }
        }
        if (schema.has("minPrice") && schema.has("maxPrice") && schema.get("minPrice").decimalValue().compareTo(schema.get("maxPrice").decimalValue()) > 0)
            throw new IllegalArgumentException("Invalid range");
        if (schema.has("referencePriceExclusive") && schema.has("minPrice")
                && schema.get("minPrice").decimalValue().compareTo(schema.get("maxPrice").decimalValue()) >= 0)
            throw new IllegalArgumentException("Invalid range");
    }
    public JsonNode confirmed(String key) {
        var slot = slots.get(key);
        return slot != null && (slot.origin() == Origin.USER_CONFIRMED || slot.origin() == Origin.USER_PROVIDED) ? slot.value() : null;
    }
    public Integer occupancy(String key) {
        var slot = slots.get(key);
        return slot != null && slot.origin() == Origin.USER_CONFIRMED ? slot.value().intValue() : null;
    }
    public boolean hasDestination() { return List.of("cityId", "provinceId", "cityName", "hotelName").stream().anyMatch(k -> confirmed(k) != null); }
    public boolean hasPreferences() { return confirmed(PREFERENCES) != null; }
    public List<String> preferences() {
        var result = new ArrayList<String>();
        if (hasPreferences()) confirmed(PREFERENCES).forEach(w -> result.add(w.textValue()));
        return List.copyOf(result);
    }
    /** The same criteria at the same revision, for the normal search that replaces an unavailable text search. */
    SearchCriteriaState withoutPreferences() {
        var next = new HashMap<>(slots); next.remove(PREFERENCES); return new SearchCriteriaState(next, revision);
    }
    private static String textQuery(JsonNode wishes) {
        var words = new ArrayList<String>(); wishes.forEach(w -> words.add(w.textValue())); return String.join(", ", words);
    }
    public boolean hasDates() { return confirmed("checkIn") != null && confirmed("checkOut") != null; }
    public boolean hasOccupancy() { return occupancy("rooms") != null && occupancy("adults") != null && occupancy("children") != null; }
    public JsonNode confirmedJson() {
        var result = new ObjectMapper().createObjectNode();
        slots.forEach((key, value) -> { if (confirmed(key) != null) result.set(key, confirmed(key)); }); return result;
    }
    /** What the extraction prompt may see: wishes stay out, so the prompt is the same with preference search on and off. */
    JsonNode promptJson() {
        var result = (com.fasterxml.jackson.databind.node.ObjectNode) confirmedJson(); result.remove(PREFERENCES); return result;
    }
    /** Exact inclusive superset for A01; the exclusive reference-price predicate is applied to fresh cards locally. */
    public com.fasterxml.jackson.databind.node.ObjectNode searchArguments() {
        var result = (com.fasterxml.jackson.databind.node.ObjectNode) confirmedJson(); result.remove("referencePriceExclusive");
        var wishes = result.remove(PREFERENCES);
        if (wishes != null) result.put("q", textQuery(wishes));
        return result;
    }
}
