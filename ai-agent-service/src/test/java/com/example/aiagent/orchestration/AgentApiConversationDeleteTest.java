package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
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
 * Phase 9 {@code DELETE /api/agent/conversations/{id}} through the real Spring Security filter chain (Agent ON, FAKE planner,
 * in-memory store, synthetic session store). Store parity with Redis is in the shared store contract.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
@ExtendWith(OutputCaptureExtension.class)
class AgentApiConversationDeleteTest {
    static final String BASE = "/api/agent/conversations";
    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;

    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void finish() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() { PublicApiHarness.reset(); CLOCK.advance(Duration.ofMinutes(31)); } // earlier cases' conversations expire

    MockHttpServletResponse call(RequestBuilder request) throws Exception { return mvc.perform(request).andReturn().getResponse(); }
    String create(String token) throws Exception {
        var response = call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", "Bearer " + token));
        assertThat(response.getStatus()).isEqualTo(201);
        return JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("conversationId").asText();
    }
    MockHttpServletResponse remove(String id, String token) throws Exception {
        var request = delete(BASE + "/" + id);
        return call(token == null ? request : request.header("Authorization", "Bearer " + token));
    }
    int read(String id, String token) throws Exception { return call(get(BASE + "/" + id).header("Authorization", "Bearer " + token)).getStatus(); }
    static String code(MockHttpServletResponse response) throws Exception {
        return JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("code").asText();
    }

    @Test void theOwnerDeletesWith204ThenTheConversationIsNotFound(CapturedOutput output) throws Exception {
        String a = token("VALID", "A"), id = create(a);
        var deleted = remove(id, a);
        assertThat(deleted.getStatus()).isEqualTo(204);
        assertThat(deleted.getContentAsByteArray()).isEmpty();
        assertThat(deleted.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(read(id, a)).isEqualTo(404);
        var again = remove(id, a); // safe repeat: 404, never 5xx
        assertThat(again.getStatus()).isEqualTo(404); assertThat(code(again)).isEqualTo("NOT_FOUND");
        assertThat(output.getAll()).contains("agent_conversation_deleted").doesNotContain(id, USERS.get("A"));
        assertThat(MODEL_CALLS.get()).isZero(); assertThat(DISPATCHES).isEmpty(); // nothing sent to any other service
    }

    @Test void deletingOneOfTenLetsTheOwnerCreateAnother() throws Exception {
        String a = token("VALID", "A");
        var ids = new ArrayList<String>();
        for (int i = 0; i < 10; i++) ids.add(create(a));
        var limited = call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", "Bearer " + a));
        assertThat(limited.getStatus()).isEqualTo(429); assertThat(code(limited)).isEqualTo("CONVERSATION_LIMIT");
        assertThat(remove(ids.get(3), a).getStatus()).isEqualTo(204);
        assertThat(create(a)).isNotBlank(); // the 11th
        for (int i = 0; i < 10; i++) if (i != 3) assertThat(read(ids.get(i), a)).isEqualTo(200);
    }

    @Test void anotherUserCannotDeleteAndCannotTellTheConversationExists() throws Exception {
        String a = token("VALID", "A"), b = token("VALID", "B"), id = create(a);
        var foreign = remove(id, b);
        var unknown = remove("AAAAAAAAAAAAAAAAAAAAAA", b);
        assertThat(foreign.getStatus()).isEqualTo(404); assertThat(unknown.getStatus()).isEqualTo(404);
        assertThat(code(foreign)).isEqualTo(code(unknown));
        assertThat(JSON.readTree(foreign.getContentAsString(StandardCharsets.UTF_8)).path("message").asText())
                .isEqualTo(JSON.readTree(unknown.getContentAsString(StandardCharsets.UTF_8)).path("message").asText());
        assertThat(read(id, a)).isEqualTo(200);
        assertThat(remove("not-a-valid-id", a).getStatus()).isEqualTo(404);
    }

    @Test void aTurnInFlightIs409AndTheConversationStays() throws Exception {
        String a = token("VALID", "A"), id = create(a);
        try (var lease = store.beginOwned(id, USERS.get("A"), 0)) {
            var busy = remove(id, a);
            assertThat(busy.getStatus()).isEqualTo(409); assertThat(code(busy)).isEqualTo("SESSION_BUSY");
            lease.commit(ConversationStoreContract.next(lease.state(), "kept"));
        }
        assertThat(read(id, a)).isEqualTo(200);
        assertThat(remove(id, a).getStatus()).isEqualTo(204);
    }

    @Test void anExpiredConversationIs404() throws Exception {
        String a = token("VALID", "A"), id = create(a);
        CLOCK.advance(Duration.ofMinutes(30));
        assertThat(remove(id, a).getStatus()).isEqualTo(404);
    }

    @Test void authenticationIsRequiredAsForEveryRoute() throws Exception {
        String a = token("VALID", "A"), id = create(a);
        assertThat(remove(id, null).getStatus()).isEqualTo(401);
        assertThat(remove(id, token("BAD_SIGNATURE", "A")).getStatus()).isEqualTo(401);
        assertThat(remove(id, token("UNKNOWN_ROLE", "A")).getStatus()).isEqualTo(403);
        assertThat(read(id, a)).isEqualTo(200);
    }
}
