package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.tools.PersonalBookings;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Phase 8 with {@code checkinn.agent.write.enabled} at its default (false): personal READ still works, but no booking card
 * offers CANCEL, CANCEL_PREVIEW and CANCEL_BOOKING are 403 WRITE_DISABLED and nothing reaches booking-service's preview
 * or DELETE; availability cards carry no booking link.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s", "spring.application.name=ai-agent-service-write-disabled-test"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import({PublicApiHarness.Fakes.class, AgentApiPersonalWriteDisabledTest.Bookings.class})
class AgentApiPersonalWriteDisabledTest {
    static final String BASE = "/api/agent/conversations";
    static final FakePersonalBookings FAKE = new FakePersonalBookings();
    static final String BOOKING = "0c0c0c0c-0000-4000-8000-000000000001";
    @TestConfiguration(proxyBeanMethods = false)
    static class Bookings { @Bean @Primary PersonalBookings syntheticPersonalBookings() { return FAKE; } }
    @Autowired MockMvc mvc;

    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() {
        PublicApiHarness.reset(); FAKE.reset();
        CLOCK.advance(ConversationCommitRules.MAX_TTL.plusMinutes(1));
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking(BOOKING, "Khách sạn tổng hợp", "PENDING", BigDecimal.ZERO, false, LocalDate.of(2026, 12, 25)),
                FakePersonalBookings.preview("CANCELLABLE_NO_CHARGE", null));
    }
    record Reply(int status, JsonNode json) {}
    Reply post(String path, String body) throws Exception {
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE + path)
                .contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + token("VALID", "A")).content(body)).andReturn().getResponse();
        return new Reply(response.getStatus(), JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8)));
    }

    @Test void writeCommandsAreRejectedAndCardsOfferNoCancel() throws Exception {
        String id = post("", "{}").json().path("conversationId").asText();
        var list = post("/" + id + "/reads", "{\"expectedRevision\":0,\"readType\":\"MY_BOOKINGS\"}");
        assertThat(list.status()).isEqualTo(200);
        var card = list.json().path("bookings").get(0);
        assertThat(card.path("actions").toString()).contains("DETAIL").doesNotContain("CANCEL");
        var preview = post("/" + id + "/reads", "{\"expectedRevision\":1,\"readType\":\"CANCEL_PREVIEW\",\"reference\":\"" + card.path("reference").asText() + "\"}");
        assertThat(preview.status()).isEqualTo(403);
        assertThat(preview.json().path("code").asText()).isEqualTo("WRITE_DISABLED");
        assertThat(preview.json().path("retryable").asBoolean()).isFalse();
        var confirm = post("/" + id + "/confirmations", "{\"expectedRevision\":1,\"confirmationType\":\"CANCEL_BOOKING\",\"confirmationId\":\"cf_" + "A".repeat(22) + "\"}");
        assertThat(confirm.status()).isEqualTo(403);
        assertThat(confirm.json().path("code").asText()).isEqualTo("WRITE_DISABLED");
        assertThat(FAKE.calls).containsExactly("LIST:" + USERS.get("A"));
    }
}
