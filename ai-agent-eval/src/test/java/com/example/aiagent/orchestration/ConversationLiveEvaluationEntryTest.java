package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.itinerary.FakePlaces;
import com.example.aiagent.model.HybridLiveGemini;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.CatalogCities;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Opt-in measurement of what a conversation still holds after the agent asked a question back: whole turns through the public
 * application with contract v4 and the switches of the Docker stack, on synthetic hotels.
 *
 * <p>System property {@code conversationLive.args}: {@code <dry|live> <conversations> <output> <ledger account> <max requests>}.
 * {@code dry} has no model, so every call fails and the turn falls back to DETERMINISTIC. A live run also needs
 * {@code CHECKINN_HYBRID_LIVE_TEST=1} and the {@code AGENT_GEMINI_*} guards. One JSON line per conversation and run; a line that is
 * already in the output is not asked again. A conversation with a failed call is repeated at most twice, and every attempt is kept.
 * The output belongs below {@code .local}.</p>
 */
class ConversationLiveEvaluationEntryTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final String OWNER = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final CatalogCities CITIES = new CatalogCities(List.of("Hà Nội", "Đà Lạt", "Huế", "Đà Nẵng", "Nha Trang", "Hồ Chí Minh"));
    private static final int DAILY_REQUESTS = 480;
    private static final int REPEATS = 2;
    private static final Duration GAP = Duration.ofSeconds(5);

    private boolean live;
    private Path ledger;
    private int left;
    private long nextStart;
    private int sessions;
    private volatile boolean quota;
    private volatile String broken;

    @Test
    void run() throws Exception {
        String args = System.getProperty("conversationLive.args");
        Assumptions.assumeTrue(args != null && !args.isBlank(), "conversationLive.args not set: not requested");
        String[] a = args.strip().split("\\s+");
        live = a[0].equals("live");
        Path output = Path.of(a[2]);
        ledger = Path.of(".local/hybrid-nlu-live-v1/quota-ledger-" + a[3] + ".log");
        left = Integer.parseInt(a[4]);
        if (live) {
            Assumptions.assumeTrue("1".equals(System.getenv("CHECKINN_HYBRID_LIVE_TEST")), "live flag absent: skipped, no network");
            Files.createDirectories(ledger.getParent());
        }
        Files.createDirectories(output.toAbsolutePath().getParent());
        var done = new ArrayList<String>();
        if (Files.exists(output)) for (String line : Files.readAllLines(output)) done.add(JSON.readTree(line).get("key").asText());
        JsonNode set = JSON.readTree(Path.of(a[1]).toFile());
        String stop = "COMPLETED";
        runs:
        for (int run = 1; run <= set.get("runs").asInt(); run++) for (JsonNode c : set.get("conversations")) {
            String key = c.get("id").asText() + "#" + run;
            if (done.contains(key)) continue;
            var attempts = JSON.createArrayNode();
            ObjectNode last;
            do {
                if (live && left < 4) { stop = "MAX_REQUESTS"; break; }
                last = conversation(c, Instant.parse(set.get("clock").asText()));
                attempts.add(last);
            } while (live && !quota && broken == null && last.get("modelFailed").asBoolean() && attempts.size() <= REPEATS);
            if (broken != null) throw new AssertionError("The tool is not set up: " + broken);
            if (quota) stop = "QUOTA";
            Path file = stop.equals("COMPLETED") ? output : output.resolveSibling(output.getFileName() + ".unfinished");
            var row = JSON.createObjectNode().put("key", key);
            row.set("attempts", attempts);
            if (!attempts.isEmpty()) Files.writeString(file, JSON.writeValueAsString(row) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (!stop.equals("COMPLETED")) break runs;
        }
        System.out.println("CONVERSATION_LIVE stop=" + stop + " left=" + left);
    }

    private ObjectNode conversation(JsonNode c, Instant at) throws Exception {
        var row = JSON.createObjectNode();
        var turns = row.putArray("turns");
        boolean failed = false;
        try (var f = new HybridLiveEvaluation.Fixture(at, Map.of(), true, true)) {
            var properties = HybridLiveEvaluation.liveProperties(MODEL, AgentProperties.Nlu.HYBRID);
            var calls = new ArrayNode[]{null};
            var itinerary = new ItineraryFlow((request, budget) -> { throw new AssertionError("a hotel message reached the planner"); },
                    new FakePlaces(), new FakeTripCatalog(), f.clock, true, f.meters);
            var agent = new AgentOrchestrator(properties, (request, control) -> call(request, control, calls[0]), f.registry, f.store, f.clock, f.meters, null, 4,
                    true, true, itinerary, true, true, () -> CITIES, null);
            f.agents.add(agent);
            var app = new PublicAgentApplication(properties, agent, f.store, f.clock);
            String id = app.create(OWNER).conversationId();
            long revision = 0;
            for (JsonNode said : c.get("turns")) {
                if (live) Thread.sleep(Duration.ofNanos(Math.max(0, nextStart - System.nanoTime())));
                calls[0] = JSON.createArrayNode();
                var view = app.message(OWNER, id, revision, said.asText());
                f.clock.advance(Duration.ofSeconds(20));
                revision = view.revision();
                var turn = turns.addObject().put("user", said.asText()).put("status", view.status()).put("message", view.message())
                        .put("pendingClarification", view.pendingClarification());
                var held = turn.putObject("held");
                f.store.findById(id).orElseThrow().criteria().slots().forEach((k, v) -> held.putObject(k).put("origin", v.origin().name()).set("value", v.value()));
                turn.set("requiredActions", JSON.valueToTree(view.requiredActions()));
                turn.set("missingCriteria", JSON.valueToTree(view.missingCriteria()));
                turn.put("cards", view.results().size());
                synchronized (this) {
                    turn.set("calls", calls[0].deepCopy());
                    if (!calls[0].isEmpty() && !calls[0].get(calls[0].size() - 1).has("raw")) failed = true;
                }
            }
            var path = row.putArray("path");
            f.meters.find("agent.nlu.hybrid").counters().forEach(m -> path.add(m.getId().getTag("outcome") + "=" + (int) m.count()));
        }
        return row.put("modelFailed", failed);
    }

    private ChatResponse call(ChatRequest request, LlmProviderAdapter.CallControl control, ArrayNode calls) {
        ObjectNode call;
        synchronized (this) { call = calls.addObject(); }
        if (!live) throw new ProviderException(ProviderException.Category.UNAVAILABLE);
        if (left <= 0) throw new IllegalStateException("The request limit of the run is used up");
        count();
        left--;
        nextStart = Math.max(nextStart, System.nanoTime()) + GAP.toNanos();
        long started = System.nanoTime();
        var gemini = open();
        try {
            var response = gemini.generate(request, control);
            synchronized (this) { call.put("raw", HybridLiveEvaluation.scrub(response.aiMessage().text(), gemini)); }
            return response;
        } catch (ProviderException failure) {
            boolean atOnce = System.nanoTime() - started < Duration.ofSeconds(3).toNanos();
            if (atOnce && (failure.category() == ProviderException.Category.CONFIGURATION || failure.category() == ProviderException.Category.BUDGET_EXCEEDED))
                broken = failure.category().name(); // nothing was sent
            var detail = gemini.lastFailure();
            synchronized (this) { call.put("failure", failure.category().name()).put("httpStatus", detail == null ? 0 : detail.httpStatus()); }
            if (detail != null && detail.quota()) quota = true;
            throw failure;
        } finally {
            synchronized (this) { call.put("millis", (System.nanoTime() - started) / 1_000_000); }
            gemini.close();
        }
    }

    /** One session for each request, so a request that timed out cannot disturb the next one. */
    private synchronized HybridLiveGemini.LiveModel open() {
        try {
            Path journals = Path.of(".local/hybrid-nlu-live-v1/journals/conversation-" + System.currentTimeMillis() + "-" + ++sessions).toAbsolutePath();
            Files.createDirectories(journals);
            return HybridLiveGemini.open(HybridLiveEvaluation.liveProperties(MODEL, AgentProperties.Nlu.HYBRID), HybridLiveGemini.properties(System::getenv),
                    new SimpleMeterRegistry(), journals, () -> System.getenv(HybridLiveGemini.KEY_VARIABLE));
        } catch (IOException unwritable) { throw new IllegalStateException("The journal cannot be written"); }
    }

    /** Written before the request leaves, in the format of the other ledgers. */
    private void count() {
        String day = MODEL + "|" + LocalDate.now(ZoneId.of("America/Los_Angeles")) + "|";
        try {
            if (Files.exists(ledger) && Files.readAllLines(ledger).stream().filter(l -> l.startsWith(day)).count() >= DAILY_REQUESTS)
                throw new IllegalStateException("The daily limit of this key is reached");
            Files.writeString(ledger, day + Instant.now() + "|conversation\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException unwritable) { throw new IllegalStateException("The ledger cannot be written"); }
    }
}
