package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 5: when the store refuses to persist the next state (Redis size ceiling or an unstorable value), a message turn
 * is a typed UNAVAILABLE rejection (HTTP 503), like UI turns, never a 2xx answer; nothing is committed.
 */
class StoreCommitRefusalTest {
    static final String A = USERS.get("A");
    InMemoryConversationStore inner; AgentOrchestrator agent; PublicAgentApplication app; ToolRegistry registry;
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    String refusal;

    /** Delegates everything; every commit is refused with the configured store category. */
    final class RefusingStore implements ConversationStore {
        public Optional<ConversationState> findById(String id) { return inner.findById(id); }
        public Lease begin(String id, long expectedRevision) { return wrap(inner.begin(id, expectedRevision)); }
        public ConversationState create(String owner) { return inner.create(owner); }
        public Optional<ConversationState> findOwned(String id, String owner) { return inner.findOwned(id, owner); }
        public Lease beginOwned(String id, String owner, long expectedRevision) { return wrap(inner.beginOwned(id, owner, expectedRevision)); }
        public Lease beginOwnedMessage(String id, String owner, long expectedRevision, MessageIngress ingress) {
            return wrap(inner.beginOwnedMessage(id, owner, expectedRevision, ingress));
        }
        Lease wrap(Lease lease) {
            return new Lease() {
                public ConversationState state() { return lease.state(); }
                public void commit(ConversationState state) { throw new TurnBudget.Stop(refusal); }
                public void commit(ConversationState state, BooleanSupplier cancelled) { throw new TurnBudget.Stop(refusal); }
                public void close() { lease.close(); }
            };
        }
    }

    @BeforeEach void start() {
        reset(); CLOCK.advance(Duration.ofHours(1));
        inner = new InMemoryConversationStore(CLOCK);
        var store = new RefusingStore();
        var limits = OrchestrationTest.limits();
        registry = new ToolRegistry(true, URI.create("http://127.0.0.1:" + SERVER.getAddress().getPort()), Duration.ofSeconds(1), Duration.ofSeconds(5), CLOCK);
        agent = new AgentOrchestrator(limits, (request, control) -> {
            MODEL_CALLS.incrementAndGet(); throw new AssertionError("READ path must not call the model");
        }, registry, store, CLOCK, meters);
        app = new PublicAgentApplication(limits, agent, store, CLOCK);
    }
    @AfterEach void stop() throws Exception { agent.close(); registry.close(); meters.close(); reset(); }

    @ParameterizedTest @ValueSource(strings = {"STATE_TOO_LARGE", "STATE_NOT_STORABLE"})
    void aMessageTurnTheStoreCannotPersistIsUnavailableAndCommitsNothing(String category) {
        refusal = category;
        var created = inner.create(A);
        assertThatThrownBy(() -> app.message(A, created.conversationId(), 0, "Tìm khách sạn ở Đà Lạt"))
                .isInstanceOfSatisfying(PublicAgentApplication.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(PublicAgentApplication.Reason.UNAVAILABLE));
        assertThat(inner.findById(created.conversationId())).get().extracting(ConversationState::revision).isEqualTo(0L);
    }
}
