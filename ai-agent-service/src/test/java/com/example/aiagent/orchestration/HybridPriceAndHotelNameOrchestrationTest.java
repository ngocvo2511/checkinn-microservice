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
        // v3 (08/12/2026): the regex grammar yields on an approximate price. DETERMINISTIC asks and applies nothing price
        // related; HYBRID sends the sentence to the model and code computes the range from its span.
        String sentence = "Tìm khách sạn ở Nha Trang tầm 800k/đêm";
        var deterministic = turn(f.agent((r, c) -> { throw new AssertionError("DETERMINISTIC never calls the model"); }, limits()), "det", sentence);
        assertThat(deterministic.budget().modelRequests()).isZero();
        assertThat(deterministic.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(criteria("det").slots()).doesNotContainKeys("minPrice", "maxPrice");
        var yielded = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Nha Trang", "Nha Trang", false) + ",\"maxPrice\":"
                + slot(800000, "tầm 800k/đêm", false) + "}", "null", "[]"))), "fast", sentence);
        assertThat(yielded.budget().modelRequests()).isEqualTo(1);
        assertRange("fast");
        assertThat(criteria("fast").confirmed("cityName").asText()).isEqualTo("Nha Trang");
        assertThat(yielded.answer().message()).contains("giá khoảng 640.000–960.000đ/đêm", "tối đa 900k/đêm");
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
    @Test void unaccentedCoNeverAppliesARangeInEitherModeEvenWithAWrongModelValue() {
        // v4 (decision 08/12/2026): "có phòng dưới hai triệu mỗi đêm" is maxPrice 2.000.000 on the fast path in both modes
        // (0 model requests), never the old 1.6–2.4M range.
        for (var mode : java.util.List.of("d", "h")) {
            String id = "below" + mode;
            var below = turn(mode.equals("d") ? f.agent((r, c) -> { throw new AssertionError("fast path never calls the model"); }, limits())
                    : hybrid(r -> { throw new AssertionError("fast path never calls the model"); }), id, "tim khach san o da lat co phong duoi hai trieu moi dem");
            assertThat(below.budget().modelRequests()).isZero();
            assertThat(criteria(id).confirmed("maxPrice").decimalValue()).isEqualByComparingTo("2000000");
            assertThat(criteria(id).slots()).doesNotContainKey("minPrice");
            assertThat(below.answer().message()).contains("tối đa 2.000.000đ/đêm");
        }
        for (String sentence : java.util.List.of("co gia hai trieu moi dem o da lat")) {
            String id = "co" + sentence.length();
            var det = turn(f.agent((r, c) -> { throw new AssertionError("DETERMINISTIC never calls the model"); }, limits()), id + "d", sentence);
            assertThat(det.budget().modelRequests()).isZero();
            assertThat(criteria(id + "d").slots()).doesNotContainKeys("minPrice", "maxPrice");
            // A model that returns the old wrong reading (an approximate 2 million, or a bound without a direction).
            for (String field : java.util.List.of("maxPrice", "minPrice")) {
                var hybrid = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Đà Lạt", "da lat", false) + ",\"" + field + "\":"
                        + slot(2000000, sentence.contains("phong") ? "co phong duoi hai trieu moi dem" : "co gia hai trieu moi dem", false) + "}", "null", "[]"))), id + field, sentence);
                assertThat(hybrid.budget().modelRequests()).isEqualTo(1);
                assertThat(criteria(id + field).slots()).as(sentence + field).doesNotContainKeys("minPrice", "maxPrice");
            }
        }
    }
    // v4 (live-eval v3 §5): "resort" / "còn phòng" mislabelled AMENITY are dropped; the search still runs. A real amenity stays atomic.
    @Test void accommodationWordsMislabelledAsAmenityNoLongerRefuseTheSearch() {
        var search = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Phú Quốc", "Phú Quốc", false) + "}", "null",
                "[{\"span\":\"resort\",\"category\":\"AMENITY\"},{\"span\":\"còn phòng\",\"category\":\"AMENITY\"}]"))), "resort", "Có resort nào ở Phú Quốc còn phòng không nhỉ");
        assertThat(search.answer().category()).isNotEqualTo("UNSUPPORTED");
        assertThat(criteria("resort").confirmed("cityName").asText()).isEqualTo("Phú Quốc");
        var pool = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Phú Quốc", "Phú Quốc", false) + "}", "null",
                "[{\"span\":\"resort\",\"category\":\"AMENITY\"},{\"span\":\"có hồ bơi\",\"category\":\"AMENITY\"}]"))), "pool", "Resort ở Phú Quốc có hồ bơi nhỉ");
        assertThat(pool.answer().category()).isEqualTo("UNSUPPORTED");
        assertThat(criteria("pool").slots()).isEmpty();
    }
    @Test void tripPurposeIsIgnoredSilentlyWhileAnAmenityStaysUnsupported() {
        var purpose = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Đà Lạt", "Đà Lạt", false) + "}", "null",
                "[{\"span\":\"hóng mát\",\"category\":\"OTHER\"}]"))), "purpose", "Muốn lên Đà Lạt hóng mát, tìm giúp khách sạn");
        assertThat(criteria("purpose").confirmed("cityName").asText()).isEqualTo("Đà Lạt");
        assertThat(purpose.answer().category()).isNotEqualTo("UNSUPPORTED");
        assertThat(purpose.answer().message()).doesNotContain("chưa hỗ trợ", "chưa lọc", "tiêu chí khác", "hóng mát");
        var amenity = turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Đà Nẵng", "Đà Nẵng", false) + "}", "null",
                "[{\"span\":\"có view biển\",\"category\":\"AMENITY\"}]"))), "amenity", "Tìm khách sạn ở Đà Nẵng có view biển");
        assertThat(amenity.answer().category()).isEqualTo("UNSUPPORTED");
        assertThat(amenity.answer().message()).contains("chưa hỗ trợ tiện ích");
        assertThat(criteria("amenity").slots()).isEmpty();
        // The same amenity reported as OTHER is refused (KNOWN_UNSUPPORTED), never dropped silently.
        turn(hybrid(r -> text(v2("{\"cityName\":" + slot("Đà Nẵng", "Đà Nẵng", false) + "}", "null",
                "[{\"span\":\"có view biển\",\"category\":\"OTHER\"}]"))), "other", "Tìm khách sạn ở Đà Nẵng có view biển");
        assertThat(criteria("other").slots()).isEmpty();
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
