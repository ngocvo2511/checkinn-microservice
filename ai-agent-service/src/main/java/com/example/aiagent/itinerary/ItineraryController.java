package com.example.aiagent.itinerary;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** Signed-in users only (see the {@code /api/agent/**} security chain); independent of whether the chat agent is enabled. */
@RestController
@RequestMapping(path = "/api/agent/itineraries", produces = MediaType.APPLICATION_JSON_VALUE)
class ItineraryController {

    private static final Duration BUDGET = Duration.ofSeconds(15);

    private final ItineraryService service;

    ItineraryController(ItineraryService service) {
        this.service = service;
    }

    @PostMapping(path = "/plan", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ItineraryView> plan(@RequestBody byte[] body) {
        return respond(service.plan(PlanRequest.parse(body), BUDGET));
    }

    @PostMapping(path = "/evaluate", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ItineraryView> evaluate(@RequestBody byte[] body) {
        return respond(service.evaluate(PlanRequest.parseEvaluation(body)));
    }

    private static ResponseEntity<ItineraryView> respond(ItineraryView view) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(view);
    }
}
