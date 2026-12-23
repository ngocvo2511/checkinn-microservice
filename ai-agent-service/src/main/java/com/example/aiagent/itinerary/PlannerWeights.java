package com.example.aiagent.itinerary;

/** Points of the objective; a missing must-visit place outweighs any combination of the others. */
public record PlannerWeights(double visit, double priority, double interest, double travelMinute, double waitMinute) {

    public static final PlannerWeights DEFAULT = new PlannerWeights(30, 5, 20, 1, 1);
    static final double MISSING_REQUIRED = 100_000;

    double sight(int placePriority, boolean matchesInterest) {
        return visit + priority * placePriority + (matchesInterest ? interest : 0);
    }
}
