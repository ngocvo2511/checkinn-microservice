package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.config.AgentProperties;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** REV-16 disabled-feature regression: with ordinary defaults (Agent OFF) authentication still runs first. */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "jwt.secret=" + PublicApiHarness.SECRET)
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
class AgentApiSessionRevocationDisabledTest {
    @Autowired MockMvc mvc;
    @Autowired AgentProperties properties;
    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() { PublicApiHarness.reset(); }

    private String create(String token) throws Exception {
        var r = mvc.perform(post("/api/agent/conversations").contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        return r.getStatus() + " " + JSON.readTree(r.getContentAsString()).path("code").asText();
    }

    @Test void agentOffKeepsAuthenticationSemantics() throws Exception {
        assertThat(properties.enabled()).isFalse();
        String revoked = token("VALID", "A"); SESSIONS.revoke(revoked);
        assertThat(create(revoked)).isEqualTo("401 UNAUTHORIZED");
        assertThat(create(token("VALID", "A"))).isEqualTo("503 AGENT_DISABLED");
        String stale = token("VALID", "A"); SESSIONS.rotate(USERS.get("A"));
        assertThat(create(stale)).isEqualTo("401 UNAUTHORIZED");
        SESSIONS.existsFailure = new RedisConnectionFailureException("synthetic outage");
        assertThat(create(token("VALID", "B"))).isEqualTo("503 DEPENDENCY_UNAVAILABLE");
        assertThat(MODEL_CALLS).hasValue(0); assertThat(DISPATCHES).isEmpty();
    }
}
