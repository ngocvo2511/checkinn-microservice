package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.VietnameseContextResolver;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Batch 10B.5C-R deterministic controls: contextual stay-date change grammar, selected-identity retention (identity kept,
 * date-bound evidence dropped, TTL never extended) and the fresh availability recheck through the existing policy path.
 * Synthetic loopback READ fixtures and a scripted FAKE planner only.
 */
class ContextualAvailabilityRecheckTest {
    static final ObjectMapper JSON = new ObjectMapper();
    final MutableClock clock = new MutableClock();
    final List<String> dispatched = new CopyOnWriteArrayList<>();
    volatile int availabilityStatus = 200;
    volatile boolean unavailableForNewDates = true;
    HttpServer server; ToolRegistry registry; InMemoryConversationStore store; AgentOrchestrator agent;

    @BeforeEach void start() throws Exception {
        var fixtures = JSON.readTree(getClass().getResourceAsStream("/tools/synthetic-fixtures.json"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
        server.createContext("/", exchange -> {
            try {
                String path = exchange.getRequestURI().getPath(), query = Objects.toString(exchange.getRequestURI().getRawQuery(), "");
                dispatched.add(path + "?" + query);
                int status = 200; String body;
                if (path.contains("availability/check")) {
                    status = availabilityStatus;
                    boolean free = !(unavailableForNewDates && query.contains("checkIn=2026-12-05"));
                    body = status != 200 ? fixtures.path("D503").path("body").toString()
                            : "{\"available\":" + free + ",\"availableRooms\":" + (free ? 2 : 0) + ",\"checkedAt\":\"" + clock.instant() + "\"}";
                } else body = fixtures.path("ROOM").path("body").toString();
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes);
            } catch (Exception ignored) { /* closed */ } finally { exchange.close(); }
        });
        server.start();
        registry = new ToolRegistry(true, URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(1), Duration.ofSeconds(1), clock);
        store = new InMemoryConversationStore(clock);
        agent = new AgentOrchestrator(limits(), (request, control) -> { throw new AssertionError("READ path must not call the model"); }, registry, store, clock, new SimpleMeterRegistry());
    }
    @AfterEach void stop() throws Exception { agent.close(); registry.close(); server.stop(0); }

    /** Selected room R at 01–03/12/2026 with the given occupancy provenance (fresh A04 identity evidence of this conversation). */
    long selectedRoom(String id, SearchCriteriaState.Origin occupancy) {
        var criteria = SearchCriteriaState.empty().update(patch("{\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\"}", SearchCriteriaState.Origin.USER_PROVIDED), clock)
                .update(patch("{\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0}", occupancy), clock);
        var ledger = new EvidenceLedger(List.of(), criteria.revision(), "setup", clock);
        var room = registry.execute(ToolId.A04, JSON.createObjectNode().put("roomTypeId", R), new ToolExecutionContext(criteria.revision(), 1, 2, 0, Map.of(), Set.of(), Set.of()));
        var record = ledger.add(room, JSON.createObjectNode().put("roomTypeId", R)).orElseThrow();
        try (var lease = store.begin(id, 0)) {
            var s = lease.state(); lease.commit(new ConversationState(id, 1, 0, List.of(), criteria, ledger.snapshot(), s.lastActivity(), s.expiresAt()));
        }
        dispatched.clear();
        return agent.selectTarget(id, 1, record.id(), SelectedTarget.Type.ROOM, 0);
    }
    static long a05(List<String> calls, String checkIn) { return calls.stream().filter(c -> c.contains("availability/check") && c.contains("checkIn=" + checkIn)).count(); }

    // ---------------------------------------------------------------- grammar
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "Đổi ngày về 5–7/12/2026 trong khi lượt cũ đang tải.|2026-12-05|2026-12-07",
            "Đổi sang 05/12/2026 đến 07/12/2026.|2026-12-05|2026-12-07",
            "Vẫn phòng này nhưng đổi ngày sang 5-7/12/2026.|2026-12-05|2026-12-07",
            "Đổi lịch sang 30/11-2/12/2026|2026-11-30|2026-12-02",
            "Đổi ngày về 5 — 7/12/2026|2026-12-05|2026-12-07"})
    void stayDateChangeCompilesToAbsolutePair(String utterance, String checkIn, String checkOut) {
        var id = "grammar-" + Math.abs(utterance.hashCode()); selectedRoom(id, SearchCriteriaState.Origin.USER_CONFIRMED);
        var resolved = new VietnameseContextResolver().resolve(utterance, store.findById(id).orElseThrow(), clock);
        assertThat(resolved.clarification()).isNull();
        assertThat(resolved.patch().keySet()).containsExactlyInAnyOrder("checkIn", "checkOut");
        assertThat(resolved.patch().get("checkIn").value().asText()).isEqualTo(checkIn);
        assertThat(resolved.patch().get("checkOut").value().asText()).isEqualTo(checkOut);
        assertThat(resolved.retainSelection()).isEqualTo(utterance.startsWith("Vẫn phòng này"));
    }
    // Phase 10 contract C1: the relative shift grammar (R127) is retired, so "Dời lịch thêm 2 ngày." left the absolute-pair
    // table above. Expectation changed: DETERMINISTIC asks again (was 2026-12-03..2026-12-05); HYBRID v4 reads SHIFT_DAYS 2
    // and the validator compiles the same absolute pair.
    @Test void retiredShiftAsksAndV4CompilesTheSamePair() {
        var id = "grammar-shift"; selectedRoom(id, SearchCriteriaState.Origin.USER_CONFIRMED);
        var state = store.findById(id).orElseThrow();
        var resolved = new VietnameseContextResolver().resolve("Dời lịch thêm 2 ngày.", state, clock);
        assertThat(resolved.clarification()).isNotBlank(); assertThat(resolved.patch()).isEmpty();
        var draft = com.example.aiagent.nlu.HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":"
                + "[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":2,\"span\":\"Dời lịch thêm 2 ngày\"}]}");
        var outcome = com.example.aiagent.nlu.ExtractionValidator.validate(draft, "Dời lịch thêm 2 ngày.", state.criteria(), clock);
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(com.example.aiagent.nlu.ExtractionValidator.Kind.ACCEPTED);
        assertThat(outcome.patch().get("checkIn").value().asText()).isEqualTo("2026-12-03");
        assertThat(outcome.patch().get("checkOut").value().asText()).isEqualTo("2026-12-05");
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "Đổi ngày về 30–32/12/2026|không hợp lệ",
            "Đổi ngày về 31/11-2/12/2026|không hợp lệ",
            "Đổi ngày về 30/12-2/1/2027|chưa rõ năm",
            "Đổi ngày về 5–7/12/2026 hoặc 8–10/12/2026|",
            "Đổi ngày về 5–7/12|"})
    void invalidOrAmbiguousStayIsClarifiedWithoutPatch(String utterance, String expected) {
        var id = "bad-" + Math.abs(utterance.hashCode()); selectedRoom(id, SearchCriteriaState.Origin.USER_CONFIRMED);
        var resolved = new VietnameseContextResolver().resolve(utterance, store.findById(id).orElseThrow(), clock);
        assertThat(resolved.patch()).isEmpty(); assertThat(resolved.clarification()).isNotNull();
        if (expected != null) assertThat(resolved.clarification()).contains(expected);
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"Đổi ngày về 30–32/12/2026|NLU_CLARIFICATION", "Đổi ngày về 5–7/12/2026 hoặc 8–10/12/2026|NLU_CLARIFICATION",
            "Đổi ngày về 7–5/12/2026|INVALID_CRITERIA", "Đổi ngày về 5–7/12/2026 và đặt phòng luôn|UNSUPPORTED"})
    void orchestratedInvalidAmbiguousOrWriteStayTextChangesNothing(String utterance, String category) {
        var id = "turn-" + Math.abs(utterance.hashCode()); long rev = selectedRoom(id, SearchCriteriaState.Origin.USER_CONFIRMED);
        var before = store.findById(id).orElseThrow();
        var result = agent.turnVietnameseWithContext(id, rev, utterance, new AtomicBoolean());
        var after = store.findById(id).orElseThrow();
        assertThat(result.answer().category()).isEqualTo(category); assertThat(dispatched).isEmpty();
        assertThat(after.criteria()).isEqualTo(before.criteria()); assertThat(after.selection()).isNotNull();
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"Đổi ngày về 7–5/12/2026|Invalid stay", "Đổi ngày về 1/12/2026 đến 5/1/2027|Invalid stay", "Đổi ngày về 1–3/11/2026|Past stay"})
    void outOfOrderTooLongOrPastStayUsesExistingValidator(String utterance, String reason) {
        var id = "order-" + Math.abs(utterance.hashCode()); selectedRoom(id, SearchCriteriaState.Origin.USER_CONFIRMED);
        assertThatThrownBy(() -> new VietnameseContextResolver().resolve(utterance, store.findById(id).orElseThrow(), clock))
                .isInstanceOf(VietnameseContextResolver.ValidationFailure.class).hasRootCauseMessage(reason);
    }

    // ---------------------------------------------------------------- retention
    @Test void stayOnlyChangeRetainsIdentityWithOriginalTtlAndRechecksAvailability() {
        long rev = selectedRoom("keep", SearchCriteriaState.Origin.USER_CONFIRMED);
        var before = store.findById("keep").orElseThrow();
        var result = agent.turnVietnameseWithContext("keep", rev, "Đổi ngày về 5–7/12/2026 trong khi lượt cũ đang tải.", new AtomicBoolean());
        var state = store.findById("keep").orElseThrow();
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(state.criteria().revision()).isEqualTo(before.criteria().revision() + 1);
        assertThat(a05(dispatched, "2026-12-05")).isEqualTo(1); assertThat(a05(dispatched, "2026-12-01")).isZero();
        assertThat(dispatched.getFirst()).contains("/api/v1/" + R);
        var availability = result.answer().facts().stream().filter(f -> f.toolId() == ToolId.A05).findFirst().orElseThrow();
        assertThat(availability.criteriaRevision()).isEqualTo(state.criteria().revision());
        assertThat(availability.values().path("available").booleanValue()).isFalse();
        assertThat(availability.values().path("availableRooms").intValue()).isZero();
        assertThat(availability.values().path("reservationHold").booleanValue()).isFalse();
        assertThat(result.answer().facts()).allMatch(f -> f.criteriaRevision() == state.criteria().revision());
        assertThat(result.answer().message()).contains("không giữ chỗ");
        assertThat(state.selection().scope(state, PolicyExecutor.Intent.AVAILABILITY, clock)).contains(new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, H, R));
        // TTL is the original identity evidence TTL: never extended by the retention or the fresh READ.
        clock.advance(Duration.ofSeconds(31));
        assertThat(state.selection().scope(state, PolicyExecutor.Intent.ROOM_DETAIL, clock)).isEmpty();
    }
    @Test void availableNewDatesAndDoublyRetainedSelection() {
        unavailableForNewDates = false;
        long rev = selectedRoom("twice", SearchCriteriaState.Origin.USER_CONFIRMED);
        var first = agent.turnVietnameseWithContext("twice", rev, "Đổi sang 05/12/2026 đến 07/12/2026.", new AtomicBoolean());
        assertThat(first.answer().facts().stream().filter(f -> f.toolId() == ToolId.A05).findFirst().orElseThrow().values().path("available").booleanValue()).isTrue();
        // Phase 10 contract C1: the relative shift grammar (R127) is retired; the second date change is now written as the
        // absolute pair it compiled to (was "Dời lịch thêm 2 ngày."), which keeps this test's subject: a twice-retained selection.
        var second = agent.turnVietnameseWithContext("twice", first.stateRevision(), "Đổi sang 07/12/2026 đến 09/12/2026.", new AtomicBoolean());
        assertThat(second.answer().category()).isEqualTo("GROUNDED"); assertThat(a05(dispatched, "2026-12-07")).isEqualTo(1);
    }
    @Test void unconfirmedOccupancyIsNotPromotedAndDispatchesNothing() {
        long rev = selectedRoom("d3", SearchCriteriaState.Origin.USER_PROVIDED);
        var result = agent.turnVietnameseWithContext("d3", rev, "Đổi ngày về 5–7/12/2026", new AtomicBoolean());
        var state = store.findById("d3").orElseThrow();
        assertThat(result.answer().category()).isEqualTo("NEED_OCCUPANCY"); assertThat(dispatched).isEmpty();
        assertThat(state.criteria().hasOccupancy()).isFalse();
        assertThat(state.criteria().slots().get("adults").origin()).isEqualTo(SearchCriteriaState.Origin.USER_PROVIDED);
        assertThat(state.selection()).isNotNull(); // identity kept; availability still needs a D3 confirmation
    }
    @Test void changedOccupancyOrDestinationDropsSelectionAndBlocksAvailability() {
        long rev = selectedRoom("occ", SearchCriteriaState.Origin.USER_CONFIRMED);
        var occ = agent.turnVietnameseWithContext("occ", rev, "Đổi ngày về 5–7/12/2026 và thêm 1 người lớn", new AtomicBoolean());
        var state = store.findById("occ").orElseThrow();
        assertThat(state.selection()).isNotNull(); assertThat(state.criteria().hasOccupancy()).isTrue();
        assertThat(occ.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(state.criteria().confirmed("checkIn").asText()).isEqualTo("2026-12-01");
        assertThat(a05(dispatched, "2026-12-05")).isZero(); assertThat(occ.answer().facts()).isEmpty();
        long rev2 = selectedRoom("city", SearchCriteriaState.Origin.USER_CONFIRMED);
        // Phase 10 batch 3c: "Đổi điểm đến sang X" (R165/R179) is retired; the regex asks again and nothing changes (expectation
        // changed: selection dropped → NLU_CLARIFICATION, selection and criteria kept). "Đổi sang X" still changes the city.
        var cityBefore = store.findById("city").orElseThrow().criteria();
        var asked = agent.turnVietnameseWithContext("city", rev2, "Đổi điểm đến sang Huế", new AtomicBoolean());
        assertThat(asked.answer().category()).isEqualTo("NLU_CLARIFICATION"); assertThat(asked.budget().httpAttempts()).isZero();
        assertThat(store.findById("city").orElseThrow().selection()).isNotNull();
        assertThat(store.findById("city").orElseThrow().criteria()).isEqualTo(cityBefore);
        agent.turnVietnameseWithContext("city", asked.stateRevision(), "Đổi sang Huế", new AtomicBoolean());
        assertThat(store.findById("city").orElseThrow().selection()).isNull(); assertThat(dispatched).noneMatch(c -> c.contains("availability/check"));
    }
    @Test void expiredSelectionIsNotRetainedAndExplicitRetentionAsksToReselect() {
        long rev = selectedRoom("expired", SearchCriteriaState.Origin.USER_CONFIRMED);
        clock.advance(Duration.ofSeconds(31));
        var result = agent.turnVietnameseWithContext("expired", rev, "Vẫn phòng này nhưng đổi ngày sang 5-7/12/2026.", new AtomicBoolean());
        var state = store.findById("expired").orElseThrow();
        assertThat(result.answer().category()).isEqualTo("SELECTION_REQUIRED"); assertThat(dispatched).isEmpty();
        assertThat(state.selection()).isNull(); assertThat(state.criteria().confirmed("checkIn").asText()).isEqualTo("2026-12-05");
    }
    @Test void freshAvailabilityFailureIsSafeAndNeverFallsBackToOldAvailability() {
        unavailableForNewDates = false;
        long rev = selectedRoom("fail", SearchCriteriaState.Origin.USER_CONFIRMED);
        agent.close();
        agent = new AgentOrchestrator(limits().withNlu(com.example.aiagent.config.AgentProperties.Nlu.HYBRID),
                (request, control) -> text(HybridV4R3OrchestrationTest.question("AVAILABILITY", "{\"kind\":\"SELECTED\",\"span\":\"đã chọn\"}")),
                registry, store, clock, new SimpleMeterRegistry(), null, AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS, true, true);
        var old = agent.turnVietnameseWithContext("fail", rev, "Kiểm tra phòng đã chọn cho lịch của tôi", new AtomicBoolean());
        assertThat(old.answer().facts().stream().anyMatch(f -> f.toolId() == ToolId.A05 && f.values().path("available").booleanValue())).isTrue();
        availabilityStatus = 503;
        var result = agent.turnVietnameseWithContext("fail", old.stateRevision(), "Đổi ngày về 5–7/12/2026", new AtomicBoolean());
        var state = store.findById("fail").orElseThrow();
        assertThat(result.answer().category()).isEqualTo("READ_UNAVAILABLE"); assertThat(result.answer().facts()).isEmpty();
        assertThat(new EvidenceLedger(state.evidence(), state.criteria().revision(), "check", clock).current()).noneMatch(r -> r.toolId() == ToolId.A05);
    }
    @Test void retentionRejectsForeignConversationAndBrokenParentRelationship() {
        selectedRoom("scope", SearchCriteriaState.Origin.USER_CONFIRMED);
        var state = store.findById("scope").orElseThrow();
        var next = state.criteria().update(patch("{\"checkIn\":\"2026-12-05\",\"checkOut\":\"2026-12-07\"}", SearchCriteriaState.Origin.USER_PROVIDED), clock);
        assertThat(state.selection().retainForStayChange(state, next, clock)).isPresent();
        var foreign = new ConversationState("other", state.revision(), 0, List.of(), state.criteria(), state.evidence(), state.lastActivity(), state.expiresAt(), state.selection());
        assertThat(state.selection().retainForStayChange(foreign, next, clock)).isEmpty();
        var record = state.evidence().getFirst();
        var broken = new EvidenceLedger.Record(record.id(), record.toolId(), record.fingerprint(), record.sourceRoute(), record.requestId(), record.retrievedAt(),
                record.checkedAt(), record.criteriaRevision(), record.hotelIds(), Map.of(R, PublicApiHarness.H2), record.facts(), record.status(), record.turnId());
        var reparented = new ConversationState(state.conversationId(), state.revision(), 0, List.of(), state.criteria(), List.of(broken), state.lastActivity(), state.expiresAt(), state.selection());
        assertThat(state.selection().retainForStayChange(reparented, next, clock)).isEmpty();
        var provenance = state.criteria().update(patch("{\"rooms\":1,\"adults\":2,\"children\":0,\"checkIn\":\"2026-12-05\",\"checkOut\":\"2026-12-07\"}", SearchCriteriaState.Origin.USER_PROVIDED), clock);
        assertThat(state.selection().retainForStayChange(state, provenance, clock)).isEmpty();
    }
}
