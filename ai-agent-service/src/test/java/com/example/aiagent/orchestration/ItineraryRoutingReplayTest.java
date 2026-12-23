package com.example.aiagent.orchestration;

import com.example.aiagent.itinerary.FakePlaces;
import com.example.aiagent.itinerary.ItineraryView;
import com.example.aiagent.itinerary.PlanRequest;
import com.example.aiagent.nlu.ItineraryRouting;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Replays the frozen hotel conversations with the itinerary function off and on: the hotel flow must not notice it. */
class ItineraryRoutingReplayTest {

    private static final Set<String> MESSAGE_FIELDS = Set.of("user", "userInput", "utterance", "input");
    private static final List<Path> DATASETS = List.of(Path.of("src/test/resources"), Path.of("../ai-agent-eval/src/main/resources/gemini"),
            Path.of("../ai-agent-eval/src/test/resources/phase7"), Path.of("../ai-agent-eval/src/test/resources/phase10"));

    private final OrchestrationTest base = new OrchestrationTest();
    private ItineraryFlow flow;

    @BeforeEach
    void start() throws Exception {
        base.start();
        flow = new ItineraryFlow((request, budget) -> {
            throw new AssertionError("a hotel message reached the planner");
        }, new FakePlaces(), new FakeTripCatalog(), base.clock, false, base.meters);
    }

    @AfterEach
    void close() throws Exception {
        base.close();
    }

    @Test
    void hotelConversationsAnswerTheSameWithTheFunctionOnAndOff() throws Exception {
        var off = agent(null);
        var on = agent(flow);
        var conversations = conversations();
        assertThat(conversations.stream().mapToInt(List::size).sum()).isGreaterThan(700);
        for (int i = 0; i < conversations.size(); i++) {
            long offRevision = 0;
            long onRevision = 0;
            for (String message : conversations.get(i)) {
                var expected = off.turnVietnameseWithContext("off" + i, offRevision, message, new AtomicBoolean());
                var actual = on.turnVietnameseWithContext("on" + i, onRevision, message, new AtomicBoolean());
                offRevision = expected.stateRevision();
                onRevision = actual.stateRevision();
                assertThat(actual.answer().category()).as(message).isEqualTo(expected.answer().category());
                assertThat(actual.answer().message()).as(message).isEqualTo(expected.answer().message());
                assertThat(onRevision).as(message).isEqualTo(offRevision);
                assertThat(base.store.findById("on" + i).map(s -> s.criteria().slots().keySet())).as(message).isEqualTo(base.store.findById("off" + i).map(s -> s.criteria().slots().keySet()));
            }
        }
    }

    @Test
    void hotelMessagesStayInTheHotelFlowAfterAHotelTurnWhileADraftIsOpen() throws Exception {
        var today = java.time.LocalDate.of(2027, 1, 10);
        var request = PlanRequest.of(new PlanRequest.Base(FakePlaces.LAT, FakePlaces.LNG, "Đà Lạt"), today, today);
        var draft = new ItineraryState(1, new ItineraryState.Draft("Đà Lạt", request, plan(request)), null);
        var state = base.store.create("synthetic-user");
        var withDraft = new ConversationState(state.conversationId(), 2, 4, List.of(), state.criteria(), List.of(), state.lastActivity(), state.expiresAt(),
                null, null, List.of(), null, null, null, draft);
        var taken = new ArrayList<String>();
        for (var conversation : conversations()) {
            for (String message : conversation) {
                assertThat(ItineraryRouting.requested(message)).as(message).isFalse();
                if (flow.handles(message, withDraft)) taken.add(message);
            }
        }
        assertThat(taken).isEmpty();
    }

    private static ItineraryView plan(PlanRequest request) {
        var places = Stream.of("Quảng trường Lâm Viên", "Vườn quốc gia Bidoup", "Chợ đêm Đà Lạt", "Ngôi nhà quái dị", "Hồ Xuân Hương")
                .map(name -> new ItineraryView.Unscheduled(UUID.randomUUID(), name, ItineraryView.Reason.NOT_ENOUGH_TIME)).toList();
        return new ItineraryView(request.base(), request.startDate().toString(), request.endDate().toString(), request.pace(), List.of(),
                new ItineraryView.Totals(0, 0, 0), places, List.of(), false);
    }

    private AgentOrchestrator agent(ItineraryFlow itinerary) {
        var agent = new AgentOrchestrator(OrchestrationTest.limits(), (request, control) -> {
            throw new AssertionError("no model in deterministic mode");
        }, base.registry, base.store, base.clock, base.meters, null, 4, false, false, itinerary);
        base.agents.add(agent);
        return agent;
    }

    private static List<List<String>> conversations() throws IOException {
        var all = new LinkedHashSet<List<String>>();
        for (Path root : DATASETS) {
            assertThat(root).isDirectory();
            try (var files = Files.walk(root)) {
                for (Path file : files.filter(f -> f.toString().matches(".*\\.json(\\.gz)?")).sorted().toList()) collect(read(file), all);
            }
        }
        return List.copyOf(all);
    }

    private static JsonNode read(Path file) throws IOException {
        try (InputStream raw = Files.newInputStream(file); InputStream in = file.toString().endsWith(".gz") ? new GZIPInputStream(raw) : raw) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static void collect(JsonNode node, Set<List<String>> all) {
        if (node.path("turns").isArray()) {
            var turns = new ArrayList<String>();
            node.path("turns").forEach(turn -> {
                if (turn.path("user").isTextual()) turns.add(turn.path("user").textValue());
            });
            if (!turns.isEmpty()) all.add(turns);
            return;
        }
        for (var fields = node.fields(); fields.hasNext(); ) {
            var field = fields.next();
            if (field.getValue().isTextual() && MESSAGE_FIELDS.contains(field.getKey())) all.add(List.of(field.getValue().textValue()));
        }
        for (JsonNode child : node) if (child.isContainerNode()) collect(child, all);
    }
}
