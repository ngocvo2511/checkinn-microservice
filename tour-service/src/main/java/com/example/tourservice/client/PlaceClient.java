package com.example.tourservice.client;

import com.example.tourservice.config.TourProperties;
import com.example.tourservice.web.ApiException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Validates linked places against the public batch lookup of place-service, which omits unknown ids. */
@Slf4j
@Component
public class PlaceClient {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Place(UUID id) {}

    private static final ParameterizedTypeReference<List<Place>> PLACES = new ParameterizedTypeReference<>() {};
    private final RestClient rest;

    public PlaceClient(RestClient.Builder builder, TourProperties properties) {
        this.rest = builder.baseUrl(properties.placeServiceUrl()).build();
    }

    public Set<UUID> known(Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        String joined = ids.stream().map(UUID::toString).collect(Collectors.joining(","));
        try {
            List<Place> places = rest.get().uri(uri -> uri.path("/places/batch").queryParam("ids", joined).build())
                    .retrieve().body(PLACES);
            return places == null ? Set.of() : places.stream().map(Place::id).collect(Collectors.toSet());
        } catch (RestClientException ex) {
            log.warn("[PLACE_CLIENT] Place lookup failed: {}", ex.getClass().getSimpleName());
            throw ApiException.unavailable("PLACES_UNAVAILABLE", "The place catalog is unavailable, try again later");
        }
    }
}
