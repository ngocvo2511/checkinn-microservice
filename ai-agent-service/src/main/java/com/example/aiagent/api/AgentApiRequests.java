package com.example.aiagent.api;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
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
    record OccupancyConfirmation(long expectedRevision, int adults, int children, int rooms) {}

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

    private static JsonNode object(byte[] body, Set<String> keys) {
        if (body == null || body.length == 0) throw new Invalid("MALFORMED_JSON");
        JsonNode root;
        try { root = STRICT.readTree(body); }
        catch (java.io.IOException | RuntimeException malformed) { throw new Invalid("MALFORMED_JSON"); }
        if (root == null || !root.isObject()) throw new Invalid("MALFORMED_JSON");
        fields(root, keys);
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
