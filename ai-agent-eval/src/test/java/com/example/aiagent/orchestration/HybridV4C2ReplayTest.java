package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "phase10.c2replay", matches = ".+")
class HybridV4C2ReplayTest {
    @Test void replayCompleteConversations() throws Exception {
        var mapper = new ObjectMapper();
        var harness = new HybridLiveEvaluation(new HybridLiveEvaluation.Context(name -> null, System::nanoTime,
                nanos -> { throw new AssertionError("No throttle in replay"); }, java.time.Clock.systemUTC(),
                System.out::println, Path.of(".local/offline-ledger"), Path.of(".local/offline-journals"),
                (agent, journals) -> { throw new AssertionError("Live provider forbidden"); }));
        harness.v3 = harness.v4 = true;
        var rows = new ArrayList<String>();
        rows.add("run\tcase\tturn\toldSelection\tnewSelection\toldStatus\tnewStatus\toldReads\tnewReads\trecordedCalls");
        int cases = 0, calls = 0;
        boolean p7 = false;
        try (var files = Files.walk(Path.of(System.getProperty("phase10.c2replay")))) {
            for (var manifest : files.filter(p -> p.endsWith("run.json")).sorted().toList()) {
                var dir = manifest.getParent();
                if (dir.endsWith("journals") || dir.getFileName().toString().endsWith("-dry")) continue;
                var run = mapper.readTree(manifest.toFile());
                var set = HybridLiveEvaluation.Datasets.load(run.path("dataset").asText());
                for (var c : set.cases()) {
                    var old = mapper.readTree(dir.resolve("cases/" + c.id() + ".r1.json").toFile()).path("turns");
                    var result = harness.runCase(set, c, AgentProperties.Nlu.HYBRID, null, null, 1, 1, old);
                    cases++;
                    boolean changed = false;
                    for (int i = 0; i < old.size(); i++) {
                        var before = old.get(i);
                        var after = result.turns().get(i).json();
                        calls += before.path("modelCalls").size();
                        changed |= !before.path("selection").equals(after.path("selection"));
                        if (changed || !before.path("status").equals(after.path("status"))
                                || !before.path("readHotelIds").equals(after.path("readHotelIds")))
                            rows.add(String.join("\t", dir.getFileName().toString(), c.id(), Integer.toString(i + 1),
                                    before.path("selection").toString(), after.path("selection").toString(),
                                    before.path("status").asText(), after.path("status").asText(),
                                    before.path("readHotelIds").toString(), after.path("readHotelIds").toString(),
                                    Integer.toString(before.path("modelCalls").size())));
                        if (c.id().equals("P7-053") && i == 1)
                            p7 = after.path("status").asText().equals("GROUNDED") && after.path("cardTypes").toString().contains("ROOM")
                                    && after.path("selection").path("type").asText().equals("HOTEL")
                                    && after.path("selection").path("hotelId").equals(before.path("cardsBeforeTurn").get(0));
                    }
                }
            }
        }
        Files.createDirectories(Path.of(".local"));
        Files.write(Path.of(".local/replay-c2.tsv"), rows);
        System.out.printf("Replay cases=%d recorded calls=%d rows=%d%n", cases, calls, rows.size() - 1);
        assertThat(p7).as("P7-053 reads rooms and selects hotel one").isTrue();
    }
}
