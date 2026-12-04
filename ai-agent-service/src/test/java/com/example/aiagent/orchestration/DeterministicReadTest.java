package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.FakeLlmProviderAdapter;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.tools.ToolId;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 3: application-planned READs. Every intent runs through the same PolicyExecutor admission/budget and the same
 * GroundingGate rendering; the model is never called on the READ path. Synthetic loopback READ fixtures only.
 */
class DeterministicReadTest {
    static final String PAGE_TYPES = "[{\"code\":\"HOTEL\",\"label\":\"Hotel\"}]";
    static final String AMENITIES = "[{\"code\":\"WIFI\",\"label\":\"Wifi\",\"active\":true,\"revision\":0}]";
    static final String LOCATIONS = "[{\"id\":\"" + H + "\",\"name\":\"Synthetic\",\"parentName\":null,\"parentId\":null,\"type\":\"PROVINCE\"}]";
    static final String REVIEWS = "[{\"hotelId\":\"" + H + "\",\"totalReviews\":0,\"averageRating\":null}]";
    static final String POLICY = "{\"version\":\"STANDARD_24H_V1\",\"checkInTime\":\"14:00\",\"timeZone\":\"Asia/Ho_Chi_Minh\",\"freeCancellationHours\":24}";
    /** Fails the turn if the READ path ever consults the model. */
    static final LlmProviderAdapter NO_MODEL = (request, control) -> { throw new AssertionError("READ path must not call the model"); };
    final OrchestrationTest f = new OrchestrationTest();
    final List<String> paths = new CopyOnWriteArrayList<>();

    @BeforeEach void start() throws Exception {
        f.start();
        f.body = path -> {
            paths.add(path);
            if (path.contains("offers/page")) return f.fixtures.path("PAGE").path("body").toString();
            if (path.contains("availability/check")) return f.fixtures.path("AVAILABLE").path("body").toString();
            if (path.contains("cancellation-policy")) return POLICY;
            if (path.contains("reviews/summaries")) return REVIEWS;
            if (path.contains("search/locations")) return LOCATIONS;
            if (path.contains("accommodation-types")) return PAGE_TYPES;
            if (path.contains("amenity-catalog")) return AMENITIES;
            if (path.endsWith(R)) return f.fixtures.path("ROOM").path("body").toString();
            if (path.contains("/api/v1/hotel/")) return f.fixtures.path("ROOMS").path("body").toString();
            return f.fixtures.path("DETAIL").path("body").toString();
        };
    }
    @AfterEach void stop() throws Exception { f.close(); }

    static AgentProperties properties(int attempts, int rounds) {
        var b = limits();
        return new AgentProperties(true, AgentProperties.Provider.FAKE, "fake-v1", "GEMINI_API_KEY", b.modelTimeout(), b.toolTimeout(),
                b.turnDeadline(), attempts, 6, 3, rounds, 0, false);
    }
    static AgentProperties properties() { return properties(6, 2); }
    AgentOrchestrator agent() { return f.agent(NO_MODEL, properties()); }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, PolicyExecutor.Scope scope, Map<String, SearchCriteriaState.Slot> patch) {
        return agent.turn(new AgentOrchestrator.Request(id, 0, "synthetic-user-message", scope, patch, new AtomicBoolean()));
    }
    static List<ToolId> tools(AgentOrchestrator.Result result) { return result.answer().facts().stream().map(GroundingGate.Fact::toolId).toList(); }
    void assertNoModel(AgentOrchestrator.Result result) {
        assertThat(result.budget().modelRequests()).isZero(); assertThat(f.model).hasValue(0);
    }

    @Test void searchWithConfirmedCriteriaReadsA01AndGroundsWithoutModel() {
        var result = turn(agent(), "search", new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), full());
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(tools(result)).containsExactly(ToolId.A01);
        assertThat(result.answer().facts().getFirst().values().path("items")).isNotEmpty();
        assertThat(result.budget().httpAttempts()).isEqualTo(1); assertThat(result.budget().toolRounds()).isEqualTo(1);
        assertThat(result.budget().toolProposals()).isEqualTo(1); assertThat(result.budget().policyDenials()).isZero();
        assertNoModel(result);
        var state = f.store.findById("search").orElseThrow();
        assertThat(state.evidence()).extracting(EvidenceLedger.Record::toolId).containsExactly(ToolId.A01);
        assertThat(state.resultSet()).isNotNull();
    }

    @Test void browseUsesDestinationOnlyAndBrowseWording() {
        f.body = path -> { paths.add(path); return TargetedClosureControlsTest.undated(); }; // undated base-price page
        var result = turn(agent(), "browse", new PolicyExecutor.Scope(PolicyExecutor.Intent.BROWSE, null, null),
                patch("{\"cityName\":\"Synthetic\"}", SearchCriteriaState.Origin.USER_CONFIRMED));
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(tools(result)).containsExactly(ToolId.A01);
        assertThat(result.answer().message()).startsWith("Danh sách và giá cơ bản");
        assertThat(result.budget().policyDenials()).isZero(); assertNoModel(result);
    }

    @Test void selectedHotelRoomAndPolicyIntentsUseTheirSingleTool() {
        record Case(PolicyExecutor.Intent intent, Map<String, SearchCriteriaState.Slot> patch, ToolId tool) {}
        var cases = List.of(
                new Case(PolicyExecutor.Intent.DETAIL, Map.of(), ToolId.A02),
                new Case(PolicyExecutor.Intent.ROOMS, Map.of(), ToolId.A03),
                new Case(PolicyExecutor.Intent.ROOM_DETAIL, Map.of(), ToolId.A04),
                new Case(PolicyExecutor.Intent.REVIEWS, Map.of(), ToolId.A09),
                new Case(PolicyExecutor.Intent.LOCATIONS, patch("{\"cityName\":\"Synthetic\"}", SearchCriteriaState.Origin.USER_CONFIRMED), ToolId.A06),
                new Case(PolicyExecutor.Intent.CANCELLATION, Map.of(), ToolId.A10));
        var agent = agent();
        for (var c : cases) {
            int before = f.http.get();
            var result = turn(agent, "intent-" + c.intent().name().toLowerCase(Locale.ROOT).replace('_', '-'),
                    new PolicyExecutor.Scope(c.intent(), H, R), c.patch());
            assertThat(result.answer().category()).as(c.intent().name()).isEqualTo("GROUNDED");
            assertThat(tools(result)).as(c.intent().name()).containsExactly(c.tool());
            assertThat(f.http.get() - before).as(c.intent().name()).isEqualTo(1);
            assertThat(result.budget().policyDenials()).as(c.intent().name()).isZero();
            assertNoModel(result);
        }
    }

    @Test void availabilityResolvesRoomParentThenChecksConfirmedStay() {
        var result = turn(agent(), "availability", new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, H, R), full());
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(tools(result)).containsExactly(ToolId.A04, ToolId.A05);
        var availability = result.answer().facts().getLast().values();
        assertThat(availability.path("checkIn").asText()).isEqualTo("2026-12-01");
        assertThat(availability.path("checkOut").asText()).isEqualTo("2026-12-03");
        assertThat(availability.path("quantity").asInt()).isEqualTo(1);
        assertThat(availability.path("reservationHold").asBoolean()).isFalse();
        assertThat(result.budget().toolRounds()).isEqualTo(2); assertThat(result.budget().httpAttempts()).isEqualTo(2);
        assertThat(paths).hasSize(2); assertThat(paths.getFirst()).endsWith(R); assertThat(paths.getLast()).contains("availability/check");
        assertNoModel(result);
    }

    @Test void availabilityWithoutConfirmedOccupancyClarifiesWithoutRead() {
        var result = turn(agent(), "availability-missing", new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, H, R),
                patch("{\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\"}", SearchCriteriaState.Origin.USER_CONFIRMED));
        assertThat(result.answer().category()).isEqualTo("NEED_OCCUPANCY");
        assertThat(f.http).hasValue(0); assertNoModel(result);
    }

    @Test void catalogCodesAreReadBeforeSearch() {
        var criteria = new HashMap<>(full());
        criteria.putAll(patch("{\"accommodationTypes\":[\"HOTEL\"],\"amenityCodes\":[\"WIFI\"]}", SearchCriteriaState.Origin.USER_PROVIDED));
        var result = turn(agent(), "catalog", new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), criteria);
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(tools(result)).containsExactly(ToolId.A07, ToolId.A08, ToolId.A01);
        assertThat(result.budget().toolRounds()).isEqualTo(2); assertThat(result.budget().toolProposals()).isEqualTo(3);
        assertThat(result.budget().httpAttempts()).isEqualTo(3);
        assertThat(paths.getLast()).contains("offers/page");
        assertNoModel(result);
    }

    @Test void missingCriteriaClarifyWithoutReadOrModel() {
        var result = turn(agent(), "missing", new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null),
                patch("{\"cityName\":\"Synthetic\"}", SearchCriteriaState.Origin.USER_CONFIRMED));
        assertThat(result.answer().category()).isEqualTo("NEED_DATES");
        assertThat(f.http).hasValue(0); assertNoModel(result);
    }

    @Test void roundAndHttpBudgetsStillBoundThePlannedReads() {
        var rounds = f.agent(NO_MODEL, properties(6, 1));
        var one = turn(rounds, "round-budget", new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, H, R), full());
        assertThat(one.answer().category()).isEqualTo("ROUND_BUDGET");
        assertThat(one.answer().facts()).isEmpty(); assertThat(one.budget().httpAttempts()).isEqualTo(1);
        var http = f.agent(NO_MODEL, properties(1, 2));
        var two = turn(http, "http-budget", new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, H, R), full());
        assertThat(two.answer().category()).isEqualTo("HTTP_BUDGET");
        assertThat(two.answer().facts()).isEmpty(); assertThat(two.budget().httpAttempts()).isEqualTo(1);
        assertThat(f.model).hasValue(0);
    }

    @Test void upstreamFailureIsReadUnavailableAndCommitsNoNewEvidence() {
        f.status = 503; f.body = path -> f.fixtures.path("D503").path("body").toString();
        var result = turn(agent(), "failure", new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), full());
        assertThat(result.answer().category()).isEqualTo("READ_UNAVAILABLE");
        assertThat(result.answer().facts()).isEmpty(); assertThat(result.evidenceCount()).isZero();
        var state = f.store.findById("failure").orElseThrow();
        assertThat(state.evidence()).isEmpty(); assertThat(state.resultSet()).isNull();
        assertNoModel(result);
    }

    @Test void failedFreshReadNeverFallsBackToEarlierEvidence() {
        var agent = agent();
        var first = turn(agent, "refresh", new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null), Map.of());
        assertThat(first.answer().category()).isEqualTo("GROUNDED");
        // No clock advance: the first record is still CURRENT, yet the next message READs afresh and its failure wins.
        f.status = 503; f.body = path -> f.fixtures.path("D503").path("body").toString();
        var second = agent.turn(new AgentOrchestrator.Request("refresh", 1, "synthetic-user-message",
                new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null), Map.of(), new AtomicBoolean()));
        assertThat(second.answer().category()).isEqualTo("READ_UNAVAILABLE");
        assertThat(second.answer().facts()).isEmpty(); assertThat(second.budget().httpAttempts()).isEqualTo(1);
        assertThat(f.store.findById("refresh").orElseThrow().evidence()).isEmpty();
        assertNoModel(second);
    }

    AgentOrchestrator.Result turnAt(AgentOrchestrator agent, String id, long revision, PolicyExecutor.Scope scope,
                                    Map<String, SearchCriteriaState.Slot> patch) {
        return agent.turn(new AgentOrchestrator.Request(id, revision, "synthetic-user-message", scope, patch, new AtomicBoolean()));
    }
    static List<String> evidenceIds(AgentOrchestrator.Result result) {
        return result.answer().facts().stream().map(GroundingGate.Fact::evidenceId).toList();
    }

    @Test void nextTurnAlwaysReadsAfreshEvenWhileEarlierEvidenceIsCurrent() {
        var agent = agent(); var detail = new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null);
        var first = turnAt(agent, "fresh", 0, detail, Map.of());
        assertThat(first.answer().category()).isEqualTo("GROUNDED"); assertThat(first.budget().httpAttempts()).isEqualTo(1);
        f.clock.advance(Duration.ofSeconds(29)); // the first A02 record is still CURRENT (same revision, < 30s)
        var second = turnAt(agent, "fresh", 1, detail, Map.of());
        assertThat(second.answer().category()).isEqualTo("GROUNDED"); assertThat(tools(second)).containsExactly(ToolId.A02);
        assertThat(second.budget().httpAttempts()).isEqualTo(1); assertThat(second.budget().toolRounds()).isEqualTo(1);
        assertThat(paths).hasSize(2);
        // Only the new READ is rendered: one fact, never the earlier record beside or instead of it.
        assertThat(evidenceIds(second)).hasSize(1).doesNotContainAnyElementsOf(evidenceIds(first));
        assertNoModel(second);
        // Same message again immediately (0s): still a new READ and a new evidence ID.
        var third = turnAt(agent, "fresh", 2, detail, Map.of());
        assertThat(third.budget().httpAttempts()).isEqualTo(1); assertThat(paths).hasSize(3);
        assertThat(evidenceIds(third)).hasSize(1).doesNotContainAnyElementsOf(evidenceIds(second));
        // Scope-bound as before: the same hotel's A02 never answers a ROOMS request.
        var rooms = turnAt(agent, "fresh", 3, new PolicyExecutor.Scope(PolicyExecutor.Intent.ROOMS, H, null), Map.of());
        assertThat(rooms.answer().category()).isEqualTo("GROUNDED"); assertThat(tools(rooms)).containsExactly(ToolId.A03);
        assertThat(rooms.budget().httpAttempts()).isEqualTo(1);
    }

    @Test void expiredEvidenceIsReadAgain() {
        var agent = agent(); var detail = new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null);
        var first = turnAt(agent, "expired", 0, detail, Map.of());
        f.clock.advance(Duration.ofSeconds(30)); // validity window is [retrievedAt, retrievedAt + 30s)
        var second = turnAt(agent, "expired", 1, detail, Map.of());
        assertThat(second.answer().category()).isEqualTo("GROUNDED");
        assertThat(second.budget().httpAttempts()).isEqualTo(1); assertThat(paths).hasSize(2);
        assertThat(evidenceIds(second)).doesNotContainAnyElementsOf(evidenceIds(first));
    }

    @Test void criteriaRevisionChangeReadsAgain() {
        var agent = agent(); var detail = new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, H, null);
        var first = turnAt(agent, "revision", 0, detail, Map.of());
        var second = turnAt(agent, "revision", 1, detail, patch("{\"cityName\":\"Synthetic\"}", SearchCriteriaState.Origin.USER_CONFIRMED));
        assertThat(second.answer().category()).isEqualTo("GROUNDED");
        assertThat(second.budget().httpAttempts()).isEqualTo(1); assertThat(paths).hasSize(2);
        assertThat(evidenceIds(second)).doesNotContainAnyElementsOf(evidenceIds(first));
        assertThat(second.answer().facts()).allSatisfy(fact -> assertThat(fact.criteriaRevision()).isGreaterThan(first.answer().facts().getFirst().criteriaRevision()));
    }

    @Test void inventoryIsNeverReusedAcrossTurns() {
        var agent = agent();
        var search = new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null);
        turnAt(agent, "inventory", 0, search, full());
        var again = turnAt(agent, "inventory", 1, search, Map.of());
        assertThat(again.answer().category()).isEqualTo("GROUNDED"); assertThat(again.budget().httpAttempts()).isEqualTo(1);
        // Availability: the A05 check is READ again by every message. The room relationship (A04) is a prerequisite
        // that PolicyExecutor.exposed() does not offer again while it is current (baseline admission, like A07/A08).
        var availability = new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, H, R);
        var firstCheck = turnAt(agent, "inventory", 2, availability, Map.of());
        assertThat(tools(firstCheck)).contains(ToolId.A05);
        paths.clear();
        var recheck = turnAt(agent, "inventory", 3, availability, Map.of());
        assertThat(recheck.answer().category()).isEqualTo("GROUNDED"); assertThat(tools(recheck)).contains(ToolId.A05);
        assertThat(paths).hasSize(1).allSatisfy(path -> assertThat(path).contains("availability/check"));
        assertThat(tools(recheck)).containsOnlyOnce(ToolId.A05);
        assertNoModel(recheck);
    }

    @Test void defaultFakeProviderVietnameseSearchIsGroundedWithZeroModelCalls() {
        // The production default provider (FAKE, prose only) previously always ended in GROUNDING_REJECTED.
        var agent = f.agent(new FakeLlmProviderAdapter(), properties());
        var result = agent.turnVietnameseWithContext("vi-full", 0,
                "Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn 0 trẻ em 1 phòng", new AtomicBoolean());
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(tools(result)).containsExactly(ToolId.A01);
        assertThat(result.budget().modelRequests()).isZero(); assertThat(f.model).hasValue(0);
        assertThat(f.store.findById("vi-full").orElseThrow().criteria().confirmed("cityName").asText()).isEqualTo("Đà Lạt");
    }

    @Test void cancellationDuringPlannedReadNeverCommits() throws Exception {
        f.delay = 2_000;
        var agent = agent();
        var cancelled = new AtomicBoolean();
        var running = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
        try {
            var future = running.submit(() -> agent.turnVietnameseWithContext("vi-cancel", 0,
                    "Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn 0 trẻ em 1 phòng", cancelled));
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (f.http.get() == 0 && System.nanoTime() < until) Thread.sleep(5);
            assertThat(f.http).hasValue(1);
            cancelled.set(true);
            var result = future.get(5, TimeUnit.SECONDS);
            assertThat(result.answer().category()).isEqualTo("CANCELLED");
            assertThat(result.answer().facts()).isEmpty();
            assertThat(f.store.findById("vi-cancel").map(ConversationState::revision).orElse(0L)).isZero();
            assertThat(f.model).hasValue(0);
        } finally { running.shutdownNow(); }
    }

    @Test void plannerArgumentsFollowTheReadContract() {
        var criteria = SearchCriteriaState.empty().update(full(), f.clock);
        var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, H, R);
        assertThat(DeterministicReadPlanner.arguments(ToolId.A05, scope, criteria).toString())
                .isEqualTo("{\"roomTypeId\":\"" + R + "\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"quantity\":1}");
        assertThat(DeterministicReadPlanner.arguments(ToolId.A09, scope, criteria).toString()).isEqualTo("{\"hotelIds\":[\"" + H + "\"]}");
        assertThat(DeterministicReadPlanner.arguments(ToolId.A01, scope, criteria)).isEqualTo(criteria.searchArguments());
        assertThat(DeterministicReadPlanner.arguments(ToolId.A10, scope, criteria).toString()).isEqualTo("{}");
        // Unknown required values produce no proposal rather than a guessed argument.
        var empty = SearchCriteriaState.empty();
        assertThat(DeterministicReadPlanner.arguments(ToolId.A05, scope, empty)).isNull();
        assertThat(DeterministicReadPlanner.arguments(ToolId.A06, scope, empty)).isNull();
        assertThat(DeterministicReadPlanner.arguments(ToolId.A02, new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, null, null), empty)).isNull();
        assertThat(new DeterministicReadPlanner().proposals(Set.of(), scope, criteria)).isEmpty();
    }
}
