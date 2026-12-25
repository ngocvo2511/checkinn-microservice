package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryInstance.Purpose;
import com.example.aiagent.itinerary.PlanningProblem.Window;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItineraryExperimentTest {

    @TempDir
    Path directory;

    private static ItineraryInstance instance(String name, Purpose purpose, int sights, int days, long seed) {
        var random = new SplittableRandom(seed);
        var places = new ArrayList<PlanningPlace>();
        for (int i = 0; i < sights + 3; i++) {
            boolean dining = i >= sights;
            var hours = Collections.nCopies(7, List.of(random.nextInt(3) == 0 && !dining ? new Window(480, 690) : new Window(420, 1320)));
            places.add(new PlanningPlace(new UUID(seed, i), "Place " + i, dining ? "RESTAURANT" : "HISTORICAL", dining ? null : Theme.HISTORICAL,
                    random.nextInt(60), random.nextInt(60), random.nextInt(8), 60, true, null, null, hours));
        }
        int n = places.size() + 1;
        var minutes = new int[n][n];
        for (int i = 1; i < n; i++) for (int j = 0; j < i; j++) minutes[i][j] = minutes[j][i] = distance(places, i, j);
        var calendar = new ArrayList<ItineraryInstance.Day>();
        for (int i = 0; i < days; i++) calendar.add(new ItineraryInstance.Day("2027-01-1" + (1 + i), 480, 1260));
        return new ItineraryInstance(name, purpose, "Test", sights, calendar, Pace.BALANCED, Set.of(Theme.NATURE), places.subList(0, sights),
                places.subList(sights, sights + 3), new TravelMatrix(minutes, new double[n][n], new boolean[n][n]));
    }

    private static int distance(List<PlanningPlace> places, int i, int j) {
        double x = j == 0 ? 30 : places.get(j - 1).latitude();
        double y = j == 0 ? 30 : places.get(j - 1).longitude();
        return (int) Math.ceil(Math.hypot(places.get(i - 1).latitude() - x, places.get(i - 1).longitude() - y));
    }

    @Test
    void frozenInstancesReadBackUnchanged() throws Exception {
        var original = instance("a-08-2d", Purpose.EXACT, 8, 2, 1);
        ItineraryInstance.freeze(directory, List.of(original));
        var loaded = ItineraryInstance.load(directory).getFirst();
        assertThat(loaded.sights()).isEqualTo(original.sights());
        assertThat(loaded.dining()).isEqualTo(original.dining());
        assertThat(loaded.matrix().minutes()).isDeepEqualTo(original.matrix().minutes());
        assertThat(loaded.days()).isEqualTo(original.days());
    }

    @Test
    void aChangedUnlistedOrMissingFileStopsTheRun() throws Exception {
        ItineraryInstance.freeze(directory, List.of(instance("a-08-2d", Purpose.EXACT, 8, 2, 1)));
        Path file = directory.resolve("a-08-2d.json");
        byte[] content = Files.readAllBytes(file);
        content[content.length / 2] ^= 1;
        Files.write(file, content);
        assertThatThrownBy(() -> ItineraryInstance.load(directory)).isInstanceOf(IOException.class).hasMessageContaining("Checksum mismatch").hasMessageContaining("a-08-2d.json");
        content[content.length / 2] ^= 1;
        Files.write(file, content);
        Files.copy(file, directory.resolve("extra.json"));
        assertThatThrownBy(() -> ItineraryInstance.load(directory)).isInstanceOf(IOException.class).hasMessageContaining("extra.json");
        Files.delete(directory.resolve("extra.json"));
        Files.delete(file);
        assertThatThrownBy(() -> ItineraryInstance.load(directory)).isInstanceOf(IOException.class);
    }

    @Test
    void repeatedComparisonsDifferOnlyInTimeAndEveryRunIsValid() throws Exception {
        var instances = List.of(instance("a-12-2d", Purpose.COMPARISON, 12, 2, 3), instance("b-07-1d", Purpose.EXACT, 7, 1, 4));
        var first = ItineraryExperiment.run(ItineraryExperiment.comparison(instances, 3), 3);
        var second = ItineraryExperiment.run(ItineraryExperiment.comparison(instances, 3), 1);
        assertThat(quality(first)).isEqualTo(quality(second));
        assertThat(first.stream().skip(1)).allMatch(row -> row.split(",")[15].equals("true"));
        assertThat(first.stream().map(row -> row.split(",")[4]).distinct()).contains("GREEDY", "GA_RANDOM_START", "GA_GREEDY_START", "EXACT");
    }

    @Test
    void equalValueRunsAreReproducibleValidAndMayExceedThePace() throws Exception {
        var instances = List.of(instance("a-12-2d", Purpose.COMPARISON, 12, 2, 3), instance("b-07-1d", Purpose.EXACT, 7, 1, 4));
        var first = ItineraryExperiment.run(ItineraryExperiment.equalValue(instances, 3), 3);
        assertThat(quality(first)).isEqualTo(quality(ItineraryExperiment.run(ItineraryExperiment.equalValue(instances, 3), 1)));
        var cells = first.stream().skip(1).map(row -> row.split(",")).toList();
        assertThat(cells).allMatch(c -> c[15].equals("true"));
        assertThat(cells).as("sights beyond the pace cap").anyMatch(c -> Integer.parseInt(c[11]) > Integer.parseInt(c[3]) * Pace.BALANCED.sightsPerDay());
        assertThat(cells).allMatch(c -> Math.abs(Double.parseDouble(c[10]) - (30 * Integer.parseInt(c[11]) - Integer.parseInt(c[12]) - Integer.parseInt(c[13]))) < 1e-6);
        assertThat(cells.stream().map(c -> c[4]).distinct()).containsExactlyInAnyOrder("GREEDY", "GREEDY_SCORED", "GA_RANDOM_START", "GA_GREEDY_START", "EXACT");
    }

    @Test
    void scoredGreedyPrefersValueOverDistance() {
        // Nearest is place 0 (5 min, score 10); place 1 is 20 min away but nets 80.
        var minutes = new int[][]{{0, 5, 20}, {5, 0, 15}, {20, 15, 0}};
        var always = Collections.nCopies(7, List.of(new Window(0, 1440)));
        var sights = List.of(new PlanningProblem.Site("near", 60, always, 10, false), new PlanningProblem.Site("famous", 60, always, 100, false));
        var problem = new PlanningProblem(List.of(new PlanningProblem.Day(LocalDate.of(2027, 1, 11), 480, 1260)), sights, List.of(),
                new TravelMatrix(minutes, new double[3][3], new boolean[3][3]), 1, false, PlannerWeights.DEFAULT);

        assertThat(GreedyPlanner.order(problem)).containsExactly(0, 1);
        assertThat(ScoredGreedyPlanner.order(problem)).containsExactly(1, 0);
        assertThat(ScoredGreedyPlanner.plan(problem).fitness(problem)).isEqualTo(100 - 40);
    }

    @Test
    void scoredGreedyIsAlwaysValidAndDecodesToItsOwnOrder() {
        for (long seed = 1; seed <= 200; seed++) {
            var problem = instance("x", Purpose.COMPARISON, 14, 2, seed).problem(PlannerWeights.DEFAULT);
            var schedule = ScoredGreedyPlanner.plan(problem);
            var visited = schedule.days().stream().flatMap(d -> d.stops().stream()).filter(s -> s.meal() == null).map(s -> s.node() - 1).toList();
            var order = Arrays.stream(ScoredGreedyPlanner.order(problem)).boxed().toList();

            assertThat(ScheduleValidator.violations(problem, schedule)).as("seed " + seed).isEmpty();
            assertThat(order.subList(0, visited.size())).as("seed " + seed).isEqualTo(visited);
            assertThat(order).doesNotHaveDuplicates().hasSize(14);
        }
    }

    private static List<String> quality(List<String> rows) {
        return rows.stream().map(row -> row.substring(0, row.lastIndexOf(','))).toList();
    }

    @Test
    void enumerationIsNeverWorseThanAnyPlanner() {
        for (long seed = 1; seed <= 5; seed++) {
            var problem = instance("x", Purpose.EXACT, 6, 1, seed).problem(PlannerWeights.DEFAULT);
            double best = ItineraryExperiment.exact(problem).fitness(problem);
            assertThat(best).isGreaterThanOrEqualTo(GreedyPlanner.plan(problem).fitness(problem));
            assertThat(best).isGreaterThanOrEqualTo(ScoredGreedyPlanner.plan(problem).fitness(problem));
            assertThat(best).isGreaterThanOrEqualTo(GeneticPlanner.plan(problem, GeneticPlanner.Settings.DEFAULT, seed, true).fitness());
        }
    }
}
