package com.example.aiagent.itinerary;

public enum Pace {
    RELAXED(3), BALANCED(4), PACKED(6);

    private final int sightsPerDay;

    Pace(int sightsPerDay) {
        this.sightsPerDay = sightsPerDay;
    }

    public int sightsPerDay() {
        return sightsPerDay;
    }
}
