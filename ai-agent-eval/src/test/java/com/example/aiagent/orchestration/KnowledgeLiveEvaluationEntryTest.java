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
import java.util.Set;
import java.util.TreeMap;

/**
 * Opt-in measurement of the answers from help articles and hotel content, with the request, checks and orchestration of the
 * application. The passages come from a file written by {@code PassageRetrievalEvaluationTest} with the real embedding model.
 *
 * <p>System property {@code knowledgeLive.args}: {@code <answer|turn> <dry|live> <questions> <passages> <output> <ledger account> <max requests>}.
 * {@code answer} asks only the answering model; {@code turn} runs a whole turn from the typed sentence. A live run also needs
 * {@code CHECKINN_HYBRID_LIVE_TEST=1} and the {@code AGENT_GEMINI_*} guards. One JSON line per question; a question that is already in
 * the output is not asked again. A question is repeated, at most twice, only when Gemini gave no answer. The output belongs below {@code .local}.</p>
 */
class KnowledgeLiveEvaluationEntryTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final String OWNER = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String SEARCH = "Tìm khách sạn ở Huế giá tối đa 3,6 triệu/đêm";
    private static final int DAILY_REQUESTS = 480;
    private static final int REPEATS = 2;
    private static final Duration GAP = Duration.ofSeconds(6);

    private boolean live;
    private Path ledger;
    private int left;
    private long nextStart;
    /** Only these mean that Gemini gave no answer. */
    private static final Set<String> SILENT = Set.of("QUOTA_EXCEEDED", "UNAVAILABLE", "TIMEOUT", "PROVIDER_TIMEOUT", "CANCELLED");

    private HybridLiveGemini.LiveModel gemini;
    private boolean quota;
    private String broken;
    /** The question of this turn is about a selected hotel; used by dry runs only. */
    private boolean stay;

    @Test
    void run() throws Exception {
        String args = System.getProperty("knowledgeLive.args");
        Assumptions.assumeTrue(args != null && !args.isBlank(), "knowledgeLive.args not set: not requested");
        String[] a = args.strip().split("\\s+");
        boolean whole = a[0].equals("turn");
        live = a[1].equals("live");
        Path output = Path.of(a[4]);
        ledger = Path.of(".local/hybrid-nlu-live-v1/quota-ledger-" + a[5] + ".log");
        left = Integer.parseInt(a[6]);
        if (live) {
            Assumptions.assumeTrue("1".equals(System.getenv("CHECKINN_HYBRID_LIVE_TEST")), "live flag absent: skipped, no network");
            Files.createDirectories(ledger.getParent());
            Path journals = Path.of(".local/hybrid-nlu-live-v1/journals/knowledge-" + System.currentTimeMillis()).toAbsolutePath();
            Files.createDirectories(journals);
            gemini = HybridLiveGemini.open(HybridLiveEvaluation.liveProperties(MODEL, AgentProperties.Nlu.HYBRID), HybridLiveGemini.properties(System::getenv),
                    new SimpleMeterRegistry(), journals,
                    () -> System.getenv(HybridLiveGemini.KEY_VARIABLE));
        }
        Map<String, JsonNode> found = new TreeMap<>();
        for (JsonNode row : JSON.readTree(Path.of(a[3]).toFile())) found.put(row.get("id").asText(), row);
        var done = new ArrayList<String>();
        if (Files.exists(output)) for (String line : Files.readAllLines(output)) done.add(JSON.readTree(line).get("id").asText());
        String stop = "COMPLETED";
        for (JsonNode q : JSON.readTree(Path.of(a[2]).toFile()).get("questions")) {
            if (done.contains(q.get("id").asText())) continue;
            var attempts = JSON.createArrayNode();
            ObjectNode last;
            do {
                if (live && left < 4) { stop = "MAX_REQUESTS"; break; }
                pause();
                last = whole ? wholeTurn(q, found.get(q.get("id").asText())) : answerOnly(q, found.get(q.get("id").asText()));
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
        if (gemini != null) gemini.close();
        System.out.println("KNOWLEDGE_LIVE stop=" + stop + " left=" + left);
    }

    private static void append(Path file, JsonNode question, ArrayNode attempts) throws IOException {
        var row = JSON.createObjectNode().put("id", question.get("id").asText()).put("group", question.get("group").asText()).put("text", question.get("text").asText());
        row.set("attempts", attempts);
        Files.writeString(file, JSON.writeValueAsString(row) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** At most ten requests a minute on average, and never a wait inside a turn. */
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

    private ObjectNode answerOnly(JsonNode q, JsonNode found) {
        var row = JSON.createObjectNode();
        String text = q.get("text").asText();
        var passages = passages(found.get("passages"));
        row.set("passages", JSON.valueToTree(passages));
        var calls = row.putArray("calls");
        if (VietnameseSecurityPreflight.refused(text)) return row.put("path", "BLOCKED").put("noAnswer", false);
        if (!q.hasNonNull("hotel") && passages.getFirst().score() < KnowledgeAnswers.HELP_MATCH) return row.put("path", "NO_MATCH").put("noAnswer", false);
        try {
            var response = call(PassageAnswer.request(text, passages), new LlmProviderAdapter.CallControl(HybridLiveEvaluation.MODEL_TIMEOUT), calls, passages);
            var answer = PassageAnswer.parse(response.aiMessage().text(), passages);
            return row.put("path", answer.status().name()).put("message", answer.text()).put("noAnswer", false);
        } catch (PassageAnswer.Refused refused) { return row.put("path", "REFUSED_" + refused.getMessage()).put("noAnswer", false); }
        catch (ProviderException failed) { return row.put("path", "MODEL_" + failed.category().name()).put("noAnswer", SILENT.contains(failed.category().name())); }
    }

    private ObjectNode wholeTurn(JsonNode q, JsonNode found) throws Exception {
        var row = turn(q, found, true);
        if (!VietnameseSecurityPreflight.refused(q.get("text").asText())) return row;
        // What a refused sentence gets with the switch off, to compare the code and the buttons.
        row.set("switchedOff", turn(q, found, false));
        return row;
    }

    private ObjectNode turn(JsonNode q, JsonNode found, boolean on) throws Exception {
        var row = JSON.createObjectNode();
        String text = q.get("text").asText();
        stay = q.hasNonNull("hotel");
        var calls = JSON.createArrayNode();
        var read = JSON.createArrayNode();
        var used = new ArrayList<Passage>();
        KnowledgeSource source = new KnowledgeSource() {
            @Override public List<Passage> help(String question, Duration timeout) { return read("help", question); }
            @Override public List<Passage> hotel(String hotel, String room, String question, Duration timeout) { return read("passages", question); }
            private List<Passage> read(String kind, String question) {
                if (!question.equals(PiiRedactor.redact(text).strip())) throw new AssertionError("Another question");
                read.add(kind);
                used.clear(); used.addAll(passages(found.get(kind)));
                return List.copyOf(used);
            }
        };
        try (var f = new HybridLiveEvaluation.Fixture(Instant.parse("2026-12-28T03:00:00Z"), Map.of(), true, true)) {
            var properties = HybridLiveEvaluation.liveProperties(MODEL, AgentProperties.Nlu.HYBRID);
            var agent = new AgentOrchestrator(properties, (request, control) -> call(request, control, calls, used), f.registry, f.store, f.clock, f.meters, null, 4,
                    true, true, null, true, true, () -> CatalogCities.NONE, on ? source : null);
            f.agents.add(agent);
            var app = new PublicAgentApplication(properties, agent, f.store, f.clock);
            String id = app.create(OWNER).conversationId();
            long revision = 0;
            PublicAgentView.Conversation view = null;
            if (q.hasNonNull("hotel")) {
                view = app.message(OWNER, id, revision, SEARCH);
                f.clock.advance(Duration.ofSeconds(1));
                view = app.select(OWNER, id, view.revision(), HybridLiveEvaluation.cardReference(view, 1));
                f.clock.advance(Duration.ofSeconds(1));
                revision = view.revision();
                if (!calls.isEmpty() || view.selection() == null) throw new AssertionError("The selection must need no model");
            }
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
        row.set("passagesRead", read);
        row.set("passages", JSON.valueToTree(used));
        row.set("calls", calls);
        boolean failed = !calls.isEmpty() && SILENT.contains(calls.get(calls.size() - 1).path("failure").asText());
        return row.put("noAnswer", failed);
    }

    private synchronized ChatResponse call(ChatRequest request, LlmProviderAdapter.CallControl control, ArrayNode calls, List<Passage> passages) {
        boolean answering = PassageAnswer.SCHEMA_NAME.equals(request.responseFormat().jsonSchema().name());
        var call = calls.addObject().put("purpose", answering ? "ANSWER" : "EXTRACTION");
        call.put("sent", ((UserMessage) request.messages().getLast()).singleText());
        if (!live) {
            String raw = answering ? "{\"status\":\"ANSWERED\",\"sentences\":[{\"text\":\"Câu trả lời giả.\",\"sources\":[1]}]}"
                    : stay ? "{\"action\":\"CRITERIA\",\"intent\":\"HOTEL_DETAIL\"}" : "{\"action\":\"CLARIFY\",\"intent\":\"SEARCH\"}";
            call.put("raw", raw);
            return OrchestrationTest.text(raw);
        }
        if (left <= 0) throw new IllegalStateException("The request limit of the run is used up");
        count();
        left--;
        nextStart = Math.max(nextStart, System.nanoTime()) + GAP.toNanos();
        long started = System.nanoTime();
        try {
            var response = gemini.generate(request, control);
            call.put("raw", HybridLiveEvaluation.scrub(response.aiMessage().text(), gemini));
            if (response.tokenUsage() != null) call.put("inputTokens", response.tokenUsage().inputTokenCount()).put("outputTokens", response.tokenUsage().outputTokenCount());
            if (answering) try { call.put("check", PassageAnswer.parse(response.aiMessage().text(), passages).status().name()); }
            catch (PassageAnswer.Refused refused) { call.put("check", "REFUSED_" + refused.getMessage()); }
            return response;
        } catch (ProviderException failure) {
            if (failure.category() == ProviderException.Category.CONFIGURATION || failure.category() == ProviderException.Category.BUDGET_EXCEEDED)
                broken = failure.category().name(); // nothing was sent
            var detail = gemini.lastFailure();
            call.put("failure", failure.category().name()).put("httpStatus", detail == null ? 0 : detail.httpStatus());
            if (detail != null && detail.quota()) { quota = true; call.put("quotaId", detail.quotaId()); }
            throw failure;
        } finally { call.put("millis", (System.nanoTime() - started) / 1_000_000); }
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
