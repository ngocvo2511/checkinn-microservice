package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryInstance.Purpose;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * Offline experiments over frozen instances. Usage: {@code ItineraryExperiment <tune|weights|compare|scored|equal> <instances> <new csv> [threads]}.
 * The time limit is off, so every quality column is reproducible.
 */
public final class ItineraryExperiment {

    static final int SEEDS = 30;
    private static final int TUNING_SEEDS = 10;
    private static final int GREEDY_REPEATS = 30;
    private static final Duration NO_LIMIT = Duration.ofMinutes(10);
    private static final String HEADER = "instance,city,sights,days,method,seed,population,generations,mutation,travel_weight,"
            + "fitness,visited,travel_minutes,wait_minutes,missed_meals,valid,generations_run,time_limited,millis";

    private static final PlannerWeights EQUAL_VALUE = new PlannerWeights(PlannerWeights.DEFAULT.visit(), 0, 0,
            PlannerWeights.DEFAULT.travelMinute(), PlannerWeights.DEFAULT.waitMinute());

    /** What an instance is planned for; {@code paceCap} off leaves opening hours and the day's length as the only limits. */
    record Setting(PlannerWeights weights, boolean paceCap) {

        static final Setting SERVICE = new Setting(PlannerWeights.DEFAULT, true);
        /** The outline's criteria only: every sight is worth the same, so plans differ in travel, waiting and sight count. */
        static final Setting EQUAL = new Setting(EQUAL_VALUE, false);

        PlanningProblem problem(ItineraryInstance instance) {
            var problem = instance.problem(weights);
            return paceCap ? problem : new PlanningProblem(problem.days(), problem.sights(), problem.dining(), problem.matrix(),
                    problem.sights().size(), problem.meals(), weights);
        }
    }

    private enum Baseline {
        GREEDY(GreedyPlanner::plan), GREEDY_SCORED(ScoredGreedyPlanner::plan);

        private final Function<PlanningProblem, Schedule> planner;

        Baseline(Function<PlanningProblem, Schedule> planner) {
            this.planner = planner;
        }
    }

    private ItineraryExperiment() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length > 4) throw new IllegalArgumentException("Usage: <tune|weights|compare|scored|equal> <instances> <new csv> [threads]");
        Path output = Path.of(args[2]);
        if (Files.exists(output)) throw new IllegalArgumentException("Results are never overwritten: " + output);
        var instances = ItineraryInstance.load(Path.of(args[1]));
        List<Callable<String>> runs = switch (args[0]) {
            case "tune" -> tuning(instances);
            case "weights" -> weights(instances);
            case "compare" -> comparison(instances, SEEDS);
            case "scored" -> scored(instances);
            case "equal" -> equalValue(instances, SEEDS);
            default -> throw new IllegalArgumentException("Unknown experiment: " + args[0]);
        };
        write(output, run(runs, args.length == 4 ? Integer.parseInt(args[3]) : 4));
    }

    static List<String> run(List<Callable<String>> runs, int threads) throws Exception {
        try (var pool = Executors.newFixedThreadPool(threads)) {
            var rows = new ArrayList<String>();
            rows.add(HEADER);
            for (var done : pool.invokeAll(runs)) rows.add(done.get());
            return rows;
        }
    }

    private static void write(Path output, List<String> rows) throws IOException {
        if (output.getParent() != null) Files.createDirectories(output.getParent());
        Files.write(output, rows);
        System.out.println(rows.size() - 1 + " runs -> " + output);
    }

    private static List<ItineraryInstance> only(List<ItineraryInstance> instances, Purpose purpose) {
        var chosen = instances.stream().filter(i -> i.purpose() == purpose).toList();
        if (chosen.isEmpty()) throw new IllegalArgumentException("No " + purpose + " instances");
        return chosen;
    }

    private static List<Callable<String>> tuning(List<ItineraryInstance> instances) {
        var runs = new ArrayList<Callable<String>>();
        for (var instance : only(instances, Purpose.TUNING)) {
            for (int population : new int[]{50, 100, 200}) for (int generations : new int[]{100, 200, 400}) for (double mutation : new double[]{0.05, 0.1, 0.2}) {
                var settings = new GeneticPlanner.Settings(population, generations, mutation, GeneticPlanner.Settings.DEFAULT.stagnationLimit(), NO_LIMIT);
                for (int seed = 1; seed <= TUNING_SEEDS; seed++) runs.add(genetic(instance, settings, Setting.SERVICE, seed, true));
            }
        }
        return runs;
    }

    private static List<Callable<String>> weights(List<ItineraryInstance> instances) {
        var runs = new ArrayList<Callable<String>>();
        var base = PlannerWeights.DEFAULT;
        for (var instance : only(instances, Purpose.TUNING)) {
            for (double minute : new double[]{0.25, 0.5, 1, 2}) {
                var weights = new PlannerWeights(base.visit(), base.priority(), base.interest(), minute, minute);
                for (int seed = 1; seed <= TUNING_SEEDS; seed++) runs.add(genetic(instance, defaults(), new Setting(weights, true), seed, true));
            }
        }
        return runs;
    }

    static List<Callable<String>> comparison(List<ItineraryInstance> instances, int seeds) {
        return runs(instances, Setting.SERVICE, List.of(Baseline.GREEDY), seeds);
    }

    /** Adds the stronger baseline to {@link #comparison} without repeating its runs. */
    static List<Callable<String>> scored(List<ItineraryInstance> instances) {
        var runs = new ArrayList<Callable<String>>();
        for (var instance : compared(instances)) addBaseline(runs, instance, Setting.SERVICE, Baseline.GREEDY_SCORED);
        return runs;
    }

    static List<Callable<String>> equalValue(List<ItineraryInstance> instances, int seeds) {
        return runs(instances, Setting.EQUAL, List.of(Baseline.values()), seeds);
    }

    private static List<ItineraryInstance> compared(List<ItineraryInstance> instances) {
        var chosen = new ArrayList<>(only(instances, Purpose.COMPARISON));
        chosen.addAll(only(instances, Purpose.EXACT));
        return chosen;
    }

    private static List<Callable<String>> runs(List<ItineraryInstance> instances, Setting setting, List<Baseline> baselines, int seeds) {
        var runs = new ArrayList<Callable<String>>();
        for (var instance : compared(instances)) {
            for (var baseline : baselines) addBaseline(runs, instance, setting, baseline);
            for (int seed = 1; seed <= seeds; seed++) runs.add(genetic(instance, defaults(), setting, seed, false));
            for (int seed = 1; seed <= seeds; seed++) runs.add(genetic(instance, defaults(), setting, seed, true));
        }
        for (var instance : only(instances, Purpose.EXACT)) runs.add(exact(instance, setting));
        return runs;
    }

    private static void addBaseline(List<Callable<String>> runs, ItineraryInstance instance, Setting setting, Baseline baseline) {
        for (int repeat = 1; repeat <= GREEDY_REPEATS; repeat++) runs.add(greedy(instance, setting, baseline, repeat));
    }

    private static GeneticPlanner.Settings defaults() {
        var chosen = GeneticPlanner.Settings.DEFAULT;
        return new GeneticPlanner.Settings(chosen.population(), chosen.generations(), chosen.mutationRate(), chosen.stagnationLimit(), NO_LIMIT);
    }

    private static Callable<String> genetic(ItineraryInstance instance, GeneticPlanner.Settings settings, Setting setting, int seed, boolean greedyStart) {
        return () -> {
            var problem = setting.problem(instance);
            long started = System.nanoTime();
            var result = GeneticPlanner.plan(problem, settings, seed, greedyStart);
            double millis = (System.nanoTime() - started) / 1e6;
            return row(instance, problem, greedyStart ? "GA_GREEDY_START" : "GA_RANDOM_START", seed,
                    settings.population() + "," + settings.generations() + "," + settings.mutationRate(), result.schedule(), result.generations(), result.timeLimited(), millis);
        };
    }

    private static Callable<String> greedy(ItineraryInstance instance, Setting setting, Baseline baseline, int repeat) {
        return () -> {
            var problem = setting.problem(instance);
            long started = System.nanoTime();
            var schedule = baseline.planner.apply(problem);
            return row(instance, problem, baseline.name(), repeat, ",,", schedule, 0, false, (System.nanoTime() - started) / 1e6);
        };
    }

    /** Best schedule over every visiting order, decoded the way both planners decode theirs. */
    private static Callable<String> exact(ItineraryInstance instance, Setting setting) {
        return () -> {
            var problem = setting.problem(instance);
            long started = System.nanoTime();
            var schedule = exact(problem);
            return row(instance, problem, "EXACT", 0, ",,", schedule, 0, false, (System.nanoTime() - started) / 1e6);
        };
    }

    static Schedule exact(PlanningProblem problem) {
        int size = problem.sights().size();
        if (size > 8) throw new IllegalArgumentException("Enumeration is limited to 8 sights");
        int[] order = new int[size];
        for (int i = 0; i < size; i++) order[i] = i;
        int[] turns = new int[size];
        Schedule best = ScheduleDecoder.decode(problem, order);
        double bestFitness = best.fitness(problem);
        for (int i = 0; i < size; ) {
            if (turns[i] >= i) {
                turns[i++] = 0;
                continue;
            }
            GeneticPlanner.swap(order, i % 2 == 0 ? 0 : turns[i], i);
            turns[i]++;
            i = 0;
            var candidate = ScheduleDecoder.decode(problem, order);
            double fitness = candidate.fitness(problem);
            if (fitness > bestFitness) {
                best = candidate;
                bestFitness = fitness;
            }
        }
        return best;
    }

    private static String row(ItineraryInstance instance, PlanningProblem problem, String method, int seed, String settings, Schedule schedule,
                              int generations, boolean timeLimited, double millis) {
        int missedMeals = schedule.days().stream().mapToInt(d -> d.missedMeals().size()).sum();
        return String.format(Locale.ROOT, "%s,%s,%d,%d,%s,%d,%s,%s,%.4f,%d,%d,%d,%d,%b,%d,%b,%.3f", instance.name(), instance.city(), instance.sights().size(),
                instance.days().size(), method, seed, settings, problem.weights().travelMinute(), schedule.fitness(problem), schedule.sightCount(),
                schedule.travelMinutes(), schedule.waitMinutes(), missedMeals, ScheduleValidator.violations(problem, schedule).isEmpty(), generations, timeLimited, millis);
    }
}
