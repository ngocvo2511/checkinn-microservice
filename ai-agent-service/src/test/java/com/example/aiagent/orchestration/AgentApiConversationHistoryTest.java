package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.*;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Phase 9B: {@code GET /api/agent/conversations/{id}} adds {@code history} (the stored, masked text of at most eight
 * lines, oldest first) through the real Spring Security filter chain (Agent ON, FAKE planner, in-memory store). Every
 * other response keeps its previous field set. Store parity (memory, Redis emulator, real Redis) is in the store contract.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
@ExtendWith(OutputCaptureExtension.class)
class AgentApiConversationHistoryTest {
    static final String BASE = "/api/agent/conversations";
    @Autowired MockMvc mvc;

    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void finish() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() { PublicApiHarness.reset(); CLOCK.advance(Duration.ofMinutes(31)); } // earlier cases' conversations expire

    record Reply(int status, JsonNode json, String raw) {}
    Reply call(RequestBuilder request) throws Exception {
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        String raw = response.getContentAsString(StandardCharsets.UTF_8);
        return new Reply(response.getStatus(), raw.isEmpty() ? null : JSON.readTree(raw), raw);
    }
    Reply create(String actor) throws Exception {
        var r = call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", "Bearer " + token("VALID", actor)));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r;
    }
    Reply send(String actor, String id, long revision, String text) throws Exception {
        var r = call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + token("VALID", actor))
                .content(JSON.createObjectNode().put("message", text).put("expectedRevision", revision).toString()));
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return r;
    }
    Reply read(String actor, String id) throws Exception {
        return call(get(BASE + "/" + id).header("Authorization", "Bearer " + token("VALID", actor)));
    }
    /** Sends the messages in order on one conversation; returns the conversation id. */
    String conversation(String... messages) throws Exception {
        String id = create("A").json().path("conversationId").asText();
        long revision = 0;
        for (String m : messages) revision = send("A", id, revision, m).json().path("revision").asLong();
        return id;
    }
    static List<String> roles(JsonNode history) { var out = new ArrayList<String>(); history.forEach(e -> out.add(e.path("role").asText())); return out; }
    static List<String> texts(JsonNode history) { var out = new ArrayList<String>(); history.forEach(e -> out.add(e.path("text").asText())); return out; }

    @Test void afterTwoTurnsTheOwnerGetsFourLinesInOrderWithRoles() throws Exception {
        String id = create("A").json().path("conversationId").asText();
        var first = send("A", id, 0, "Tôi muốn đặt phòng lượt một");
        var second = send("A", id, first.json().path("revision").asLong(), "Tìm khách sạn ở Đà Lạt lượt hai");
        var r = read("A", id);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("status").asText()).isEqualTo("SNAPSHOT");
        var history = r.json().path("history");
        assertThat(roles(history)).containsExactly("USER", "ASSISTANT", "USER", "ASSISTANT");
        // A user turn is stored as a bounded intent label, never the user's prose (unchanged since the READ skeleton).
        assertThat(texts(history).get(0)).startsWith("Yêu cầu READ: ");
        assertThat(texts(history).get(2)).startsWith("Yêu cầu READ: ");
        assertThat(texts(history).get(1)).isEqualTo(first.json().path("message").asText());
        assertThat(texts(history).get(3)).isEqualTo(second.json().path("message").asText());
        assertThat(r.raw()).doesNotContain("lượt một", "lượt hai");
        for (var entry : history) assertThat(entry.size()).as("only role and text").isEqualTo(2);
    }

    @Test void moreThanFourTurnsKeepOnlyTheLastEightLines() throws Exception {
        String id = conversation("Đặt phòng lượt 1", "Đặt phòng lượt 2", "Đặt phòng lượt 3", "Đặt phòng lượt 4", "Đặt phòng lượt 5");
        var history = read("A", id).json().path("history");
        assertThat(history.size()).isEqualTo(ConversationCommitRules.MAX_RECENT_MESSAGES);
        assertThat(roles(history)).containsExactly("USER", "ASSISTANT", "USER", "ASSISTANT", "USER", "ASSISTANT", "USER", "ASSISTANT");
    }

    @Test void phoneNumbersAndEmailAddressesComeBackMasked(CapturedOutput output) throws Exception {
        String id = conversation("Liên hệ 0912345678 hoặc khach.lich.su@example.invalid giúp tôi đặt phòng");
        var r = read("A", id);
        // Prose is not stored, so neither the number nor the address can come back, masked or not; stored text that does
        // contain one comes back masked (store contract: theGetHistoryIsTheSameMaskedBoundedListInEveryStore).
        assertThat(texts(r.json().path("history")).getFirst()).startsWith("Yêu cầu READ: ");
        assertThat(r.raw()).doesNotContain("0912345678", "khach.lich.su", "giúp tôi");
        assertThat(output.getAll()).as("history text is never logged").doesNotContain("0912345678", "khach.lich.su", "giúp tôi đặt phòng");
    }

    @Test void aNewConversationHasAnEmptyHistoryAndOtherResponsesHaveNoHistoryField() throws Exception {
        var created = create("A");
        assertThat(created.json().has("history")).as("CREATED keeps its field set").isFalse();
        String id = created.json().path("conversationId").asText();
        var fresh = read("A", id);
        assertThat(fresh.json().path("history").isArray()).isTrue();
        assertThat(fresh.json().path("history").size()).isZero();
        var turn = send("A", id, 0, "Tôi muốn đặt phòng");
        assertThat(turn.json().has("history")).as("/messages keeps its field set").isFalse();
        assertThat(read("A", id).json().path("history").size()).isEqualTo(2);
    }

    @Test void anotherUserGetsTheSame404WithoutAnyHistory() throws Exception {
        String id = conversation("Tin riêng của người A về đặt phòng");
        var foreign = read("B", id);
        var unknown = read("B", "AAAAAAAAAAAAAAAAAAAAAA");
        assertThat(foreign.status()).isEqualTo(404); assertThat(unknown.status()).isEqualTo(404);
        assertThat(foreign.raw()).doesNotContain("history", "Tin riêng");
        assertThat(foreign.json().path("code").asText()).isEqualTo(unknown.json().path("code").asText());
        assertThat(foreign.json().path("message").asText()).isEqualTo(unknown.json().path("message").asText());
    }

    @Test void anExpiredOrDeletedConversationIs404WithoutHistory() throws Exception {
        String expired = conversation("Tin sắp hết hạn về đặt phòng");
        CLOCK.advance(Duration.ofMinutes(30));
        var gone = read("A", expired);
        assertThat(gone.status()).isEqualTo(404); assertThat(gone.raw()).doesNotContain("history", "sắp hết hạn");
        String deleted = conversation("Tin sẽ bị xóa về đặt phòng");
        assertThat(call(delete(BASE + "/" + deleted).header("Authorization", "Bearer " + token("VALID", "A"))).status()).isEqualTo(204);
        var removed = read("A", deleted);
        assertThat(removed.status()).isEqualTo(404); assertThat(removed.raw()).doesNotContain("history", "sẽ bị xóa");
    }
}
