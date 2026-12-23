package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.itinerary.FakePlaces;
import com.example.aiagent.itinerary.PlanningPlaces;
import com.example.aiagent.itinerary.TripCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Itinerary turns through the public conversation API. */
@SpringBootTest(classes = AiAgentApplication.class, properties = {"jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.itinerary.chat.enabled=true"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import({PublicApiHarness.Fakes.class, AgentApiItineraryTest.Places.class})
@ExtendWith(OutputCaptureExtension.class)
class AgentApiItineraryTest {

    @TestConfiguration
    static class Places {
        @Bean
        @Primary
        PlanningPlaces fakePlaces() {
            return new FakePlaces().city();
        }

        @Bean
        @Primary
        TripCatalog fakeCatalog() {
            return new FakeTripCatalog();
        }
    }

    private static final String BASE = "/api/agent/conversations";

    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;

    @BeforeAll
    static void guard() {
        PublicAgentApiAcceptanceTest.loopbackOnly();
    }

    @AfterAll
    static void finish() {
        PublicAgentApiAcceptanceTest.restore();
    }

    @BeforeEach
    void isolate() {
        PublicApiHarness.reset();
        PublicApiHarness.CLOCK.advance(Duration.ofMinutes(31));
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token)).andReturn().getResponse();
    }

    private static JsonNode json(MockHttpServletResponse response) throws Exception {
        return PublicApiHarness.JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode send(String token, String id, long revision, String text) throws Exception {
        var response = call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content(PublicApiHarness.JSON.createObjectNode().put("message", text).put("expectedRevision", revision).toString()), token);
        assertThat(response.getStatus()).isEqualTo(200);
        return json(response);
    }

    @Test
    void returnsTheDraftToItsOwnerOnlyAndKeepsTheTokenOut(CapturedOutput output) throws Exception {
        String token = PublicApiHarness.token("VALID", "A");
        var created = json(call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}"), token));
        assertThat(created.has("itinerary")).isFalse();
        String id = created.path("conversationId").asText();

        var planned = send(token, id, 0, "Lên lịch trình 2 ngày ở Đà Lạt từ 10/1/2027");
        assertThat(planned.path("status").asText()).isEqualTo("ITINERARY");
        assertThat(planned.path("itinerary").path("plan").path("days")).hasSize(2);

        var reloaded = json(call(get(BASE + "/" + id), token));
        assertThat(reloaded.path("itinerary")).isEqualTo(planned.path("itinerary"));
        assertThat(reloaded.path("history")).hasSize(2);

        assertThat(call(get(BASE + "/" + id), PublicApiHarness.token("VALID", "B")).getStatus()).isEqualTo(404);

        var hotel = send(token, id, 1, "Tìm khách sạn ở Đà Nẵng");
        assertThat(hotel.path("itinerary")).as("a hotel turn keeps the draft").isEqualTo(planned.path("itinerary"));

        String stored = ConversationStateCodec.encode("a".repeat(64), store.findById(id).orElseThrow());
        assertThat(stored).doesNotContain(token);
        assertThat(output.getAll()).doesNotContain(token);
    }
}
