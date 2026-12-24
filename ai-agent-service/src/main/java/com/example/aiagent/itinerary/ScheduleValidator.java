package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.Schedule.Stop;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Re-checks every hard constraint of a finished schedule from the problem data alone. It shares no code with
 * {@link DayRoute}, so a mistake there cannot hide itself in tests and experiments.
 */
public final class ScheduleValidator {

    private ScheduleValidator() {
    }

    /** Broken constraints in words; empty when the schedule is valid. */
    public static List<String> violations(PlanningProblem problem, Schedule schedule) {
        List<String> found = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        if (schedule.days().size() != problem.days().size()) found.add("wrong number of days");
        for (var planned : schedule.days()) {
            var day = problem.days().get(planned.day());
            String where = "day " + planned.day() + ": ";
            int position = 0;
            int clock = day.start();
            int sights = 0;
            for (Stop stop : planned.stops()) {
                String at = where + "node " + stop.node() + " ";
                boolean dining = stop.node() > problem.sights().size();
                if (!seen.add(stop.node())) found.add(at + "appears twice");
                if (dining != (stop.meal() != null)) found.add(at + "has the wrong kind");
                int travel = problem.matrix().minutes()[position][stop.node()];
                if (stop.travel() != travel || stop.arrival() != clock + travel) found.add(at + "ignores travel time");
                if (stop.start() != stop.arrival() + stop.waiting() + stop.free() || stop.waiting() < 0 || stop.free() < 0) found.add(at + "has inconsistent times");
                if (stop.waiting() > 60) found.add(at + "waits too long");
                var site = dining ? problem.dining().get(stop.node() - 1 - problem.sights().size()) : problem.sights().get(stop.node() - 1);
                if (stop.end() - stop.start() != (dining ? 60 : site.visitMinutes())) found.add(at + "has the wrong duration");
                if (site.hours().get(day.date().getDayOfWeek().ordinal()).stream()
                        .noneMatch(w -> w.open() <= stop.start() && stop.end() <= w.close())) found.add(at + "is closed");
                if (stop.meal() == MealType.LUNCH && (stop.start() < 660 || stop.start() > 810)
                        || stop.meal() == MealType.DINNER && (stop.start() < 1050 || stop.start() > 1200)) found.add(at + "is outside the meal window");
                if (stop.meal() == null) {
                    sights++;
                    if (stop.free() != 0) found.add(at + "has free time before a sight");
                }
                position = stop.node();
                clock = stop.end();
            }
            if (sights > problem.maxSightsPerDay()) found.add(where + "too many sights");
            if (planned.stops().stream().filter(s -> s.meal() != null).map(Stop::meal).distinct().count()
                    != planned.stops().stream().filter(s -> s.meal() != null).count()) found.add(where + "repeats a meal");
            int back = planned.stops().isEmpty() ? 0 : problem.matrix().minutes()[position][0];
            if (planned.returnTravel() != back || planned.returnTime() != clock + back) found.add(where + "wrong return time");
            if (clock + back > day.end()) found.add(where + "returns after the day ends");
        }
        return found;
    }
}
