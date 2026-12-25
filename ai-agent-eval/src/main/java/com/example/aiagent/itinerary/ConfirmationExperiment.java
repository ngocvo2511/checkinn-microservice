package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryExperiment.Setting;
import com.example.aiagent.itinerary.ItineraryInstance.Purpose;
import com.example.aiagent.itinerary.PlanningProblem.Window;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * The runs of {@code Docs/itinerary/CONFIRMATION_PROTOCOL.md}.
 * Usage: {@code ConfirmationExperiment <confirm|sensitivity> <new csv> <threads> <instances>...}.
 */
public final class ConfirmationExperiment {

    static final int SEEDS = 30;
    private static final int SENSITIVITY_SEEDS = 10;
    private static final int LONG_RUNS = 3;
    private static final int LONG_EVALUATIONS = 300_000;
    private static final String HEADER = "setting,instance,area,sights,days,method,seed,evaluations,fitness,visited,travel_minutes,wait_minutes,missed_meals,valid,millis,schedule";

    /** One planning input with everything the sensitivity analysis varies. */
    record Variant(List<PlanningProblem.Day> days, List<PlanningPlace> sights, TravelMatrix matrix, Pace pace, boolean meals, Set<Theme> interests, PlannerWeights weights) {

        static Variant of(ItineraryInstance i) {
            var days = i.days().stream().map(d -> new PlanningProblem.Day(LocalDate.parse(d.date()), d.start(), d.end())).toList();
            return new Variant(days, i.sights(), i.matrix(), i.pace(), true, i.interests(), PlannerWeights.DEFAULT);
        }

        PlanningProblem problem(ItineraryInstance i) {
            return ItineraryService.problem(days, sights, i.dining(), matrix, pace, meals, interests, Set.of(), weights);
        }

        Variant pace(Pace value) {
            return new Variant(days, sights, matrix, value, meals, interests, weights);
        }

        Variant interests(Set<Theme> value) {
            return new Variant(days, sights, matrix, pace, meals, value, weights);
        }

        Variant weights(PlannerWeights value) {
            return new Variant(days, sights, matrix, pace, meals, interests, value);
        }

        Variant withoutMeals() {
            return new Variant(days, sights, matrix, pace, false, interests, weights);
        }

        Variant shiftDays(int count) {
            return new Variant(days.stream().map(d -> new PlanningProblem.Day(d.date().plusDays(count), d.start(), d.end())).toList(), sights, matrix, pace, meals, interests, weights);
        }

        Variant travelTimes(double factor) {
            int n = matrix.minutes().length;
            var minutes = new int[n][n];
            for (int a = 0; a < n; a++) for (int b = 0; b < n; b++) minutes[a][b] = (int) Math.ceil(matrix.minutes()[a][b] * factor);
            return new Variant(days, sights, new TravelMatrix(minutes, matrix.kilometers(), matrix.estimated()), pace, meals, interests, weights);
        }

        Variant visitTimes(double factor) {
            return sights(p -> copy(p, (int) Math.round(p.visitMinutes() * factor), p.hours()));
        }

        Variant narrowAssumedHours(int minutes) {
            return sights(p -> p.hoursRecorded() ? p : copy(p, p.visitMinutes(), p.hours().stream()
                    .map(day -> day.stream().map(w -> new Window(w.open() + minutes, w.close() - minutes)).filter(w -> w.open() < w.close()).toList()).toList()));
        }

        private Variant sights(UnaryOperator<PlanningPlace> change) {
            return new Variant(days, sights.stream().map(change).toList(), matrix, pace, meals, interests, weights);
        }

        private static PlanningPlace copy(PlanningPlace p, int visitMinutes, List<List<Window>> hours) {
            return new PlanningPlace(p.id(), p.name(), p.category(), p.theme(), p.latitude(), p.longitude(), p.priority(), visitMinutes, p.hoursRecorded(),
                    p.coverImageUrl(), p.descriptionUrl(), hours);
        }
    }

    private ConfirmationExperiment() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 4) throw new IllegalArgumentException("Usage: <confirm|sensitivity> <new csv> <threads> <instances>...");
        Path output = Path.of(args[1]);
        if (Files.exists(output)) throw new IllegalArgumentException("Results are never overwritten: " + output);
        var instances = new ArrayList<ItineraryInstance>();
        for (int i = 3; i < args.length; i++) instances.addAll(ItineraryInstance.load(Path.of(args[i])));
        var runs = switch (args[0]) {
            case "confirm" -> confirmation(instances, SEEDS, LONG_EVALUATIONS);
            case "sensitivity" -> sensitivity(instances, SENSITIVITY_SEEDS);
            default -> throw new IllegalArgumentException("Unknown experiment: " + args[0]);
        };
        Files.write(output, run(runs, Integer.parseInt(args[2])));
        System.out.println(runs.size() + " tasks -> " + output);
    }

    static List<String> run(List<Callable<List<String>>> tasks, int threads) throws Exception {
        try (var pool = Executors.newFixedThreadPool(threads)) {
            var rows = new ArrayList<String>();
            rows.add(HEADER);
            for (var done : pool.invokeAll(tasks)) rows.addAll(done.get());
            return rows;
        }
    }

    static List<Callable<List<String>>> confirmation(List<ItineraryInstance> instances, int seeds, int longEvaluations) {
        var tasks = new ArrayList<Callable<List<String>>>();
        for (var setting : Map.of("SERVICE", Setting.SERVICE, "EQUAL", Setting.EQUAL).entrySet().stream().sorted(Map.Entry.<String, Setting>comparingByKey().reversed()).toList()) {
            for (var instance : instances) {
                if (instance.purpose() != Purpose.CONFIRMATION) continue;
                var problem = setting.getValue().problem(instance);
                var runner = new Runner(setting.getKey(), instance, problem, true);
                tasks.add(runner::baselines);
                for (int s = 1; s <= seeds; s++) {
                    long seed = s;
                    tasks.add(() -> runner.searches(seed));
                }
                for (int s = 1; s <= LONG_RUNS; s++) {
                    long seed = s;
                    tasks.add(() -> List.of(runner.timed("LONG_SEARCH", seed, longEvaluations, () -> SearchBaselines.localSearch(problem, longEvaluations, seed))));
                }
            }
        }
        return tasks;
    }

    static Map<String, UnaryOperator<Variant>> scenarios() {
        var base = PlannerWeights.DEFAULT;
        var scenarios = new LinkedHashMap<String, UnaryOperator<Variant>>();
        scenarios.put("BASE", v -> v);
        scenarios.put("PACE_3", v -> v.pace(Pace.RELAXED));
        scenarios.put("PACE_6", v -> v.pace(Pace.PACKED));
        scenarios.put("NO_INTERESTS", v -> v.interests(Set.of()));
        scenarios.put("OTHER_INTERESTS", v -> v.interests(Set.of(Theme.MUSEUM, Theme.RELIGIOUS)));
        scenarios.put("SATURDAY", v -> v.shiftDays(5));
        scenarios.put("VISITS_SHORTER", v -> v.visitTimes(0.75));
        scenarios.put("VISITS_LONGER", v -> v.visitTimes(1.25));
        scenarios.put("SLOW_TRAFFIC", v -> v.travelTimes(1.5));
        scenarios.put("NARROW_HOURS", v -> v.narrowAssumedHours(60));
        scenarios.put("NO_MEALS", Variant::withoutMeals);
        scenarios.put("TIME_WEIGHT_HALF", v -> v.weights(new PlannerWeights(base.visit(), base.priority(), base.interest(), 0.5, 0.5)));
        scenarios.put("TIME_WEIGHT_DOUBLE", v -> v.weights(new PlannerWeights(base.visit(), base.priority(), base.interest(), 2, 2)));
        scenarios.put("NO_PRIORITY", v -> v.weights(new PlannerWeights(base.visit(), 0, base.interest(), base.travelMinute(), base.waitMinute())));
        scenarios.put("DOUBLE_PRIORITY", v -> v.weights(new PlannerWeights(base.visit(), 10, base.interest(), base.travelMinute(), base.waitMinute())));
        return scenarios;
    }

    static List<Callable<List<String>>> sensitivity(List<ItineraryInstance> instances, int seeds) {
        var tasks = new ArrayList<Callable<List<String>>>();
        for (var scenario : scenarios().entrySet()) {
            for (var instance : instances) {
                boolean independent = instance.purpose() == Purpose.CONFIRMATION || instance.purpose() == Purpose.COMPARISON && instance.requestedSights() == 20;
                if (!independent) continue;
                var problem = scenario.getValue().apply(Variant.of(instance)).problem(instance);
                var runner = new Runner(scenario.getKey(), instance, problem, false);
                tasks.add(runner::baselines);
                for (int s = 1; s <= seeds; s++) {
                    long seed = s;
                    tasks.add(() -> runner.searches(seed));
                }
            }
        }
        return tasks;
    }

    private record Runner(String setting, ItineraryInstance instance, PlanningProblem problem, boolean keepSchedule) {

        private interface Planner {
            Schedule plan();
        }

        List<String> baselines() {
            return List.of(timed("GREEDY", 0, 1, () -> GreedyPlanner.plan(problem)), timed("GREEDY_SCORED", 0, 1, () -> ScoredGreedyPlanner.plan(problem)));
        }

        /** Each search gets the budget the genetic run with the same start and seed has used. */
        List<String> searches(long seed) {
            var rows = new ArrayList<String>();
            int fromRandom = genetic(rows, "GA_RANDOM_START", seed, false);
            int fromGreedy = genetic(rows, "GA_GREEDY_START", seed, true);
            rows.add(timed("RANDOM_SEARCH", seed, fromRandom, () -> SearchBaselines.randomSearch(problem, fromRandom, seed)));
            rows.add(timed("LOCAL_SEARCH", seed, fromGreedy, () -> SearchBaselines.localSearch(problem, fromGreedy, seed)));
            return rows;
        }

        private int genetic(List<String> rows, String method, long seed, boolean greedyStart) {
            long started = System.nanoTime();
            var result = GeneticPlanner.plan(problem, ItineraryExperiment.defaults(), seed, greedyStart);
            double millis = (System.nanoTime() - started) / 1e6;
            if (result.timeLimited()) throw new IllegalStateException("Time limit reached: " + instance.name());
            int evaluations = SearchBaselines.evaluations(ItineraryExperiment.defaults(), result.generations());
            rows.add(row(method, seed, evaluations, result.schedule(), millis));
            return evaluations;
        }

        String timed(String method, long seed, int evaluations, Planner planner) {
            long started = System.nanoTime();
            var schedule = planner.plan();
            return row(method, seed, evaluations, schedule, (System.nanoTime() - started) / 1e6);
        }

        private String row(String method, long seed, int evaluations, Schedule schedule, double millis) {
            int missedMeals = schedule.days().stream().mapToInt(d -> d.missedMeals().size()).sum();
            return String.format(Locale.ROOT, "%s,%s,%s,%d,%d,%s,%d,%d,%.4f,%d,%d,%d,%d,%b,%.3f,%s", setting, instance.name(), instance.city(), problem.sights().size(),
                    problem.days().size(), method, seed, evaluations, schedule.fitness(problem), schedule.sightCount(), schedule.travelMinutes(), schedule.waitMinutes(),
                    missedMeals, ScheduleValidator.violations(problem, schedule).isEmpty(), millis, keepSchedule ? encoded(schedule) : "");
        }

        /** Days separated by {@code |}, stops by spaces, each {@code node@start-end}. */
        private static String encoded(Schedule schedule) {
            return schedule.days().stream().map(d -> d.stops().stream().map(s -> s.node() + "@" + s.start() + "-" + s.end()).collect(Collectors.joining(" ")))
                    .collect(Collectors.joining("|"));
        }
    }
}
