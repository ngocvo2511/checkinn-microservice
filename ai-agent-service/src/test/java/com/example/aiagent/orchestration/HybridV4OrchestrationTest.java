package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.nlu.HybridExtraction;
import com.example.aiagent.nlu.PiiRedactor;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 2: HYBRID contract v4 through the real orchestrator with a scripted offline model (plumbing only, nothing about
 * real model quality): the v4 flag, the masked history lines, the partial-apply note and the dropped stay completion.
 */
class HybridV4OrchestrationTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String OWNER = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    static final String SAPA = "[{\"id\":\"44444444-4444-4444-8444-444444444444\",\"name\":\"Sa Pa\",\"type\":\"CITY\",\"parentName\":\"Lào Cai\",\"parentId\":\"55555555-5555-4555-8555-555555555555\"}]";
    final OrchestrationTest f = new OrchestrationTest();
    final List<AgentOrchestrator> mine = new ArrayList<>();
    final List<ChatRequest> seen = new CopyOnWriteArrayList<>();
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> path.contains("locations") ? SAPA : fallback.apply(path);
    }
    @AfterEach void close() throws Exception { mine.forEach(AgentOrchestrator::close); f.close(); }

    AgentOrchestrator agent(boolean v4, String... outputs) {
        var queue = new ArrayDeque<>(List.of(outputs));
        return agent(v4, utterance -> queue.poll());
    }
    /** The scripted model answers by the utterance it receives (a regex fast-path turn makes no call). */
    AgentOrchestrator agent(boolean v4, java.util.function.Function<String, String> byUtterance) {
        var agent = new AgentOrchestrator(limits().withNlu(AgentProperties.Nlu.HYBRID), (request, control) -> {
            seen.add(request);
            String next;
            try { next = byUtterance.apply(wire(request).path("utterance").asText()); } catch (Exception e) { throw new AssertionError(e); }
            if (next == null) throw new AssertionError("unexpected model call");
            return text(next);
        }, f.registry, f.store, f.clock, f.meters, null, AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS, true, v4);
        mine.add(agent);
        return agent;
    }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }
    static String sapa(String extra) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Sa Pa\",\"span\":\"Sa Pa\",\"inferred\":false}}" + extra + "}";
    }
    static com.fasterxml.jackson.databind.JsonNode wire(ChatRequest request) throws Exception {
        return JSON.readTree(((UserMessage) request.messages().getLast()).singleText());
    }

    @Test void flagOffKeepsV3AndFlagOnSendsV4WithoutHistoryOnTheFirstTurn() throws Exception {
        String v3 = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Sa Pa\",\"span\":\"Sa Pa\",\"inferred\":false}},\"stay\":null,\"unsupported\":[]}";
        turn(agent(false, v3), "v3", 0, "Tìm chỗ nghỉ ở Sa Pa giúp mình");
        assertThat(seen.getLast().responseFormat().jsonSchema().name()).isEqualTo("vietnamese_read_extraction_v3");
        turn(agent(true, sapa("")), "v4", 0, "Tìm chỗ nghỉ ở Sa Pa giúp mình");
        assertThat(seen.getLast().responseFormat().jsonSchema().name()).isEqualTo(HybridExtraction.SCHEMA_NAME_V4);
        assertThat(wire(seen.getLast()).has("recentTurns")).as("first turn: no history").isFalse();
        assertThat(f.store.findById("v4").orElseThrow().criteria().confirmed("cityName").asText()).isEqualTo("Sa Pa");
    }
    /** The public typed path (phase 9C): the stored history line is the masked sentence, and the model gets it masked again. */
    @Test void secondTurnSendsTwoMaskedHistoryLinesAndTheUnsupportedPartIsNamed() throws Exception {
        var agent = agent(true, sapa(""), sapa(",\"unsupported\":[{\"span\":\"view núi\",\"category\":\"AMENITY\"}]"));
        var props = limits().withNlu(AgentProperties.Nlu.HYBRID);
        var app = new PublicAgentApplication(props, agent, f.store, f.clock);
        String id = app.create(OWNER).conversationId();
        var first = app.message(OWNER, id, 0, "Tìm chỗ nghỉ ở Sa Pa giúp mình, số 0900000000, mail khach.thu@example.com");
        var second = app.message(OWNER, id, first.revision(), "chỗ nghỉ ở Sa Pa có view núi");
        assertThat(seen).hasSize(2);
        var history = wire(seen.get(1)).path("recentTurns");
        assertThat(history.size()).as(history.toString()).isEqualTo(2);
        assertThat(history.get(0).path("from").asText()).isEqualTo("user");
        assertThat(history.get(0).path("text").asText()).startsWith("Tìm chỗ nghỉ ở Sa Pa");
        assertThat(history.get(1).path("from").asText()).isEqualTo("agent");
        String sent = history.toString();
        assertThat(sent).contains(PiiRedactor.PHONE_MASK).contains(PiiRedactor.EMAIL_MASK).doesNotContain("0900000000").doesNotContain("khach.thu@example.com");
        for (var line : history) assertThat(line.path("text").asText().length()).isLessThanOrEqualTo(HybridExtraction.RECENT_TURN_CHARS);
        // partial apply: the city is used and the unsupported part is named, never silent
        assertThat(second.message()).contains(AgentOrchestrator.PARTIAL_UNSUPPORTED_MARKER).contains("view núi");
        assertThat(f.store.findById(id).orElseThrow().criteria().confirmed("cityName").asText()).isEqualTo("Sa Pa");
        assertThat(f.meters.counter("agent.nlu.hybrid", "outcome", "PARTIAL_UNSUPPORTED").count()).isEqualTo(1.0);
    }
    @Test void onlyUnsupportedStaysUnsupported() {
        var result = turn(agent(true, "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"unsupported\":[{\"span\":\"view núi\",\"category\":\"AMENITY\"}]}"),
                "only", 0, "chỗ nào có view núi đẹp");
        assertThat(result.answer().message()).doesNotContain(AgentOrchestrator.PARTIAL_UNSUPPORTED_MARKER);
        assertThat(f.store.findById("only").orElseThrow().criteria().slots()).isEmpty();
    }
    @Test void historyNeverHoldsButtonLabelsIdentifiersOrBookingCodes() {
        var labels = List.of("Yêu cầu READ: xem phòng", "Chọn khách sạn từ kết quả số 1",
                "Mã của bạn là 44444444-4444-4444-8444-444444444444", "Booking BK7Q2M9X đã ghi nhận");
        for (String label : labels) {
            var state = new ConversationState("h", 1, 2, List.of(new ConversationState.Message(true, label), new ConversationState.Message(false, "Mình đã ghi nhận.")),
                    SearchCriteriaState.empty(), List.of(), f.clock.instant(), f.clock.instant().plusSeconds(600));
            var turns = AgentOrchestrator.recentTurns(state);
            assertThat(turns).as(label).extracting(HybridExtraction.RecentTurn::text).doesNotContain(label).contains("Mình đã ghi nhận.");
        }
    }
    @Test void v4ReadsABareLengthOfStayItselfInsteadOfTheStayCompletion() {
        var agent = agent(true, utterance -> utterance.equals("ở 2 đêm")
                ? "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"stay\":{\"kind\":\"NIGHTS\",\"span\":\"ở 2 đêm\",\"nights\":2,\"nightsSpan\":\"2 đêm\"}}"
                : sapa(",\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"ngày 20/12/2026\",\"checkIn\":\"2026-12-20\"}"));
        var first = turn(agent, "nights", 0, "Tìm chỗ nghỉ ở Sa Pa giúp mình ngày 20/12/2026");
        int calls = seen.size();
        turn(agent, "nights", first.stateRevision(), "ở 2 đêm");
        assertThat(seen.size()).as("the model reads the bare nights (stay kind NIGHTS)").isEqualTo(calls + 1);
        assertThat(f.meters.counter("agent.nlu.hybrid", "outcome", "STAY_COMPLETED").count()).isZero();
        var criteria = f.store.findById("nights").orElseThrow().criteria();
        assertThat(criteria.slots().get("checkOut").value().asText()).isEqualTo("2026-12-22");
    }
}
