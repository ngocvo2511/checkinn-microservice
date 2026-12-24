package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningPlaces.Point;

import java.util.List;
import java.util.UUID;

/** Public lookups that turn the words of a chat request into planner input. Every method can fail like {@link PlanningPlaces}. */
public interface TripCatalog {

    /** {@code center} is null when the catalog has no coordinates for the place. */
    record Destination(String name, String parent, boolean city, Point center) {
    }

    /** {@code point} is null when the hotel has no coordinates. */
    record Hotel(String name, String city, Point point) {
    }

    record NamedPlace(UUID id, String name, boolean dining, Point point) {
    }

    List<Destination> destinations(String name);

    Hotel hotel(String hotelId);

    /** Places anywhere in the country whose name contains the text, accents included. */
    List<NamedPlace> placesNamed(String text);
}
