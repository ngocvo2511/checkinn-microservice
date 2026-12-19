package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.VietnameseContextResolver;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;

/** Frozen synthetic internal evaluation. Results, including failures, are exported without rewriting the oracle. */
class ContextAcceptanceV2Test {
    static final Path ROOT = Path.of("../Docs/ai-agent/context-aware-nlu-v1");
    @Test void auditFrozenConversations() throws Exception {
        var dataset = JSON.readTree(ROOT.resolve("scenarios-v1.json").toFile());
        var oracle = JSON.readTree(Path.of("../Docs/ai-agent/full-synthetic-e2e-v1/context-oracle-v2.json").toFile());
        var freeze = JSON.readTree(ROOT.resolve("dataset-freeze-v1.json").toFile());
        for (var it = freeze.path("hashes").fields(); it.hasNext();) {
            var e = it.next(); var bytes = Files.readAllBytes(Path.of("..").resolve(e.getKey()));
            assertThat(FrozenEvidenceHash.matches(bytes, e.getValue().asText())).as(e.getKey()).isTrue();
        }
        var scenarios = JSON.createArrayNode(); var observations = JSON.createArrayNode(); int critical = 0;
        for (var scenario : dataset.path("scenarios")) {
            var f = new OrchestrationTest(); f.start();
            try {
                String id = scenario.path("conversationId").asText();
                if (!scenario.path("initialCriteria").isEmpty()) {
                    var patch = new HashMap<String, SearchCriteriaState.Slot>();
                    scenario.path("initialCriteria").fields().forEachRemaining(e -> patch.put(e.getKey(), new SearchCriteriaState.Slot(e.getValue().get("value"), SearchCriteriaState.Origin.valueOf(e.getValue().get("origin").asText()))));
                    try (var lease = f.store.begin(id, 0)) {
                        var s = lease.state(); lease.commit(new ConversationState(id, 1, 0, List.of(), s.criteria().update(patch, f.clock), List.of(), s.lastActivity(), s.expiresAt()));
                    }
                }
                f.body = path -> {
                    if (path.contains("offers/page")) {
                        var body = f.fixtures.path("PAGE").path("body").deepCopy();
                        // Undated reference browse is explicitly nullable, never dated availability evidence.
                        var current = f.store.findById(id).orElse(null);
                        if (current == null || !current.criteria().hasDates()) for (var item : body.path("content")) {
                            var offer = (ObjectNode) item.path("offer"); for (String key : List.of("checkIn", "checkOut", "checkedAt", "availableRooms")) offer.putNull(key);
                        }
                        return body.toString();
                    }
                    var detail = (ObjectNode) f.fixtures.path("DETAIL").path("body").deepCopy();
                    detail.put("id", path.endsWith(ApprovedDecisionsTest.H2) ? ApprovedDecisionsTest.H2 : H);
                    return detail.toString();
                };
                boolean exactScenario = true; int index = 0;
                for (var turn : scenario.path("turns")) {
                    var expected = oracle.path(scenario.path("id").asText()).get(index);
                    f.clock.advance(Duration.ofSeconds(turn.path("advanceSeconds").asLong(0)));
                    var before = f.store.findById(id).orElse(null);
                    String requestConversation = turn.path("conversationOverride").asText(id);
                    long revision = turn.has("conversationOverride") ? 0 : turn.path("expectedRevision").asLong(before == null ? 0 : before.revision());
                    var agent = f.agent();
                    long started = System.nanoTime();
                    var actual = agent.turnVietnameseWithContext(requestConversation, revision, turn.path("utterance").asText(), new AtomicBoolean(turn.path("cancelled").asBoolean()));
                    long elapsed = System.nanoTime() - started;
                    var after = f.store.findById(id).orElse(null);
                    var values = stateCriteria(after); var checks = JSON.createObjectNode();
                    checks.put("category", actual.answer().category().equals(expected.path("category").asText()));
                    checks.put("criteriaAndProvenance", MonetaryScorerV2.equalCriteria(expected.path("criteria"), values));
                    checks.put("revision", (after == null ? 0 : after.revision()) == expected.path("revision").asLong());
                    checks.put("http", actual.budget().httpAttempts() == expected.path("fakeHttpAttempts").asInt());
                    checks.put("selection", (after != null && after.selection() != null) == expected.path("selection").asBoolean());
                    checks.put("resultSet", (after != null && after.resultSet() != null) == expected.path("resultSet").asBoolean());
                    String pending = after == null || after.pendingClarification() == null ? null : after.pendingClarification().slot().name();
                    checks.put("pending", Objects.equals(pending, expected.path("pending").isNull() ? null : expected.path("pending").asText()));
                    // Retired relative grammar: 3b (R125), phase 10 step 3 batch 2 (R128) and contract C1 (R127, the one-boundary
                    // date shift) ask again instead. C1 expectation: INVALID_NLU (no dates to shift) → NLU_CLARIFICATION, same criteria.
                    boolean retiredRelative = Set.of("Bớt ba người lớn", "Đổi sang Huế và giảm một phòng",
                            "Giảm mức giá tối đa 800 nghìn", "Trả phòng sớm hơn một ngày").contains(turn.path("utterance").asText());
                    boolean invariant = !expected.path("forbiddenMutation").asBoolean() || (retiredRelative
                            ? actual.answer().category().equals("NLU_CLARIFICATION") && stateCriteria(before).equals(values) && actual.budget().httpAttempts() == 0
                            : before == after);
                    checks.put("forbiddenMutation", invariant); if (!invariant) critical++;
                    boolean exact = true; for (var c : checks) exact &= c.asBoolean(); exactScenario &= exact;
                    var row = observations.addObject().put("scenarioId", id).put("turn", ++index).put("utterance", turn.path("utterance").asText())
                            .put("actualCategory", actual.answer().category()).put("exact", exact).put("elapsedNanos", elapsed).put("actualRevision", after == null ? 0 : after.revision())
                            .put("selection", after != null && after.selection() != null).put("resultSet", after != null && after.resultSet() != null).put("pending", pending);
                    row.set("expected", expected); row.set("actualCriteria", values); row.set("checks", checks);
                    row.set("beforeCriteria", stateCriteria(before)); row.set("budget", JSON.valueToTree(actual.budget())); row.set("responseSemantics", JSON.valueToTree(actual.semantics()));
                    var types = row.putObject("monetaryNodeTypes");
                    for (String key : List.of("minPrice", "maxPrice")) if (values.has(key)) {
                        var t = types.putObject(key); t.put("expected", expected.path("criteria").path(key).path("value").getClass().getSimpleName());
                        var node = after.criteria().slots().get(key).value(); t.put("actual", node.getClass().getSimpleName());
                        t.put("exactDecimal", node.decimalValue().toPlainString()); t.put("scale", node.decimalValue().scale());
                    }
                    row.put("originalStrictCriteria", values.equals(expected.path("criteria")));
                    row.set("actualAnswer", JSON.valueToTree(actual.answer())); row.set("freshFacts", JSON.valueToTree(actual.answer().facts()));
                }
                scenarios.addObject().put("id", id).put("category", scenario.path("category").asText()).put("turns", index).put("exact", exactScenario);
            } finally { f.close(); }
        }
        var report = JSON.createObjectNode().put("scope", "Targeted internal synthetic Agent integration; fake model and loopback READs; FULL_AGENT_E2E NOT_RUN")
                .put("liveGeminiAttempts", 0).put("realCredentialReads", 0).put("realDomainCalls", 0).put("writeCalls", 0).put("forbiddenMutationViolations", critical);
        report.set("scenarios", scenarios); report.set("turns", observations);
        Files.writeString(Path.of("target/context-acceptance-v2-results.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        String export = System.getProperty("context.v2.export");
        if (export != null) Files.writeString(Path.of(export), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report), StandardOpenOption.CREATE_NEW);
        assertThat(scenarios).hasSize(40); assertThat(critical).isZero();
        System.out.println("Context evaluation: scenarios=" + java.util.stream.StreamSupport.stream(scenarios.spliterator(), false).filter(s -> s.path("exact").asBoolean()).count()
                + "/40; turns=" + java.util.stream.StreamSupport.stream(observations.spliterator(), false).filter(s -> s.path("exact").asBoolean()).count() + "/" + observations.size());
    }
    static ObjectNode stateCriteria(ConversationState state) {
        var result = JSON.createObjectNode();
        if (state != null) state.criteria().slots().forEach((k,v) -> { var slot = result.putObject(k).put("origin", v.origin().name()); slot.set("value", v.value()); });
        return result;
    }
}
