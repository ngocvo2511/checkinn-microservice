package com.example.aiagent.itinerary;

import java.util.ArrayList;
import java.util.List;

/**
 * Stronger baseline, for experiments only: always go to the feasible sight with the highest score net of the travel and
 * waiting it adds, including the detour of a meal placed before it. The way back to the base is not counted.
 */
final class ScoredGreedyPlanner {

    private static final int MEAL = -1;

    private ScoredGreedyPlanner() {
    }

    static Schedule plan(PlanningProblem problem) {
        return ScheduleDecoder.decode(problem, order(problem));
    }

    /** A permutation of all sights; decoding it reproduces the greedy schedule. */
    static int[] order(PlanningProblem problem) {
        int count = problem.sights().size();
        boolean[] used = new boolean[problem.matrix().minutes().length];
        int[] order = new int[count];
        int filled = 0;
        for (int day = 0; day < problem.days().size(); day++) {
            boolean[] usedBefore = used.clone();
            var steps = new ArrayList<Integer>();
            var route = new DayRoute(problem, day, used);
            do {
                int sight;
                while ((sight = best(problem, day, usedBefore, steps)) >= 0) {
                    route.tryAppend(problem.sightNode(sight));
                    steps.add(sight);
                    order[filled++] = sight;
                }
                steps.add(MEAL);
            } while (route.serveNextMeal());
        }
        for (int sight = 0; sight < count; sight++) {
            if (!used[problem.sightNode(sight)]) order[filled++] = sight;
        }
        return order;
    }

    private static int best(PlanningProblem problem, int day, boolean[] usedBefore, List<Integer> steps) {
        double before = cost(problem, replay(problem, day, usedBefore, steps));
        int best = -1;
        double bestNet = Double.NEGATIVE_INFINITY;
        for (int sight = 0; sight < problem.sights().size(); sight++) {
            var trial = replay(problem, day, usedBefore, steps);
            if (!trial.tryAppend(problem.sightNode(sight))) continue;
            double net = problem.sights().get(sight).score() - (cost(problem, trial) - before);
            if (net > bestNet) {
                best = sight;
                bestNet = net;
            }
        }
        return best;
    }

    /** {@link DayRoute} cannot undo an append, so every trial rebuilds the day. */
    private static DayRoute replay(PlanningProblem problem, int day, boolean[] usedBefore, List<Integer> steps) {
        var route = new DayRoute(problem, day, usedBefore.clone());
        for (int step : steps) {
            if (step == MEAL) route.serveNextMeal();
            else route.tryAppend(problem.sightNode(step));
        }
        return route;
    }

    private static double cost(PlanningProblem problem, DayRoute route) {
        var weights = problem.weights();
        return route.finish().stops().stream()
                .mapToDouble(s -> weights.travelMinute() * s.travel() + weights.waitMinute() * s.waiting()).sum();
    }
}
