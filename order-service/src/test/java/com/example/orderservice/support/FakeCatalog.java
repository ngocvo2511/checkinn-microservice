package com.example.orderservice.support;

import com.example.orderservice.trip.TripErrors;
import com.example.orderservice.trip.catalog.ListingCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Every listing exists and falls on the harness trip's dates unless a test says otherwise. */
public final class FakeCatalog implements ListingCatalog {

    private static final ObjectMapper JSON = new ObjectMapper();

    public boolean down;
    public final Set<UUID> missing = new HashSet<>();
    public final Map<UUID, Instant> busDepartures = new HashMap<>();
    public final Map<UUID, LocalDate> tourStarts = new HashMap<>();
    public Instant defaultDeparture = Instant.parse("2027-01-11T01:00:00Z");
    public LocalDate defaultTourStart = LocalDate.of(2027, 1, 12);

    private void check(UUID id) {
        if (down) throw TripErrors.catalogUnavailable();
        if (missing.contains(id)) throw TripErrors.listingNotFound();
    }

    @Override
    public PlaceListing place(UUID placeId) {
        check(placeId);
        return new PlaceListing(JSON.createObjectNode().put("name", "Place"));
    }

    @Override
    public Map<UUID, PlaceListing> places(java.util.Collection<UUID> placeIds) {
        Map<UUID, PlaceListing> found = new HashMap<>();
        placeIds.forEach(id -> found.put(id, place(id)));
        return found;
    }

    @Override
    public HotelRoomListing hotelRoom(UUID hotelId, UUID roomTypeId) {
        check(roomTypeId);
        return new HotelRoomListing(JSON.createObjectNode().put("hotelName", "Khách sạn B").put("roomTypeName", "Suite"));
    }

    @Override
    public BusListing busDeparture(UUID departureId) {
        check(departureId);
        Instant at = busDepartures.getOrDefault(departureId, defaultDeparture);
        ObjectNode display = JSON.createObjectNode().put("originCityName", "Hà Nội").put("destinationCityName", "Sa Pa")
                .put("departureAt", at.toString()).put("arrivalAt", at.plus(Duration.ofHours(6)).toString());
        return new BusListing(at, display);
    }

    @Override
    public TourListing tourDeparture(UUID departureId) {
        check(departureId);
        LocalDate start = tourStarts.getOrDefault(departureId, defaultTourStart);
        return new TourListing(start, JSON.createObjectNode().put("tourTitle", "Cát Cát").put("startDate", start.toString())
                .put("durationDays", 2));
    }
}
