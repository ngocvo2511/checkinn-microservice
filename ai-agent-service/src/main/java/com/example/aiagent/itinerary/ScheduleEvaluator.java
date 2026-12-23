package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryView.Violation;
import com.example.aiagent.itinerary.PlanningProblem.Window;
import com.example.aiagent.itinerary.Schedule.DaySchedule;
import com.example.aiagent.itinerary.Schedule.Stop;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Times a fixed order of stops and names the constraints it breaks; it never changes the order. */
final class ScheduleEvaluator {

    /** {@code meal} is null for a sight. */
    record Visit(int node, boolean isMeal, MealType meal) {
    }

    /** Violations are listed per day, and per day and stop. */
    record Evaluated(Schedule schedule, List<List<Violation>> dayViolations, List<List<List<Violation>>> stopViolations) {
    }

    private static final int AFTERNOON = 15 * 60 + 30;

    private ScheduleEvaluator() {
    }

    static Evaluated evaluate(PlanningProblem problem, List<List<Visit>> order) {
        List<DaySchedule> days = new ArrayList<>();
        List<List<Violation>> dayViolations = new ArrayList<>();
        List<List<List<Violation>>> stopViolations = new ArrayList<>();
        for (int index = 0; index < order.size(); index++) {
            var day = problem.days().get(index);
            List<Stop> stops = new ArrayList<>();
            List<List<Violation>> broken = new ArrayList<>();
            Set<MealType> missed = EnumSet.noneOf(MealType.class);
            if (problem.meals()) {
                for (MealType meal : MealType.values()) if (meal.covers(day.start(), day.end())) missed.add(meal);
            }
            int node = 0;
            int clock = day.start();
            int sights = 0;
            boolean lunchServed = false;
            for (Visit visit : order.get(index)) {
                int travel = problem.travel(node, visit.node());
                int arrival = clock + travel;
                MealType meal = !visit.isMeal() ? null : visit.meal() != null ? visit.meal()
                        : arrival < AFTERNOON && !lunchServed ? MealType.LUNCH : MealType.DINNER;
                int duration = meal != null ? MealType.DURATION_MINUTES : problem.site(visit.node()).visitMinutes();
                int start = start(problem, visit.node(), day, meal == null ? arrival : Math.max(arrival, meal.earliestStart()), duration);
                List<Violation> violations = new ArrayList<>();
                if (start < 0) {
                    violations.add(Violation.CLOSED);
                    start = arrival;
                }
                int idle = start - arrival;
                if (meal == null) {
                    sights++;
                    if (idle > PlanningProblem.MAX_WAIT_MINUTES) violations.add(Violation.WAIT_TOO_LONG);
                } else {
                    missed.remove(meal);
                    lunchServed |= meal == MealType.LUNCH;
                }
                stops.add(new Stop(visit.node(), meal, travel, arrival, meal == null ? idle : 0, meal == null ? 0 : idle, start, start + duration));
                broken.add(List.copyOf(violations));
                node = visit.node();
                clock = start + duration;
            }
            int back = stops.isEmpty() ? 0 : problem.travel(node, 0);
            List<Violation> violations = new ArrayList<>();
            if (clock + back > day.end()) violations.add(Violation.DAY_END_EXCEEDED);
            if (sights > problem.maxSightsPerDay()) violations.add(Violation.PACE_EXCEEDED);
            days.add(new DaySchedule(index, List.copyOf(stops), back, clock + back, Set.copyOf(missed)));
            dayViolations.add(List.copyOf(violations));
            stopViolations.add(List.copyOf(broken));
        }
        return new Evaluated(new Schedule(List.copyOf(days)), dayViolations, stopViolations);
    }

    private static int start(PlanningProblem problem, int node, PlanningProblem.Day day, int earliest, int duration) {
        for (Window window : problem.site(node).windows(day.date())) {
            int start = Math.max(earliest, window.open());
            if (start + duration <= window.close()) return start;
        }
        return -1;
    }
}
