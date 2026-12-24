package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningProblem.Site;
import com.example.aiagent.itinerary.PlanningProblem.Window;
import com.example.aiagent.itinerary.Schedule.DaySchedule;
import com.example.aiagent.itinerary.Schedule.Stop;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * One day under construction. Every accepted append keeps all hard constraints, so any sequence of calls yields a valid day.
 * Greedy and the genetic algorithm share this class, which gives them the same feasibility and meal rules.
 */
final class DayRoute {

    private final PlanningProblem problem;
    private final int index;
    private final PlanningProblem.Day day;
    private final boolean[] used;
    private final List<Stop> stops = new ArrayList<>();
    private final EnumSet<MealType> pending = EnumSet.noneOf(MealType.class);
    private final EnumSet<MealType> missed = EnumSet.noneOf(MealType.class);
    private int node;
    private int time;
    private int sightCount;

    /** {@code used} is shared by the days of one plan and indexed by matrix node. */
    DayRoute(PlanningProblem problem, int index, boolean[] used) {
        this.problem = problem;
        this.index = index;
        this.day = problem.days().get(index);
        this.used = used;
        this.time = day.start();
        if (problem.meals()) {
            for (MealType meal : MealType.values()) {
                if (meal.covers(day.start(), day.end())) pending.add(meal);
            }
        }
    }

    int node() {
        return node;
    }

    boolean isFull() {
        return sightCount >= problem.maxSightsPerDay();
    }

    /** Appends the sight, preceded by a meal when one is due; leaves the day unchanged when that is not possible. */
    boolean tryAppend(int sightNode) {
        if (used[sightNode] || isFull()) return false;
        MealType due = duePending(time);
        Stop meal = due == null ? null : findMeal(due, node, time, sightNode);
        Stop visit = meal == null ? visit(sightNode, node, time) : visit(sightNode, meal.node(), meal.end());
        if (visit == null) return false;
        MealType endangered = endangeredBy(visit, meal);
        if (endangered != null) {
            Stop now = meal == null ? findMeal(endangered, node, time, sightNode) : findMeal(endangered, meal.node(), meal.end(), sightNode);
            if (now != null) {
                if (meal != null || now.free() > PlanningProblem.MAX_WAIT_MINUTES) return false;
                meal = now;
                visit = visit(sightNode, meal.node(), meal.end());
                if (visit == null || endangeredBy(visit, meal) != null) return false;
            }
        }
        if (meal != null) add(meal);
        add(visit);
        sightCount++;
        return true;
    }

    /** Serves the next open meal from the current position; false when no meal was left to serve. */
    boolean serveNextMeal() {
        while (!pending.isEmpty()) {
            MealType meal = pending.iterator().next();
            Stop stop = findMeal(meal, node, time, 0);
            if (stop != null) {
                add(stop);
                return true;
            }
            pending.remove(meal);
            missed.add(meal);
        }
        return false;
    }

    DaySchedule finish() {
        int back = stops.isEmpty() ? 0 : problem.travel(node, 0);
        return new DaySchedule(index, List.copyOf(stops), back, time + back, Set.copyOf(missed));
    }

    private void add(Stop stop) {
        stops.add(stop);
        used[stop.node()] = true;
        node = stop.node();
        time = stop.end();
        if (stop.meal() != null) pending.remove(stop.meal());
    }

    private MealType duePending(int clock) {
        for (MealType meal : pending) {
            if (clock >= meal.earliestStart()) return meal;
        }
        return null;
    }

    /** A pending meal, other than the one just served, that could no longer be had after the visit. */
    private MealType endangeredBy(Stop visit, Stop served) {
        for (MealType meal : pending) {
            if (served != null && served.meal() == meal || visit.end() <= meal.earliestStart()) continue;
            boolean reachable = false;
            for (int i = 0; i < problem.dining().size() && !reachable; i++) {
                int candidate = problem.diningNode(i);
                reachable = (served == null || served.node() != candidate) && mealAt(meal, candidate, visit.node(), visit.end()) != null;
            }
            if (!reachable) return meal;
        }
        return null;
    }

    private Stop visit(int sightNode, int from, int clock) {
        int travel = problem.travel(from, sightNode);
        int arrival = clock + travel;
        Site site = problem.site(sightNode);
        for (Window window : site.windows(day.date())) {
            int start = Math.max(arrival, window.open());
            int end = start + site.visitMinutes();
            if (end > window.close()) continue;
            if (start - arrival > PlanningProblem.MAX_WAIT_MINUTES || end + problem.travel(sightNode, 0) > day.end()) return null;
            return new Stop(sightNode, null, travel, arrival, start - arrival, 0, start, end);
        }
        return null;
    }

    /** The meal with the smallest detour on the way to {@code next}, counting time spent waiting for it to start. */
    private Stop findMeal(MealType meal, int from, int clock, int next) {
        Stop best = null;
        int bestCost = Integer.MAX_VALUE;
        for (int i = 0; i < problem.dining().size(); i++) {
            int candidate = problem.diningNode(i);
            Stop stop = mealAt(meal, candidate, from, clock);
            if (stop == null) continue;
            int cost = stop.travel() + stop.free() + problem.travel(candidate, next);
            if (cost < bestCost) {
                best = stop;
                bestCost = cost;
            }
        }
        return best;
    }

    private Stop mealAt(MealType meal, int diningNode, int from, int clock) {
        if (used[diningNode]) return null;
        int travel = problem.travel(from, diningNode);
        int arrival = clock + travel;
        if (arrival > meal.latestStart()) return null;
        for (Window window : problem.site(diningNode).windows(day.date())) {
            int start = Math.max(Math.max(arrival, meal.earliestStart()), window.open());
            int end = start + MealType.DURATION_MINUTES;
            if (end > window.close()) continue;
            if (start > meal.latestStart() || end + problem.travel(diningNode, 0) > day.end()) return null;
            return new Stop(diningNode, meal, travel, arrival, 0, start - arrival, start, end);
        }
        return null;
    }
}
