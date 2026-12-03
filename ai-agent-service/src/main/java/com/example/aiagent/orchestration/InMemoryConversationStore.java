package com.example.aiagent.orchestration;

import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Single-process local fake-testing storage. Restart loses all sessions. Busy sessions are never evicted.
 * Owner metadata lives in the same entry as the state: creation, commit and expiry change both atomically.
 * Batch 10B.5C: per-conversation message ingress coordination (generation, active and at most one pending message) lives
 * under the same monitor and is removed together with the conversation; it is never consulted for authorization. */
public final class InMemoryConversationStore implements ConversationStore {
    /** Maximum concurrently live public conversations per authenticated owner (bounded memory per user). */
    public static final int OWNER_CAPACITY = 10;
    private record Entry(String owner, ConversationState state) {
        @Override public String toString() { return "ConversationEntry[owned=" + (owner != null) + "]"; }
    }
    /** Ordering state of one conversation. At most one active and one pending message ticket. */
    private static final class Coordination {
        long generation;
        MessageIngress active, pending;
    }
    private final Map<String, Entry> states = new HashMap<>();
    /** Busy conversation → token of the single open lease; only that lease can release it. */
    private final Map<String, Object> busy = new HashMap<>();
    private final Map<String, Coordination> ingress = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Duration ttl;
    private final int capacity;
    public InMemoryConversationStore(Clock clock) { this(clock, Duration.ofMinutes(30), 1000); }
    public InMemoryConversationStore(Clock clock, Duration ttl, int capacity) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofMinutes(30)) > 0 || capacity < 1 || capacity > 1000)
            throw new IllegalArgumentException("Unsafe state bounds");
        this.clock = clock; this.ttl = ttl; this.capacity = capacity;
    }
    private void expire() {
        states.entrySet().removeIf(e -> !busy.containsKey(e.getKey()) && !clock.instant().isBefore(e.getValue().state().expiresAt()));
        // Coordination never outlives its conversation (bounded by the 1000-entry state capacity).
        ingress.entrySet().removeIf(e -> !states.containsKey(e.getKey()) && !busy.containsKey(e.getKey()));
    }
    private long occupied() { return states.size() + busy.keySet().stream().filter(k -> !states.containsKey(k)).count(); }
    @Override public synchronized Optional<ConversationState> findById(String id) { expire(); return Optional.ofNullable(states.get(id)).map(Entry::state); }
    @Override public synchronized ConversationState create(String owner) {
        if (owner == null || owner.isBlank()) throw new IllegalArgumentException("Owner required");
        expire();
        if (occupied() >= capacity) throw new TurnBudget.Stop("SESSION_CAPACITY");
        if (states.values().stream().filter(e -> owner.equals(e.owner())).count() >= OWNER_CAPACITY) throw new TurnBudget.Stop("OWNER_CAPACITY");
        String id;
        do {
            var bytes = new byte[16]; random.nextBytes(bytes);
            id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); // 22 chars, 128-bit, server-generated
        } while (states.containsKey(id) || busy.containsKey(id) || ingress.containsKey(id));
        var state = new ConversationState(id, 0, 0, List.of(), SearchCriteriaState.empty(), List.of(), clock.instant(), clock.instant().plus(ttl));
        states.put(id, new Entry(owner, state));
        return state;
    }
    @Override public synchronized Optional<ConversationState> findOwned(String id, String owner) {
        expire();
        var entry = id == null || owner == null ? null : states.get(id);
        return entry != null && owner.equals(entry.owner()) ? Optional.of(entry.state()) : Optional.empty();
    }
    @Override public synchronized Lease begin(String id, long expectedRevision) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException("Invalid local conversation ID");
        expire();
        // Owned public conversations are reachable only through owner-checked admission.
        if (states.containsKey(id) && states.get(id).owner() != null) throw new TurnBudget.Stop("NOT_FOUND");
        return admit(id, null, expectedRevision, true, null);
    }
    @Override public synchronized Lease beginOwned(String id, String owner, long expectedRevision) {
        if (id == null || owner == null || !id.matches("[A-Za-z0-9_-]{1,100}")) throw new TurnBudget.Stop("NOT_FOUND");
        expire();
        var entry = states.get(id);
        if (entry == null || !owner.equals(entry.owner())) throw new TurnBudget.Stop("NOT_FOUND");
        // A trusted UI event never bypasses an admitted message that is waiting for the lease.
        var c = ingress.get(id);
        if (c != null && c.pending != null) throw new TurnBudget.Stop("SESSION_BUSY");
        return admit(id, owner, expectedRevision, false, null);
    }
    @Override public synchronized Lease beginOwnedMessage(String id, String owner, long expectedRevision, MessageIngress ticket) {
        if (id == null || owner == null || ticket == null || !id.matches("[A-Za-z0-9_-]{1,100}")) throw new TurnBudget.Stop("NOT_FOUND");
        expire();
        var entry = states.get(id);
        // Authority checks first: a foreign, missing, expired or stale request changes no ordering state.
        if (entry == null || !owner.equals(entry.owner())) throw new TurnBudget.Stop("NOT_FOUND");
        if (entry.state().revision() != expectedRevision) throw new TurnBudget.Stop("REVISION_CONFLICT");
        var c = ingress.computeIfAbsent(id, k -> new Coordination());
        if (c.generation == Long.MAX_VALUE) throw new TurnBudget.Stop("SESSION_CAPACITY"); // overflow: fail closed, never wrap
        ticket.admit(++c.generation);
        // Latest admissible message wins: older uncommitted message turns of this conversation are cancelled.
        if (c.pending != null) c.pending.supersede();
        if (c.active != null) c.active.supersede();
        c.pending = ticket;
        notifyAll();
        long deadline = System.nanoTime() + ticket.handoff().toNanos();
        boolean acquired = false;
        try {
            while (true) {
                if (ticket.superseded()) { ticket.event("SUPERSEDED_BEFORE_LEASE"); throw new TurnBudget.Stop("SUPERSEDED"); }
                expire();
                entry = states.get(id);
                if (entry == null || !owner.equals(entry.owner())) throw new TurnBudget.Stop("NOT_FOUND");
                if (!busy.containsKey(id)) break;
                long remaining = deadline - System.nanoTime();
                // The previous execution has not terminated cooperatively: its lease is never force-released.
                if (remaining <= 0) { ticket.event("HANDOFF_TIMEOUT"); throw new TurnBudget.Stop("SESSION_BUSY"); }
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
            // An older turn may have linearized its commit before this admission superseded it.
            if (entry.state().revision() != expectedRevision) throw new TurnBudget.Stop("REVISION_CONFLICT");
            var lease = admit(id, owner, expectedRevision, false, ticket);
            c.active = ticket; acquired = true; ticket.event("LEASE_ACQUIRED");
            return lease;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new TurnBudget.Stop("CANCELLED");
        } finally {
            if (c.pending == ticket) c.pending = null;
            if (!acquired) notifyAll();
        }
    }
    /** Package-private diagnostics for tests/evidence only (never exposed over HTTP): last assigned generation, pending flag. */
    synchronized long ingressGeneration(String id) { var c = ingress.get(id); return c == null ? 0 : c.generation; }
    synchronized boolean messagePending(String id) { var c = ingress.get(id); return c != null && c.pending != null; }
    synchronized int coordinationEntries() { return ingress.size(); }
    synchronized int conversationCount() { expire(); return states.size(); }
    private Lease admit(String id, String owner, long expectedRevision, boolean mayCreate, MessageIngress ticket) {
        if (busy.containsKey(id)) throw new TurnBudget.Stop("SESSION_BUSY");
        var existing = Optional.ofNullable(states.get(id)).map(Entry::state).orElse(null);
        if ((existing == null ? 0 : existing.revision()) != expectedRevision) throw new TurnBudget.Stop("REVISION_CONFLICT");
        if (existing == null && (!mayCreate || occupied() >= capacity))
            throw new TurnBudget.Stop(mayCreate ? "SESSION_CAPACITY" : "NOT_FOUND");
        var state = existing == null ? new ConversationState(id, 0, 0, List.of(), SearchCriteriaState.empty(), List.of(), clock.instant(), clock.instant().plus(ttl)) : existing;
        var token = new Object();
        busy.put(id, token);
        return new Lease() {
            private boolean closed, committed;
            @Override public ConversationState state() { return state; }
            @Override public void commit(ConversationState next) { commit(next, () -> false); }
            @Override public void commit(ConversationState next, java.util.function.BooleanSupplier cancelled) {
                synchronized (InMemoryConversationStore.this) {
                    // Linearization point: cancellation/supersession admission and the state write share the store monitor.
                    if (cancelled.getAsBoolean() || ticket != null && ticket.superseded()) {
                        if (ticket != null) ticket.event("COMMIT_REJECTED_CANCELLED");
                        throw new TurnBudget.Stop("CANCELLED");
                    }
                    if (closed || committed || busy.get(id) != token || !next.conversationId().equals(id) || next.revision() != expectedRevision + 1
                            || next.recentMessages().size() > 8 || next.evidence().size() > 24)
                        throw new TurnBudget.Stop("REVISION_CONFLICT");
                    // An ordered message turn never resurrects a conversation whose TTL elapsed during execution.
                    if (ticket != null && !clock.instant().isBefore(state.expiresAt())) {
                        ticket.event("COMMIT_REJECTED_EXPIRED"); throw new TurnBudget.Stop("EXPIRED");
                    }
                    // The owner is carried from admission, never from the next state or the caller.
                    states.put(id, new Entry(owner, new ConversationState(id, next.revision(), next.totalMessages(), next.recentMessages(), next.criteria(),
                            next.evidence(), clock.instant(), clock.instant().plus(ttl), next.selection(), next.resultSet(), next.confirmationEvents(), next.lastConfirmationAt(), next.pendingClarification())));
                    committed = true;
                    if (ticket != null) ticket.markCommitted();
                }
            }
            @Override public void close() {
                synchronized (InMemoryConversationStore.this) {
                    if (closed) return;
                    closed = true;
                    if (busy.get(id) == token) busy.remove(id); // an old lease never releases a newer one
                    var c = ingress.get(id);
                    if (ticket != null) { if (c != null && c.active == ticket) c.active = null; ticket.event("LEASE_RELEASED"); }
                    InMemoryConversationStore.this.notifyAll(); // wake a bounded pending message waiting for this lease
                }
            }
        };
    }
}
