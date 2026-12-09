package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.nlu.ExtractionValidator;
import com.example.aiagent.nlu.HybridExtraction;
import com.example.aiagent.nlu.PiiRedactor;
import com.example.aiagent.nlu.VietnameseParser;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.slot;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.v2;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * v6 decision 1 of 08/12/2026: every readable date/time phrase of the sentence must lie inside the span of the stay, of a
 * slot, or of an unsupported/OTHER item; otherwise the dates are asked again and nothing of the draft is applied
 * ({@code UNREPORTED_DATE}). Replays the raw model outputs recorded for HOLD5-027 repeats 1 and 3 in
 * Docs/ai-agent/hybrid-nlu-live-v5 (synthetic sentence), plus scripted controls.
 */
class HybridV6UnreportedDateTest {
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> path.contains("locations") ? "[]" : fallback.apply(path);
    }
    @AfterEach void close() throws Exception { f.close(); }
    /** HOLDOUT-v5 clock: Wednesday 2027-04-14 10:00 Asia/Ho_Chi_Minh. */
    static final Clock HOLD5 = Clock.fixed(Instant.parse("2027-04-14T03:00:00Z"), ZoneOffset.UTC);
    static final String HOLD5_027_SENTENCE = "Một mình đi Huế cuối tuần sau để chụp ảnh";
    /** Recorded output, repeat 1 (pretty-printed by the model) and repeat 3 (compact): "cuối tuần sau" reported nowhere. */
    static final List<String> HOLD5_027 = List.of(
            "{\n  \"action\": \"CRITERIA\",\n  \"intent\": \"SEARCH\",\n  \"slots\": {\n    \"cityName\": {\n      \"value\": \"Huế\",\n      \"span\": \"Huế\",\n      \"inferred\": false\n    },\n"
                    + "    \"adults\": {\n      \"value\": 1,\n      \"span\": \"Một mình\",\n      \"inferred\": true\n    }\n  },\n  \"stay\": null,\n  \"unsupported\": [\n    {\n"
                    + "      \"span\": \"chụp ảnh\",\n      \"category\": \"OTHER\"\n    }\n  ]\n}",
            "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false},\"adults\":{\"value\":1,"
                    + "\"span\":\"Một mình\",\"inferred\":true}},\"stay\":null,\"unsupported\":[{\"span\":\"chụp ảnh\",\"category\":\"OTHER\"}]}");

    static ExtractionValidator.Outcome check(String sentence, String raw) {
        return ExtractionValidator.validate(HybridExtraction.parse(raw), PiiRedactor.redact(sentence), SearchCriteriaState.empty(), HOLD5);
    }
    static String city(String name) { return "{\"cityName\":" + slot(name, name, false) + "}"; }
    static String item(String span, String category) { return "{\"span\":\"" + span + "\",\"category\":\"" + category + "\"}"; }
    AgentOrchestrator hybrid(Deque<String> outputs) {
        return f.agent((request, control) -> {
            String next = outputs.poll();
            if (next == null) throw new AssertionError("unexpected model call");
            return text(next);
        }, limits().withNlu(AgentProperties.Nlu.HYBRID));
    }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }

    @Test void hold5027TheDroppedWeekendIsRejectedForBothRecordedOutputs() {
        for (String raw : HOLD5_027) {
            var o = check(HOLD5_027_SENTENCE, raw);
            assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
            assertThat(o.reason()).isEqualTo(ExtractionValidator.UNREPORTED_DATE);
            assertThat(o.patch()).isEmpty();
        }
    }
    @Test void hold5027AsksTheDatesAgainAndAppliesNothingOfTheDraft() {
        for (int i = 0; i < HOLD5_027.size(); i++) {
            String id = "hold27-" + i;
            var result = hybrid(new ArrayDeque<>(List.of(HOLD5_027.get(i)))).turnVietnameseWithContext(id, 0, HOLD5_027_SENTENCE, new AtomicBoolean());
            assertThat(result.budget().modelRequests()).isEqualTo(1);
            assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
            assertThat(result.answer().message()).isEqualTo(VietnameseParser.DATE_QUESTION); // the regex grammar's own date question
            assertThat(criteria(id).slots()).isEmpty(); // neither Huế nor the adults=1 proposal
        }
    }
    @Test void aDateReportedInTheStayOrInAnItemIsNotAnUnreportedDate() {
        // In the stay: accepted, the weekend becomes a proposal.
        var stay = check(HOLD5_027_SENTENCE, v2("{\"cityName\":" + slot("Huế", "Huế", false) + ",\"adults\":" + slot(1, "Một mình", true) + "}",
                "{\"kind\":\"RELATIVE\",\"span\":\"cuối tuần sau\",\"relative\":\"NEXT_WEEKEND\"}", "[" + item("chụp ảnh", "OTHER") + "]"));
        assertThat(stay.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(stay.patch().get("checkIn").value().asText()).isEqualTo("2027-04-24");
        assertThat(stay.patch().get("checkIn").origin()).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
        // In an OTHER item: the v5 rule asks it again (OTHER_DATE_OR_NUMBER), not this one.
        var other = check(HOLD5_027_SENTENCE, v2(city("Huế"), "null", "[" + item("cuối tuần sau để chụp ảnh", "OTHER") + "]"));
        assertThat(other.reason()).isEqualTo(ExtractionValidator.OTHER_DATE_OR_NUMBER);
        // In an unsupported item (the model's AMENITY mislabel, left as is in v6): UNSUPPORTED, nothing applied.
        var amenity = check(HOLD5_027_SENTENCE, v2(city("Huế"), "null", "[" + item("cuối tuần sau", "AMENITY") + "]"));
        assertThat(amenity.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        // A day phrase read by the stay, the rest of the sentence free of dates.
        var tomorrow = check("Lên Hà Nội tối mai xem hòa nhạc", v2(city("Hà Nội"),
                "{\"kind\":\"RELATIVE\",\"span\":\"tối mai\",\"relative\":\"TOMORROW\"}", "[" + item("xem hòa nhạc", "OTHER") + "]"));
        assertThat(tomorrow.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(tomorrow.patch().get("checkIn").value().asText()).isEqualTo("2027-04-15");
    }
    @Test void everyExistingDatePhraseLeftOutsideTheSpansIsCaught() {
        var dropped = Map.of(
                "Ghé Nha Trang ngày kia để lặn biển", "Nha Trang",
                "Xuống Vũng Tàu chiều nay tắm biển", "Vũng Tàu",
                "Lên Hà Nội tối mai xem hòa nhạc", "Hà Nội",
                "Đi Đà Nẵng ba ngày nữa để thăm bà", "Đà Nẵng",
                "Đà Lạt cuối tuần này nhé", "Đà Lạt",
                "Đi Huế tháng sau", "Huế");
        for (var e : dropped.entrySet()) {
            var o = check(e.getKey(), v2(city(e.getValue()), "null", "[]"));
            assertThat(o.reason()).as(e.getKey()).isEqualTo(ExtractionValidator.UNREPORTED_DATE);
        }
    }
    @Test void thePerNightScopeOfAPriceIsNotAStayLength() {
        String price = "{\"cityName\":" + slot("Huế", "Huế", false) + ",\"maxPrice\":" + slot(900000, "tối đa 900k", false) + "}";
        assertThat(check("Huế tối đa 900k một đêm", v2(price, "null", "[]")).kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(check("Huế tối đa 900k, 1 đêm", v2(price, "null", "[]")).kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        // Away from the price it is a stay length the draft left out.
        assertThat(check("Ở Huế một đêm, tối đa 900k mỗi đêm", v2(price, "null", "[]")).reason()).isEqualTo(ExtractionValidator.UNREPORTED_DATE);
    }
    @Test void aSentenceWithoutADateKeepsItsBehaviour() {
        var o = check("Một mình đi Huế để chụp ảnh", HOLD5_027.get(1));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(o.patch().get("cityName").value().asText()).isEqualTo("Huế");
        // A bare "mai" (a name) is not tomorrow, with or without a span around it.
        assertThat(check("Đi Đà Lạt ngắm hoa mai", v2(city("Đà Lạt"), "null", "[]")).kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(check("Đi Mai Châu nghỉ dưỡng", v2(city("Mai Châu"), "null", "[]")).kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        // A number left out keeps its own (more specific) v5 reason.
        assertThat(check("Đi Quy Nhơn 2 ngày 1 đêm", v2(city("Quy Nhơn"), "null", "[]")).reason()).isEqualTo("UNREPORTED_NUMBER");
    }
    @Test void theNextTurnStillCallsTheModel() {
        String id = "next";
        var agent = hybrid(new ArrayDeque<>(List.of(HOLD5_027.get(1), v2(city("Huế"), "{\"kind\":\"RELATIVE\",\"span\":\"ngày kia\",\"relative\":\"DAY_AFTER_TOMORROW\"}", "[]"))));
        var first = agent.turnVietnameseWithContext(id, 0, HOLD5_027_SENTENCE, new AtomicBoolean());
        assertThat(first.answer().message()).isEqualTo(VietnameseParser.DATE_QUESTION);
        var second = agent.turnVietnameseWithContext(id, first.stateRevision(), "Đi Huế ngày kia để chụp ảnh", new AtomicBoolean());
        assertThat(second.budget().modelRequests()).isEqualTo(1);
        assertThat(criteria(id).confirmed("cityName").asText()).isEqualTo("Huế");
    }
}
