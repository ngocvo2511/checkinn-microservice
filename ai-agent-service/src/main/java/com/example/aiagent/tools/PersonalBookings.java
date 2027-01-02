package com.example.aiagent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Phase 8 personal booking tools, separate from the public anonymous READ allow-list A01-A10. Each call carries the
 * caller's own {@link UserBearer}; booking-service decides access ({@code bookingAccess.canRead/canListUser/canCancel}).
 * <ul>
 *   <li>P01 {@code GET /api/bookings/user/{sub}}: the caller's bookings ({@code sub} = verified JWT subject)</li>
 *   <li>P02 {@code GET /api/bookings/{id}}</li>
 *   <li>P03 {@code GET /api/bookings/{id}/cancellation-preview}</li>
 *   <li>W01 {@code DELETE /api/bookings/{id}}: one attempt, never retried here</li>
 *   <li>W02 {@code POST /api/bookings}: one attempt, never retried here</li>
 * </ul>
 * Projections keep only display fields: no contact name/e-mail/phone, voucher, hold, payment receipt or card data.
 */
public interface PersonalBookings {
    Call<List<Booking>> listMine(UserBearer bearer, String userId);
    Call<Booking> get(UserBearer bearer, String bookingId);
    Call<CancellationPreview> preview(UserBearer bearer, String bookingId);
    Call<Void> cancel(UserBearer bearer, String bookingId);
    CreateCall create(UserBearer bearer, NewBooking booking, Contact contact);

    /** What the server stored on the confirmation card. {@code idempotencyKey} makes a repeated POST return the same booking. */
    record NewBooking(String idempotencyKey, String hotelId, String roomTypeId, LocalDate checkIn, LocalDate checkOut, int adults,
                      int children, int rooms, BigDecimal unitPrice, String cancellationPolicyVersion) {
        @Override public String toString() { return "NewBooking[redacted]"; }
    }
    /** Typed by the guest for one request: never stored, logged or returned. */
    record Contact(String name, String email, String phone) {
        @Override public String toString() { return "Contact[redacted]"; }
    }
    /** {@code value} only when {@link CreateStatus#CREATED}. */
    record CreateCall(CreateStatus status, CreatedBooking value) {
        public static CreateCall of(CreateStatus status) { return new CreateCall(status, null); }
    }
    /**
     * CREATED (201 with a valid shape), REJECTED (400), UNAUTHENTICATED (401), FORBIDDEN (403), KEY_RETIRED (409
     * IDEMPOTENCY_KEY_RETIRED), CONFLICT (other 409), BUSY (429, or never sent), UNKNOWN (anything else: the booking may exist).
     */
    enum CreateStatus { CREATED, REJECTED, UNAUTHENTICATED, FORBIDDEN, KEY_RETIRED, CONFLICT, BUSY, UNKNOWN }
    /** A created booking with exactly one room type. */
    record CreatedBooking(Booking booking, String roomTypeId, BigDecimal unitPrice, Instant holdExpiresAt) {
        @Override public String toString() { return "CreatedBooking[status=" + booking.status() + "]"; }
    }

    /** Typed outcome of one exchange. {@code value} only when {@link Status#OK}. */
    record Call<T>(Status status, T value) {
        public static <T> Call<T> of(Status status) { return new Call<>(status, null); }
        public boolean ok() { return status == Status.OK; }
    }
    /**
     * OK (2xx with a valid shape), UNAUTHENTICATED (401), FORBIDDEN (403), NOT_FOUND (404), REJECTED (400/409: the
     * business refused, nothing changed), TIMEOUT (no response in the deadline: outcome unknown for a write),
     * UNAVAILABLE (5xx, connection failure or saturation: unknown for a write), INVALID_RESPONSE (2xx with a bad shape).
     */
    enum Status { OK, UNAUTHENTICATED, FORBIDDEN, NOT_FOUND, REJECTED, TIMEOUT, UNAVAILABLE, INVALID_RESPONSE }

    /** Display projection of a BookingResponse. Money in VND as returned; never recomputed. */
    record Booking(String bookingId, String hotelId, String hotelName, String roomName, LocalDate checkIn, LocalDate checkOut,
                   int adults, int children, int rooms, String status, BigDecimal totalAmount, BigDecimal paidAmount,
                   String paymentMethod, boolean orderBacked) {
        @Override public String toString() { return "Booking[status=" + status + "]"; }
    }

    /** Projection of booking-service's cancellation preview (same decision as DELETE). */
    record CancellationPreview(String outcome, String reasonCode, BigDecimal refundAmount, String currency,
                               Instant freeCancellationUntil, Instant checkInAt, String policyVersion, boolean pointsReversal) {
        public static final Set<String> OUTCOMES = Set.of("CANCELLABLE_NO_CHARGE", "CANCELLABLE_FULL_REFUND_REQUEST", "REVIEW_REQUIRED",
                "NOT_CANCELLABLE", "ALREADY_CANCELLED", "RECONCILIATION_REQUIRED", "ORDER_BACKED");
        public boolean cancellable() { return outcome.startsWith("CANCELLABLE_"); }
        /** What must not change between the confirmation card and the DELETE: outcome, amount and deadline. */
        public String fingerprint() {
            return outcome + "|" + (refundAmount == null ? "-" : refundAmount.stripTrailingZeros().toPlainString()) + "|"
                    + (freeCancellationUntil == null ? "-" : freeCancellationUntil.toString());
        }
        @Override public String toString() { return "CancellationPreview[outcome=" + outcome + "]"; }
    }

    // ------------------------------------------------------------------ strict projections (shared with tests)
    Set<String> STATUSES = Set.of("PENDING", "PENDING_PAYMENT", "CONFIRMED", "CHECKED_IN", "CHECKED_OUT", "CANCELLED", "NO_SHOW");
    String UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

    static Booking booking(JsonNode n) {
        if (n == null || !n.isObject()) throw new IllegalArgumentException("shape");
        String id = text(n, "id", true), hotel = text(n, "hotelId", false), status = text(n, "status", true);
        if (!id.matches(UUID_PATTERN) || hotel != null && !hotel.matches(UUID_PATTERN) || !STATUSES.contains(status))
            throw new IllegalArgumentException("shape");
        LocalDate in = LocalDate.parse(text(n, "checkInDate", true)), out = LocalDate.parse(text(n, "checkOutDate", true));
        int rooms = 0; String roomName = null;
        var items = n.get("items");
        if (items != null && !items.isNull()) {
            if (!items.isArray() || items.size() > 20) throw new IllegalArgumentException("shape");
            for (var item : items) {
                var quantity = item.get("quantity");
                if (quantity == null || !quantity.isIntegralNumber() || quantity.intValue() < 1 || quantity.intValue() > 20) throw new IllegalArgumentException("shape");
                rooms += quantity.intValue();
                if (roomName == null) roomName = bounded(text(item, "roomTypeName", false));
            }
        }
        String mode = text(n, "bookingMode", false);
        return new Booking(id.toLowerCase(Locale.ROOT), hotel == null ? null : hotel.toLowerCase(Locale.ROOT), bounded(text(n, "hotelName", false)),
                roomName, in, out, count(n, "adults", 1), count(n, "children", 0), rooms, status,
                money(n, "totalAmount"), money(n, "paidAmount"), code(text(n, "paymentMethod", false)), "ORDER_BACKED".equals(mode));
    }

    static CreatedBooking created(JsonNode n) {
        var booking = booking(n);
        var items = n.get("items");
        if (booking.hotelId() == null || booking.totalAmount() == null || items == null || items.size() != 1) throw new IllegalArgumentException("shape");
        String room = text(items.get(0), "roomTypeId", true);
        var price = money(items.get(0), "unitPrice");
        if (!room.matches(UUID_PATTERN) || price == null) throw new IllegalArgumentException("shape");
        return new CreatedBooking(booking, room.toLowerCase(Locale.ROOT), price, instant(n, "holdExpiresAt"));
    }

    static CancellationPreview preview(JsonNode n) {
        if (n == null || !n.isObject()) throw new IllegalArgumentException("shape");
        String outcome = text(n, "outcome", true);
        if (!CancellationPreview.OUTCOMES.contains(outcome)) throw new IllegalArgumentException("shape");
        var refund = money(n, "refundAmount");
        if (outcome.equals("CANCELLABLE_FULL_REFUND_REQUEST") != (refund != null)) throw new IllegalArgumentException("shape");
        var points = n.get("pointsReversal");
        if (points != null && !points.isBoolean()) throw new IllegalArgumentException("shape");
        return new CancellationPreview(outcome, code(text(n, "reasonCode", false)), refund, code(text(n, "currency", false)),
                instant(n, "freeCancellationUntil"), instant(n, "checkInAt"), code(text(n, "policyVersion", false)),
                points != null && points.booleanValue());
    }

    private static String text(JsonNode n, String field, boolean required) {
        var v = n.get(field);
        if (v == null || v.isNull()) { if (required) throw new IllegalArgumentException("shape"); return null; }
        if (!v.isTextual()) throw new IllegalArgumentException("shape");
        return v.textValue();
    }
    private static String bounded(String value) {
        if (value == null) return null;
        if (value.length() > 200 || value.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT))
            throw new IllegalArgumentException("shape");
        return value;
    }
    private static String code(String value) {
        if (value == null) return null;
        if (!value.matches("[A-Z][A-Z0-9_]{0,63}")) throw new IllegalArgumentException("shape");
        return value;
    }
    private static int count(JsonNode n, String field, int min) {
        var v = n.get(field);
        if (v == null || v.isNull()) return min;
        if (!v.isIntegralNumber() || v.intValue() < 0 || v.intValue() > 200) throw new IllegalArgumentException("shape");
        return v.intValue();
    }
    private static BigDecimal money(JsonNode n, String field) {
        var v = n.get(field);
        if (v == null || v.isNull()) return null;
        if (!v.isNumber() || v.decimalValue().signum() < 0) throw new IllegalArgumentException("shape");
        return v.decimalValue();
    }
    private static Instant instant(JsonNode n, String field) {
        var value = text(n, field, false);
        return value == null ? null : Instant.parse(value);
    }
}
