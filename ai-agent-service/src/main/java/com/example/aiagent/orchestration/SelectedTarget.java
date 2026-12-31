package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import java.time.*;
import java.util.*;

/** Server-owned identity binding. Construction is restricted to verified session evidence. */
public final class SelectedTarget {
    public enum Type { HOTEL, ROOM }
    private final String conversationId, evidenceId, hotelId, roomTypeId;
    /** {@code identityRevision}: criteria revision of the binding evidence; {@code criteriaRevision}: revision it is valid for. */
    private final long identityRevision, criteriaRevision;
    private final Instant expiresAt;
    private SelectedTarget(String conversationId, EvidenceLedger.Record record, String hotelId, String roomTypeId) {
        this(conversationId, record.id(), hotelId, roomTypeId, record.criteriaRevision(), record.criteriaRevision(), record.retrievedAt().plusSeconds(30));
    }
    private SelectedTarget(String conversationId, String evidenceId, String hotelId, String roomTypeId,
                           long identityRevision, long criteriaRevision, Instant expiresAt) {
        this.conversationId = conversationId; this.evidenceId = evidenceId; this.hotelId = hotelId; this.roomTypeId = roomTypeId;
        this.identityRevision = identityRevision; this.criteriaRevision = criteriaRevision; this.expiresAt = expiresAt;
    }
    String hotelId() { return hotelId; }
    String roomTypeId() { return roomTypeId; }
    long criteriaRevision() { return criteriaRevision; }
    // Package-private storage accessors (RedisConversationStore envelope); never a resolution or binding path.
    String conversationId() { return conversationId; }
    String evidenceId() { return evidenceId; }
    long identityRevision() { return identityRevision; }
    Instant expiresAt() { return expiresAt; }
    /** Rebuilds a binding exactly as it was stored by this application; {@link #scope} re-checks it against evidence. */
    static SelectedTarget restore(String conversationId, String evidenceId, String hotelId, String roomTypeId,
                                  long identityRevision, long criteriaRevision, Instant expiresAt) {
        return new SelectedTarget(conversationId, evidenceId, hotelId, roomTypeId, identityRevision, criteriaRevision, expiresAt);
    }
    /** Internal selection event: an evidence reference + zero-based public projection ordinal, never a target ID. */
    static SelectedTarget bind(ConversationState state, String evidenceId, Type type, int ordinal, Clock clock) {
        if (type == null || ordinal < 0 || ordinal >= 5) throw new IllegalArgumentException("Invalid selection");
        var record = new EvidenceLedger(state.evidence(), state.criteria().revision(), "selection", clock)
                .find(evidenceId).orElseThrow(() -> new IllegalArgumentException("Selection evidence unavailable"));
        String hotel, room = null;
        if (record.toolId() == ToolId.A02 && type == Type.HOTEL && ordinal == 0) {
            hotel = record.facts().path("hotelId").asText();
        } else if (record.toolId() == ToolId.A04 && ordinal == 0) {
            hotel = record.facts().path("hotelId").asText();
            if (type == Type.ROOM) room = record.facts().path("roomTypeId").asText();
        } else if (record.toolId() == ToolId.A03 && ordinal < record.facts().path("rooms").size()) {
            var item = record.facts().path("rooms").get(ordinal);
            hotel = item.path("hotelId").asText();
            if (type == Type.ROOM) room = item.path("roomTypeId").asText();
        } else throw new IllegalArgumentException("Unsupported selection evidence");
        if (!record.hotelIds().contains(hotel) || type == Type.ROOM && !Objects.equals(hotel, record.roomHotels().get(room)))
            throw new IllegalArgumentException("Invalid selection relationship");
        return new SelectedTarget(state.conversationId(), record, hotel, room);
    }
    public Optional<PolicyExecutor.Scope> scope(ConversationState state, PolicyExecutor.Intent intent, Clock clock) {
        if (!conversationId.equals(state.conversationId()) || criteriaRevision != state.criteria().revision()
                || !clock.instant().isBefore(expiresAt)) return Optional.empty();
        // The identity evidence keeps its own revision and TTL; it is never re-stamped or counted as current-revision facts.
        var record = new EvidenceLedger(state.evidence(), identityRevision, "selection", clock).find(evidenceId);
        if (record.isEmpty() || !record.get().hotelIds().contains(hotelId)
                || roomTypeId != null && !Objects.equals(hotelId, record.get().roomHotels().get(roomTypeId))) return Optional.empty();
        if ((intent == PolicyExecutor.Intent.AVAILABILITY || intent == PolicyExecutor.Intent.ROOM_DETAIL) && roomTypeId == null)
            return Optional.empty();
        return Optional.of(new PolicyExecutor.Scope(intent, hotelId, roomTypeId));
    }
    /** The hotel, and the room selected with it, that a question is about. No scope: it never authorizes a price, availability or booking READ. */
    record Content(String hotelId, String roomTypeId) {}
    /**
     * Which published texts to read: the selection of these criteria, for as long as the conversation lives. Whether the hotel is
     * still public and the room active is checked by the hotel service at every read.
     */
    Optional<Content> contentTarget(ConversationState state, Clock clock) {
        return conversationId.equals(state.conversationId()) && criteriaRevision == state.criteria().revision()
                && clock.instant().isBefore(state.expiresAt()) ? Optional.of(new Content(hotelId, roomTypeId)) : Optional.empty();
    }
    /**
     * Batch 10B.5C-R: a stay-date-only criteria change keeps the selected identity, never its price/availability evidence.
     * Every other slot (destination, hotel, occupancy value and provenance, filters) must be identical, and identity,
     * parent relationship, conversation scope and the original TTL are re-checked now. The TTL is never extended.
     */
    Optional<SelectedTarget> retainForStayChange(ConversationState previous, SearchCriteriaState next, Clock clock) {
        var current = previous.criteria();
        if (!conversationId.equals(previous.conversationId()) || criteriaRevision != current.revision() || next.revision() == current.revision())
            return Optional.empty();
        var keys = new HashSet<>(current.slots().keySet()); keys.addAll(next.slots().keySet());
        for (String key : keys) if (!Set.of("checkIn", "checkOut").contains(key) && !Objects.equals(current.slots().get(key), next.slots().get(key)))
            return Optional.empty();
        if (scope(previous, roomTypeId == null ? PolicyExecutor.Intent.DETAIL : PolicyExecutor.Intent.ROOM_DETAIL, clock).isEmpty()) return Optional.empty();
        return Optional.of(new SelectedTarget(conversationId, evidenceId, hotelId, roomTypeId, identityRevision, next.revision(), expiresAt));
    }
    @Override public String toString() { return "SelectedTarget[revision=" + criteriaRevision + "]"; }
}
