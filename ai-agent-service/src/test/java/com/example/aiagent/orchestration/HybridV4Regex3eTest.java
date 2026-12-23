package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.VietnameseContextResolver;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.HybridV4Regex3cTest.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 batch 3e through the real orchestrator with a scripted offline model (plumbing only, nothing about real model quality).
 * For each phrasing the grammar no longer reads ("chỗ nghỉ" R132, "cho đoàn" R133, "vào ngày" R134, "bỏ giới hạn giá / số sao"
 * R161, "bỏ (bộ lọc) giá / số sao / tên khách sạn" R186 with R177 and its part of R206): DETERMINISTIC asks and changes nothing;
 * HYBRID v4 calls the model exactly once and code applies the reading; a model failure keeps the regex question. Also pinned: a
 * removal joined to another criterion is never applied in half, and the plain sentences stay on the fast path with no request.
 */
class HybridV4Regex3eTest {
    static final String FILTERED = "{\"cityName\":\"Vũng Tàu\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0,"
            + "\"maxPrice\":2000000,\"starRatings\":[3],\"hotelName\":\"Synthetic\"}";
    static final List<String> FIELDS = List.of("cityName", "hotelName", "checkIn", "checkOut", "adults", "children", "rooms", "minPrice", "maxPrice", "starRatings");
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { f.close(); }

    /** A search with dates, a confirmed group and three filters (price, stars, hotel name); returns the state revision. */
    long searched(String id) {
        var result = f.agent().turn(f.request(id, 0, PolicyExecutor.Intent.SEARCH, patch(FILTERED, SearchCriteriaState.Origin.USER_CONFIRMED)));
        assertThat(criteria(id).confirmed("hotelName").asText()).isEqualTo("Synthetic");
        return result.stateRevision();
    }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }
    /** The confirmed criteria as text, sorted by field. */
    Map<String, String> confirmed(String id) {
        var all = new TreeMap<String, String>();
        for (String field : FIELDS) if (criteria(id).confirmed(field) != null) all.put(field, criteria(id).confirmed(field).toString());
        return all;
    }
    static String draft(String intent, String... parts) { return "{\"action\":\"CRITERIA\",\"intent\":\"" + intent + "\"," + String.join(",", parts) + "}"; }
    static String slotsOf(String... slots) { return "\"slots\":{" + String.join(",", slots) + "}"; }
    static String stay(String span, String in, String out) {
        return "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"" + span + "\",\"checkIn\":\"" + in + "\"" + (out == null ? "" : ",\"checkOut\":\"" + out + "\"") + "}";
    }
    static String remove(String field, String span) { return "\"operations\":[{\"op\":\"REMOVE\",\"field\":\"" + field + "\",\"span\":\"" + span + "\"}]"; }

    /** sentence | the v4 draft of the scripted model | the criteria that change (null = removed); every other one must stay. */
    record Form(String group, String sentence, String draft, Map<String, String> changes) {
        @Override public String toString() { return group + " " + sentence; }
    }
    static Map<String, String> changes(String... pairs) {
        var map = new HashMap<String, String>();
        for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return map;
    }
    static List<Form> retired() {
        return List.of(
                new Form("G2", "Tìm chỗ nghỉ 4 sao", draft("SEARCH", slotsOf(stars(4))), changes("starRatings", "[4]")),
                new Form("G2", "tim cho nghi cho 3 nguoi lon", draft("SEARCH", slotsOf(count("adults", 3, "3 nguoi lon"))), changes("adults", "3")),
                new Form("G3", "Cho đoàn 4 người lớn 2 phòng", draft("REFINE", slotsOf(count("adults", 4, "4 người lớn"), count("rooms", 2, "2 phòng"))),
                        changes("adults", "4", "rooms", "2")),
                new Form("G4", "Đổi ngày nhận phòng sang vào ngày 02/12/2026", draft("REFINE", stay("ngày 02/12/2026", "2026-12-02", null)), null),
                new Form("G4", "Vào ngày 05/12/2026 đến 07/12/2026", draft("REFINE", stay("ngày 05/12/2026 đến 07/12/2026", "2026-12-05", "2026-12-07")),
                        changes("checkIn", "\"2026-12-05\"", "checkOut", "\"2026-12-07\"")),
                new Form("G5", "Bỏ giới hạn giá đi", draft("REFINE", remove("price", "Bỏ giới hạn giá")), changes("maxPrice", null)),
                new Form("G5", "Không cần giới hạn số sao nữa", draft("REFINE", remove("starRatings", "Không cần giới hạn số sao")), changes("starRatings", null)),
                new Form("G6", "Bỏ bộ lọc giá", draft("REFINE", remove("price", "Bỏ bộ lọc giá")), changes("maxPrice", null)),
                new Form("G6", "xoá số sao", draft("REFINE", remove("starRatings", "xoá số sao")), changes("starRatings", null)),
                new Form("G6", "không cần tên khách sạn", draft("REFINE", remove("hotelName", "không cần tên khách sạn")), changes("hotelName", null)),
                new Form("G6", "không cần giá", draft("REFINE", remove("price", "không cần giá")), changes("maxPrice", null)),
                new Form("G6", "bỏ giá, khách sạn 4 sao", draft("REFINE", slotsOf(stars(4)), remove("price", "bỏ giá")),
                        changes("maxPrice", null, "starRatings", "[4]")));
    }

    /** DETERMINISTIC: the regex question, nothing applied, no READ, no model request. */
    @ParameterizedTest @MethodSource("retired")
    void deterministicAsksAgainAndChangesNothing(Form form) {
        long revision = searched("det");
        var before = f.store.findById("det").orElseThrow();
        var resolved = new VietnameseContextResolver().resolve(form.sentence(), before, f.clock);
        assertThat(resolved.clarification()).isNotBlank(); assertThat(resolved.patch()).isEmpty();
        var result = turn(f.agent(), "det", revision, form.sentence());
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(result.answer().message()).isEqualTo(resolved.clarification());
        assertThat(criteria("det")).isEqualTo(before.criteria());
        assertThat(result.budget().httpAttempts()).isZero();
        assertThat(result.budget().modelRequests()).isZero();
    }
    /** HYBRID v4: one model request; exactly the named criteria change. */
    @ParameterizedTest @MethodSource("retired")
    void hybridV4AppliesExactlyTheNamedChange(Form form) {
        long revision = searched("v4");
        var expected = new TreeMap<>(confirmed("v4"));
        if (form.changes() == null) { expected.put("checkIn", "\"2026-12-02\""); }
        else form.changes().forEach((field, value) -> { if (value == null) expected.remove(field); else expected.put(field, value); });
        var calls = f.model.get();
        var result = turn(f.hybridV4(u -> u.equals(form.sentence()) ? form.draft() : null), "v4", revision, form.sentence());
        assertThat(f.model.get()).isEqualTo(calls + 1);
        assertThat(result.answer().category()).as(result.answer().message()).isNotIn("NLU_CLARIFICATION", "INVALID_NLU", "UNSUPPORTED");
        assertThat(confirmed("v4")).isEqualTo(expected);
    }
    /** A model failure or timeout keeps the regex question: nothing applied, no READ. */
    @ParameterizedTest @MethodSource("retired")
    void modelFailureKeepsTheRegexQuestion(Form form) {
        for (var category : List.of(ProviderException.Category.TIMEOUT, ProviderException.Category.UNAVAILABLE)) {
            String id = "fail-" + category;
            long revision = searched(id);
            var before = f.store.findById(id).orElseThrow();
            var question = new VietnameseContextResolver().resolve(form.sentence(), before, f.clock).clarification();
            var calls = new AtomicInteger();
            var broken = new AgentOrchestrator(limits().withNlu(AgentProperties.Nlu.HYBRID), (request, control) -> {
                calls.incrementAndGet(); throw new ProviderException(category);
            }, f.registry, f.store, f.clock, f.meters, null, AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS, true, true);
            f.agents.add(broken);
            var result = turn(broken, id, revision, form.sentence());
            assertThat(calls).hasValue(1);
            assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
            assertThat(result.answer().message()).isEqualTo(question);
            assertThat(criteria(id)).isEqualTo(before.criteria());
            assertThat(result.budget().httpAttempts()).isZero();
        }
    }
    /** "bỏ giá, khách sạn 4 sao": the words of the removal are not consumed, so the stars are not applied on their own. */
    @ParameterizedTest @ValueSource(strings = {"bỏ giá, khách sạn 4 sao", "bỏ bộ lọc giá và 4 sao", "không cần giá, 4 sao", "bỏ địa điểm, 4 sao", "xoá tên khách sạn, 4 sao"})
    void aRemovalJoinedToAnotherCriterionIsNeverHalfApplied(String sentence) {
        long revision = searched("half");
        var before = criteria("half");
        var result = turn(f.agent(), "half", revision, sentence);
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(criteria("half")).isEqualTo(before);
        assertThat(result.budget().httpAttempts()).isZero();
    }
    /** Contract v4 has no removal of the destination: the question stays, and a model that tries is refused. */
    @Test void removingTheDestinationStillAsks() {
        long revision = searched("city");
        var before = criteria("city");
        var result = turn(f.hybridV4(u -> draft("REFINE", remove("cityName", "bỏ địa điểm"))), "city", revision, "bỏ địa điểm");
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(criteria("city")).isEqualTo(before);
        assertThat(result.budget().httpAttempts()).isZero();
    }
    /** The sentences batch 3e keeps on the grammar (R076/R077, R168-R170, R195, R135) make no model request. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "Tìm khách sạn ở Huế|cityName|\"Huế\"", "Khám phá Đà Lạt|cityName|\"Đà Lạt\"", "đổi sang Huế|cityName|\"Huế\"",
            "2 người lớn, không có trẻ em, 1 phòng|children|0", "Tìm khách sạn ở Huế ngày 24/12/2026|cityName|\"Huế\"",
            "15 đến 17/12/2026|checkIn|\"2026-12-15\""})
    void plainSentencesStayOnTheFastPath(String sentence, String field, String value) {
        String id = "fast";
        var calls = f.model.get();
        turn(f.hybridV4(u -> { throw new AssertionError("fast path must not call the model"); }), id, 0, sentence);
        assertThat(f.model.get()).isEqualTo(calls);
        assertThat(criteria(id).confirmed(field).toString()).isEqualTo(value);
    }
}
