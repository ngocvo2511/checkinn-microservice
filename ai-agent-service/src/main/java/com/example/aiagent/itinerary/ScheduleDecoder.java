package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.Schedule.DaySchedule;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns an order of all sights into a schedule: each day takes the sights that fit, in that order, and leaves the rest to
 * the next day. A sight that did not fit before a meal gets another chance after it.
 */
public final class ScheduleDecoder {

    private ScheduleDecoder() {
    }

    /** {@code order} is a permutation of the sight indexes. */
    public static Schedule decode(PlanningProblem problem, int[] order) {
        boolean[] used = new boolean[problem.matrix().minutes().length];
        List<DaySchedule> days = new ArrayList<>(problem.days().size());
        for (int day = 0; day < problem.days().size(); day++) {
            DayRoute route = new DayRoute(problem, day, used);
            do {
                for (int sight : order) {
                    if (route.isFull()) break;
                    route.tryAppend(problem.sightNode(sight));
                }
            } while (route.serveNextMeal());
            days.add(route.finish());
        }
        return new Schedule(List.copyOf(days));
    }
}
