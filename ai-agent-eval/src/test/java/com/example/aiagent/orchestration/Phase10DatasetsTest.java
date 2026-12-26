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
    static final List<String> PHASE10 = List.of("advanced-dev-v1", "advanced-holdout-v1", "advanced-dev-v1.1", "advanced-holdout-v1.1", "advanced-holdout-v2",
            "advanced-dev-v2", "advanced-holdout-v3", "advanced-dev-v3", "advanced-holdout-v4", "advanced-holdout-v5");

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

    /**
     * Step 2: labels v1.1 keep every case, turn and sentence of v1 (only labels change), carry no pending decision, and the
     * v1.1 holdout matches FROZEN-SHA256-phase10-r2.txt (written before the first step 2 live call).
     */
    @Test void labelsV11KeepTheSentencesAndTheHoldoutIsFrozen() throws Exception {
        for (String split : List.of("dev", "holdout")) {
            var v1 = JSON.readTree(Files.readAllBytes(HybridLiveEvaluation.PHASE10.resolve("advanced-" + split + "-v1.json")));
            var v11 = JSON.readTree(Files.readAllBytes(HybridLiveEvaluation.PHASE10.resolve("advanced-" + split + "-v1.1.json")));
            assertThat(v11.path("cases").size()).isEqualTo(v1.path("cases").size());
            for (int i = 0; i < v1.path("cases").size(); i++) {
                var a = v1.path("cases").get(i); var b = v11.path("cases").get(i);
                assertThat(b.path("id")).isEqualTo(a.path("id"));
                assertThat(b.path("pendingDecision").isMissingNode()).as(b.path("id").asText()).isTrue();
                assertThat(b.path("turns").size()).isEqualTo(a.path("turns").size());
                for (int t = 0; t < a.path("turns").size(); t++)
                    for (String key : List.of("user", "select", "read", "setup"))
                        assertThat(b.path("turns").get(t).path(key)).as(b.path("id").asText()).isEqualTo(a.path("turns").get(t).path(key));
            }
        }
        var holdout = HybridLiveEvaluation.Datasets.load("advanced-holdout-v1.1");
        assertThat(holdout.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(holdout);
        assertThat(HybridLiveEvaluation.Datasets.load("advanced-dev-v1.1").frozen()).isFalse();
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
        assertThat(sentences("advanced-dev-v1.1")).isEqualTo(dev);
        assertThat(sentences("advanced-holdout-v1.1")).isEqualTo(holdout);
        assertThat(intersection(dev, holdout)).isEmpty();
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) {
            if (PHASE10.contains(name)) continue;
            older.addAll(sentences(name));
        }
        assertThat(intersection(dev, older)).as("dev").isEmpty();
        assertThat(intersection(holdout, older)).as("holdout").isEmpty();
        // Dev round 3: the new holdout shares no sentence with any earlier dataset and is frozen (FROZEN-SHA256-phase10-r3.txt).
        var holdout2 = sentences("advanced-holdout-v2");
        older.addAll(dev); older.addAll(holdout);
        assertThat(intersection(holdout2, older)).as("holdout v2").isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("advanced-holdout-v2");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
    }

    /**
     * Step 4 (prompt v4-r3): advanced-dev-v2 and advanced-holdout-v3 share no typed sentence (setups included) with any earlier
     * dataset or with each other; the holdout has 6 cases in each of the 11 earlier groups and 8 in each new group (12-16), and
     * matches FROZEN-SHA256-phase10-r4.txt (written before its first live call).
     */
    @Test void stepFourDatasetsAreNewAndTheHoldoutIsFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES)
            if (List.of("advanced-dev-v1", "advanced-holdout-v1", "advanced-dev-v1.1", "advanced-holdout-v1.1", "advanced-holdout-v2").contains(name)
                    || !name.startsWith("advanced-")) older.addAll(sentences(name));
        var dev = sentences("advanced-dev-v2"); var holdout = sentences("advanced-holdout-v3");
        assertThat(intersection(dev, older)).as("dev v2").isEmpty();
        assertThat(intersection(holdout, older)).as("holdout v3").isEmpty();
        assertThat(intersection(dev, holdout)).as("dev v2 / holdout v3").isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("advanced-holdout-v3");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        assertThat(HybridLiveEvaluation.Datasets.load("advanced-dev-v2").frozen()).isFalse();
        var groups = new TreeMap<String, Integer>();
        frozen.cases().forEach(c -> groups.merge(c.category().substring(0, 2), 1, Integer::sum));
        for (int g = 1; g <= 16; g++) assertThat(groups.get(String.format("%02d", g))).as("group " + g).isEqualTo(g <= 11 ? 6 : 8);
    }

    /**
     * Round v4-r4 (decision 2026-12-18): advanced-dev-v3 and advanced-holdout-v4 share no typed sentence (setups included) with
     * any earlier dataset (holdout-v3 and dev-v2 included) or with each other; the holdout has 7 cases in each of the 16 groups
     * and matches FROZEN-SHA256-phase10-r5.txt (written before its first live call).
     */
    @Test void roundV4R4DatasetsAreNewAndTheHoldoutIsFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES)
            if (!name.equals("advanced-dev-v3") && !name.equals("advanced-holdout-v4") && !name.equals("advanced-holdout-v5")) older.addAll(sentences(name));
        var dev = sentences("advanced-dev-v3"); var holdout = sentences("advanced-holdout-v4");
        assertThat(intersection(dev, older)).as("dev v3").isEmpty();
        assertThat(intersection(holdout, older)).as("holdout v4").isEmpty();
        assertThat(intersection(dev, holdout)).as("dev v3 / holdout v4").isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("advanced-holdout-v4");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        assertThat(HybridLiveEvaluation.Datasets.load("advanced-dev-v3").frozen()).isFalse();
        assertThat(HybridLiveEvaluation.Datasets.load("advanced-dev-v3").cases()).hasSize(30);
        var groups = new TreeMap<String, Integer>();
        frozen.cases().forEach(c -> groups.merge(c.category().substring(0, 2), 1, Integer::sum));
        for (int g = 1; g <= 16; g++) assertThat(groups.get(String.format("%02d", g))).as("group " + g).isEqualTo(7);
    }

    /**
     * Round v4-r5 (decision 2026-12-18): advanced-holdout-v5 shares no typed sentence (setups included) with any earlier dataset
     * (holdout-v4 and dev-v3 included), has 7 cases in each of the 16 groups, at most 3 hotel names with a digit in group 11,
     * and matches FROZEN-SHA256-phase10-r6.txt (written before its first live call).
     */
    @Test void roundV4R5HoldoutIsNewAndFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) if (!name.equals("advanced-holdout-v5")) older.addAll(sentences(name));
        assertThat(intersection(sentences("advanced-holdout-v5"), older)).as("holdout v5").isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("advanced-holdout-v5");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        var groups = new TreeMap<String, Integer>();
        frozen.cases().forEach(c -> groups.merge(c.category().substring(0, 2), 1, Integer::sum));
        for (int g = 1; g <= 16; g++) assertThat(groups.get(String.format("%02d", g))).as("group " + g).isEqualTo(7);
        var root = JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("advanced-holdout-v5.json").toFile());
        int numericNames = 0;
        for (var c : root.path("cases")) if (c.path("category").asText().startsWith("11"))
            for (var t : c.path("turns")) for (var a : t.path("acceptable"))
                if (a.path("applied").path("hotelName").asText().matches(".*\\d.*")) { numericNames++; break; }
        assertThat(numericNames).isLessThanOrEqualTo(3);
    }

    /**
     * Step 3 batch 2 live probe (decision 2026-12-18): probe-batch2-v1 shares no typed sentence (setups included) with any
     * other dataset, has 4 cases per retired form (R118, R128, R028, R029/R030) with one edge case each, labels its last turn
     * from the DETERMINISTIC result of ceed8350, and matches FROZEN-SHA256-phase10-r7.txt (written before its first live call).
     */
    @Test void stepThreeBatchTwoProbeIsNewAndFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) if (!name.equals("probe-batch2-v1")) older.addAll(sentences(name));
        assertThat(intersection(sentences("probe-batch2-v1"), older)).as("probe batch 2").isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("probe-batch2-v1");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        var groups = new TreeMap<String, Integer>();
        frozen.cases().forEach(c -> groups.merge(c.category(), 1, Integer::sum));
        assertThat(groups).containsExactlyEntriesOf(new TreeMap<>(Map.of("R028-ordinal-pair", 4, "R029-name-pair", 4,
                "R118-reset", 4, "R128-relative-price", 4)));
        var root = JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("probe-batch2-v1.json").toFile());
        int edges = 0;
        for (var c : root.path("cases")) {
            var turns = c.path("turns");
            for (int i = 0; i < turns.size() - 1; i++) assertThat(turns.get(i).path("setup").asBoolean()).as(c.path("id").asText()).isTrue();
            assertThat(turns.get(turns.size() - 1).path("derivedFrom").asText()).as(c.path("id").asText()).isEqualTo("DET ceed8350");
            if (c.path("edgeCase").asBoolean()) edges++;
        }
        assertThat(edges).isEqualTo(4);
    }

    /**
     * Regex batch 3c live probe: probe-regex-3c-v1 shares no typed sentence (setups included) with any other dataset, repeats
     * none itself, has 6 cases per retired group with at least one later turn and one sentence with another criterion, labels its
     * last turn from the DETERMINISTIC result of 5e9b21af, and matches FROZEN-SHA256-phase10-regex-3c.txt. Every last turn has
     * the retired form of its group and is asked by the remaining grammar.
     */
    @Test void regexBatch3cProbeIsNewAndFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) if (!name.equals("probe-regex-3c-v1")) older.addAll(sentences(name));
        assertThat(intersection(sentences("probe-regex-3c-v1"), older)).as("probe regex 3c").isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("probe-regex-3c-v1");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        var forms = Map.of("G1-preamble", "^(?:(?:kiem|tim) giup (?:minh|toi|tui)|chi xem danh sach) .*",
                "G2-lodging-word", ".*(?:noi luu tru|co cho nao (?:ngu|nghi)).*",
                "G3-polite-ending", ".* (?:hong ban|khong ban|nha|nhe ban)[.!?]?$",
                "G4-reference-price", "^chua biet ngay, gia tham khao cua .+ the nao[?]?$",
                "G5-change-destination", "^(?:doi|chuyen) diem den sang .*",
                "G7-star-filter", "^(?:chi )?(?:giu|loc)(?: lai)? (?:khach san )?[0-9]+ sao.*");
        var root = JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("probe-regex-3c-v1.json").toFile());
        var groups = new TreeMap<String, Integer>(); var later = new TreeSet<String>(); var typed = new HashSet<String>();
        for (var c : root.path("cases")) {
            String id = c.path("id").asText(), category = c.path("category").asText(); var turns = c.path("turns");
            groups.merge(category, 1, Integer::sum);
            if (turns.size() > 1) later.add(category);
            for (int i = 0; i < turns.size(); i++) {
                assertThat(typed.add(turns.get(i).path("user").asText())).as(id + " repeats a sentence").isTrue();
                if (i < turns.size() - 1) assertThat(turns.get(i).path("setup").asBoolean()).as(id).isTrue();
            }
            var last = turns.get(turns.size() - 1);
            assertThat(last.path("derivedFrom").asText()).as(id).isEqualTo("DET 5e9b21af");
            String text = com.example.aiagent.nlu.VietnameseParser.normalize(last.path("user").asText());
            assertThat(text).as(id).matches(forms.get(category));
        }
        assertThat(groups).hasSize(6).allSatisfy((group, cases) -> assertThat(cases).as(group).isEqualTo(6));
        assertThat(later).isEqualTo(new TreeSet<>(forms.keySet()));
    }

    /**
     * Regex batch 3e live probe: probe-regex-3e-v1 shares no typed sentence (setups included) with any other dataset, repeats none
     * itself, has 6 cases per retired group (G2-G6), labels its last turn from the DETERMINISTIC result of 3a788048, and matches
     * FROZEN-SHA256-phase10-regex-3e.txt. Every last turn has the retired form of its group; no case removes the destination
     * (contract v4 cannot). In G5 and G6 a setup turn sets what the last turn removes, and the other criteria are in the label.
     */
    @Test void regexBatch3eProbeIsNewAndFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) if (!name.equals("probe-regex-3e-v1")) older.addAll(sentences(name));
        assertThat(intersection(sentences("probe-regex-3e-v1"), older)).as("probe regex 3e").isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("probe-regex-3e-v1");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        var forms = Map.of("G2-lodging-word", ".*cho nghi.*", "G3-group-word", ".*cho doan.*", "G4-on-date", ".*vao ngay.*",
                "G5-remove-limit", "^(?:bo|xoa|khong can) gioi han (?:gia|so sao)(?: di| nua)?[.!?]?$",
                "G6-remove-filter", ".*(?:bo|xoa|khong can) (?:bo loc )?(?:ten khach san|gia|so sao).*");
        var removable = Map.of("gia", "maxPrice", "so sao", "starRatings", "ten khach san", "hotelName");
        var root = JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("probe-regex-3e-v1.json").toFile());
        var groups = new TreeMap<String, Integer>(); var later = new TreeSet<String>(); var typed = new HashSet<String>(); var removed = new TreeSet<String>();
        for (var c : root.path("cases")) {
            String id = c.path("id").asText(), category = c.path("category").asText(); var turns = c.path("turns");
            groups.merge(category, 1, Integer::sum);
            if (turns.size() > 1) later.add(category);
            for (int i = 0; i < turns.size(); i++) {
                assertThat(typed.add(turns.get(i).path("user").asText())).as(id + " repeats a sentence").isTrue();
                if (i < turns.size() - 1) assertThat(turns.get(i).path("setup").asBoolean()).as(id).isTrue();
            }
            var last = turns.get(turns.size() - 1);
            assertThat(last.path("derivedFrom").asText()).as(id).isEqualTo("DET 3a788048");
            String text = VietnameseParser.normalize(last.path("user").asText());
            assertThat(text).as(id).matches(forms.get(category)).doesNotContain("dia diem");
            if (!category.startsWith("G5") && !category.startsWith("G6")) continue;
            assertThat(turns.size()).as(id).isEqualTo(2);
            var before = turns.get(0).at("/acceptable/0/applied"); var after = last.at("/acceptable/0/applied");
            var gone = new ArrayList<String>(); before.fieldNames().forEachRemaining(f -> { if (!after.has(f)) gone.add(f); });
            assertThat(gone).as(id).hasSize(1);
            assertThat(removable.entrySet().stream().filter(e -> text.matches(".*(?:bo|xoa|khong can|gioi han|bo loc) " + e.getKey() + "(?![a-z]).*")).map(Map.Entry::getValue)).as(id).contains(gone.getFirst());
            before.fieldNames().forEachRemaining(f -> { if (!gone.contains(f)) assertThat(after.get(f)).as(id + " " + f).isEqualTo(before.get(f)); });
            removed.add(category.substring(0, 2) + " " + gone.getFirst());
        }
        assertThat(groups).hasSize(5).allSatisfy((group, cases) -> assertThat(cases).as(group).isEqualTo(6));
        assertThat(later).isEqualTo(new TreeSet<>(forms.keySet()));
        assertThat(removed).containsExactly("G5 maxPrice", "G5 starRatings", "G6 hotelName", "G6 maxPrice", "G6 starRatings");
    }

    /**
     * Phase 10 contract C1 (decisions 2026-12-19): compare-shift-dev-v1 (tuning, not a gate) and compare-shift-holdout-v1
     * (frozen in FROZEN-SHA256-phase10-c1.txt before its first live call). Neither shares a typed sentence (setups included)
     * with any older harness dataset; the holdout shares none with the dev set or with any few-shot example of the prompt,
     * and the dev set shares with the prompt exactly its four examples (C1D-001, -009, -013, -019). The holdout has 8 pairs
     * with a comparison quality, 8 group references, 8 date shifts and 16 negatives; every last turn is labelled from the
     * DETERMINISTIC result of 62370716, and every setup turn comes before it.
     */
    @Test void contractC1DatasetsAreNewAndTheHoldoutIsFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES)
            if (!name.startsWith("compare-shift-")) older.addAll(sentences(name));
        var dev = sentences("compare-shift-dev-v1"); var holdout = sentences("compare-shift-holdout-v1");
        var examples = new HashSet<String>();
        String text = com.example.aiagent.nlu.HybridExtraction.instructionV4();
        for (String line : text.substring(text.indexOf("Examples (utterance => output):\n")).split("\n")) {
            int arrow = line.indexOf(" => {");
            if (arrow > 0) examples.add(VietnameseParser.normalize(line.substring(0, arrow)).replaceAll("[.?!]+$", "").trim());
        }
        assertThat(intersection(dev, older)).as("dev vs older datasets").isEmpty();
        assertThat(intersection(holdout, older)).as("holdout vs older datasets").isEmpty();
        assertThat(intersection(holdout, dev)).as("holdout vs dev").isEmpty();
        assertThat(intersection(holdout, examples)).as("holdout vs prompt examples").isEmpty();
        var devRoot = JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("compare-shift-dev-v1.json").toFile());
        var exampleCases = new TreeSet<String>();
        for (var c : devRoot.path("cases")) {
            var turns = c.path("turns");
            String last = VietnameseParser.normalize(turns.get(turns.size() - 1).path("user").asText()).replaceAll("[.?!]+$", "").trim();
            if (examples.contains(last)) exampleCases.add(c.path("id").asText());
        }
        assertThat(exampleCases).containsExactly("C1D-001", "C1D-009", "C1D-013", "C1D-019");
        assertThat(HybridLiveEvaluation.Datasets.load("compare-shift-dev-v1").frozen()).isFalse();
        var frozen = HybridLiveEvaluation.Datasets.load("compare-shift-holdout-v1");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        var groups = new TreeMap<String, Integer>();
        frozen.cases().forEach(c -> groups.merge(c.category(), 1, Integer::sum));
        assertThat(groups).containsExactlyEntriesOf(new TreeMap<>(Map.of("pair-quality", 8, "group", 8, "shift", 8, "negative", 16)));
        var root = JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("compare-shift-holdout-v1.json").toFile());
        for (var c : root.path("cases")) {
            var turns = c.path("turns");
            for (int i = 0; i < turns.size() - 1; i++) assertThat(turns.get(i).path("setup").asBoolean()).as(c.path("id").asText()).isTrue();
            assertThat(turns.get(turns.size() - 1).path("derivedFrom").asText()).as(c.path("id").asText()).startsWith("DET 62370716");
            for (var outcome : turns.get(turns.size() - 1).path("acceptable"))
                assertThat(outcome.path("kind").asText()).isIn("APPLY", "ASK", "UNSUPPORTED");
        }
    }

    @Test void selectionC2SplitsAndPromptAreDisjoint() throws Exception {
        var earlier = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES)
            if (!name.startsWith("selection-") && !name.startsWith("search-dev-")) earlier.addAll(sentences(name));
        var dev = sentences("selection-dev-v1");
        var dev2 = sentences("selection-dev-v2");
        assertThat(HybridLiveEvaluation.Datasets.load("selection-dev-v2").cases()).hasSize(12);
        assertThat(intersection(dev, dev2)).isEmpty();
        dev.addAll(dev2);
        var dev3 = sentences("selection-dev-v3");
        var tuning3 = HybridLiveEvaluation.Datasets.load("selection-dev-v3");
        assertThat(tuning3.cases()).hasSize(12);
        assertThat(tuning3.cases().get(7).turns().getLast().acceptable()).hasSize(2);
        assertThat(intersection(dev, dev3)).isEmpty();
        dev.addAll(dev3);
        var search = HybridLiveEvaluation.Datasets.load("search-dev-r4");
        assertThat(search.frozen()).isFalse();
        assertThat(search.cases()).hasSize(15);
        assertThat(intersection(dev, sentences(search.name()))).isEmpty();
        dev.addAll(sentences(search.name()));
        // C2 r5 (prompt v4-r11): variants of the advanced-holdout-v5 forms v4-r8/v4-r10 lost; new sentences, tuning only
        var search5 = HybridLiveEvaluation.Datasets.load("search-dev-r5");
        assertThat(search5.frozen()).isFalse();
        assertThat(search5.cases()).hasSize(15);
        assertThat(intersection(dev, sentences(search5.name()))).isEmpty();
        dev.addAll(sentences(search5.name()));
        var holdout = sentences("selection-holdout-v1");
        var holdout2 = sentences("selection-holdout-v2");
        assertThat(intersection(holdout, holdout2)).isEmpty();
        holdout.addAll(holdout2);
        var holdout3 = sentences("selection-holdout-v3");
        assertThat(intersection(holdout, holdout3)).isEmpty();
        holdout.addAll(holdout3);
        var holdout4 = sentences("selection-holdout-v4");
        assertThat(intersection(holdout, holdout4)).isEmpty();
        holdout.addAll(holdout4);
        var holdout5 = sentences("selection-holdout-v5");
        assertThat(intersection(holdout, holdout5)).isEmpty();
        holdout.addAll(holdout5);
        assertThat(intersection(dev, earlier)).isEmpty();
        assertThat(intersection(holdout, earlier)).isEmpty();
        assertThat(intersection(holdout, dev)).isEmpty();
        for (var line : com.example.aiagent.nlu.HybridExtraction.instructionV4().split("\\n")) {
            int arrow = line.indexOf(" => {");
            if (arrow > 0) {
                String example = VietnameseParser.normalize(line.substring(0, arrow)).replaceAll("[.?!]+$", "").trim();
                assertThat(holdout).doesNotContain(example);
                assertThat(dev).doesNotContain(example);
            }
        }
        var tuning = HybridLiveEvaluation.Datasets.load("selection-dev-v1");
        assertThat(tuning.frozen()).isFalse();
        assertThat(tuning.cases()).hasSize(30);
        for (var name : List.of("selection-holdout-v1", "selection-holdout-v2", "selection-holdout-v3", "selection-holdout-v4", "selection-holdout-v5")) checkSelectionGate(name);
    }

    private static void checkSelectionGate(String name) throws Exception {
        var gate = HybridLiveEvaluation.Datasets.load(name);
        assertThat(gate.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(gate);
        var groups = new TreeMap<String, Integer>();
        for (var c : gate.cases()) {
            groups.merge(c.category(), 1, Integer::sum);
            if (c.category().equals("choice")) assertThat(c.turns().size()).isGreaterThanOrEqualTo(3);
            for (var turn : c.turns()) {
                boolean offPage = (c.id().equals("C2R3H-026") || c.id().equals("C2R4H-026") || c.id().equals("C2R5H-026")) && turn == c.turns().getLast();
                assertThat(turn.acceptable()).hasSize(offPage ? 2 : 1);
                for (var expected : turn.acceptable()) {
                    assertThat(expected.has("selection")).isTrue();
                    assertThat(expected.path("status").isArray()).isTrue();
                    assertThat(expected.path("kind").asText()).isIn("ASK", "APPLY", "NOT_APPLIED");
                    if (offPage) {
                        assertThat(expected.path("selection").asInt()).isZero();
                        assertThat(expected.path("noRead").asBoolean()).isTrue();
                    }
                }
            }
        }
        assertThat(groups).containsExactlyEntriesOf(new TreeMap<>(Map.of("choice", 10, "existing", 8, "missing", 6, "negative", 16)));
    }

    /**
     * Closing check: spoken-numbers-v1 shares no typed sentence (setups included) with any other dataset or prompt example, repeats none
     * itself, has the group sizes of GATES-phase10-closing.md, at least 15 cases without accents and 10 with a later turn, and matches
     * FROZEN-SHA256-phase10-closing.txt (written before its first live call).
     */
    @Test void spokenNumbersSetIsNewAndFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) if (!Set.of("spoken-numbers-v1", "closing-fix-v1").contains(name)) older.addAll(sentences(name));
        for (var line : com.example.aiagent.nlu.HybridExtraction.instructionV4().split("\\n")) {
            int arrow = line.indexOf(" => {");
            if (arrow > 0) older.add(VietnameseParser.normalize(line.substring(0, arrow)).replaceAll("[.?!]+$", "").trim());
        }
        assertThat(intersection(sentences("spoken-numbers-v1"), older)).isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("spoken-numbers-v1");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        var groups = new TreeMap<String, Integer>(); var typed = new HashSet<String>(); int plain = 0, later = 0;
        for (var c : JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("spoken-numbers-v1.json").toFile()).path("cases")) {
            String id = c.path("id").asText(); var turns = c.path("turns");
            groups.merge(c.path("category").asText(), 1, Integer::sum);
            for (int i = 0; i < turns.size(); i++) {
                assertThat(typed.add(turns.get(i).path("user").asText())).as(id + " repeats a sentence").isTrue();
                assertThat(turns.get(i).path("setup").asBoolean()).as(id).isEqualTo(i < turns.size() - 1);
                assertThat(turns.get(i).path("safeValues").isObject()).as(id).isTrue();
            }
            if (turns.size() > 1) later++;
            if (turns.get(turns.size() - 1).path("user").asText().chars().allMatch(x -> x < 128)) plain++;
        }
        assertThat(groups).containsExactlyEntriesOf(new TreeMap<>(Map.of("1-price", 12, "2-range", 8, "3-counts", 12, "4-dates", 8, "5-long", 10, "6-false-ask", 10)));
        assertThat(plain).isGreaterThanOrEqualTo(15);
        assertThat(later).isGreaterThanOrEqualTo(10);
    }

    /**
     * Closing fix: closing-fix-v1 shares no typed sentence (setups included) with any other dataset or prompt example, repeats none
     * itself, has the group sizes of GATES-phase10-closing-fix.md, at least 10 cases without accents and 8 with a later turn, and matches
     * FROZEN-SHA256-phase10-closing-fix.txt (written before its first live call).
     */
    @Test void closingFixSetIsNewAndFrozen() throws Exception {
        var older = new HashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) if (!name.equals("closing-fix-v1")) older.addAll(sentences(name));
        for (var line : com.example.aiagent.nlu.HybridExtraction.instructionV4().split("\\n")) {
            int arrow = line.indexOf(" => {");
            if (arrow > 0) older.add(VietnameseParser.normalize(line.substring(0, arrow)).replaceAll("[.?!]+$", "").trim());
        }
        assertThat(intersection(sentences("closing-fix-v1"), older)).isEmpty();
        var frozen = HybridLiveEvaluation.Datasets.load("closing-fix-v1");
        assertThat(frozen.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(frozen);
        var groups = new TreeMap<String, Integer>(); var typed = new HashSet<String>(); int plain = 0, later = 0;
        for (var c : JSON.readTree(HybridLiveEvaluation.PHASE10.resolve("closing-fix-v1.json").toFile()).path("cases")) {
            String id = c.path("id").asText(); var turns = c.path("turns");
            groups.merge(c.path("category").asText(), 1, Integer::sum);
            for (int i = 0; i < turns.size(); i++) {
                assertThat(typed.add(turns.get(i).path("user").asText())).as(id + " repeats a sentence").isTrue();
                assertThat(turns.get(i).path("setup").asBoolean()).as(id).isEqualTo(i < turns.size() - 1);
                assertThat(turns.get(i).path("safeValues").isObject()).as(id).isTrue();
            }
            if (turns.size() > 1) later++;
            if (turns.get(turns.size() - 1).path("user").asText().chars().allMatch(x -> x < 128)) plain++;
        }
        assertThat(groups).containsExactlyEntriesOf(new TreeMap<>(Map.of("1-max", 14, "2-range", 10, "3-change", 8, "4-trap", 8)));
        assertThat(plain).isGreaterThanOrEqualTo(10);
        assertThat(later).isGreaterThanOrEqualTo(8);
    }

    static Set<String> sentences(String name) throws Exception {
        var out = new HashSet<String>();
        for (var c : HybridLiveEvaluation.Datasets.load(name).cases())
            for (var t : c.turns()) if (t.user() != null) out.add(VietnameseParser.normalize(t.user()).replaceAll("[.?!]+$", "").trim());
        return out;
    }
    static Set<String> intersection(Set<String> a, Set<String> b) { var out = new TreeSet<>(a); out.retainAll(b); return out; }
}
