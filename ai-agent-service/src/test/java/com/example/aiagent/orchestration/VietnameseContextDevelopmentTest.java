package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.VietnameseContextResolver;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static org.assertj.core.api.Assertions.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;

/** Implementation controls, deliberately separate from the frozen conversation evaluation. */
class VietnameseContextDevelopmentTest {
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { f.close(); }
    ConversationState seed(String id) {
        try (var lease = f.store.begin(id, 0)) {
            var s = lease.state();
            lease.commit(new ConversationState(id, 1, 0, List.of(), s.criteria().update(full(), f.clock), List.of(), s.lastActivity(), s.expiresAt()));
        }
        return f.store.findById(id).orElseThrow();
    }
    @ParameterizedTest @CsvSource(delimiter='|', value={
        "Thêm ba người lớn|adults|5", "Bớt một người lớn|adults|1", "Thêm hai trẻ em|children|2", "Thêm một phòng|rooms|2",
        "Ở thêm ba đêm|checkOut|2026-12-06", "Rút ngắn một đêm|checkOut|2026-12-02",
        "Ở thêm một đêm|checkOut|2026-12-04"
    }) void boundedOperationsResolveAgainstSnapshot(String raw, String field, String expected) {
        var s = seed("dev"); var result = new VietnameseContextResolver().resolve(raw, s, f.clock);
        assertThat(result.clarification()).isNotBlank(); assertThat(result.patch()).isEmpty();
        assertThat(f.store.findById("dev").orElseThrow()).isSameAs(s);
        assertThat(s.criteria().slots().get(field).value().asText()).isNotEqualTo(expected);
        if (Set.of("adults", "children", "rooms").contains(field)) {
            var candidate = s.criteria().update(result.patch(), f.clock);
            assertThat(candidate.hasOccupancy()).isTrue();
            assertThat(candidate.slots().get(field).origin()).isEqualTo(SearchCriteriaState.Origin.USER_CONFIRMED);
        }
    }
    // Phase 10 contract C1: the relative date shift grammar (R127) is retired. Expectation changed: DETERMINISTIC asks again
    // (was checkIn 2026-12-03 / 2026-12-02); the HYBRID v4 SHIFT_DAYS operation computes the same checkIn from the same base.
    @ParameterizedTest @CsvSource(delimiter='|', value={
        "Dời cả chuyến đi muộn hơn hai ngày|2|''|2026-12-03", "Nhận phòng muộn hơn một ngày|1|CHECK_IN|2026-12-02"})
    void retiredShiftGrammarAsksAndV4ShiftsTheSameDates(String raw, int amount, String target, String expected) {
        var state = seed("retained");
        var result = new VietnameseContextResolver().resolve(raw, state, f.clock);
        assertThat(result.clarification()).isNotBlank(); assertThat(result.patch()).isEmpty();
        assertThat(f.store.findById("retained").orElseThrow()).isSameAs(state);
        var draft = com.example.aiagent.nlu.HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":"
                + "[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":" + amount
                + (target.isEmpty() ? "" : ",\"target\":\"" + target + "\"") + ",\"span\":\"" + raw + "\"}]}");
        var outcome = com.example.aiagent.nlu.ExtractionValidator.validate(draft, raw, state.criteria(), f.clock);
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(com.example.aiagent.nlu.ExtractionValidator.Kind.ACCEPTED);
        assertThat(outcome.patch().get("checkIn").value().asText()).isEqualTo(expected);
    }
    @ParameterizedTest @ValueSource(strings={"Đổi sang Huế và thêm một người", "Dời lại một ngày", "Giảm ngân sách 500 nghìn", "Thêm một gia đình", "Đổi sang Huế có hồ bơi"})
    void unresolvedClauseDiscardsEveryOperation(String raw) {
        var s = seed("atomic"); var result = new VietnameseContextResolver().resolve(raw, s, f.clock);
        assertThat(result.clarification()).isNotNull(); assertThat(result.patch()).isEmpty();
        assertThat(f.store.findById("atomic").orElseThrow()).isSameAs(s);
    }
    @ParameterizedTest @ValueSource(strings={"Bớt ba người lớn", "Giảm một phòng", "Ở thêm 99 đêm", "Thêm một người lớn và đổi thành 4 người lớn", "Thêm một phòng và thêm hai phòng"})
    void invalidOrConflictingOperationsNeverCommit(String raw) {
        var s = seed("invalid"); var a = f.agent(List.of());
        var r = a.turnVietnameseWithContext("invalid", 1, raw, new AtomicBoolean());
        assertThat(r.answer().category()).isEqualTo(raw.contains(" và ") ? "INVALID_NLU" : "NLU_CLARIFICATION");
        assertThat(f.store.findById("invalid").orElseThrow().criteria()).isEqualTo(s.criteria()); assertThat(f.http).hasValue(0);
    }
    @Test void incompleteAccumulationAndSingleSlotAnswerNeverConfirmInheritedTuple() {
        var a = f.agent(List.of());
        a.turnVietnameseWithContext("slots", 0, "Từ 05/12/2026 đến 07/12/2026", new AtomicBoolean());
        a.turnVietnameseWithContext("slots", 1, "2 người lớn, 0 trẻ em", new AtomicBoolean());
        var before = f.store.findById("slots").orElseThrow();
        assertThat(before.pendingClarification().slot()).isEqualTo(PendingClarification.Slot.DESTINATION);
        a.turnVietnameseWithContext("slots", 2, "Đà Lạt", new AtomicBoolean());
        var s = f.store.findById("slots").orElseThrow();
        assertThat(s.pendingClarification().slot()).isEqualTo(PendingClarification.Slot.ROOMS);
        a.turnVietnameseWithContext("slots", 3, "2", new AtomicBoolean());
        var after = f.store.findById("slots").orElseThrow();
        assertThat(after.criteria().confirmed("rooms").intValue()).isEqualTo(2);
        assertThat(after.criteria().hasOccupancy()).isFalse(); assertThat(f.http).hasValue(0);
    }
    @Test void competingRelativeTurnsHaveOneCommitAndNoLostUpdate() throws Exception {
        seed("race"); var a = f.agent(List.of()); var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<AgentOrchestrator.Result> task = () -> { gate.await(); return a.turnVietnameseWithContext("race", 1, "Thêm một người lớn", new AtomicBoolean()); };
            var one = pool.submit(task); var two = pool.submit(task); gate.countDown();
            var outcomes = List.of(one.get(), two.get());
            assertThat(outcomes.stream().filter(r -> Set.of("REVISION_CONFLICT", "SESSION_BUSY").contains(r.answer().category())).count()).isEqualTo(1);
            assertThat(f.store.findById("race").orElseThrow().revision()).isEqualTo(2);
            assertThat(f.store.findById("race").orElseThrow().criteria().confirmed("adults").intValue()).isEqualTo(2);
        }
    }
    @Test void cancellationAfterInterpretationOrReadDispatchDoesNotCommit() {
        // Phase 3b: cancellation now arrives while the application-planned READ is in flight (no model dispatch exists).
        var s = seed("cancel"); var cancelled = new AtomicBoolean();
        var page = f.body;
        f.body = p -> { cancelled.set(true); return page.apply(p); };
        var a = f.agent();
        var result = a.turnVietnameseWithContext("cancel", 1, "Đổi sang Huế", cancelled);
        assertThat(result.answer().category()).isEqualTo("CANCELLED");
        assertThat(f.store.findById("cancel").orElseThrow()).isSameAs(s); assertThat(f.http).hasValue(1); assertThat(f.model).hasValue(0);
    }
    @Test void priceArithmeticPreservesBigDecimalWithoutFloatingPointConversion() {
        var initial = seed("decimal");
        var amount = new java.math.BigDecimal("9007199254740993.125");
        var criteria = initial.criteria().update(Map.of("maxPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(amount), SearchCriteriaState.Origin.USER_PROVIDED)), f.clock);
        var snapshot = new ConversationState("decimal", 1, 0, List.of(), criteria, List.of(), initial.lastActivity(), initial.expiresAt());
        // Phase 10 step 3 batch 2: the relative price grammar (R128) is retired. Expectation changed: DETERMINISTIC asks again
        // (was maxPrice 9007199254740992.125); the HYBRID v4 operation computes the same exact BigDecimal from the same base.
        var result = new VietnameseContextResolver().resolve("Giảm mức giá tối đa 1 VND", snapshot, f.clock);
        assertThat(result.clarification()).isNotBlank(); assertThat(result.patch()).isEmpty();
        var draft = com.example.aiagent.nlu.HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":"
                + "[{\"op\":\"SUBTRACT\",\"field\":\"maxPrice\",\"amountVnd\":1,\"span\":\"Giảm mức giá tối đa 1 VND\"}]}");
        var outcome = com.example.aiagent.nlu.ExtractionValidator.validate(draft, "Giảm mức giá tối đa 1 VND", criteria, f.clock);
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(com.example.aiagent.nlu.ExtractionValidator.Kind.ACCEPTED);
        assertThat(outcome.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("9007199254740992.125");
    }
    @Test void selectedRoomUsesExistingBindingAndFreshReadWithoutInventingIdentity() {
        var a = f.agent();
        var initial = a.turn(f.request("room-context", 0, PolicyExecutor.Intent.ROOM_DETAIL, full()));
        var state = f.store.findById("room-context").orElseThrow();
        var record = state.evidence().stream().filter(e -> e.toolId() == com.example.aiagent.tools.ToolId.A04).findFirst().orElseThrow();
        long revision = a.selectTarget("room-context", initial.stateRevision(), record.id(), SelectedTarget.Type.ROOM, 0);
        var next = f.selectedQuestion("ROOM_DETAIL").turnVietnameseWithContext("room-context", revision, "Phòng vừa xem", new AtomicBoolean());
        assertThat(next.answer().category()).isEqualTo("GROUNDED"); assertThat(next.budget().httpAttempts()).isEqualTo(1);
        assertThat(next.answer().facts()).allMatch(fact -> fact.values().path("roomTypeId").asText().equals(R));
        var bound = f.store.findById("room-context").orElseThrow();
        assertThat(bound.selection()).isNotNull(); assertThat(bound.resultSet()).isNull();
        var ordinal = f.hybridV4(u -> HybridV4R3OrchestrationTest.question("HOTEL_DETAIL", ordinalRef(2, "thứ hai"))).turnVietnameseWithContext("room-context", bound.revision(), "Khách sạn thứ hai", new AtomicBoolean());
        assertThat(ordinal.answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(ordinal.budget().httpAttempts()).isZero(); // never substitute an unrelated selected entity
    }
    @Test void recordSimpleLocalProcessingTimings() throws Exception {
        var s = seed("timing"); var resolver = new VietnameseContextResolver();
        var patch = resolver.resolve("Thêm một người lớn", s, f.clock).patch();
        var report = JSON.createObjectNode().put("unit", "nanoseconds").put("warmups", 3).put("iterations", 100)
                .put("boundary", "Same JVM; local CPU only; includes allocation, no network/model/lease/commit. Not a latency SLA.");
        var operations = new LinkedHashMap<String,Runnable>();
        operations.put("singleUtteranceParser", () -> new com.example.aiagent.nlu.VietnameseParser().extract("Tìm khách sạn ở Huế", f.clock));
        operations.put("contextResolutionAndCompilation", () -> resolver.resolve("Đổi sang Hà Nội, thêm một người lớn", s, f.clock));
        operations.put("relativeOperationCompilation", () -> resolver.resolve("Ở thêm một đêm", s, f.clock));
        operations.put("stateValidationAndAllocation", () -> s.criteria().update(patch, f.clock));
        // Measure the existing identity resolver on an actual issued result set.
        var a = f.agent();
        f.body = path -> {
            var body = f.fixtures.path("PAGE").path("body").deepCopy();
            for (var item : body.path("content")) for (String key : List.of("checkIn", "checkOut", "checkedAt", "availableRooms")) ((com.fasterxml.jackson.databind.node.ObjectNode)item.path("offer")).putNull(key);
            return body.toString();
        };
        a.turnVietnameseWithContext("reference-timing", 0, "Tìm khách sạn ở Huế", new AtomicBoolean());
        var bound = f.store.findById("reference-timing").orElseThrow(); assertThat(bound.resultSet()).isNotNull();
        operations.put("referenceIdentityResolution", () -> bound.resultSet().resolveOne(bound, f.clock, 1));
        operations.forEach((name,action) -> {
            for (int i=0;i<3;i++) action.run(); var samples = new ArrayList<Long>();
            for (int i=0;i<100;i++) { long start=System.nanoTime(); action.run(); samples.add(System.nanoTime()-start); }
            Collections.sort(samples); report.putObject(name).put("median",samples.get(50)).put("p95",samples.get(94)).put("max",samples.getLast());
        });
        java.nio.file.Files.writeString(java.nio.file.Path.of("target/context-performance.json"), report.toPrettyString());
    }
}
