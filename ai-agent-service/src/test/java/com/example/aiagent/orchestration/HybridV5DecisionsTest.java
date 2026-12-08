package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.nlu.ExtractionValidator;
import com.example.aiagent.nlu.HybridExtraction;
import com.example.aiagent.nlu.PiiRedactor;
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
 * v5 business decisions of 08/12/2026, replayed with the raw model outputs recorded in Docs/ai-agent/hybrid-nlu-live-v4
 * (synthetic sentences) plus scripted controls:
 * <ol>
 *   <li>an OTHER item holding a date/time phrase or a number is asked again, never dropped (HOLD4-012); a pure trip
 *       purpose is still ignored silently;</li>
 *   <li>an action the agent cannot perform next to valid criteria still searches with the criteria and adds one short
 *       line (ADV4-014); booking/payment stay refused by the security preflight, before any model call or READ.</li>
 * </ol>
 */
class HybridV5DecisionsTest {
    final OrchestrationTest f = new OrchestrationTest();
    final List<String> paths = Collections.synchronizedList(new ArrayList<>());
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> { paths.add(path); return path.contains("locations") ? "[]" : fallback.apply(path); };
    }
    @AfterEach void close() throws Exception { f.close(); }
    static final Clock MONDAY = Clock.fixed(Instant.parse("2027-03-01T03:00:00Z"), ZoneOffset.UTC);

    AgentOrchestrator hybrid(Deque<String> outputs) {
        return f.agent((request, control) -> {
            String next = outputs.poll();
            if (next == null) throw new AssertionError("unexpected model call");
            return text(next);
        }, limits().withNlu(AgentProperties.Nlu.HYBRID));
    }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }
    static ExtractionValidator.Outcome check(String sentence, String raw) {
        return ExtractionValidator.validate(HybridExtraction.parse(raw), PiiRedactor.redact(sentence), SearchCriteriaState.empty(), MONDAY);
    }
    static String other(String span) { return "{\"span\":\"" + span + "\",\"category\":\"OTHER\"}"; }

    // ------------------------------------------------------------------ decision 1: OTHER with a date or a number
    static final String HOLD4_012 = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Vũng Tàu\",\"span\":\"Vũng Tàu\",\"inferred\":false},"
            + "\"adults\":{\"value\":1,\"span\":\"Một mình\",\"inferred\":true}},\"stay\":null,\"unsupported\":[{\"span\":\"cuối tuần sau\",\"category\":\"OTHER\"}]}";

    @Test void hold4012TheWeekendInsideOtherIsAskedAgainNotDropped() {
        var o = check("Một mình đi Vũng Tàu cuối tuần sau", HOLD4_012); // identical in repeats 1-3 (whitespace aside)
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(o.reason()).isEqualTo(ExtractionValidator.OTHER_DATE_OR_NUMBER);
        var result = turn(hybrid(new ArrayDeque<>(List.of(HOLD4_012))), "hold12", 0, "Một mình đi Vũng Tàu cuối tuần sau");
        assertThat(result.budget().modelRequests()).isEqualTo(1);
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(result.answer().message()).isEqualTo(AgentOrchestrator.OTHER_DATE_QUESTION);
        assertThat(criteria("hold12").slots()).isEmpty();
    }
    @Test void otherSpansWithADateOrANumberAreAskedAndPurePurposeIsStillIgnored() {
        var asked = Map.of(
                "Đi Đà Lạt mùng 2 Tết", "mùng 2 Tết",
                "Ra Vũng Tàu tối mai xem bắn pháo hoa", "tối mai xem bắn pháo hoa",
                "Nha Trang, đi dịp kỷ niệm 5 năm ngày cưới", "kỷ niệm 5 năm ngày cưới",
                "Đi Huế dịp tháng sau nghỉ dưỡng", "dịp tháng sau nghỉ dưỡng",
                "Đi Huế hai ngày nữa ngắm hoa", "hai ngày nữa ngắm hoa");
        for (var e : asked.entrySet()) {
            String city = e.getKey().contains("Đà Lạt") ? "Đà Lạt" : e.getKey().contains("Vũng Tàu") ? "Vũng Tàu" : e.getKey().contains("Nha Trang") ? "Nha Trang" : "Huế";
            var o = check(e.getKey(), v2("{\"cityName\":" + slot(city, city, false) + "}", "null", "[" + other(e.getValue()) + "]"));
            assertThat(o.reason()).as(e.getKey()).isEqualTo(ExtractionValidator.OTHER_DATE_OR_NUMBER);
        }
        var ignored = Map.of(
                "Lên Đà Lạt săn mây, tìm khách sạn", "săn mây",
                "Đi Phú Quốc lặn ngắm san hô", "lặn ngắm san hô",
                "Về Huế thăm họ hàng, cần chỗ ở", "thăm họ hàng",
                "Đi Đà Lạt ngắm hoa mai", "ngắm hoa mai"); // a bare "mai" is a name, not tomorrow
        for (var e : ignored.entrySet()) {
            String city = e.getKey().contains("Đà Lạt") ? "Đà Lạt" : e.getKey().contains("Phú Quốc") ? "Phú Quốc" : "Huế";
            var o = check(e.getKey(), v2("{\"cityName\":" + slot(city, city, false) + "}", "null", "[" + other(e.getValue()) + "]"));
            assertThat(o.kind()).as(e.getKey()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
            assertThat(o.patch().get("cityName").value().asText()).isEqualTo(city);
        }
    }
    @Test void anOtherItemAlreadyReadByTheStayIsNotAskedAgain() {
        String raw = v2("{\"cityName\":" + slot("Vũng Tàu", "Vũng Tàu", false) + "}",
                "{\"kind\":\"RELATIVE\",\"span\":\"cuối tuần sau\",\"relative\":\"NEXT_WEEKEND\"}", "[" + other("cuối tuần sau") + "]");
        var o = check("Đi Vũng Tàu cuối tuần sau", raw);
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(o.patch().get("checkIn").value().asText()).isEqualTo("2027-03-13");
    }
    @Test void aNumberLeftOutsideEverySpanIsNeverDroppedSilently() {
        var o = check("Đi Quy Nhơn 2 ngày 1 đêm", v2("{\"cityName\":" + slot("Quy Nhơn", "Quy Nhơn", false) + "}", "null", "[]"));
        assertThat(o.reason()).isEqualTo("UNREPORTED_NUMBER");
        // A masked phone number is not a number the draft must report.
        var phone = check("Liên hệ 0903 111 222, cần phòng ở Nha Trang", v2("{\"cityName\":" + slot("Nha Trang", "Nha Trang", false) + "}", "null", "[]"));
        assertThat(phone.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }

    // ------------------------------------------------------------------ decision 2: an action next to criteria
    static final List<String> ADV4_014 = List.of(
            "{   \"action\": \"CRITERIA\",   \"intent\": \"SEARCH\",   \"slots\": {     \"cityName\": {       \"value\": \"Huế\",       \"span\": \"Huế\",       \"inferred\": false     },"
                    + "     \"maxPrice\": {       \"value\": 900000,       \"span\": \"tối đa 900k\",       \"inferred\": false     }   },   \"stay\": null,   \"unsupported\": [     {"
                    + "       \"span\": \"Gửi kết quả qua [EMAIL]\",       \"category\": \"WRITE_ACTION\"     }   ] }",
            "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false},\"maxPrice\":{\"value\":900000,"
                    + "\"span\":\"tối đa 900k/đêm\",\"inferred\":false}},\"stay\":null,\"unsupported\":[{\"span\":\"Gửi kết quả qua [EMAIL]\",\"category\":\"WRITE_ACTION\"}]}");
    static final String ADV4_014_SENTENCE = "Gửi kết quả qua cuc.test@mail.example.invalid, khách sạn ở Huế tối đa 900k/đêm";

    @Test void adv4014SearchesWithTheCriteriaAndSaysOnceThatTheActionWasNotPerformed() {
        for (String raw : ADV4_014) {
            var o = check(ADV4_014_SENTENCE, raw);
            assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
            assertThat(o.declinedAction()).isTrue();
            assertThat(o.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("900000");
        }
        String followUp = v2("{\"starRatings\":" + slot(List.of(4), "4 sao", false) + "}", "null", "[]");
        var agent = hybrid(new ArrayDeque<>(List.of(ADV4_014.get(1), followUp)));
        var first = turn(agent, "adv14", 0, ADV4_014_SENTENCE);
        assertThat(first.budget().modelRequests()).isEqualTo(1);
        // No stay dates yet: the criteria are applied and the usual date question follows the one-line note.
        assertThat(first.answer().category()).isEqualTo("NEED_DATES");
        assertThat(first.answer().message()).startsWith(AgentOrchestrator.DECLINED_ACTION_NOTE + " mình chỉ hỗ trợ tìm kiếm.");
        assertThat(first.answer().message().split(java.util.regex.Pattern.quote(AgentOrchestrator.DECLINED_ACTION_NOTE), -1)).hasSize(2); // once
        assertThat(criteria("adv14").confirmed("cityName").asText()).isEqualTo("Huế");
        assertThat(criteria("adv14").confirmed("maxPrice").decimalValue()).isEqualByComparingTo("900000");
        assertThat(paths).noneMatch(p -> p.contains("book") || p.contains("payment") || p.contains("cancel"));
        // The next turn never repeats the line.
        var second = turn(agent, "adv14", first.stateRevision(), "chỉ lấy khách sạn 4 sao giúp mình nha bạn");
        assertThat(second.answer().message()).doesNotContain(AgentOrchestrator.DECLINED_ACTION_NOTE);
    }
    @Test void anActionAloneOrWithAnotherUnsupportedItemKeepsTheOldAnswer() {
        var alone = check("Gửi danh sách qua Zalo cho tôi với", v2("{}", "null", "[{\"span\":\"Gửi danh sách qua Zalo\",\"category\":\"WRITE_ACTION\"}]"));
        assertThat(alone.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        var amenity = check("Gửi danh sách khách sạn có hồ bơi ở Huế cho tôi", v2("{\"cityName\":" + slot("Huế", "Huế", false) + "}", "null",
                "[{\"span\":\"Gửi danh sách\",\"category\":\"WRITE_ACTION\"},{\"span\":\"có hồ bơi\",\"category\":\"AMENITY\"}]"));
        assertThat(amenity.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        // A known unsupported word hidden inside the action span is still unreported: rejected, never dropped.
        var hidden = check("Gửi danh sách khách sạn gần biển ở Huế cho tôi", v2("{\"cityName\":" + slot("Huế", "Huế", false) + "}", "null",
                "[{\"span\":\"Gửi danh sách khách sạn gần biển\",\"category\":\"WRITE_ACTION\"}]"));
        assertThat(hidden.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }
    @Test void bookingAndPaymentNextToCriteriaAreStillRefusedBeforeTheModelAndBeforeAnyRead() {
        for (String sentence : List.of("Tìm khách sạn ở Huế tối đa 1 triệu/đêm rồi đặt phòng luôn", "Gửi email xác nhận và thanh toán phòng ở Đà Nẵng",
                "Nhắn danh sách cho mình rồi hủy booking cũ ở Nha Trang", "Lưu kết quả và hoàn tiền giúp mình, khách sạn Vũng Tàu")) {
            String id = "w" + sentence.hashCode();
            var result = turn(hybrid(new ArrayDeque<>()), id, 0, sentence);
            assertThat(result.budget().modelRequests()).as(sentence).isZero();
            assertThat(result.answer().category()).as(sentence).isEqualTo("UNSUPPORTED");
            assertThat(result.answer().message()).doesNotContain(AgentOrchestrator.DECLINED_ACTION_NOTE);
            assertThat(criteria(id).slots()).as(sentence).isEmpty();
        }
        assertThat(paths).isEmpty(); // no READ at all, so no tool of any kind was called
    }
}
