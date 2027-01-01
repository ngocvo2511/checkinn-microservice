package com.example.aiagent.api;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Service-local strict request parsing. Exact key allowlists (unknown or authority fields such as userId, ownerId, role,
 * provenance, USER_CONFIRMED, hotelScope, toolCalls, verifiedPrice or available are rejected), duplicate-key detection,
 * no type coercion, no trailing tokens, bounded depth. Global Jackson configuration is untouched.
 */
final class AgentApiRequests {
    private AgentApiRequests() {}
    static final int MAX_MESSAGE_BYTES = 4096; // the existing context-entry bound; never loosened here
    private static final ObjectMapper STRICT = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(AgentApiSecurityConfiguration.MAX_BODY_BYTES).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    static final class Invalid extends RuntimeException {
        private final String code;
        Invalid(String code) { super(code, null, false, false); this.code = code; }
        String code() { return code; }
    }
    record Message(String message, long expectedRevision) {
        @Override public String toString() { return "MessageRequest[revision=" + expectedRevision + "]"; }
    }
    record Selection(long expectedRevision, String reference) {}
    /** Phase 7 typed READ command: a closed read type and an optional opaque reference (never a target ID). */
    record Read(long expectedRevision, com.example.aiagent.orchestration.ReadType readType, String reference) {}
    /** One of the closed confirmation shapes; the confirmationType selects an exact key allowlist. */
    sealed interface Confirmation permits OccupancyConfirmation, StayDatesConfirmation, DestinationConfirmation, FiltersConfirmation,
            CancelBookingConfirmation, CreateBookingConfirmation {}
    /** The live booking card, and the contact typed on it. The contact is used for one call and appears in no text form. */
    record CreateBookingConfirmation(long expectedRevision, String confirmationId, com.example.aiagent.tools.PersonalBookings.Contact contact,
                                     String acceptedCancellationPolicyVersion) implements Confirmation {
        @Override public String toString() { return "CreateBookingConfirmation[revision=" + expectedRevision + "]"; }
    }
    /** The contact rules of booking-service's CreateBookingRequest. */
    private record ContactRules(@NotBlank @Size(max = 255) String name, @NotBlank @Email @Size(max = 255) String email,
                                @NotBlank @Pattern(regexp = "^\\+?[0-9]{7,15}$") String phone) {
        @Override public String toString() { return "ContactRules[redacted]"; }
    }
    private static final jakarta.validation.Validator VALIDATOR = jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();
    /** Phase 8: the server-issued confirmation ID of the live cancellation card (never a booking ID). */
    record CancelBookingConfirmation(long expectedRevision, String confirmationId) implements Confirmation {}
    record OccupancyConfirmation(long expectedRevision, int adults, int children, int rooms) implements Confirmation {}
    record StayDatesConfirmation(long expectedRevision, String checkIn, String checkOut) implements Confirmation {}
    record DestinationConfirmation(long expectedRevision, String cityName) implements Confirmation {}
    /** Phase 7: the exact model-proposed catalog codes the server holds (each list may be empty, not both). */
    record FiltersConfirmation(long expectedRevision, List<String> accommodationTypes, List<String> amenityCodes) implements Confirmation {}

    static void emptyCreate(byte[] body) {
        if (body == null || body.length == 0) return;
        var root = object(body, Set.of()); // only {} is accepted: the client never chooses an ID or owner
        if (root.size() != 0) throw new Invalid("UNKNOWN_FIELD");
    }
    static Message message(byte[] body) {
        var root = object(body, Set.of("message", "expectedRevision"));
        var text = root.get("message");
        if (text == null || !text.isTextual() || text.textValue().isBlank()
                || text.textValue().getBytes(StandardCharsets.UTF_8).length > MAX_MESSAGE_BYTES) throw new Invalid("VALIDATION_ERROR");
        return new Message(text.textValue(), revision(root));
    }
    static Selection selection(byte[] body) {
        var root = object(body, Set.of("expectedRevision", "reference"));
        var reference = root.get("reference");
        if (reference == null || !reference.isTextual() || !reference.textValue().matches("ref_[A-Za-z0-9_-]{32}")) throw new Invalid("VALIDATION_ERROR");
        return new Selection(revision(root), reference.textValue());
    }
    static Read read(byte[] body) {
        var root = object(body, Set.of("expectedRevision", "readType", "reference"), Set.of("expectedRevision", "readType"));
        var type = root.get("readType");
        if (type == null || !type.isTextual()) throw new Invalid("VALIDATION_ERROR");
        com.example.aiagent.orchestration.ReadType readType;
        try { readType = com.example.aiagent.orchestration.ReadType.valueOf(type.textValue()); }
        catch (IllegalArgumentException unknown) { throw new Invalid("VALIDATION_ERROR"); }
        String reference = null;
        if (root.has("reference")) {
            var value = root.get("reference");
            if (!value.isTextual() || !value.textValue().matches("ref_[A-Za-z0-9_-]{32}")) throw new Invalid("VALIDATION_ERROR");
            reference = value.textValue();
        }
        return new Read(revision(root), readType, reference);
    }
    static OccupancyConfirmation occupancy(byte[] body) {
        var root = object(body, Set.of("expectedRevision", "confirmationType", "occupancy"));
        var type = root.get("confirmationType");
        if (type == null || !type.isTextual() || !type.textValue().equals("OCCUPANCY")) throw new Invalid("VALIDATION_ERROR");
        var occupancy = root.get("occupancy");
        if (occupancy == null || !occupancy.isObject()) throw new Invalid("VALIDATION_ERROR");
        fields(occupancy, Set.of("adults", "children", "rooms"));
        return new OccupancyConfirmation(revision(root), bounded(occupancy, "adults", 1, 40), bounded(occupancy, "children", 0, 40),
                bounded(occupancy, "rooms", 1, 20));
    }

    /**
     * Phase 4: OCCUPANCY (unchanged contract), STAY_DATES {@code {stay:{checkIn,checkOut}}} or DESTINATION
     * {@code {destination:{cityName}}}. Any other type keeps the original OCCUPANCY validation and error codes.
     */
    static Confirmation confirmation(byte[] body) {
        JsonNode root;
        try { root = body == null || body.length == 0 ? null : STRICT.readTree(body); }
        catch (java.io.IOException | RuntimeException malformed) { throw new Invalid("MALFORMED_JSON"); }
        var type = root != null && root.isObject() ? root.get("confirmationType") : null;
        String kind = type != null && type.isTextual() ? type.textValue() : "";
        return switch (kind) {
            case "STAY_DATES" -> {
                var stay = object(body, Set.of("expectedRevision", "confirmationType", "stay")).get("stay");
                if (stay == null || !stay.isObject()) throw new Invalid("VALIDATION_ERROR");
                fields(stay, Set.of("checkIn", "checkOut"));
                yield new StayDatesConfirmation(revision(root), civilDate(stay.get("checkIn")), civilDate(stay.get("checkOut")));
            }
            case "DESTINATION" -> {
                var destination = object(body, Set.of("expectedRevision", "confirmationType", "destination")).get("destination");
                if (destination == null || !destination.isObject()) throw new Invalid("VALIDATION_ERROR");
                fields(destination, Set.of("cityName"));
                var city = destination.get("cityName");
                if (city == null || !city.isTextual() || city.textValue().isBlank() || city.textValue().length() > 120
                        || city.textValue().codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT))
                    throw new Invalid("VALIDATION_ERROR");
                yield new DestinationConfirmation(revision(root), city.textValue());
            }
            case "FILTERS" -> {
                var filters = object(body, Set.of("expectedRevision", "confirmationType", "filters")).get("filters");
                if (filters == null || !filters.isObject()) throw new Invalid("VALIDATION_ERROR");
                fields(filters, Set.of("accommodationTypes", "amenityCodes"));
                var types = codes(filters.get("accommodationTypes")); var amenities = codes(filters.get("amenityCodes"));
                if (types.isEmpty() && amenities.isEmpty()) throw new Invalid("VALIDATION_ERROR");
                yield new FiltersConfirmation(revision(root), types, amenities);
            }
            case "CANCEL_BOOKING" -> {
                var root2 = object(body, Set.of("expectedRevision", "confirmationType", "confirmationId"));
                var id = root2.get("confirmationId");
                if (id == null || !id.isTextual() || !id.textValue().matches("cf_[A-Za-z0-9_-]{22}")) throw new Invalid("VALIDATION_ERROR");
                yield new CancelBookingConfirmation(revision(root2), id.textValue());
            }
            case "CREATE_BOOKING" -> {
                var root2 = object(body, Set.of("expectedRevision", "confirmationType", "confirmationId", "contact", "acceptedCancellationPolicyVersion"));
                var id = root2.get("confirmationId"); var contact = root2.get("contact"); var policy = root2.get("acceptedCancellationPolicyVersion");
                if (!id.isTextual() || !id.textValue().matches("cf_[A-Za-z0-9_-]{22}") || !contact.isObject()
                        || !policy.isTextual() || policy.textValue().isBlank() || policy.textValue().length() > 100) throw new Invalid("VALIDATION_ERROR");
                fields(contact, Set.of("name", "email", "phone"));
                var rules = new ContactRules(contact.get("name").textValue(), contact.get("email").textValue(), contact.get("phone").textValue());
                if (!VALIDATOR.validate(rules).isEmpty() || rules.name().codePoints().anyMatch(Character::isISOControl)) throw new Invalid("VALIDATION_ERROR");
                yield new CreateBookingConfirmation(revision(root2), id.textValue(),
                        new com.example.aiagent.tools.PersonalBookings.Contact(rules.name(), rules.email(), rules.phone()), policy.textValue());
            }
            default -> occupancy(body);
        };
    }
    /** Catalog code list: the existing code format, no duplicates, bounded; never a label. */
    private static List<String> codes(JsonNode value) {
        if (value == null || !value.isArray() || value.size() > 10) throw new Invalid("VALIDATION_ERROR");
        var out = new ArrayList<String>();
        for (var item : value) {
            if (!item.isTextual() || !item.textValue().matches("[A-Z][A-Z0-9_]{0,63}") || out.contains(item.textValue())) throw new Invalid("VALIDATION_ERROR");
            out.add(item.textValue());
        }
        return List.copyOf(out);
    }
    private static String civilDate(JsonNode value) {
        if (value == null || !value.isTextual() || !value.textValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new Invalid("VALIDATION_ERROR");
        try { java.time.LocalDate.parse(value.textValue()); } catch (java.time.DateTimeException invalid) { throw new Invalid("VALIDATION_ERROR"); }
        return value.textValue();
    }

    private static JsonNode object(byte[] body, Set<String> keys) { return object(body, keys, keys); }
    /** Exact allowlist {@code keys}; every key of {@code required} present. */
    private static JsonNode object(byte[] body, Set<String> keys, Set<String> required) {
        if (body == null || body.length == 0) throw new Invalid("MALFORMED_JSON");
        JsonNode root;
        try { root = STRICT.readTree(body); }
        catch (java.io.IOException | RuntimeException malformed) { throw new Invalid("MALFORMED_JSON"); }
        if (root == null || !root.isObject()) throw new Invalid("MALFORMED_JSON");
        var names = new HashSet<String>(); root.fieldNames().forEachRemaining(names::add);
        if (!keys.containsAll(names)) throw new Invalid("UNKNOWN_FIELD");
        if (!names.containsAll(required)) throw new Invalid("VALIDATION_ERROR");
        return root;
    }
    private static void fields(JsonNode node, Set<String> required) {
        var names = new HashSet<String>(); node.fieldNames().forEachRemaining(names::add);
        if (!required.containsAll(names)) throw new Invalid("UNKNOWN_FIELD");
        if (!names.containsAll(required)) throw new Invalid("VALIDATION_ERROR");
    }
    private static long revision(JsonNode root) {
        var value = root.get("expectedRevision");
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw new Invalid("VALIDATION_ERROR");
        return value.longValue();
    }
    private static int bounded(JsonNode node, String key, int min, int max) {
        var value = node.get(key);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max)
            throw new Invalid("VALIDATION_ERROR");
        return value.intValue();
    }
}
