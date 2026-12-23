package com.example.aiagent.itinerary;

import java.time.LocalDate;
import java.util.List;

/**
 * One planning input. Nodes of the matrix: 0 is the base, then {@code sights} in order, then {@code dining} in order.
 * Times are minutes after midnight.
 */
public record PlanningProblem(List<Day> days, List<Site> sights, List<Site> dining, TravelMatrix matrix,
                              int maxSightsPerDay, boolean meals, PlannerWeights weights) {

    public static final int MAX_WAIT_MINUTES = 60;

    public record Day(LocalDate date, int start, int end) {
    }

    public record Window(int open, int close) {
    }

    /** {@code hours} has seven lists, Monday first. */
    public record Site(String id, int visitMinutes, List<List<Window>> hours, double score, boolean required) {

        List<Window> windows(LocalDate date) {
            return hours.get(date.getDayOfWeek().getValue() - 1);
        }
    }

    public PlanningProblem {
        days = List.copyOf(days);
        sights = List.copyOf(sights);
        dining = List.copyOf(dining);
        if (matrix.minutes().length != 1 + sights.size() + dining.size()) {
            throw new IllegalArgumentException("Matrix size does not match the places");
        }
    }

    int sightNode(int sight) {
        return 1 + sight;
    }

    int diningNode(int dining) {
        return 1 + sights.size() + dining;
    }

    boolean isDining(int node) {
        return node > sights.size();
    }

    Site site(int node) {
        return isDining(node) ? dining.get(node - 1 - sights.size()) : sights.get(node - 1);
    }

    int travel(int from, int to) {
        return matrix.minutes()[from][to];
    }
}
