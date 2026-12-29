package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.*;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.IntFunction;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.boot.test.system.*;
import static com.example.aiagent.orchestration.HybridTurnLifecycleTest.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Closing fix P4: HTTP 503 from the model is retried exactly once inside the turn, nothing else is, and every model call leaves
 * one log line without the sentence, the model text, a value or a key. Scripted provider, no network.
 */
@ExtendWith(OutputCaptureExtension.class)
class ModelRetryTest {
    static final String LINE = "agent_model_call ";
    final OrchestrationTest f = new OrchestrationTest();
    final AtomicInteger calls = new AtomicInteger(), turns = new AtomicInteger();
    @BeforeEach void start() throws Exception { f.start(); f.model.set(0); }
    @AfterEach void close() throws Exception { f.close(); }

    static AgentOrchestrator agent(OrchestrationTest f, LlmProviderAdapter provider, AgentProperties properties, boolean retry) {
        return new AgentOrchestrator(properties, provider, f.registry, f.store, f.clock, f.meters, null, 4, true, properties.provider() == AgentProperties.Provider.FAKE, null, retry);
    }
    static ProviderException failure(ProviderException.Category category, int status) { return new ProviderException(category, status); }
    /** The n-th call (from 1) throws what the script returns, or answers with the city draft when it returns null. */
    AgentOrchestrator script(IntFunction<RuntimeException> script, AgentProperties properties, boolean retry) {
        var agent = agent(f, (request, control) -> {
            var failure = script.apply(calls.incrementAndGet());
            if (failure != null) throw failure;
            return answer();
        }, properties.withNlu(AgentProperties.Nlu.HYBRID), retry);
        f.agents.add(agent); return agent;
    }
    static ChatResponse answer() { return text(draft("REFINE", CITY)); }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, AtomicBoolean cancelled) { return agent.turnVietnameseWithContext("retry" + turns.incrementAndGet(), 0, ASKED, cancelled); }
    static List<String> lines(CapturedOutput output) { return output.getAll().lines().filter(l -> l.contains(LINE)).map(l -> l.substring(l.indexOf(LINE))).toList(); }

    @Test void a503IsRetriedOnceAndTheTurnIsAnswered(CapturedOutput output) {
        var result = turn(script(n -> n == 1 ? failure(ProviderException.Category.UNAVAILABLE, 503) : null, limits(), true), new AtomicBoolean());
        assertThat(calls).hasValue(2);
        assertThat(result.budget().modelRequests()).isEqualTo(2);
        assertThat(result.answer().category()).isNotEqualTo("NLU_CLARIFICATION");
        assertThat(f.store.findById("retry1").orElseThrow().criteria().confirmed("cityName").asText()).isEqualTo("Đà Lạt");
        assertThat(Duration.ofNanos(result.budget().durationNanos())).isGreaterThanOrEqualTo(AgentOrchestrator.RETRY_WAIT);
        assertThat(lines(output)).hasSize(2);
        assertThat(lines(output).get(0)).startsWith(LINE + "requestId=" + result.requestId() + " attempt=1 result=FAILED http=503 error=UNAVAILABLE validator=- ms=");
        assertThat(lines(output).get(1)).startsWith(LINE + "requestId=" + result.requestId() + " attempt=2 result=ACCEPTED http=200 error=- validator=ACCEPTED ms=");
    }
    @Test void aSecond503IsNotRetriedAgain() {
        var result = turn(script(n -> failure(ProviderException.Category.UNAVAILABLE, 503), limits(), true), new AtomicBoolean());
        assertThat(calls).hasValue(2);
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
    }
    static List<Arguments> others() {
        var out = new ArrayList<Arguments>();
        for (int status : new int[]{0, 302, 400, 401, 403, 404, 500, 502, 504}) out.add(Arguments.of(ProviderException.Category.UNAVAILABLE, status));
        for (var category : ProviderException.Category.values()) if (category != ProviderException.Category.UNAVAILABLE) out.add(Arguments.of(category, 0));
        out.add(Arguments.of(ProviderException.Category.QUOTA_EXCEEDED, 429)); out.add(Arguments.of(ProviderException.Category.QUOTA_EXCEEDED, 503));
        return out;
    }
    @ParameterizedTest @MethodSource("others")
    void nothingElseIsRetried(ProviderException.Category category, int status, CapturedOutput output) {
        var result = turn(script(n -> failure(category, status), limits(), true), new AtomicBoolean());
        assertThat(calls).hasValue(1);
        assertThat(result.budget().modelRequests()).isEqualTo(1);
        assertThat(lines(output)).singleElement().asString().contains(" attempt=1 result=FAILED http=" + (status == 0 ? "-" : status) + " error=" + category + " ");
    }
    @Test void malformedAnswersAreNotRetried(CapturedOutput output) {
        var agent = agent(f, (request, control) -> { calls.incrementAndGet(); return text("{\"action\":\"Huế 900k\"}"); }, limits().withNlu(AgentProperties.Nlu.HYBRID), true);
        f.agents.add(agent); turn(agent, new AtomicBoolean());
        assertThat(calls).hasValue(1);
        assertThat(lines(output)).singleElement().asString().contains(" result=UNUSABLE http=200 ");
    }
    /** The live evaluation builds the orchestrator itself and has its own retry. */
    @Test void onlyTheServiceWiringRetries() {
        turn(script(n -> failure(ProviderException.Category.UNAVAILABLE, 503), limits(), false), new AtomicBoolean());
        assertThat(calls).hasValue(1);
        calls.set(0);
        var publicly = new AgentOrchestrator(limits().withNlu(AgentProperties.Nlu.HYBRID), (request, control) -> { calls.incrementAndGet(); throw failure(ProviderException.Category.UNAVAILABLE, 503); },
                f.registry, f.store, f.clock, f.meters, null, 4, true, true);
        f.agents.add(publicly); turn(publicly, new AtomicBoolean());
        assertThat(calls).hasValue(1);
        calls.set(0);
        var wired = new OrchestrationConfiguration().agentOrchestrator(limits().withNlu(AgentProperties.Nlu.HYBRID), (request, control) -> { calls.incrementAndGet(); throw failure(ProviderException.Category.UNAVAILABLE, 503); },
                f.registry, f.store, f.meters, null, f.clock, 4, true, true, false, false, false, null, null, null, null, () -> com.example.aiagent.nlu.CatalogCities.NONE);
        f.agents.add(wired); turn(wired, new AtomicBoolean());
        assertThat(calls).hasValue(2);
    }
    @Test void noModelRequestLeftMeansNoRetry() {
        turn(script(n -> failure(ProviderException.Category.UNAVAILABLE, 503), limits(1, 6, 6, 2, Duration.ofSeconds(10)), true), new AtomicBoolean());
        assertThat(calls).hasValue(1);
    }
    /** 503 with less than the wait left: no retry. With a little more: the second call gets only what is left of the turn. */
    @Test void theRetryNeverPassesTheTurnDeadline() {
        var late = script(n -> { sleep(700); return failure(ProviderException.Category.UNAVAILABLE, 503); }, limits(3, 6, 6, 2, Duration.ofMillis(1000)), true);
        var first = turn(late, new AtomicBoolean());
        assertThat(calls).hasValue(1);
        assertThat(Duration.ofNanos(first.budget().durationNanos())).isLessThan(Duration.ofMillis(1300));
        calls.set(0);
        var remaining = new AtomicReference<Duration>();
        var agent = agent(f, (request, control) -> {
            if (calls.incrementAndGet() == 1) throw failure(ProviderException.Category.UNAVAILABLE, 503);
            remaining.set(control.remaining()); sleep(5000); return answer();
        }, limits(3, 6, 6, 2, Duration.ofMillis(1500)).withNlu(AgentProperties.Nlu.HYBRID), true);
        f.agents.add(agent);
        var second = turn(agent, new AtomicBoolean());
        assertThat(calls).hasValue(2);
        assertThat(remaining.get()).isLessThan(Duration.ofMillis(1001));
        assertThat(second.answer().category()).isIn("TURN_TIMEOUT", "NLU_CLARIFICATION");
        assertThat(Duration.ofNanos(second.budget().durationNanos())).isLessThan(Duration.ofMillis(2000));
    }
    @Test void aCustomerCancelEndsTheWait() {
        var cancelled = new AtomicBoolean();
        var result = turn(script(n -> { cancelled.set(false); new Thread(() -> { sleep(100); cancelled.set(true); }).start(); return failure(ProviderException.Category.UNAVAILABLE, 503); }, limits(), true), cancelled);
        assertThat(result.answer().category()).isEqualTo("CANCELLED");
        assertThat(calls).hasValue(1);
        assertThat(Duration.ofNanos(result.budget().durationNanos())).isLessThan(AgentOrchestrator.RETRY_WAIT);
    }
    /** Every outcome's line holds codes only: a fixed shape that cannot carry the sentence, the answer, a value or a key. */
    @Test void theLogHoldsNoTextValueOrKey(CapturedOutput output) {
        String sentence = "Tìm khách sạn ở Đà Lạt tối đa 912k một đêm nha, gọi 0912345678 hoặc khach@example.com";
        String span = "\"price\":{\"kind\":\"MAX\",\"span\":\"tối đa 912k\",\"amounts\":[";
        var answers = List.of(
                "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{" + CITY + "}," + span + "912000]}}",
                "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{" + CITY + "}," + span + "913000]}}",
                "raw answer 912000 synthetic-key");
        for (int i = 0; i < answers.size(); i++) {
            String raw = answers.get(i);
            var agent = agent(f, (request, control) -> text(raw), limits().withNlu(AgentProperties.Nlu.HYBRID), true);
            f.agents.add(agent); agent.turnVietnameseWithContext("log" + i, 0, sentence, new AtomicBoolean());
        }
        var failing = agent(f, (request, control) -> { throw new IllegalStateException("synthetic-key 912k Đà Lạt"); }, limits().withNlu(AgentProperties.Nlu.HYBRID), true);
        f.agents.add(failing); failing.turnVietnameseWithContext("log9", 0, sentence, new AtomicBoolean());
        assertThat(lines(output)).hasSize(4).allSatisfy(line -> assertThat(line.strip())
                .matches("agent_model_call requestId=[0-9a-f-]{32,36} attempt=[12] result=[A-Z_]+ http=(-|[0-9]{3}) error=(-|[A-Z_]+) validator=(-|[A-Z_]+) ms=[0-9]+"));
        assertThat(lines(output).get(1)).contains("result=REJECTED").doesNotContain("validator=-");
        // The id of a turn is random and may hold "912" by chance.
        assertThat(output.getAll().replaceAll("requestId=[0-9a-f-]{32,36}", "requestId=")).doesNotContain("912", "synthetic-key", "Đà Lạt", "0912345678", "khach@example.com");
    }
    private static void sleep(long millis) { try { Thread.sleep(millis); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); } }
}
