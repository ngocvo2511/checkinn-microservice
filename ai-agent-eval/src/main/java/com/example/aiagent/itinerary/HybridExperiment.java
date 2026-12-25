package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ConfirmationExperiment.Runner;
import com.example.aiagent.itinerary.ItineraryExperiment.Setting;
import com.example.aiagent.itinerary.ItineraryInstance.Purpose;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Exploratory trial of {@link HybridPlanner}. {@code grid} runs every setting on the first cities; {@code evaluate} runs
 * chosen settings on the areas the grid has not used.
 * Usage: {@code HybridExperiment <grid|evaluate> <new csv> <threads> <instances> [settings]...}.
 */
public final class HybridExperiment {

    private static final int GRID_SEEDS = 10;

    private HybridExperiment() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 4) throw new IllegalArgumentException("Usage: <grid|evaluate> <new csv> <threads> <instances> [settings]...");
        Path output = Path.of(args[1]);
        if (Files.exists(output)) throw new IllegalArgumentException("Results are never overwritten: " + output);
        var instances = ItineraryInstance.load(Path.of(args[3]));
        var chosen = Arrays.stream(args).skip(4).map(HybridPlanner.Settings::parse).toList();
        var tasks = switch (args[0]) {
            case "grid" -> tasks(instances.stream().filter(HybridExperiment::forGrid).toList(), grid(), GRID_SEEDS, false);
            case "evaluate" -> tasks(instances.stream().filter(i -> i.purpose() == Purpose.CONFIRMATION).toList(), chosen, ConfirmationExperiment.SEEDS, true);
            default -> throw new IllegalArgumentException("Unknown experiment: " + args[0]);
        };
        Files.write(output, ConfirmationExperiment.run(tasks, Integer.parseInt(args[2])));
        System.out.println(tasks.size() + " tasks -> " + output);
    }

    private static boolean forGrid(ItineraryInstance instance) {
        return (instance.purpose() == Purpose.TUNING || instance.purpose() == Purpose.COMPARISON) && instance.requestedSights() >= 20;
    }

    static List<HybridPlanner.Settings> grid() {
        var grid = new ArrayList<HybridPlanner.Settings>();
        for (boolean crossover : new boolean[]{true, false}) for (int population : new int[]{20, 50, 100})
            for (int refined : new int[]{1, 5, 20}) for (int steps : new int[]{10, 50, 200}) grid.add(new HybridPlanner.Settings(population, refined, steps, crossover));
        return grid;
    }

    /** An {@code evaluation} keeps the schedules for {@code verify.py} and adds runs that spend the whole budget of the genetic settings. */
    static List<Callable<List<String>>> tasks(List<ItineraryInstance> instances, List<HybridPlanner.Settings> settings, int seeds, boolean evaluation) {
        var tasks = new ArrayList<Callable<List<String>>>();
        for (var instance : instances) for (var setting : List.of(Setting.SERVICE, Setting.EQUAL)) {
            var problem = setting.problem(instance);
            var runner = new Runner(setting == Setting.SERVICE ? "SERVICE" : "EQUAL", instance, problem, evaluation);
            for (int s = 1; s <= seeds; s++) {
                long seed = s;
                tasks.add(() -> {
                    var rows = new ArrayList<String>();
                    int spent = runner.genetic(rows, "GA_GREEDY_START", seed, true);
                    searches(rows, runner, settings, seed, spent, "");
                    return rows;
                });
                if (evaluation) tasks.add(() -> {
                    var rows = new ArrayList<String>();
                    var whole = withoutStagnation();
                    int budget = SearchBaselines.evaluations(whole, whole.generations());
                    rows.add(runner.timed("GA_GREEDY_START_FULL", seed, budget, () -> GeneticPlanner.plan(problem, whole, seed, true).schedule()));
                    searches(rows, runner, settings, seed, budget, "_FULL");
                    return rows;
                });
            }
        }
        return tasks;
    }

    private static void searches(List<String> rows, Runner runner, List<HybridPlanner.Settings> settings, long seed, int budget, String suffix) {
        var problem = runner.problem();
        rows.add(runner.timed("LOCAL_SEARCH" + suffix, seed, budget, () -> SearchBaselines.localSearch(problem, budget, seed)));
        for (var s : settings) rows.add(runner.timed(s.label() + suffix, seed, budget, () -> HybridPlanner.plan(problem, s, budget, seed).schedule()));
    }

    /** Runs every generation, so an early stop cannot explain a difference. */
    private static GeneticPlanner.Settings withoutStagnation() {
        var d = ItineraryExperiment.defaults();
        return new GeneticPlanner.Settings(d.population(), d.generations(), d.mutationRate(), d.generations() + 1, d.timeLimit());
    }
}
