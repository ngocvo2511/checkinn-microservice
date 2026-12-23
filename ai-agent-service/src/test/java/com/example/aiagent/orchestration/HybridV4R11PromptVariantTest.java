package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.nlu.HybridExtraction;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 contract C2 r5 (prompt v4-r11 iteration 2), offline plumbing only: a conversation that has never shown a result page
 * sends the v4-r5 instruction word for word; once a page was shown (valid, expired or of an older revision) it sends v4-r10 word
 * for word (the C2 card-choice rules and examples). The cards themselves never reach the model.
 */
class HybridV4R11PromptVariantTest {
    /** SHA-256 of the v4-r5 instruction on 189c00bc (promptSha256 of the master control runs of 2026-12-21). */
    static final String V4_R5_SHA = "39972af293d9836b02dbfa4225267fb0aeb2d1485a2f3f0d599b2db21645224d";
    /** SHA-256 of the v4-r10 instruction on 7650edbb (promptSha256 of 20261221T171541Z-advanced-holdout-v5). */
    static final String V4_R10_SHA = "1b08b3f41b11388430b3366cf87cfca39d36311db00b2aa67d5887e94339aa06";
    static final ObjectMapper JSON = new ObjectMapper();
    final OrchestrationTest f = new OrchestrationTest();
    final List<AgentOrchestrator> mine = new ArrayList<>();
    /** utterance -> system instruction the scripted model received, in call order. */
    final List<Map.Entry<String, String>> calls = new CopyOnWriteArrayList<>();
    final List<String> userMessages = new CopyOnWriteArrayList<>();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { mine.forEach(AgentOrchestrator::close); f.close(); }

    static String sha(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
    AgentOrchestrator agent() {
        var agent = new AgentOrchestrator(limits().withNlu(AgentProperties.Nlu.HYBRID), (request, control) -> {
            String utterance;
            String user = ((UserMessage) request.messages().getLast()).singleText();
            userMessages.add(user);
            try { utterance = JSON.readTree(user).path("utterance").asText(); }
            catch (Exception e) { throw new AssertionError(e); }
            calls.add(Map.entry(utterance, ((SystemMessage) request.messages().getFirst()).text()));
            return text("{\"action\":\"CLARIFY\",\"intent\":\"SEARCH\"}");
        }, f.registry, f.store, f.clock, f.meters, null, AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS, true, true);
        mine.add(agent);
        return agent;
    }
    long searched(AgentOrchestrator agent, String id) {
        var result = agent.turn(f.request(id, 0, PolicyExecutor.Intent.SEARCH, full()));
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(f.store.findById(id).orElseThrow().resultSet()).isNotNull();
        return result.stateRevision();
    }
    String lastInstruction(String utterance) {
        return calls.stream().filter(c -> c.getKey().equals(utterance)).reduce((a, b) -> b).orElseThrow().getValue();
    }

    @Test void theTwoVariantsAreV4R5AndV4R10WordForWord() throws Exception {
        assertThat(HybridExtraction.PROMPT_REVISION_V4).isEqualTo("v4-r11");
        assertThat(sha(HybridExtraction.instructionV4(false))).isEqualTo(V4_R5_SHA);
        assertThat(sha(HybridExtraction.instructionV4(true))).isEqualTo(V4_R10_SHA);
        assertThat(HybridExtraction.instructionV4()).isEqualTo(HybridExtraction.instructionV4(true));
        assertThat(HybridExtraction.instructionV4(false)).doesNotContain("One hotel choice", "Mây Trắng", "thứ ba trong danh sách",
                "Choosing or taking multiple cards", "check its span occurs verbatim");
        // the default request (no page flag) sends the v4-r5 instruction
        var request = HybridExtraction.requestV4("tìm ở Huế", LocalDate.of(2027, 3, 10), null, List.of());
        assertThat(sha(((SystemMessage) request.messages().getFirst()).text())).isEqualTo(V4_R5_SHA);
        var paged = HybridExtraction.requestV4("tìm ở Huế", LocalDate.of(2027, 3, 10), null, List.of(), true);
        assertThat(sha(((SystemMessage) paged.messages().getFirst()).text())).isEqualTo(V4_R10_SHA);
    }

    @Test void anyShownResultPageSendsTheCardChoiceVariantAndNoCardReachesTheModel() throws Exception {
        assertThat(HybridExtraction.PROMPT_VARIANT_RULE_V4).isEqualTo("page-shown"); // v4-r11 iteration 2
        var agent = agent();
        // first turn of a conversation: no page ever shown
        agent.turnVietnameseWithContext("first", 0, "có chỗ nào view đẹp không bạn", new AtomicBoolean());
        assertThat(sha(lastInstruction("có chỗ nào view đẹp không bạn"))).isEqualTo(V4_R5_SHA);
        // a later turn that still never showed a page
        var none = f.store.findById("first").orElseThrow();
        assertThat(none.resultSet()).isNull();
        agent.turnVietnameseWithContext("first", none.revision(), "có chỗ nào gần biển không bạn", new AtomicBoolean());
        assertThat(sha(lastInstruction("có chỗ nào gần biển không bạn"))).isEqualTo(V4_R5_SHA);
        // a valid page of this session and revision
        long revision = searched(agent, "paged");
        agent.turnVietnameseWithContext("paged", revision, "có chỗ nào view đẹp hơn không bạn", new AtomicBoolean());
        assertThat(sha(lastInstruction("có chỗ nào view đẹp hơn không bạn"))).isEqualTo(V4_R10_SHA);
        // a page of an older criteria revision: the card variant, while card references stay refused
        long staleRevision = searched(agent, "stale");
        var state = f.store.findById("stale").orElseThrow();
        var results = state.resultSet();
        var stale = ResultSetReferences.restore("stale", state.criteria().revision() + 1, results.expiresAt(), results.entries());
        var staleState = new ConversationState(state.conversationId(), state.revision(), state.totalMessages(), state.recentMessages(),
                state.criteria(), state.evidence(), state.lastActivity(), state.expiresAt(), state.selection(), stale,
                state.confirmationEvents(), state.lastConfirmationAt(), state.pendingClarification(), state.personal(), state.itinerary());
        assertThat(stale.resolveOne(staleState, f.clock, 0)).isEmpty();
        assertThat(AgentOrchestrator.pageShown(staleState)).isTrue();
        assertThat(AgentOrchestrator.pageShown(none)).isFalse();
        assertThat(staleRevision).isPositive();
        // the same page once expired: still the card variant (the server still refuses the expired cards)
        long expiredRevision = searched(agent, "expired");
        f.clock.advance(java.time.Duration.ofSeconds(301));
        var expired = f.store.findById("expired").orElseThrow();
        assertThat(expired.resultSet().resolveOne(expired, f.clock, 0)).isEmpty();
        agent.turnVietnameseWithContext("expired", expiredRevision, "có chỗ nào yên tĩnh không bạn", new AtomicBoolean());
        assertThat(sha(lastInstruction("có chỗ nào yên tĩnh không bạn"))).isEqualTo(V4_R10_SHA);
        // nothing about the cards reaches the model
        assertThat(userMessages).hasSize(4).allSatisfy(m -> assertThat(m).doesNotContain("Synthetic A", "Synthetic B", "11111111-", "22222222-"));
        assertThat(calls).allSatisfy(c -> assertThat(c.getValue()).doesNotContain("Synthetic A", "Synthetic B"));
    }
}
