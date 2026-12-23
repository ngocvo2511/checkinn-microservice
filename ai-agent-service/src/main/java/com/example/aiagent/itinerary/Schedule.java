package com.example.aiagent.itinerary;

import java.util.List;
import java.util.Set;

/** A timed plan over the nodes of a {@link PlanningProblem}. */
public record Schedule(List<DaySchedule> days) {

    /**
     * {@code meal} is null for a sight. {@code waiting} is time spent until a sight opens, {@code free} spare time before a
     * meal; {@code arrival + free + waiting == start}.
     */
    public record Stop(int node, MealType meal, int travel, int arrival, int waiting, int free, int start, int end) {
    }

    public record DaySchedule(int day, List<Stop> stops, int returnTravel, int returnTime, Set<MealType> missedMeals) {
    }

    public int travelMinutes() {
        return days.stream().mapToInt(d -> d.returnTravel() + d.stops().stream().mapToInt(Stop::travel).sum()).sum();
    }

    public int waitMinutes() {
        return days.stream().flatMap(d -> d.stops().stream()).mapToInt(Stop::waiting).sum();
    }

    public int sightCount() {
        return (int) days.stream().flatMap(d -> d.stops().stream()).filter(s -> s.meal() == null).count();
    }

    public double fitness(PlanningProblem problem) {
        var weights = problem.weights();
        double total = -weights.travelMinute() * travelMinutes() - weights.waitMinute() * waitMinutes();
        long required = problem.sights().stream().filter(PlanningProblem.Site::required).count();
        for (var day : days) {
            for (var stop : day.stops()) {
                if (stop.meal() != null) continue;
                var site = problem.site(stop.node());
                total += site.score();
                if (site.required()) required--;
            }
        }
        return total - PlannerWeights.MISSING_REQUIRED * required;
    }
}
