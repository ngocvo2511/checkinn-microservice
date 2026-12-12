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
    AVAILABILITY(PolicyExecutor.Intent.AVAILABILITY);

    private final PolicyExecutor.Intent intent;
    ReadType(PolicyExecutor.Intent intent) { this.intent = intent; }
    public PolicyExecutor.Intent intent() { return intent; }
    /** A room is required for room detail and availability; a hotel (or a room's hotel) for the other targeted types. */
    public boolean needsRoom() { return this == ROOM_DETAIL || this == AVAILABILITY; }
    public boolean needsTarget() { return this != CANCELLATION_POLICY; }
}
