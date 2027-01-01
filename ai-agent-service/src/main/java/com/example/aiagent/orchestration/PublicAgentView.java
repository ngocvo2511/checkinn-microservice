package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.PiiRedactor;
import com.example.aiagent.tools.ToolId;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;

/**
 * Public HTTP projection with an explicit field allowlist. Built only from committed owned state and the grounded answer
 * the GroundingGate produced; never from raw upstream payloads, evidence records, prompts, model output or owner identity.
 */
public final class PublicAgentView {
    private PublicAgentView() {}

    public record Conversation(String conversationId, long revision, String status, String outcome, String message,
                               Criteria criteria, List<String> missingCriteria, String pendingClarification,
                               PendingConfirmation pendingConfirmation, Selection selection, List<Card> results,
                               List<String> requiredActions, List<String> disclosures, List<String> errors,
                               Long ingressGeneration, List<PendingProposal> pendingProposals, boolean retryable,
                               List<String> suggestedReads, List<BookingCard> bookings, PendingWriteView pendingWrite,
                               WriteResult writeResult, @JsonInclude(JsonInclude.Include.NON_NULL) List<HistoryEntry> history,
                               @JsonInclude(JsonInclude.Include.NON_NULL) ItineraryState.View itinerary,
                               @JsonInclude(JsonInclude.Include.NON_NULL) List<KnowledgeAnswers.Source> sources) {
        /**
         * Phase 8 shape without the Phase 9B {@code history}: absent (not serialized). {@code history} is set only on the
         * {@code GET /{id}} snapshot (see {@link #withHistory}); every other response keeps its exact previous field set.
         */
        public Conversation(String conversationId, long revision, String status, String outcome, String message,
                            Criteria criteria, List<String> missingCriteria, String pendingClarification,
                            PendingConfirmation pendingConfirmation, Selection selection, List<Card> results,
                            List<String> requiredActions, List<String> disclosures, List<String> errors,
                            Long ingressGeneration, List<PendingProposal> pendingProposals, boolean retryable,
                            List<String> suggestedReads, List<BookingCard> bookings, PendingWriteView pendingWrite,
                            WriteResult writeResult) {
            this(conversationId, revision, status, outcome, message, criteria, missingCriteria, pendingClarification, pendingConfirmation,
                    selection, results, requiredActions, disclosures, errors, ingressGeneration, pendingProposals, retryable, suggestedReads,
                    bookings, pendingWrite, writeResult, null, null, null);
        }
        /**
         * Phase 7 shape without the Phase 8 personal fields: no booking cards, no pending write, no write result. Phase 8:
         * {@code bookings} are the caller's own booking cards of this response only (never stored beyond their opaque
         * references); {@code pendingWrite} is the server-issued cancellation awaiting the user's button confirmation (live
         * only at the revision that issued it); {@code writeResult} reports a confirmed write as observed, never assumed.
         */
        public Conversation(String conversationId, long revision, String status, String outcome, String message,
                            Criteria criteria, List<String> missingCriteria, String pendingClarification,
                            PendingConfirmation pendingConfirmation, Selection selection, List<Card> results,
                            List<String> requiredActions, List<String> disclosures, List<String> errors,
                            Long ingressGeneration, List<PendingProposal> pendingProposals, boolean retryable,
                            List<String> suggestedReads) {
            this(conversationId, revision, status, outcome, message, criteria, missingCriteria, pendingClarification, pendingConfirmation,
                    selection, results, requiredActions, disclosures, errors, ingressGeneration, pendingProposals, retryable, suggestedReads,
                    List.of(), null, null);
        }
        /**
         * Phase 6A shape without {@code suggestedReads} (empty). Phase 7: {@code suggestedReads} lists {@link ReadType} names
         * the client may offer as typed READ buttons for this answer (today: CANCELLATION_POLICY on a refused WRITE request).
         */
        public Conversation(String conversationId, long revision, String status, String outcome, String message,
                            Criteria criteria, List<String> missingCriteria, String pendingClarification,
                            PendingConfirmation pendingConfirmation, Selection selection, List<Card> results,
                            List<String> requiredActions, List<String> disclosures, List<String> errors,
                            Long ingressGeneration, List<PendingProposal> pendingProposals, boolean retryable) {
            this(conversationId, revision, status, outcome, message, criteria, missingCriteria, pendingClarification, pendingConfirmation,
                    selection, results, requiredActions, disclosures, errors, ingressGeneration, pendingProposals, retryable, List.of());
        }
        /**
         * Phase 6A shape without {@code retryable}: false. {@code retryable} is true only for a returned turn without verified
         * data (or a PARTIAL one) whose cause was transient; see {@link RetryClassification}. Never set for snapshots.
         */
        public Conversation(String conversationId, long revision, String status, String outcome, String message,
                            Criteria criteria, List<String> missingCriteria, String pendingClarification,
                            PendingConfirmation pendingConfirmation, Selection selection, List<Card> results,
                            List<String> requiredActions, List<String> disclosures, List<String> errors,
                            Long ingressGeneration, List<PendingProposal> pendingProposals) {
            this(conversationId, revision, status, outcome, message, criteria, missingCriteria, pendingClarification, pendingConfirmation,
                    selection, results, requiredActions, disclosures, errors, ingressGeneration, pendingProposals, false);
        }
        /** Pre-Phase-4 shape: no model-proposed values awaiting confirmation. */
        public Conversation(String conversationId, long revision, String status, String outcome, String message,
                            Criteria criteria, List<String> missingCriteria, String pendingClarification,
                            PendingConfirmation pendingConfirmation, Selection selection, List<Card> results,
                            List<String> requiredActions, List<String> disclosures, List<String> errors, Long ingressGeneration) {
            this(conversationId, revision, status, outcome, message, criteria, missingCriteria, pendingClarification, pendingConfirmation,
                    selection, results, requiredActions, disclosures, errors, ingressGeneration, List.of());
        }
    }
    /**
     * Batch 10B.5C latest-response metadata: server-assigned message ingress generation (admission order within the
     * conversation). {@code null} for create/snapshot/selection/confirmation responses. Committed-state order is {@code revision}.
     */
    static Conversation withIngress(Conversation c, long generation) {
        return new Conversation(c.conversationId(), c.revision(), c.status(), c.outcome(), c.message(), c.criteria(), c.missingCriteria(),
                c.pendingClarification(), c.pendingConfirmation(), c.selection(), c.results(), c.requiredActions(), c.disclosures(), c.errors(),
                generation, c.pendingProposals(), c.retryable(), c.suggestedReads(), c.bookings(), c.pendingWrite(), c.writeResult(), c.history(), c.itinerary(), c.sources());
    }
    private static Conversation withRetryable(Conversation c, boolean retryable, List<String> suggestedReads) {
        return new Conversation(c.conversationId(), c.revision(), c.status(), c.outcome(), c.message(), c.criteria(), c.missingCriteria(),
                c.pendingClarification(), c.pendingConfirmation(), c.selection(), c.results(), c.requiredActions(), c.disclosures(), c.errors(),
                c.ingressGeneration(), c.pendingProposals(), retryable, suggestedReads, c.bookings(), c.pendingWrite(), c.writeResult(), c.history(), c.itinerary(), c.sources());
    }
    /**
     * Phase 9B: the short text history the state already keeps ({@code recentMessages}, at most
     * {@link ConversationCommitRules#MAX_RECENT_MESSAGES}, oldest first), for the owner's {@code GET /{id}} only. Text is
     * the stored, PII-masked form; {@link PiiRedactor} is applied here too so the in-memory store returns exactly what the
     * Redis store returns (masking is idempotent). Personal flows store fixed request labels, so those come back as labels.
     * No cards, references or ids: history is text only.
     */
    static Conversation withHistory(Conversation c, ConversationState state) {
        var history = state.recentMessages().stream().filter(m -> m.text() != null)
                .map(m -> new HistoryEntry(m.user() ? "USER" : "ASSISTANT", PiiRedactor.redact(m.text()))).toList();
        return new Conversation(c.conversationId(), c.revision(), c.status(), c.outcome(), c.message(), c.criteria(), c.missingCriteria(),
                c.pendingClarification(), c.pendingConfirmation(), c.selection(), c.results(), c.requiredActions(), c.disclosures(), c.errors(),
                c.ingressGeneration(), c.pendingProposals(), c.retryable(), c.suggestedReads(), c.bookings(), c.pendingWrite(), c.writeResult(),
                history, c.itinerary(), c.sources());
    }
    /** Phase 9B: one stored history line; {@code role} is USER or ASSISTANT. */
    public record HistoryEntry(String role, String text) {
        @Override public String toString() { return "HistoryEntry[role=" + role + "]"; }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Criteria(String cityName, String cityId, String provinceId, String hotelName, String checkIn, String checkOut,
                           Integer adults, Integer children, Integer rooms, boolean occupancyConfirmed,
                           BigDecimal minPrice, BigDecimal maxPrice, Boolean referencePriceExclusive,
                           List<Integer> starRatings, List<BigDecimal> guestRatings, List<String> accommodationTypes, List<String> amenityCodes,
                           /* Absent without wishes. */ List<String> preferences) {}
    /** Backend-issued confirmation target: the exact server-side tuple a UI confirmation must repeat. */
    public record PendingConfirmation(String confirmationType, int adults, int children, int rooms) {}
    /**
     * Phase 4: a model-proposed stay (STAY_DATES: checkIn + checkOut, code-computed) or destination (DESTINATION: cityName,
     * A06-resolved or reviewed label) that is not used for any READ until the user repeats it through /confirmations.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PendingProposal(String confirmationType, String checkIn, String checkOut, String cityName,
                                  List<String> accommodationTypes, List<String> amenityCodes) {
        /** Phase 4 shape (STAY_DATES / DESTINATION). Phase 7 adds FILTERS: model-chosen catalog codes awaiting confirmation. */
        public PendingProposal(String confirmationType, String checkIn, String checkOut, String cityName) {
            this(confirmationType, checkIn, checkOut, cityName, null, null);
        }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Selection(String type, String hotelId, String roomTypeId) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Card(String type, String source, String reference, Integer selectionOrdinal, String hotelId, String roomTypeId,
                       String name, String cityName, Integer starRating, BigDecimal referencePrice, BigDecimal referenceTotalPerNight,
                       String priceScope, Integer quantity, Boolean available, Integer availableRooms, String availabilityScope,
                       String checkIn, String checkOut, String checkedAt, Integer capacityAdults, Integer capacityChildren,
                       Integer totalReviews, BigDecimal averageRating, String checkInTime, String timeZone, Integer freeCancellationHours,
                       String policyScope, String retrievedAt, BookingLink bookingLink, String previewReference) {
        /** Without {@code previewReference}: the card offers no booking in the chat. */
        public Card(String type, String source, String reference, Integer selectionOrdinal, String hotelId, String roomTypeId,
                    String name, String cityName, Integer starRating, BigDecimal referencePrice, BigDecimal referenceTotalPerNight,
                    String priceScope, Integer quantity, Boolean available, Integer availableRooms, String availabilityScope,
                    String checkIn, String checkOut, String checkedAt, Integer capacityAdults, Integer capacityChildren,
                    Integer totalReviews, BigDecimal averageRating, String checkInTime, String timeZone, Integer freeCancellationHours,
                    String policyScope, String retrievedAt, BookingLink bookingLink) {
            this(type, source, reference, selectionOrdinal, hotelId, roomTypeId, name, cityName, starRating, referencePrice,
                    referenceTotalPerNight, priceScope, quantity, available, availableRooms, availabilityScope, checkIn, checkOut,
                    checkedAt, capacityAdults, capacityChildren, totalReviews, averageRating, checkInTime, timeZone,
                    freeCancellationHours, policyScope, retrievedAt, bookingLink, null);
        }
        /** Pre-Phase-8 shape: no booking handoff link. */
        public Card(String type, String source, String reference, Integer selectionOrdinal, String hotelId, String roomTypeId,
                    String name, String cityName, Integer starRating, BigDecimal referencePrice, BigDecimal referenceTotalPerNight,
                    String priceScope, Integer quantity, Boolean available, Integer availableRooms, String availabilityScope,
                    String checkIn, String checkOut, String checkedAt, Integer capacityAdults, Integer capacityChildren,
                    Integer totalReviews, BigDecimal averageRating, String checkInTime, String timeZone, Integer freeCancellationHours,
                    String policyScope, String retrievedAt) {
            this(type, source, reference, selectionOrdinal, hotelId, roomTypeId, name, cityName, starRating, referencePrice,
                    referenceTotalPerNight, priceScope, quantity, available, availableRooms, availabilityScope, checkIn, checkOut,
                    checkedAt, capacityAdults, capacityChildren, totalReviews, averageRating, checkInTime, timeZone,
                    freeCancellationHours, policyScope, retrievedAt, null);
        }
        Card withBookingLink(BookingLink link, String previewReference) {
            return new Card(type, source, reference, selectionOrdinal, hotelId, roomTypeId, name, cityName, starRating, referencePrice,
                    referenceTotalPerNight, priceScope, quantity, available, availableRooms, availabilityScope, checkIn, checkOut,
                    checkedAt, capacityAdults, capacityChildren, totalReviews, averageRating, checkInTime, timeZone,
                    freeCancellationHours, policyScope, retrievedAt, link, previewReference);
        }
    }

    /**
     * Phase 8 handoff to the existing booking page: path {@code /booking} and the exact query parameters that page reads,
     * built by the server only from current trusted evidence and confirmed criteria. The agent never creates the booking;
     * booking-service re-checks the price ({@code unitPrice} must equal the catalog base price) and availability.
     */
    public record BookingLink(String path, Map<String, String> params) {
        public BookingLink { params = Collections.unmodifiableMap(new LinkedHashMap<>(params)); }
    }
    /** Phase 8: one of the caller's bookings (display projection only; no contact or payment instrument data). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BookingCard(String reference, String hotelName, String roomName, String checkIn, String checkOut, Integer adults,
                              Integer children, Integer rooms, String status, BigDecimal totalAmount, BigDecimal paidAmount,
                              String paymentMethod, String paymentState, List<String> actions) {}
    /**
     * Phase 8 cancellation card. {@code confirmable} (with a {@code confirmationId}) only for CANCELLABLE_* outcomes;
     * otherwise the card explains why cancelling here is not possible. The refund is a request ADMIN processes later.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PendingWriteView(String confirmationType, String confirmationId, boolean confirmable, String hotelName, String roomName,
                                   String checkIn, String checkOut, String outcome, String reasonCode, BigDecimal refundAmount, String currency,
                                   String freeCancellationUntil, String expiresAt, NewBookingView booking) {
        public PendingWriteView(String confirmationType, String confirmationId, boolean confirmable, String hotelName, String roomName,
                                String checkIn, String checkOut, String outcome, String reasonCode, BigDecimal refundAmount, String currency,
                                String freeCancellationUntil, String expiresAt) {
            this(confirmationType, confirmationId, confirmable, hotelName, roomName, checkIn, checkOut, outcome, reasonCode, refundAmount,
                    currency, freeCancellationUntil, expiresAt, null);
        }
    }
    /**
     * The booking a CREATE_BOOKING card offers; {@code totalAmount} = unit price × rooms × nights. {@code existingBooking}: NONE,
     * OVERLAP (the guest already has one at this hotel in these dates) or NOT_CHECKED.
     */
    public record NewBookingView(int adults, int children, int rooms, int nights, BigDecimal unitPrice, BigDecimal totalAmount,
                                 String cancellationPolicyVersion, String checkInTime, String timeZone, int freeCancellationHours,
                                 String existingBooking) {}
    /** Phase 8: outcome of a confirmed write as observed (CANCELLED, NOT_CANCELLED_*, PREVIEW_CHANGED, UNKNOWN_*). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WriteResult(String confirmationType, String confirmationId, String outcome, BigDecimal refundAmount, String currency,
                              boolean refundRequested, boolean replayed, String holdExpiresAt, BookingLink paymentLink) {
        public WriteResult(String confirmationType, String confirmationId, String outcome, BigDecimal refundAmount, String currency,
                           boolean refundRequested, boolean replayed) {
            this(confirmationType, confirmationId, outcome, refundAmount, currency, refundRequested, replayed, null, null);
        }
    }

    /** Server-side selectable reference candidate. The public value is an opaque binding of all identity inputs. */
    record Candidate(String reference, boolean resultSet, int ordinal, String hotelId, String roomTypeId,
                     String evidenceId, SelectedTarget.Type type) {}

    static final String REFERENCE_PATTERN = "ref_[A-Za-z0-9_-]{32}";

    static String reference(String... parts) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(String.join("\u001f", parts).getBytes(StandardCharsets.UTF_8));
            return "ref_" + Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(digest, 24));
        } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 unavailable"); }
    }

    /** Currently admissible references: live result-set entries and current hotel/room evidence of this conversation. */
    static List<Candidate> candidates(ConversationState state, Clock clock) {
        var result = new ArrayList<Candidate>();
        var set = state.resultSet();
        if (set != null) for (var entry : set.entries()) {
            if (set.resolveOne(state, clock, entry.ordinal()).isEmpty()) continue;
            result.add(new Candidate(reference("RESULT_HOTEL", state.conversationId(), Long.toString(set.criteriaRevision()),
                    set.expiresAt().toString(), Integer.toString(entry.ordinal()), entry.hotelId()),
                    true, entry.ordinal(), entry.hotelId(), null, null, SelectedTarget.Type.HOTEL));
        }
        var ledger = new EvidenceLedger(state.evidence(), state.criteria().revision(), "selection", clock);
        for (var record : ledger.current()) {
            var facts = record.facts();
            if (record.toolId() == ToolId.A02) add(result, state, record, SelectedTarget.Type.HOTEL, 0, facts.path("hotelId").asText(), null);
            if (record.toolId() == ToolId.A04) add(result, state, record, SelectedTarget.Type.ROOM, 0, facts.path("hotelId").asText(), facts.path("roomTypeId").asText());
            if (record.toolId() == ToolId.A03) for (int i = 0; i < Math.min(5, facts.path("rooms").size()); i++) {
                var room = facts.path("rooms").get(i);
                add(result, state, record, SelectedTarget.Type.ROOM, i, room.path("hotelId").asText(), room.path("roomTypeId").asText());
            }
        }
        return List.copyOf(result);
    }
    private static void add(List<Candidate> out, ConversationState state, EvidenceLedger.Record record, SelectedTarget.Type type,
                            int ordinal, String hotel, String room) {
        // Same relationship predicate as SelectedTarget.bind; bind re-checks under the lease.
        if (!record.hotelIds().contains(hotel) || room != null && !Objects.equals(hotel, record.roomHotels().get(room))) return;
        out.add(new Candidate(reference("EVIDENCE", state.conversationId(), Long.toString(record.criteriaRevision()), record.id(),
                type.name(), Integer.toString(ordinal), hotel, Objects.toString(room, "")), false, ordinal, hotel, room, record.id(), type));
    }

    /** The room type a booking preview is about; null when the reference names a hotel only. */
    record PreviewRoom(String roomTypeId) {}
    /**
     * Reference on an availability card. It lives {@link PersonalState#REFERENCE_TTL} at these criteria, longer than the 30 s of the
     * facts on the card: it names the room only, and the preview reads the price, the availability and the policy again.
     */
    private static String previewReference(ConversationState state, EvidenceLedger.Record availability) {
        return reference("BOOKING_PREVIEW", state.conversationId(), Long.toString(availability.criteriaRevision()), availability.id(),
                availability.facts().path("roomTypeId").asText());
    }
    /** Empty: unknown, foreign, stale or expired. */
    static Optional<PreviewRoom> previewRoom(ConversationState state, String reference, Clock clock) {
        for (var record : state.evidence())
            if (record.toolId() == ToolId.A05 && record.criteriaRevision() == state.criteria().revision()
                    && record.facts().path("available").asBoolean() && previewReference(state, record).equals(reference)
                    && clock.instant().isBefore(record.retrievedAt().plus(PersonalState.REFERENCE_TTL)))
                return Optional.of(new PreviewRoom(record.facts().path("roomTypeId").asText()));
        var matches = candidates(state, clock).stream().filter(c -> c.reference().equals(reference)).toList();
        return matches.size() == 1 ? Optional.of(new PreviewRoom(matches.getFirst().roomTypeId())) : Optional.empty();
    }

    static Conversation snapshot(ConversationState state, String status, Clock clock) {
        return build(state, status, null, null, List.of(), clock);
    }

    static Conversation turn(ConversationState state, long revision, AgentOrchestrator.Result result, Clock clock) {
        return turn(state, revision, result, clock, false);
    }
    /** Phase 8: {@code bookingLinks} (write enabled) adds the server-built {@code /booking} handoff where {@link BookingLinks} allows. */
    static Conversation turn(ConversationState state, long revision, AgentOrchestrator.Result result, Clock clock, boolean bookingLinks) {
        return turn(state, revision, result, clock, bookingLinks, false);
    }
    /** {@code previews}: an availability card with a link also carries the reference that opens a booking card in the chat. */
    static Conversation turn(ConversationState state, long revision, AgentOrchestrator.Result result, Clock clock, boolean bookingLinks, boolean previews) {
        // Criteria/selection/references come from the committed state only when it is the revision this turn produced.
        var committed = state != null && state.revision() == revision ? state : null;
        var candidates = committed == null ? List.<Candidate>of() : candidates(committed, clock);
        var cards = new ArrayList<Card>();
        for (var fact : result.answer().facts()) cards.addAll(cards(fact, candidates));
        if (bookingLinks && committed != null) {
            var links = BookingLinks.forTurn(committed, result.answer());
            var references = new HashMap<String, String>();
            if (previews) for (var fact : result.answer().facts()) if (fact.toolId() == ToolId.A05)
                for (var record : committed.evidence()) if (record.id().equals(fact.evidenceId()))
                    references.put(record.facts().path("roomTypeId").asText(), previewReference(committed, record));
            cards.replaceAll(card -> (card.type().equals("AVAILABILITY") || card.type().equals("ROOM")) && card.roomTypeId() != null
                    && links.containsKey(card.roomTypeId()) ? card.withBookingLink(links.get(card.roomTypeId()),
                            card.type().equals("AVAILABILITY") ? references.get(card.roomTypeId()) : null) : card);
        }
        var answer = result.answer();
        boolean retryable = RetryClassification.turn(answer.category(), result.semantics().status().name(), result.semantics().errors());
        var suggested = result.suggestedReads().stream().map(Enum::name).toList();
        if (committed == null) return new Conversation(state == null ? null : state.conversationId(), revision, answer.category(),
                result.semantics().status().name(), answer.message(), null, List.of(), null, null, null, List.copyOf(cards),
                List.of(), disclosures(answer, cards), errors(result), null, List.of(), retryable, suggested);
        return withRetryable(build(committed, answer.category(), result, answer.message(), cards, clock), retryable, suggested);
    }

    private static Conversation build(ConversationState state, String status, AgentOrchestrator.Result result, String message,
                                      List<Card> cards, Clock clock) {
        var criteria = state.criteria();
        var pending = pendingOccupancy(criteria);
        var missing = new ArrayList<String>();
        if (!criteria.hasDestination() && !criteria.hasPreferences()) missing.add("DESTINATION");
        for (String key : List.of("checkIn", "checkOut")) if (criteria.confirmed(key) == null) missing.add(key.equals("checkIn") ? "CHECK_IN" : "CHECK_OUT");
        for (String key : List.of("adults", "children", "rooms")) if (criteria.occupancy(key) == null) missing.add(key.toUpperCase(Locale.ROOT));
        var actions = new ArrayList<String>();
        switch (status) {
            case "NEED_DESTINATION" -> actions.add("PROVIDE_DESTINATION");
            case "NEED_DATES" -> actions.add("PROVIDE_DATES");
            case "NEED_OCCUPANCY" -> { if (pending == null) actions.add("PROVIDE_OCCUPANCY"); }
            case "SELECTION_REQUIRED" -> actions.add("SELECT_FROM_RESULTS");
            case "NLU_CLARIFICATION", "INVALID_CRITERIA", "INVALID_NLU" -> actions.add("REPHRASE");
            default -> { }
        }
        if (pending != null) actions.add("CONFIRM_OCCUPANCY");
        var proposals = pendingProposals(criteria);
        for (var proposal : proposals) actions.add("CONFIRM_" + proposal.confirmationType());
        // Never a confirmation status without a confirmation action the client can take (review fix 05/12/2026).
        if (status.equals("NEED_CONFIRMATION") && actions.stream().noneMatch(a -> a.startsWith("CONFIRM_"))) {
            status = "NLU_CLARIFICATION"; actions.add("REPHRASE");
        }
        var pendingSlot = state.pendingClarification() != null && state.pendingClarification().matches(state)
                ? state.pendingClarification().slot().name() : null;
        var pendingWrite = pendingWrite(state, clock);
        if (pendingWrite != null) actions.add("CONFIRM_" + pendingWrite.confirmationType());
        return new Conversation(state.conversationId(), state.revision(), status,
                result == null ? null : result.semantics().status().name(), message, criteria(criteria), List.copyOf(missing),
                pendingSlot, pending, selection(state, clock), List.copyOf(cards), List.copyOf(actions),
                result == null ? List.of() : disclosures(result.answer(), cards), result == null ? List.of() : errors(result), null, proposals,
                false, List.of(), List.of(), pendingWrite, null, null, state.itinerary() == null ? null : state.itinerary().view(),
                result == null || result.sources().isEmpty() ? null : result.sources());
    }

    /** The stored card awaiting confirmation, only while live at this exact revision. */
    static PendingWriteView pendingWrite(ConversationState state, Clock clock) {
        var personal = state.personal();
        if (personal == null || personal.pendingWrite() == null || !personal.pendingWrite().live(state, clock)) return null;
        var w = personal.pendingWrite();
        var b = w.booking();
        if (b != null) return new PendingWriteView(w.type(), w.confirmationId(), true, w.hotelName(), w.roomName(), w.checkIn(), w.checkOut(),
                w.outcome(), null, null, w.currency(), null, w.expiresAt().toString(),
                new NewBookingView(b.adults(), b.children(), b.rooms(), b.nights(), b.unitPrice(), b.totalAmount(), b.policyVersion(),
                        b.checkInTime(), b.timeZone(), b.freeCancellationHours(), b.existingBooking()));
        return new PendingWriteView(w.type(), w.confirmationId(), true, w.hotelName(), w.roomName(), w.checkIn(), w.checkOut(), w.outcome(),
                null, w.refundAmount(), w.currency(), w.freeCancellationUntil() == null ? null : w.freeCancellationUntil().toString(),
                w.expiresAt().toString());
    }

    /** Phase 8 personal command response: committed state plus this response's booking cards / preview / write result. */
    static Conversation personal(ConversationState state, String status, String message, List<BookingCard> bookings,
                                 PendingWriteView preview, WriteResult writeResult, List<String> disclosures, List<String> errors,
                                 boolean retryable, Clock clock) {
        return personal(state, status, message, bookings, preview, writeResult, disclosures, errors, retryable, clock,
                errors.isEmpty() ? "COMPLETE" : "UNAVAILABLE", List.of());
    }
    static Conversation personal(ConversationState state, String status, String message, List<BookingCard> bookings,
                                 PendingWriteView preview, WriteResult writeResult, List<String> disclosures, List<String> errors,
                                 boolean retryable, Clock clock, String outcome, List<ReadType> suggestedReads) {
        var base = snapshot(state, status, clock);
        var actions = new ArrayList<>(base.requiredActions());
        var shown = preview != null ? preview : base.pendingWrite();
        if (shown != null) {
            String action = "CONFIRM_" + shown.confirmationType();
            if (shown.confirmable() && !actions.contains(action)) actions.add(action);
            if (!shown.confirmable()) actions.remove(action);
        }
        return new Conversation(base.conversationId(), base.revision(), status, outcome, message,
                base.criteria(), base.missingCriteria(), base.pendingClarification(), base.pendingConfirmation(), base.selection(), List.of(),
                List.copyOf(actions), List.copyOf(disclosures), List.copyOf(errors), null, base.pendingProposals(), retryable,
                suggestedReads.stream().map(Enum::name).toList(), List.copyOf(bookings), shown, writeResult, null, base.itinerary(), null);
    }

    /**
     * Complete server-side tuple not yet USER_CONFIRMED. Phase 4: a model-proposed tuple (HYBRID inference such as
     * "hai vợ chồng") is offered too; confirming it is the user's explicit action on this exact tuple.
     */
    static PendingConfirmation pendingOccupancy(SearchCriteriaState criteria) {
        var slots = criteria.slots();
        var keys = List.of("adults", "children", "rooms");
        if (!keys.stream().allMatch(slots::containsKey) || criteria.hasOccupancy()) return null;
        for (String key : keys) {
            var slot = slots.get(key);
            if (!slot.value().isIntegralNumber() || !slot.value().canConvertToInt()) return null;
        }
        return new PendingConfirmation("OCCUPANCY", slots.get("adults").value().intValue(), slots.get("children").value().intValue(),
                slots.get("rooms").value().intValue());
    }

    /** Model-proposed stay pair / destination still held in criteria (never part of confirmed READ arguments). */
    static List<PendingProposal> pendingProposals(SearchCriteriaState criteria) {
        var slots = criteria.slots(); var out = new ArrayList<PendingProposal>();
        var in = slots.get("checkIn"); var outDate = slots.get("checkOut");
        if (in != null && outDate != null && (in.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED || outDate.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED)
                && in.value().isTextual() && outDate.value().isTextual())
            out.add(new PendingProposal("STAY_DATES", in.value().textValue(), outDate.value().textValue(), null));
        var city = slots.get("cityName");
        if (city != null && city.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED && city.value().isTextual())
            out.add(new PendingProposal("DESTINATION", null, null, city.value().textValue()));
        // Phase 7: catalog codes the model chose for words that are not an exact catalog label (never used for READ).
        var types = proposedCodes(slots.get("accommodationTypes")); var amenities = proposedCodes(slots.get("amenityCodes"));
        if (types != null || amenities != null) out.add(new PendingProposal("FILTERS", null, null, null, types, amenities));
        return List.copyOf(out);
    }

    private static List<String> proposedCodes(SearchCriteriaState.Slot slot) {
        if (slot == null || slot.origin() != SearchCriteriaState.Origin.MODEL_PROPOSED || !slot.value().isArray() || slot.value().isEmpty()) return null;
        var codes = new ArrayList<String>();
        for (var item : slot.value()) { if (!item.isTextual()) return null; codes.add(item.textValue()); }
        return List.copyOf(codes);
    }

    private static Criteria criteria(SearchCriteriaState c) {
        return new Criteria(text(c.confirmed("cityName")), text(c.confirmed("cityId")), text(c.confirmed("provinceId")),
                text(c.confirmed("hotelName")), text(c.confirmed("checkIn")), text(c.confirmed("checkOut")),
                integer(c.slots().containsKey("adults") ? c.slots().get("adults").value() : null),
                integer(c.slots().containsKey("children") ? c.slots().get("children").value() : null),
                integer(c.slots().containsKey("rooms") ? c.slots().get("rooms").value() : null), c.hasOccupancy(),
                decimal(c.confirmed("minPrice")), decimal(c.confirmed("maxPrice")),
                c.confirmed("referencePriceExclusive") != null && c.confirmed("referencePriceExclusive").isBoolean() ? c.confirmed("referencePriceExclusive").booleanValue() : null,
                list(c.confirmed("starRatings"), PublicAgentView::integer), list(c.confirmed("guestRatings"), PublicAgentView::decimal),
                list(c.confirmed("accommodationTypes"), PublicAgentView::text), list(c.confirmed("amenityCodes"), PublicAgentView::text),
                c.hasPreferences() ? c.preferences() : null);
    }

    private static Selection selection(ConversationState state, Clock clock) {
        if (state.selection() == null) return null;
        var room = state.selection().scope(state, PolicyExecutor.Intent.ROOM_DETAIL, clock);
        if (room.isPresent()) return new Selection("ROOM", room.get().hotelId(), room.get().roomTypeId());
        return state.selection().scope(state, PolicyExecutor.Intent.DETAIL, clock).map(s -> new Selection("HOTEL", s.hotelId(), null)).orElse(null);
    }

    private static String referenceFor(List<Candidate> candidates, java.util.function.Predicate<Candidate> match) {
        var found = candidates.stream().filter(match).toList();
        return found.size() == 1 ? found.getFirst().reference() : null; // ambiguous or absent → not selectable
    }

    private static List<Card> cards(GroundingGate.Fact fact, List<Candidate> candidates) {
        var v = fact.values(); var out = new ArrayList<Card>();
        String retrieved = text(v.get("retrievedAt"));
        switch (fact.toolId()) {
            case A01 -> {
                for (var item : v.path("items")) {
                    var offer = item.path("baseOfferObservation");
                    String hotel = text(item.get("hotelId"));
                    boolean dated = text(offer.get("checkIn")) != null;
                    out.add(new Card("HOTEL", "SEARCH_RESULT", referenceFor(candidates, c -> c.resultSet() && c.hotelId().equals(hotel)),
                            null, hotel, text(offer.get("roomTypeId")), text(item.get("name")), text(item.get("cityName")), integer(item.get("starRating")),
                            decimal(offer.get("unitPrice")), dated ? decimal(offer.get("totalPerNight")) : null,
                            dated ? "BASE_PRICE_PER_ROOM_NIGHT_NOT_FINAL_TOTAL" : "BASE_REFERENCE_PRICE_NOT_FINAL_TOTAL",
                            dated ? integer(offer.get("quantity")) : null, null, dated ? integer(offer.get("availableRooms")) : null,
                            dated ? "CHECKED_AT_READ_TIME_NOT_HELD" : "NOT_CHECKED", text(offer.get("checkIn")), text(offer.get("checkOut")),
                            text(offer.get("checkedAt")), null, null, null, null, null, null, null, null, retrieved));
                }
            }
            case A02 -> out.add(new Card("HOTEL", "HOTEL_DETAIL",
                    referenceFor(candidates, c -> fact.evidenceId().equals(c.evidenceId()) && c.type() == SelectedTarget.Type.HOTEL),
                    integer(v.get("selectionOrdinal")), text(v.get("hotelId")), null, text(v.get("name")), null, integer(v.get("starRating")),
                    decimal(v.get("lowestBasePrice")), null, v.has("lowestBasePrice") ? "LOWEST_BASE_REFERENCE_PRICE_NOT_FINAL_TOTAL" : null,
                    null, null, null, "NOT_CHECKED", null, null, null, null, null, null, null, null, null, null, null, retrieved));
            case A03 -> {
                int i = 0;
                for (var room : v.path("rooms")) {
                    final int ordinal = i++;
                    out.add(room(room, "ROOM_LIST", referenceFor(candidates, c -> fact.evidenceId().equals(c.evidenceId()) && c.ordinal() == ordinal), retrieved));
                }
            }
            case A04 -> out.add(room(v, "ROOM_DETAIL", referenceFor(candidates, c -> fact.evidenceId().equals(c.evidenceId())), retrieved));
            case A05 -> out.add(new Card("AVAILABILITY", "AVAILABILITY_CHECK", null, null, null, text(v.get("roomTypeId")), null, null, null,
                    null, null, null, integer(v.get("quantity")), v.path("available").isBoolean() ? v.get("available").booleanValue() : null,
                    integer(v.get("availableRooms")), "CHECKED_AT_READ_TIME_NOT_HELD", text(v.get("checkIn")), text(v.get("checkOut")),
                    text(v.get("checkedAt")), null, null, null, null, null, null, null, null, retrieved));
            case A09 -> {
                for (var summary : v.path("summaries")) out.add(new Card("REVIEW_SUMMARY", "REVIEW_SUMMARY", null, null, text(summary.get("hotelId")),
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                        integer(summary.get("totalReviews")), decimal(summary.get("averageRating")), null, null, null, null, retrieved));
            }
            case A10 -> out.add(new Card("CANCELLATION_POLICY", "GENERAL_POLICY", null, null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null, null, text(v.get("checkInTime")), text(v.get("timeZone")),
                    integer(v.get("freeCancellationHours")), "GENERAL_ONLY", retrieved));
            default -> { } // A06/A07/A08 lookups are not projected in public API v1.
        }
        return out;
    }
    private static Card room(JsonNode room, String source, String reference, String retrieved) {
        var capacity = room.path("capacity");
        return new Card("ROOM", source, reference, null, text(room.get("hotelId")), text(room.get("roomTypeId")), text(room.get("name")),
                null, null, decimal(room.get("basePrice")), null, room.has("basePrice") ? "BASE_REFERENCE_PRICE_NOT_FINAL_TOTAL" : null,
                null, null, null, "NOT_CHECKED", null, null, null, integer(capacity.get("adults")), integer(capacity.get("children")),
                null, null, null, null, null, null, retrieved);
    }
    private static List<String> disclosures(GroundingGate.Answer answer, List<Card> cards) {
        var out = new LinkedHashSet<String>();
        if (!answer.facts().isEmpty()) out.add("READ_ONLY_NO_BOOKING_OR_HOLD");
        if (cards.stream().anyMatch(c -> c.referencePrice() != null)) out.add("REFERENCE_PRICE_NOT_FINAL_TOTAL");
        if (cards.stream().anyMatch(c -> "NOT_CHECKED".equals(c.availabilityScope()))) out.add("AVAILABILITY_NOT_CHECKED");
        for (var fact : answer.facts()) {
            var values = fact.values();
            if (values.has("filterScope")) out.add("RETURNED_PAGE_ONLY");
            if (values.path("nonconformingExcluded").asInt() > 0) out.add("NONCONFORMING_RESULTS_EXCLUDED");
            if (values.has("comparisonScope")) out.add("COMPARISON_TWO_SELECTED_ONLY");
            if (fact.toolId() == ToolId.A10) out.add("GENERAL_POLICY_ONLY");
        }
        return List.copyOf(out);
    }
    private static List<String> errors(AgentOrchestrator.Result result) {
        return result.semantics().errors().stream().map(Enum::name).toList();
    }
    private static String text(JsonNode node) { return node != null && node.isTextual() ? node.textValue() : null; }
    private static Integer integer(JsonNode node) { return node != null && node.isIntegralNumber() && node.canConvertToInt() ? node.intValue() : null; }
    private static BigDecimal decimal(JsonNode node) { return node != null && node.isNumber() ? node.decimalValue() : null; }
    private static <T> List<T> list(JsonNode node, java.util.function.Function<JsonNode, T> map) {
        if (node == null || !node.isArray()) return null;
        var out = new ArrayList<T>(); for (var item : node) { var value = map.apply(item); if (value != null) out.add(value); }
        return List.copyOf(out);
    }
}
