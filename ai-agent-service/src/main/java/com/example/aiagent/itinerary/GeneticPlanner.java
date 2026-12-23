package com.example.aiagent.itinerary;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SplittableRandom;

/** Genetic algorithm over visiting orders; the decoder guarantees that every individual is a valid schedule. */
public final class GeneticPlanner {

    public record Settings(int population, int generations, double mutationRate, int stagnationLimit, Duration timeLimit) {

        public static final Settings DEFAULT = new Settings(100, 200, 0.2, 50, Duration.ofSeconds(2));

        public Settings {
            if (population < 4 || generations < 1 || mutationRate < 0 || mutationRate > 1 || stagnationLimit < 1
                    || timeLimit == null || timeLimit.isNegative() || timeLimit.isZero()) {
                throw new IllegalArgumentException("Invalid genetic algorithm settings");
            }
        }
    }

    /** {@code timeLimited} means the wall clock ended the search, so another run may give another plan. */
    public record Result(Schedule schedule, double fitness, int generations, boolean timeLimited) {
    }

    private static final int ELITES = 2;
    private static final int TOURNAMENT = 3;

    private record Individual(int[] order, double fitness) {
    }

    private final PlanningProblem problem;
    private final Settings settings;
    private final SplittableRandom random;

    private GeneticPlanner(PlanningProblem problem, Settings settings, long seed) {
        this.problem = problem;
        this.settings = settings;
        this.random = new SplittableRandom(seed);
    }

    /** With {@code greedyStart} the result never scores below {@link GreedyPlanner}. */
    public static Result plan(PlanningProblem problem, Settings settings, long seed, boolean greedyStart) {
        return new GeneticPlanner(problem, settings, seed).run(greedyStart);
    }

    private Result run(boolean greedyStart) {
        long deadline = System.nanoTime() + settings.timeLimit().toNanos();
        List<Individual> population = new ArrayList<>(settings.population());
        if (greedyStart) {
            population.add(individual(GreedyPlanner.order(problem)));
            population.add(individual(GreedyPlanner.order(problem, true)));
        }
        boolean timeLimited = false;
        while (population.size() < settings.population()) {
            if (!population.isEmpty() && System.nanoTime() > deadline) {
                timeLimited = true;
                break;
            }
            population.add(individual(randomOrder()));
        }
        population.sort(BEST_FIRST);
        int generation = 0;
        int stagnant = 0;
        while (!timeLimited && generation < settings.generations() && stagnant < settings.stagnationLimit()) {
            List<Individual> next = new ArrayList<>(population.subList(0, Math.min(ELITES, population.size())));
            while (next.size() < settings.population()) {
                if (System.nanoTime() > deadline) {
                    timeLimited = true;
                    break;
                }
                int[] child = crossover(select(population).order(), select(population).order());
                if (random.nextDouble() < settings.mutationRate()) mutate(child);
                next.add(individual(child));
            }
            next.sort(BEST_FIRST);
            stagnant = next.getFirst().fitness() > population.getFirst().fitness() + 1e-9 ? 0 : stagnant + 1;
            population = next;
            generation++;
        }
        Individual best = population.getFirst();
        return new Result(ScheduleDecoder.decode(problem, best.order()), best.fitness(), generation, timeLimited);
    }

    private static final Comparator<Individual> BEST_FIRST = Comparator.comparingDouble(Individual::fitness).reversed();

    private Individual individual(int[] order) {
        return new Individual(order, ScheduleDecoder.decode(problem, order).fitness(problem));
    }

    private Individual select(List<Individual> population) {
        Individual best = population.get(random.nextInt(population.size()));
        for (int i = 1; i < TOURNAMENT; i++) {
            Individual other = population.get(random.nextInt(population.size()));
            if (other.fitness() > best.fitness()) best = other;
        }
        return best;
    }

    private int[] randomOrder() {
        int[] order = new int[problem.sights().size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        for (int i = order.length - 1; i > 0; i--) swap(order, i, random.nextInt(i + 1));
        return order;
    }

    private int[] crossover(int[] first, int[] second) {
        if (first.length < 2) return first.clone();
        int a = random.nextInt(first.length);
        int b = random.nextInt(first.length);
        return orderCrossover(first, second, Math.min(a, b), Math.max(a, b));
    }

    /** OX: keeps {@code first[from..to]} in place and fills the rest in the cyclic order of {@code second}. */
    static int[] orderCrossover(int[] first, int[] second, int from, int to) {
        int size = first.length;
        int[] child = new int[size];
        boolean[] taken = new boolean[size];
        for (int i = from; i <= to; i++) {
            child[i] = first[i];
            taken[first[i]] = true;
        }
        int write = (to + 1) % size;
        for (int i = 0; i < size; i++) {
            int gene = second[(to + 1 + i) % size];
            if (taken[gene]) continue;
            child[write] = gene;
            write = (write + 1) % size;
        }
        return child;
    }

    private void mutate(int[] order) {
        if (order.length < 2) return;
        int a = random.nextInt(order.length);
        int b = random.nextInt(order.length);
        switch (random.nextInt(3)) {
            case 0 -> swap(order, a, b);
            case 1 -> insert(order, a, b);
            default -> invert(order, Math.min(a, b), Math.max(a, b));
        }
    }

    static void swap(int[] order, int a, int b) {
        int gene = order[a];
        order[a] = order[b];
        order[b] = gene;
    }

    static void insert(int[] order, int from, int to) {
        int gene = order[from];
        if (from < to) System.arraycopy(order, from + 1, order, from, to - from);
        else System.arraycopy(order, to, order, to + 1, from - to);
        order[to] = gene;
    }

    static void invert(int[] order, int from, int to) {
        for (int a = from, b = to; a < b; a++, b--) swap(order, a, b);
    }
}
