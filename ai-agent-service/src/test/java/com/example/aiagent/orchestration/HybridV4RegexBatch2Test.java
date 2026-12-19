package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.VietnameseContextResolver;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 3 batch 2 through the real orchestrator with a scripted offline model (plumbing only, nothing about real model
 * quality). For each retired sentence (reset R118, relative price R128, explicit ordinal pair R028, name pair R029/R030):
 * the regex resolver asks again; DETERMINISTIC answers that question and changes nothing; HYBRID v4 calls the model exactly
 * once and code applies RESET / the price operation / compare; a model failure keeps the regex question with nothing applied.
 * Contract C1 retired the forms batch 2 kept (R026/R027 group comparisons, R124/R127 date shifts): they now ask again too,
 * and HYBRID v4 reads them as compare FIRST_TWO / CURRENT_PAIR and SHIFT_DAYS with the same cards and dates.
 */
class HybridV4RegexBatch2Test {
    static final String A = "11111111-1111-4111-8111-111111111111", B = "22222222-2222-4222-8222-222222222222";
    static final String BASE = "{\"cityName\":\"Synthetic\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0,"
            + "\"minPrice\":500000,\"maxPrice\":1000000}";
    final OrchestrationTest f = new OrchestrationTest();
    final List<String> paths = new CopyOnWriteArrayList<>();
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> { paths.add(path); return fallback.apply(path); };
    }
    @AfterEach void close() throws Exception { f.close(); }

    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }
    /** A grounded search over the two synthetic cards (A then B) with a price range; returns the state revision. */
    long searched(String id) {
        var result = f.agent().turn(f.request(id, 0, PolicyExecutor.Intent.SEARCH, patch(BASE, SearchCriteriaState.Origin.USER_CONFIRMED)));
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        var state = f.store.findById(id).orElseThrow();
        assertThat(state.resultSet().entries()).extracting(ResultSetReferences.Identity::hotelId).containsExactly(A, B);
        paths.clear();
        return result.stateRevision();
    }
    void regexAsks(String id, String sentence) {
        var resolved = new VietnameseContextResolver().resolve(sentence, f.store.findById(id).orElseThrow(), f.clock);
        assertThat(resolved.clarification()).as(sentence).isNotBlank();
        assertThat(resolved.patch()).as(sentence).isEmpty();
        assertThat(resolved.reset()).as(sentence).isFalse();
        assertThat(resolved.comparison()).as(sentence).isNull();
    }
    static String reset(String span) { return "{\"action\":\"RESET\",\"intent\":\"SEARCH\",\"resetSpan\":\"" + span + "\"}"; }
    static String price(String op, String field, long amount, String span) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"" + op + "\",\"field\":\"" + field + "\",\"amountVnd\":" + amount + ",\"span\":\"" + span + "\"}]}";
    }
    /** Every retired sentence with the v4 draft the scripted model returns for it. */
    static final Map<String, String> RETIRED = Map.of(
            "Tìm lại từ đầu", reset("Tìm lại từ đầu"),
            "Bắt đầu tìm khách sạn mới", reset("Bắt đầu tìm khách sạn mới"),
            "Xóa các tiêu chí tìm kiếm trước", reset("Xóa các tiêu chí tìm kiếm trước"),
            "Giảm mức giá tối đa 200 nghìn", price("SUBTRACT", "maxPrice", 200000, "Giảm mức giá tối đa 200 nghìn"),
            "Tăng mức giá tối thiểu 100 nghìn", price("ADD", "minPrice", 100000, "Tăng mức giá tối thiểu 100 nghìn"),
            "So sánh khách sạn thứ nhất và thứ hai", compareDraft(ordinalRef(1, "thứ nhất"), ordinalRef(2, "thứ hai")),
            "So sánh khách sạn số 2 và số 1", compareDraft(ordinalRef(2, "số 2"), ordinalRef(1, "số 1")),
            "Khách sạn \"Synthetic A\" hay \"Synthetic B\" rẻ hơn?", compareDraft(nameRef("Synthetic A"), nameRef("Synthetic B")));

    @ParameterizedTest @ValueSource(strings = {"Tìm lại từ đầu", "Bắt đầu tìm khách sạn mới", "Xóa các tiêu chí tìm kiếm trước"})
    void resetSentencesAskUnderDeterministicAndV4ClearsEveryCriterion(String sentence) {
        long revision = searched("reset");
        regexAsks("reset", sentence);
        var calls = f.model.get();
        var result = turn(f.hybridV4(RETIRED::get), "reset", revision, sentence);
        assertThat(f.model.get()).isEqualTo(calls + 1);
        // The same question the retired grammar answered, and every slot cleared.
        assertThat(result.answer().message()).isEqualTo("Đã xóa tiêu chí tìm kiếm. Bạn muốn tìm ở đâu?");
        assertThat(f.store.findById("reset").orElseThrow().criteria().slots()).isEmpty();
        assertThat(paths).isEmpty();
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "Giảm mức giá tối đa 200 nghìn|maxPrice|800000",
            "Tăng mức giá tối thiểu 100 nghìn|minPrice|600000"})
    void relativePriceAsksUnderDeterministicAndV4AppliesTheOperation(String sentence, String field, String expected) {
        long revision = searched("price");
        regexAsks("price", sentence);
        var calls = f.model.get();
        turn(f.hybridV4(RETIRED::get), "price", revision, sentence);
        assertThat(f.model.get()).isEqualTo(calls + 1);
        assertThat(f.store.findById("price").orElseThrow().criteria().confirmed(field).decimalValue()).isEqualByComparingTo(expected);
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "So sánh khách sạn thứ nhất và thứ hai|A|B",
            "So sánh khách sạn số 2 và số 1|B|A",
            "Khách sạn \"Synthetic A\" hay \"Synthetic B\" rẻ hơn?|A|B"})
    void comparisonPairAsksUnderDeterministicAndV4ComparesTheSameCards(String sentence, String first, String second) {
        long revision = searched("compare");
        regexAsks("compare", sentence);
        var calls = f.model.get();
        var result = turn(f.hybridV4(RETIRED::get), "compare", revision, sentence);
        assertThat(f.model.get()).isEqualTo(calls + 1);
        assertThat(result.answer().category()).as(result.answer().message()).isNotIn("SELECTION_REQUIRED", "NLU_CLARIFICATION");
        String a = first.equals("A") ? A : B, b = second.equals("A") ? A : B;
        assertThat(paths.stream().filter(p -> !p.contains("offers/page")).anyMatch(p -> p.contains(a))).isTrue();
        assertThat(paths.stream().filter(p -> !p.contains("offers/page")).anyMatch(p -> p.contains(b))).isTrue();
        assertThat(f.store.findById("compare").orElseThrow().selection()).as("a compare never selects").isNull();
    }
    /** DETERMINISTIC (the context agent without a model): the regex question, nothing applied, no READ. */
    @ParameterizedTest @MethodSource("retiredSentences")
    void deterministicAsksAgainAndChangesNothing(String sentence) {
        long revision = searched("det");
        var before = f.store.findById("det").orElseThrow().criteria();
        var question = new VietnameseContextResolver().resolve(sentence, f.store.findById("det").orElseThrow(), f.clock).clarification();
        var result = turn(f.agent(), "det", revision, sentence);
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(result.answer().message()).isEqualTo(question);
        assertThat(f.store.findById("det").orElseThrow().criteria()).isEqualTo(before);
        assertThat(result.budget().httpAttempts()).isZero();
        assertThat(result.budget().modelRequests()).isZero();
    }
    /** A model failure or timeout keeps the regex question: nothing applied, no READ. */
    @ParameterizedTest @MethodSource("retiredSentences")
    void modelFailureKeepsTheRegexQuestion(String sentence) {
        for (var category : List.of(ProviderException.Category.TIMEOUT, ProviderException.Category.UNAVAILABLE)) {
            String id = "fail-" + category;
            long revision = searched(id);
            var before = f.store.findById(id).orElseThrow();
            var question = new VietnameseContextResolver().resolve(sentence, before, f.clock).clarification();
            var calls = new AtomicInteger();
            var broken = new AgentOrchestrator(limits().withNlu(AgentProperties.Nlu.HYBRID), (request, control) -> {
                calls.incrementAndGet(); throw new ProviderException(category);
            }, f.registry, f.store, f.clock, f.meters, null, AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS, true, true);
            f.agents.add(broken);
            var result = turn(broken, id, revision, sentence);
            assertThat(calls).as(sentence).hasValue(1);
            assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
            assertThat(result.answer().message()).isEqualTo(question);
            assertThat(f.store.findById(id).orElseThrow().criteria()).isEqualTo(before.criteria());
            assertThat(result.budget().httpAttempts()).isZero();
        }
    }
    static List<String> retiredSentences() { return List.copyOf(new TreeSet<>(RETIRED.keySet())); }

    // ---- Phase 10 contract C1: R026/R027 (group comparisons) and R124/R127 (relative date shift) are retired as well ----
    // Expectation changed: these tests asserted the forms stayed on the fast path with no model call. Now the regex asks
    // again and HYBRID v4 calls the model once (compare FIRST_TWO / CURRENT_PAIR, SHIFT_DAYS); the cards compared and the
    // dates written are the same as the retired grammar gave.
    static String shiftDraft(int amount, String target, String span) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":" + amount
                + (target == null ? "" : ",\"target\":\"" + target + "\"") + ",\"span\":\"" + span + "\"}]}";
    }
    static final Map<String, String> RETIRED_C1 = Map.of(
            "So sánh hai khách sạn đầu tiên", groupDraft("FIRST_TWO", "hai khách sạn đầu tiên"),
            "So sánh hai khách sạn vừa tìm", groupDraft("CURRENT_PAIR", "hai khách sạn vừa tìm"),
            "Khách sạn nào phù hợp hơn?", groupDraft("CURRENT_PAIR", "Khách sạn nào"),
            "Dời lịch thêm 2 ngày", shiftDraft(2, null, "Dời lịch thêm 2 ngày"),
            "Trả phòng thêm 1 ngày", shiftDraft(1, "CHECK_OUT", "Trả phòng thêm 1 ngày"),
            "Đổi cả ngày nhận và trả phòng sớm hơn 1 ngày", shiftDraft(1, null, "Đổi cả ngày nhận và trả phòng sớm hơn 1 ngày"));
    @ParameterizedTest @ValueSource(strings = {"So sánh hai khách sạn đầu tiên", "So sánh hai khách sạn vừa tìm", "Khách sạn nào phù hợp hơn?"})
    void groupComparisonAsksUnderDeterministicAndV4ComparesTheSameCards(String sentence) {
        long revision = searched("kept");
        regexAsks("kept", sentence);
        var calls = f.model.get();
        var result = turn(f.hybridV4(RETIRED_C1::get), "kept", revision, sentence);
        assertThat(f.model.get()).isEqualTo(calls + 1);
        assertThat(result.answer().category()).as(result.answer().message()).isNotIn("SELECTION_REQUIRED", "NLU_CLARIFICATION");
        assertThat(paths.stream().filter(p -> !p.contains("offers/page")).anyMatch(p -> p.contains(A))).isTrue();
        assertThat(paths.stream().filter(p -> !p.contains("offers/page")).anyMatch(p -> p.contains(B))).isTrue();
        assertThat(f.store.findById("kept").orElseThrow().selection()).as("a compare never selects").isNull();
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "Dời lịch thêm 2 ngày|2026-12-03|2026-12-05",
            "Trả phòng thêm 1 ngày|2026-12-01|2026-12-04",
            "Đổi cả ngày nhận và trả phòng sớm hơn 1 ngày|2026-11-30|2026-12-02"})
    void shiftAsksUnderDeterministicAndV4WritesTheSameDates(String sentence, String checkIn, String checkOut) {
        long revision = searched("shift");
        regexAsks("shift", sentence);
        var calls = f.model.get();
        turn(f.hybridV4(RETIRED_C1::get), "shift", revision, sentence);
        assertThat(f.model.get()).isEqualTo(calls + 1);
        var criteria = f.store.findById("shift").orElseThrow().criteria();
        assertThat(criteria.confirmed("checkIn").asText()).isEqualTo(checkIn);
        assertThat(criteria.confirmed("checkOut").asText()).isEqualTo(checkOut);
    }
    /** DETERMINISTIC (the context agent without a model): the C1 forms ask again too, nothing applied, no READ. */
    @ParameterizedTest @MethodSource("retiredC1Sentences")
    void deterministicAsksAgainForC1Forms(String sentence) {
        long revision = searched("det-c1");
        var before = f.store.findById("det-c1").orElseThrow().criteria();
        var result = turn(f.agent(), "det-c1", revision, sentence);
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(f.store.findById("det-c1").orElseThrow().criteria()).isEqualTo(before);
        assertThat(result.budget().httpAttempts()).isZero();
        assertThat(result.budget().modelRequests()).isZero();
    }
    static List<String> retiredC1Sentences() { return List.copyOf(new TreeSet<>(RETIRED_C1.keySet())); }
}
