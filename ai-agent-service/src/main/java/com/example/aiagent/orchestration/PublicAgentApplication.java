package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Thin authenticated application boundary over the accepted internal Agent. The owner is always the verified JWT subject
 * supplied by the HTTP adapter. Ownership is checked before any conversation-specific work and again at lease admission;
 * it never invokes a model or tool itself and never duplicates NLU, policy, grounding or commit logic.
 */
public final class PublicAgentApplication {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PublicAgentApplication.class);
    public enum Reason { AGENT_DISABLED, NOT_FOUND, STALE_REVISION, SESSION_BUSY, CONVERSATION_LIMIT, CAPACITY_EXHAUSTED,
        SELECTION_NOT_ADMITTED, CONFIRMATION_NOT_ADMITTED, INVALID_REQUEST, UNAVAILABLE, REQUEST_SUPERSEDED,
        /** Phase 8: a WRITE command (cancellation preview/confirmation) while checkinn.agent.write.enabled=false. */
        WRITE_DISABLED,
        /** Phase 8: booking-service refused the caller's own bearer (401) on a personal call; nothing was changed. */
        UNAUTHENTICATED }
    /** Bounded wait for the superseded turn of the same conversation to release its lease (cooperative, never forced). */
    static final java.time.Duration MESSAGE_HANDOFF = java.time.Duration.ofSeconds(5);
    /** Safe, typed rejection. Carries no state, owner, revision or exception text. */
    public static final class Rejected extends RuntimeException {
        private final Reason reason;
        public Rejected(Reason reason) { super(reason.name(), null, false, false); this.reason = reason; }
        public Reason reason() { return reason; }
    }
    /** Malformed IDs are indistinguishable from missing and foreign conversations. */
    public static Rejected notFound() { return new Rejected(Reason.NOT_FOUND); }
    private final AgentProperties properties;
    private final AgentOrchestrator agent;
    private final ConversationStore store;
    private final Clock clock;
    /** Phase 8 personal booking commands; null = not configured (personal commands are UNAVAILABLE). */
    private final PersonalBookingFlows personal;
    PublicAgentApplication(AgentProperties properties, AgentOrchestrator agent, ConversationStore store, Clock clock) {
        this(properties, agent, store, clock, null);
    }
    PublicAgentApplication(AgentProperties properties, AgentOrchestrator agent, ConversationStore store, Clock clock, PersonalBookingFlows personal) {
        this.properties = properties; this.agent = agent; this.store = store; this.clock = clock; this.personal = personal;
    }
    /** Phase 8: whether the server-built booking handoff and cancellation buttons are offered. */
    boolean writeEnabled() { return personal != null && personal.writeEnabled(); }

    public PublicAgentView.Conversation create(String owner) {
        enabled(owner);
        try { return PublicAgentView.snapshot(store.create(owner), "CREATED", clock); }
        catch (TurnBudget.Stop stop) { throw new Rejected(stop.category().equals("OWNER_CAPACITY") ? Reason.CONVERSATION_LIMIT : Reason.CAPACITY_EXHAUSTED); }
    }

    public PublicAgentView.Conversation read(String owner, String id) {
        enabled(owner);
        var state = owned(owner, id);
        return PublicAgentView.withHistory(PublicAgentView.snapshot(state, "SNAPSHOT", clock), state);
    }

    /**
     * Phase 9 {@code DELETE /{id}}: the owner closes the conversation and frees its slot now. Missing, foreign and expired
     * conversations are the same NOT_FOUND as {@link #read(String, String)}; a turn in flight is SESSION_BUSY (nothing
     * deleted). Pending cards and receipts live in the state and go with it; nothing is sent to any other service.
     */
    public void delete(String owner, String id) {
        enabled(owner);
        boolean deleted;
        try { deleted = store.deleteOwned(id, owner); }
        catch (TurnBudget.Stop stop) { throw rejection(stop.category()); }
        if (!deleted) throw notFound();
        log.info("agent_conversation_deleted"); // category only: never the conversation ID or owner
    }

    public PublicAgentView.Conversation message(String owner, String id, long expectedRevision, String message) {
        enabled(owner);
        current(owned(owner, id), expectedRevision);
        // Ordered ingress only after authentication, DTO validation, ownership and revision admission (10B.5C).
        var ingress = new MessageIngress(MESSAGE_HANDOFF);
        var result = agent.turnOwnedMessage(owner, id, expectedRevision, message, ingress);
        // An uncommitted turn that a newer admitted message superseded gets a terminal outcome carrying no turn content.
        if (ingress.superseded() && !ingress.committed()) throw new Rejected(Reason.REQUEST_SUPERSEDED);
        return PublicAgentView.withIngress(turnView(owner, id, expectedRevision, result), ingress.generation());
    }

    /**
     * Phase 7 typed READ ({@code POST .../reads}): no NLU and no model. The target is the current trusted selection, or an
     * opaque reference resolved exactly like {@link #select} (unknown, foreign, stale or expired → SELECTION_NOT_ADMITTED);
     * a missing target is a committed SELECTION_REQUIRED clarification. Same ordered ingress, lease, budget, policy,
     * grounding and commit path as a chat message.
     */
    public PublicAgentView.Conversation read(String owner, String id, long expectedRevision, ReadType type, String reference) {
        return read(owner, id, expectedRevision, type, reference, null);
    }
    /**
     * Phase 8: personal types (MY_BOOKINGS, BOOKING_DETAIL, CANCEL_PREVIEW) run with the caller's bearer of this request
     * only; booking references are opaque, conversation-scoped and expiring. Public types ignore the bearer.
     */
    public PublicAgentView.Conversation read(String owner, String id, long expectedRevision, ReadType type, String reference,
                                             com.example.aiagent.tools.UserBearer bearer) {
        enabled(owner);
        Objects.requireNonNull(type);
        if (type.personal()) {
            if (personal == null) throw new Rejected(Reason.UNAVAILABLE);
            if (bearer == null) throw new Rejected(Reason.INVALID_REQUEST);
            if (type == ReadType.CANCEL_PREVIEW && !personal.writeEnabled()
                    || type == ReadType.BOOKING_PREVIEW && !personal.createsBookings()) throw new Rejected(Reason.WRITE_DISABLED);
            if (type == ReadType.BOOKING_PREVIEW) {
                // A room, not a booking: an availability or room card, or without a reference the current selection.
                if (reference != null && !reference.matches(PublicAgentView.REFERENCE_PATTERN)) throw new Rejected(Reason.INVALID_REQUEST);
                var state = current(owned(owner, id), expectedRevision);
                if (reference != null && PublicAgentView.previewRoom(state, reference, clock).isEmpty()) throw new Rejected(Reason.SELECTION_NOT_ADMITTED);
                return personal.bookingPreview(owner, id, expectedRevision, reference, bearer);
            }
            if ((reference == null) == type.needsTarget() || reference != null && !reference.matches(PublicAgentView.REFERENCE_PATTERN))
                throw new Rejected(Reason.INVALID_REQUEST);
            var state = current(owned(owner, id), expectedRevision);
            if (reference != null && PersonalState.of(state.personal()).resolve(state, reference, clock).isEmpty())
                throw new Rejected(Reason.SELECTION_NOT_ADMITTED);
            return switch (type) {
                case MY_BOOKINGS -> personal.myBookings(owner, id, expectedRevision, bearer);
                case BOOKING_DETAIL -> personal.bookingDetail(owner, id, expectedRevision, reference, bearer);
                default -> personal.cancelPreview(owner, id, expectedRevision, reference, bearer);
            };
        }
        var state = current(owned(owner, id), expectedRevision);
        PublicAgentView.Candidate candidate = null;
        if (reference != null) {
            if (!reference.matches(PublicAgentView.REFERENCE_PATTERN) || !type.needsTarget()) throw new Rejected(Reason.INVALID_REQUEST);
            var matches = PublicAgentView.candidates(state, clock).stream().filter(c -> c.reference().equals(reference)).toList();
            if (matches.size() != 1) throw new Rejected(Reason.SELECTION_NOT_ADMITTED);
            candidate = matches.getFirst();
        }
        var ingress = new MessageIngress(MESSAGE_HANDOFF);
        var result = agent.readOwned(owner, id, expectedRevision, type, candidate, ingress);
        if (ingress.superseded() && !ingress.committed()) throw new Rejected(Reason.REQUEST_SUPERSEDED);
        return PublicAgentView.withIngress(turnView(owner, id, expectedRevision, result), ingress.generation());
    }

    public PublicAgentView.Conversation select(String owner, String id, long expectedRevision, String reference) {
        enabled(owner);
        var state = current(owned(owner, id), expectedRevision);
        if (reference == null || !reference.matches(PublicAgentView.REFERENCE_PATTERN)) throw new Rejected(Reason.INVALID_REQUEST);
        var matches = PublicAgentView.candidates(state, clock).stream().filter(c -> c.reference().equals(reference)).toList();
        if (matches.size() != 1) throw new Rejected(Reason.SELECTION_NOT_ADMITTED); // unknown, foreign, stale, expired or ambiguous
        var candidate = matches.getFirst();
        if (candidate.resultSet()) {
            var result = agent.selectResultHotelOwned(owner, id, expectedRevision, candidate.ordinal(), candidate.hotelId(), new AtomicBoolean());
            return turnView(owner, id, expectedRevision, result);
        }
        try {
            agent.selectTargetOwned(owner, id, expectedRevision, candidate.evidenceId(), candidate.type(), candidate.ordinal());
        } catch (TurnBudget.Stop stop) { throw rejection(stop.category()); }
        catch (IllegalArgumentException invalid) { throw new Rejected(Reason.SELECTION_NOT_ADMITTED); }
        return PublicAgentView.snapshot(owned(owner, id), "SELECTED", clock);
    }

    public PublicAgentView.Conversation confirmOccupancy(String owner, String id, long expectedRevision, int adults, int children, int rooms) {
        enabled(owner);
        var state = current(owned(owner, id), expectedRevision);
        var target = PublicAgentView.pendingOccupancy(state.criteria());
        // Confirms only the exact server-side tuple; a different tuple needs an explicit criteria update first.
        if (target == null || target.adults() != adults || target.children() != children || target.rooms() != rooms)
            throw new Rejected(Reason.CONFIRMATION_NOT_ADMITTED);
        // The user's explicit repetition of the exact server tuple is the confirmation; a model-proposed tuple (HYBRID) is
        // promoted only by this action, never by chat text or model output.
        var fields = new HashMap<String, SearchCriteriaState.Slot>();
        fields.put("adults", provided(JSON.getNodeFactory().numberNode(adults)));
        fields.put("children", provided(JSON.getNodeFactory().numberNode(children)));
        fields.put("rooms", provided(JSON.getNodeFactory().numberNode(rooms)));
        confirm(owner, state, fields, TrustedCriteriaConfirmation.Kind.OCCUPANCY, "ui-occupancy-confirmation");
        return PublicAgentView.snapshot(owned(owner, id), "OCCUPANCY_CONFIRMED", clock);
    }

    /** Phase 4: confirms the exact model-proposed, code-computed stay pair the server currently holds. */
    public PublicAgentView.Conversation confirmStayDates(String owner, String id, long expectedRevision, String checkIn, String checkOut) {
        enabled(owner);
        var state = current(owned(owner, id), expectedRevision);
        if (PublicAgentView.pendingProposals(state.criteria()).stream().noneMatch(p -> p.confirmationType().equals("STAY_DATES")
                && p.checkIn().equals(checkIn) && p.checkOut().equals(checkOut))) throw new Rejected(Reason.CONFIRMATION_NOT_ADMITTED);
        var fields = new HashMap<String, SearchCriteriaState.Slot>();
        fields.put("checkIn", provided(JSON.getNodeFactory().textNode(checkIn)));
        fields.put("checkOut", provided(JSON.getNodeFactory().textNode(checkOut)));
        confirm(owner, state, fields, TrustedCriteriaConfirmation.Kind.STAY_DATES, "ui-stay-dates-confirmation");
        return PublicAgentView.snapshot(owned(owner, id), "STAY_DATES_CONFIRMED", clock);
    }

    /** Phase 4: confirms the exact model-proposed destination (reviewed label or A06-resolved name) the server holds. */
    public PublicAgentView.Conversation confirmDestination(String owner, String id, long expectedRevision, String cityName) {
        enabled(owner);
        var state = current(owned(owner, id), expectedRevision);
        if (PublicAgentView.pendingProposals(state.criteria()).stream().noneMatch(p -> p.confirmationType().equals("DESTINATION")
                && p.cityName().equals(cityName))) throw new Rejected(Reason.CONFIRMATION_NOT_ADMITTED);
        var fields = Map.of("cityName", provided(JSON.getNodeFactory().textNode(cityName)));
        confirm(owner, state, fields, TrustedCriteriaConfirmation.Kind.DESTINATION, "ui-destination-confirmation");
        return PublicAgentView.snapshot(owned(owner, id), "DESTINATION_CONFIRMED", clock);
    }

    /** Phase 7: confirms the exact model-proposed catalog codes (accommodation types / amenities) the server holds. */
    public PublicAgentView.Conversation confirmFilters(String owner, String id, long expectedRevision, List<String> accommodationTypes, List<String> amenityCodes) {
        enabled(owner);
        var state = current(owned(owner, id), expectedRevision);
        var proposal = PublicAgentView.pendingProposals(state.criteria()).stream().filter(p -> p.confirmationType().equals("FILTERS")).findFirst().orElse(null);
        if (proposal == null || !Objects.equals(proposal.accommodationTypes(), accommodationTypes.isEmpty() ? null : accommodationTypes)
                || !Objects.equals(proposal.amenityCodes(), amenityCodes.isEmpty() ? null : amenityCodes)) throw new Rejected(Reason.CONFIRMATION_NOT_ADMITTED);
        var fields = new HashMap<String, SearchCriteriaState.Slot>();
        if (!accommodationTypes.isEmpty()) fields.put("accommodationTypes", provided(JSON.valueToTree(accommodationTypes)));
        if (!amenityCodes.isEmpty()) fields.put("amenityCodes", provided(JSON.valueToTree(amenityCodes)));
        confirm(owner, state, fields, TrustedCriteriaConfirmation.Kind.FILTERS, "ui-filters-confirmation");
        return PublicAgentView.snapshot(owned(owner, id), "FILTERS_CONFIRMED", clock);
    }

    /**
     * Phase 8 {@code CANCEL_BOOKING}: the server-issued confirmation ID of the live cancellation card. A used ID returns its
     * recorded outcome (no second write) whatever the revision; otherwise the usual owner/revision admission applies.
     */
    public PublicAgentView.Conversation confirmCancelBooking(String owner, String id, long expectedRevision, String confirmationId,
                                                             com.example.aiagent.tools.UserBearer bearer) {
        return confirmWrite(owner, id, expectedRevision, PersonalBookingFlows.CANCEL_BOOKING, confirmationId, bearer,
                () -> personal.confirmCancel(owner, id, expectedRevision, confirmationId, bearer));
    }
    /** {@code CREATE_BOOKING}: same admission. {@code contact} is passed on to booking-service and kept nowhere. */
    public PublicAgentView.Conversation confirmCreateBooking(String owner, String id, long expectedRevision, String confirmationId,
                                                             com.example.aiagent.tools.PersonalBookings.Contact contact, String acceptedPolicyVersion,
                                                             com.example.aiagent.tools.UserBearer bearer) {
        return confirmWrite(owner, id, expectedRevision, PersonalBookingFlows.CREATE_BOOKING, confirmationId, bearer,
                () -> personal.confirmCreate(owner, id, expectedRevision, confirmationId, contact, acceptedPolicyVersion, bearer));
    }
    private PublicAgentView.Conversation confirmWrite(String owner, String id, long expectedRevision, String type, String confirmationId,
                                                      com.example.aiagent.tools.UserBearer bearer, java.util.function.Supplier<PublicAgentView.Conversation> write) {
        enabled(owner);
        if (personal == null) throw new Rejected(Reason.UNAVAILABLE);
        if (!(type.equals(PersonalBookingFlows.CREATE_BOOKING) ? personal.createsBookings() : personal.writeEnabled())) throw new Rejected(Reason.WRITE_DISABLED);
        if (bearer == null || confirmationId == null || !confirmationId.matches(PersonalState.CONFIRMATION_PATTERN)) throw new Rejected(Reason.INVALID_REQUEST);
        var state = owned(owner, id);
        var replayed = personal.replay(state, type, confirmationId);
        if (replayed.isPresent()) return replayed.get();
        current(state, expectedRevision);
        var pending = PersonalState.of(state.personal()).pendingWrite();
        if (pending == null || !pending.confirmationId().equals(confirmationId) || !pending.type().equals(type) || !pending.live(state, clock))
            throw new Rejected(Reason.CONFIRMATION_NOT_ADMITTED);
        return write.get();
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private static SearchCriteriaState.Slot provided(com.fasterxml.jackson.databind.JsonNode value) {
        return new SearchCriteriaState.Slot(value, SearchCriteriaState.Origin.USER_PROVIDED);
    }
    private void confirm(String owner, ConversationState state, Map<String, SearchCriteriaState.Slot> fields,
                         TrustedCriteriaConfirmation.Kind kind, String action) {
        var event = TrustedCriteriaConfirmation.explicitInternalAction(state, state.revision(), state.criteria().revision(),
                UUID.randomUUID().toString(), action, clock.instant(), fields, kind);
        try { agent.confirmCriteriaOwned(owner, event); }
        catch (TurnBudget.Stop stop) { throw rejection(stop.category()); }
        catch (IllegalArgumentException invalid) { throw new Rejected(Reason.CONFIRMATION_NOT_ADMITTED); }
    }

    private PublicAgentView.Conversation turnView(String owner, String id, long expectedRevision, AgentOrchestrator.Result result) {
        // A turn that did not commit is an HTTP-level rejection; a committed turn is a business outcome (even clarification).
        if (result.stateRevision() == expectedRevision) {
            var rejection = switch (result.answer().category()) {
                case "NOT_FOUND", "REVISION_CONFLICT", "SESSION_BUSY", "DISABLED", "INVALID_REQUEST", "SESSION_CAPACITY", "CANCELLED",
                     "SUPERSEDED", "EXPIRED" -> rejection(result.answer().category());
                // The store refused to persist the next state (Redis size ceiling): nothing committed, same 503 as UI turns.
                case "STATE_TOO_LARGE", "STATE_NOT_STORABLE" -> new Rejected(Reason.UNAVAILABLE);
                default -> null;
            };
            if (rejection != null) throw rejection;
        }
        return PublicAgentView.turn(store.findOwned(id, owner).orElse(null), result.stateRevision(), result, clock, writeEnabled(),
                personal != null && personal.createsBookings());
    }
    static Rejected rejection(String category) {
        return new Rejected(switch (category) {
            case "NOT_FOUND", "EXPIRED" -> Reason.NOT_FOUND;
            case "SUPERSEDED" -> Reason.REQUEST_SUPERSEDED;
            case "REVISION_CONFLICT" -> Reason.STALE_REVISION;
            case "SESSION_BUSY" -> Reason.SESSION_BUSY;
            case "DISABLED" -> Reason.AGENT_DISABLED;
            case "INVALID_REQUEST" -> Reason.INVALID_REQUEST;
            case "SESSION_CAPACITY" -> Reason.CAPACITY_EXHAUSTED;
            default -> Reason.UNAVAILABLE;
        });
    }
    private void enabled(String owner) {
        if (owner == null || owner.isBlank()) throw new Rejected(Reason.NOT_FOUND);
        if (!properties.enabled()) throw new Rejected(Reason.AGENT_DISABLED);
    }
    private ConversationState owned(String owner, String id) {
        return store.findOwned(id, owner).orElseThrow(() -> new Rejected(Reason.NOT_FOUND));
    }
    private static ConversationState current(ConversationState state, long expectedRevision) {
        if (state.revision() != expectedRevision) throw new Rejected(Reason.STALE_REVISION);
        return state;
    }
}
