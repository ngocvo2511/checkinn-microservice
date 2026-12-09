package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.nlu.ExtractionValidator;
import com.example.aiagent.nlu.HybridExtraction;
import com.example.aiagent.nlu.PiiRedactor;
import com.example.aiagent.nlu.VietnameseParser;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.slot;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.v2;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * ADV6-011 (seen in the DETERMINISTIC dry run of adversarial-v6, before the v6 code lock): the default regex path applied
 * tomorrow as the check-in for "Khách sạn Ngày Mai ở Đà Nẵng". A relative day phrase right after an accommodation noun may
 * be a name: it is asked again in DETERMINISTIC and HYBRID, never applied as a date and never guessed as a hotel name.
 */
class HybridV6DateInNameTest {
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> path.contains("locations") ? "[]" : fallback.apply(path);
    }
    @AfterEach void close() throws Exception { f.close(); }
    static final List<String> NAMES = List.of("Khách sạn Ngày Mai ở Đà Nẵng", "Homestay Hôm Nay Đà Lạt", "Tìm resort Tối Nay ở Phú Quốc",
            "Khách sạn tên Ngày Kia ở Huế");
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, String message) {
        return agent.turnVietnameseWithContext(id, 0, message, new AtomicBoolean());
    }
    Map<String, SearchCriteriaState.Slot> slots(String id) { return f.store.findById(id).map(s -> s.criteria().slots()).orElse(Map.of()); }
    String tomorrow() { return LocalDate.now(f.clock.withZone(ZoneId.of("Asia/Ho_Chi_Minh"))).plusDays(1).toString(); }

    @Test void deterministicAsksInsteadOfApplyingADayInsideAName() {
        var agent = f.agent((request, control) -> { throw new AssertionError("DETERMINISTIC never calls the model"); }, limits());
        for (String sentence : NAMES) {
            String id = "d" + sentence.hashCode();
            var result = turn(agent, id, sentence);
            assertThat(result.answer().category()).as(sentence).isEqualTo("NLU_CLARIFICATION");
            assertThat(result.answer().message()).as(sentence).isEqualTo(VietnameseParser.DATE_QUESTION);
            assertThat(slots(id)).as(sentence).doesNotContainKeys("checkIn", "checkOut", "hotelName");
        }
    }
    @Test void aRealDayPhraseStillWorksAsBefore() {
        var agent = f.agent((request, control) -> { throw new AssertionError("DETERMINISTIC never calls the model"); }, limits());
        for (String sentence : List.of("ngày mai đi Đà Nẵng", "Tìm khách sạn từ ngày mai ở Đà Nẵng")) {
            String id = "c" + sentence.hashCode();
            turn(agent, id, sentence);
            assertThat(slots(id).get("checkIn").value().asText()).as(sentence).isEqualTo(tomorrow());
            assertThat(slots(id).get("cityName").value().asText()).as(sentence).isEqualTo("Đà Nẵng");
        }
    }
    @Test void hybridNeverReadsTheDayInsideANameAsTheStay() {
        String sentence = NAMES.getFirst();
        String stayAndName = v2("{\"cityName\":" + slot("Đà Nẵng", "Đà Nẵng", false) + ",\"hotelName\":" + slot("Ngày Mai", "Ngày Mai", false) + "}",
                "{\"kind\":\"RELATIVE\",\"span\":\"Ngày Mai\",\"relative\":\"TOMORROW\"}", "[]");
        var o = ExtractionValidator.validate(HybridExtraction.parse(stayAndName), PiiRedactor.redact(sentence), SearchCriteriaState.empty(), f.clock);
        assertThat(o.reason()).isEqualTo("DATE_IN_NAME");
        var calls = new AtomicInteger();
        var asked = turn(f.agent((request, control) -> { calls.incrementAndGet(); return text(stayAndName); }, limits().withNlu(AgentProperties.Nlu.HYBRID)), "h1", sentence);
        assertThat(calls).hasValue(1); // the regex now asks, so HYBRID consults the model
        assertThat(asked.answer().message()).isEqualTo(VietnameseParser.DATE_QUESTION); // rejected draft: the regex answer
        assertThat(slots("h1")).isEmpty();
        // The name alone (no stay) is a hotel name after an accommodation noun: applied, no date.
        String nameOnly = v2("{\"cityName\":" + slot("Đà Nẵng", "Đà Nẵng", false) + ",\"hotelName\":" + slot("Ngày Mai", "Ngày Mai", false) + "}", "null", "[]");
        turn(f.agent((request, control) -> text(nameOnly), limits().withNlu(AgentProperties.Nlu.HYBRID)), "h2", sentence);
        assertThat(slots("h2").get("hotelName").value().asText()).isEqualTo("Ngày Mai");
        assertThat(slots("h2")).doesNotContainKeys("checkIn", "checkOut");
    }
}
