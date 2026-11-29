package com.example.aiagent.orchestration;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Batch 10B.5C: ticket for one authenticated public message request. It is created by the application boundary only after
 * JWT, Redis session, role, body and owner/revision checks succeeded, and it gains authority only when the store admits it.
 * The ingress generation is server-assigned per conversation (admission order, never client-supplied). Supersession and
 * commit both run under the store monitor, so exactly one of "superseded" and "committed" can win.
 * Holds no owner identity, message text, credential or model output.
 */
public final class MessageIngress {
    /** Upper bound for waiting while the previous turn of the same conversation terminates cooperatively. */
    static final Duration MAX_HANDOFF = Duration.ofSeconds(10);
    private static final int MAX_EVENTS = 16;
    private final AtomicBoolean cancellation = new AtomicBoolean();
    private final Duration handoff;
    private final List<String> events = new ArrayList<>();
    private volatile long generation;
    private volatile boolean superseded, committed;

    public MessageIngress(Duration handoff) {
        if (handoff == null || handoff.isNegative() || handoff.compareTo(MAX_HANDOFF) > 0) throw new IllegalArgumentException("Unsafe handoff bound");
        this.handoff = handoff;
    }
    /** Shared with the turn budget, model polling and READ polling; set only by supersession. */
    AtomicBoolean cancellation() { return cancellation; }
    Duration handoff() { return handoff; }
    /** Server-assigned admission order within the conversation; 0 = not admitted. */
    public long generation() { return generation; }
    public boolean superseded() { return superseded; }
    public boolean committed() { return committed; }
    /** Bounded lifecycle trace for evidence (categories only). */
    public synchronized List<String> events() { return List.copyOf(events); }

    // ---- Store-only transitions (called under the store monitor). ----
    void admit(long generation) {
        if (this.generation != 0) throw new IllegalStateException("Ingress reused");
        this.generation = generation; event("ADMITTED");
    }
    /** A committed turn has linearized and is never superseded or rolled back. */
    boolean supersede() {
        if (committed || superseded) return false;
        superseded = true; cancellation.set(true); event("SUPERSEDED_CANCELLATION_REQUESTED");
        return true;
    }
    void markCommitted() { committed = true; event("COMMITTED"); }
    synchronized void event(String category) { if (events.size() < MAX_EVENTS) events.add(category); }
    @Override public String toString() { return "MessageIngress[generation=" + generation + "]"; }
}
