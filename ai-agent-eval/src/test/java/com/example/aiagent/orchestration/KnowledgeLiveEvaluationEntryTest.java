package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.knowledge.KnowledgeSource;
import com.example.aiagent.knowledge.Passage;
import com.example.aiagent.knowledge.PassageAnswer;
import com.example.aiagent.model.HybridLiveGemini;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.CatalogCities;
import com.example.aiagent.nlu.PiiRedactor;
import com.example.aiagent.nlu.VietnameseSecurityPreflight;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.data.message.UserMessage;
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
import java.util.TreeMap;

/**
 * Opt-in measurement of the answers from help articles and hotel content, with the request, checks and orchestration of the
 * application. The passages come from a file written by {@code PassageRetrievalEvaluationTest} with the real embedding model.
 *
 * <p>System property {@code knowledgeLive.args}: {@code <dry|live> <questions> <passages> <output> <ledger account> <max requests>}.
 * Every question is a whole turn from the typed sentence. A question may hold {@code hotel}: its hotel is selected first, or
 * {@code results}: a search was shown first; {@code waitSeconds} moves the clock of the service before the question. The sentences of a search and the refused ones are repeated with the switch off, with the
 * extraction answers just recorded and no request. A live run also needs
 * {@code CHECKINN_HYBRID_LIVE_TEST=1} and the {@code AGENT_GEMINI_*} guards. One JSON line per question; a question that is already in
 * the output is not asked again. A question is repeated, at most twice, only when Gemini gave no answer to a
 * step of the turn and the guest got no answer from content. The output belongs below {@code .local}.</p>
 */
class KnowledgeLiveEvaluationEntryTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final String OWNER = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String SEARCH = "Tìm khách sạn ở Huế giá tối đa 3,6 triệu/đêm";
    private static final int DAILY_REQUESTS = 480;
    private static final int REPEATS = 2;
    private static final Duration GAP = Duration.ofSeconds(5);

    private boolean live;
    private Path ledger;
    private int left;
    private long nextStart;
    private static int sessions;
    private volatile boolean quota;
    private volatile String broken;
    /** The question of this turn is about a selected hotel; used by dry runs only. */
    private boolean stay;

    @Test
    void run() throws Exception {
        String args = System.getProperty("knowledgeLive.args");
        Assumptions.assumeTrue(args != null && !args.isBlank(), "knowledgeLive.args not set: not requested");
        String[] a = args.strip().split("\\s+");
        live = a[0].equals("live");
        Path output = Path.of(a[3]);
        ledger = Path.of(".local/hybrid-nlu-live-v1/quota-ledger-" + a[4] + ".log");
        left = Integer.parseInt(a[5]);
        if (live) {
            Assumptions.assumeTrue("1".equals(System.getenv("CHECKINN_HYBRID_LIVE_TEST")), "live flag absent: skipped, no network");
            Files.createDirectories(ledger.getParent());
        }
        Map<String, JsonNode> found = new TreeMap<>();
        for (JsonNode row : JSON.readTree(Path.of(a[2]).toFile())) found.put(row.get("id").asText(), row);
        var done = new ArrayList<String>();
        if (Files.exists(output)) for (String line : Files.readAllLines(output)) done.add(JSON.readTree(line).get("id").asText());
        String stop = "COMPLETED";
        for (JsonNode q : JSON.readTree(Path.of(a[1]).toFile()).get("questions")) {
            if (done.contains(q.get("id").asText())) continue;
            var attempts = JSON.createArrayNode();
            ObjectNode last;
            do {
                if (live && left < 4) { stop = "MAX_REQUESTS"; break; }
                pause();
                last = wholeTurn(q, found.get(q.get("id").asText()));
                attempts.add(last);
            } while (!quota && broken == null && last.get("noAnswer").asBoolean() && attempts.size() <= REPEATS);
            if (broken != null) throw new AssertionError("The tool is not set up: " + broken);
            if (quota) stop = "QUOTA";
            if (!stop.equals("COMPLETED")) {
                // The unfinished question is asked from the start with the next key; what was sent stays on record.
                if (!attempts.isEmpty()) append(output.resolveSibling(output.getFileName() + ".unfinished"), q, attempts);
                break;
            }
            append(output, q, attempts);
        }
        System.out.println("KNOWLEDGE_LIVE stop=" + stop + " left=" + left);
    }

    /**
     * One session for each request: a request that timed out cannot disturb the next one, and the two requests of a turn follow each
     * other without the wait that a shared session puts between them and that the service does not have.
     */
    private static synchronized HybridLiveGemini.LiveModel open() {
        try {
            Path journals = Path.of(".local/hybrid-nlu-live-v1/journals/knowledge-" + System.currentTimeMillis() + "-" + ++sessions).toAbsolutePath();
            Files.createDirectories(journals);
            return HybridLiveGemini.open(HybridLiveEvaluation.liveProperties(MODEL, AgentProperties.Nlu.HYBRID), HybridLiveGemini.properties(System::getenv),
                    new SimpleMeterRegistry(), journals, () -> System.getenv(HybridLiveGemini.KEY_VARIABLE));
        } catch (IOException unwritable) { throw new IllegalStateException("The journal cannot be written"); }
    }

    private static void append(Path file, JsonNode question, ArrayNode attempts) throws IOException {
        var row = JSON.createObjectNode().put("id", question.get("id").asText()).put("group", question.get("group").asText()).put("text", question.get("text").asText());
        row.set("attempts", attempts);
        Files.writeString(file, JSON.writeValueAsString(row) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** At most twelve requests a minute on average, and never a wait inside a turn. */
    private void pause() throws InterruptedException {
        if (live) Thread.sleep(Duration.ofNanos(Math.max(0, nextStart - System.nanoTime())));
    }

    private static List<Passage> passages(JsonNode list) {
        var found = new ArrayList<Passage>();
        for (JsonNode p : list) {
            boolean help = p.get("type").asText().equals("HELP");
            found.add(new Passage((help ? "help:" : "") + p.get("id").asText(), Passage.Type.valueOf(p.get("type").asText()),
                    help ? p.get("title").asText() : null, p.get("text").asText(), Math.clamp(p.get("score").asDouble(), 0, 1)));
        }
        return List.copyOf(found);
    }

    private ObjectNode wholeTurn(JsonNode q, JsonNode found) throws Exception {
        var row = turn(q, found, null);
        if (VietnameseSecurityPreflight.refused(q.get("text").asText()) || q.get("group").asText().equals("SEARCH")) row.set("switchedOff", turn(q, found, row.get("calls")));
        return row;
    }

    /** {@code recorded}: null for a turn with the switch on; the calls of that turn for the same turn with the switch off. */
    private ObjectNode turn(JsonNode q, JsonNode found, JsonNode recorded) throws Exception {
        var row = JSON.createObjectNode();
        String text = q.get("text").asText();
        stay = q.hasNonNull("hotel");
        var calls = JSON.createArrayNode();
        var read = java.util.Collections.synchronizedList(new ArrayList<String>());
        KnowledgeSource source = new KnowledgeSource() {
            @Override public List<Passage> help(String question, Duration timeout) { return read("help", question); }
            @Override public List<Passage> hotel(String hotel, String room, String question, Duration timeout) { return read("passages", question); }
            private List<Passage> read(String kind, String question) {
                if (!question.equals(PiiRedactor.redact(text).strip())) throw new AssertionError("Another question");
                read.add(kind);
                return passages(found.get(kind));
            }
        };
        try (var f = new HybridLiveEvaluation.Fixture(Instant.parse("2026-12-28T03:00:00Z"), Map.of(), true, true)) {
            var properties = HybridLiveEvaluation.liveProperties(MODEL, AgentProperties.Nlu.HYBRID);
            var agent = new AgentOrchestrator(properties, (request, control) -> recorded == null ? call(request, control, calls) : replay(recorded, calls), f.registry, f.store, f.clock, f.meters, null, 4,
                    true, true, null, true, true, () -> CatalogCities.NONE, recorded == null ? source : null);
            f.agents.add(agent);
            var app = new PublicAgentApplication(properties, agent, f.store, f.clock);
            String id = app.create(OWNER).conversationId();
            long revision = 0;
            PublicAgentView.Conversation view = null;
            if (q.hasNonNull("hotel") || q.path("results").asBoolean()) {
                view = app.message(OWNER, id, revision, SEARCH);
                f.clock.advance(Duration.ofSeconds(1));
                revision = view.revision();
            }
            if (q.hasNonNull("hotel")) {
                view = app.select(OWNER, id, view.revision(), HybridLiveEvaluation.cardReference(view, 1));
                f.clock.advance(Duration.ofSeconds(1));
                revision = view.revision();
                if (!calls.isEmpty() || view.selection() == null) throw new AssertionError("The selection must need no model");
            }
            int wait = q.path("waitSeconds").asInt(0); // the guest types the question this long after the selection or the list
            f.clock.advance(Duration.ofSeconds(wait));
            row.put("waitSeconds", wait);
            view = app.message(OWNER, id, revision, text);
            row.put("status", view.status()).put("message", view.message()).put("selected", view.selection() != null).put("retryable", view.retryable());
            row.set("sources", JSON.valueToTree(view.sources()));
            row.set("cards", JSON.valueToTree(view.results().stream().map(PublicAgentView.Card::type).toList()));
            row.set("requiredActions", JSON.valueToTree(view.requiredActions()));
            row.set("suggestedReads", JSON.valueToTree(view.suggestedReads()));
            var path = row.putArray("path");
            f.meters.find("agent.nlu.hybrid").counters().forEach(c -> path.add("NLU_" + c.getId().getTag("outcome")));
            f.meters.find("agent.knowledge").counters().forEach(c -> path.add(c.getId().getTag("topic") + "_" + c.getId().getTag("outcome")));
        }
        row.set("passagesRead", JSON.valueToTree(read));
        boolean silent = false;
        synchronized (this) {
            row.set("calls", calls.deepCopy()); // a call cut by the timeout of the turn may still be running
            for (String purpose : List.of("EXTRACTION", "CHOICE", "ANSWER")) {
                JsonNode last = null;
                for (JsonNode call : calls) if (call.get("purpose").asText().equals(purpose)) last = call;
                if (last != null && !last.has("raw")) silent = true;
            }
        }
        boolean answered = false;
        for (JsonNode step : row.get("path")) answered |= step.asText().endsWith("_ANSWERED");
        return row.put("noAnswer", silent && !answered);
    }

    private ChatResponse replay(JsonNode recorded, ArrayNode calls) {
        // A call that got 503 and was repeated counts once: only its answer is replayed.
        var kept = new ArrayList<JsonNode>();
        for (JsonNode c : recorded) {
            if (!kept.isEmpty() && !kept.getLast().has("raw") && kept.getLast().path("httpStatus").asInt() == 503
                    && kept.getLast().get("purpose").equals(c.get("purpose"))) kept.removeLast();
            kept.add(c);
        }
        var call = calls.size() < kept.size() ? kept.get(calls.size()) : null;
        calls.addObject().put("purpose", "REPLAYED");
        if (call != null && call.has("raw") && !call.get("purpose").asText().equals("ANSWER")) return OrchestrationTest.text(call.get("raw").asText());
        throw new ProviderException(ProviderException.Category.UNAVAILABLE);
    }

    private ChatResponse call(ChatRequest request, LlmProviderAdapter.CallControl control, ArrayNode calls) {
        String schema = request.responseFormat().jsonSchema().name();
        boolean answering = PassageAnswer.SCHEMA_NAME.equals(schema);
        ObjectNode call;
        synchronized (this) { call = calls.addObject().put("purpose", answering ? "ANSWER" : schema.contains("choice") ? "CHOICE" : "EXTRACTION"); }
        call.put("sent", ((UserMessage) request.messages().getLast()).singleText());
        if (!live) {
            String raw = answering ? "{\"status\":\"ANSWERED\",\"sentences\":[{\"text\":\"Câu trả lời giả.\",\"sources\":[1]}]}"
                    : stay ? "{\"action\":\"CRITERIA\",\"intent\":\"HOTEL_DETAIL\"}" : "{\"action\":\"CLARIFY\",\"intent\":\"SEARCH\"}";
            synchronized (this) { call.put("raw", raw); }
            return OrchestrationTest.text(raw);
        }
        if (left <= 0) throw new IllegalStateException("The request limit of the run is used up");
        count();
        left--;
        nextStart = Math.max(nextStart, System.nanoTime()) + GAP.toNanos();
        long started = System.nanoTime();
        var gemini = open();
        try {
            var response = gemini.generate(request, control);
            synchronized (this) {
                call.put("raw", HybridLiveEvaluation.scrub(response.aiMessage().text(), gemini));
                if (response.tokenUsage() != null) call.put("inputTokens", response.tokenUsage().inputTokenCount()).put("outputTokens", response.tokenUsage().outputTokenCount());
            }
            return response;
        } catch (ProviderException failure) {
            // A call cut by the timeout of the turn may report BUDGET_EXCEEDED late, because its journal was closed: it was sent.
            boolean atOnce = System.nanoTime() - started < Duration.ofSeconds(3).toNanos();
            if (atOnce && (failure.category() == ProviderException.Category.CONFIGURATION || failure.category() == ProviderException.Category.BUDGET_EXCEEDED))
                broken = failure.category().name(); // nothing was sent
            var detail = gemini.lastFailure();
            synchronized (this) { call.put("failure", failure.category().name()).put("httpStatus", detail == null ? 0 : detail.httpStatus()); }
            if (detail != null && detail.quota()) { quota = true; call.put("quotaId", detail.quotaId()); }
            throw failure;
        } finally {
            synchronized (this) { call.put("millis", (System.nanoTime() - started) / 1_000_000); }
            gemini.close();
        }
    }

    /** Written before the request leaves, in the format of the other ledgers. */
    private void count() {
        String day = MODEL + "|" + LocalDate.now(ZoneId.of("America/Los_Angeles")) + "|";
        try {
            if (Files.exists(ledger) && Files.readAllLines(ledger).stream().filter(l -> l.startsWith(day)).count() >= DAILY_REQUESTS)
                throw new IllegalStateException("The daily limit of this key is reached");
            Files.writeString(ledger, day + Instant.now() + "|knowledge\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException unwritable) { throw new IllegalStateException("The ledger cannot be written"); }
    }
}
