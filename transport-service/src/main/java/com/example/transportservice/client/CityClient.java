package com.example.transportservice.client;

import com.example.transportservice.config.TransportProperties;
import com.example.transportservice.web.ApiException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Optional;
import java.util.UUID;

/** Cities come from hotel-service's public location catalog; this service stores only id and name. */
@Slf4j
@Component
public class CityClient {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record City(UUID id, String name) {}

    private final RestClient rest;

    public CityClient(RestClient.Builder builder, TransportProperties properties) {
        this.rest = builder.baseUrl(properties.hotelServiceUrl()).build();
    }

    public Optional<City> find(UUID cityId) {
        try {
            City city = rest.get().uri("/cities/{id}", cityId).retrieve().body(City.class);
            return Optional.ofNullable(city).filter(c -> cityId.equals(c.id()) && c.name() != null);
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode() == HttpStatus.NOT_FOUND || ex.getStatusCode() == HttpStatus.BAD_REQUEST) return Optional.empty();
            throw unavailable(ex);
        } catch (RestClientException ex) {
            throw unavailable(ex);
        }
    }

    private static ApiException unavailable(RuntimeException ex) {
        log.warn("[CITY_CLIENT] City lookup failed: {}", ex.getClass().getSimpleName());
        return ApiException.unavailable("LOCATION_UNAVAILABLE", "The location catalog is unavailable, try again later");
    }
}
