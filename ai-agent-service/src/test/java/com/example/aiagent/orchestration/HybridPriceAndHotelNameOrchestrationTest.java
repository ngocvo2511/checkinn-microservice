package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Live-eval v2 regressions through the real orchestrator and loopback READ server: HOLD1-031 ("tầm 800k/đêm") gives the
 * same code-computed range on the regex fast path (DETERMINISTIC and HYBRID, 0 model calls) and on the HYBRID model path,
 * and the answer states it; HOLD1-026 ("khách sạn ở Đảo Mây") is never a hotel name. Scripted model, not a quality test.
 */
class HybridPriceAndHotelNameOrchestrationTest {
    final OrchestrationTest f = new OrchestrationTest();
    final List<String> paths = Collections.synchronizedList(new ArrayList<>());
    String locations = "[]";
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> { paths.add(path); return path.contains("locations") ? locations : fallback.apply(path); };
    }
    @AfterEach void close() throws Exception { f.close(); }

    AgentOrchestrator hybrid(Function<ChatRequest, ChatResponse> model) {
        return f.agent((request, control) -> model.apply(request), limits().withNlu(AgentProperties.Nlu.HYBRID));
    }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, String message) {
        return agent.turnVietnameseWithContext(id, 0, message, new AtomicBoolean());
    }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }
    void assertRange(String id) {
        assertThat(criteria(id).confirmed("minPrice").decimalValue()).as(id).isEqualByComparingTo("640000");
        assertThat(criteria(id).confirmed("maxPrice").decimalValue()).as(id).isEqualByComparingTo("960000");
    }

    @Test void hold1031SameRangeOnRegexAndHybridAndTheAnswerSaysIt() {
        String sentence = "Tìm khách sạn ở Nha Trang tầm 800k/đêm";
        var deterministic = turn(f.agent((r, c) -> { throw new AssertionError("DETERMINISTIC never calls the model"); }, limits()), "det", sentence);
        var fast = turn(hybrid(r -> { throw new AssertionError("fast path: 0 model calls"); }), "fast", sentence);
        for (var entry : Map.of("det", deterministic, "fast", fast).entrySet()) {
            assertThat(entry.getValue().budget().modelRequests()).as(entry.getKey()).isZero();
            assertRange(entry.getKey());
            assertThat(criteria(entry.getKey()).confirmed("cityName").asText()).isEqualTo("Nha Trang");
            assertThat(entry.getValue().answer().message()).as(entry.getKey()).contains("giá khoảng 640.000–960.000đ/đêm", "tối đa 900k/đêm");
        }
        assertThat(deterministic.answer().category()).isEqualTo(fast.answer().category());
        // A sentence the grammar cannot read goes to the model; code computes the same range from its span.
        String unparsed = "Tìm chỗ nghỉ ở Nha Trang giúp mình, tầm 800k/đêm";
        var model = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Nha Trang", "Nha Trang", false) + ",\"maxPrice\":"
                + slot(800000, "tầm 800k/đêm", false) + "}", "null", "[]"))), "model", unparsed);
        assertThat(model.budget().modelRequests()).isEqualTo(1);
        assertRange("model");
        assertThat(model.answer().message()).contains("giá khoảng 640.000–960.000đ/đêm");
        // A model that picks a bound itself is refused; nothing is applied.
        var picked = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Nha Trang", "Nha Trang", false) + ",\"maxPrice\":"
                + slot(960000, "tầm 800k/đêm", false) + "}", "null", "[]"))), "picked", unparsed);
        assertThat(picked.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(criteria("picked").slots()).isEmpty();
    }
    @Test void reversedDirectionFromTheModelIsNotApplied() {
        String sentence = "Tìm chỗ nghỉ ở Nha Trang giúp mình, giá từ 1 triệu/đêm";
        var result = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Nha Trang", "Nha Trang", false) + ",\"maxPrice\":"
                + slot(1000000, "từ 1 triệu/đêm", false) + "}", "null", "[]"))), "reversed", sentence);
        assertThat(result.budget().modelRequests()).isEqualTo(1);
        assertThat(criteria("reversed").slots()).isEmpty();
        assertThat(f.meters.counter("agent.nlu.hybrid", "outcome", "REJECTED").count()).isEqualTo(1.0);
    }
    @Test void hold1026PlaceAfterOIsResolvedThroughA06AndNeverAppliedAsAHotelName() {
        // The regex grammar does not know "Đảo Mây", so the model is consulted and (wrongly) says hotelName.
        String sentence = "Tìm khách sạn ở Đảo Mây";
        var model = (Function<ChatRequest, ChatResponse>) r -> text(v2("{\"hotelName\":" + slot("Đảo Mây", "Đảo Mây", false) + "}", "null", "[]"));
        var none = turn(hybrid(model), "none", sentence);
        assertThat(paths).anyMatch(p -> p.endsWith("/cities/search/locations"));
        assertThat(none.answer().message()).contains("Không tìm thấy địa điểm");
        assertThat(criteria("none").slots()).doesNotContainKeys("hotelName", "cityName");
        // One A06 match: the catalog name becomes the destination.
        locations = "[{\"id\":\"77777777-7777-4777-8777-777777777777\",\"name\":\"Đảo Mây\",\"type\":\"CITY\",\"parentName\":\"Khánh Hòa\",\"parentId\":\"88888888-8888-4888-8888-888888888888\"}]";
        turn(hybrid(model), "one", sentence);
        assertThat(criteria("one").confirmed("cityName").asText()).isEqualTo("Đảo Mây");
        assertThat(criteria("one").slots()).doesNotContainKey("hotelName");
    }
    @Test void hotelNameRightAfterTheNounIsStillAHotelName() {
        String sentence = "Tìm giúp mình khách sạn Mường Thanh ở Đà Lạt nha bạn";
        turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Đà Lạt", "Đà Lạt", false) + ",\"hotelName\":"
                + slot("Mường Thanh", "khách sạn Mường Thanh", false) + "}", "null", "[]"))), "named", sentence);
        assertThat(criteria("named").confirmed("hotelName").asText()).isEqualTo("Mường Thanh");
        assertThat(criteria("named").confirmed("cityName").asText()).isEqualTo("Đà Lạt");
    }
}
