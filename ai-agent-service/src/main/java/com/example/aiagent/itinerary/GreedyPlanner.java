package com.example.aiagent.itinerary;

import java.util.function.IntPredicate;

/** Baseline: from the current position, always go to the nearest sight that still fits. */
public final class GreedyPlanner {

    private GreedyPlanner() {
    }

    public static Schedule plan(PlanningProblem problem) {
        return ScheduleDecoder.decode(problem, order(problem));
    }

    /** The visiting order as a permutation of all sights; decoding it reproduces the greedy schedule. */
    public static int[] order(PlanningProblem problem) {
        return order(problem, false);
    }

    /** With {@code requiredFirst}, must-visit sights are placed before any other sight is considered. */
    static int[] order(PlanningProblem problem, boolean requiredFirst) {
        int count = problem.sights().size();
        boolean[] used = new boolean[problem.matrix().minutes().length];
        int[] order = new int[count];
        int filled = 0;
        for (int day = 0; day < problem.days().size(); day++) {
            DayRoute route = new DayRoute(problem, day, used);
            do {
                int sight;
                while ((sight = appendNearest(problem, route, used, requiredFirst)) >= 0) order[filled++] = sight;
            } while (route.serveNextMeal());
        }
        for (int sight = 0; sight < count; sight++) {
            if (!used[problem.sightNode(sight)]) order[filled++] = sight;
        }
        return order;
    }

    private static int appendNearest(PlanningProblem problem, DayRoute route, boolean[] used, boolean requiredFirst) {
        if (requiredFirst) {
            int sight = appendNearest(problem, route, used, i -> problem.sights().get(i).required());
            if (sight >= 0) return sight;
        }
        return appendNearest(problem, route, used, i -> true);
    }

    private static int appendNearest(PlanningProblem problem, DayRoute route, boolean[] used, IntPredicate eligible) {
        boolean[] rejected = new boolean[problem.sights().size()];
        while (!route.isFull()) {
            int nearest = -1;
            for (int sight = 0; sight < rejected.length; sight++) {
                int node = problem.sightNode(sight);
                if (rejected[sight] || used[node] || !eligible.test(sight)) continue;
                if (nearest < 0 || problem.travel(route.node(), node) < problem.travel(route.node(), problem.sightNode(nearest))) {
                    nearest = sight;
                }
            }
            if (nearest < 0) return -1;
            if (route.tryAppend(problem.sightNode(nearest))) return nearest;
            rejected[nearest] = true;
        }
        return -1;
    }
}
