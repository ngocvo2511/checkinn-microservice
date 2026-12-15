package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Batch 10B.5C deterministic ordering/supersession/commit-race controls at the application boundary (actual store,
 * orchestrator, NLU, policy, loopback READ, grounding). Races are created with latches and commit hooks, never sleeps;
 * polling below only waits for an already-forced state. HTTP/Gateway/JWT paths are covered by the opt-in Gateway E2E.
 */
class OrderedIngressTest {
    static final String A = USERS.get("A"), B = USERS.get("B");
    IngressStore inner; ConversationStore store; AgentOrchestrator agent; PublicAgentApplication app; ToolRegistry registry;
    final ExecutorService pool = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory());
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @BeforeEach void start() {
        reset(); HookedConversationStore.clearHooks(); CLOCK.advance(Duration.ofHours(1));
        inner = newInner(); store = new HookedConversationStore(inner.store());
        var limits = OrchestrationTest.limits();
        registry = new ToolRegistry(true, URI.create("http://127.0.0.1:" + SERVER.getAddress().getPort()), Duration.ofSeconds(1), Duration.ofSeconds(5), CLOCK);
        agent = new AgentOrchestrator(limits, (request, control) -> {
            MODEL_CALLS.incrementAndGet(); throw new AssertionError("READ path must not call the model");
        }, registry, store, CLOCK, meters);
        app = new PublicAgentApplication(limits, agent, store, CLOCK);
    }
    @AfterEach void stop() throws Exception {
        var release = gateRelease; if (release != null) release.countDown();
        HookedConversationStore.clearHooks(); pool.shutdownNow(); agent.close(); registry.close(); meters.close(); reset();
    }

    /**
     * Phase 5: the store under test plus its package-private ordering diagnostics. In memory here; subclasses run every
     * case unchanged against the Redis store (offline emulator, and opt-in real Redis).
     */
    interface IngressStore {
        ConversationStore store();
        Optional<ConversationState> findById(String id);
        long ingressGeneration(String id);
        boolean messagePending(String id);
        int coordinationEntries();
        static IngressStore of(InMemoryConversationStore s) {
            return new IngressStore() {
                public ConversationStore store() { return s; }
                public Optional<ConversationState> findById(String id) { return s.findById(id); }
                public long ingressGeneration(String id) { return s.ingressGeneration(id); }
                public boolean messagePending(String id) { return s.messagePending(id); }
                public int coordinationEntries() { return s.coordinationEntries(); }
            };
        }
        static IngressStore of(RedisConversationStore s) {
            return new IngressStore() {
                public ConversationStore store() { return s; }
                public Optional<ConversationState> findById(String id) { return s.findById(id); }
                public long ingressGeneration(String id) { return s.ingressGeneration(id); }
                public boolean messagePending(String id) { return s.messagePending(id); }
                public int coordinationEntries() { return s.coordinationEntries(); }
            };
        }
    }
    IngressStore newInner() { return IngressStore.of(new InMemoryConversationStore(CLOCK)); }

    Future<Object> send(String owner, String id, long revision, String text) {
        return pool.submit(() -> { try { return app.message(owner, id, revision, text); } catch (PublicAgentApplication.Rejected r) { return r.reason(); } });
    }
    static Object outcome(Future<Object> f) throws Exception { return f.get(20, TimeUnit.SECONDS); }
    static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) { assertThat(System.nanoTime()).as("condition").isLessThan(deadline); Thread.sleep(5); }
    }
    /**
     * First loopback READ dispatch blocks until released; later READs proceed. Phase 3b: the READ path makes no model
     * call, so the active turn is held in its (application-planned) READ instead of a model exchange.
     */
    CountDownLatch blockFirstRead(CountDownLatch entered) {
        var release = new CountDownLatch(1);
        gateRelease = release; gateEntered = entered;
        return release;
    }
    static PublicAgentView.Conversation view(Object o) { assertThat(o).isInstanceOf(PublicAgentView.Conversation.class); return (PublicAgentView.Conversation) o; }

    @Test void sequentialMessagesGetMonotonicServerGenerationsAndRevisions() throws Exception {
        String id = app.create(A).conversationId();
        var first = view(outcome(send(A, id, 0, "Tìm khách sạn ở Đà Lạt")));
        var second = view(outcome(send(A, id, first.revision(), "Tìm khách sạn ở Nha Trang")));
        assertThat(first.ingressGeneration()).isEqualTo(1); assertThat(second.ingressGeneration()).isEqualTo(2);
        assertThat(second.revision()).isEqualTo(first.revision() + 1);
        assertThat(second.criteria().cityName()).isEqualTo("Nha Trang");
        assertThat(app.read(A, id).ingressGeneration()).isNull(); // snapshots carry no message generation
    }

    @Test void latestMessageSupersedesActiveTurnDuringReadWithoutInheritingItsState() throws Exception {
        String id = app.create(A).conversationId();
        var entered = new CountDownLatch(1); var release = blockFirstRead(entered);
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        int dispatchesBefore = DISPATCHES.size();
        var r2 = send(A, id, 0, "Tìm khách sạn ở Nha Trang"); // same expected revision: R1 has not committed
        assertThat(outcome(r1)).isEqualTo(PublicAgentApplication.Reason.REQUEST_SUPERSEDED);
        var latest = view(outcome(r2)); release.countDown();
        assertThat(latest.ingressGeneration()).isEqualTo(2); assertThat(latest.revision()).isEqualTo(1);
        assertThat(latest.criteria().cityName()).isEqualTo("Nha Trang"); // authoritative state, never R1's speculative criteria
        var state = inner.findById(id).orElseThrow();
        assertThat(state.revision()).isEqualTo(1); assertThat(state.criteria().confirmed("cityName").asText()).isEqualTo("Nha Trang");
        // Phase 9C: only the committed turn's typed sentence is in the history; the superseded one leaves no orphan line.
        assertThat(state.recentMessages()).filteredOn(ConversationState.Message::user).extracting(ConversationState.Message::text)
                .containsExactly("Tìm khách sạn ở Nha Trang");
        // R1 dispatched no READ after cancellation; all READs after R2 admission belong to R2 (Nha Trang).
        assertThat(DISPATCHES.subList(dispatchesBefore, DISPATCHES.size())).allSatisfy(d -> assertThat(d.path("query").asText()).contains("Nha"));
        assertThat(inner.messagePending(id)).isFalse();
    }

    @Test void supersessionDuringLoopbackReadTerminatesLocallyWithoutRetryOrReferencePublication() throws Exception {
        String id = app.create(A).conversationId();
        gateEntered = new CountDownLatch(1); gateRelease = new CountDownLatch(1); var entered = gateEntered;
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue(); // R1's A01 is in flight, response withheld
        var r2 = send(A, id, 0, "Tìm khách sạn ở Nha Trang");
        // R1 ends while its loopback READ is still blocked: local termination, not remote completion.
        assertThat(outcome(r1)).isEqualTo(PublicAgentApplication.Reason.REQUEST_SUPERSEDED);
        assertThat(gateRelease.getCount()).isEqualTo(1);
        var latest = view(outcome(r2)); gateRelease.countDown();
        long r1Reads = DISPATCHES.stream().filter(d -> d.path("query").asText().contains("L%E1%BA%A1t") || d.path("query").asText().contains("Lạt")).count();
        assertThat(r1Reads).isEqualTo(1); // dispatched attempt counted once, never retried
        assertThat(latest.results()).isNotEmpty().allSatisfy(card -> assertThat(card.cityName()).isNotEqualTo("Đà Lạt"));
        var state = inner.findById(id).orElseThrow();
        assertThat(state.revision()).isEqualTo(1);
        assertThat(state.evidence()).allSatisfy(e -> assertThat(e.criteriaRevision()).isEqualTo(state.criteria().revision()));
        assertThat(state.resultSet().criteriaRevision()).isEqualTo(state.criteria().revision());
    }

    @Test void supersessionRightBeforeCommitPreventsTheCommit() throws Exception {
        String id = app.create(A).conversationId();
        var atCommit = new CountDownLatch(1); var proceed = new CountDownLatch(1);
        HookedConversationStore.beforeCommit = () -> { atCommit.countDown(); try { proceed.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } };
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(atCommit.await(10, TimeUnit.SECONDS)).isTrue(); // complete next state built; commit not yet linearized
        var r2 = send(A, id, 0, "Tìm khách sạn ở Nha Trang");
        await(() -> inner.ingressGeneration(id) == 2 && inner.messagePending(id)); // R2 admitted, waiting for R1's lease
        proceed.countDown();
        assertThat(outcome(r1)).isEqualTo(PublicAgentApplication.Reason.REQUEST_SUPERSEDED);
        var latest = view(outcome(r2));
        assertThat(latest.revision()).isEqualTo(1); assertThat(latest.criteria().cityName()).isEqualTo("Nha Trang");
        assertThat(inner.findById(id).orElseThrow().recentMessages()).filteredOn(ConversationState.Message::user)
                .extracting(ConversationState.Message::text).containsExactly("Tìm khách sạn ở Nha Trang"); // no orphan R1 line
    }

    @Test void commitThatLinearizedFirstWinsAndIsNeverRolledBack() throws Exception {
        String id = app.create(A).conversationId();
        var committed = new CountDownLatch(1); var proceed = new CountDownLatch(1);
        HookedConversationStore.afterCommit = () -> { committed.countDown(); try { proceed.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } };
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(committed.await(10, TimeUnit.SECONDS)).isTrue(); // committed, lease still open
        assertThat(outcome(send(A, id, 0, "Tìm khách sạn ở Nha Trang"))).isEqualTo(PublicAgentApplication.Reason.STALE_REVISION);
        assertThatThrownBy(() -> store.beginOwnedMessage(id, A, 0, new MessageIngress(Duration.ofSeconds(1))))
                .isInstanceOfSatisfying(TurnBudget.Stop.class, s -> assertThat(s.category()).isEqualTo("REVISION_CONFLICT"));
        assertThat(inner.ingressGeneration(id)).isEqualTo(1); // rejected requests never change ordering state
        proceed.countDown();
        var first = view(outcome(r1));
        assertThat(first.revision()).isEqualTo(1); assertThat(first.criteria().cityName()).isEqualTo("Đà Lạt");
        assertThat(inner.findById(id).orElseThrow().revision()).isEqualTo(1);
    }

    @Test void threeOverlappingMessagesLatestAdmissibleWinsAndThePendingOneNeverExecutes() throws Exception {
        String id = app.create(A).conversationId();
        var atCommit = new CountDownLatch(1); var proceed = new CountDownLatch(1);
        HookedConversationStore.beforeCommit = () -> { atCommit.countDown(); try { proceed.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } };
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(atCommit.await(10, TimeUnit.SECONDS)).isTrue();
        int modelsBefore = MODEL_CALLS.get(), readsBefore = DISPATCHES.size();
        var r2 = send(A, id, 0, "Tìm khách sạn ở Nha Trang");
        await(() -> inner.ingressGeneration(id) == 2 && inner.messagePending(id));
        var r3 = send(A, id, 0, "Tìm khách sạn ở Đà Nẵng");
        assertThat(outcome(r2)).isEqualTo(PublicAgentApplication.Reason.REQUEST_SUPERSEDED); // superseded before its lease
        assertThat(MODEL_CALLS.get()).isEqualTo(modelsBefore); assertThat(DISPATCHES.size()).isEqualTo(readsBefore);
        proceed.countDown();
        assertThat(outcome(r1)).isEqualTo(PublicAgentApplication.Reason.REQUEST_SUPERSEDED);
        var latest = view(outcome(r3));
        assertThat(latest.ingressGeneration()).isEqualTo(3); assertThat(latest.revision()).isEqualTo(1);
        assertThat(latest.criteria().cityName()).isEqualTo("Đà Nẵng");
    }

    @Test void staleAndForeignRequestsNeverSupersedeOrTouchOrderingState() throws Exception {
        String id = app.create(A).conversationId();
        var entered = new CountDownLatch(1); var release = blockFirstRead(entered);
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(outcome(send(A, id, 5, "Tìm khách sạn ở Nha Trang"))).isEqualTo(PublicAgentApplication.Reason.STALE_REVISION);
        assertThat(outcome(send(B, id, 0, "Tìm khách sạn ở Nha Trang"))).isEqualTo(PublicAgentApplication.Reason.NOT_FOUND);
        assertThat(outcome(send(USERS.get("ADMIN"), id, 0, "Tìm khách sạn ở Nha Trang"))).isEqualTo(PublicAgentApplication.Reason.NOT_FOUND);
        assertThatThrownBy(() -> app.read(B, id)).isInstanceOf(PublicAgentApplication.Rejected.class);
        assertThat(inner.ingressGeneration(id)).isEqualTo(1); assertThat(inner.messagePending(id)).isFalse();
        release.countDown();
        var first = view(outcome(r1));
        assertThat(first.criteria().cityName()).isEqualTo("Đà Lạt"); assertThat(first.revision()).isEqualTo(1);
    }

    @Test void snapshotAndTrustedSelectionNeverCancelOrBypassTheActiveMessage() throws Exception {
        String id = app.create(A).conversationId();
        var searched = view(outcome(send(A, id, 0, "Tìm khách sạn ở Đà Lạt")));
        String reference = searched.results().stream().map(PublicAgentView.Card::reference).filter(Objects::nonNull).findFirst().orElseThrow();
        var entered = new CountDownLatch(1); var release = blockFirstRead(entered);
        var r2 = send(A, id, searched.revision(), "Tìm khách sạn ở Nha Trang");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(app.read(A, id).revision()).isEqualTo(searched.revision()); // committed snapshot; turn not cancelled
        assertThatThrownBy(() -> app.select(A, id, searched.revision(), reference))
                .isInstanceOfSatisfying(PublicAgentApplication.Rejected.class, r -> assertThat(r.reason()).isEqualTo(PublicAgentApplication.Reason.SESSION_BUSY));
        assertThat(inner.ingressGeneration(id)).isEqualTo(2);
        release.countDown();
        var latest = view(outcome(r2));
        assertThat(latest.revision()).isEqualTo(searched.revision() + 1); assertThat(latest.criteria().cityName()).isEqualTo("Nha Trang");
    }

    @Test void handoffWaitIsBoundedAndALeaseIsNeverForceReleased() throws Exception {
        String id = app.create(A).conversationId();
        var held = store.beginOwned(id, A, 0); // a non-cooperative holder (e.g. a trusted UI turn in flight)
        long started = System.nanoTime();
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        await(() -> inner.messagePending(id));
        // While a message waits, a trusted UI event cannot jump the queue either.
        assertThat(outcome(r1)).isIn(PublicAgentApplication.Reason.SESSION_BUSY);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isBetween(Duration.ofMillis(4_500), Duration.ofMillis(9_000));
        assertThat(inner.messagePending(id)).isFalse(); assertThat(MODEL_CALLS.get()).isZero();
        held.close();
        assertThat(view(outcome(send(A, id, 0, "Tìm khách sạn ở Đà Lạt"))).ingressGeneration()).isEqualTo(2);
    }

    @Test void pendingMessageBlocksTrustedUiLeaseAndOldLeaseCloseNeverReleasesANewerLease() throws Exception {
        String id = app.create(A).conversationId();
        var held = store.beginOwned(id, A, 0);
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        await(() -> inner.messagePending(id));
        held.close();
        assertThat(view(outcome(r1)).revision()).isEqualTo(1);
        var l1 = store.beginOwned(id, A, 1); l1.close();
        var l2 = store.beginOwned(id, A, 1);
        l1.close(); // stale/double close of an old lease
        assertThatThrownBy(() -> store.beginOwned(id, A, 1)).isInstanceOfSatisfying(TurnBudget.Stop.class, s -> assertThat(s.category()).isEqualTo("SESSION_BUSY"));
        l2.close();
        store.beginOwned(id, A, 1).close();
    }

    @Test void pendingMessageRejectsTrustedUiAdmission() throws Exception {
        String id = app.create(A).conversationId();
        var held = store.beginOwned(id, A, 0);
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        await(() -> inner.messagePending(id));
        held.close();
        // Between release and the waiter's wake-up a UI event may race; it is refused while the message is pending,
        // or (if the message already took the lease) refused as busy. Either way it never bypasses the message.
        assertThatThrownBy(() -> store.beginOwned(id, A, 0)).isInstanceOf(TurnBudget.Stop.class);
        assertThat(view(outcome(r1)).revision()).isEqualTo(1);
    }

    @Test void expiryDuringActiveExecutionNeverCommitsOrResurrectsTheConversation() throws Exception {
        String id = app.create(A).conversationId();
        var entered = new CountDownLatch(1); var release = blockFirstRead(entered);
        var r1 = send(A, id, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        CLOCK.advance(Duration.ofMinutes(31));
        release.countDown();
        assertThat(outcome(r1)).isIn(PublicAgentApplication.Reason.STALE_REVISION, PublicAgentApplication.Reason.NOT_FOUND);
        assertThat(inner.findById(id)).isEmpty();
        assertThat(inner.coordinationEntries()).isZero(); // coordination removed together with the conversation
    }

    @Test void conversationsDoNotBlockEachOther() throws Exception {
        String a = app.create(A).conversationId(), b = app.create(B).conversationId();
        var entered = new CountDownLatch(1); var release = blockFirstRead(entered);
        var r1 = send(A, a, 0, "Tìm khách sạn ở Đà Lạt");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        var other = view(outcome(send(B, b, 0, "Tìm khách sạn ở Nha Trang")));
        assertThat(other.ingressGeneration()).isEqualTo(1); assertThat(other.revision()).isEqualTo(1);
        assertThat(inner.ingressGeneration(a)).isEqualTo(1);
        release.countDown();
        assertThat(view(outcome(r1)).revision()).isEqualTo(1);
    }

    @Test void ingressTicketsAreSingleUseAndHandoffBounded() {
        assertThatThrownBy(() -> new MessageIngress(Duration.ofSeconds(11))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MessageIngress(Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);
        String id = app.create(A).conversationId();
        var ticket = new MessageIngress(Duration.ofSeconds(1));
        store.beginOwnedMessage(id, A, 0, ticket).close();
        assertThatThrownBy(() -> store.beginOwnedMessage(id, A, 0, ticket)).isInstanceOf(IllegalStateException.class);
        assertThat(ticket.events()).contains("ADMITTED", "LEASE_ACQUIRED", "LEASE_RELEASED");
        assertThat(ticket.toString()).doesNotContain(A);
    }
}
