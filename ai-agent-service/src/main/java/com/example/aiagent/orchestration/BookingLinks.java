package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.*;

/**
 * Phase 8 "Đặt phòng này" handoff. A link to the existing {@code /booking} page is built only when all hold:
 * <ul>
 *   <li>this turn's grounded answer has an A05 availability fact saying the room is available, at the committed
 *       criteria revision (the room came from a trusted selection or reference: the READ policy only checks those);</li>
 *   <li>stay dates are USER_CONFIRMED/USER_PROVIDED and equal the A05 dates; adults, children and rooms are USER_CONFIRMED and
 *       rooms equals the A05 quantity;</li>
 *   <li>the room's name, hotel and base price come from A04 evidence for that room, or its entry in A03 evidence (both are the
 *       same public catalog projection), at the same criteria revision, and the hotel's name from A02 evidence or the result set.</li>
 * </ul>
 * The price is that base price exactly as read (no rounding or unit change). booking-service re-checks it: a booking is
 * refused unless {@code unitPrice} equals the catalog base price, and totals are computed from the catalog.
 */
final class BookingLinks {
    private BookingLinks() {}

    static Map<String, PublicAgentView.BookingLink> forTurn(ConversationState state, GroundingGate.Answer answer) {
        if (state == null || answer == null || !answer.category().equals("GROUNDED")) return Map.of();
        var criteria = state.criteria();
        var out = new LinkedHashMap<String, PublicAgentView.BookingLink>();
        for (var fact : answer.facts()) {
            if (fact.toolId() != ToolId.A05 || fact.criteriaRevision() != criteria.revision()) continue;
            String roomId = text(fact.values().get("roomTypeId"));
            var offer = roomId == null ? null : offer(state, fact.values(), room(state, answer, roomId));
            if (offer == null) continue;
            var params = new LinkedHashMap<String, String>();
            params.put("hotelId", offer.hotelId()); params.put("hotelName", offer.hotelName());
            params.put("roomId", roomId); params.put("roomName", offer.roomName());
            params.put("roomPrice", offer.basePrice().toPlainString());
            params.put("checkIn", offer.checkIn()); params.put("checkOut", offer.checkOut());
            params.put("adults", Integer.toString(offer.adults())); params.put("children", Integer.toString(offer.children()));
            params.put("rooms", Integer.toString(offer.rooms())); params.put("quantity", Integer.toString(offer.rooms()));
            out.put(roomId, new PublicAgentView.BookingLink("/booking", params));
        }
        return Map.copyOf(out);
    }

    /** A room that can be booked for the confirmed stay. Every condition above except the age of the two facts, which the caller chose. */
    record Offer(String hotelId, String hotelName, String roomTypeId, String roomName, BigDecimal basePrice, String checkIn, String checkOut,
                 int adults, int children, int rooms) {}
    /** {@code availability}: an A05 projection at the current criteria revision; {@code room}: the same room's A04/A03 projection. */
    static Offer offer(ConversationState state, JsonNode availability, JsonNode room) {
        if (availability == null || room == null) return null;
        var criteria = state.criteria();
        var checkIn = criteria.confirmed("checkIn"); var checkOut = criteria.confirmed("checkOut");
        Integer adults = criteria.occupancy("adults"), children = criteria.occupancy("children"), rooms = criteria.occupancy("rooms");
        if (checkIn == null || checkOut == null || !checkIn.isTextual() || !checkOut.isTextual() || adults == null || children == null || rooms == null)
            return null;
        String roomId = text(availability.get("roomTypeId"));
        if (roomId == null || !availability.path("available").isBoolean() || !availability.get("available").booleanValue()
                || !checkIn.textValue().equals(text(availability.get("checkIn"))) || !checkOut.textValue().equals(text(availability.get("checkOut")))
                || !availability.path("quantity").isIntegralNumber() || availability.get("quantity").intValue() != rooms) return null;
        if (!roomId.equals(text(room.get("roomTypeId")))) return null;
        String hotelId = text(room.get("hotelId")), roomName = text(room.get("name"));
        var price = room.get("basePrice");
        String hotelName = hotelName(state, hotelId);
        if (hotelId == null || roomName == null || hotelName == null || price == null || !price.isNumber() || price.decimalValue().signum() <= 0) return null;
        return new Offer(hotelId, hotelName, roomId, roomName, price.decimalValue(), checkIn.textValue(), checkOut.textValue(), adults, children, rooms);
    }

    /** A04 projection of the room (or its A03 list entry): this answer first, then stored evidence of the same criteria revision. */
    private static JsonNode room(ConversationState state, GroundingGate.Answer answer, String roomId) {
        for (var fact : answer.facts())
            if (fact.toolId() == ToolId.A04 && fact.criteriaRevision() == state.criteria().revision() && roomId.equals(text(fact.values().get("roomTypeId"))))
                return fact.values();
        JsonNode found = null;
        for (var record : state.evidence())
            if (record.toolId() == ToolId.A04 && record.criteriaRevision() == state.criteria().revision()
                    && roomId.equals(text(record.facts().get("roomTypeId"))) && Objects.equals(record.roomHotels().get(roomId), text(record.facts().get("hotelId"))))
                found = record.facts(); // latest wins
            else if (record.toolId() == ToolId.A03 && record.criteriaRevision() == state.criteria().revision())
                for (var entry : record.facts().path("rooms"))
                    if (roomId.equals(text(entry.get("roomTypeId"))) && Objects.equals(record.roomHotels().get(roomId), text(entry.get("hotelId"))))
                        found = entry;
        return found;
    }

    private static String hotelName(ConversationState state, String hotelId) { return hotelName(state.evidence(), state.resultSet(), hotelId); }

    /** The name as code read it, however long ago; null when it was not read. */
    static String hotelName(java.util.List<EvidenceLedger.Record> evidence, ResultSetReferences results, String hotelId) {
        if (hotelId == null) return null;
        String name = null;
        for (var record : evidence)
            if (record.toolId() == ToolId.A02 && hotelId.equals(text(record.facts().get("hotelId")))) name = text(record.facts().get("name"));
        if (name == null && results != null)
            for (var entry : results.entries()) if (entry.hotelId().equals(hotelId)) name = entry.name();
        return name == null || name.isBlank() || name.length() > 200 ? null : name;
    }

    private static String text(JsonNode node) { return node != null && node.isTextual() ? node.textValue() : null; }
}
