package com.example.orderservice.trip;

import com.example.orderservice.trip.catalog.ListingCatalog;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

class FakeListingCatalog implements ListingCatalog {

    boolean down;
    int batchCalls;
    final Map<UUID, Instant> buses = new HashMap<>();
    final Map<UUID, LocalDate> tours = new HashMap<>();
    final Map<UUID, Boolean> places = new HashMap<>();
    final Map<UUID, Boolean> rooms = new HashMap<>();

    private void check() {
        if (down) throw TripErrors.catalogUnavailable();
    }

    private static JsonNode display(String key, String value) {
        return TripFixtures.MAPPER.createObjectNode().put(key, value);
    }

    @Override
    public PlaceListing place(UUID placeId) {
        check();
        if (!places.containsKey(placeId)) throw TripErrors.listingNotFound();
        return new PlaceListing(display("name", "Marble Mountains"));
    }

    @Override
    public Map<UUID, PlaceListing> places(java.util.Collection<UUID> placeIds) {
        batchCalls++;
        Map<UUID, PlaceListing> found = new HashMap<>();
        placeIds.forEach(id -> found.put(id, place(id)));
        return found;
    }

    @Override
    public HotelRoomListing hotelRoom(UUID hotelId, UUID roomTypeId) {
        check();
        if (!rooms.containsKey(roomTypeId)) throw TripErrors.listingNotFound();
        return new HotelRoomListing(display("hotelName", "Sea View"));
    }

    @Override
    public BusListing busDeparture(UUID departureId) {
        check();
        Instant at = buses.get(departureId);
        if (at == null) throw TripErrors.listingNotFound();
        return new BusListing(at, TripFixtures.MAPPER.createObjectNode().put("departureAt", at.toString()).put("seatPrice", 300000));
    }

    @Override
    public TourListing tourDeparture(UUID departureId) {
        check();
        LocalDate start = tours.get(departureId);
        if (start == null) throw TripErrors.listingNotFound();
        return new TourListing(start, TripFixtures.MAPPER.createObjectNode().put("startDate", start.toString()).put("unitPrice", 1200000));
    }
}
