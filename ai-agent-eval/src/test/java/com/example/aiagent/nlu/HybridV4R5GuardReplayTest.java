package com.example.aiagent.nlu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Rounds v4-r5 and v4-r6, offline (0 requests): replays guards A, B and C (v4-r6, {@code HOTEL_NAME_IS_DESTINATION}) on
 * model outputs already recorded under {@code .local/}.
 * A guard only adds a refusal, so a recorded turn changes exactly when its last extraction call was ACCEPTED under the old
 * validator and a guard now fires on the same sentence and draft; the turn then takes the DETERMINISTIC answer, read from
 * the same run's {@code deterministic.json}. Reads local raw output only and writes a TSV given by
 * {@code -Dphase10.replay.out}; nothing raw is committed. Run dirs: {@code -Dphase10.replay=dir1,dir2,...}.
 */
@EnabledIfSystemProperty(named = "phase10.replay", matches = ".+")
class HybridV4R5GuardReplayTest {
    static final ObjectMapper JSON = new ObjectMapper();

    @Test void replayGuardsOnRecordedRuns() throws Exception {
        var out = new ArrayList<String>();
        out.add("dataset\trunId\tcaseId\tturn\tguard\toldTurnCorrect\tdetStatus\tdetTurnCorrect\tinput");
        for (String dir : System.getProperty("phase10.replay").split(",")) {
            Path run = Path.of(dir.strip());
            var det = new HashMap<String, JsonNode>();
            for (var c : JSON.readTree(run.resolve("deterministic.json").toFile()).path("cases")) det.put(c.path("caseId").asText(), c);
            String runId = run.getFileName().toString(), dataset = runId.substring(runId.indexOf('-', 9) + 1);
            try (var files = Files.list(run.resolve("cases"))) {
                for (Path file : files.sorted().toList()) {
                    var c = JSON.readTree(file.toFile());
                    int index = 0;
                    for (var turn : c.path("turns")) {
                        index++;
                        JsonNode last = null;
                        for (var call : turn.path("modelCalls")) if (call.path("validatorRecheck").path("schemaValid").asBoolean(false)) last = call;
                        if (last == null || !"ACCEPTED".equals(last.path("validatorRecheck").path("kind").asText())) continue;
                        var draft = HybridExtraction.parseV4(last.path("rawModelOutput").asText());
                        String sentence = ExtractionValidator.normalize(PiiRedactor.redact(turn.path("input").asText()));
                        String guard = null;
                        var hotel = draft.slots().get("hotelName");
                        var city = draft.slots().get("cityName");
                        if (hotel != null && ExtractionValidator.numericHotelName(hotel.value().asText())) guard = "HOTEL_NAME_NUMERIC";
                        else if (hotel != null && ExtractionValidator.hotelNamePosition(hotel.value().asText(), sentence)
                                && ExtractionValidator.hotelNameIsDestination(hotel.value().asText(), city == null ? null : city.value().asText()))
                            guard = "HOTEL_NAME_IS_DESTINATION";
                        else if (ExtractionValidator.unreportedDestination(sentence, draft)) guard = "UNREPORTED_DESTINATION";
                        if (guard == null) continue;
                        var detTurn = det.get(c.path("caseId").asText()).path("turns").path(index - 1);
                        out.add(String.join("\t", dataset, runId, c.path("caseId").asText(), String.valueOf(index), guard,
                                String.valueOf(turn.path("correct").asBoolean()), detTurn.path("status").asText(),
                                String.valueOf(detTurn.path("correct").asBoolean()), turn.path("input").asText().replace('\t', ' ')));
                    }
                }
            }
        }
        Files.write(Path.of(System.getProperty("phase10.replay.out")), out, StandardCharsets.UTF_8);
        System.out.println("replay rows=" + (out.size() - 1));
    }
}
