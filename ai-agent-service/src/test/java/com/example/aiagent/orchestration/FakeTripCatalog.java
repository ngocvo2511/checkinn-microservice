package com.example.aiagent.orchestration;

import com.example.aiagent.itinerary.FakePlaces;
import com.example.aiagent.itinerary.PlanningPlaces.Point;
import com.example.aiagent.itinerary.PlanningRejected;
import com.example.aiagent.itinerary.Rejections;
import com.example.aiagent.itinerary.TripCatalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Every known city lies where {@link FakePlaces} has its places. */
class FakeTripCatalog implements TripCatalog {

    static final Point CENTRE = new Point(FakePlaces.LAT, FakePlaces.LNG);

    final List<Destination> cities = new ArrayList<>(List.of(new Destination("Đà Lạt", "Lâm Đồng", true, CENTRE), new Destination("Huế", null, false, null),
            new Destination("Huế", "Huế", true, CENTRE), new Destination("Đà Nẵng", "Đà Nẵng", true, CENTRE), new Destination("Bảo Lộc", "Lâm Đồng", true, CENTRE),
            new Destination("Pleiku", "Gia Lai", true, null)));
    final Map<String, Hotel> hotels = new HashMap<>();
    final List<NamedPlace> named = new ArrayList<>();
    final List<String> asked = new ArrayList<>();
    boolean down;

    @Override
    public List<Destination> destinations(String name) {
        asked.add(name);
        if (down) throw Rejections.of(PlanningRejected.Code.PLACES_UNAVAILABLE);
        return cities.stream().filter(c -> c.name().toLowerCase().contains(name.toLowerCase())).toList();
    }

    @Override
    public Hotel hotel(String hotelId) {
        var hotel = hotels.get(hotelId);
        if (hotel == null) throw Rejections.of(PlanningRejected.Code.PLACES_UNAVAILABLE);
        return hotel;
    }

    @Override
    public List<NamedPlace> placesNamed(String text) {
        return named.stream().filter(p -> p.name().toLowerCase().contains(text.toLowerCase())).toList();
    }
}
