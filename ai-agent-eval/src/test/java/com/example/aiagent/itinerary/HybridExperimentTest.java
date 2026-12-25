package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryInstance.Purpose;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.example.aiagent.itinerary.ItineraryExperimentTest.instance;
import static org.assertj.core.api.Assertions.assertThat;

class HybridExperimentTest {

    @Test
    void hybridSpendsExactlyItsBudgetAndIsNeverWorseThanEitherGreedyStart() {
        for (var settings : HybridExperiment.grid()) for (int budget : new int[]{2, 15, 777}) {
            var problem = instance("x", Purpose.COMPARISON, 14, 2, budget).problem(PlannerWeights.DEFAULT);
            var found = HybridPlanner.plan(problem, settings, budget, 7);
            assertThat(found.evaluations()).isEqualTo(budget);
            assertThat(ScheduleValidator.violations(problem, found.schedule())).isEmpty();
            for (boolean requiredFirst : new boolean[]{false, true}) {
                var greedy = ScheduleDecoder.decode(problem, GreedyPlanner.order(problem, requiredFirst));
                assertThat(found.schedule().fitness(problem)).isGreaterThanOrEqualTo(greedy.fitness(problem));
            }
            assertThat(HybridPlanner.plan(problem, settings, budget, 7).schedule()).isEqualTo(found.schedule());
        }
    }

    @Test
    void everyMethodGetsTheSameBudget() throws Exception {
        var settings = List.of(HybridPlanner.Settings.parse("HYBRID_20_5_10"), HybridPlanner.Settings.parse("NO_CROSSOVER_20_5_10"));
        assertThat(settings).extracting(HybridPlanner.Settings::label).containsExactly("HYBRID_20_5_10", "NO_CROSSOVER_20_5_10");
        var tasks = HybridExperiment.tasks(List.of(instance("a", Purpose.CONFIRMATION, 12, 1, 3)), settings, 2, true);

        for (var task : tasks) {
            var cells = task.call().stream().map(r -> r.split(",", -1)).toList();
            assertThat(cells).hasSize(4).allMatch(c -> c[13].equals("true")).extracting(c -> c[7]).containsOnly(cells.getFirst()[7]);
        }
        assertThat(tasks).hasSize(2 * 2 * 2);
    }
}
