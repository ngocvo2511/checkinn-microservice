package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Phase 5: AGENT conversation store = REDIS through the real Spring wiring and HTTP API, with the session store faked
 * (so authentication succeeds) and Boot's Redis client pointed at a closed loopback port. Every conversation operation
 * must fail closed as 503 DEPENDENCY_UNAVAILABLE: never 2xx, never 404, never a silent in-memory fallback.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.conversation-store=REDIS",
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.timeout=500ms", "spring.data.redis.connect-timeout=500ms"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
class AgentApiConversationStoreFailureTest {
    static final int PORT = freePort();
    static final String ID = "abcdefghijklmnopqrstuv";
    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;

    @DynamicPropertySource static void redis(DynamicPropertyRegistry registry) { registry.add("spring.data.redis.port", () -> PORT); }
    static int freePort() { try (var s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { return s.getLocalPort(); } catch (IOException e) { throw new IllegalStateException(e); } }
    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void finish() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() { PublicApiHarness.reset(); }

    void failsClosed(RequestBuilder request, String token) throws Exception {
        int models = MODEL_CALLS.get(), dispatches = DISPATCHES.size();
        var response = mvc.perform(request).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(503);
        assertThat(JSON.readTree(body).path("code").asText()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        assertThat(JSON.readTree(body).path("retryable").isBoolean()).as(body).isTrue();
        assertThat(JSON.readTree(body).path("retryable").booleanValue()).as("Phase 6A: store outage is retryable").isTrue();
        assertThat(body).doesNotContain(token, Integer.toString(PORT), "127.0.0.1", "edis", "Exception", "agent:conversation", USERS.get("A"));
        assertThat(MODEL_CALLS.get()).isEqualTo(models); assertThat(DISPATCHES.size()).isEqualTo(dispatches);
    }

    @Test void theRedisStoreIsSelectedAndEveryOperationFailsClosedWhenRedisIsDown() throws Exception {
        assertThat(store).isInstanceOf(RedisConversationStore.class);
        String t = token("VALID", "A");
        failsClosed(post("/api/agent/conversations").contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", "Bearer " + t), t);
        failsClosed(get("/api/agent/conversations/" + ID).header("Authorization", "Bearer " + t), t);
        failsClosed(post("/api/agent/conversations/" + ID + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"Tìm khách sạn ở Đà Lạt\",\"expectedRevision\":0}").header("Authorization", "Bearer " + t), t);
        failsClosed(post("/api/agent/conversations/" + ID + "/selections").contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedRevision\":0,\"reference\":\"ref_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}").header("Authorization", "Bearer " + t), t);
        // Phase 9: an owner delete never reports 204 (or 404) it could not verify.
        failsClosed(delete("/api/agent/conversations/" + ID).header("Authorization", "Bearer " + t), t);
    }
}
