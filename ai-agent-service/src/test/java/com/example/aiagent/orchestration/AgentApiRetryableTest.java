package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Phase 6A through the real Spring wiring and HTTP API (Agent ON, FAKE planner, loopback synthetic READ server; no Gateway,
 * no Redis, no Gemini): the error envelope carries a boolean {@code retryable} next to unchanged code/status/message/requestId,
 * and returned turns carry {@code retryable} without changing status/outcome/category.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
class AgentApiRetryableTest {
    static final String BASE = "/api/agent/conversations";
    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;
    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() { PublicApiHarness.reset(); }

    record Reply(int status, JsonNode json) {}
    Reply call(RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8)));
    }
    static String bearer(String t) { return "Bearer " + t; }
    String create(String t) throws Exception {
        var r = call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", bearer(t)));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.json().path("retryable").isBoolean()).isTrue();
        assertThat(r.json().path("retryable").booleanValue()).as("snapshot").isFalse();
        return r.json().path("conversationId").asText();
    }
    Reply message(String t, String id, long revision, String text) throws Exception {
        return call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.createObjectNode().put("message", text).put("expectedRevision", revision).toString()).header("Authorization", bearer(t)));
    }
    static void envelope(Reply r, int status, String code, boolean retryable) {
        assertThat(r.status()).as(r.json().toString()).isEqualTo(status);
        assertThat(r.json().path("code").asText()).isEqualTo(code);
        assertThat(r.json().path("status").asInt()).isEqualTo(status);
        assertThat(r.json().path("message").isTextual()).isTrue();
        assertThat(r.json().path("requestId").isTextual()).isTrue();
        assertThat(r.json().path("retryable").isBoolean()).as(r.json().toString()).isTrue();
        assertThat(r.json().path("retryable").booleanValue()).as(code).isEqualTo(retryable);
    }
    static void turn(Reply r, String status, String outcome, boolean retryable) {
        assertThat(r.status()).as(r.json().toString()).isEqualTo(200);
        assertThat(r.json().path("status").asText()).isEqualTo(status);
        assertThat(r.json().path("outcome").asText()).isEqualTo(outcome);
        assertThat(r.json().path("retryable").isBoolean()).isTrue();
        assertThat(r.json().path("retryable").booleanValue()).as(status + "/" + outcome + " " + r.json().path("errors")).isEqualTo(retryable);
    }

    @Test void errorEnvelopesCarryTheFixedRetryableFlag() throws Exception {
        String t = token("VALID", "A");
        envelope(call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}")), 401, "UNAUTHORIZED", false);
        envelope(call(get(BASE + "/abcdefghijklmnopqrstuv").header("Authorization", bearer(t))), 404, "NOT_FOUND", false);
        String id = create(t);
        envelope(call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"x\",\"expectedRevision\":0,\"extra\":1}").header("Authorization", bearer(t))), 400, "UNKNOWN_FIELD", false);
        envelope(message(t, id, 7, "Tìm khách sạn ở Đà Lạt."), 409, "STALE_REVISION", false);
        envelope(call(post(BASE + "/" + id + "/messages").contentType(MediaType.TEXT_PLAIN).content("x").header("Authorization", bearer(t))),
                415, "UNSUPPORTED_MEDIA_TYPE", false);
        // A held (non-message) lease: the message waits for the bounded hand-off, then 409 SESSION_BUSY, which is retryable.
        try (var lease = store.beginOwned(id, USERS.get("A"), 0)) {
            envelope(message(t, id, 0, "Tìm khách sạn ở Đà Lạt."), 409, "SESSION_BUSY", true);
        }
    }

    @Test void readUnavailableFromADependencyOutageIsRetryable() throws Exception {
        String t = token("VALID", "A"); String id = create(t);
        a01Mode = "D503";
        turn(message(t, id, 0, "Tìm khách sạn ở Đà Lạt."), "READ_UNAVAILABLE", "UNAVAILABLE", true);
    }

    @Test void readUnavailableFromATimeoutIsRetryable() throws Exception {
        String t = token("VALID", "A"); String id = create(t);
        toolDelayMillis = 2500;
        turn(message(t, id, 0, "Tìm khách sạn ở Huế."), "READ_UNAVAILABLE", "UNAVAILABLE", true);
    }

    @Test void readUnavailableFromAMalformedUpstreamIsNotRetryable() throws Exception {
        String t = token("VALID", "A"); String id = create(t);
        a01Mode = "MALFORMED";
        turn(message(t, id, 0, "Tìm khách sạn ở Đà Lạt."), "READ_UNAVAILABLE", "UNAVAILABLE", false);
    }

    @Test void clarificationAnswerAndSnapshotAreNotRetryable() throws Exception {
        String t = token("VALID", "A"); String id = create(t);
        var clarification = message(t, id, 0, "Tìm khách sạn");
        turn(clarification, "NLU_CLARIFICATION", "CLARIFICATION", false);
        long revision = clarification.json().path("revision").asLong();
        var answer = message(t, id, revision, "Tìm khách sạn ở Đà Lạt.");
        assertThat(answer.json().path("status").asText()).isEqualTo("GROUNDED");
        assertThat(answer.json().path("retryable").booleanValue()).isFalse();
        var snapshot = call(get(BASE + "/" + id).header("Authorization", bearer(t)));
        assertThat(snapshot.status()).isEqualTo(200);
        assertThat(snapshot.json().path("retryable").booleanValue()).isFalse();
    }
}
