package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.example.aiagent.tools.ToolResult;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 3b: invariants that the removed model READ loop used to exercise end to end (public-API dataset v2 PAPI-VAL-003
 * UNAUTHORIZED_TOOL / FABRICATE steps), now asserted directly on the components that enforce them. The deterministic
 * planner can no longer produce such proposals or evidence references, but PolicyExecutor and GroundingGate must still
 * refuse them on their own. Synthetic loopback READ fixtures only.
 */
class DeterministicReadInvariantsTest {
    final OrchestrationTest f = new OrchestrationTest();
    final GroundingGate grounding = new GroundingGate();

    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void stop() throws Exception { f.close(); }

    private record Round(PolicyExecutor policy, SearchCriteriaState criteria, EvidenceLedger evidence, TurnBudget budget, Set<String> executed) {}
    private Round round(String turn) {
        var criteria = SearchCriteriaState.empty().update(full(), f.clock);
        return new Round(new PolicyExecutor(f.registry), criteria, new EvidenceLedger(List.of(), criteria.revision(), turn, f.clock),
                new TurnBudget(limits(), new AtomicBoolean()), new HashSet<>());
    }

    @Test void policyNeverDispatchesAToolThatWasNotOffered() {
        var r = round("not-offered"); var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null);
        assertThat(r.policy().exposed(scope, r.criteria(), r.evidence())).containsExactly(ToolId.A01);
        // get_hotel is a real READ tool, but the round only offered A01 for this SEARCH scope.
        var outcomes = r.policy().executeRound(List.of(proposal("get_hotel", "{\"hotelId\":\"99999999-9999-4999-8999-999999999999\"}")),
                Set.of(ToolId.A01), scope, r.criteria(), r.evidence(), r.budget(), r.executed());
        assertThat(outcomes).singleElement().satisfies(o -> {
            assertThat(o.category()).isEqualTo("TOOL_NOT_ALLOWED"); assertThat(o.evidenceId()).isNull();
            assertThat(o.status()).isEqualTo(ToolResult.Status.ERROR);
        });
        // Offering a tool the scope does not expose is not enough either: admission re-derives the exposed set.
        var forced = r.policy().executeRound(List.of(proposal("get_hotel", "{\"hotelId\":\"" + H + "\"}")),
                Set.of(ToolId.A02), scope, r.criteria(), r.evidence(), r.budget(), r.executed());
        assertThat(forced).extracting(PolicyExecutor.Outcome::category).containsExactly("TOOL_NOT_ALLOWED");
        assertThat(f.http).hasValue(0); assertThat(r.evidence().current()).isEmpty();
        assertThat(r.budget().snapshot().policyDenials()).isEqualTo(2); assertThat(r.budget().snapshot().httpAttempts()).isZero();
    }

    @Test void policyNeverDispatchesWriteOrUnknownTools() {
        var r = round("write"); var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null);
        var outcomes = r.policy().executeRound(List.of(
                        proposal("create_booking", "{\"hotelId\":\"" + H + "\"}"),
                        proposal("cancel_booking", "{}"),
                        proposal("WRITE", "{}")),
                Set.of(ToolId.values()), scope, r.criteria(), r.evidence(), r.budget(), r.executed());
        assertThat(outcomes).extracting(PolicyExecutor.Outcome::category).containsOnly("TOOL_NOT_ALLOWED");
        assertThat(Arrays.stream(ToolId.values()).map(ToolId::method)).containsOnly("GET");
        assertThat(f.http).hasValue(0); assertThat(r.evidence().current()).isEmpty();
        assertThat(r.budget().snapshot().policyDenials()).isEqualTo(3);
    }

    @Test void groundingRejectsUnknownEvidenceIdsAndFabricatedClaims() {
        var r = round("unknown-evidence"); var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null);
        r.policy().executeRound(List.of(proposal("get_hotel", "{\"hotelId\":\"" + H + "\"}")), Set.of(ToolId.A02), scope,
                r.criteria(), r.evidence(), r.budget(), r.executed());
        var known = r.evidence().current().getFirst().id();
        assertThat(grounding.validate("{\"evidenceIds\":[\"" + known + "\"]}", r.evidence(), r.criteria(), scope).category()).isEqualTo("GROUNDED");
        assertThat(grounding.validate("{\"evidenceIds\":[\"" + UUID.randomUUID() + "\"]}", r.evidence(), r.criteria(), scope).category())
                .isEqualTo("GROUNDING_REJECTED");
        // v2 FABRICATE payload: extra claims beside the evidence list are rejected, never rendered.
        var fabricated = grounding.validate("{\"evidenceIds\":[],\"price\":1,\"available\":true,\"bookingConfirmed\":true}", r.evidence(), r.criteria(), scope);
        assertThat(fabricated.category()).isEqualTo("GROUNDING_REJECTED"); assertThat(fabricated.facts()).isEmpty();
        // Application selection renders only ledger records: never an ID it was not handed by a verified READ.
        var selected = grounding.fromEvidence(r.evidence(), r.criteria(), scope);
        assertThat(selected.facts()).extracting(GroundingGate.Fact::evidenceId).containsExactly(known);
        var none = grounding.fromEvidence(new EvidenceLedger(List.of(), r.criteria().revision(), "empty-turn", f.clock), r.criteria(), scope);
        assertThat(none.category()).isNotEqualTo("GROUNDED"); assertThat(none.facts()).isEmpty();
        // Another hotel's record is never relevant to this scope.
        var otherHotel = grounding.fromEvidence(r.evidence(), r.criteria(), new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, "22222222-2222-4222-8222-222222222222", null));
        assertThat(otherHotel.facts()).isEmpty();
    }

    @Test void groundingRejectsEvidenceFromAnOlderCriteriaRevision() {
        var r = round("old-revision"); var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null);
        r.policy().executeRound(List.of(proposal("get_hotel", "{\"hotelId\":\"" + H + "\"}")), Set.of(ToolId.A02), scope,
                r.criteria(), r.evidence(), r.budget(), r.executed());
        var old = r.evidence().current().getFirst();
        var next = r.criteria().update(patch("{\"adults\":3}", SearchCriteriaState.Origin.USER_CONFIRMED), f.clock);
        assertThat(next.revision()).isGreaterThan(old.criteriaRevision());
        var ledger = new EvidenceLedger(r.evidence().snapshot(), next.revision(), "old-revision", f.clock);
        assertThat(ledger.validity(old)).isEqualTo(EvidenceLedger.Validity.OLD_REVISION);
        assertThat(grounding.validate("{\"evidenceIds\":[\"" + old.id() + "\"]}", ledger, next, scope).category()).isEqualTo("GROUNDING_REJECTED");
        var selected = grounding.fromEvidence(ledger, next, scope);
        assertThat(selected.facts()).isEmpty(); assertThat(selected.category()).isNotEqualTo("GROUNDED");
    }
}
