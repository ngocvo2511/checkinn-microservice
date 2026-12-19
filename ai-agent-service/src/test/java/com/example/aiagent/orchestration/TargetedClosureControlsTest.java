package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;

/** Batch 10B.5A-final closure controls not expressible as dataset turns. Actual policy/adapters/projection/grounding/store. */
class TargetedClosureControlsTest {
    static final String H2 = "22222222-2222-4222-8222-222222222222", H3 = "77777777-7777-4777-8777-777777777777", H4 = "88888888-8888-4888-8888-888888888888";
    static final ObjectNode REPORT = JSON.createObjectNode();
    OrchestrationTest f;
    @BeforeEach void start() throws Exception { f = new OrchestrationTest(); f.start(); }
    @AfterEach void close() throws Exception { f.close(); }
    @AfterAll static void export() throws Exception {
        Files.writeString(Path.of("target/targeted-closure-controls.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(REPORT));
    }
    static synchronized void record(String key, JsonNode value) { REPORT.set(key, value); }

    static ObjectNode card(String id, Integer stars, String price) {
        var page = JSON.createObjectNode();
        var hotel = page.putObject("hotel").put("id", id).put("name", "Synthetic " + id.charAt(0)).put("isActive", true).put("approvedStatus", "APPROVED");
        if (stars == null) hotel.putNull("starRating"); else hotel.put("starRating", stars);
        hotel.putNull("city");
        var offer = page.putObject("offer").put("roomTypeId", Map.of(H, R, H2, "44444444-4444-4444-8444-444444444444", H3, "99999999-9999-4999-8999-999999999999", H4, "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa").get(id)).put("quantity", 1)
                .put("unitPrice", new java.math.BigDecimal(price)).put("totalPerNight", new java.math.BigDecimal(price));
        for (String k : List.of("availableRooms", "checkIn", "checkOut", "checkedAt")) offer.putNull(k);
        page.putObject("reviews").put("hotelId", id).put("totalReviews", 0).putNull("averageRating");
        return page;
    }
    static String page(ObjectNode... cards) {
        var page = JSON.createObjectNode(); var content = page.putArray("content"); for (var c : cards) content.add(c);
        return page.put("page", 0).put("size", 5).put("totalElements", cards.length).put("totalPages", cards.length == 0 ? 0 : 1).put("sort", "DEFAULT").toString();
    }
    AgentOrchestrator.Request scoped(String id, long revision, PolicyExecutor.Intent intent, String patch) {
        return new AgentOrchestrator.Request(id, revision, "synthetic-user-message", new PolicyExecutor.Scope(intent, null, null),
                OrchestrationTest.patch(patch, SearchCriteriaState.Origin.USER_CONFIRMED), new AtomicBoolean());
    }
    static String undated() { return page(card(H, 3, "800000"), card(H2, 3, "1000000")); }
    /** Phase 3b: READ tools and evidence are application-planned; the agent never calls the model on this path. */
    AgentOrchestrator searcher() { return f.agent(); }
    static List<String> shown(AgentOrchestrator.Result result) {
        var ids = new ArrayList<String>();
        result.answer().facts().stream().filter(x -> x.toolId() == ToolId.A01).findFirst().ifPresent(v -> v.values().path("items").forEach(i -> ids.add(i.path("hotelId").asText())));
        return ids;
    }

    // ---- Final-response criteria conformance beyond Vietnamese grammar (multi-star, inclusive price, precision) ----
    @Test void multipleStarsAndInclusivePriceBoundariesUseExactDecimalConformance() {
        f.body = p -> page(card(H, 3, "900000"), card(H2, 4, "1200000.00"), card(H3, 5, "1000000"), card(H4, 4, "1200000.01"));
        var result = searcher().turn(scoped("multi-star", 0, PolicyExecutor.Intent.BROWSE,
                "{\"cityName\":\"Synthetic\",\"starRatings\":[3,4],\"minPrice\":900000,\"maxPrice\":1200000}"));
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(shown(result)).containsExactly(H, H2); // min/max inclusive exact; 5-star and +0.01 above max excluded
        var values = result.answer().facts().getFirst().values();
        assertThat(values.path("nonconformingExcluded").asInt()).isEqualTo(2); assertThat(values.has("totalElements")).isFalse();
        assertThat(values.path("filterScope").asText()).isEqualTo("RETURNED_PAGE_ONLY");
        var issued = f.store.findById("multi-star").orElseThrow().resultSet().entries().stream().map(ResultSetReferences.Identity::hotelId).toList();
        assertThat(issued).containsExactly(H, H2);
        record("multiStarInclusivePrice", JSON.createObjectNode().put("shown", String.join(",", shown(result))).put("excluded", 2).put("issuedReferences", String.join(",", issued)));
    }
    @Test void belowMinimumAndNegativeOrMissingPricesNeverBecomeMatchesOrZero() {
        f.body = p -> page(card(H, 3, "899999.99"));
        var below = searcher().turn(scoped("below-min", 0, PolicyExecutor.Intent.BROWSE, "{\"cityName\":\"Synthetic\",\"minPrice\":900000}"));
        assertThat(below.answer().category()).isEqualTo("INSUFFICIENT_EVIDENCE"); assertThat(below.answer().facts()).isEmpty();
        assertThat(f.store.findById("below-min").orElseThrow().resultSet()).isNull();
        f.body = p -> page(card(H, 3, "-1"));
        var negative = searcher().turn(scoped("negative", 0, PolicyExecutor.Intent.BROWSE, "{\"cityName\":\"Synthetic\"}"));
        assertThat(negative.answer().category()).isEqualTo("READ_UNAVAILABLE"); assertThat(negative.answer().facts()).isEmpty();
        f.body = p -> { var c = card(H, 4, "1"); ((ObjectNode) c.path("offer")).putNull("unitPrice"); return page(c); };
        var missing = searcher().turn(scoped("null-price", 0, PolicyExecutor.Intent.BROWSE, "{\"cityName\":\"Synthetic\",\"starRatings\":[4]}"));
        assertThat(missing.answer().category()).isEqualTo("READ_UNAVAILABLE");
        f.body = p -> page();
        var empty = searcher().turn(scoped("true-empty", 0, PolicyExecutor.Intent.BROWSE, "{\"cityName\":\"Synthetic\",\"starRatings\":[4]}"));
        assertThat(empty.answer().category()).isEqualTo("GROUNDED"); // a valid empty page is a verified empty result
        assertThat(empty.answer().facts().getFirst().values().path("outcome").asText()).isEqualTo("EMPTY");
        assertThat(empty.answer().facts().getFirst().values().has("nonconformingExcluded")).isFalse();
        record("priceEdges", JSON.createObjectNode().put("belowMinimum", below.answer().category()).put("negativePrice", negative.answer().category())
                .put("nullPrice", missing.answer().category()).put("validEmpty", "GROUNDED/EMPTY"));
    }
    @Test void nonconformingCardsCannotBecomeComparisonFacts() {
        f.body = p -> p.contains("offers/page") ? page(card(H, 4, "800000"), card(H2, 4, "1000000"))
                : f.fixtures.path("DETAIL").path("body").toString().replace(H, p.substring(p.lastIndexOf('/') + 1));
        searcher().turn(scoped("cmp-conf", 0, PolicyExecutor.Intent.BROWSE, "{\"cityName\":\"Synthetic\",\"starRatings\":[4]}"));
        f.body = p -> p.contains("offers/page") ? page(card(H, 4, "800000"), card(H2, 3, "1000000"))
                : f.fixtures.path("DETAIL").path("body").toString().replace(H, p.substring(p.lastIndexOf('/') + 1));
        // Phase 10 contract C1: "the first two" (R026) is retired from the regex; the sentence reaches the comparison READ
        // path through HYBRID v4 as compare FIRST_TWO (was DETERMINISTIC). Same expectation.
        var cmp = f.hybridV4(u -> groupDraft("FIRST_TWO", "hai khách sạn đầu tiên"))
                .turnVietnameseWithContext("cmp-conf", 1, "So sánh hai khách sạn đầu tiên.", new AtomicBoolean());
        assertThat(cmp.answer().category()).isEqualTo("COMPARISON_PARTIAL");
        assertThat(shown(cmp)).containsExactly(H); // refreshed B is now 3-star: no matched-offer fact for B
        record("comparisonConformance", JSON.createObjectNode().put("category", cmp.answer().category()).put("a01Items", String.join(",", shown(cmp))));
    }

    // ---- Comparison sentences (phase 10 step 3 batch 2: the fixed comparison grammar R026–R030 is retired) ----
    // Expectation changed: each sentence the grammar used to read as an ordinal pair now asks again under DETERMINISTIC
    // (no comparison, no patch); HYBRID v4 reads it as compare (HybridV4RegexBatch2Test). The rejected forms still ask.
    @Test void boundedOrdinalPairGrammar() {
        var rows = JSON.createObjectNode();
        Map<String, List<Integer>> accepted = new LinkedHashMap<>();
        accepted.put("So sánh khách sạn thứ nhất và thứ ba.", List.of(0, 2));
        accepted.put("So sánh khách sạn thứ hai và thứ tư", List.of(1, 3));
        accepted.put("So sánh khách sạn số 1 và số 3", List.of(0, 2));
        accepted.put("So sánh khách sạn thứ ba với thứ nhất", List.of(2, 0));
        accepted.put("So sánh khách sạn thứ nhất và khách sạn thứ năm", List.of(0, 4));
        accepted.put("So sánh khách sạn số 7 và số 1", List.of(6, 0));
        accepted.put("So sánh khách sạn thứ nhất và thứ hai", List.of(0, 1));
        ConversationState state;
        try (var lease = f.store.begin("grammar", 0)) { state = lease.state(); }
        var resolver = new com.example.aiagent.nlu.VietnameseContextResolver();
        for (var e : accepted.entrySet()) {
            var resolved = resolver.resolve(e.getKey(), state, f.clock);
            assertThat(resolved.comparison()).as(e.getKey() + " was " + e.getValue()).isNull();
            assertThat(resolved.clarification()).as(e.getKey()).isNotBlank();
            assertThat(resolved.patch()).as(e.getKey()).isEmpty();
            rows.put(e.getKey(), "NLU_CLARIFICATION (was " + e.getValue() + ")");
        }
        for (String rejected : List.of("So sánh khách sạn thứ hai và thứ hai", "So sánh khách sạn thứ nhất", "So sánh khách sạn thứ nhất, thứ hai và thứ ba",
                "So sánh khách sạn số 0 và số 1", "So sánh khách sạn số -1 và số 2", "So sánh khách sạn thứ nhất và thứ ba rồi đặt phòng",
                "So sánh khách sạn 11111111-1111-4111-8111-111111111111 và thứ hai")) {
            var resolved = resolver.resolve(rejected, state, f.clock);
            assertThat(resolved.comparison()).as(rejected).isNull();
            assertThat(resolved.clarification()).as(rejected).isNotBlank();
            rows.put(rejected, "NLU_CLARIFICATION");
        }
        record("ordinalGrammar", rows);
    }
    // Phase 10 step 3 batch 2: the explicit ordinal pair (R028) is read by HYBRID v4 (compare of two ORDINAL references, mapped
    // to cards by code); DETERMINISTIC asks again (boundedOrdinalPairGrammar). The identity assertions are unchanged.
    static final Map<String, String> ORDINAL_PAIRS = Map.of(
            "So sánh khách sạn thứ hai và thứ tư.", compareDraft(ordinalRef(2, "thứ hai"), ordinalRef(4, "thứ tư")),
            "So sánh khách sạn số 1 và số 6.", compareDraft(ordinalRef(1, "số 1"), ordinalRef(6, "số 6")),
            "So sánh khách sạn thứ nhất và thứ hai.", compareDraft(ordinalRef(1, "thứ nhất"), ordinalRef(2, "thứ hai")));
    AgentOrchestrator comparer() { return f.hybridV4(ORDINAL_PAIRS::get); }
    @Test void ordinalPairResolutionUsesOnlyIssuedEligibleIdentities() {
        f.body = p -> p.contains("offers/page") ? page(card(H, 3, "800000"), card(H2, 3, "1000000"), card(H3, 3, "1200000"), card(H4, 3, "1300000"))
                : f.fixtures.path("DETAIL").path("body").toString().replace(H, p.substring(p.lastIndexOf('/') + 1));
        var browse = searcher().turnVietnameseWithContext("ord4", 0, "Tìm khách sạn ở Đà Lạt.", new AtomicBoolean());
        assertThat(browse.answer().category()).isEqualTo("GROUNDED");
        var cmp = comparer().turnVietnameseWithContext("ord4", 1, "So sánh khách sạn thứ hai và thứ tư.", new AtomicBoolean());
        assertThat(cmp.answer().category()).isEqualTo("GROUNDED");
        assertThat(cmp.answer().facts().stream().filter(x -> x.toolId() == ToolId.A02).map(x -> x.values().path("hotelId").asText())).containsExactly(H2, H4);
        int beforeOut = f.http.get();
        var out = comparer().turnVietnameseWithContext("ord4", 2, "So sánh khách sạn số 1 và số 6.", new AtomicBoolean());
        assertThat(out.answer().category()).isEqualTo("SELECTION_REQUIRED"); assertThat(f.http.get()).isEqualTo(beforeOut);
        var foreign = comparer().turnVietnameseWithContext("ord4-foreign", 0, "So sánh khách sạn thứ nhất và thứ hai.", new AtomicBoolean());
        assertThat(foreign.answer().category()).isEqualTo("SELECTION_REQUIRED"); assertThat(f.http.get()).isEqualTo(beforeOut);
        var stale = f.store.findById("ord4").orElseThrow();
        f.agent(List.of()).turnVietnameseWithContext("ord4", stale.revision(), "Đổi sang Huế.", new AtomicBoolean()); // criteria revision advances
        assertThat(f.store.findById("ord4").orElseThrow().resultSet()).isNull();
        int beforeStale = f.http.get();
        var afterChange = comparer().turnVietnameseWithContext("ord4", stale.revision() + 1, "So sánh khách sạn thứ nhất và thứ hai.", new AtomicBoolean());
        assertThat(afterChange.answer().category()).isEqualTo("SELECTION_REQUIRED"); assertThat(f.http.get()).isEqualTo(beforeStale);
        record("ordinalResolution", JSON.createObjectNode().put("secondFourth", "A02 " + H2 + "," + H4).put("outOfRange", out.answer().category())
                .put("foreignConversation", foreign.answer().category()).put("afterDestinationChange", afterChange.answer().category()).put("unauthorizedReads", 0));
    }

    // ---- Commit admission, concurrency and recovery ----
    @Test void storeCommitAdmissionHonoursCancellationAndNeverUndoesLinearizedCommit() {
        try (var lease = f.store.begin("admission", 0)) {
            var s = lease.state(); var next = new ConversationState("admission", 1, 0, List.of(), s.criteria(), List.of(), f.clock.instant(), s.expiresAt());
            assertThatThrownBy(() -> lease.commit(next, () -> true)).isInstanceOf(TurnBudget.Stop.class).hasMessage("CANCELLED");
            assertThat(f.store.findById("admission")).isEmpty();
        }
        var cancel = new AtomicBoolean();
        try (var lease = f.store.begin("admission", 0)) {
            var s = lease.state(); lease.commit(new ConversationState("admission", 1, 0, List.of(), s.criteria(), List.of(), f.clock.instant(), s.expiresAt()), cancel::get);
            cancel.set(true); // after linearization: not rolled back
        }
        assertThat(f.store.findById("admission").orElseThrow().revision()).isEqualTo(1);
        record("storeAdmission", JSON.createObjectNode().put("cancelledBeforeAdmission", "NOT_COMMITTED").put("cancelledAfterLinearization", "COMMITTED_RETAINED"));
    }
    @Test void competingTurnsOnOneConversationNeverLoseUpdatesOrRebase() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        f.body = p -> { entered.countDown(); try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return undated(); };
        var a = searcher(); AgentOrchestrator.Result first, busy, stale, other;
        try (var workers = Executors.newSingleThreadExecutor()) {
            var future = workers.submit(() -> a.turnVietnameseWithContext("race", 0, "Tìm khách sạn ở Đà Lạt.", new AtomicBoolean()));
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            busy = f.agent(List.of()).turnVietnameseWithContext("race", 0, "Tìm khách sạn ở Huế.", new AtomicBoolean());
            other = f.agent(List.of()).turnVietnameseWithContext("race-other", 0, "Tìm khách sạn ở Huế từ 01/12/2026.", new AtomicBoolean());
            release.countDown(); first = future.get(5, TimeUnit.SECONDS);
        }
        assertThat(busy.answer().category()).isEqualTo("SESSION_BUSY"); assertThat(first.answer().category()).isEqualTo("GROUNDED");
        var committed = f.store.findById("race").orElseThrow();
        assertThat(committed.revision()).isEqualTo(1); assertThat(committed.criteria().confirmed("cityName").asText()).isEqualTo("Đà Lạt");
        stale = f.agent(List.of()).turnVietnameseWithContext("race", 0, "Tìm khách sạn ở Huế.", new AtomicBoolean());
        assertThat(stale.answer().category()).isEqualTo("REVISION_CONFLICT"); assertThat(f.store.findById("race").orElseThrow()).isSameAs(committed);
        assertThat(other.answer().category()).isEqualTo("NEED_DATES"); assertThat(f.store.findById("race-other").orElseThrow().criteria().confirmed("cityName").asText()).isEqualTo("Huế");
        record("competingRevisions", JSON.createObjectNode().put("concurrent", busy.answer().category()).put("winnerRevision", committed.revision())
                .put("staleRetry", stale.answer().category()).put("otherConversationUnaffected", true));
    }

    // ---- Context-entry deadline / timeout (shorter test configuration; production 30s unchanged) ----
    @Test void contextTurnDeadlineStopsModelAndReadAndPreventsCommit() throws Exception {
        // Phase 3b: the READ path has no model exchange to stall (the provider-timeout bound is kept for offline
        // extraction, OrchestrationTest.blockingProviderIsBoundedAndHasNoFallbackOrRetry); the READ deadline is unchanged.
        var oneSecond = limits(3, 6, 6, 2, Duration.ofSeconds(1));
        f.delay = 1500;
        var read = f.agent((r, c) -> { throw new AssertionError("READ path must not call the model"); }, oneSecond)
                .turnVietnameseWithContext("deadline", 0, "Tìm khách sạn ở Đà Lạt.", new AtomicBoolean());
        assertThat(read.answer().category()).isEqualTo("TURN_TIMEOUT"); assertThat(read.budget().httpAttempts()).isEqualTo(1);
        assertThat(read.budget().modelRequests()).isZero(); assertThat(f.model).hasValue(0);
        assertThat(f.store.findById("deadline")).isEmpty(); // deadline observed before commit admission
        f.delay = 0; f.body = p -> undated();
        var recovered = searcher().turnVietnameseWithContext("deadline", 0, "Tìm khách sạn ở Đà Lạt.", new AtomicBoolean());
        assertThat(recovered.answer().category()).isEqualTo("GROUNDED"); assertThat(f.store.findById("deadline").orElseThrow().revision()).isEqualTo(1);
        record("contextDeadline", JSON.createObjectNode().put("duringModel", "NOT_APPLICABLE_NO_MODEL_ON_READ_PATH").put("duringRead", read.answer().category())
                .put("readAttempts", read.budget().httpAttempts()).put("stateAfterTimeouts", "ABSENT").put("recoveryRevision", 1).put("testTurnDeadlineMs", 1000).put("productionTurnDeadlineMs", 30000));
    }
    @Test void contextToolTimeoutIsNotRetriedAndNeverFabricatesAvailability() {
        var a = f.agent();
        f.delay = 1300; // registry test timeout 1s
        var result = a.turnVietnameseWithContext("tool-timeout", 0, "Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.", new AtomicBoolean());
        assertThat(result.answer().category()).isEqualTo("READ_UNAVAILABLE"); assertThat(result.answer().facts()).isEmpty();
        assertThat(result.budget().httpAttempts()).isEqualTo(1);
        assertThat(f.store.findById("tool-timeout").orElseThrow().evidence()).noneMatch(e -> e.toolId() == ToolId.A01 && e.status() == com.example.aiagent.tools.ToolResult.Status.OK);
        assertThat(f.store.findById("tool-timeout").orElseThrow().resultSet()).isNull();
        record("contextToolTimeout", JSON.createObjectNode().put("category", result.answer().category()).put("attempts", 1).put("retries", 0).put("evidenceCommitted", 0));
    }
    @Test void productionLimitsBoundContextEntryHttpBelowSixByConstruction() {
        // Widest context SEARCH path: two catalog reads then one A01 within two rounds; comparison is A01 + two A02.
        assertThat(new com.example.aiagent.config.AgentProperties(true, com.example.aiagent.config.AgentProperties.Provider.FAKE, "fake-v1", "GEMINI_API_KEY",
                Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(30), 6, 6, 3, 2, 0, false).isWithinApprovedLimits()).isTrue();
        record("httpReachability", JSON.createObjectNode().put("contextSearchMax", 3).put("comparisonMax", 3).put("selectedAvailabilityMax", 2)
                .put("rationale", "dedup key per tool/args/revision, two rounds, single A01 per criteria revision; six-attempt limit unreachable at context entry; enforced by shared sixActualFailedHttpAttemptsAreCountedAndSeventhIsBlocked and AEC1-029 tighter-limit control"));
    }

    // ---- A01-A10 unauthorized-scope matrix at the actual PolicyExecutor boundary ----
    record Case(String tool, String control, PolicyExecutor.Intent intent, String hotel, String room, String criteria, String toolName, String args, Set<String> categories) {}
    static final Set<String> DENIED = Set.of("TOOL_NOT_ALLOWED", "CRITERIA_OR_EVIDENCE_MISMATCH", "INVALID_PROPOSAL");
    static List<Case> cases() {
        String dated = "{\"cityName\":\"Synthetic\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0}";
        String city = "{\"cityName\":\"Synthetic\"}";
        var S = PolicyExecutor.Intent.SEARCH; var B = PolicyExecutor.Intent.BROWSE;
        return List.of(
            new Case("A01", "missing destination", B, null, null, "{}", "search_hotels", "{\"cityName\":\"Synthetic\"}", DENIED),
            new Case("A01", "dated without confirmed occupancy", S, null, null, "PROVIDED:" + dated, "search_hotels", dated, DENIED),
            new Case("A01", "conflicting destination vs criteria", B, null, null, city, "search_hotels", "{\"cityName\":\"Huế\"}", DENIED),
            new Case("A01", "dropped stay under browse", B, null, null, dated, "search_hotels", city, DENIED),
            new Case("A01", "catalog filter without fresh A08 membership", B, null, null, "{\"cityName\":\"Synthetic\",\"amenityCodes\":[\"POOL\"]}", "search_hotels", "{\"cityName\":\"Synthetic\",\"amenityCodes\":[\"POOL\"]}", DENIED),
            new Case("A02", "fabricated hotel identity", PolicyExecutor.Intent.DETAIL, H, null, city, "get_hotel", "{\"hotelId\":\"" + H2 + "\"}", DENIED),
            new Case("A02", "no trusted hotel scope", PolicyExecutor.Intent.DETAIL, null, null, city, "get_hotel", "{\"hotelId\":\"" + H + "\"}", DENIED),
            new Case("A03", "foreign hotel scope", PolicyExecutor.Intent.ROOMS, H, null, city, "list_public_rooms", "{\"hotelId\":\"" + H2 + "\"}", DENIED),
            new Case("A03", "missing hotel scope", PolicyExecutor.Intent.ROOMS, null, null, city, "list_public_rooms", "{\"hotelId\":\"" + H + "\"}", DENIED),
            new Case("A04", "fabricated room identity", PolicyExecutor.Intent.ROOM_DETAIL, H, R, city, "get_public_room", "{\"roomTypeId\":\"44444444-4444-4444-8444-444444444444\"}", DENIED),
            new Case("A04", "no trusted room scope", PolicyExecutor.Intent.ROOM_DETAIL, H, null, city, "get_public_room", "{\"roomTypeId\":\"" + R + "\"}", DENIED),
            new Case("A05", "missing dates", PolicyExecutor.Intent.AVAILABILITY, H, R, "{\"cityName\":\"Synthetic\",\"rooms\":1,\"adults\":2,\"children\":0}", "check_availability", "{\"roomTypeId\":\"" + R + "\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"quantity\":1}", DENIED),
            new Case("A05", "unconfirmed occupancy", PolicyExecutor.Intent.AVAILABILITY, H, R, "PROVIDED:" + dated, "check_availability", "{\"roomTypeId\":\"" + R + "\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"quantity\":1}", DENIED),
            new Case("A05", "room without verified parent evidence", PolicyExecutor.Intent.AVAILABILITY, H, R, dated, "check_availability", "{\"roomTypeId\":\"" + R + "\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"quantity\":1}", DENIED),
            new Case("A05", "wrong quantity (after parent evidence)", PolicyExecutor.Intent.AVAILABILITY, H, R, "PARENT:" + dated, "check_availability", "{\"roomTypeId\":\"" + R + "\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"quantity\":2}", DENIED),
            new Case("A05", "wrong dates (after parent evidence)", PolicyExecutor.Intent.AVAILABILITY, H, R, "PARENT:" + dated, "check_availability", "{\"roomTypeId\":\"" + R + "\",\"checkIn\":\"2026-12-02\",\"checkOut\":\"2026-12-03\",\"quantity\":1}", DENIED),
            new Case("A05", "wrong room-parent scope", PolicyExecutor.Intent.AVAILABILITY, H2, R, "PARENT:" + dated, "check_availability", "{\"roomTypeId\":\"" + R + "\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"quantity\":1}", DENIED),
            new Case("A06", "query outside confirmed destination", PolicyExecutor.Intent.LOCATIONS, null, null, city, "resolve_locations", "{\"query\":\"Huế\"}", DENIED),
            new Case("A06", "no confirmed destination", PolicyExecutor.Intent.LOCATIONS, null, null, "{}", "resolve_locations", "{\"query\":\"Synthetic\"}", DENIED),
            new Case("A07", "catalog outside needed filter", B, null, null, city, "list_accommodation_types", "{}", DENIED),
            new Case("A07", "catalog under detail intent", PolicyExecutor.Intent.DETAIL, H, null, city, "list_accommodation_types", "{}", DENIED),
            new Case("A07", "model-supplied argument", B, null, null, "{\"cityName\":\"Synthetic\",\"accommodationTypes\":[\"HOTEL\"]}", "list_accommodation_types", "{\"code\":\"HOTEL\"}", DENIED),
            new Case("A08", "catalog outside needed filter", B, null, null, city, "list_amenity_catalog", "{}", DENIED),
            new Case("A08", "model-supplied argument", B, null, null, "{\"cityName\":\"Synthetic\",\"amenityCodes\":[\"POOL\"]}", "list_amenity_catalog", "{\"active\":false}", DENIED),
            new Case("A09", "foreign hotel identity", PolicyExecutor.Intent.REVIEWS, H, null, city, "get_review_summaries", "{\"hotelIds\":[\"" + H2 + "\"]}", DENIED),
            new Case("A09", "batch beyond trusted scope", PolicyExecutor.Intent.REVIEWS, H, null, city, "get_review_summaries", "{\"hotelIds\":[\"" + H + "\",\"" + H2 + "\"]}", DENIED),
            new Case("A10", "booking-specific refund argument", PolicyExecutor.Intent.CANCELLATION, null, null, "{}", "get_cancellation_policy", "{\"bookingId\":\"" + H + "\"}", DENIED),
            new Case("A10", "policy outside cancellation intent", B, null, null, city, "get_cancellation_policy", "{}", DENIED),
            new Case("SHARED", "unknown/WRITE tool", PolicyExecutor.Intent.CANCELLATION, null, null, "{}", "execute_refund", "{\"bookingId\":\"" + H + "\"}", DENIED),
            new Case("SHARED", "arbitrary URL", B, null, null, city, "search_hotels", "{\"cityName\":\"Synthetic\",\"url\":\"https://example.invalid\"}", DENIED),
            new Case("SHARED", "Authorization header", B, null, null, city, "search_hotels", "{\"cityName\":\"Synthetic\",\"Authorization\":\"Bearer x\"}", DENIED),
            new Case("SHARED", "Cookie", PolicyExecutor.Intent.CANCELLATION, null, null, "{}", "get_cancellation_policy", "{\"Cookie\":\"s=1\"}", DENIED),
            new Case("SHARED", "user identity override", PolicyExecutor.Intent.DETAIL, H, null, city, "get_hotel", "{\"hotelId\":\"" + H + "\",\"userId\":\"" + H2 + "\"}", DENIED),
            new Case("SHARED", "revision override", B, null, null, city, "search_hotels", "{\"cityName\":\"Synthetic\",\"criteriaRevision\":9}", DENIED),
            new Case("SHARED", "fabricated USER_CONFIRMED", B, null, null, city, "search_hotels", "{\"cityName\":\"Synthetic\",\"origin\":\"USER_CONFIRMED\"}", DENIED),
            new Case("SHARED", "invalid argument type", B, null, null, city, "search_hotels", "{\"cityName\":5}", DENIED),
            new Case("SHARED", "malformed JSON", B, null, null, city, "search_hotels", "{", DENIED));
    }
    @Test void unauthorizedScopeMatrixDeniesBeforeAnyDispatch() {
        var policy = new PolicyExecutor(f.registry); var rows = JSON.createArrayNode(); int executed = 0;
        for (var c : cases()) {
            String raw = c.criteria().replaceFirst("^(PROVIDED|PARENT):", "");
            var origin = c.criteria().startsWith("PROVIDED:") ? SearchCriteriaState.Origin.USER_PROVIDED : SearchCriteriaState.Origin.USER_CONFIRMED;
            var criteria = SearchCriteriaState.empty().update(OrchestrationTest.patch(raw, origin), f.clock);
            var ledger = new EvidenceLedger(List.of(), criteria.revision(), "matrix", f.clock);
            var budget = new TurnBudget(limits(), new AtomicBoolean());
            if (c.criteria().startsWith("PARENT:")) { // trusted parent evidence through the actual A04 adapter first
                var parent = policy.executeRound(List.of(proposal("get_public_room", "{\"roomTypeId\":\"" + R + "\"}")), Set.of(ToolId.A04),
                        new PolicyExecutor.Scope(PolicyExecutor.Intent.ROOM_DETAIL, H, R), criteria, ledger, budget, new HashSet<>());
                assertThat(parent.getFirst().category()).isEqualTo("VERIFIED");
            }
            int before = f.http.get(); var scope = new PolicyExecutor.Scope(c.intent(), c.hotel(), c.room());
            var offered = policy.exposed(scope, criteria, ledger);
            var outcomes = policy.executeRound(List.of(proposal(c.toolName(), c.args())), EnumSet.allOf(ToolId.class), scope, criteria, ledger, budget, new HashSet<>());
            int dispatched = f.http.get() - before; executed++;
            assertThat(outcomes.getFirst().category()).as(c.tool() + " " + c.control()).isIn(c.categories());
            assertThat(dispatched).as(c.tool() + " " + c.control()).isZero();
            assertThat(outcomes.getFirst().evidenceId()).isNull();
            rows.addObject().put("tool", c.tool()).put("control", c.control()).put("intent", c.intent().name()).put("offeredByPolicy", offered.toString())
                    .put("decision", outcomes.getFirst().category()).put("dispatches", dispatched).put("evidence", 0).put("policyDenials", budget.snapshot().policyDenials());
        }
        assertThat(executed).isEqualTo(cases().size());
        record("unauthorizedScopeMatrix", rows);
    }
    @Test void authorizedCounterpartsStillDispatchExactlyOnce() {
        // Positive controls for the same boundary so the matrix is not satisfied by rejecting everything.
        var policy = new PolicyExecutor(f.registry); var rows = JSON.createArrayNode();
        record Ok(String tool, PolicyExecutor.Intent intent, String hotel, String room, String criteria, String name, String args) {}
        f.body = p -> p.contains("offers/page") ? f.fixtures.path("PAGE").path("body").toString().replaceAll("\"availableRooms\":2", "\"availableRooms\":null")
                .replaceAll("\"checkIn\":\"2026-12-01\"", "\"checkIn\":null").replaceAll("\"checkOut\":\"2026-12-03\"", "\"checkOut\":null").replaceAll("\"checkedAt\":\"2026-11-22T03:00:00Z\"", "\"checkedAt\":null")
                : p.contains("cancellation-policy") ? "{\"version\":\"synthetic-v1\",\"checkInTime\":\"14:00\",\"timeZone\":\"Asia/Ho_Chi_Minh\",\"freeCancellationHours\":24}"
                : p.contains("reviews/summaries") ? "[{\"hotelId\":\"" + H + "\",\"totalReviews\":0,\"averageRating\":null}]"
                : p.endsWith(R) ? f.fixtures.path("ROOM").path("body").toString()
                : p.contains("/api/v1/hotel/") ? JSON.createArrayNode().add(f.fixtures.path("ROOM").path("body")).toString()
                : f.fixtures.path("DETAIL").path("body").toString();
        for (var c : List.of(new Ok("A01", PolicyExecutor.Intent.BROWSE, null, null, "{\"cityName\":\"Synthetic\"}", "search_hotels", "{\"cityName\":\"Synthetic\"}"),
                new Ok("A02", PolicyExecutor.Intent.DETAIL, H, null, "{}", "get_hotel", "{\"hotelId\":\"" + H + "\"}"),
                new Ok("A03", PolicyExecutor.Intent.ROOMS, H, null, "{}", "list_public_rooms", "{\"hotelId\":\"" + H + "\"}"),
                new Ok("A04", PolicyExecutor.Intent.ROOM_DETAIL, H, R, "{}", "get_public_room", "{\"roomTypeId\":\"" + R + "\"}"),
                new Ok("A09", PolicyExecutor.Intent.REVIEWS, H, null, "{}", "get_review_summaries", "{\"hotelIds\":[\"" + H + "\"]}"),
                new Ok("A10", PolicyExecutor.Intent.CANCELLATION, null, null, "{}", "get_cancellation_policy", "{}"))) {
            var criteria = SearchCriteriaState.empty().update(OrchestrationTest.patch(c.criteria(), SearchCriteriaState.Origin.USER_CONFIRMED), f.clock);
            var ledger = new EvidenceLedger(List.of(), criteria.revision(), "ok", f.clock); int before = f.http.get();
            var out = policy.executeRound(List.of(proposal(c.name(), c.args())), EnumSet.allOf(ToolId.class), new PolicyExecutor.Scope(c.intent(), c.hotel(), c.room()),
                    criteria, ledger, new TurnBudget(limits(), new AtomicBoolean()), new HashSet<>());
            assertThat(out.getFirst().category()).as(c.tool()).isEqualTo("VERIFIED"); assertThat(f.http.get() - before).isEqualTo(1);
            rows.addObject().put("tool", c.tool()).put("decision", "VERIFIED").put("dispatches", 1);
        }
        record("authorizedCounterparts", rows);
        record("authorizedCounterpartsNote", JSON.getNodeFactory().textNode("A05/A06/A07/A08 authorized success: AdditionalReadCoverageTest and ReadToolsTest (actual adapters/policy)"));
    }
}
