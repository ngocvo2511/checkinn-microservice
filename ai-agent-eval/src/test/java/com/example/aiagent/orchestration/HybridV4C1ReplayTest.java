package com.example.aiagent.orchestration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Phase 10 contract C1, offline (0 requests): re-validates every recorded v4 model output (schema-valid calls under
 * {@code .local/}) with this branch's parser and validator, and lists each call whose validator verdict (kind, reason) changes:
 * the SORT safety net next to a valid compare, the group references and "thêm" in a date shift. The criteria before a turn are
 * rebuilt from the recorded values after the previous turn (as USER_PROVIDED), at the case's dataset clock. Reads local raw
 * output only and writes a TSV given by {@code -Dphase10.c1replay.out}; nothing raw is committed.
 * Run dirs: {@code -Dphase10.c1replay=dir1,dir2,...}.
 */
@EnabledIfSystemProperty(named = "phase10.c1replay", matches = ".+")
class HybridV4C1ReplayTest {
    static final ObjectMapper JSON = new ObjectMapper();

    @Test void replayValidatorOnRecordedRuns() throws Exception {
        var out = new ArrayList<String>();
        out.add("dataset\trunId\tcaseId\tturn\toldKind\toldReason\tnewKind\tnewReason\tinput\trawModelOutput");
        int calls = 0;
        for (String dir : System.getProperty("phase10.c1replay").split(",")) {
            Path run = Path.of(dir.strip());
            var manifest = JSON.readTree(run.resolve("run.json").toFile());
            String dataset = manifest.path("dataset").asText(), runId = manifest.path("runId").asText();
            var clocks = new HashMap<String, Instant>();
            for (var c : HybridLiveEvaluation.Datasets.load(dataset).cases()) clocks.put(c.id(), c.clock());
            try (var files = Files.list(run.resolve("cases"))) {
                for (Path file : files.sorted().toList()) {
                    var c = JSON.readTree(file.toFile());
                    String caseId = c.path("caseId").asText();
                    var at = Clock.fixed(clocks.get(caseId), ZoneOffset.UTC);
                    JsonNode previous = JSON.createObjectNode();
                    int index = 0;
                    for (var turn : c.path("turns")) {
                        index++;
                        var before = SearchCriteriaState.empty();
                        try { before = before.update(OrchestrationTest.patch(previous.toString(), SearchCriteriaState.Origin.USER_PROVIDED), at); }
                        catch (RuntimeException unbuildable) { before = SearchCriteriaState.empty(); }
                        for (var call : turn.path("modelCalls")) {
                            var old = call.path("validatorRecheck");
                            if (!old.path("schemaValid").asBoolean(false) || !call.path("rawModelOutput").isTextual()) continue;
                            calls++;
                            var now = HybridLiveEvaluation.recheckV4(call.path("rawModelOutput").asText(), turn.path("input").asText(), before, at);
                            if (now.path("kind").asText().equals(old.path("kind").asText()) && now.path("reason").asText().equals(old.path("reason").asText())) continue;
                            out.add(String.join("\t", dataset, runId, caseId, String.valueOf(index), old.path("kind").asText(), old.path("reason").asText(),
                                    now.path("kind").asText(), now.path("reason").asText(), turn.path("input").asText().replace('\t', ' '),
                                    call.path("rawModelOutput").asText().replaceAll("\\s+", " ")));
                        }
                        if (turn.path("appliedAfterTurn").isObject()) previous = turn.path("appliedAfterTurn");
                    }
                }
            }
        }
        Files.write(Path.of(System.getProperty("phase10.c1replay.out")), out, StandardCharsets.UTF_8);
        System.out.println("c1 replay calls=" + calls + " changed=" + (out.size() - 1));
    }
}
