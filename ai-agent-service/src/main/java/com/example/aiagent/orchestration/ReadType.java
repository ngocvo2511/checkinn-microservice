package com.example.aiagent.orchestration;

/**
 * Phase 7: closed set of typed READ commands a client may send without NLU ({@code POST .../reads}), and the HYBRID v3
 * question types that reuse the same path. A type never carries a target identity: the hotel/room comes only from the
 * current trusted selection or a current opaque reference. {@link #CANCELLATION_POLICY} needs no target (general policy).
 */
public enum ReadType {
    CANCELLATION_POLICY(PolicyExecutor.Intent.CANCELLATION),
    HOTEL_DETAIL(PolicyExecutor.Intent.DETAIL),
    ROOMS(PolicyExecutor.Intent.ROOMS),
    ROOM_DETAIL(PolicyExecutor.Intent.ROOM_DETAIL),
    REVIEWS(PolicyExecutor.Intent.REVIEWS),
    AVAILABILITY(PolicyExecutor.Intent.AVAILABILITY),
    /** Phase 8 personal READ (P01): the caller's own bookings, read with the caller's own bearer. No target. */
    MY_BOOKINGS(null),
    /** Phase 8 personal READ (P02): one booking card, by its opaque booking reference only. */
    BOOKING_DETAIL(null),
    /** Phase 8 (P02 + P03): the cancellation confirmation card for a booking reference. Needs write enabled; never writes. */
    CANCEL_PREVIEW(null),
    /** The confirmation card for a new booking of the selected or referenced room. Needs booking creation enabled; never writes. */
    BOOKING_PREVIEW(null);

    private final PolicyExecutor.Intent intent;
    ReadType(PolicyExecutor.Intent intent) { this.intent = intent; }
    public PolicyExecutor.Intent intent() { return intent; }
    /** A room is required for room detail and availability; a hotel (or a room's hotel) for the other targeted types. */
    public boolean needsRoom() { return this == ROOM_DETAIL || this == AVAILABILITY; }
    public boolean needsTarget() { return this != CANCELLATION_POLICY && this != MY_BOOKINGS; }
    /** Phase 8: personal booking commands, served by {@link PersonalBookingFlows} (never the public READ policy or a model). */
    public boolean personal() { return intent == null; }
}
