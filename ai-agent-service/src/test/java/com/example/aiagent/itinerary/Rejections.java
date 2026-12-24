package com.example.aiagent.itinerary;

/** Lets tests of other packages raise the planner's failures. */
public final class Rejections {

    private Rejections() {
    }

    public static PlanningRejected of(PlanningRejected.Code code) {
        return new PlanningRejected(code);
    }
}
