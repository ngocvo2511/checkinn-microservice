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
 * Phase 9C: a typed message's USER line is the sentence itself with phone numbers and e-mail addresses masked; a
 * button/UI turn ({@code /reads}, {@code /selections}) keeps its fixed label.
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
    @Autowired ConversationStore store;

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
        // Phase 9C: a typed turn is stored as the sentence the user typed (masked; nothing to mask here), not a label.
        assertThat(texts(history).get(0)).isEqualTo("Tôi muốn đặt phòng lượt một");
        assertThat(texts(history).get(2)).isEqualTo("Tìm khách sạn ở Đà Lạt lượt hai");
        assertThat(texts(history).get(1)).isEqualTo(first.json().path("message").asText());
        assertThat(texts(history).get(3)).isEqualTo(second.json().path("message").asText());
        assertThat(r.raw()).doesNotContain("Yêu cầu READ");
        for (var entry : history) assertThat(entry.size()).as("only role and text").isEqualTo(2);
    }

    @Test void moreThanFourTurnsKeepOnlyTheLastEightLines() throws Exception {
        String id = conversation("Đặt phòng lượt 1", "Đặt phòng lượt 2", "Đặt phòng lượt 3", "Đặt phòng lượt 4", "Đặt phòng lượt 5");
        var history = read("A", id).json().path("history");
        assertThat(history.size()).isEqualTo(ConversationCommitRules.MAX_RECENT_MESSAGES);
        assertThat(roles(history)).containsExactly("USER", "ASSISTANT", "USER", "ASSISTANT", "USER", "ASSISTANT", "USER", "ASSISTANT");
        var texts = texts(history);
        assertThat(List.of(texts.get(0), texts.get(2), texts.get(4), texts.get(6)))
                .containsExactly("Đặt phòng lượt 2", "Đặt phòng lượt 3", "Đặt phòng lượt 4", "Đặt phòng lượt 5");
    }

    @Test void aTypedSentenceComesBackMaskedAndTheRawNumberAndAddressAreNowhere(CapturedOutput output) throws Exception {
        String typed = "Tìm khách sạn Đà Lạt cho 2 người, gọi 0911111111 hoặc a@example.invalid";
        String id = create("A").json().path("conversationId").asText();
        var turn = send("A", id, 0, typed);
        assertThat(turn.raw()).as("/messages").doesNotContain("0911111111", "a@example.invalid");
        var r = read("A", id);
        assertThat(texts(r.json().path("history")).getFirst()).isEqualTo("Tìm khách sạn Đà Lạt cho 2 người, gọi [SĐT] hoặc [EMAIL]");
        assertThat(r.raw()).doesNotContain("0911111111", "a@example.invalid");
        // Masked before it enters the state: the stored state (and its Redis encoding) never holds the raw form.
        var state = store.findById(id).orElseThrow();
        assertThat(state.recentMessages().getFirst().text()).isEqualTo("Tìm khách sạn Đà Lạt cho 2 người, gọi [SĐT] hoặc [EMAIL]");
        assertThat(ConversationStateCodec.encode("0".repeat(64), state)).doesNotContain("0911111111", "a@example.invalid").contains("[SĐT]", "[EMAIL]");
        assertThat(state.toString()).doesNotContain("Đà Lạt", "[SĐT]");
        assertThat(output.getAll()).as("history text is never logged").doesNotContain("0911111111", "a@example.invalid", "gọi [SĐT]");
    }

    /** Phase 9C: a button/UI turn has no typed sentence, so its USER line stays the fixed intent label. */
    @Test void aButtonTurnKeepsItsLabelNextToTheTypedSentence() throws Exception {
        String id = create("A").json().path("conversationId").asText();
        var typed = send("A", id, 0, "Tìm khách sạn ở Đà Lạt từ 20/12/2026 đến 22/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.");
        var button = call(post(BASE + "/" + id + "/reads").contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + token("VALID", "A"))
                .content(JSON.createObjectNode().put("expectedRevision", typed.json().path("revision").asLong()).put("readType", "CANCELLATION_POLICY").toString()));
        assertThat(button.status()).as(button.raw()).isEqualTo(200);
        String card = null;
        for (var c : typed.json().path("results")) if (c.path("reference").isTextual()) { card = c.path("reference").asText(); break; }
        assertThat(card).as(typed.raw()).isNotNull();
        var selected = call(post(BASE + "/" + id + "/selections").contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + token("VALID", "A"))
                .content(JSON.createObjectNode().put("expectedRevision", button.json().path("revision").asLong()).put("reference", card).toString()));
        assertThat(selected.status()).as(selected.raw()).isEqualTo(200);
        var history = read("A", id).json().path("history");
        var users = new ArrayList<String>();
        for (var e : history) if (e.path("role").asText().equals("USER")) users.add(e.path("text").asText());
        assertThat(users.getFirst()).isEqualTo("Tìm khách sạn ở Đà Lạt từ 20/12/2026 đến 22/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.");
        assertThat(users.subList(1, users.size())).isNotEmpty().allSatisfy(t -> assertThat(t).startsWith("Yêu cầu READ: "));
    }

    /** A rejected turn (stale revision 409) commits nothing, so it leaves no line behind. */
    @Test void aRejectedTurnAddsNoLine() throws Exception {
        String id = create("A").json().path("conversationId").asText();
        send("A", id, 0, "Tìm khách sạn ở Đà Lạt lượt đầu");
        var stale = call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + token("VALID", "A"))
                .content(JSON.createObjectNode().put("message", "Câu mồ côi 0922222222").put("expectedRevision", 0).toString()));
        assertThat(stale.status()).as(stale.raw()).isEqualTo(409);
        var r = read("A", id);
        assertThat(r.json().path("history").size()).isEqualTo(2);
        assertThat(r.raw()).doesNotContain("mồ côi", "0922222222", "[SĐT]");
        assertThat(store.findById(id).orElseThrow().recentMessages()).noneMatch(m -> m.text().contains("mồ côi"));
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
