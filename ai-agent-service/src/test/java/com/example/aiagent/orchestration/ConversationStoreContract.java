package com.example.aiagent.orchestration;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 5 shared store contract: the same cases run against {@link InMemoryConversationStore} (always), the Redis store
 * over the offline script emulator (always) and the Redis store over a real loopback Redis (opt-in).
 */
abstract class ConversationStoreContract {
    static final String A = "aaaaaaaa-0000-4000-8000-00000000000a", B = "bbbbbbbb-0000-4000-8000-00000000000b";
    final OrchestrationTest.MutableClock clock = new OrchestrationTest.MutableClock();
    final ExecutorService pool = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory());
    ConversationStore store;

    /** A store over a fresh, empty backend; total capacity as given. */
    abstract ConversationStore freshStore(int capacity);
    abstract long generation(ConversationStore store, String id);
    abstract boolean pending(ConversationStore store, String id);

    @BeforeEach void openStore() { store = freshStore(1000); }
    @AfterEach void stopPool() { pool.shutdownNow(); }

    static ConversationState next(ConversationState s, String marker) {
        return new ConversationState(s.conversationId(), s.revision() + 1, s.totalMessages() + 2,
                List.of(new ConversationState.Message(true, "Yêu cầu READ: SEARCH"), new ConversationState.Message(false, marker)),
                s.criteria(), s.evidence(), s.lastActivity(), s.expiresAt(), s.selection(), s.resultSet(), s.confirmationEvents(),
                s.lastConfirmationAt(), s.pendingClarification());
    }
    static void stop(ThrowableAssert.ThrowingCallable call, String category) {
        assertThatThrownBy(call).isInstanceOfSatisfying(TurnBudget.Stop.class, s -> assertThat(s.category()).isEqualTo(category));
    }
    static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) { assertThat(System.nanoTime()).as("condition").isLessThan(deadline); Thread.sleep(5); }
    }
    static String lastText(ConversationState s) { return s.recentMessages().getLast().text(); }

    /**
     * Phase 9B: the owner's {@code GET /{id}} history is the stored text, masked, oldest first, at most eight lines, and
     * every store gives the same list (the in-memory store keeps raw text; the view masks it as the Redis store does).
     */
    @Test void theGetHistoryIsTheSameMaskedBoundedListInEveryStore() {
        var created = store.create(A);
        String id = created.conversationId();
        assertThat(PublicAgentView.withHistory(PublicAgentView.snapshot(created, "SNAPSHOT", clock), created).history()).isEmpty();
        var lines = new ArrayList<ConversationState.Message>();
        lines.add(new ConversationState.Message(true, "Gọi 0901 234 567 hoặc mail khach.test@example.invalid"));
        for (int i = 1; i < 8; i++) lines.add(new ConversationState.Message(i % 2 == 0, "dòng " + i));
        try (var lease = store.beginOwned(id, A, 0)) {
            var s = lease.state();
            lease.commit(new ConversationState(id, 1, 8, lines, s.criteria(), s.evidence(), s.lastActivity(), s.expiresAt()));
        }
        var stored = store.findOwned(id, A).orElseThrow();
        var history = PublicAgentView.withHistory(PublicAgentView.snapshot(stored, "SNAPSHOT", clock), stored).history();
        assertThat(history).hasSize(8);
        assertThat(history.getFirst()).isEqualTo(new PublicAgentView.HistoryEntry("USER", "Gọi [SĐT] hoặc mail [EMAIL]"));
        assertThat(history.get(1)).isEqualTo(new PublicAgentView.HistoryEntry("ASSISTANT", "dòng 1"));
        assertThat(history.getLast()).isEqualTo(new PublicAgentView.HistoryEntry("ASSISTANT", "dòng 7"));
        assertThat(String.join("\n", history.stream().map(PublicAgentView.HistoryEntry::text).toList())).doesNotContain("0901", "example.invalid");
        assertThat(store.findOwned(id, B)).isEmpty();
    }

    @Test void createdConversationIsReadableOnlyByItsOwner() {
        var created = store.create(A);
        assertThat(created.conversationId()).matches("[A-Za-z0-9_-]{22}");
        assertThat(created.revision()).isZero();
        assertThat(created.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
        assertThat(store.findOwned(created.conversationId(), A)).get().extracting(ConversationState::revision).isEqualTo(0L);
        assertThat(store.findOwned(created.conversationId(), B)).isEmpty();
        assertThatThrownBy(() -> store.create(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void unknownForeignMalformedAndExpiredConversationsAreAllNotFound() {
        String id = store.create(A).conversationId();
        for (String unknown : List.of("AAAAAAAAAAAAAAAAAAAAAA", "../../auth:x", "", "x".repeat(101))) {
            assertThat(store.findOwned(unknown, A)).isEmpty();
            stop(() -> store.beginOwned(unknown, A, 0), "NOT_FOUND");
            stop(() -> store.beginOwnedMessage(unknown, A, 0, new MessageIngress(Duration.ofMillis(100))), "NOT_FOUND");
        }
        stop(() -> store.beginOwned(id, B, 0), "NOT_FOUND");
        stop(() -> store.beginOwnedMessage(id, B, 0, new MessageIngress(Duration.ofMillis(100))), "NOT_FOUND");
        stop(() -> store.beginOwned(id, null, 0), "NOT_FOUND");
        clock.advance(Duration.ofMinutes(30));
        assertThat(store.findOwned(id, A)).isEmpty();
        stop(() -> store.beginOwned(id, A, 0), "NOT_FOUND");
        stop(() -> store.beginOwnedMessage(id, A, 0, new MessageIngress(Duration.ofMillis(100))), "NOT_FOUND");
    }

    @Test void ownerCapacityIsTenLiveConversationsPerOwner() {
        for (int i = 0; i < InMemoryConversationStore.OWNER_CAPACITY; i++) store.create(A);
        stop(() -> store.create(A), "OWNER_CAPACITY");
        assertThat(store.create(B).conversationId()).isNotBlank(); // another owner is unaffected
        clock.advance(Duration.ofMinutes(31)); // expired conversations free the owner's slots
        assertThat(store.create(A).conversationId()).isNotBlank();
    }

    @Test void totalCapacityIsBounded() {
        store = freshStore(3);
        store.create(A); store.create(B); store.create("cccccccc-0000-4000-8000-00000000000c");
        stop(() -> store.create("dddddddd-0000-4000-8000-00000000000d"), "SESSION_CAPACITY");
        clock.advance(Duration.ofMinutes(31));
        assertThat(store.create(A).conversationId()).isNotBlank();
    }

    @Test void staleRevisionIsARevisionConflict() {
        String id = store.create(A).conversationId();
        stop(() -> store.beginOwned(id, A, 1), "REVISION_CONFLICT");
        stop(() -> store.beginOwnedMessage(id, A, 1, new MessageIngress(Duration.ofMillis(100))), "REVISION_CONFLICT");
        assertThat(generation(store, id)).isZero(); // a rejected request never touches ordering state
    }

    @Test void anOpenLeaseMakesTheConversationBusyButForeignCallersStillSeeNotFound() {
        String id = store.create(A).conversationId();
        var lease = store.beginOwned(id, A, 0);
        stop(() -> store.beginOwned(id, A, 0), "SESSION_BUSY");
        stop(() -> store.beginOwned(id, B, 0), "NOT_FOUND"); // owner is checked before busy
        lease.close();
        store.beginOwned(id, A, 0).close();
    }

    @Test void commitAdvancesTheRevisionOnceAndRejectsInadmissibleStates() {
        String id = store.create(A).conversationId();
        var lease = store.beginOwned(id, A, 0);
        var s = lease.state();
        stop(() -> lease.commit(new ConversationState(id, 2, 0, List.of(), s.criteria(), List.of(), s.lastActivity(), s.expiresAt())), "REVISION_CONFLICT");
        var nine = new ArrayList<ConversationState.Message>();
        for (int i = 0; i < 9; i++) nine.add(new ConversationState.Message(i % 2 == 0, "m" + i));
        stop(() -> lease.commit(new ConversationState(id, 1, 9, nine, s.criteria(), List.of(), s.lastActivity(), s.expiresAt())), "REVISION_CONFLICT");
        lease.commit(next(s, "first"));
        stop(() -> lease.commit(next(s, "again")), "REVISION_CONFLICT");
        lease.close();
        var stored = store.findOwned(id, A).orElseThrow();
        assertThat(stored.revision()).isEqualTo(1); assertThat(lastText(stored)).isEqualTo("first");
        stop(() -> lease.commit(next(s, "after close")), "REVISION_CONFLICT");
        stop(() -> store.beginOwned(id, A, 0), "REVISION_CONFLICT");
    }

    @Test void aCancelledCommitWritesNothing() {
        String id = store.create(A).conversationId();
        try (var lease = store.beginOwned(id, A, 0)) {
            stop(() -> lease.commit(next(lease.state(), "cancelled"), () -> true), "CANCELLED");
        }
        assertThat(store.findOwned(id, A).orElseThrow().revision()).isZero();
    }

    @Test void theTtlSlidesOnEveryCommit() {
        String id = store.create(A).conversationId();
        clock.advance(Duration.ofMinutes(20));
        try (var lease = store.beginOwned(id, A, 0)) { lease.commit(next(lease.state(), "slide")); }
        assertThat(store.findOwned(id, A).orElseThrow().expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
        clock.advance(Duration.ofMinutes(20)); // 40 min after creation, 20 after the last commit
        assertThat(store.findOwned(id, A)).isPresent();
        clock.advance(Duration.ofMinutes(10));
        assertThat(store.findOwned(id, A)).isEmpty();
    }

    @Test void aBusyConversationDoesNotExpireMidTurn() {
        String id = store.create(A).conversationId();
        var lease = store.beginOwned(id, A, 0);
        clock.advance(Duration.ofMinutes(31));
        assertThat(store.findOwned(id, A)).isPresent(); // never evicted while a lease is open
        lease.commit(next(lease.state(), "late"));
        lease.close();
        assertThat(store.findOwned(id, A).orElseThrow().revision()).isEqualTo(1);
        // An ordered message turn, however, never resurrects a conversation whose TTL elapsed during execution.
        var ticket = new MessageIngress(Duration.ofSeconds(1));
        var message = store.beginOwnedMessage(id, A, 1, ticket);
        clock.advance(Duration.ofMinutes(31));
        stop(() -> message.commit(next(message.state(), "expired")), "EXPIRED");
        message.close();
        assertThat(store.findOwned(id, A)).isEmpty();
    }

    @Test void sequentialMessagesGetIncreasingServerGenerations() {
        String id = store.create(A).conversationId();
        var first = new MessageIngress(Duration.ofSeconds(1));
        try (var lease = store.beginOwnedMessage(id, A, 0, first)) { lease.commit(next(lease.state(), "one")); }
        var second = new MessageIngress(Duration.ofSeconds(1));
        try (var lease = store.beginOwnedMessage(id, A, 1, second)) { lease.commit(next(lease.state(), "two")); }
        assertThat(first.generation()).isEqualTo(1); assertThat(second.generation()).isEqualTo(2);
        assertThat(first.committed()).isTrue(); assertThat(second.committed()).isTrue();
        assertThat(generation(store, id)).isEqualTo(2);
        assertThat(store.findOwned(id, A).orElseThrow().revision()).isEqualTo(2);
        assertThatThrownBy(() -> store.beginOwnedMessage(id, A, 2, first)).isInstanceOf(IllegalStateException.class); // single use
    }

    @Test void aNewerMessageSupersedesTheActiveTurnAndTakesTheLeaseAfterItCloses() throws Exception {
        String id = store.create(A).conversationId();
        var t1 = new MessageIngress(Duration.ofSeconds(5));
        var l1 = store.beginOwnedMessage(id, A, 0, t1);
        var t2 = new MessageIngress(Duration.ofSeconds(5));
        var f2 = pool.submit(() -> store.beginOwnedMessage(id, A, 0, t2));
        await(() -> pending(store, id));
        assertThat(t1.superseded()).isTrue();
        stop(() -> l1.commit(next(l1.state(), "old")), "CANCELLED");
        assertThat(store.findOwned(id, A).orElseThrow().revision()).isZero();
        l1.close();
        try (var l2 = f2.get(10, TimeUnit.SECONDS)) {
            assertThat(t2.generation()).isEqualTo(2);
            l2.commit(next(l2.state(), "new"));
        }
        assertThat(lastText(store.findOwned(id, A).orElseThrow())).isEqualTo("new");
        assertThat(t1.events()).contains("COMMIT_REJECTED_CANCELLED", "LEASE_RELEASED");
        assertThat(pending(store, id)).isFalse();
    }

    @Test void aPendingMessageIsSupersededByANewerOneBeforeItsLease() throws Exception {
        String id = store.create(A).conversationId();
        var held = store.beginOwned(id, A, 0);
        var t2 = new MessageIngress(Duration.ofSeconds(5));
        var f2 = pool.submit(() -> store.beginOwnedMessage(id, A, 0, t2));
        await(() -> pending(store, id));
        var t3 = new MessageIngress(Duration.ofSeconds(5));
        var f3 = pool.submit(() -> store.beginOwnedMessage(id, A, 0, t3));
        assertThatThrownBy(() -> f2.get(10, TimeUnit.SECONDS)).isInstanceOfSatisfying(ExecutionException.class,
                e -> assertThat(e.getCause()).isInstanceOfSatisfying(TurnBudget.Stop.class, s -> assertThat(s.category()).isEqualTo("SUPERSEDED")));
        held.close();
        try (var l3 = f3.get(10, TimeUnit.SECONDS)) { l3.commit(next(l3.state(), "third")); }
        assertThat(t3.generation()).isEqualTo(2); assertThat(t2.events()).contains("SUPERSEDED_BEFORE_LEASE");
        assertThat(lastText(store.findOwned(id, A).orElseThrow())).isEqualTo("third");
    }

    @Test void theHandoffWaitIsBoundedAndALeaseIsNeverForceReleased() {
        String id = store.create(A).conversationId();
        var held = store.beginOwned(id, A, 0);
        var ticket = new MessageIngress(Duration.ofMillis(300));
        long started = System.nanoTime();
        stop(() -> store.beginOwnedMessage(id, A, 0, ticket), "SESSION_BUSY");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isBetween(Duration.ofMillis(250), Duration.ofSeconds(5));
        assertThat(ticket.events()).contains("HANDOFF_TIMEOUT");
        stop(() -> store.beginOwned(id, A, 0), "SESSION_BUSY"); // still held
        held.close();
        store.beginOwned(id, A, 0).close();
    }

    @Test void aPendingMessageBlocksTrustedUiAdmission() throws Exception {
        String id = store.create(A).conversationId();
        var held = store.beginOwned(id, A, 0);
        var ticket = new MessageIngress(Duration.ofSeconds(5));
        var f = pool.submit(() -> store.beginOwnedMessage(id, A, 0, ticket));
        await(() -> pending(store, id));
        held.close();
        assertThatThrownBy(() -> store.beginOwned(id, A, 0)).isInstanceOf(TurnBudget.Stop.class);
        try (var lease = f.get(10, TimeUnit.SECONDS)) { lease.commit(next(lease.state(), "message")); }
        assertThat(store.findOwned(id, A).orElseThrow().revision()).isEqualTo(1);
    }

    @Test void anOldLeaseCloseNeverReleasesANewerLease() {
        String id = store.create(A).conversationId();
        var l1 = store.beginOwned(id, A, 0); l1.close();
        var l2 = store.beginOwned(id, A, 0);
        l1.close(); // double close of an old lease
        stop(() -> store.beginOwned(id, A, 0), "SESSION_BUSY");
        l2.close();
        store.beginOwned(id, A, 0).close();
    }

    @Test void conversationsDoNotBlockEachOther() {
        String a = store.create(A).conversationId(), b = store.create(B).conversationId();
        try (var held = store.beginOwned(a, A, 0); var other = store.beginOwned(b, B, 0)) {
            other.commit(next(other.state(), "b"));
            assertThat(held.state().conversationId()).isEqualTo(a);
        }
        assertThat(store.findOwned(b, B).orElseThrow().revision()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ Phase 9: owner delete
    @Test void theOwnerDeletesAConversationAndItsSlotIsFreeAtOnce() {
        var ids = new ArrayList<String>();
        for (int i = 0; i < InMemoryConversationStore.OWNER_CAPACITY; i++) ids.add(store.create(A).conversationId());
        stop(() -> store.create(A), "OWNER_CAPACITY");
        String gone = ids.getFirst();
        assertThat(store.deleteOwned(gone, A)).isTrue();
        assertThat(store.findOwned(gone, A)).isEmpty();
        assertThat(store.findById(gone)).isEmpty();
        stop(() -> store.beginOwned(gone, A, 0), "NOT_FOUND");
        stop(() -> store.beginOwnedMessage(gone, A, 0, new MessageIngress(Duration.ofMillis(100))), "NOT_FOUND");
        assertThat(store.create(A).conversationId()).isNotBlank(); // the 11th live one after closing one of ten
        stop(() -> store.create(A), "OWNER_CAPACITY");
        assertThat(store.deleteOwned(gone, A)).isFalse(); // second delete: not found, never an error
        for (String other : ids.subList(1, ids.size())) assertThat(store.findOwned(other, A)).isPresent();
    }

    @Test void deleteFreesTheGlobalSlotToo() {
        store = freshStore(2);
        String a = store.create(A).conversationId();
        store.create(B);
        stop(() -> store.create("cccccccc-0000-4000-8000-00000000000c"), "SESSION_CAPACITY");
        assertThat(store.deleteOwned(a, A)).isTrue();
        assertThat(store.create("cccccccc-0000-4000-8000-00000000000c").conversationId()).isNotBlank();
    }

    @Test void foreignUnknownMalformedAndExpiredDeletesAreNotFoundAndChangeNothing() {
        String id = store.create(A).conversationId();
        assertThat(store.deleteOwned(id, B)).isFalse();
        assertThat(store.deleteOwned(id, null)).isFalse();
        for (String unknown : List.of("AAAAAAAAAAAAAAAAAAAAAA", "../../auth:x", "", "x".repeat(101))) assertThat(store.deleteOwned(unknown, A)).isFalse();
        assertThat(store.findOwned(id, A)).isPresent();
        try (var lease = store.beginOwned(id, A, 0)) { lease.commit(next(lease.state(), "still here")); }
        clock.advance(Duration.ofMinutes(30));
        assertThat(store.deleteOwned(id, A)).isFalse();
    }

    @Test void aTurnInFlightIsNeverDeletedAndCommitsNormally() throws Exception {
        String id = store.create(A).conversationId();
        var lease = store.beginOwned(id, A, 0);
        stop(() -> store.deleteOwned(id, A), "SESSION_BUSY");
        assertThat(store.deleteOwned(id, B)).isFalse(); // owner is checked before busy
        lease.commit(next(lease.state(), "kept"));
        lease.close();
        assertThat(lastText(store.findOwned(id, A).orElseThrow())).isEqualTo("kept");
        // A message waiting for the lease also blocks the delete.
        var held = store.beginOwned(id, A, 1);
        var ticket = new MessageIngress(Duration.ofSeconds(5));
        var f = pool.submit(() -> store.beginOwnedMessage(id, A, 1, ticket));
        await(() -> pending(store, id));
        held.close();
        try (var message = f.get(10, TimeUnit.SECONDS)) {
            stop(() -> store.deleteOwned(id, A), "SESSION_BUSY");
            message.commit(next(message.state(), "message"));
        }
        assertThat(store.deleteOwned(id, A)).isTrue();
        assertThat(store.findOwned(id, A)).isEmpty();
    }
}
