package com.example.aiagent.orchestration;

import com.example.aiagent.tools.PersonalBookings;
import com.example.aiagent.tools.PersonalBookings.Status;
import com.example.aiagent.tools.UserBearer;
import com.example.aiagent.tools.ToolId;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Phase 8 personal booking commands. Reached only through typed commands (buttons): {@code /reads} MY_BOOKINGS,
 * BOOKING_DETAIL, CANCEL_PREVIEW, BOOKING_PREVIEW and {@code /confirmations} CANCEL_BOOKING, CREATE_BOOKING. No NLU, no model, no public READ policy: chat
 * text and model output have no path here. The caller's bearer is used for the calls of this request only and is never
 * stored; booking-service authorizes every call itself. Same owner/revision/lease/commit discipline as other turns.
 * <p>A cancellation is {@code DELETE /api/bookings/{id}}, sent at most once per server-issued confirmation ID, right after
 * a fresh preview whose fingerprint (outcome, refund amount, deadline) equals what the user confirmed. An unknown outcome
 * (timeout, 5xx) is never retried: the booking is read again and the observed state is reported, never assumed.
 * <p>A new booking is {@code POST /api/bookings}, sent at most once per confirmation ID. Everything in it except the contact comes
 * from the stored card. After BUSY or an unknown outcome the card is reissued with the same idempotency key and content, so
 * another click cannot create a second booking. The contact lives in that one request only.
 */
final class PersonalBookingFlows {
    private static final Logger log = LoggerFactory.getLogger(PersonalBookingFlows.class);
    static final String CANCEL_BOOKING = "CANCEL_BOOKING";
    static final String CREATE_BOOKING = "CREATE_BOOKING";
    static final Set<String> ACTIVE = Set.of("PENDING", "PENDING_PAYMENT", "CONFIRMED");
    private final ConversationStore store;
    private final PersonalBookings bookings;
    private final Clock clock;
    private final MeterRegistry meters;
    private final boolean writeEnabled;
    /** Null: booking creation is off. */
    private final RoomReads rooms;
    private final SecureRandom random = new SecureRandom();

    /** The public READ path for one room, always from the backend; the ledger holds only what this call read. */
    @FunctionalInterface interface RoomReads {
        List<PolicyExecutor.Outcome> read(String roomTypeId, SearchCriteriaState criteria, EvidenceLedger evidence, java.util.concurrent.atomic.AtomicBoolean cancelled);
    }

    PersonalBookingFlows(ConversationStore store, PersonalBookings bookings, Clock clock, MeterRegistry meters, boolean writeEnabled) {
        this(store, bookings, clock, meters, writeEnabled, null);
    }
    PersonalBookingFlows(ConversationStore store, PersonalBookings bookings, Clock clock, MeterRegistry meters, boolean writeEnabled, RoomReads rooms) {
        this.store = Objects.requireNonNull(store); this.bookings = Objects.requireNonNull(bookings); this.clock = Objects.requireNonNull(clock);
        this.meters = meters; this.writeEnabled = writeEnabled; this.rooms = writeEnabled ? rooms : null;
    }
    boolean writeEnabled() { return writeEnabled; }
    boolean createsBookings() { return rooms != null; }

    // ------------------------------------------------------------------ P01 MY_BOOKINGS
    PublicAgentView.Conversation myBookings(String owner, String id, long expectedRevision, UserBearer bearer) {
        return underIngress(owner, id, expectedRevision, (turn, state) -> {
            var call = bookings.listMine(bearer, owner);
            if (call.status() == Status.UNAUTHENTICATED) throw unauthenticated("MY_BOOKINGS");
            long next = state.revision() + 1;
            var personal = PersonalState.of(state.personal());
            if (!call.ok()) {
                count("MY_BOOKINGS", call.status().name());
                var message = "Mình chưa lấy được danh sách đơn của bạn lúc này. Bạn thử lại sau hoặc xem ở trang Lịch sử đặt phòng.";
                var committed = commit(turn, state, "Yêu cầu: Đơn của tôi", message, personal);
                return PublicAgentView.personal(committed, "READ_UNAVAILABLE", message, List.of(), null, null, List.of(),
                        List.of(error(call.status())), retryable(call.status()), clock);
            }
            var standalone = call.value().stream().filter(b -> !b.orderBacked())
                    .sorted(Comparator.comparing(PersonalBookings.Booking::checkIn).reversed()).toList();
            var shown = standalone.subList(0, Math.min(PersonalState.MAX_BOOKINGS, standalone.size()));
            Instant expires = min(clock.instant().plus(PersonalState.REFERENCE_TTL), state.expiresAt());
            var refs = shown.stream().map(b -> new PersonalState.BookingRef(b.bookingId(), next, expires)).toList();
            var nextPersonal = personal.withBookings(refs);
            String message = shown.isEmpty() ? "Tài khoản của bạn chưa có đơn đặt phòng khách sạn nào."
                    : "Đây là " + shown.size() + " đơn đặt phòng khách sạn gần nhất của bạn.";
            var committed = commit(turn, state, "Yêu cầu: Đơn của tôi", message, nextPersonal);
            var cards = shown.stream().map(b -> card(b, nextPersonal.referenceFor(committed.conversationId(), b.bookingId(), clock))).toList();
            var disclosures = new ArrayList<String>(List.of("PERSONAL_BOOKINGS_OWN_ACCOUNT"));
            if (standalone.size() > shown.size()) disclosures.add("LIST_LIMITED_TO_" + PersonalState.MAX_BOOKINGS);
            if (standalone.size() < call.value().size()) disclosures.add("ORDER_BOOKINGS_NOT_SHOWN");
            count("MY_BOOKINGS", "OK");
            return PublicAgentView.personal(committed, "MY_BOOKINGS", message, cards, null, null, disclosures, List.of(), false, clock);
        });
    }

    // ------------------------------------------------------------------ P02 BOOKING_DETAIL
    PublicAgentView.Conversation bookingDetail(String owner, String id, long expectedRevision, String reference, UserBearer bearer) {
        return underIngress(owner, id, expectedRevision, (turn, state) -> {
            String bookingId = resolve(state, reference);
            var call = bookings.get(bearer, bookingId);
            if (call.status() == Status.UNAUTHENTICATED) throw unauthenticated("BOOKING_DETAIL");
            var personal = PersonalState.of(state.personal());
            if (!call.ok()) {
                count("BOOKING_DETAIL", call.status().name());
                boolean gone = call.status() == Status.NOT_FOUND || call.status() == Status.FORBIDDEN;
                String message = gone ? "Mình không tìm thấy đơn này trong tài khoản của bạn."
                        : "Mình chưa đọc được chi tiết đơn lúc này. Bạn thử lại sau.";
                var next = gone ? personal.withBookings(personal.bookings().stream().filter(r -> !r.bookingId().equals(bookingId)).toList()) : personal;
                var committed = commit(turn, state, "Yêu cầu: Chi tiết đơn", message, next);
                return PublicAgentView.personal(committed, gone ? "NOT_FOUND" : "READ_UNAVAILABLE", message, List.of(), null, null, List.of(),
                        List.of(error(call.status())), retryable(call.status()), clock);
            }
            var next = refresh(personal, state, bookingId);
            String message = "Chi tiết đơn đặt phòng của bạn.";
            var committed = commit(turn, state, "Yêu cầu: Chi tiết đơn", message, next);
            count("BOOKING_DETAIL", "OK");
            return PublicAgentView.personal(committed, "BOOKING_DETAIL", message,
                    List.of(card(call.value(), next.referenceFor(committed.conversationId(), bookingId, clock))), null, null,
                    List.of("PERSONAL_BOOKINGS_OWN_ACCOUNT"), List.of(), false, clock);
        });
    }

    // ------------------------------------------------------------------ P02 + P03 CANCEL_PREVIEW (no write)
    PublicAgentView.Conversation cancelPreview(String owner, String id, long expectedRevision, String reference, UserBearer bearer) {
        requireWrite();
        return underIngress(owner, id, expectedRevision, (turn, state) -> {
            String bookingId = resolve(state, reference);
            var booking = bookings.get(bearer, bookingId);
            if (booking.status() == Status.UNAUTHENTICATED) throw unauthenticated("CANCEL_PREVIEW");
            var preview = booking.ok() ? bookings.preview(bearer, bookingId) : PersonalBookings.Call.<PersonalBookings.CancellationPreview>of(booking.status());
            if (preview.status() == Status.UNAUTHENTICATED) throw unauthenticated("CANCEL_PREVIEW");
            var personal = PersonalState.of(state.personal());
            if (!preview.ok()) {
                count("CANCEL_PREVIEW", preview.status().name());
                String message = preview.status() == Status.NOT_FOUND || preview.status() == Status.FORBIDDEN
                        ? "Mình không tìm thấy đơn này trong tài khoản của bạn."
                        : "Mình chưa xem trước được việc hủy đơn này lúc này, nên chưa thể hủy ở đây. Bạn thử lại sau.";
                var committed = commit(turn, state, "Yêu cầu: Xem trước hủy đơn", message, personal.withPending(null));
                return PublicAgentView.personal(committed, "READ_UNAVAILABLE", message, List.of(), null, null, List.of(),
                        List.of(error(preview.status())), retryable(preview.status()), clock);
            }
            var issued = issue(state, bookingId, booking.value(), preview.value());
            var next = refresh(personal, state, bookingId).withPending(issued);
            String message = previewMessage(preview.value());
            var committed = commit(turn, state, "Yêu cầu: Xem trước hủy đơn", message, next);
            count("CANCEL_PREVIEW", preview.value().outcome());
            var view = issued != null ? PublicAgentView.pendingWrite(committed, clock) : nonConfirmable(booking.value(), preview.value());
            return PublicAgentView.personal(committed, issued != null ? "NEED_CONFIRMATION" : "CANCELLATION_NOT_AVAILABLE_HERE", message,
                    List.of(card(booking.value(), next.referenceFor(committed.conversationId(), bookingId, clock))), view, null,
                    disclosures(preview.value()), List.of(), false, clock);
        });
    }

    // ------------------------------------------------------------------ W01 CANCEL_BOOKING (the one write)
    /** Replay of a used confirmation ID (double click, client retry): its recorded outcome, never a second write. */
    Optional<PublicAgentView.Conversation> replay(ConversationState state, String type, String confirmationId) {
        var receipt = PersonalState.of(state.personal()).receipt(confirmationId).filter(r -> r.type().equals(type));
        if (receipt.isEmpty()) return Optional.empty();
        count(type, "REPLAYED");
        var r = receipt.get();
        if (type.equals(CREATE_BOOKING)) return Optional.of(created(state, "WRITE_RESULT", r, List.of(), true));
        return Optional.of(PublicAgentView.personal(state, "WRITE_RESULT", resultMessage(r.outcome(), r.refundAmount() != null), List.of(), null,
                new PublicAgentView.WriteResult(r.type(), r.confirmationId(), r.outcome(), r.refundAmount(), r.currency(), r.refundAmount() != null, true),
                List.of(), List.of(), false, clock));
    }

    PublicAgentView.Conversation confirmCancel(String owner, String id, long expectedRevision, String confirmationId, UserBearer bearer) {
        requireWrite();
        ConversationStore.Lease lease;
        try { lease = store.beginOwned(id, owner, expectedRevision); }
        catch (TurnBudget.Stop stop) { throw PublicAgentApplication.rejection(stop.category()); }
        try (lease) {
            var state = lease.state();
            var turn = new Turn(lease, owner, null);
            var replayed = replay(state, CANCEL_BOOKING, confirmationId);
            if (replayed.isPresent()) return replayed.get();
            var personal = PersonalState.of(state.personal());
            var pending = pending(state, CANCEL_BOOKING, confirmationId);
            // Fresh preview immediately before the write: the user confirmed exactly this outcome, amount and deadline.
            var preview = bookings.preview(bearer, pending.bookingId());
            if (preview.status() == Status.UNAUTHENTICATED) throw unauthenticated(CANCEL_BOOKING);
            if (!preview.ok()) return finish(turn, state, personal, pending, "NOT_CANCELLED_PREVIEW_UNAVAILABLE", null, null);
            if (!preview.value().fingerprint().equals(pending.fingerprint())) {
                var booking = new PersonalBookings.Booking(pending.bookingId(), null, pending.hotelName(), pending.roomName(),
                        java.time.LocalDate.parse(pending.checkIn()), java.time.LocalDate.parse(pending.checkOut()), 0, 0, 0, "PENDING", null, null, null, false);
                var issued = issue(state, pending.bookingId(), booking, preview.value());
                return finish(turn, state, personal, pending, "PREVIEW_CHANGED", preview.value(), issued);
            }
            var cancel = bookings.cancel(bearer, pending.bookingId());
            String outcome = switch (cancel.status()) {
                case OK -> "CANCELLED";
                case REJECTED -> "NOT_CANCELLED_REJECTED";
                case FORBIDDEN -> "NOT_CANCELLED_FORBIDDEN";
                case NOT_FOUND -> "NOT_CANCELLED_NOT_FOUND";
                case UNAUTHENTICATED -> "NOT_CANCELLED_UNAUTHENTICATED";
                case TIMEOUT, UNAVAILABLE, INVALID_RESPONSE -> reconcile(bearer, pending.bookingId());
            };
            return finish(turn, state, personal, pending, outcome, preview.value(), null);
        }
    }

    /** Unknown DELETE outcome: no resend; one read of the booking decides what can be said. */
    private String reconcile(UserBearer bearer, String bookingId) {
        var observed = bookings.get(bearer, bookingId);
        if (!observed.ok()) return "UNKNOWN";
        if ("CANCELLED".equals(observed.value().status())) return "CANCELLED_OBSERVED";
        return ACTIVE.contains(observed.value().status()) ? "UNKNOWN_STILL_ACTIVE" : "UNKNOWN";
    }

    private PublicAgentView.Conversation finish(Turn turn, ConversationState state, PersonalState personal,
                                                PersonalState.PendingWrite pending, String outcome,
                                                PersonalBookings.CancellationPreview preview, PersonalState.PendingWrite reissued) {
        boolean refund = (outcome.equals("CANCELLED") || outcome.equals("CANCELLED_OBSERVED")) && preview != null
                && preview.outcome().equals("CANCELLABLE_FULL_REFUND_REQUEST");
        var amount = refund ? preview.refundAmount() : null;
        var receipt = new PersonalState.WriteReceipt(pending.confirmationId(), CANCEL_BOOKING, outcome, amount, refund ? preview.currency() : null, clock.instant());
        var next = personal.withReceipt(receipt).withPending(reissued);
        String message = outcome.equals("PREVIEW_CHANGED") ? "Điều kiện hủy của đơn vừa thay đổi nên mình chưa hủy. " + previewMessage(preview)
                : resultMessage(outcome, refund);
        var result = new PublicAgentView.WriteResult(CANCEL_BOOKING, pending.confirmationId(), outcome, amount, receipt.currency(), refund, false);
        count(CANCEL_BOOKING, outcome);
        log.info("agent_personal_write type={} outcome={}", CANCEL_BOOKING, outcome); // category only: no ID, token or amount
        ConversationState committed;
        try { committed = commit(turn, state, "Yêu cầu: Xác nhận hủy đơn", message, next); }
        catch (TurnBudget.Stop | ConversationStoreUnavailable notStored) {
            if (outcome.equals("NOT_CANCELLED_PREVIEW_UNAVAILABLE") || outcome.equals("PREVIEW_CHANGED")) throw notStored;
            // The DELETE was sent: report what was observed even though the receipt could not be stored. The pending card
            // stays stored, but its next use previews again first, so an already cancelled booking is never re-sent.
            var shown = new ConversationState(state.conversationId(), state.revision(), state.totalMessages(), state.recentMessages(),
                    state.criteria(), state.evidence(), state.lastActivity(), state.expiresAt(), state.selection(), state.resultSet(),
                    state.confirmationEvents(), state.lastConfirmationAt(), state.pendingClarification(), personal.withPending(null), state.itinerary());
            return PublicAgentView.personal(shown, "WRITE_RESULT", message, List.of(), null, result, List.of(), List.of(), false, clock);
        }
        var view = reissued != null ? PublicAgentView.pendingWrite(committed, clock) : null;
        return PublicAgentView.personal(committed, reissued != null ? "NEED_CONFIRMATION" : "WRITE_RESULT", message, List.of(), view, result,
                refund ? List.of("REFUND_PROCESSED_BY_ADMIN") : List.of(), List.of(), false, clock);
    }

    // ------------------------------------------------------------------ BOOKING_PREVIEW (no write)
    /** {@code reference} null: the room currently selected. */
    PublicAgentView.Conversation bookingPreview(String owner, String id, long expectedRevision, String reference, UserBearer bearer) {
        requireCreate();
        return underIngress(owner, id, expectedRevision, (turn, state) -> {
            String room = reference != null
                    ? PublicAgentView.previewRoom(state, reference, clock).orElseThrow(() -> new PublicAgentApplication.Rejected(
                            PublicAgentApplication.Reason.SELECTION_NOT_ADMITTED)).roomTypeId()
                    : state.selection() == null ? null : state.selection().scope(state, PolicyExecutor.Intent.ROOM_DETAIL, clock)
                            .map(PolicyExecutor.Scope::roomTypeId).orElse(null);
            if (room == null) return noCard(turn, state, "SELECTION_REQUIRED", AgentOrchestrator.SELECTION_REQUIRED_MESSAGE, "CLARIFICATION", List.of());
            if (!state.criteria().hasDates() || !state.criteria().hasOccupancy()) {
                var question = new GroundingGate().stayClarification(state.criteria());
                return noCard(turn, state, question.category(), question.message(), "CLARIFICATION", List.of());
            }
            var ledger = new EvidenceLedger(List.of(), state.criteria().revision(), "booking-preview", clock);
            var outcomes = rooms.read(room, state.criteria(), ledger, turn.ingress().cancellation());
            var facts = new EnumMap<ToolId, com.fasterxml.jackson.databind.JsonNode>(ToolId.class);
            for (var record : ledger.current()) facts.put(record.toolId(), record.facts());
            if (facts.containsKey(ToolId.A05) && !facts.get(ToolId.A05).path("available").asBoolean())
                return noCard(turn, state, "ROOM_NOT_AVAILABLE", "Loại phòng này không còn đủ phòng trống cho những ngày bạn chọn, nên mình chưa tạo thẻ đặt phòng.",
                        "COMPLETE", List.of());
            var policy = facts.get(ToolId.A10);
            var offer = policy == null ? null : BookingLinks.offer(state, facts.get(ToolId.A05), facts.get(ToolId.A04));
            if (offer == null) {
                var errors = outcomes.stream().map(PolicyExecutor.Outcome::error).filter(Objects::nonNull).distinct().toList();
                return noCard(turn, state, "READ_UNAVAILABLE", "Mình chưa kiểm tra lại được phòng, giá và chính sách hủy, nên chưa tạo thẻ đặt phòng. Bạn thử lại sau.",
                        "UNAVAILABLE", errors.isEmpty() ? List.of(ResponseSemantics.ErrorCode.UNAVAILABLE) : errors);
            }
            var in = LocalDate.parse(offer.checkIn()); var out = LocalDate.parse(offer.checkOut());
            int nights = Math.toIntExact(ChronoUnit.DAYS.between(in, out));
            var total = offer.basePrice().multiply(BigDecimal.valueOf(offer.rooms())).multiply(BigDecimal.valueOf(nights));
            var mine = bookings.listMine(bearer, owner);
            if (mine.status() == Status.UNAUTHENTICATED) throw unauthenticated("BOOKING_PREVIEW");
            String existing = !mine.ok() ? "NOT_CHECKED" : mine.value().stream().anyMatch(b -> (ACTIVE.contains(b.status()) || b.status().equals("CHECKED_IN"))
                    && offer.hotelId().equalsIgnoreCase(b.hotelId()) && b.checkIn().isBefore(out) && in.isBefore(b.checkOut())) ? "OVERLAP" : "NONE";
            var booking = new PersonalState.NewBooking(UUID.randomUUID().toString(), offer.hotelId(), offer.roomTypeId(), offer.adults(), offer.children(),
                    offer.rooms(), nights, offer.basePrice(), total, policy.path("version").asText(), policy.path("checkInTime").asText(),
                    policy.path("timeZone").asText(), policy.path("freeCancellationHours").asInt(), existing, false);
            var issued = bookingCard(state, offer.hotelName(), offer.roomName(), offer.checkIn(), offer.checkOut(), booking);
            String message = "Bạn kiểm tra thông tin trên thẻ, điền liên hệ rồi bấm \"Xác nhận đặt phòng\". Mình chưa tạo đơn nào.";
            var committed = commit(turn, state, "Yêu cầu: Đặt trong chat", message, PersonalState.of(state.personal()).withPending(issued));
            count("BOOKING_PREVIEW", "OK");
            return PublicAgentView.personal(committed, "NEED_CONFIRMATION", message, List.of(), PublicAgentView.pendingWrite(committed, clock), null,
                    List.of(), List.of(), false, clock);
        });
    }
    private PublicAgentView.Conversation noCard(Turn turn, ConversationState state, String status, String message, String outcome,
                                                List<ResponseSemantics.ErrorCode> errors) {
        count("BOOKING_PREVIEW", status);
        var committed = commit(turn, state, "Yêu cầu: Đặt trong chat", message, PersonalState.of(state.personal()).withPending(null));
        return PublicAgentView.personal(committed, status, message, List.of(), null, null, List.of(), errors.stream().map(Enum::name).toList(),
                RetryClassification.turn(status, outcome, errors), clock, outcome, List.of());
    }
    private PersonalState.PendingWrite bookingCard(ConversationState state, String hotelName, String roomName, String checkIn, String checkOut,
                                                   PersonalState.NewBooking booking) {
        return new PersonalState.PendingWrite(confirmationId(), CREATE_BOOKING, null, null, state.revision() + 1,
                min(clock.instant().plus(PersonalState.BOOKING_TTL), state.expiresAt()), hotelName, roomName, checkIn, checkOut, "READY", null, "VND",
                null, booking);
    }

    // ------------------------------------------------------------------ W02 CREATE_BOOKING
    PublicAgentView.Conversation confirmCreate(String owner, String id, long expectedRevision, String confirmationId, PersonalBookings.Contact contact,
                                               String acceptedPolicyVersion, UserBearer bearer) {
        requireCreate();
        ConversationStore.Lease lease;
        try { lease = store.beginOwned(id, owner, expectedRevision); }
        catch (TurnBudget.Stop stop) { throw PublicAgentApplication.rejection(stop.category()); }
        try (lease) {
            var state = lease.state();
            var replayed = replay(state, CREATE_BOOKING, confirmationId);
            if (replayed.isPresent()) return replayed.get();
            var pending = pending(state, CREATE_BOOKING, confirmationId);
            var b = pending.booking();
            if (!b.policyVersion().equals(acceptedPolicyVersion))
                throw new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.CONFIRMATION_NOT_ADMITTED);
            var call = bookings.create(bearer, new PersonalBookings.NewBooking(b.idempotencyKey(), b.hotelId(), b.roomTypeId(),
                    LocalDate.parse(pending.checkIn()), LocalDate.parse(pending.checkOut()), b.adults(), b.children(), b.rooms(), b.unitPrice(),
                    b.policyVersion()), contact);
            String outcome = switch (call.status()) {
                case CREATED -> matches(pending, call.value()) ? "CREATED" : "UNKNOWN";
                case REJECTED -> "NOT_CREATED_REJECTED";
                case UNAUTHENTICATED -> "NOT_CREATED_UNAUTHENTICATED";
                case FORBIDDEN -> "NOT_CREATED_FORBIDDEN";
                case KEY_RETIRED -> "NOT_CREATED_EXPIRED";
                case CONFLICT -> "NOT_CREATED_CONFLICT";
                case BUSY -> "BUSY";
                case UNKNOWN -> "UNKNOWN";
            };
            // These answers say nothing about an earlier POST of this key, which may have created the booking: keep the card and its key.
            if (b.unresolved() && Set.of("BUSY", "NOT_CREATED_UNAUTHENTICATED", "NOT_CREATED_FORBIDDEN").contains(outcome)) outcome = "UNKNOWN";
            return finishCreate(new Turn(lease, owner, null), state, pending, outcome, outcome.equals("CREATED") ? call.value() : null);
        }
    }
    /** The created booking is the one on the card, and still holds the room. */
    private static boolean matches(PersonalState.PendingWrite pending, PersonalBookings.CreatedBooking created) {
        var b = pending.booking(); var got = created.booking();
        return ACTIVE.contains(got.status()) && got.hotelId().equalsIgnoreCase(b.hotelId()) && created.roomTypeId().equalsIgnoreCase(b.roomTypeId())
                && got.checkIn().toString().equals(pending.checkIn()) && got.checkOut().toString().equals(pending.checkOut())
                && got.rooms() == b.rooms() && got.adults() == b.adults() && got.children() == b.children()
                && created.unitPrice().compareTo(b.unitPrice()) == 0 && got.totalAmount().compareTo(b.totalAmount()) == 0;
    }
    private PublicAgentView.Conversation finishCreate(Turn turn, ConversationState state, PersonalState.PendingWrite pending, String outcome,
                                                      PersonalBookings.CreatedBooking created) {
        var personal = PersonalState.of(state.personal());
        String bookingId = created == null ? null : created.booking().bookingId();
        var receipt = new PersonalState.WriteReceipt(pending.confirmationId(), CREATE_BOOKING, outcome, null, null, clock.instant(), bookingId,
                created == null ? null : created.holdExpiresAt());
        boolean again = outcome.equals("BUSY") || outcome.equals("UNKNOWN");
        // Same key and content: booking-service returns the first booking if that request did create one.
        var reissued = again ? bookingCard(state, pending.hotelName(), pending.roomName(), pending.checkIn(), pending.checkOut(),
                outcome.equals("UNKNOWN") ? pending.booking().asUnresolved() : pending.booking()) : null;
        var next = (created == null ? personal : refresh(personal, state, bookingId)).withReceipt(receipt).withPending(reissued);
        count(CREATE_BOOKING, outcome);
        log.info("agent_personal_write type={} outcome={}", CREATE_BOOKING, outcome); // category only: no ID, token, key or contact
        ConversationState shown;
        try { shown = commit(turn, state, "Yêu cầu: Xác nhận đặt phòng", createMessage(outcome), next); }
        catch (TurnBudget.Stop | ConversationStoreUnavailable notStored) {
            // The POST was sent: report what was observed. The stored card is unchanged and keeps its key, so using it again is safe.
            shown = again ? state : new ConversationState(state.conversationId(), state.revision(), state.totalMessages(), state.recentMessages(),
                    state.criteria(), state.evidence(), state.lastActivity(), state.expiresAt(), state.selection(), state.resultSet(),
                    state.confirmationEvents(), state.lastConfirmationAt(), state.pendingClarification(), personal.withPending(null), state.itinerary());
        }
        var cards = created == null ? List.<PublicAgentView.BookingCard>of() : List.of(card(named(created.booking(), pending),
                PersonalState.of(shown.personal()).referenceFor(shown.conversationId(), bookingId, clock)));
        return created(shown, again ? "NEED_CONFIRMATION" : "WRITE_RESULT", receipt, cards, false);
    }
    private static PersonalBookings.Booking named(PersonalBookings.Booking b, PersonalState.PendingWrite card) {
        return new PersonalBookings.Booking(b.bookingId(), b.hotelId(), card.hotelName(), card.roomName(), b.checkIn(), b.checkOut(), b.adults(),
                b.children(), b.rooms(), b.status(), b.totalAmount(), b.paidAmount(), b.paymentMethod(), b.orderBacked());
    }
    /** The payment link is the one place a real booking ID leaves the server. */
    private PublicAgentView.Conversation created(ConversationState state, String status, PersonalState.WriteReceipt r,
                                                 List<PublicAgentView.BookingCard> cards, boolean replayed) {
        var link = r.bookingId() == null ? null : new PublicAgentView.BookingLink("/booking/payment", Map.of("bookingId", r.bookingId()));
        var result = new PublicAgentView.WriteResult(r.type(), r.confirmationId(), r.outcome(), null, null, false, replayed,
                r.holdExpiresAt() == null ? null : r.holdExpiresAt().toString(), link);
        boolean check = r.outcome().equals("UNKNOWN") || r.outcome().equals("NOT_CREATED_CONFLICT");
        return PublicAgentView.personal(state, status, createMessage(r.outcome()), cards, null, result, List.of(), List.of(), false, clock,
                "COMPLETE", check ? List.of(ReadType.MY_BOOKINGS) : List.of());
    }
    static String createMessage(String outcome) {
        return switch (outcome) {
            case "CREATED" -> "Đã tạo đơn và giữ phòng cho bạn. Bạn chọn cách thanh toán trước khi hết hạn giữ phòng.";
            case "NOT_CREATED_REJECTED" -> "Chưa đặt được: giá, phòng hoặc thông tin đặt phòng không còn hợp lệ. Bạn kiểm tra phòng trống lại rồi đặt lại.";
            case "NOT_CREATED_UNAUTHENTICATED" -> "Phiên đăng nhập không còn hợp lệ nên chưa có đơn nào được tạo. Bạn đăng nhập lại rồi thử lại.";
            case "NOT_CREATED_FORBIDDEN" -> "Tài khoản này không đặt phòng được, nên chưa có đơn nào được tạo.";
            case "NOT_CREATED_EXPIRED" -> "Chưa đặt được: lần giữ phòng của thẻ này đã hết hiệu lực. Bạn kiểm tra phòng trống lại để nhận thẻ mới.";
            case "NOT_CREATED_CONFLICT" -> "Chưa đặt được: phòng có thể vừa hết, hoặc yêu cầu này đã được gửi với thông tin khác. "
                    + "Bạn xem Đơn của tôi trước khi đặt lại.";
            case "BUSY" -> "Loại phòng này đang có nhiều khách đặt cùng lúc nên chưa có đơn nào được tạo. Bạn chờ một chút rồi bấm xác nhận lại.";
            default -> "Mình chưa biết đơn đã được tạo hay chưa. Bạn xem Đơn của tôi, hoặc bấm xác nhận lại với đúng thông tin liên hệ vừa gửi: "
                    + "nếu đơn đã có, hệ thống trả lại đơn đó chứ không tạo đơn thứ hai.";
        };
    }

    // ------------------------------------------------------------------ support
    private PersonalState.PendingWrite pending(ConversationState state, String type, String confirmationId) {
        var pending = PersonalState.of(state.personal()).pendingWrite();
        if (pending == null || !pending.confirmationId().equals(confirmationId) || !pending.type().equals(type) || !pending.live(state, clock))
            throw new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.CONFIRMATION_NOT_ADMITTED);
        return pending;
    }
    private String confirmationId() {
        var bytes = new byte[16]; random.nextBytes(bytes);
        return "cf_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    @FunctionalInterface private interface Body { PublicAgentView.Conversation run(Turn turn, ConversationState state); }
    /** One admitted command: its lease, owner and (for ordered READ commands) its ingress ticket. */
    private record Turn(ConversationStore.Lease lease, String owner, MessageIngress ingress) {}

    private PublicAgentView.Conversation underIngress(String owner, String id, long expectedRevision, Body body) {
        var ingress = new MessageIngress(PublicAgentApplication.MESSAGE_HANDOFF);
        ConversationStore.Lease lease;
        try { lease = store.beginOwnedMessage(id, owner, expectedRevision, ingress); }
        catch (TurnBudget.Stop stop) { throw PublicAgentApplication.rejection(stop.category()); }
        try (lease) {
            var view = body.run(new Turn(lease, owner, ingress), lease.state());
            return PublicAgentView.withIngress(view, ingress.generation());
        } catch (TurnBudget.Stop stop) {
            if (ingress.superseded() && !ingress.committed()) throw new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.REQUEST_SUPERSEDED);
            throw PublicAgentApplication.rejection(stop.category());
        }
    }

    /** Commits the next revision (bounded history of fixed request labels and answers) and returns the stored state. */
    private ConversationState commit(Turn turn, ConversationState state, String request, String answer, PersonalState personal) {
        var history = new ArrayList<>(state.recentMessages());
        history.add(new ConversationState.Message(true, request)); history.add(new ConversationState.Message(false, answer));
        while (history.size() > ConversationCommitRules.MAX_RECENT_MESSAGES) history.removeFirst();
        var next = new ConversationState(state.conversationId(), state.revision() + 1, state.totalMessages() + 2, history, state.criteria(),
                state.evidence(), clock.instant(), state.expiresAt(), state.selection(), state.resultSet(), state.confirmationEvents(),
                state.lastConfirmationAt(), null, personal, state.itinerary());
        if (turn.ingress() != null) turn.lease().commit(next, turn.ingress().cancellation()::get); else turn.lease().commit(next);
        return store.findOwned(state.conversationId(), turn.owner()).filter(s -> s.revision() == next.revision()).orElse(next);
    }

    private String resolve(ConversationState state, String reference) {
        return PersonalState.of(state.personal()).resolve(state, reference, clock)
                .orElseThrow(() -> new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.SELECTION_NOT_ADMITTED));
    }
    /**
     * Keeps a live reference of the booking unchanged (a reference the client already holds stays valid until it expires);
     * issues one at the next revision only when the booking has none or it expired (others unchanged, bounded).
     */
    private PersonalState refresh(PersonalState personal, ConversationState state, String bookingId) {
        if (personal.bookings().stream().anyMatch(r -> r.bookingId().equals(bookingId) && clock.instant().isBefore(r.expiresAt()))) return personal;
        Instant expires = min(clock.instant().plus(PersonalState.REFERENCE_TTL), state.expiresAt());
        var refs = new ArrayList<>(personal.bookings().stream().filter(r -> !r.bookingId().equals(bookingId)).toList());
        refs.add(new PersonalState.BookingRef(bookingId, state.revision() + 1, expires));
        while (refs.size() > PersonalState.MAX_BOOKINGS) refs.removeFirst();
        return personal.withBookings(refs);
    }
    /** A confirmable pending write for CANCELLABLE_* outcomes only; null otherwise. */
    private PersonalState.PendingWrite issue(ConversationState state, String bookingId, PersonalBookings.Booking booking,
                                             PersonalBookings.CancellationPreview preview) {
        if (!preview.cancellable()) return null;
        return new PersonalState.PendingWrite(confirmationId(), CANCEL_BOOKING, bookingId, preview.fingerprint(), state.revision() + 1,
                min(clock.instant().plus(PersonalState.CONFIRMATION_TTL), state.expiresAt()), booking.hotelName(), booking.roomName(),
                booking.checkIn().toString(), booking.checkOut().toString(), preview.outcome(), preview.refundAmount(), preview.currency(),
                preview.freeCancellationUntil());
    }
    private static PublicAgentView.PendingWriteView nonConfirmable(PersonalBookings.Booking booking, PersonalBookings.CancellationPreview preview) {
        return new PublicAgentView.PendingWriteView(CANCEL_BOOKING, null, false, booking.hotelName(), booking.roomName(), booking.checkIn().toString(),
                booking.checkOut().toString(), preview.outcome(), preview.reasonCode(), null, null,
                preview.freeCancellationUntil() == null ? null : preview.freeCancellationUntil().toString(), null);
    }
    PublicAgentView.BookingCard card(PersonalBookings.Booking b, String reference) {
        var actions = new ArrayList<String>();
        if (reference != null) actions.add("DETAIL");
        if (reference != null && writeEnabled && ACTIVE.contains(b.status()) && !b.orderBacked()) actions.add("CANCEL");
        return new PublicAgentView.BookingCard(reference, b.hotelName(), b.roomName(), b.checkIn().toString(), b.checkOut().toString(),
                b.adults(), b.children(), b.rooms() == 0 ? null : b.rooms(), b.status(), b.totalAmount(), b.paidAmount(), b.paymentMethod(),
                b.paidAmount() != null && b.paidAmount().signum() > 0 ? "PAID" : "UNPAID", List.copyOf(actions));
    }
    static String previewMessage(PersonalBookings.CancellationPreview preview) {
        return switch (preview.outcome()) {
            case "CANCELLABLE_NO_CHARGE" -> "Đơn này có thể hủy và không mất phí. Bấm \"Xác nhận hủy\" nếu bạn chắc chắn muốn hủy.";
            case "CANCELLABLE_FULL_REFUND_REQUEST" -> "Đơn này còn trong hạn hủy miễn phí. Khi bạn xác nhận hủy, hệ thống tạo yêu cầu hoàn tiền "
                    + "đúng số tiền đã thanh toán. Hoàn tiền do quản trị viên xử lý sau khi hủy.";
            case "REVIEW_REQUIRED" -> "Đơn này đã quá hạn hủy miễn phí hoặc chưa có chính sách hủy được chấp nhận, nên cần quản trị viên duyệt — "
                    + "không hủy được ở đây. Bạn liên hệ hỗ trợ qua website.";
            case "NOT_CANCELLABLE" -> "Đơn đã nhận phòng, đã trả phòng hoặc được ghi nhận không đến, nên không hủy được.";
            case "ALREADY_CANCELLED" -> "Đơn này đã được hủy trước đó.";
            case "RECONCILIATION_REQUIRED" -> "Đơn này cần đối soát thanh toán hoặc giữ phòng trước khi hủy, nên không hủy được ở đây. "
                    + "Bạn liên hệ hỗ trợ qua website.";
            case "ORDER_BACKED" -> "Đơn này thuộc một đơn hàng/chuyến đi; bạn quản lý nó ở trang đơn hàng.";
            default -> "Mình chưa xác định được điều kiện hủy của đơn này.";
        };
    }
    static String resultMessage(String outcome, boolean refund) {
        return switch (outcome) {
            case "CANCELLED" -> refund ? "Đã hủy đơn. Yêu cầu hoàn tiền đã được tạo và đang chờ quản trị viên xử lý."
                    : "Đã hủy đơn. Đơn này không mất phí.";
            case "CANCELLED_OBSERVED" -> "Mình không nhận được phản hồi của lệnh hủy, nhưng lần đọc lại cho thấy đơn đã ở trạng thái hủy."
                    + (refund ? " Yêu cầu hoàn tiền được tạo cùng lúc hủy và chờ quản trị viên xử lý." : "");
            case "UNKNOWN_STILL_ACTIVE" -> "Chưa xác định được kết quả hủy: lần đọc lại cho thấy đơn vẫn còn hiệu lực. "
                    + "Vui lòng kiểm tra lại ở trang Lịch sử đặt phòng trước khi thử lại.";
            case "UNKNOWN" -> "Chưa xác định được kết quả hủy. Vui lòng kiểm tra lại ở trang Lịch sử đặt phòng trước khi thử lại.";
            case "NOT_CANCELLED_REJECTED" -> "Hệ thống không cho hủy đơn này ở trạng thái hiện tại; đơn chưa bị hủy.";
            case "NOT_CANCELLED_FORBIDDEN", "NOT_CANCELLED_NOT_FOUND" -> "Mình không tìm thấy đơn này trong tài khoản của bạn; không có gì bị hủy.";
            case "NOT_CANCELLED_UNAUTHENTICATED" -> "Phiên đăng nhập không còn hợp lệ nên đơn chưa bị hủy. Bạn đăng nhập lại rồi thử lại.";
            case "NOT_CANCELLED_PREVIEW_UNAVAILABLE" -> "Mình không kiểm tra lại được điều kiện hủy ngay trước khi hủy, nên chưa hủy. Bạn thử lại sau.";
            default -> "Chưa xác định được kết quả.";
        };
    }
    private static List<String> disclosures(PersonalBookings.CancellationPreview preview) {
        return preview.outcome().equals("CANCELLABLE_FULL_REFUND_REQUEST") ? List.of("REFUND_PROCESSED_BY_ADMIN") : List.of();
    }
    private static String error(Status status) {
        return switch (status) {
            case TIMEOUT -> "BACKEND_TIMEOUT";
            case NOT_FOUND, FORBIDDEN -> "NOT_FOUND";
            case INVALID_RESPONSE -> "INVALID_UPSTREAM_RESPONSE";
            default -> "BACKEND_UNAVAILABLE";
        };
    }
    private static boolean retryable(Status status) { return status == Status.TIMEOUT || status == Status.UNAVAILABLE; }
    private void requireWrite() {
        if (!writeEnabled) throw new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.WRITE_DISABLED);
    }
    private void requireCreate() {
        if (rooms == null) throw new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.WRITE_DISABLED);
    }
    private PublicAgentApplication.Rejected unauthenticated(String type) {
        count(type, "UNAUTHENTICATED");
        return new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.UNAUTHENTICATED);
    }
    private void count(String type, String outcome) {
        if (meters != null) meters.counter("agent.personal.commands", "type", type, "outcome", outcome).increment();
    }
    private static Instant min(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
}
