package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.VietnameseContextResolver;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

class HybridPriceScopeTest {
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { f.close(); }

    static String maxPrice(String span) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{\"maxPrice\":{\"value\":800000,\"span\":\"" + span + "\",\"inferred\":false}},"
                + "\"stay\":null,\"unsupported\":[]}";
    }

    @Test void aBudgetWithoutPerNightIsAskedAndTheSuggestedSentenceAppliesIt() {
        var calls = new AtomicInteger();
        var agent = f.agent((request, control) -> { calls.incrementAndGet(); return text(maxPrice("max 800k")); }, limits().withNlu(AgentProperties.Nlu.HYBRID));
        turn(agent, "scope", 0, "Tìm khách sạn ở Huế");
        var before = f.store.findById("scope").orElseThrow();
        assertThat(calls).hasValue(0);

        var asked = turn(agent, "scope", before.revision(), "max 800k");
        assertThat(calls).hasValue(1);
        assertThat(asked.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(asked.answer().message()).isEqualTo(
                "Bạn muốn tối đa 800.000đ cho một phòng mỗi đêm? Nếu đúng, bạn gửi: tối đa 800k/đêm. Hiện chưa lọc theo tổng tiền cả chuyến đi.");
        var after = f.store.findById("scope").orElseThrow();
        assertThat(after.criteria().slots()).isEqualTo(before.criteria().slots());

        turn(agent, "scope", after.revision(), "tối đa 800k/đêm");
        var criteria = f.store.findById("scope").orElseThrow().criteria();
        assertThat(criteria.confirmed("maxPrice").decimalValue()).isEqualByComparingTo("800000");
        assertThat(criteria.confirmed("cityName").asText()).isEqualTo("Huế");
    }

    @Test void aReferencePricePerNightKeepsTheFirstReadersAnswer() {
        var agent = f.agent((request, control) -> text(maxPrice("dưới 800k")), limits().withNlu(AgentProperties.Nlu.HYBRID));
        var result = turn(agent, "reference", 0, "giá tham khảo dưới 800k/đêm ngày 5/12/2026");
        assertThat(result.answer().message()).doesNotContain("Nếu đúng, bạn gửi", "tổng chuyến đi");
    }

    static final String GENERAL = "Ngân sách này tính cho một phòng mỗi đêm hay tổng chuyến đi? Hiện chưa lọc theo tổng tiền cả chuyến đi.";
    /** Sentences whose clauses, read one by one, hold a complete budget that the whole sentence does not state. */
    static final String[] UNCLEAR_AS_A_WHOLE = {
            "tối đa 1tr/đêm, tối đa 800k là nhầm", "tối đa 800k/đêm, cả chuyến tối đa 3tr", "tối đa 800k/đêm, ăn sáng tối đa 100k",
            "tối đa 1tr,2/đêm", "tối đa 1 triệu,2/đêm",
            "max 800k/đêm, max 1tr/đêm", "tối đa 800k/đêm và tối đa 1tr/đêm", "từ 1tr/đêm, từ 2tr/đêm", "từ 1 triệu/đêm, từ 2 triệu/đêm",
            "ở Huế tối đa 800k/đêm, ở Huế tối đa 1tr/đêm", "giá tham khảo dưới 800k, giá tham khảo dưới 1tr",
            "từ 500k và tối đa 1tr", "tối đa 1 triệu, rưỡi/đêm", "tối đa 1tr, 2/đêm", "tối đa 1tr và 2/đêm", "tối đa 1 triệu lăm,2 phòng/đêm",
            "đổi ngày 5-7/12/2026, tối đa 800k/đêm, tối đa 1tr/đêm", "khách sạn \"Max 900k, An\" ở Huế có hồ bơi"};
    static java.util.stream.Stream<String> unclearAsAWhole() { return java.util.Arrays.stream(UNCLEAR_AS_A_WHOLE); }

    @ParameterizedTest @MethodSource("unclearAsAWhole")
    void aBudgetUnclearInTheWholeSentenceIsNeverAnsweredFromOneClause(String text) {
        var agent = f.agent();
        turn(agent, "clauses", 0, "Tìm khách sạn ở Huế");
        var before = f.store.findById("clauses").orElseThrow();
        var resolved = new VietnameseContextResolver().resolve(text, before, f.clock);
        assertThat(resolved.clarification()).isEqualTo(GENERAL);
        assertThat(resolved.patch()).isEmpty();
        assertGeneralAndNothingApplied(turn(agent, "clauses", before.revision(), text), before);
    }

    @ParameterizedTest @MethodSource("unclearAsAWhole")
    void aRefusedDraftOrAFailedModelCallKeepsTheGeneralQuestion(String text) {
        for (boolean fails : new boolean[]{false, true}) {
            String id = fails ? "failed" : "refused";
            var calls = new AtomicInteger();
            var agent = f.agent((request, control) -> {
                calls.incrementAndGet();
                if (fails) throw new ProviderException(ProviderException.Category.UNAVAILABLE);
                return text(maxPrice("không có trong câu"));
            }, limits().withNlu(AgentProperties.Nlu.HYBRID));
            turn(agent, id, 0, "Tìm khách sạn ở Huế");
            var before = f.store.findById(id).orElseThrow();
            assertGeneralAndNothingApplied(turn(agent, id, before.revision(), text), before);
            assertThat(calls).as(id).hasValue(1);
        }
    }

    @Test void aDraftWithOneOfTwoStatedAmountsIsNotApplied() {
        var agent = f.agent((request, control) -> text(maxPrice("max 800k/đêm")), limits().withNlu(AgentProperties.Nlu.HYBRID));
        turn(agent, "picked", 0, "Tìm khách sạn ở Huế");
        var before = f.store.findById("picked").orElseThrow();
        assertGeneralAndNothingApplied(turn(agent, "picked", before.revision(), "max 800k/đêm, max 1tr/đêm"), before);
    }

    @ParameterizedTest @ValueSource(strings = {"tối đa 1 triệu tư 200 nghìn/đêm", "mỗi đêm tối đa 1 triệu tư 200k", "tối đa 1 triệu mốt năm trăm nghìn",
            "tối đa 1 triệu mốt 2 trăm nghìn/đêm", "từ 1 triệu mốt khách sạn 4 sao", "đổi ngày 5-7/12/2026, tối đa 1 triệu tư 200 nghìn/đêm"})
    void aDigitWordKnownOnlyByItsAccentIsNotLostInAClause(String text) {
        var agent = f.agent();
        turn(agent, "accent", 0, "Tìm khách sạn ở Huế");
        var before = f.store.findById("accent").orElseThrow();
        var asked = turn(agent, "accent", before.revision(), text);
        assertThat(asked.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(asked.answer().message()).doesNotContain("Nếu đúng, bạn gửi");
        assertThat(f.store.findById("accent").orElseThrow().criteria().slots()).isEqualTo(before.criteria().slots());
    }

    @ParameterizedTest @ValueSource(strings = {"đổi ngày 5-7/12/2027, tối đa 1 triệu tư/đêm", "chuyển lịch sang 8/12/2027 đến 10/12/2027, từ 1 triệu mốt mỗi đêm"})
    void anUnreadAmountPerNightNextToAStayChangeIsNotAskedForItsScope(String text) {
        var resolved = new VietnameseContextResolver().resolve(text, f.store.create("stay"), f.clock);
        assertThat(resolved.clarification()).isEqualTo("Bạn vui lòng ghi rõ ngân sách VND cho một phòng mỗi đêm, ví dụ \"tối đa 900k/đêm\".");
        assertThat(resolved.patch()).isEmpty();
    }

    @ParameterizedTest @ValueSource(strings = {"đổi ngày 5-7/12/2027, tối đa 1 triệu tư", "đổi ngày 5-7/12/2027, tối đa 1 triệu tư/đêm, tối đa 800k/đêm",
            "đổi ngày 5-7/12/2027, tối đa 800k/đêm, tối đa 1 triệu mốt/đêm"})
    void aStayChangeWithoutPerNightOrWithTwoAmountsKeepsTheGeneralQuestion(String text) {
        var resolved = new VietnameseContextResolver().resolve(text, f.store.create("stay"), f.clock);
        assertThat(resolved.clarification()).isEqualTo(GENERAL);
        assertThat(resolved.patch()).isEmpty();
    }

    @Test void otherRepeatedFieldsAreStillRefused() {
        var agent = f.agent();
        assertThat(turn(agent, "dates", 0, "đổi ngày 5-7/12/2026, đổi ngày 8-9/12/2026").answer().category()).isEqualTo("INVALID_NLU");
    }

    @Test void oneClearBudgetNextToAnUnreadClauseKeepsItsSuggestion() {
        var asked = turn(f.agent(), "clear", 0, "max 800k, có hồ bơi");
        assertThat(asked.answer().message()).contains("bạn gửi: tối đa 800k/đêm.");
    }

    @Test void aCountAfterAnUnspacedUnitIsReadLikeAfterASpacedOne() {
        for (String text : new String[]{"tối đa 1tr 2 phòng/đêm", "tối đa 1tr hai phòng/đêm", "tối đa 1 triệu 2 phòng/đêm"}) {
            var resolved = new VietnameseContextResolver().resolve(text, f.store.create("count"), f.clock);
            assertThat(resolved.clarification()).as(text).isNull();
            assertThat(resolved.patch().get("maxPrice").value().decimalValue()).as(text).isEqualByComparingTo("1000000");
            assertThat(resolved.patch().get("rooms").value().intValue()).as(text).isEqualTo(2);
        }
    }

    private void assertGeneralAndNothingApplied(AgentOrchestrator.Result asked, ConversationState before) {
        assertThat(asked.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(asked.answer().message()).isEqualTo(GENERAL);
        assertThat(f.store.findById(before.conversationId()).orElseThrow().criteria().slots()).isEqualTo(before.criteria().slots());
    }
    private AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }
}
