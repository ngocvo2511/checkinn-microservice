package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.VietnameseParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 1: the advanced-sentence datasets load in the live harness, the holdout matches the SHA-256 frozen in
 * FROZEN-SHA256-phase10.txt, and neither file shares a sentence with the other or with any earlier harness dataset.
 */
class Phase10DatasetsTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final List<String> PHASE10 = List.of("advanced-dev-v1", "advanced-holdout-v1");

    @Test void phase10DatasetsLoadAndOnlyTheHoldoutIsFrozen() throws Exception {
        var dev = HybridLiveEvaluation.Datasets.load("advanced-dev-v1");
        var holdout = HybridLiveEvaluation.Datasets.load("advanced-holdout-v1");
        assertThat(dev.frozen()).isFalse();
        assertThat(holdout.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(holdout);
        for (var dataset : List.of(dev, holdout)) {
            assertThat(dataset.cases()).as(dataset.name()).hasSizeBetween(80, 120);
            var categories = new TreeSet<String>();
            dataset.cases().forEach(c -> categories.add(c.category().substring(0, 2)));
            assertThat(categories).as(dataset.name()).containsExactly("01", "02", "03", "04", "05", "06", "07", "08", "09", "10", "11");
        }
    }

    @Test void everyTurnCarriesBestOutcomesAndSafeValuesAndEveryCaseAFixedToday() throws Exception {
        for (String name : PHASE10) {
            var root = JSON.readTree(Files.readAllBytes(HybridLiveEvaluation.PHASE10.resolve(name + ".json")));
            String today = root.path("clock").asText().substring(0, 10);
            for (var c : root.path("cases")) {
                assertThat(c.path("today").asText()).as(c.path("id").asText()).isEqualTo(today);
                for (var t : c.path("turns")) {
                    assertThat(t.path("acceptable").isArray() && t.path("acceptable").size() > 0).as(c.path("id").asText()).isTrue();
                    assertThat(t.path("safeValues").isObject()).as(c.path("id").asText()).isTrue();
                    for (var outcome : t.path("acceptable"))
                        assertThat(outcome.path("kind").asText()).isIn("APPLY", "PROPOSE", "ASK", "UNSUPPORTED");
                }
            }
        }
    }

    @Test void noSentenceIsSharedBetweenSplitsOrWithEarlierDatasets() throws Exception {
        var dev = sentences("advanced-dev-v1");
        var holdout = sentences("advanced-holdout-v1");
        assertThat(intersection(dev, holdout)).isEmpty();
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) {
            if (PHASE10.contains(name)) continue;
            older.addAll(sentences(name));
        }
        assertThat(intersection(dev, older)).as("dev").isEmpty();
        assertThat(intersection(holdout, older)).as("holdout").isEmpty();
    }

    static Set<String> sentences(String name) throws Exception {
        var out = new HashSet<String>();
        for (var c : HybridLiveEvaluation.Datasets.load(name).cases())
            for (var t : c.turns()) if (t.user() != null) out.add(VietnameseParser.normalize(t.user()).replaceAll("[.?!]+$", "").trim());
        return out;
    }
    static Set<String> intersection(Set<String> a, Set<String> b) { var out = new TreeSet<>(a); out.retainAll(b); return out; }
}
