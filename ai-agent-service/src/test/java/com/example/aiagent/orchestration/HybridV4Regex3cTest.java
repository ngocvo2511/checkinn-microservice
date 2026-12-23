package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.VietnameseContextResolver;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 3 batch 3c through the real orchestrator with a scripted offline model (plumbing only, nothing about real model
 * quality). For each phrasing the parser no longer rewrites (preambles R155/R156, "nơi lưu trú / chỗ nào nghỉ" R157-R159, polite
 * endings R160, the undated reference-price question R164, "đổi điểm đến sang" R165/R179, "chỉ giữ N sao" R167/R181): the regex
 * asks again; DETERMINISTIC answers that question and changes nothing; HYBRID v4 calls the model exactly once and code applies the
 * reading; a model failure keeps the regex question. Also pinned: the plain sentences stay on the fast path with no request, the
 * negation net R175-R177 still asks, and the two forms kept on purpose (R154, R166/R180) are read as before.
 */
class HybridV4Regex3cTest {
    static final String BASE = "{\"cityName\":\"Vũng Tàu\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0}";
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { f.close(); }

    static AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }
    /** A grounded search in Vũng Tàu with dates and a confirmed group; returns the state revision. */
    long searched(String id) {
        var result = f.agent().turn(f.request(id, 0, PolicyExecutor.Intent.SEARCH, patch(BASE, SearchCriteriaState.Origin.USER_CONFIRMED)));
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        return result.stateRevision();
    }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }
    static String slots(String intent, String slots) { return "{\"action\":\"CRITERIA\",\"intent\":\"" + intent + "\",\"slots\":{" + slots + "}}"; }
    static String city(String value, String span) { return "\"cityName\":{\"value\":\"" + value + "\",\"span\":\"" + span + "\",\"inferred\":false}"; }
    static String stars(int n) { return "\"starRatings\":{\"value\":[" + n + "],\"span\":\"" + n + " sao\",\"inferred\":false}"; }
    static String count(String field, int n, String span) { return "\"" + field + "\":{\"value\":" + n + ",\"span\":\"" + span + "\",\"inferred\":false}"; }

    /** sentence | the v4 draft of the scripted model | the city and the stars after the turn (the BASE value when the sentence names none). */
    record Form(String group, String sentence, String draft, String city, Integer stars) {
        @Override public String toString() { return group + " " + sentence; }
    }
    static List<Form> retired() {
        return List.of(
                new Form("G1", "Tìm giúp mình khách sạn ở Huế", slots("SEARCH", city("Huế", "Huế")), "Huế", null),
                new Form("G1", "Kiếm giúp tôi khách sạn 4 sao ở Đà Lạt", slots("SEARCH", city("Đà Lạt", "Đà Lạt") + "," + stars(4)), "Đà Lạt", 4),
                new Form("G1", "Chỉ xem danh sách khách sạn ở Nha Trang", slots("SEARCH", city("Nha Trang", "Nha Trang")), "Nha Trang", null),
                new Form("G2", "Cho tôi xem nơi lưu trú tại Huế", slots("SEARCH", city("Huế", "Huế")), "Huế", null),
                new Form("G2", "Có chỗ nào nghỉ ở Đà Nẵng", slots("SEARCH", city("Đà Nẵng", "Đà Nẵng")), "Đà Nẵng", null),
                new Form("G2", "Tìm nơi lưu trú 3 sao ở Phú Quốc", slots("SEARCH", city("Phú Quốc", "Phú Quốc") + "," + stars(3)), "Phú Quốc", 3),
                new Form("G3", "Tìm khách sạn ở Nha Trang nha", slots("SEARCH", city("Nha Trang", "Nha Trang")), "Nha Trang", null),
                new Form("G3", "Khám phá Đà Lạt nhé bạn", slots("BROWSE", city("Đà Lạt", "Đà Lạt")), "Đà Lạt", null),
                new Form("G3", "Có khách sạn 5 sao ở Huế không bạn?", slots("SEARCH", city("Huế", "Huế") + "," + stars(5)), "Huế", 5),
                new Form("G4", "Chưa biết ngày, giá tham khảo của Huế thế nào?", slots("BROWSE", city("Huế", "Huế")), "Huế", null),
                new Form("G5", "Đổi điểm đến sang Huế", slots("REFINE", city("Huế", "Huế")), "Huế", null),
                new Form("G5", "Chuyển điểm đến sang Đà Nẵng", slots("REFINE", city("Đà Nẵng", "Đà Nẵng")), "Đà Nẵng", null),
                new Form("G7", "Chỉ giữ 4 sao", slots("REFINE", stars(4)), "Vũng Tàu", 4),
                new Form("G7", "Lọc lại khách sạn 3 sao", slots("REFINE", stars(3)), "Vũng Tàu", 3));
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
    /** HYBRID v4: one model request; the city and stars the retired grammar read, every other criterion kept. */
    @ParameterizedTest @MethodSource("retired")
    void hybridV4ReadsTheSameCriteria(Form form) {
        long revision = searched("v4");
        var calls = f.model.get();
        var result = turn(f.hybridV4(u -> u.equals(form.sentence()) ? form.draft() : null), "v4", revision, form.sentence());
        assertThat(f.model.get()).isEqualTo(calls + 1);
        assertThat(result.answer().category()).as(result.answer().message()).isNotIn("NLU_CLARIFICATION", "INVALID_NLU", "UNSUPPORTED");
        var after = criteria("v4");
        assertThat(after.confirmed("cityName").asText()).isEqualTo(form.city());
        if (form.stars() == null) assertThat(after.confirmed("starRatings")).isNull();
        else assertThat(after.confirmed("starRatings")).extracting(com.fasterxml.jackson.databind.JsonNode::asInt).containsExactly(form.stars());
        for (String kept : List.of("checkIn", "checkOut", "adults", "children", "rooms"))
            assertThat(after.confirmed(kept)).as(kept).isNotNull();
        assertThat(after.confirmed("adults").asInt()).isEqualTo(2);
    }
    /** A polite ending on an occupancy edit: DETERMINISTIC asks, HYBRID v4 applies the group. */
    @Test void politeEndingOnAGroupEditIsReadByTheModel() {
        String sentence = "cho 3 người lớn 2 phòng nha";
        long revision = searched("group");
        var asked = turn(f.agent(), "group", revision, sentence);
        assertThat(asked.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(criteria("group").confirmed("adults").asInt()).isEqualTo(2);
        turn(f.hybridV4(u -> slots("REFINE", count("adults", 3, "3 người lớn") + "," + count("rooms", 2, "2 phòng"))), "group", asked.stateRevision(), sentence);
        assertThat(criteria("group").confirmed("adults").asInt()).isEqualTo(3);
        assertThat(criteria("group").confirmed("rooms").asInt()).isEqualTo(2);
        assertThat(criteria("group").confirmed("children").asInt()).isZero();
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
    /** The plain sentences, and the two forms batch 3c keeps (R154 and R166/R180), stay on the fast path: no model request. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "Tìm khách sạn ở Huế|Huế", "Khám phá Đà Lạt|Đà Lạt", "đổi sang Huế|Huế",
            "Mình muốn tìm một phòng ở Huế|Huế", "Tôi muốn kiếm khách sạn ở Đà Lạt|Đà Lạt",
            "Tìm ở Huế thay vì Đà Nẵng|Huế", "Tìm ở Huế thay vì điểm đến trước|Huế"})
    void plainAndKeptSentencesStayOnTheFastPath(String sentence, String city) {
        long revision = searched("fast");
        var calls = f.model.get();
        turn(f.hybridV4(u -> { throw new AssertionError("fast path must not call the model"); }), "fast", revision, sentence);
        assertThat(f.model.get()).isEqualTo(calls);
        assertThat(criteria("fast").confirmed("cityName").asText()).isEqualTo(city);
        assertThat(criteria("fast").confirmed("rooms").asInt()).as("\"một phòng\" after \"muốn tìm\" is still not read as a new room count").isEqualTo(1);
        assertThat(criteria("fast").confirmed("adults").asInt()).isEqualTo(2);
    }
    /** R154 is kept because "muốn tìm một phòng ở X" would otherwise be read with rooms = 1 instead of being asked. */
    @Test void theKeptPreambleStillReadsNoRoomCount() {
        var state = new VietnameseContextResolver().resolve("Mình muốn tìm một phòng ở Huế",
                new ConversationState("empty", 0, 0, List.of(), SearchCriteriaState.empty(), List.of(), f.clock.instant(), f.clock.instant().plusSeconds(60)), f.clock);
        assertThat(state.clarification()).isNull();
        assertThat(state.patch().keySet()).containsExactly("cityName");
    }
    /** The negation net (R175-R177) is untouched: "khong", "can" and "muon" are filler words, so without it these would filter by 4 stars. */
    @ParameterizedTest @ValueSource(strings = {"không cần 4 sao", "không phải 4 sao", "không muốn 4 sao", "không cần 4 sao nha"})
    void aNegatedStarRatingStillAsks(String sentence) {
        long revision = searched("negated");
        var result = turn(f.agent(), "negated", revision, sentence);
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(result.answer().message()).startsWith("Bạn muốn ");
        assertThat(criteria("negated").confirmed("starRatings")).isNull();
        assertThat(result.budget().httpAttempts()).isZero();
    }
}
