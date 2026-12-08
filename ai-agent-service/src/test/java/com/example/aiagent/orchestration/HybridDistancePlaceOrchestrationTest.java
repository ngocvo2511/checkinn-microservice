package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * v5: HOLD4-018 / HOLD4-020 through the real orchestrator and loopback READ server. The recorded model outputs labelled
 * a place name as DISTANCE; the answer is now the A06 destination question (several or no locations), never
 * "chưa hỗ trợ khoảng cách", and nothing is applied. A real distance stays UNSUPPORTED. Scripted model.
 */
class HybridDistancePlaceOrchestrationTest {
    final OrchestrationTest f = new OrchestrationTest();
    String locations = "[]";
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> path.contains("locations") ? locations : fallback.apply(path);
    }
    @AfterEach void close() throws Exception { f.close(); }
    AgentOrchestrator.Result turn(String raw, String id, String message) {
        return f.agent((request, control) -> text(raw), limits().withNlu(AgentProperties.Nlu.HYBRID)).turnVietnameseWithContext(id, 0, message, new AtomicBoolean());
    }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }
    static String location(String id, String name, String parent) {
        return "{\"id\":\"" + id + "\",\"name\":\"" + name + "\",\"type\":\"CITY\",\"parentName\":\"" + parent + "\",\"parentId\":null}";
    }

    @Test void hold4018AsksWhichAnPhuInsteadOfRefusing() {
        locations = "[" + location("0004a005-0000-4000-8000-0004a0000005", "An Phú", "An Giang") + ","
                + location("0004a006-0000-4000-8000-0004a0000006", "An Phú", "Bình Dương") + "]";
        var result = turn("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"An Phú\",\"span\":\"An Phú\",\"inferred\":false}},"
                + "\"stay\":null,\"unsupported\":[{\"span\":\"khu\",\"category\":\"DISTANCE\"}]}", "anphu", "Cho mình xem chỗ ở khu An Phú");
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(result.answer().message()).contains("Có nhiều địa điểm khớp", "An Giang", "Bình Dương").doesNotContain("khoảng cách");
        assertThat(criteria("anphu").slots()).isEmpty();
    }
    @Test void hold4020AsksAgainForAnUnknownPlaceInsteadOfRefusing() {
        var result = turn("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[{\"span\":\"Đồi Thông Gió\",\"category\":\"DISTANCE\"}]}",
                "doi", "Có homestay nào tại Đồi Thông Gió không");
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(result.answer().message()).contains("Không tìm thấy địa điểm").doesNotContain("khoảng cách");
        assertThat(criteria("doi").slots()).isEmpty();
    }
    @Test void aRealDistanceIsStillUnsupported() {
        var result = turn("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Đà Lạt\",\"span\":\"Đà Lạt\",\"inferred\":false}},"
                + "\"stay\":null,\"unsupported\":[{\"span\":\"cách trung tâm Đà Lạt 2 km\",\"category\":\"DISTANCE\"}]}", "km", "Phòng cách trung tâm Đà Lạt 2 km");
        assertThat(result.answer().category()).isEqualTo("UNSUPPORTED");
        assertThat(result.answer().message()).contains("khoảng cách");
        assertThat(criteria("km").slots()).isEmpty();
    }
}
