package com.example.aiagent.itinerary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.SplittableRandom;

/** Memetic variant of {@link GeneticPlanner}: every generation also improves its best individuals by local search. */
final class HybridPlanner {

    /** {@code crossover} off breeds mutated copies only, which shows what recombination itself adds. */
    record Settings(int population, int refined, int steps, boolean crossover) {

        Settings {
            if (population < 4 || refined < 1 || steps < 1) throw new IllegalArgumentException("Invalid hybrid settings");
        }

        String label() {
            return (crossover ? "HYBRID" : "NO_CROSSOVER") + "_" + population + "_" + refined + "_" + steps;
        }

        static Settings parse(String label) {
            boolean crossover = label.startsWith("HYBRID_");
            if (!crossover && !label.startsWith("NO_CROSSOVER_")) throw new IllegalArgumentException("Unknown settings: " + label);
            var numbers = label.substring(crossover ? "HYBRID_".length() : "NO_CROSSOVER_".length()).split("_");
            return new Settings(Integer.parseInt(numbers[0]), Integer.parseInt(numbers[1]), Integer.parseInt(numbers[2]), crossover);
        }
    }

    record Result(Schedule schedule, int evaluations) {
    }

    private record Individual(int[] order, double fitness) {
    }

    private static final int ELITES = 2;
    private static final int TOURNAMENT = 3;
    private static final double MUTATION = GeneticPlanner.Settings.DEFAULT.mutationRate();
    private static final Comparator<Individual> BEST_FIRST = Comparator.comparingDouble(Individual::fitness).reversed();

    private final PlanningProblem problem;
    private final Settings settings;
    private final int budget;
    private final SplittableRandom random;
    private int used;

    private HybridPlanner(PlanningProblem problem, Settings settings, int budget, long seed) {
        this.problem = problem;
        this.settings = settings;
        this.budget = budget;
        this.random = new SplittableRandom(seed);
    }

    /** Starts from both Greedy orders, as the service does, and decodes exactly {@code evaluations} orders. */
    static Result plan(PlanningProblem problem, Settings settings, int evaluations, long seed) {
        if (evaluations < 2) throw new IllegalArgumentException("Both Greedy orders must fit in the budget");
        return new HybridPlanner(problem, settings, evaluations, seed).run();
    }

    private Result run() {
        List<Individual> population = new ArrayList<>(settings.population());
        population.add(individual(GreedyPlanner.order(problem)));
        population.add(individual(GreedyPlanner.order(problem, true)));
        while (population.size() < settings.population() && used < budget) {
            population.add(individual(SearchBaselines.randomOrder(problem, random)));
        }
        population.sort(BEST_FIRST);
        refine(population);
        while (used < budget) {
            List<Individual> next = new ArrayList<>(population.subList(0, Math.min(ELITES, population.size())));
            while (next.size() < settings.population() && used < budget) next.add(individual(child(population)));
            next.sort(BEST_FIRST);
            refine(next);
            population = next;
        }
        return new Result(ScheduleDecoder.decode(problem, population.getFirst().order()), used);
    }

    /** Skips individuals of equal fitness, which are mostly copies of one plan. */
    private void refine(List<Individual> population) {
        var seen = new HashSet<Double>();
        for (int i = 0; i < population.size() && seen.size() < settings.refined() && used < budget; i++) {
            if (seen.add(population.get(i).fitness())) population.set(i, improved(population.get(i)));
        }
        population.sort(BEST_FIRST);
    }

    private Individual improved(Individual current) {
        for (int step = 0; step < settings.steps() && used < budget; step++) {
            var neighbour = individual(SearchBaselines.neighbour(current.order(), random));
            if (neighbour.fitness() >= current.fitness()) current = neighbour;
        }
        return current;
    }

    private int[] child(List<Individual> population) {
        int[] first = select(population).order();
        if (!settings.crossover()) return SearchBaselines.neighbour(first, random);
        int[] second = select(population).order();
        int a = random.nextInt(first.length);
        int b = random.nextInt(first.length);
        int[] child = GeneticPlanner.orderCrossover(first, second, Math.min(a, b), Math.max(a, b));
        return random.nextDouble() < MUTATION ? SearchBaselines.neighbour(child, random) : child;
    }

    private Individual select(List<Individual> population) {
        Individual best = population.get(random.nextInt(population.size()));
        for (int i = 1; i < TOURNAMENT; i++) {
            Individual other = population.get(random.nextInt(population.size()));
            if (other.fitness() > best.fitness()) best = other;
        }
        return best;
    }

    private Individual individual(int[] order) {
        used++;
        return new Individual(order, ScheduleDecoder.decode(problem, order).fitness(problem));
    }
}
