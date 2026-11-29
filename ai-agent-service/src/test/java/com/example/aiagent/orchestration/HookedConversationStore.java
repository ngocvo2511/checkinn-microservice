package com.example.aiagent.orchestration;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Batch 10B.5C test-only delegating store: pauses a lease's commit right before (or right after) the real store's commit
 * linearization point, so commit/supersession races are deterministic (latches, no sleeps). Never a production bean and
 * never an endpoint; all authority, ordering and commit checks stay in the delegate.
 */
final class HookedConversationStore implements ConversationStore {
    /** Runs on the committing thread outside the store monitor; null = no pause. */
    static volatile Runnable beforeCommit, afterCommit;
    /** Every message ticket the application admitted through this store (lifecycle evidence; categories only). */
    static final java.util.List<MessageIngress> TICKETS = new java.util.concurrent.CopyOnWriteArrayList<>();
    static void clearHooks() { beforeCommit = null; afterCommit = null; }
    private final ConversationStore delegate;
    HookedConversationStore(ConversationStore delegate) { this.delegate = delegate; }

    @Override public Optional<ConversationState> findById(String id) { return delegate.findById(id); }
    @Override public ConversationState create(String owner) { return delegate.create(owner); }
    @Override public Optional<ConversationState> findOwned(String id, String owner) { return delegate.findOwned(id, owner); }
    @Override public Lease begin(String id, long expectedRevision) { return hooked(delegate.begin(id, expectedRevision)); }
    @Override public Lease beginOwned(String id, String owner, long expectedRevision) { return hooked(delegate.beginOwned(id, owner, expectedRevision)); }
    @Override public Lease beginOwnedMessage(String id, String owner, long expectedRevision, MessageIngress ingress) {
        TICKETS.add(ingress);
        return hooked(delegate.beginOwnedMessage(id, owner, expectedRevision, ingress));
    }
    private static Lease hooked(Lease lease) {
        return new Lease() {
            @Override public ConversationState state() { return lease.state(); }
            @Override public void commit(ConversationState state) { commit(state, () -> false); }
            @Override public void commit(ConversationState state, BooleanSupplier cancelled) {
                var before = beforeCommit; if (before != null) { beforeCommit = null; before.run(); }
                lease.commit(state, cancelled);
                var after = afterCommit; if (after != null) { afterCommit = null; after.run(); }
            }
            @Override public void close() { lease.close(); }
        };
    }
}
