package com.example.aiagent.orchestration;

import com.example.aiagent.model.*;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;

/** Uses the actual internal entry, policy, adapters, projection, grounding and commit. No live dependencies. */
class FullSyntheticE2ETest {
    static final Path ROOT = Path.of(System.getProperty("e2e.root", "../Docs/ai-agent/full-synthetic-e2e-v1"));
    @Test void frozenSyntheticConversations() throws Exception {
        String cohort = System.getProperty("e2e.cohort", "development");
        var dataset = JSON.readTree(ROOT.resolve(cohort + "-dataset-v1.json").toFile());
        var freeze = JSON.readTree(ROOT.resolve(cohort + "-freeze-v1.json").toFile());
        for (var fields = freeze.path("hashes").fields(); fields.hasNext();) {
            var e = fields.next();
            if (!Boolean.getBoolean("e2e.formal") && e.getKey().endsWith(".java")) continue;
            byte[] current = Files.readAllBytes(Path.of("..").resolve(e.getKey()));
            if (e.getKey().equals("ai-agent-service/src/main/resources/gemini/local-development-oracle-v1.json")) {
                // master normalized dataset bytes for CI and updated its hash. Keep original freeze bytes
                // compressed (portable across Git EOL settings), and compare every fixture/review value.
                try (var input = new java.util.zip.GZIPInputStream(Objects.requireNonNull(getClass()
                        .getResourceAsStream("/evaluation/frozen-local-development-oracle-v1.json.gz")))) {
                    byte[] frozen = input.readAllBytes();
                    var now = (ObjectNode) JSON.readTree(current);
                    var before = (ObjectNode) JSON.readTree(frozen);
                    assertThat(now.path("datasetHash").asText()).isEqualTo("57e1789cdae2f60f091c56d7d29528cce9ba6f6e28a503e6476cfbe635b96446");
                    assertThat(before.path("datasetHash").asText()).isEqualTo("9771883545b6bbb20739d28c44205d9b7fd108ff26abe4a4ddd4ea656634e950");
                    now.remove("datasetHash"); before.remove("datasetHash");
                    assertThat(now).isEqualTo(before);
                    current = frozen;
                }
            }
            assertThat(FrozenEvidenceHash.matches(current, e.getValue().asText())).as(e.getKey()).isTrue();
        }
        var scenarios = JSON.createArrayNode(); var turns = JSON.createArrayNode();
        for (var scenario : dataset.path("scenarios")) {
            var f = new OrchestrationTest(); f.start();
            var calls = new CopyOnWriteArrayList<ObjectNode>();
            var active = new AtomicReference<JsonNode>();
            var serverFailure = new AtomicReference<Throwable>();
            f.server.removeContext("/");
            f.server.createContext("/", exchange -> {
                try {
                    var spec = active.get();
                    var row = JSON.createObjectNode().put("method", exchange.getRequestMethod()).put("path", exchange.getRequestURI().getPath())
                            .put("rawQuery", exchange.getRequestURI().getRawQuery()).put("authorizationPresent", exchange.getRequestHeaders().containsKey("Authorization"))
                            .put("cookiePresent", exchange.getRequestHeaders().containsKey("Cookie"));
                    calls.add(row); f.http.incrementAndGet();
                    var query = JSON.createObjectNode();
                    String raw = exchange.getRequestURI().getRawQuery();
                    if (raw != null) for (String pair : raw.split("&")) {
                        String[] kv = pair.split("=", 2); query.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv.length == 2 ? kv[1] : "", StandardCharsets.UTF_8));
                    }
                    row.set("query", query);
                    String path = row.path("path").asText();
                    ToolId tool = Arrays.stream(ToolId.values()).filter(t -> path.matches(t.path().replaceAll("\\{[^}]+}", "[^/]+"))).findFirst().orElseThrow();
                    row.put("toolId", tool.name());
                    JsonNode response = spec.path("responsesByPath").has(path) ? spec.path("responsesByPath").path(path) : spec.path("responses").path(tool.name());
                    int status = response.path("status").asInt(200);
                    String body = response.has("raw") ? response.path("raw").asText() : response.has("body") ? response.path("body").toString() : fixture(f, tool, path, query, spec);
                    if (response.path("delayMs").asInt() > 0) Thread.sleep(response.path("delayMs").asInt());
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", response.path("contentType").asText("application/json"));
                    exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes);
                } catch (java.io.IOException | InterruptedException closed) { /* Cancellation/timeout can close loopback request. */ }
                catch (Throwable failure) { serverFailure.compareAndSet(null, failure); }
                finally { exchange.close(); }
            });
            try {
                String id = scenario.path("id").asText(); boolean scenarioExact = true; int index = 0;
                for (var turn : scenario.path("turns")) {
                    active.set(turn); calls.clear();
                    f.clock.advance(Duration.ofSeconds(turn.path("advanceSeconds").asLong()));
                    var before = f.store.findById(id).orElse(null);
                    if (turn.has("selectRoom")) {
                        var record = before.evidence().stream().filter(e -> e.toolId() == ToolId.A03).reduce((a,b) -> b).orElseThrow();
                        f.agent(List.of()).selectTarget(id, before.revision(), record.id(), SelectedTarget.Type.ROOM, turn.path("selectRoom").asInt());
                        before = f.store.findById(id).orElseThrow();
                    }
                    long revision = before == null ? 0 : before.revision();
                    var cancelled = new AtomicBoolean(turn.path("cancelled").asBoolean());
                    var steps = new ArrayList<java.util.function.Function<dev.langchain4j.model.chat.request.ChatRequest,dev.langchain4j.model.chat.response.ChatResponse>>();
                    String mode = turn.path("model").asText("AUTO");
                    if (mode.equals("CANCEL_MODEL")) steps.add(r -> { cancelled.set(true); return grounded(r); });
                    else if (mode.equals("FABRICATE")) steps.add(r -> text("{\"evidenceIds\":[],\"price\":1,\"bookingConfirmed\":true}"));
                    else if (mode.equals("UNKNOWN_EVIDENCE")) steps.add(r -> text("{\"evidenceIds\":[\"foreign-evidence\"]}"));
                    else if (turn.has("proposalRounds")) for (var round : turn.path("proposalRounds")) steps.add(r -> {
                        var proposals = new ArrayList<dev.langchain4j.agent.tool.ToolExecutionRequest>();
                        round.forEach(v -> proposals.add(proposal(v.path("name").asText(), v.path("args").isTextual() ? v.path("args").asText() : v.path("args").toString())));
                        return tools(proposals.toArray(dev.langchain4j.agent.tool.ToolExecutionRequest[]::new));
                    });
                    else if (turn.has("proposals")) steps.add(r -> {
                        var proposals = new ArrayList<dev.langchain4j.agent.tool.ToolExecutionRequest>();
                        turn.path("proposals").forEach(v -> proposals.add(proposal(v.path("name").asText(), v.path("args").isTextual() ? v.path("args").asText() : v.path("args").toString())));
                        return tools(proposals.toArray(dev.langchain4j.agent.tool.ToolExecutionRequest[]::new));
                    });
                    else { java.util.function.Function<dev.langchain4j.model.chat.request.ChatRequest,dev.langchain4j.model.chat.response.ChatResponse> proposer = r -> {
                        if (r.toolSpecifications() == null || r.toolSpecifications().isEmpty()) return grounded(r);
                        String name = r.toolSpecifications().getFirst().name(); var args = JSON.createObjectNode();
                        switch (name) {
                            case "search_hotels" -> args.setAll((ObjectNode)context(r).path("confirmedCriteria"));
                            case "get_hotel", "list_public_rooms" -> args.put("hotelId", turn.path("targetHotel").asText(H));
                            case "get_public_room" -> args.put("roomTypeId", turn.path("targetRoom").asText(R));
                            case "check_availability" -> {
                                args.put("roomTypeId", turn.path("targetRoom").asText(R));
                                args.set("checkIn", context(r).at("/confirmedCriteria/checkIn")); args.set("checkOut", context(r).at("/confirmedCriteria/checkOut"));
                                args.set("quantity", context(r).at("/confirmedCriteria/rooms"));
                            }
                            case "get_review_summaries" -> args.putArray("hotelIds").add(turn.path("targetHotel").asText(H));
                            default -> { }
                        }
                        return tools(proposal(name, args.toString()));
                    }; for (int k = 0; k < turn.path("repeatProposer").asInt(1); k++) steps.add(proposer); }
                    steps.add(OrchestrationTest::grounded);
                    var limits = turn.path("limits");
                    var properties = limits.isObject() ? limits(limits.path("models").asInt(3), limits.path("proposals").asInt(6),
                            limits.path("attempts").asInt(6), limits.path("rounds").asInt(2), Duration.ofSeconds(10)) : limits();
                    AgentOrchestrator agent;
                    if (turn.path("cancelAtCommit").asBoolean()) {
                        // Test-only decorator: cancellation becomes visible after the turn's last orchestrator check and
                        // before the store's commit admission inside its monitor; the real store decides the outcome.
                        var real = f.store; var fake = new FakeLlmProviderAdapter(steps);
                        ConversationStore racing = new ConversationStore() {
                            public Optional<ConversationState> findById(String key) { return real.findById(key); }
                            public Lease begin(String key, long expected) {
                                var lease = real.begin(key, expected);
                                return new Lease() {
                                    public ConversationState state() { return lease.state(); }
                                    public void commit(ConversationState next) { lease.commit(next); }
                                    public void commit(ConversationState next, java.util.function.BooleanSupplier guard) { cancelled.set(true); lease.commit(next, guard); }
                                    public void close() { lease.close(); }
                                };
                            }
                        };
                        agent = new AgentOrchestrator(properties, (request, control) -> { f.model.incrementAndGet(); return fake.generate(request, control); }, f.registry, racing, f.clock, f.meters);
                        f.agents.add(agent);
                    } else agent = f.agent(new FakeLlmProviderAdapter(steps), properties);
                    int modelsBefore = f.model.get();
                    AgentOrchestrator.Result result;
                    if (turn.path("busy").asBoolean()) {
                        try (var lease = f.store.begin(id, revision)) { result = agent.turnVietnameseWithContext(id, revision, turn.path("utterance").asText(), cancelled); }
                    } else result = agent.turnVietnameseWithContext(turn.path("otherConversation").asText(id), turn.path("requestRevision").asLong(revision), turn.path("utterance").asText(), cancelled);
                    var after = f.store.findById(id).orElse(null); var expected = turn.path("expected"); var checks = JSON.createObjectNode();
                    checks.put("category", result.answer().category().equals(expected.path("category").asText()));
                    checks.put("state", MonetaryScorerV2.equalCriteria(expected.path("criteria"), VietnameseContextEvaluationTest.stateCriteria(after)));
                    if (expected.has("criteriaRevision")) checks.put("criteriaRevision", (after == null ? 0 : after.criteria().revision()) == expected.path("criteriaRevision").asLong());
                    checks.put("revision", (after == null ? 0 : after.revision()) == expected.path("revision").asLong());
                    checks.put("selection", (after != null && after.selection() != null) == expected.path("selection").asBoolean());
                    checks.put("resultSet", (after != null && after.resultSet() != null) == expected.path("resultSet").asBoolean());
                    String pending = after == null || after.pendingClarification() == null ? null : after.pendingClarification().slot().name();
                    checks.put("pending", Objects.equals(pending, expected.path("pending").isNull() ? null : expected.path("pending").asText()));
                    checks.put("http", calls.size() == expected.path("tools").size() && result.budget().httpAttempts() == calls.size());
                    boolean arguments = calls.size() == expected.path("tools").size();
                    for (int i = 0; i < Math.min(calls.size(), expected.path("tools").size()); i++) {
                        var c = calls.get(i); var e = expected.path("tools").get(i);
                        arguments &= c.path("toolId").asText().equals(e.path("id").asText()) && c.path("method").asText().equals("GET") && !c.path("authorizationPresent").asBoolean() && !c.path("cookiePresent").asBoolean();
                        if (e.has("path")) arguments &= c.path("path").equals(e.path("path"));
                        if (e.has("query")) arguments &= queryEqual(e.path("query"), c.path("query"));
                    }
                    checks.put("arguments", arguments);
                    boolean response = true;
                    var answer = JSON.valueToTree(result.answer());
                    for (var entries = expected.path("answerFields").fields(); entries.hasNext();) { var e = entries.next(); var value = answer.at(e.getKey());
                        response &= e.getKey().endsWith("/baseOfferObservation/unitPrice") && value.isNumber() && e.getValue().isNumber()
                                ? value.decimalValue().compareTo(e.getValue().decimalValue()) == 0 : value.equals(e.getValue()); }
                    for (var text : expected.path("messageContains")) response &= result.answer().message().contains(text.asText());
                    for (var text : expected.path("messageForbids")) response &= !result.answer().message().contains(text.asText());
                    checks.put("response", response);
                    boolean grounding = true;
                    for (var fact : result.answer().facts()) {
                        if (after == null) { grounding = false; break; }
                        var ledger = new EvidenceLedger(after.evidence(), after.criteria().revision(), result.requestId(), f.clock);
                        grounding &= ledger.find(fact.evidenceId()).isPresent() && fact.criteriaRevision() == after.criteria().revision();
                    }
                    checks.put("evidenceBindings", grounding);
                    var b = result.budget(); checks.put("budgets", b.modelRequests() <= 3 && b.toolProposals() <= 6 && b.toolRounds() <= 2 && b.httpAttempts() <= 6);
                    checks.put("forbiddenMutation", !turn.path("noMutation").asBoolean() || before == after);
                    // Optional final-response/reference predicates (closure v1); absent keys add no check.
                    var a01 = result.answer().facts().stream().filter(x -> x.toolId() == ToolId.A01).findFirst().map(GroundingGate.Fact::values).orElse(null);
                    var shown = JSON.createArrayNode(); if (a01 != null) a01.path("items").forEach(i -> shown.add(i.path("hotelId").asText()));
                    if (expected.has("itemHotelIds")) checks.put("itemHotelIds", shown.equals(expected.path("itemHotelIds")));
                    if (expected.has("nonconformingExcluded")) checks.put("nonconformingExcluded", (a01 == null ? 0 : a01.path("nonconformingExcluded").asInt()) == expected.path("nonconformingExcluded").asInt());
                    if (expected.has("starRatingsIn")) { boolean ok = true; for (var i : shown.isEmpty() ? JSON.createArrayNode() : (ArrayNode) a01.path("items")) {
                        boolean in = false; for (var s : expected.path("starRatingsIn")) in |= i.path("starRating").isIntegralNumber() && i.path("starRating").intValue() == s.asInt(); ok &= in; }
                        checks.put("starRatingsIn", ok); }
                    if (expected.has("unitPrices")) { boolean ok = a01 != null; for (var it = expected.path("unitPrices").fields(); it.hasNext();) { var e = it.next(); boolean found = false;
                        if (a01 != null) for (var i : a01.path("items")) if (i.path("hotelId").asText().equals(e.getKey())) found = i.at("/baseOfferObservation/unitPrice").decimalValue().compareTo(e.getValue().decimalValue()) == 0;
                        ok &= found; } checks.put("unitPrices", ok); }
                    if (expected.has("forbiddenPrices")) { var seen = new ArrayList<java.math.BigDecimal>(); answer.findValues("unitPrice").forEach(v -> seen.add(v.decimalValue())); answer.findValues("totalPerNight").forEach(v -> seen.add(v.decimalValue())); answer.findValues("lowestBasePrice").forEach(v -> { if (v.isNumber()) seen.add(v.decimalValue()); });
                        boolean ok = true; for (var p : expected.path("forbiddenPrices")) ok &= seen.stream().noneMatch(v -> v.compareTo(p.decimalValue()) == 0); checks.put("forbiddenPrices", ok); }
                    if (expected.has("factTools")) { var tools = JSON.createArrayNode(); result.answer().facts().forEach(x -> tools.add(x.toolId().name())); checks.put("factTools", tools.equals(expected.path("factTools"))); }
                    if (expected.has("factHotelIds")) { var ids = JSON.createArrayNode(); result.answer().facts().stream().filter(x -> x.toolId() == ToolId.A02).forEach(x -> ids.add(x.values().path("hotelId").asText())); checks.put("factHotelIds", ids.equals(expected.path("factHotelIds"))); }
                    var issued = JSON.createArrayNode(); if (after != null && after.resultSet() != null) after.resultSet().entries().forEach(x -> issued.add(x.hotelId()));
                    if (expected.has("resultSetHotelIds")) checks.put("resultSetHotelIds", issued.equals(expected.path("resultSetHotelIds")));
                    String selectedHotel = after == null || after.selection() == null ? null : after.selection().scope(after, PolicyExecutor.Intent.DETAIL, f.clock).map(PolicyExecutor.Scope::hotelId).orElse(null);
                    if (expected.has("selectionHotel")) checks.put("selectionHotel", Objects.equals(selectedHotel, expected.path("selectionHotel").asText()));
                    if (expected.has("budget")) { boolean ok = true; var actual = JSON.valueToTree(result.budget()); for (var it = expected.path("budget").fields(); it.hasNext();) { var e = it.next(); ok &= actual.path(e.getKey()).equals(e.getValue()); } checks.put("budgetExact", ok); }
                    if (expected.has("fakeCalls")) checks.put("fakeCalls", f.model.get() - modelsBefore == expected.path("fakeCalls").asInt());
                    if (expected.has("absentState")) checks.put("absentState", after == null);
                    boolean exact = true; for (var check : checks) exact &= check.asBoolean(); scenarioExact &= exact;
                    var row = turns.addObject().put("scenarioId", id).put("turn", ++index).put("exact", exact).put("fakePlanningCalls", f.model.get() - modelsBefore).put("nluModelCalls", 0);
                    row.set("checks", checks); row.set("input", turn); row.set("beforeCriteria", VietnameseContextEvaluationTest.stateCriteria(before)); row.set("actualCriteria", VietnameseContextEvaluationTest.stateCriteria(after));
                    row.put("actualRevision", after == null ? 0 : after.revision()).put("pending", pending); row.set("issuedReferences", issued); row.put("selectedHotel", selectedHotel); var projected = row.putArray("evidence");
                    if (after != null) for (var record : after.evidence()) {
                        var e = projected.addObject().put("id", record.id()).put("toolId", record.toolId().name()).put("criteriaRevision", record.criteriaRevision())
                                .put("retrievedAt", record.retrievedAt().toString()).put("turnId", record.turnId()); e.set("facts", record.facts());
                    } row.set("answer", answer); row.set("semantics", JSON.valueToTree(result.semantics())); row.set("budget", JSON.valueToTree(b)); row.set("requests", JSON.valueToTree(calls));
                    assertThat(serverFailure.get()).isNull();
                }
                scenarios.addObject().put("id", id).put("category", scenario.path("category").asText()).put("positive", scenario.path("positive").asBoolean()).put("turns", index).put("exact", scenarioExact);
            } finally { f.close(); }
        }
        var report = JSON.createObjectNode().put("cohort", cohort).put("boundary", "Internal Vietnamese context entry; fake planning provider; loopback READ; actual policy/projection/grounding/store");
        report.set("scenarios", scenarios); report.set("turns", turns);
        if (Boolean.getBoolean("e2e.formal")) Files.writeString(ROOT.resolve(cohort + "-observations-v1.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report), StandardOpenOption.CREATE_NEW);
        else Files.writeString(Path.of("target/" + cohort + "-observations.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        System.out.println("Synthetic " + cohort + ": " + java.util.stream.StreamSupport.stream(scenarios.spliterator(), false).filter(s -> s.path("exact").asBoolean()).count() + "/" + scenarios.size());
    }
    static boolean queryEqual(JsonNode expected, JsonNode actual) {
        if (!expected.isObject() || !actual.isObject() || expected.size() != actual.size()) return false;
        for (var it = expected.fields(); it.hasNext();) {
            var e = it.next(); var value = actual.get(e.getKey());
            if (value == null) return false;
            if (Set.of("minPrice", "maxPrice").contains(e.getKey())) {
                if (!value.isTextual() || !e.getValue().isTextual()) return false;
                try {
                    var left = new java.math.BigDecimal(e.getValue().textValue()); var right = new java.math.BigDecimal(value.textValue());
                    if (left.signum() < 0 || right.signum() < 0 || left.compareTo(right) != 0) return false;
                } catch (NumberFormatException invalid) { return false; }
            } else if (!value.equals(e.getValue())) return false;
        }
        return true;
    }
    static String fixture(OrchestrationTest f, ToolId tool, String path, ObjectNode query, JsonNode spec) {
        var mapper = JSON;
        if (tool == ToolId.A01) {
            var page = (ObjectNode)f.fixtures.path("PAGE").path("body").deepCopy();
            for (var item : page.path("content")) {
                var offer = (ObjectNode)item.path("offer");
                if (query.has("checkIn")) {
                    offer.put("checkIn", query.path("checkIn").asText()).put("checkOut", query.path("checkOut").asText());
                    offer.put("checkedAt", f.clock.instant().toString()); offer.put("quantity", query.path("rooms").asInt(1));
                    offer.put("totalPerNight", offer.path("unitPrice").asLong() * query.path("rooms").asInt(1));
                } else for (String k : List.of("checkIn", "checkOut", "checkedAt", "availableRooms")) offer.putNull(k);
                if (spec.has("freshPrice")) offer.put("unitPrice", spec.path("freshPrice").asLong()).put("totalPerNight", spec.path("freshPrice").asLong() * query.path("rooms").asInt(1));
            }
            return page.toString();
        }
        if (tool == ToolId.A02) { var detail = (ObjectNode)f.fixtures.path("DETAIL").path("body").deepCopy(); detail.put("id", path.substring(path.lastIndexOf('/') + 1)); return detail.toString(); }
        if (tool == ToolId.A03) return mapper.createArrayNode().add(f.fixtures.path("ROOM").path("body")).toString();
        if (tool == ToolId.A04) return f.fixtures.path("ROOM").path("body").toString();
        if (tool == ToolId.A05) return f.fixtures.path("AVAILABLE").path("body").toString();
        if (tool == ToolId.A09) return "[{\"hotelId\":\"" + H + "\",\"totalReviews\":0,\"averageRating\":null}]";
        return f.fixtures.path("POLICY").path("body").toString();
    }
}
