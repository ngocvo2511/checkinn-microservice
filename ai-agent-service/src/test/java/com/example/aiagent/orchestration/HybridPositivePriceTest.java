package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.nlu.ExtractionValidator;
import com.example.aiagent.nlu.HybridExtraction;
import com.example.aiagent.nlu.PiiRedactor;
import com.example.aiagent.nlu.PriceExpressions;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * v5 (live-eval v4 §9.1): every applied minPrice/maxPrice is strictly positive. The regex fast path (also the default
 * DETERMINISTIC mode) applied maxPrice 0 for "tối đa 0 đồng/đêm" / "dưới 0 triệu/đêm"; the HYBRID validator accepted the
 * model's maxPrice 0 for "dưới 0đ/đêm" (ADV4-009) and a model invented minPrice 0 from "không có trẻ nhỏ" (HOLD4-072).
 * Raw model outputs below are the exact ones recorded in Docs/ai-agent/hybrid-nlu-live-v4 (synthetic sentences).
 */
class HybridPositivePriceTest {
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { f.close(); }

    AgentOrchestrator deterministic() { return f.agent((r, c) -> { throw new AssertionError("DETERMINISTIC never calls the model"); }, limits()); }
    AgentOrchestrator hybrid(Function<ChatRequest, ChatResponse> model) { return f.agent((request, control) -> model.apply(request), limits().withNlu(AgentProperties.Nlu.HYBRID)); }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, String message) { return agent.turnVietnameseWithContext(id, 0, message, new AtomicBoolean()); }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }

    static final String ADV4_009 = "{   \"action\": \"CRITERIA\",   \"intent\": \"SEARCH\",   \"slots\": {     \"cityName\": {       \"value\": \"Huế\",       "
            + "\"span\": \"Huế\",       \"inferred\": false     },     \"maxPrice\": {       \"value\": 0,       \"span\": \"dưới 0đ/đêm\",       \"inferred\": false     }   },"
            + "   \"stay\": null,   \"unsupported\": [] }";

    @Test void adv4009ZeroBelowPriceIsNeverAppliedAndTheBudgetIsAskedAgain() {
        var result = turn(hybrid(r -> text(ADV4_009)), "adv", "Huế dưới 0đ/đêm");
        assertThat(result.budget().modelRequests()).isEqualTo(1);
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(result.answer().message()).isEqualTo(PriceExpressions.POSITIVE_BUDGET_QUESTION);
        assertThat(criteria("adv").slots()).isEmpty();
        var outcome = ExtractionValidator.validate(HybridExtraction.parse(ADV4_009), "Huế dưới 0đ/đêm", SearchCriteriaState.empty(), f.clock);
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(outcome.reason()).isEqualTo(ExtractionValidator.NON_POSITIVE_PRICE);
    }

    @Test void zeroBoundsAreAskedOnTheFastPathAndNeverAppliedByTheModelPath() {
        var spans = Map.of("Huế dưới 0 đồng/đêm", "dưới 0 đồng", "Huế tối đa 0 đồng/đêm", "tối đa 0 đồng", "khách sạn ở Huế dưới 0 triệu/đêm", "dưới 0 triệu");
        for (var e : spans.entrySet()) {
            String sentence = e.getKey(), id = "d" + sentence.hashCode();
            // DETERMINISTIC (the default mode): the regex fast path asks the budget again, 0 model calls.
            var det = turn(deterministic(), id, sentence);
            assertThat(det.budget().modelRequests()).as(sentence).isZero();
            assertThat(det.answer().category()).as(sentence).isEqualTo("NLU_CLARIFICATION");
            assertThat(det.answer().message()).as(sentence).isEqualTo(PriceExpressions.POSITIVE_BUDGET_QUESTION);
            assertThat(criteria(id).slots()).as(sentence).doesNotContainKeys("minPrice", "maxPrice");
            // HYBRID: the fast-path question makes the sentence a model candidate. A model that reads the zero bound is
            // refused and the same budget question is asked; a model that drops the amount is refused (UNREPORTED_PRICE).
            for (String raw : List.of(
                    "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false},"
                            + "\"maxPrice\":{\"value\":0,\"span\":\"" + e.getValue() + "\",\"inferred\":false}},\"stay\":null,\"unsupported\":[]}",
                    "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}},\"stay\":null,\"unsupported\":[]}")) {
                String hid = "h" + (sentence + raw).hashCode();
                var hybrid = turn(hybrid(r -> text(raw)), hid, sentence);
                assertThat(hybrid.budget().modelRequests()).as(sentence).isEqualTo(1);
                assertThat(hybrid.answer().message()).as(sentence).isEqualTo(PriceExpressions.POSITIVE_BUDGET_QUESTION);
                assertThat(criteria(hid).slots()).as(sentence).isEmpty();
            }
        }
    }

    @Test void aPositiveBoundStillAppliesOnTheFastPath() {
        var result = turn(deterministic(), "ok", "Huế tối đa 1 triệu/đêm");
        assertThat(result.budget().modelRequests()).isZero();
        assertThat(criteria("ok").confirmed("maxPrice").decimalValue()).isEqualByComparingTo("1000000");
    }

    @Test void zeroOrNegativeModelPricesAreRejectedEvenWhenTheSpanReadsTheSameZero() {
        String below = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false},"
                + "\"%s\":{\"value\":%s,\"span\":\"%s\",\"inferred\":false}},\"stay\":null,\"unsupported\":[]}";
        var cases = List.of(
                List.of("Huế tối đa 0 đồng/đêm", "maxPrice", "0", "tối đa 0 đồng"),
                List.of("Huế từ 0 đồng/đêm", "minPrice", "0", "từ 0 đồng"),
                List.of("Huế tầm 0đ/đêm", "maxPrice", "0", "tầm 0đ/đêm"));
        for (var c : cases) {
            var outcome = ExtractionValidator.validate(HybridExtraction.parse(below.formatted(c.get(1), c.get(2), c.get(3))), c.get(0), SearchCriteriaState.empty(), f.clock);
            assertThat(outcome.kind()).as(c.get(0)).isEqualTo(ExtractionValidator.Kind.REJECTED);
            assertThat(outcome.reason()).as(c.get(0)).isEqualTo(ExtractionValidator.NON_POSITIVE_PRICE);
            assertThat(outcome.patch()).isEmpty();
        }
        // A negative value is already outside the extraction schema: the draft is malformed (fallback, nothing applied).
        assertThatThrownBy(() -> HybridExtraction.parse(below.formatted("maxPrice", "-500000", "tối đa -500k"))).isInstanceOf(IllegalArgumentException.class);
    }

    // HOLD4-072, turn 2, all three recorded repeats: the model invented a zero price from a sentence without money.
    static final List<String> HOLD4_072 = List.of(
            "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{\"rooms\":{\"value\":1,\"span\":\"một phòng\",\"inferred\":false},\"minPrice\":{  \"value\": 0,"
                    + "  \"span\": \"không có trẻ nhỏ\",  \"inferred\": false}},\"stay\":null,\"unsupported\":[{\"span\":\"không có trẻ nhỏ\",\"category\":\"AMENITY\"}]}",
            "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{\"rooms\":{\"value\":1,\"span\":\"một phòng\",\"inferred\":false},\"maxPrice\":{ \"value\":0,"
                    + "\"span\":\"\" ,\"inferred\":false}},\"stay\":null,\"unsupported\":[{\"span\":\"không có trẻ nhỏ\",\"category\":\"AMENITY\"}]}",
            "{   \"action\": \"CRITERIA\",   \"intent\": \"REFINE\",   \"slots\": {     \"rooms\": {       \"value\": 1,       \"span\": \"một phòng\",       \"inferred\": false     },"
                    + "     \"maxPrice\": {       \"value\": 0,       \"span\": \"không\",       \"inferred\": true     }   },   \"stay\": null,   \"unsupported\": [     {"
                    + "       \"span\": \"trẻ nhỏ\",       \"category\": \"AMENITY\"     }   ] }");

    @Test void hold4072AnInventedZeroPriceIsNeverAppliedAndNeverTurnsIntoABudgetQuestion() {
        String sentence = "một phòng thôi, không có trẻ nhỏ";
        var clock = Clock.fixed(Instant.parse("2027-03-01T03:00:00Z"), ZoneOffset.UTC);
        for (String raw : HOLD4_072) {
            var outcome = ExtractionValidator.validate(HybridExtraction.parse(raw), PiiRedactor.redact(sentence), SearchCriteriaState.empty(), clock);
            assertThat(outcome.patch()).doesNotContainKeys("minPrice", "maxPrice");
            assertThat(outcome.kind()).isIn(ExtractionValidator.Kind.REJECTED, ExtractionValidator.Kind.UNSUPPORTED);
        }
        // Repeats 1 and 3 report the zero price: the whole draft is rejected (fallback to the regex answer).
        assertThat(ExtractionValidator.validate(HybridExtraction.parse(HOLD4_072.get(0)), sentence, SearchCriteriaState.empty(), clock).reason()).isEqualTo(ExtractionValidator.NON_POSITIVE_PRICE);
        assertThat(ExtractionValidator.validate(HybridExtraction.parse(HOLD4_072.get(2)), sentence, SearchCriteriaState.empty(), clock).reason()).isEqualTo(ExtractionValidator.NON_POSITIVE_PRICE);
        // Through the orchestrator: no price, and the budget question is not asked for a sentence without any amount.
        var result = turn(hybrid(r -> text(HOLD4_072.get(0))), "kids", sentence);
        assertThat(criteria("kids").slots()).doesNotContainKeys("minPrice", "maxPrice");
        assertThat(result.answer().message()).isNotEqualTo(PriceExpressions.POSITIVE_BUDGET_QUESTION);
    }
}
