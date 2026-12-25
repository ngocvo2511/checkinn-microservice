package com.example.aiagent.itinerary;

import java.util.SplittableRandom;

/** Searches that spend the same number of decoded orders as a genetic run, to show what population and crossover add. */
final class SearchBaselines {

    /** Mirrors the elite count of {@link GeneticPlanner}: elites are carried over without being decoded again. */
    private static final int ELITES = 2;

    private SearchBaselines() {
    }

    static int evaluations(GeneticPlanner.Settings settings, int generations) {
        return settings.population() + generations * (settings.population() - ELITES);
    }

    static Schedule randomSearch(PlanningProblem problem, int evaluations, long seed) {
        var random = new SplittableRandom(seed);
        int[] order = identity(problem);
        Schedule best = null;
        double bestFitness = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < evaluations; i++) {
            shuffle(order, random);
            var candidate = ScheduleDecoder.decode(problem, order);
            double fitness = candidate.fitness(problem);
            if (fitness > bestFitness) {
                best = candidate;
                bestFitness = fitness;
            }
        }
        return best;
    }

    /** Starts from the Greedy order and applies the genetic mutations, keeping every step that is not worse. */
    static Schedule localSearch(PlanningProblem problem, int evaluations, long seed) {
        var random = new SplittableRandom(seed);
        int[] order = GreedyPlanner.order(problem);
        Schedule best = ScheduleDecoder.decode(problem, order);
        double bestFitness = best.fitness(problem);
        for (int i = 1; i < evaluations && order.length > 1; i++) {
            int[] neighbour = neighbour(order, random);
            var candidate = ScheduleDecoder.decode(problem, neighbour);
            double fitness = candidate.fitness(problem);
            if (fitness >= bestFitness) {
                order = neighbour;
                best = candidate;
                bestFitness = fitness;
            }
        }
        return best;
    }

    /** A copy changed by one randomly chosen genetic mutation. */
    static int[] neighbour(int[] order, SplittableRandom random) {
        int[] neighbour = order.clone();
        int a = random.nextInt(order.length);
        int b = random.nextInt(order.length);
        switch (random.nextInt(3)) {
            case 0 -> GeneticPlanner.swap(neighbour, a, b);
            case 1 -> GeneticPlanner.insert(neighbour, a, b);
            default -> GeneticPlanner.invert(neighbour, Math.min(a, b), Math.max(a, b));
        }
        return neighbour;
    }

    static int[] randomOrder(PlanningProblem problem, SplittableRandom random) {
        int[] order = identity(problem);
        shuffle(order, random);
        return order;
    }

    private static int[] identity(PlanningProblem problem) {
        int[] order = new int[problem.sights().size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        return order;
    }

    private static void shuffle(int[] order, SplittableRandom random) {
        for (int i = order.length - 1; i > 0; i--) GeneticPlanner.swap(order, i, random.nextInt(i + 1));
    }
}
