package com.example.aiagent.orchestration;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Phase 8 per-conversation personal booking state. Holds no credential: never the bearer token, user identity or contact
 * data. {@code bookings} maps the opaque booking references issued to this conversation to booking IDs of the caller (the
 * booking-service still decides access on every call). {@code pendingWrite} is the one server-issued card (a cancellation or a
 * new booking) awaiting confirmation; {@code receipts} record the outcome of each used confirmation ID so a repeated click never repeats the write.
 */
public record PersonalState(List<BookingRef> bookings, PendingWrite pendingWrite, List<WriteReceipt> receipts) {
    static final int MAX_BOOKINGS = 10;
    static final int MAX_RECEIPTS = 16;
    static final java.time.Duration REFERENCE_TTL = java.time.Duration.ofMinutes(10);
    static final java.time.Duration CONFIRMATION_TTL = java.time.Duration.ofMinutes(5);
    static final java.time.Duration BOOKING_TTL = java.time.Duration.ofMinutes(10);
    static final String CONFIRMATION_PATTERN = "cf_[A-Za-z0-9_-]{22}";

    public PersonalState {
        bookings = List.copyOf(bookings); receipts = List.copyOf(receipts);
        if (bookings.size() > MAX_BOOKINGS || receipts.size() > MAX_RECEIPTS) throw new IllegalArgumentException("Personal state bounds");
    }
    static PersonalState empty() { return new PersonalState(List.of(), null, List.of()); }
    static PersonalState of(PersonalState state) { return state == null ? empty() : state; }

    /** An issued booking reference: identity only (plus its binding inputs). */
    public record BookingRef(String bookingId, long issuedRevision, Instant expiresAt) {
        @Override public String toString() { return "BookingRef[revision=" + issuedRevision + "]"; }
    }

    /**
     * The cancellation offered on the confirmation card: the booking, what the user saw (fingerprint of outcome, refund amount
     * and free-cancellation deadline, plus the display values), the committed revision that carries it and its expiry.
     */
    public record PendingWrite(String confirmationId, String type, String bookingId, String fingerprint, long revision, Instant expiresAt,
                               String hotelName, String roomName, String checkIn, String checkOut, String outcome,
                               BigDecimal refundAmount, String currency, Instant freeCancellationUntil, NewBooking booking) {
        /** A cancellation card. */
        public PendingWrite(String confirmationId, String type, String bookingId, String fingerprint, long revision, Instant expiresAt,
                            String hotelName, String roomName, String checkIn, String checkOut, String outcome,
                            BigDecimal refundAmount, String currency, Instant freeCancellationUntil) {
            this(confirmationId, type, bookingId, fingerprint, revision, expiresAt, hotelName, roomName, checkIn, checkOut, outcome,
                    refundAmount, currency, freeCancellationUntil, null);
        }
        @Override public String toString() { return "PendingWrite[type=" + type + ", revision=" + revision + "]"; }
        boolean live(ConversationState state, Clock clock) {
            return revision == state.revision() && clock.instant().isBefore(expiresAt) && clock.instant().isBefore(state.expiresAt());
        }
    }

    /**
     * What the guest saw on a CREATE_BOOKING card, and the key that lets booking-service recognise a repeated POST of it. The key
     * stays here: no response, log line or metric carries it. A card reissued after BUSY or UNKNOWN keeps this content unchanged.
     * {@code unresolved}: an earlier POST of this key had an unknown outcome, so a booking may exist.
     */
    public record NewBooking(String idempotencyKey, String hotelId, String roomTypeId, int adults, int children, int rooms, int nights,
                             BigDecimal unitPrice, BigDecimal totalAmount, String policyVersion, String checkInTime, String timeZone,
                             int freeCancellationHours, String existingBooking, boolean unresolved) {
        NewBooking asUnresolved() {
            return new NewBooking(idempotencyKey, hotelId, roomTypeId, adults, children, rooms, nights, unitPrice, totalAmount, policyVersion,
                    checkInTime, timeZone, freeCancellationHours, existingBooking, true);
        }
        @Override public String toString() { return "NewBooking[redacted]"; }
    }

    /** Outcome of a used confirmation ID (never retried; replayed as is). {@code bookingId}, {@code holdExpiresAt}: a created booking. */
    public record WriteReceipt(String confirmationId, String type, String outcome, BigDecimal refundAmount, String currency, Instant at,
                               String bookingId, Instant holdExpiresAt) {
        public WriteReceipt(String confirmationId, String type, String outcome, BigDecimal refundAmount, String currency, Instant at) {
            this(confirmationId, type, outcome, refundAmount, currency, at, null, null);
        }
        @Override public String toString() { return "WriteReceipt[type=" + type + ", outcome=" + outcome + "]"; }
    }

    static String reference(String conversationId, BookingRef ref) {
        return PublicAgentView.reference("BOOKING", conversationId, Long.toString(ref.issuedRevision()), ref.expiresAt().toString(), ref.bookingId());
    }
    /** The booking ID of a live reference of this conversation, or empty (unknown, expired, foreign or stale). */
    Optional<String> resolve(ConversationState state, String reference, Clock clock) {
        if (reference == null || !reference.matches(PublicAgentView.REFERENCE_PATTERN)) return Optional.empty();
        var matches = bookings.stream().filter(r -> clock.instant().isBefore(r.expiresAt()) && clock.instant().isBefore(state.expiresAt())
                && reference(state.conversationId(), r).equals(reference)).toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst().bookingId()) : Optional.empty();
    }
    String referenceFor(String conversationId, String bookingId, Clock clock) {
        return bookings.stream().filter(r -> r.bookingId().equals(bookingId) && clock.instant().isBefore(r.expiresAt()))
                .map(r -> reference(conversationId, r)).findFirst().orElse(null);
    }
    Optional<WriteReceipt> receipt(String confirmationId) {
        return receipts.stream().filter(r -> r.confirmationId().equals(confirmationId)).findFirst();
    }
    PersonalState withBookings(List<BookingRef> next) { return new PersonalState(next, pendingWrite, receipts); }
    PersonalState withPending(PendingWrite next) { return new PersonalState(bookings, next, receipts); }
    PersonalState withReceipt(WriteReceipt receipt) {
        var next = new ArrayList<>(receipts); next.add(receipt);
        while (next.size() > MAX_RECEIPTS) next.removeFirst();
        return new PersonalState(bookings, null, next);
    }
    @Override public String toString() { return "PersonalState[bookings=" + bookings.size() + ", pending=" + (pendingWrite != null) + "]"; }
}
