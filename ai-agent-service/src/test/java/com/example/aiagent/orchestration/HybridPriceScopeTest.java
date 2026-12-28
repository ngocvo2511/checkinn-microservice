package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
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

    private AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }
}
