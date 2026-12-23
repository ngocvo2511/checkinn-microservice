package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningProblem.Window;

import java.util.List;
import java.util.UUID;

/** A catalog place with the data needed to plan a visit; {@code theme} is null for dining places. */
public record PlanningPlace(UUID id, String name, String category, Theme theme, double latitude, double longitude, int priority,
                            int visitMinutes, boolean hoursRecorded, String coverImageUrl, String descriptionUrl,
                            List<List<Window>> hours) {

    boolean isDining() {
        return isRestaurant() || category.equals("CAFE");
    }

    boolean isRestaurant() {
        return category.equals("RESTAURANT");
    }
}
