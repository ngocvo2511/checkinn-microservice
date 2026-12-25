package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryInstance.Purpose;
import com.example.aiagent.itinerary.PlanningProblem.Window;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.IntStream;

import static com.example.aiagent.itinerary.ItineraryExperimentTest.instance;
import static org.assertj.core.api.Assertions.assertThat;

class ConfirmationExperimentTest {

    @Test
    void searchesSpendTheBudgetOfTheGeneticRunAndAreReproducible() throws Exception {
        var instances = List.of(instance("a", Purpose.CONFIRMATION, 12, 1, 3), instance("ignored", Purpose.TUNING, 9, 1, 4));
        var first = ConfirmationExperiment.run(ConfirmationExperiment.confirmation(instances, 3, 2000), 3);
        var second = ConfirmationExperiment.run(ConfirmationExperiment.confirmation(instances, 3, 2000), 1);
        assertThat(quality(first)).isEqualTo(quality(second));

        var cells = first.stream().skip(1).map(r -> r.split(",", -1)).toList();
        assertThat(cells).hasSize(2 * (2 + 3 * 4 + 3)).allMatch(c -> c[13].equals("true") && c[1].equals("a"));
        for (String setting : List.of("SERVICE", "EQUAL")) for (String seed : List.of("1", "2", "3")) {
            assertThat(budget(cells, setting, "RANDOM_SEARCH", seed)).isEqualTo(budget(cells, setting, "GA_RANDOM_START", seed));
            assertThat(budget(cells, setting, "LOCAL_SEARCH", seed)).isEqualTo(budget(cells, setting, "GA_GREEDY_START", seed));
        }
    }

    private static List<String> quality(List<String> rows) {
        return rows.stream().map(r -> r.replaceFirst(",[0-9.]+,([^,]*)$", ",$1")).toList();
    }

    private static String budget(List<String[]> cells, String setting, String method, String seed) {
        return cells.stream().filter(c -> c[0].equals(setting) && c[5].equals(method) && c[6].equals(seed)).findFirst().orElseThrow()[7];
    }

    @Test
    void localSearchIsNeverWorseThanItsGreedyStart() {
        for (long seed = 1; seed <= 20; seed++) {
            var problem = instance("x", Purpose.COMPARISON, 14, 2, seed).problem(PlannerWeights.DEFAULT);
            var found = SearchBaselines.localSearch(problem, 500, seed);
            assertThat(found.fitness(problem)).isGreaterThanOrEqualTo(GreedyPlanner.plan(problem).fitness(problem));
            assertThat(ScheduleValidator.violations(problem, found)).isEmpty();
            assertThat(ScheduleValidator.violations(problem, SearchBaselines.randomSearch(problem, 50, seed))).isEmpty();
        }
    }

    @Test
    void chosenAreasShareNoSight() {
        var pool = instance("x", Purpose.COMPARISON, 40, 1, 9).sights();
        var found = new LinkedHashMap<String, List<PlanningPlace>>();
        found.put("small", pool.subList(0, 7));
        found.put("overlapped", pool.subList(5, 20));
        found.put("large", pool.subList(12, 34));
        found.put("tie", pool.subList(12, 34));

        var chosen = ConfirmationExporter.disjoint(found);

        assertThat(chosen.keySet()).containsExactly("large");
        found.put("overlapped", pool.subList(3, 20));
        chosen = ConfirmationExporter.disjoint(found);
        assertThat(chosen.keySet()).containsExactly("large", "overlapped");
        assertThat(chosen.values().stream().flatMap(List::stream).map(PlanningPlace::id)).doesNotHaveDuplicates().hasSize(31);
        assertThat(IntStream.of(8, 15, 16, 35, 60).map(ConfirmationExporter::days)).containsExactly(1, 1, 2, 4, 5);
    }

    @Test
    void sensitivityScenariosChangeOnlyTheirFactor() {
        var instance = instance("x", Purpose.CONFIRMATION, 10, 2, 5);
        var base = ConfirmationExperiment.Variant.of(instance).problem(instance);
        assertThat(base).usingRecursiveComparison().isEqualTo(instance.problem(PlannerWeights.DEFAULT));

        var scenarios = ConfirmationExperiment.scenarios();
        var slow = scenarios.get("SLOW_TRAFFIC").apply(ConfirmationExperiment.Variant.of(instance)).problem(instance);
        assertThat(slow.travel(1, 2)).isEqualTo((int) Math.ceil(base.travel(1, 2) * 1.5));
        assertThat(slow.sights()).isEqualTo(base.sights());

        var assumed = new PlanningPlace(null, "", "PARK", Theme.PARK, 0, 0, 1, 60, false, null, null, List.of(List.of(new Window(480, 1020)), List.of()));
        var narrowed = new ConfirmationExperiment.Variant(List.of(), List.of(assumed), null, Pace.BALANCED, true, null, null).narrowAssumedHours(60).sights().getFirst();
        assertThat(narrowed.hours()).containsExactly(List.of(new Window(540, 960)), List.of());
    }
}
