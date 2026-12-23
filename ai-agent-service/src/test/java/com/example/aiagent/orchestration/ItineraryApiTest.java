package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.itinerary.FakePlaces;
import com.example.aiagent.itinerary.PlanningPlaces;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The itinerary endpoints with the chat agent off. */
@SpringBootTest(classes = AiAgentApplication.class, properties = "jwt.secret=" + PublicApiHarness.SECRET)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import({PublicApiHarness.Fakes.class, ItineraryApiTest.Places.class})
class ItineraryApiTest {

    @TestConfiguration
    static class Places {
        @Bean
        @Primary
        PlanningPlaces fakePlaces() {
            return new FakePlaces();
        }
    }

    private static final String TRIP = "\"base\":{\"latitude\":11.94,\"longitude\":108.45,\"label\":\"Đà Lạt\"},\"startDate\":\"2027-01-10\",\"endDate\":\"2027-01-11\"";

    @Autowired MockMvc mvc;
    @Autowired AgentProperties properties;
    @Autowired PlanningPlaces places;

    @BeforeEach
    void reset() {
        var fake = (FakePlaces) places;
        fake.places.clear();
        fake.unavailable = false;
        fake.city();
    }

    private MockHttpServletResponse call(String path, String body, String token) throws Exception {
        var request = post("/api/agent/itineraries/" + path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) request.header("Authorization", "Bearer " + token);
        return mvc.perform(request).andReturn().getResponse();
    }

    private static JsonNode json(MockHttpServletResponse response) throws Exception {
        return PublicApiHarness.JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void plansAndRetimesWhileTheChatAgentIsOff() throws Exception {
        assertThat(properties.enabled()).isFalse();
        var planned = call("plan", "{" + TRIP + "}", PublicApiHarness.token("VALID", "A"));

        assertThat(planned.getStatus()).isEqualTo(200);
        assertThat(planned.getHeader("Cache-Control")).isEqualTo("no-store");
        var plan = json(planned);
        assertThat(plan.path("base").path("label").asText()).isEqualTo("Đà Lạt");
        assertThat(plan.path("days")).hasSize(2);
        var stop = plan.path("days").get(0).path("stops").get(0);
        assertThat(stop.path("start").asText()).matches("\\d\\d:\\d\\d");
        assertThat(stop.path("hoursSource").asText()).isEqualTo("RECORDED");

        var days = PublicApiHarness.JSON.createArrayNode();
        for (var day : plan.path("days")) {
            var stops = days.addObject().put("date", day.path("date").asText()).putArray("stops");
            for (var s : day.path("stops")) stops.addObject().put("placeId", s.path("placeId").asText()).put("kind", s.path("kind").asText());
        }
        var evaluated = call("evaluate", "{" + TRIP + ",\"days\":" + days + "}", PublicApiHarness.token("VALID", "A"));
        assertThat(evaluated.getStatus()).isEqualTo(200);
        assertThat(json(evaluated).path("days")).isEqualTo(plan.path("days"));
    }

    @Test
    void errorsUseTheAgentEnvelope() throws Exception {
        assertThat(call("plan", "{" + TRIP + "}", null).getStatus()).isEqualTo(401);
        String token = PublicApiHarness.token("VALID", "A");

        var tooLong = call("plan", "{" + TRIP.replace("2027-01-11", "2027-01-15") + "}", token);
        assertThat(tooLong.getStatus()).isEqualTo(400);
        assertThat(json(tooLong).path("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(json(tooLong).path("fields").has("endDate")).isTrue();

        assertThat(call("plan", "{\"x\":\"" + "y".repeat(20_000) + "\"}", token).getStatus()).isEqualTo(413);

        ((FakePlaces) places).unavailable = true;
        var down = call("plan", "{" + TRIP + "}", token);
        assertThat(down.getStatus()).isEqualTo(503);
        assertThat(json(down).path("code").asText()).isEqualTo("PLACES_UNAVAILABLE");
        assertThat(json(down).path("retryable").booleanValue()).isTrue();

        ((FakePlaces) places).unavailable = false;
        ((FakePlaces) places).places.clear();
        var empty = call("plan", "{" + TRIP + "}", token);
        assertThat(empty.getStatus()).isEqualTo(422);
        assertThat(json(empty).path("code").asText()).isEqualTo("NO_CANDIDATES");
        assertThat(json(empty).path("retryable").booleanValue()).isFalse();
    }
}
