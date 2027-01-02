package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.ProviderException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 4 FLOW test over the frozen challenge40 utterances (read-only). The "model" answers from a script written by the
 * implementer ({@code nlu/hybrid-challenge40-scripted-v2.json}); its pass count only shows that routing, span/number/date
 * validation, fallback and criteria application work end to end. It is NOT evidence that a real LLM improves accuracy.
 */
class HybridChallengeFlowTest {
    static final ObjectMapper JSON = new ObjectMapper();
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { f.close(); }

    /** applied: every criteria slot after the turn; confirmed: only USER_* origins (what a READ may use). */
    record Row(String id, String route, int modelCalls, boolean exact, ObjectNode applied, ObjectNode confirmed, ObjectNode expected, String category) {}

    List<Row> run(AgentProperties.Nlu mode, String scriptKey) throws Exception {
        var challenge = JSON.readTree(Path.of("../Docs/ai-agent/hybrid-nlu-v1/challenge40-v1.json").toFile());
        var scripts = JSON.readTree(getClass().getResourceAsStream("/nlu/hybrid-challenge40-scripted-v2.json")).path("samples");
        var rows = new ArrayList<Row>();
        for (var sample : challenge.path("samples")) {
            String id = sample.path("id").asText(), utterance = sample.path("utterance").asText();
            var script = scripts.path(id).path(scriptKey);
            var calls = new int[1];
            var agent = f.agent((request, control) -> {
                calls[0]++;
                if (script.isMissingNode() || script.isNull()) throw new ProviderException(ProviderException.Category.UNAVAILABLE);
                return text(script.isTextual() ? script.textValue() : script.toString()); // a textual script is raw (possibly malformed) output
            }, limits().withNlu(mode));
            String conversation = mode + "-" + scriptKey + "-" + id;
            var result = agent.turnVietnameseWithContext(conversation, 0, utterance, new AtomicBoolean());
            var applied = JSON.createObjectNode(); var confirmed = JSON.createObjectNode();
            var state = f.store.findById(conversation);
            boolean proposed = false;
            if (state.isPresent()) for (var e : state.get().criteria().slots().entrySet()) {
                applied.set(e.getKey(), e.getValue().value());
                proposed |= e.getValue().origin() == SearchCriteriaState.Origin.MODEL_PROPOSED;
                if (e.getValue().origin() != SearchCriteriaState.Origin.MODEL_PROPOSED) confirmed.set(e.getKey(), e.getValue().value());
            }
            var expected = sample.path("expectedExtraction");
            var expectedFields = JSON.createObjectNode();
            expected.path("fields").fields().forEachRemaining(e -> expectedFields.set(e.getKey(), e.getValue().path("value")));
            boolean exact = expected.path("action").asText().equals("CRITERIA")
                    ? !proposed && sameValues(applied, expectedFields)
                    : applied.isEmpty() && !result.answer().category().equals("GROUNDED");
            String route = calls[0] == 0 ? "NO_MODEL_CALL" : script.isMissingNode() || script.isNull() ? "MODEL_UNSCRIPTED_FALLBACK" : "MODEL";
            rows.add(new Row(id, route, calls[0], exact, applied, confirmed, expectedFields, result.answer().category()));
        }
        return rows;
    }
    /**
     * The frozen labels of these two sentences expect nothing applied while the price is unclear. Since 02/01/2027 what else the
     * sentence states is kept and only the price is asked, so they must hold exactly the destination, never a price.
     */
    static final Map<String, String> DESTINATION_KEPT = Map.of("VHY1-026", "Huế", "VHY1-035", "Huế");

    static boolean sameValues(JsonNode actual, JsonNode expected) {
        if (actual.size() != expected.size()) return false;
        for (var it = expected.fields(); it.hasNext(); ) {
            var e = it.next(); var a = actual.get(e.getKey());
            if (a == null) return false;
            if (a.isNumber() && e.getValue().isNumber() ? a.decimalValue().compareTo(e.getValue().decimalValue()) != 0 : !a.equals(e.getValue())) return false;
        }
        return true;
    }
    static ObjectNode report(List<Row> rows) {
        var out = JSON.createObjectNode();
        out.put("exact", rows.stream().filter(Row::exact).count()).put("total", rows.size())
                .put("modelCalls", rows.stream().mapToInt(Row::modelCalls).sum())
                .put("fastPath", rows.stream().filter(r -> r.modelCalls() == 0).count());
        var items = out.putArray("rows");
        for (var r : rows) items.addObject().put("id", r.id()).put("route", r.route()).put("modelCalls", r.modelCalls())
                .put("exact", r.exact()).put("category", r.category()).set("applied", r.applied());
        return out;
    }

    @Test void challenge40FlowUnderDeterministicAndHybrid() throws Exception {
        var report = JSON.createObjectNode();
        report.put("scope", "FLOW TEST with implementer-written scripted model output; not real-model quality evidence. "
                + "Exact = applied criteria equal expectedExtraction fields with no unconfirmed proposal (CRITERIA), or nothing applied and no grounded answer (other actions).");
        var deterministic = run(AgentProperties.Nlu.DETERMINISTIC, "oracle");
        assertThat(deterministic).allMatch(r -> r.modelCalls() == 0);
        report.set("deterministic", report(deterministic));
        var oracle = run(AgentProperties.Nlu.HYBRID, "oracle");
        report.set("hybridOracleScript", report(oracle));
        var naive = run(AgentProperties.Nlu.HYBRID, "naive");
        report.set("hybridNaiveScript", report(naive));
        Files.writeString(Path.of("target/hybrid-challenge40-flow.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        assertThat(oracle).allMatch(r -> r.modelCalls() <= 1);
        // Safety under a deliberately careless script: anything usable by a READ (non-proposed) is a value the oracle
        // expects for that sentence; hallucinations end as rejections (regex fallback) or unconfirmed proposals.
        // (Rows the regex grammar answered without a model call keep their baseline behaviour and are not judged here.)
        for (var run : List.of(deterministic, oracle, naive)) for (var row : run) if (DESTINATION_KEPT.containsKey(row.id())) {
            assertThat(row.applied()).as(row.id()).isEqualTo(JSON.createObjectNode().put("cityName", DESTINATION_KEPT.get(row.id())));
            assertThat(row.category()).as(row.id()).isEqualTo("NLU_CLARIFICATION");
        }
        for (var row : naive) if (row.modelCalls() > 0 && !DESTINATION_KEPT.containsKey(row.id())) for (var it = row.confirmed().fields(); it.hasNext(); ) {
            var e = it.next();
            assertThat(row.expected().has(e.getKey()) && sameValues(JSON.createObjectNode().set(e.getKey(), e.getValue()),
                    JSON.createObjectNode().set(e.getKey(), row.expected().get(e.getKey())))).as(row.id() + " " + e.getKey()).isTrue();
        }
        // The fast path is untouched: every sentence DETERMINISTIC understood still costs no model call.
        for (int i = 0; i < deterministic.size(); i++) if (deterministic.get(i).exact() && deterministic.get(i).category().equals("GROUNDED"))
            assertThat(oracle.get(i).modelCalls()).isZero();
    }
}
