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
 * Phase 10 contract C1: the UI buttons never send comparison or date-shift text (the frontend offers "Chọn khách sạn",
 * the typed READ buttons, the occupancy/date confirmations and two starter searches), so retiring R026-R030, R124 and R127
 * leaves them unchanged. Checked here through the real Spring wiring with NLU HYBRID and a FAKE planner that fails on any
 * model call: a starter search (regex fast path), the select button and the typed READ buttons answer with no model call.
 * Own Spring context (distinct property set).
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.nlu=HYBRID", "checkinn.agent.tool-timeout=2s", "spring.application.name=ai-agent-service-buttons-c1-test"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
class AgentApiButtonsHybridC1Test {
    static final String BASE = "/api/agent/conversations";
    @Autowired MockMvc mvc;
    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() { PublicApiHarness.reset(); }

    record Reply(int status, JsonNode json) {}
    Reply call(RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8)));
    }
    static String bearer() { return "Bearer " + token("VALID", "A"); }
    static long rev(Reply r) { return r.json().path("revision").asLong(); }
    static void ok(Reply r, String status) {
        assertThat(r.status()).as(r.json().toString()).isEqualTo(200);
        assertThat(r.json().path("status").asText()).as(r.json().toString()).isEqualTo(status);
    }

    @Test void starterSearchSelectButtonAndReadButtonsCallNoModelUnderHybrid() throws Exception {
        var created = call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", bearer()));
        assertThat(created.status()).isEqualTo(201);
        String id = created.json().path("conversationId").asText();
        var search = call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer())
                .content(JSON.createObjectNode().put("message", "Tìm khách sạn ở Đà Lạt").put("expectedRevision", 0).toString()));
        ok(search, "GROUNDED");
        String reference = null;
        for (var card : search.json().path("results"))
            if (card.path("source").asText().equals("SEARCH_RESULT") && card.path("reference").isTextual()) { reference = card.path("reference").asText(); break; }
        assertThat(reference).as(search.json().toString()).isNotNull();
        var selected = call(post(BASE + "/" + id + "/selections").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer())
                .content(JSON.createObjectNode().put("expectedRevision", rev(search)).put("reference", reference).toString()));
        assertThat(selected.json().path("selection").path("type").asText()).as(selected.json().toString()).isEqualTo("HOTEL");
        long revision = rev(selected);
        for (String type : new String[]{"ROOMS", "REVIEWS", "HOTEL_DETAIL"}) {
            var read = call(post(BASE + "/" + id + "/reads").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer())
                    .content(JSON.createObjectNode().put("expectedRevision", revision).put("readType", type).toString()));
            ok(read, "GROUNDED");
            revision = rev(read);
        }
        assertThat(MODEL_CALLS.get()).isZero();
    }
}
