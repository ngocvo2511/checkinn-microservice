package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.config.AgentProperties;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;

/** Ordinary runtime defaults (Agent OFF, FAKE, live OFF) with the public API present: disabled, still authenticated. */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "jwt.secret=" + PublicApiHarness.SECRET)
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
class PublicAgentApiDisabledTest {
    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;
    @Autowired AgentProperties properties;
    @LocalServerPort int port;
    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }

    @Test void frozenPublicApiCohortDisabledContext() throws Exception {
        assertThat(properties.enabled()).isFalse();
        assertThat(properties.provider()).isEqualTo(AgentProperties.Provider.FAKE);
        var out = PublicAgentApiAcceptanceTest.runCohort(new PublicApiScenarioRunner(mvc, port, store), "DISABLED");
        PublicAgentApiAcceptanceTest.record(out, "formal-observations-disabled-v1.json");
        assertThat(out.path("scenarios").size()).isGreaterThanOrEqualTo(2);
        PublicAgentApiAcceptanceTest.assertAllPass(out);
    }

    /** Phase 6A: AGENT_DISABLED keeps its 503 and code, and is not advertised as retryable (its own user-visible case). */
    @Test void disabledEnvelopeIsNotRetryable() throws Exception {
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/agent/conversations")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{}")
                .header("Authorization", "Bearer " + PublicApiHarness.token("VALID", "A"))).andReturn().getResponse();
        var body = PublicApiHarness.JSON.readTree(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(body.path("code").asText()).isEqualTo("AGENT_DISABLED");
        assertThat(body.path("retryable").isBoolean()).isTrue();
        assertThat(body.path("retryable").booleanValue()).isFalse();
    }
}
