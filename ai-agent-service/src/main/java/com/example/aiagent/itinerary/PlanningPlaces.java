package com.example.aiagent.itinerary;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Public place data for the planner. Every method throws {@code PLACES_UNAVAILABLE} when the data cannot be read. */
public interface PlanningPlaces {

    record Point(double latitude, double longitude) {
    }

    List<PlanningPlace> sights(Point center, double radiusKm, Set<Theme> interests, int limit);

    List<PlanningPlace> dining(Point center, double radiusKm, int limit);

    /** Unknown ids are left out. */
    List<PlanningPlace> byIds(Collection<UUID> ids);

    TravelMatrix matrix(List<Point> points);
}
