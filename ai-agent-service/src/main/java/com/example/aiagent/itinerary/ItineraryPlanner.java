package com.example.aiagent.itinerary;

import java.time.Duration;

/** The only entry point other packages use to create itineraries. */
public interface ItineraryPlanner {

    /** Fails with {@link PlanningRejected}; {@code budget} covers queueing and search after the place data is read. */
    ItineraryView plan(PlanRequest request, Duration budget);
}
