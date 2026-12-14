package com.example.aiagent.orchestration;

import java.util.Optional;

/** Future storage implementations must preserve exclusive turn admission and optimistic commit semantics. */
public interface ConversationStore {
    Optional<ConversationState> findById(String id);
    Lease begin(String id, long expectedRevision);
    /**
     * Owned public conversations. The owner is the verified authenticated subject, bound atomically with the state at
     * creation; it is never transferred, reassigned or adopted. Defaults fail closed for stores without ownership.
     */
    default ConversationState create(String owner) { throw new TurnBudget.Stop("SESSION_CAPACITY"); }
    /** Missing, expired and foreign conversations are indistinguishable. Never auto-creates. */
    default Optional<ConversationState> findOwned(String id, String owner) { return Optional.empty(); }
    /** Owner-checked admission: missing/foreign/expired is NOT_FOUND before busy/revision checks; never auto-creates. */
    default Lease beginOwned(String id, String owner, long expectedRevision) { throw new TurnBudget.Stop("NOT_FOUND"); }
    /**
     * Phase 9: the owner closes a conversation and frees its slot at once. Atomic with the owner check: true = the state and
     * its index entries are gone; false = missing, foreign or expired (indistinguishable, nothing changed). A turn in flight
     * (lease held, or a message waiting for it) is never interrupted: {@code SESSION_BUSY}, nothing changed. A store failure
     * is {@link ConversationStoreUnavailable}. Defaults fail closed for stores without ownership.
     */
    default boolean deleteOwned(String id, String owner) { return false; }
    /**
     * Batch 10B.5C authenticated ordered ingress for owner message turns. Owner/revision are re-checked before the store
     * assigns the next ingress generation; admission supersedes the active and pending uncommitted message turns of the same
     * conversation, then waits at most {@link MessageIngress#handoff()} for the lease. Rejected requests change no ordering
     * state. The lease commit fails if the ingress was superseded first. Defaults fail closed for stores without ordering.
     */
    default Lease beginOwnedMessage(String id, String owner, long expectedRevision, MessageIngress ingress) { throw new TurnBudget.Stop("NOT_FOUND"); }
    interface Lease extends AutoCloseable {
        ConversationState state();
        void commit(ConversationState state);
        /**
         * Commit admission for cancellable turns: a cancellation visible when admission is checked prevents the commit.
         * Implementations should check inside their commit critical section; a commit that has linearized is never undone.
         */
        default void commit(ConversationState state, java.util.function.BooleanSupplier cancelled) {
            if (cancelled.getAsBoolean()) throw new TurnBudget.Stop("CANCELLED");
            commit(state);
        }
        @Override void close();
    }
}
