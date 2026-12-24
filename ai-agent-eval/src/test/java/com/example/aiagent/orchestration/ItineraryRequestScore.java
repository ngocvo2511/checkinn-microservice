package com.example.aiagent.orchestration;

import com.example.aiagent.itinerary.FakePlaces;
import com.example.aiagent.itinerary.ItineraryView;
import com.example.aiagent.itinerary.PlanRequest;
import com.example.aiagent.nlu.ItineraryExtraction;
import com.example.aiagent.nlu.ItineraryReader;
import com.example.aiagent.nlu.ItineraryReading;
import com.example.aiagent.nlu.ItineraryRouting;
import com.example.aiagent.nlu.VietnameseParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Scores the understanding of labelled itinerary requests: the route of the production flow, whether a plan can be made or a
 * question is needed, and every extracted field. Places and plans are not part of the score.
 */
final class ItineraryRequestScore {

    static final Path DATASETS = Path.of("src/test/resources/itinerary");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> REQUEST_FIELDS = List.of("destination", "start", "days", "pace", "interests", "include", "exclude", "meals");
    private static final List<String> ADJUST_FIELDS = List.of("days", "dayChange", "pace", "interests", "dislikes", "include", "exclude", "meals");

    /** @param expected null for a message that belongs to the hotel flow */
    record Case(String id, String context, String message, String route, String action, JsonNode expected) {
    }

    record Observation(String route, String action, Map<String, Object> fields, long millis, boolean modelCalled, boolean modelFailed) {
    }

    record Row(Case request, Observation observed, List<String> wrong) {
    }

    private ItineraryRequestScore() {
    }

    static LocalDate today(Path dataset) throws IOException {
        return LocalDate.parse(JSON.readTree(Files.readString(dataset)).path("today").textValue());
    }

    static List<Case> read(Path dataset) throws IOException {
        var cases = new ArrayList<Case>();
        for (JsonNode n : JSON.readTree(Files.readString(dataset)).path("cases")) {
            cases.add(new Case(n.path("id").textValue(), n.path("context").textValue(), n.path("message").textValue(), n.path("route").textValue(),
                    n.path("action").textValue(), n.path("expected").isObject() ? n.path("expected") : null));
        }
        return cases;
    }

    /** @param model null to measure the rules alone; a runtime exception counts as a failed call and leaves the rules' reading */
    static Observation observe(Case request, LocalDate today, Function<ChatRequest, String> model) {
        long started = System.nanoTime();
        boolean draft = request.context().equals("DRAFT");
        boolean routed = routed(request.message(), draft, today);
        var reading = ItineraryReader.read(request.message(), today);
        boolean called = model != null && routed && ItineraryRouting.requested(request.message()) && !reading.complete();
        boolean failed = false;
        if (called) {
            try {
                reading = ItineraryExtraction.complete(reading, model.apply(ItineraryExtraction.request(request.message(), today)), request.message(), today);
            } catch (RuntimeException unusable) {
                failed = true;
            }
        }
        var fields = fields(reading);
        String action = !routed ? "HOTEL" : draft ? "ADJUST" : fields.get("destination") != null && fields.get("start") != null && fields.get("days") != null ? "PLAN" : "ASK";
        return new Observation(routed ? "ITINERARY" : "HOTEL", action, fields, (System.nanoTime() - started) / 1_000_000, called, failed);
    }

    private static boolean routed(String message, boolean draft, LocalDate today) {
        var clock = Clock.fixed(Instant.parse(today + "T03:00:00Z"), java.time.ZoneOffset.UTC);
        var store = new InMemoryConversationStore(clock);
        var state = store.create("synthetic-user");
        if (draft) {
            var request = PlanRequest.of(new PlanRequest.Base(FakePlaces.LAT, FakePlaces.LNG, "Đà Lạt"), today, today);
            var plan = new ItineraryView(request.base(), request.startDate().toString(), request.endDate().toString(), request.pace(), List.of(),
                    new ItineraryView.Totals(0, 0, 0), List.of(), List.of(), false);
            state = new ConversationState(state.conversationId(), state.revision(), 0, List.of(), state.criteria(), List.of(), state.lastActivity(), state.expiresAt(), null, null,
                    List.of(), null, null, null, new ItineraryState(state.revision(), new ItineraryState.Draft("Đà Lạt", request, plan), null));
        }
        try (var flow = new ItineraryFlow(null, null, null, clock, false, new SimpleMeterRegistry())) {
            return flow.handles(message, state);
        }
    }

    private static Map<String, Object> fields(ItineraryReading r) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("destination", r.destinations().size() == 1 ? ItineraryReader.plainCity(ItineraryReader.canonicalCity(r.destinations().getFirst())) : null);
        fields.put("start", r.start() == null ? null : r.start().toString());
        fields.put("days", r.days() != null ? r.days() : r.end() != null ? Integer.valueOf((int) ChronoUnit.DAYS.between(r.start(), r.end()) + 1) : null);
        fields.put("dayChange", r.dayChange());
        fields.put("pace", r.pace() == null ? null : r.pace().name());
        fields.put("interests", names(r.interests().stream().map(Enum::name).toList()));
        fields.put("dislikes", names(r.dislikes().stream().map(Enum::name).toList()));
        fields.put("include", names(r.include()));
        fields.put("exclude", names(r.exclude()));
        fields.put("meals", r.meals());
        return fields;
    }

    private static TreeSet<String> names(Collection<String> names) {
        var plain = new TreeSet<String>();
        names.forEach(name -> plain.add(VietnameseParser.normalize(name).strip()));
        return plain;
    }

    private static Object expected(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isArray()) {
            var list = new ArrayList<String>();
            value.forEach(v -> list.add(v.textValue()));
            return names(list);
        }
        if (value.isInt()) return value.intValue();
        if (value.isBoolean()) return value.booleanValue();
        if (!value.isTextual()) return null;
        return field.equals("destination") ? ItineraryReader.plainCity(value.textValue()) : value.textValue();
    }

    static List<String> scored(Case request) {
        return request.expected() == null ? List.of() : request.context().equals("DRAFT") ? ADJUST_FIELDS : REQUEST_FIELDS;
    }

    static Row score(Case request, Observation observed) {
        var wrong = new ArrayList<String>();
        if (!request.route().equals(observed.route())) wrong.add("route");
        if (!request.action().equals(observed.action())) wrong.add("action");
        for (String field : scored(request)) {
            if (!java.util.Objects.equals(expected(request.expected(), field), observed.fields().get(field))) wrong.add(field);
        }
        return new Row(request, observed, wrong);
    }

    static ObjectNode summary(List<Row> rows) {
        var out = JSON.createObjectNode().put("cases", rows.size());
        ratio(out, "route", rows, "route");
        out.put("hotelMessagesTaken", rows.stream().filter(r -> r.request().route().equals("HOTEL") && r.observed().route().equals("ITINERARY")).count());
        ratio(out, "action", rows, "action");
        var fields = out.putObject("fields");
        for (String field : List.of("destination", "start", "days", "dayChange", "pace", "interests", "dislikes", "include", "exclude", "meals")) {
            ratio(fields, field, rows.stream().filter(r -> scored(r.request()).contains(field)).toList(), field);
        }
        var itinerary = rows.stream().filter(r -> r.request().expected() != null).toList();
        out.put("everythingRight", itinerary.stream().filter(r -> r.wrong().isEmpty()).count() + "/" + itinerary.size());
        var called = rows.stream().map(Row::observed).filter(Observation::modelCalled).toList();
        out.put("modelCalls", called.size()).put("failedCalls", called.stream().filter(Observation::modelFailed).count());
        percentiles(out, "turn", rows.stream().map(r -> r.observed().millis()).sorted().toList());
        percentiles(out, "modelTurn", called.stream().map(Observation::millis).sorted().toList());
        var errors = out.putArray("errors");
        rows.stream().filter(r -> !r.wrong().isEmpty()).forEach(r -> {
            var error = errors.addObject().put("id", r.request().id()).put("message", r.request().message());
            for (String name : r.wrong()) error.put(name, switch (name) {
                case "route" -> r.observed().route();
                case "action" -> r.observed().action();
                default -> String.valueOf(r.observed().fields().get(name));
            });
        });
        return out;
    }

    private static void ratio(ObjectNode out, String name, List<Row> rows, String field) {
        out.put(name, rows.stream().filter(r -> !r.wrong().contains(field)).count() + "/" + rows.size());
    }

    /** Nearest-rank percentiles; absent when nothing was measured. */
    private static void percentiles(ObjectNode out, String name, List<Long> sorted) {
        if (sorted.isEmpty()) return;
        out.put(name + "P50Millis", sorted.get((int) Math.ceil(sorted.size() * 0.5) - 1)).put(name + "P95Millis", sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1));
    }
}
