package com.example.aiagent.itinerary;

/** Start windows in minutes after midnight. */
public enum MealType {
    LUNCH(11 * 60, 13 * 60 + 30), DINNER(17 * 60 + 30, 20 * 60);

    public static final int DURATION_MINUTES = 60;

    private final int earliestStart;
    private final int latestStart;

    MealType(int earliestStart, int latestStart) {
        this.earliestStart = earliestStart;
        this.latestStart = latestStart;
    }

    public int earliestStart() {
        return earliestStart;
    }

    public int latestStart() {
        return latestStart;
    }

    /** Whether a day with these times leaves room for the meal at all, travel aside. */
    boolean covers(int dayStart, int dayEnd) {
        return dayStart <= latestStart && earliestStart + DURATION_MINUTES <= dayEnd;
    }
}
