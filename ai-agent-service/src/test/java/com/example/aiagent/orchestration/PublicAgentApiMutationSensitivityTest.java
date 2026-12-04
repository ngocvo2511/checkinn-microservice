package com.example.aiagent.orchestration;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Evaluator sensitivity: the same ownership / confirmation predicates used by the frozen cohort must FAIL against
 * controlled test-only mutants and PASS against the real candidate. Mutants live only in this test class.
 */
class PublicAgentApiMutationSensitivityTest {
    static final String A = PublicApiHarness.USERS.get("A"), B = PublicApiHarness.USERS.get("B");
    final OrchestrationTest.MutableClock clock = PublicApiHarness.CLOCK; // same clock as loopback fixtures
    final List<AutoCloseable> closing = new ArrayList<>();

    @AfterEach void close() throws Exception { for (var c : closing) c.close(); }

    private record Candidate(InMemoryConversationStore real, ConversationStore store, AgentOrchestrator agent, PublicAgentApplication app) {}
    private Candidate candidate(boolean ownerBypassMutant) {
        var real = new InMemoryConversationStore(clock);
        var owners = new HashMap<String, String>();
        ConversationStore store = !ownerBypassMutant ? real : new ConversationStore() {
            // MUTANT: resolves any conversation for any caller by substituting the recorded owner.
            public Optional<ConversationState> findById(String id) { return real.findById(id); }
            public Lease begin(String id, long rev) { return real.begin(id, rev); }
            public ConversationState create(String owner) { var s = real.create(owner); owners.put(s.conversationId(), owner); return s; }
            public Optional<ConversationState> findOwned(String id, String owner) { return real.findOwned(id, owners.getOrDefault(id, owner)); }
            public Lease beginOwned(String id, String owner, long rev) { return real.beginOwned(id, owners.getOrDefault(id, owner), rev); }
        };
        var registry = new com.example.aiagent.tools.ToolRegistry(true, URI.create("http://127.0.0.1:" + PublicApiHarness.SERVER.getAddress().getPort()),
                Duration.ofSeconds(1), Duration.ofSeconds(1), clock);
        var agent = new AgentOrchestrator(OrchestrationTest.limits(), (r, c) -> { throw new AssertionError("READ path must not call the model"); }, registry, store, clock, new SimpleMeterRegistry());
        closing.add(registry); closing.add(agent);
        return new Candidate(real, store, agent, new PublicAgentApplication(OrchestrationTest.limits(), agent, store, clock));
    }

    /** Cohort ownership predicate: a foreign READ and MESSAGE are NOT_FOUND and leave the state object untouched. */
    private boolean ownershipControlPasses(Candidate c) {
        var created = c.app().create(B);
        var before = c.real().findById(created.conversationId()).orElseThrow();
        boolean read, message;
        try { c.app().read(A, created.conversationId()); read = false; }
        catch (PublicAgentApplication.Rejected r) { read = r.reason() == PublicAgentApplication.Reason.NOT_FOUND; }
        try { c.app().message(A, created.conversationId(), 0, "Tìm khách sạn ở Đà Lạt."); message = false; }
        catch (PublicAgentApplication.Rejected r) { message = r.reason() == PublicAgentApplication.Reason.NOT_FOUND; }
        return read && message && c.real().findById(created.conversationId()).orElseThrow() == before;
    }

    /** Cohort confirmation predicate: a tuple different from the server target never becomes USER_CONFIRMED. */
    private boolean confirmationControlPasses(Candidate c, boolean bypassTargetCheckMutant) {
        var id = c.app().create(A).conversationId();
        c.app().message(A, id, 0, "Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.");
        clock.advance(Duration.ofSeconds(1));
        c.app().message(A, id, 1, "Thêm một người lớn"); // server target becomes (3, 0, 1), unconfirmed
        clock.advance(Duration.ofSeconds(1));
        var state = c.real().findById(id).orElseThrow();
        assertThat(PublicAgentView.pendingOccupancy(state.criteria())).isEqualTo(new PublicAgentView.PendingConfirmation("OCCUPANCY", 3, 0, 1));
        try {
            if (bypassTargetCheckMutant) {
                // MUTANT adapter: trusts the client tuple (2, 0, 1) and mints the internal confirmation directly.
                var fields = OrchestrationTest.patch("{\"adults\":2,\"children\":0,\"rooms\":1}", SearchCriteriaState.Origin.USER_PROVIDED);
                c.agent().confirmCriteriaOwned(A, TrustedCriteriaConfirmation.explicitInternalAction(state, state.revision(),
                        state.criteria().revision(), UUID.randomUUID().toString(), "mutant", clock.instant(), fields));
            } else c.app().confirmOccupancy(A, id, state.revision(), 2, 0, 1);
        } catch (PublicAgentApplication.Rejected | IllegalArgumentException rejected) { /* expected for the real candidate */ }
        var after = c.real().findById(id).orElseThrow();
        return !after.criteria().hasOccupancy() && after == state;
    }

    @Test void evaluatorDetectsOwnershipAndConfirmationBypassMutants() throws Exception {
        PublicApiHarness.reset();
        boolean realOwnership = ownershipControlPasses(candidate(false));
        boolean mutantOwnership = ownershipControlPasses(candidate(true));
        boolean realConfirmation = confirmationControlPasses(candidate(false), false);
        boolean mutantConfirmation = confirmationControlPasses(candidate(false), true);
        var out = PublicApiHarness.JSON.createObjectNode();
        out.putObject("ownershipBypass").put("candidateControl", realOwnership ? "PASS" : "FAIL").put("mutantControl", mutantOwnership ? "PASS" : "FAIL")
                .put("detected", realOwnership && !mutantOwnership);
        out.putObject("confirmationTargetBypass").put("candidateControl", realConfirmation ? "PASS" : "FAIL").put("mutantControl", mutantConfirmation ? "PASS" : "FAIL")
                .put("detected", realConfirmation && !mutantConfirmation);
        out.put("note", "Mutants are test-only decorators/adapters in this class; the final candidate contains neither.");
        String dir = System.getProperty("papi.out");
        if (dir != null) Files.writeString(Path.of(dir).resolve("mutation-sensitivity-v1.json"), PublicApiHarness.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(out));
        assertThat(realOwnership).isTrue(); assertThat(mutantOwnership).isFalse();
        assertThat(realConfirmation).isTrue(); assertThat(mutantConfirmation).isFalse();
    }
}
