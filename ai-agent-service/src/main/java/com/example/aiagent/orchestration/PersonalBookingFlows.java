package com.example.aiagent.orchestration;

import com.example.aiagent.tools.PersonalBookings;
import com.example.aiagent.tools.PersonalBookings.Status;
import com.example.aiagent.tools.UserBearer;
import io.micrometer.core.instrument.MeterRegistry;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Phase 8 personal booking commands. Reached only through typed commands (buttons): {@code /reads} MY_BOOKINGS,
 * BOOKING_DETAIL, CANCEL_PREVIEW and {@code /confirmations} CANCEL_BOOKING. No NLU, no model, no public READ policy: chat
 * text and model output have no path here. The caller's bearer is used for the calls of this request only and is never
 * stored; booking-service authorizes every call itself. Same owner/revision/lease/commit discipline as other turns.
 * <p>The only write is {@code DELETE /api/bookings/{id}}, sent at most once per server-issued confirmation ID, right after
 * a fresh preview whose fingerprint (outcome, refund amount, deadline) equals what the user confirmed. An unknown outcome
 * (timeout, 5xx) is never retried: the booking is read again and the observed state is reported, never assumed.
 */
final class PersonalBookingFlows {
    private static final Logger log = LoggerFactory.getLogger(PersonalBookingFlows.class);
    static final String CANCEL_BOOKING = "CANCEL_BOOKING";
    static final Set<String> ACTIVE = Set.of("PENDING", "PENDING_PAYMENT", "CONFIRMED");
    private final ConversationStore store;
    private final PersonalBookings bookings;
    private final Clock clock;
    private final MeterRegistry meters;
    private final boolean writeEnabled;
    private final SecureRandom random = new SecureRandom();

    PersonalBookingFlows(ConversationStore store, PersonalBookings bookings, Clock clock, MeterRegistry meters, boolean writeEnabled) {
        this.store = Objects.requireNonNull(store); this.bookings = Objects.requireNonNull(bookings); this.clock = Objects.requireNonNull(clock);
        this.meters = meters; this.writeEnabled = writeEnabled;
    }
    boolean writeEnabled() { return writeEnabled; }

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
    /** Replay of a used confirmation ID (double click, client retry): its recorded outcome, never a second DELETE. */
    Optional<PublicAgentView.Conversation> replay(ConversationState state, String confirmationId) {
        var receipt = PersonalState.of(state.personal()).receipt(confirmationId);
        if (receipt.isEmpty()) return Optional.empty();
        count(CANCEL_BOOKING, "REPLAYED");
        var r = receipt.get();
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
            var replayed = replay(state, confirmationId);
            if (replayed.isPresent()) return replayed.get();
            var personal = PersonalState.of(state.personal());
            var pending = personal.pendingWrite();
            if (pending == null || !pending.confirmationId().equals(confirmationId) || !CANCEL_BOOKING.equals(pending.type()) || !pending.live(state, clock))
                throw new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.CONFIRMATION_NOT_ADMITTED);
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

    // ------------------------------------------------------------------ support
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
        var bytes = new byte[16]; random.nextBytes(bytes);
        String confirmationId = "cf_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new PersonalState.PendingWrite(confirmationId, CANCEL_BOOKING, bookingId, preview.fingerprint(), state.revision() + 1,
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
    private PublicAgentApplication.Rejected unauthenticated(String type) {
        count(type, "UNAUTHENTICATED");
        return new PublicAgentApplication.Rejected(PublicAgentApplication.Reason.UNAUTHENTICATED);
    }
    private void count(String type, String outcome) {
        if (meters != null) meters.counter("agent.personal.commands", "type", type, "outcome", outcome).increment();
    }
    private static Instant min(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
}
