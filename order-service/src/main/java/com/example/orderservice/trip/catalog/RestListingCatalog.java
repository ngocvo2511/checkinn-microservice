package com.example.orderservice.trip.catalog;

import com.example.orderservice.trip.TripErrors;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import com.example.orderservice.resilience.CircuitBreakers;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Plain REST reads through Eureka of the providers' anonymous endpoints. No user token is forwarded: publication
 * is decided by the provider, which answers 404 (or 409 for a room awaiting inventory approval) for listings the
 * public cannot see.
 */
@Slf4j
@Component
public class RestListingCatalog implements ListingCatalog {

    private final RestClient client;
    private final CatalogProperties properties;
    private final ObjectMapper mapper;
    private final CircuitBreakers breakers;

    public RestListingCatalog(@Qualifier("catalogRestClient") RestClient client, CatalogProperties properties, ObjectMapper mapper,
                              CircuitBreakers breakers) {
        this.client = client;
        this.properties = properties;
        this.mapper = mapper;
        this.breakers = breakers;
    }

    @Override
    public PlaceListing place(UUID placeId) {
        return placeListing(get(properties.placeUri() + "/places/" + placeId));
    }

    @Override
    public Map<UUID, PlaceListing> places(Collection<UUID> placeIds) {
        String ids = placeIds.stream().map(UUID::toString).collect(Collectors.joining(","));
        JsonNode found = get(properties.placeUri() + "/places/batch?ids=" + ids);
        Map<UUID, PlaceListing> listings = new HashMap<>();
        for (JsonNode place : found) listings.put(UUID.fromString(text(place, "id")), placeListing(place));
        if (!listings.keySet().containsAll(placeIds)) throw listingNotFound();
        return listings;
    }

    private PlaceListing placeListing(JsonNode place) {
        ObjectNode display = mapper.createObjectNode();
        display.put("name", text(place, "name"));
        display.put("address", text(place, "address"));
        display.put("imageUrl", text(place, "coverImageUrl"));
        return new PlaceListing(display);
    }

    @Override
    public HotelRoomListing hotelRoom(UUID hotelId, UUID roomTypeId) {
        JsonNode hotel = get(properties.hotelUri() + "/hotels/" + hotelId);
        JsonNode room = get(properties.hotelUri() + "/api/v1/" + roomTypeId);
        if (!hotelId.toString().equalsIgnoreCase(text(room, "hotelId")) || !room.path("isActive").asBoolean(true)) {
            throw listingNotFound();
        }
        ObjectNode display = mapper.createObjectNode();
        display.put("hotelName", text(hotel, "name"));
        display.put("roomTypeName", text(room, "name"));
        display.put("cityName", text(hotel.path("city"), "name"));
        String image = firstMediaUrl(room);
        display.put("imageUrl", image != null ? image : firstMediaUrl(hotel));
        return new HotelRoomListing(display);
    }

    @Override
    public BusListing busDeparture(UUID departureId) {
        JsonNode departure = get(properties.transportUri() + "/api/transport/departures/" + departureId);
        Instant departureAt = instant(departure, "departureAt");
        ObjectNode display = mapper.createObjectNode();
        display.put("operatorName", text(departure, "operatorName"));
        display.put("originCityName", text(departure, "originCityName"));
        display.put("destinationCityName", text(departure, "destinationCityName"));
        display.put("departureAt", text(departure, "departureAt"));
        display.put("arrivalAt", text(departure, "arrivalAt"));
        display.put("seatPrice", departure.path("seatPrice").asLong(0));
        return new BusListing(departureAt, display);
    }

    @Override
    public TourListing tourDeparture(UUID departureId) {
        JsonNode departure = get(properties.tourUri() + "/api/tours/departures/" + departureId);
        String start = text(departure, "startDate");
        if (start == null) throw unavailable();
        ObjectNode display = mapper.createObjectNode();
        display.put("tourTitle", text(departure, "title"));
        display.put("operatorName", text(departure, "operatorName"));
        display.put("startDate", start);
        display.put("durationDays", departure.path("durationDays").asInt(1));
        display.put("unitPrice", departure.path("price").asLong(0));
        display.put("imageUrl", firstText(departure.path("imageUrls")));
        try {
            return new TourListing(LocalDate.parse(start), display);
        } catch (DateTimeParseException ex) {
            throw unavailable();
        }
    }

    private JsonNode get(String url) {
        try {
            JsonNode body = breakers.call(CircuitBreakers.LISTING_CATALOG, () -> client.get().uri(url).retrieve().body(JsonNode.class),
                    result -> false, RestListingCatalog::outage, () -> { throw new CircuitOpen(); });
            if (body == null || body.isNull()) throw listingNotFound();
            return body;
        } catch (RestClientResponseException ex) {
            HttpStatusCode status = ex.getStatusCode();
            if (status.is4xxClientError() && status.value() != 401 && status.value() != 403 && status.value() != 429) {
                throw listingNotFound();
            }
            log.warn("[TRIP_CATALOG] Provider answered {} for {}", status.value(), url);
            throw unavailable();
        } catch (CircuitOpen open) {
            throw unavailable();
        } catch (IllegalStateException noInstance) {
            log.warn("[TRIP_CATALOG] No provider instance for {}", url);
            throw unavailable();
        } catch (RestClientException ex) {
            log.warn("[TRIP_CATALOG] Provider unreachable for {}: {}", url, ex.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static final class CircuitOpen extends RuntimeException {
        CircuitOpen() { super("Circuit breaker listing-catalog is open", null, false, false); }
    }

    /** Only transport errors and 5xx count against the breaker; 4xx answers come from a working provider. */
    static boolean outage(RuntimeException error) {
        if (error instanceof RestClientResponseException answered) return answered.getStatusCode().is5xxServerError();
        return error instanceof RestClientException || error instanceof IllegalStateException;
    }

    private Instant instant(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null) throw unavailable();
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ex) {
            throw unavailable();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    private static String firstMediaUrl(JsonNode node) {
        JsonNode media = node.path("mediaAssets");
        if (!media.isArray() || media.isEmpty()) return null;
        for (JsonNode asset : media) {
            if (asset.path("isThumbnail").asBoolean(false) && text(asset, "url") != null) return text(asset, "url");
        }
        return text(media.get(0), "url");
    }

    private static String firstText(JsonNode array) {
        return array.isArray() && !array.isEmpty() && !array.get(0).isNull() ? array.get(0).asText() : null;
    }

    private static ApiException listingNotFound() {
        return TripErrors.listingNotFound();
    }

    private static ApiException unavailable() {
        return TripErrors.catalogUnavailable();
    }
}
