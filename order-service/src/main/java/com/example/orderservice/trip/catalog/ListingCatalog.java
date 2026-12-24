package com.example.orderservice.trip.catalog;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Public catalog reads that confirm a listing exists and is currently sellable. Implementations throw
 * {@code LISTING_NOT_FOUND} (404) for missing or unpublished listings and {@code DEPENDENCY_UNAVAILABLE} (503)
 * when the provider cannot answer, so an unvalidated listing is never accepted.
 */
public interface ListingCatalog {

    PlaceListing place(UUID placeId);

    /** All of the given places in one provider call; {@code LISTING_NOT_FOUND} when any is missing. */
    Map<UUID, PlaceListing> places(Collection<UUID> placeIds);

    HotelRoomListing hotelRoom(UUID hotelId, UUID roomTypeId);

    BusListing busDeparture(UUID departureId);

    TourListing tourDeparture(UUID departureId);

    /** {@code display} is informational only and never used for pricing. */
    record PlaceListing(JsonNode display) {}

    record HotelRoomListing(JsonNode display) {}

    record BusListing(Instant departureAt, JsonNode display) {}

    record TourListing(LocalDate startDate, JsonNode display) {}
}
