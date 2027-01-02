package com.example.aiagent.orchestration;

import com.example.aiagent.itinerary.ItineraryView;
import com.example.aiagent.itinerary.PlanRequest;
import com.example.aiagent.itinerary.PlanningRejected;
import com.example.aiagent.tools.ToolId;
import com.example.aiagent.tools.ToolResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.*;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;

/**
 * Versioned JSON envelope of one stored conversation for {@link RedisConversationStore}:
 * <pre>{"v":1,"owner":"&lt;sha256 hex&gt;","revision":n,"expiresAtMs":n,"state":{...}}</pre>
 * The four header fields are always written first and in this order, so the Redis scripts can read them with one
 * anchored pattern without decoding the state. {@link Instant}s are ISO-8601 text, enums are names. Embedded
 * {@link JsonNode} values (criteria slots, evidence facts) are written in a tagged form that keeps the exact node type
 * (text, int, long, decimal with its scale, double, ...), so a state read back is equal to the state written.
 * <p>Any missing field, wrong type, unknown version or inconsistent header is {@link Corrupt}; the store then treats the
 * conversation as not found. No message text, owner or ID is ever put in an exception.
 */
final class ConversationStateCodec {
    static final int VERSION = 1;
    private static final ObjectMapper JSON = JsonMapper.builder().addModule(new JavaTimeModule()).build();
    private ConversationStateCodec() {}

    /** Decoding failure. {@code code} is a fixed category for logs. */
    static final class Corrupt extends RuntimeException {
        private final String code;
        Corrupt(String code) { super(code, null, false, false); this.code = code; }
        String code() { return code; }
    }
    /** Stored owner binding (SHA-256 hex of the verified subject, never the subject itself) and the state. */
    record Envelope(String ownerHash, ConversationState state) {
        @Override public String toString() { return "Envelope[revision=" + state.revision() + "]"; }
    }

    static String header(String ownerHash, long revision, long expiresAtMs) {
        return "{\"v\":" + VERSION + ",\"owner\":\"" + ownerHash + "\",\"revision\":" + revision + ",\"expiresAtMs\":" + expiresAtMs + ",\"state\":";
    }

    static String encode(String ownerHash, ConversationState state) {
        if (ownerHash == null || !ownerHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Owner hash required");
        try {
            return header(ownerHash, state.revision(), state.expiresAt().toEpochMilli()) + JSON.writeValueAsString(state(state)) + "}";
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) { throw new IllegalArgumentException("State not serializable"); }
    }

    static Envelope decode(String raw, String expectedId) {
        if (raw == null) throw new Corrupt("MISSING");
        JsonNode root;
        try { root = JSON.readTree(raw); } catch (Exception malformed) { throw new Corrupt("MALFORMED_JSON"); }
        if (root == null || !root.isObject()) throw new Corrupt("NOT_OBJECT");
        if (!root.path("v").isIntegralNumber() || root.path("v").longValue() != VERSION) throw new Corrupt("VERSION");
        if (root.size() != 5) throw new Corrupt("ENVELOPE_FIELDS");
        String owner = text(root, "owner", false);
        if (!owner.matches("[0-9a-f]{64}")) throw new Corrupt("OWNER");
        long revision = integer(root, "revision"), expiresAtMs = integer(root, "expiresAtMs");
        // The scripts read the header by its fixed prefix; Java must see the same header.
        if (!raw.startsWith(header(owner, revision, expiresAtMs))) throw new Corrupt("HEADER");
        ConversationState state;
        try { state = state(object(root, "state")); }
        catch (Corrupt corrupt) { throw corrupt; }
        catch (RuntimeException invalid) { throw new Corrupt("INVALID_STATE"); }
        if (state.revision() != revision || state.expiresAt().toEpochMilli() != expiresAtMs) throw new Corrupt("HEADER_MISMATCH");
        if (expectedId != null && !expectedId.equals(state.conversationId())) throw new Corrupt("ID_MISMATCH");
        return new Envelope(owner, state);
    }

    // ------------------------------------------------------------------ writing
    private static ObjectNode state(ConversationState s) {
        var n = JSON.createObjectNode();
        n.put("id", s.conversationId()).put("revision", s.revision()).put("totalMessages", s.totalMessages());
        var messages = n.putArray("recentMessages");
        for (var m : s.recentMessages()) {
            var message = messages.addObject().put("user", m.user()).put("text", m.text());
            if (m.withheld()) message.put("withheld", true);
        }
        n.set("criteria", criteria(s.criteria()));
        var evidence = n.putArray("evidence");
        for (var r : s.evidence()) evidence.add(record(r));
        instant(n, "lastActivity", s.lastActivity()); instant(n, "expiresAt", s.expiresAt());
        n.set("selection", s.selection() == null ? NullNode.instance : selection(s.selection()));
        n.set("resultSet", s.resultSet() == null ? NullNode.instance : resultSet(s.resultSet()));
        var receipts = n.putArray("confirmationEvents"); s.confirmationEvents().forEach(receipts::add);
        instant(n, "lastConfirmationAt", s.lastConfirmationAt());
        var p = s.pendingClarification();
        if (p == null) n.putNull("pendingClarification");
        else n.putObject("pendingClarification").put("conversationId", p.conversationId()).put("revision", p.revision())
                .put("criteriaRevision", p.criteriaRevision()).put("slot", p.slot() == null ? null : p.slot().name());
        if (s.personal() != null) n.set("personal", personal(s.personal())); // absent before Phase 8: stored bytes unchanged
        if (s.itinerary() != null) n.set("itinerary", itinerary(s.itinerary()));
        return n;
    }
    /** Phase 8: opaque booking references, the pending cancellation and its receipts. Never a credential. */
    private static ObjectNode personal(PersonalState p) {
        var n = JSON.createObjectNode();
        var bookings = n.putArray("bookings");
        for (var b : p.bookings()) { var o = bookings.addObject().put("bookingId", b.bookingId()).put("issuedRevision", b.issuedRevision()); instant(o, "expiresAt", b.expiresAt()); }
        var w = p.pendingWrite();
        if (w == null) n.putNull("pendingWrite");
        else {
            var o = n.putObject("pendingWrite").put("confirmationId", w.confirmationId()).put("type", w.type()).put("bookingId", w.bookingId())
                    .put("fingerprint", w.fingerprint()).put("revision", w.revision());
            instant(o, "expiresAt", w.expiresAt());
            o.put("hotelName", w.hotelName()).put("roomName", w.roomName()).put("checkIn", w.checkIn()).put("checkOut", w.checkOut())
                    .put("outcome", w.outcome()).put("refundAmount", w.refundAmount() == null ? null : w.refundAmount().toPlainString()).put("currency", w.currency());
            instant(o, "freeCancellationUntil", w.freeCancellationUntil());
            var b = w.booking();
            if (b != null) o.putObject("booking").put("idempotencyKey", b.idempotencyKey()).put("hotelId", b.hotelId()).put("roomTypeId", b.roomTypeId())
                    .put("adults", b.adults()).put("children", b.children()).put("rooms", b.rooms()).put("nights", b.nights())
                    .put("unitPrice", b.unitPrice().toPlainString()).put("totalAmount", b.totalAmount().toPlainString())
                    .put("policyVersion", b.policyVersion()).put("checkInTime", b.checkInTime()).put("timeZone", b.timeZone())
                    .put("freeCancellationHours", b.freeCancellationHours()).put("existingBooking", b.existingBooking())
                    .put("unresolved", b.unresolved());
        }
        var receipts = n.putArray("receipts");
        for (var r : p.receipts()) {
            var o = receipts.addObject().put("confirmationId", r.confirmationId()).put("type", r.type()).put("outcome", r.outcome())
                    .put("refundAmount", r.refundAmount() == null ? null : r.refundAmount().toPlainString()).put("currency", r.currency());
            instant(o, "at", r.at());
            if (r.bookingId() != null) { o.put("bookingId", r.bookingId()); instant(o, "holdExpiresAt", r.holdExpiresAt()); }
        }
        return n;
    }
    private static ObjectNode itinerary(ItineraryState s) {
        var n = JSON.createObjectNode().put("revision", s.revision());
        if (s.draft() != null) {
            var draft = n.putObject("draft").put("destination", s.draft().destination());
            draft.set("request", s.draft().request().toJson());
            draft.set("plan", JSON.valueToTree(s.draft().plan()));
        }
        if (s.pending() != null) {
            var pending = n.putObject("pending").put("adjusts", s.pending().adjusts());
            var wish = s.pending().wish();
            var w = pending.putObject("wish").put("destination", wish.destination()).put("start", wish.start() == null ? null : wish.start().toString())
                    .put("end", wish.end() == null ? null : wish.end().toString()).put("days", wish.days()).put("pace", wish.pace() == null ? null : wish.pace().name())
                    .put("meals", wish.meals());
            w.set("interests", JSON.valueToTree(wish.interests().stream().sorted().toList()));
            w.set("include", JSON.valueToTree(wish.include())); w.set("exclude", JSON.valueToTree(wish.exclude())); w.set("chosen", JSON.valueToTree(wish.chosen()));
            pending.set("choices", JSON.valueToTree(s.pending().choices()));
        }
        return n;
    }
    private static ObjectNode criteria(SearchCriteriaState c) {
        var n = JSON.createObjectNode().put("revision", c.revision());
        var slots = n.putObject("slots");
        new TreeMap<>(c.slots()).forEach((k, v) -> slots.putObject(k).put("origin", v.origin().name()).set("value", tagged(v.value())));
        return n;
    }
    private static ObjectNode record(EvidenceLedger.Record r) {
        var n = JSON.createObjectNode().put("id", r.id()).put("toolId", r.toolId() == null ? null : r.toolId().name())
                .put("fingerprint", r.fingerprint()).put("sourceRoute", r.sourceRoute()).put("requestId", r.requestId());
        instant(n, "retrievedAt", r.retrievedAt()); instant(n, "checkedAt", r.checkedAt());
        n.put("criteriaRevision", r.criteriaRevision());
        var hotels = n.putArray("hotelIds"); new TreeSet<>(r.hotelIds()).forEach(hotels::add);
        var rooms = n.putObject("roomHotels"); new TreeMap<>(r.roomHotels()).forEach(rooms::put);
        n.set("facts", tagged(r.facts()));
        n.put("status", r.status() == null ? null : r.status().name()).put("turnId", r.turnId());
        return n;
    }
    private static ObjectNode selection(SelectedTarget t) {
        var n = JSON.createObjectNode().put("conversationId", t.conversationId()).put("evidenceId", t.evidenceId())
                .put("hotelId", t.hotelId()).put("roomTypeId", t.roomTypeId())
                .put("identityRevision", t.identityRevision()).put("criteriaRevision", t.criteriaRevision());
        instant(n, "expiresAt", t.expiresAt());
        return n;
    }
    private static ObjectNode resultSet(ResultSetReferences r) {
        var n = JSON.createObjectNode().put("session", r.session()).put("criteriaRevision", r.criteriaRevision());
        instant(n, "expiresAt", r.expiresAt());
        var entries = n.putArray("entries");
        for (var e : r.entries()) entries.addObject().put("hotelId", e.hotelId()).put("name", e.name()).put("ordinal", e.ordinal());
        return n;
    }
    private static void instant(ObjectNode n, String field, Instant value) { if (value == null) n.putNull(field); else n.put(field, value.toString()); }

    /**
     * Type-preserving form of an embedded JSON value: objects, arrays, booleans and null stay native; every scalar string
     * or number becomes a string with a one-letter type prefix ({@code "s:text"}, {@code "i:5"}, {@code "m:1.50"}, ...).
     */
    static JsonNode tagged(JsonNode node) {
        return switch (node) {
            case ObjectNode o -> { var out = JSON.createObjectNode(); o.fields().forEachRemaining(e -> out.set(e.getKey(), tagged(e.getValue()))); yield out; }
            case ArrayNode a -> { var out = JSON.createArrayNode(); a.forEach(item -> out.add(tagged(item))); yield out; }
            case BooleanNode b -> b;
            case NullNode n -> n;
            case TextNode t -> TextNode.valueOf("s:" + t.textValue());
            case IntNode i -> TextNode.valueOf("i:" + i.intValue());
            case LongNode l -> TextNode.valueOf("l:" + l.longValue());
            case ShortNode h -> TextNode.valueOf("h:" + h.shortValue());
            case BigIntegerNode g -> TextNode.valueOf("g:" + g.bigIntegerValue());
            case DecimalNode m -> TextNode.valueOf("m:" + m.decimalValue());
            case DoubleNode d -> TextNode.valueOf("d:" + d.doubleValue());
            case FloatNode f -> TextNode.valueOf("f:" + f.floatValue());
            default -> throw new IllegalArgumentException("Unsupported JSON node");
        };
    }

    // ------------------------------------------------------------------ reading
    private static ConversationState state(JsonNode n) {
        var messages = new ArrayList<ConversationState.Message>();
        for (var m : array(n, "recentMessages")) {
            if (!m.path("user").isBoolean() || m.has("withheld") && !m.get("withheld").isBoolean()) throw new Corrupt("MESSAGE");
            messages.add(new ConversationState.Message(m.get("user").booleanValue(), text(m, "text", true), m.path("withheld").booleanValue()));
        }
        var evidence = new ArrayList<EvidenceLedger.Record>();
        for (var r : array(n, "evidence")) evidence.add(record(r));
        var receipts = new ArrayList<String>();
        for (var e : array(n, "confirmationEvents")) { if (!e.isTextual()) throw new Corrupt("RECEIPT"); receipts.add(e.textValue()); }
        var p = n.get("pendingClarification");
        if (p == null) throw new Corrupt("FIELD");
        var pending = p.isNull() ? null : new PendingClarification(text(p, "conversationId", true), integer(p, "revision"),
                integer(p, "criteriaRevision"), enumValue(PendingClarification.Slot.class, text(p, "slot", true)));
        var selection = n.get("selection"); var results = n.get("resultSet");
        if (selection == null || results == null) throw new Corrupt("FIELD");
        return new ConversationState(text(n, "id", false), integer(n, "revision"), integer(n, "totalMessages"), messages,
                criteria(object(n, "criteria")), evidence, instant(n, "lastActivity", true), instant(n, "expiresAt", false),
                selection.isNull() ? null : selection(selection), results.isNull() ? null : resultSet(results),
                receipts, instant(n, "lastConfirmationAt", true), pending, personal(n.get("personal")), itinerary(n.get("itinerary")));
    }
    /** Absent (state written before Phase 8) or null: no personal state. */
    private static PersonalState personal(JsonNode n) {
        if (n == null || n.isNull()) return null;
        if (!n.isObject()) throw new Corrupt("PERSONAL");
        var bookings = new ArrayList<PersonalState.BookingRef>();
        for (var b : array(n, "bookings")) bookings.add(new PersonalState.BookingRef(text(b, "bookingId", false), integer(b, "issuedRevision"), instant(b, "expiresAt", false)));
        var w = n.get("pendingWrite");
        if (w == null) throw new Corrupt("FIELD");
        var created = w.hasNonNull("booking") ? newBooking(object(w, "booking")) : null;
        var pending = w.isNull() ? null : new PersonalState.PendingWrite(text(w, "confirmationId", false), text(w, "type", false),
                text(w, "bookingId", created != null), text(w, "fingerprint", created != null), integer(w, "revision"), instant(w, "expiresAt", false),
                text(w, "hotelName", true), text(w, "roomName", true), text(w, "checkIn", true), text(w, "checkOut", true),
                text(w, "outcome", false), amount(w, "refundAmount"), text(w, "currency", true), instant(w, "freeCancellationUntil", true), created);
        var receipts = new ArrayList<PersonalState.WriteReceipt>();
        for (var r : array(n, "receipts")) receipts.add(new PersonalState.WriteReceipt(text(r, "confirmationId", false), text(r, "type", false),
                text(r, "outcome", false), amount(r, "refundAmount"), text(r, "currency", true), instant(r, "at", false),
                r.has("bookingId") ? text(r, "bookingId", false) : null, r.has("bookingId") ? instant(r, "holdExpiresAt", true) : null));
        return new PersonalState(bookings, pending, receipts);
    }
    private static PersonalState.NewBooking newBooking(JsonNode b) {
        var price = amount(b, "unitPrice"); var total = amount(b, "totalAmount");
        if (price == null || total == null) throw new Corrupt("AMOUNT");
        return new PersonalState.NewBooking(text(b, "idempotencyKey", false), text(b, "hotelId", false), text(b, "roomTypeId", false),
                (int) integer(b, "adults"), (int) integer(b, "children"), (int) integer(b, "rooms"), (int) integer(b, "nights"), price, total,
                text(b, "policyVersion", false), text(b, "checkInTime", false), text(b, "timeZone", false),
                (int) integer(b, "freeCancellationHours"), text(b, "existingBooking", false), b.path("unresolved").asBoolean());
    }
    /** Absent in states without an itinerary, among them every state written before the function existed. */
    private static ItineraryState itinerary(JsonNode n) {
        if (n == null || n.isNull()) return null;
        try {
            ItineraryState.Draft draft = null;
            if (n.has("draft")) {
                var d = object(n, "draft");
                draft = new ItineraryState.Draft(text(d, "destination", true), PlanRequest.fromJson(object(d, "request")), JSON.treeToValue(object(d, "plan"), ItineraryView.class));
            }
            ItineraryState.Pending pending = null;
            if (n.has("pending")) {
                var p = object(n, "pending");
                pending = new ItineraryState.Pending(p.path("adjusts").asBoolean(), JSON.treeToValue(wish(object(p, "wish")), ItineraryState.Wish.class),
                        List.of(JSON.treeToValue(array(p, "choices"), ItineraryState.Choice[].class)));
            }
            return new ItineraryState(integer(n, "revision"), draft, pending);
        } catch (com.fasterxml.jackson.core.JsonProcessingException | PlanningRejected invalid) { throw new Corrupt("ITINERARY"); }
    }
    private static JsonNode wish(JsonNode n) {
        for (String list : List.of("interests", "include", "exclude", "chosen")) array(n, list);
        return n;
    }
    private static BigDecimal amount(JsonNode n, String field) {
        String value = text(n, field, true);
        try { return value == null ? null : new BigDecimal(value); } catch (NumberFormatException invalid) { throw new Corrupt("AMOUNT"); }
    }
    private static SearchCriteriaState criteria(JsonNode n) {
        var slots = new HashMap<String, SearchCriteriaState.Slot>();
        var fields = object(n, "slots").fields();
        while (fields.hasNext()) {
            var e = fields.next();
            if (!e.getValue().isObject()) throw new Corrupt("SLOT");
            slots.put(e.getKey(), new SearchCriteriaState.Slot(untagged(e.getValue().get("value")),
                    enumValue(SearchCriteriaState.Origin.class, text(e.getValue(), "origin", false))));
        }
        return new SearchCriteriaState(slots, integer(n, "revision"));
    }
    private static EvidenceLedger.Record record(JsonNode n) {
        var hotels = new HashSet<String>();
        for (var h : array(n, "hotelIds")) { if (!h.isTextual()) throw new Corrupt("HOTEL_IDS"); hotels.add(h.textValue()); }
        var rooms = new HashMap<String, String>();
        var entries = object(n, "roomHotels").fields();
        while (entries.hasNext()) { var e = entries.next(); if (!e.getValue().isTextual()) throw new Corrupt("ROOM_HOTELS"); rooms.put(e.getKey(), e.getValue().textValue()); }
        String tool = text(n, "toolId", true), status = text(n, "status", true);
        return new EvidenceLedger.Record(text(n, "id", true), tool == null ? null : enumValue(ToolId.class, tool), text(n, "fingerprint", true),
                text(n, "sourceRoute", true), text(n, "requestId", true), instant(n, "retrievedAt", true), instant(n, "checkedAt", true),
                integer(n, "criteriaRevision"), hotels, rooms, untagged(n.get("facts")),
                status == null ? null : enumValue(ToolResult.Status.class, status), text(n, "turnId", true));
    }
    private static SelectedTarget selection(JsonNode n) {
        return SelectedTarget.restore(text(n, "conversationId", true), text(n, "evidenceId", true), text(n, "hotelId", true),
                text(n, "roomTypeId", true), integer(n, "identityRevision"), integer(n, "criteriaRevision"), instant(n, "expiresAt", true));
    }
    private static ResultSetReferences resultSet(JsonNode n) {
        var entries = new ArrayList<ResultSetReferences.Identity>();
        for (var e : array(n, "entries")) {
            if (!e.path("ordinal").isInt()) throw new Corrupt("ENTRY");
            entries.add(new ResultSetReferences.Identity(text(e, "hotelId", true), text(e, "name", true), e.get("ordinal").intValue()));
        }
        return ResultSetReferences.restore(text(n, "session", true), integer(n, "criteriaRevision"), instant(n, "expiresAt", true), entries);
    }
    static JsonNode untagged(JsonNode n) {
        if (n == null) throw new Corrupt("TAGGED_VALUE");
        if (n.isObject()) { var o = JsonNodeFactory.instance.objectNode(); n.fields().forEachRemaining(e -> o.set(e.getKey(), untagged(e.getValue()))); return o; }
        if (n.isArray()) { var a = JsonNodeFactory.instance.arrayNode(); n.forEach(item -> a.add(untagged(item))); return a; }
        if (n.isBoolean()) return BooleanNode.valueOf(n.booleanValue());
        if (n.isNull()) return NullNode.instance;
        String v = n.isTextual() ? n.textValue() : "";
        if (v.length() < 2 || v.charAt(1) != ':') throw new Corrupt("TAGGED_VALUE");
        String value = v.substring(2);
        try {
            return switch (v.charAt(0)) {
                case 's' -> TextNode.valueOf(value);
                case 'i' -> IntNode.valueOf(Integer.parseInt(value));
                case 'l' -> LongNode.valueOf(Long.parseLong(value));
                case 'h' -> ShortNode.valueOf(Short.parseShort(value));
                case 'g' -> BigIntegerNode.valueOf(new BigInteger(value));
                case 'm' -> DecimalNode.valueOf(new BigDecimal(value));
                case 'd' -> DoubleNode.valueOf(Double.parseDouble(value));
                case 'f' -> FloatNode.valueOf(Float.parseFloat(value));
                default -> throw new Corrupt("TAGGED_VALUE");
            };
        } catch (NumberFormatException invalid) { throw new Corrupt("TAGGED_VALUE"); }
    }
    private static String text(JsonNode n, String field, boolean nullable) {
        var v = n.get(field);
        if (v == null || v.isNull() && !nullable || !v.isNull() && !v.isTextual()) throw new Corrupt("FIELD");
        return v.isNull() ? null : v.textValue();
    }
    private static long integer(JsonNode n, String field) {
        var v = n.get(field);
        if (v == null || !v.isIntegralNumber() || !v.canConvertToLong()) throw new Corrupt("FIELD");
        return v.longValue();
    }
    private static Instant instant(JsonNode n, String field, boolean nullable) {
        String value = text(n, field, nullable);
        try { return value == null ? null : Instant.parse(value); } catch (RuntimeException invalid) { throw new Corrupt("INSTANT"); }
    }
    private static JsonNode object(JsonNode n, String field) {
        var v = n.get(field); if (v == null || !v.isObject()) throw new Corrupt("FIELD"); return v;
    }
    private static JsonNode array(JsonNode n, String field) {
        var v = n.get(field); if (v == null || !v.isArray()) throw new Corrupt("FIELD"); return v;
    }
    private static <E extends Enum<E>> E enumValue(Class<E> type, String name) {
        if (name == null) return null;
        try { return Enum.valueOf(type, name); } catch (IllegalArgumentException unknown) { throw new Corrupt("ENUM"); }
    }
}
