package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.ProviderException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.slot;
import static com.example.aiagent.orchestration.HybridNluOrchestrationTest.v2;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Gate 5a of GATES-v6.md, offline: in chat (no retry, the user is waiting) a model call that times out, fails at the
 * provider or gets a 503 gives exactly the regex answer of that turn (same category, message and criteria as
 * DETERMINISTIC, nothing from the model applied), is called once only, and the next turn still calls the model.
 */
class HybridV6RuntimeFallbackTest {
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> path.contains("locations") ? "[]" : fallback.apply(path);
    }
    @AfterEach void close() throws Exception { f.close(); }

    /** Sentences the regex grammar asks about (dates it does not read, generic people, a missing per-night scope). */
    static final List<String> ASKED = List.of("Đi Huế cuối tuần sau để chụp ảnh", "Nhóm 4 người đi Nha Trang", "Hà Nội tầm 1 triệu");
    /** A short model timeout, so the real cut (not a thrown TIMEOUT) is exercised; the turn deadline stays far above it. */
    static AgentProperties hybridProps() {
        return new AgentProperties(true, AgentProperties.Provider.FAKE, "fake-v1", "GEMINI_API_KEY", Duration.ofMillis(300),
                Duration.ofSeconds(1), Duration.ofSeconds(10), 6, 6, 3, 2, 0, false, AgentProperties.Nlu.HYBRID);
    }
    static Map<String, LlmProviderAdapter> failures() {
        var out = new LinkedHashMap<String, LlmProviderAdapter>();
        out.put("cut by the model timeout", (request, control) -> {
            try { Thread.sleep(5_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return text("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[]}");
        });
        out.put("provider timeout", (request, control) -> { throw new ProviderException(ProviderException.Category.PROVIDER_TIMEOUT); });
        out.put("503 unavailable", (request, control) -> { throw new ProviderException(ProviderException.Category.UNAVAILABLE); });
        out.put("quota", (request, control) -> { throw new ProviderException(ProviderException.Category.QUOTA_EXCEEDED); });
        out.put("malformed provider answer", (request, control) -> { throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE); });
        return out;
    }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }

    @Test void everyFailedCallGivesExactlyTheRegexAnswerOfThatTurn() {
        var deterministic = f.agent((request, control) -> { throw new AssertionError("DETERMINISTIC never calls the model"); }, limits());
        for (String sentence : ASKED) {
            String detId = "det" + sentence.hashCode();
            var expected = turn(deterministic, detId, 0, sentence);
            for (var failure : failures().entrySet()) {
                String id = "h" + (sentence + failure.getKey()).hashCode();
                var calls = new AtomicInteger();
                LlmProviderAdapter counted = (request, control) -> { calls.incrementAndGet(); return failure.getValue().generate(request, control); };
                long started = System.nanoTime();
                var result = turn(f.agent(counted, hybridProps()), id, 0, sentence);
                String label = failure.getKey() + ": " + sentence;
                assertThat(Duration.ofNanos(System.nanoTime() - started)).as(label).isLessThan(Duration.ofSeconds(3)); // far below the 30 s deadline
                assertThat(calls).as(label).hasValue(1); // chat never retries
                assertThat(result.budget().modelRequests()).as(label).isEqualTo(1);
                assertThat(result.answer().category()).as(label).isEqualTo(expected.answer().category());
                assertThat(result.answer().message()).as(label).isEqualTo(expected.answer().message());
                assertThat(f.store.findById(id).orElseThrow().criteria().slots()).as(label).isEqualTo(f.store.findById(detId).orElseThrow().criteria().slots());
            }
        }
    }
    @Test void theTurnAfterAFailedCallStillCallsTheModel() {
        for (var failure : failures().entrySet()) {
            String id = "next" + failure.getKey().hashCode();
            var calls = new AtomicInteger();
            LlmProviderAdapter firstFailsThenAnswers = (request, control) -> calls.incrementAndGet() == 1 ? failure.getValue().generate(request, control)
                    : text(v2("{\"cityName\":" + slot("Huế", "Huế", false) + "}", "{\"kind\":\"RELATIVE\",\"span\":\"ngày kia\",\"relative\":\"DAY_AFTER_TOMORROW\"}", "[]"));
            var agent = f.agent(firstFailsThenAnswers, hybridProps());
            var first = turn(agent, id, 0, ASKED.getFirst());
            assertThat(f.store.findById(id).map(s -> s.criteria().slots()).orElse(Map.of())).as(failure.getKey()).isEmpty();
            var second = turn(agent, id, first.stateRevision(), "Đi Huế ngày kia nhé");
            assertThat(calls).as(failure.getKey()).hasValue(2);
            assertThat(second.budget().modelRequests()).as(failure.getKey()).isEqualTo(1);
            assertThat(f.store.findById(id).orElseThrow().criteria().confirmed("cityName").asText()).as(failure.getKey()).isEqualTo("Huế");
        }
    }
}
