package com.example.orderservice.trip;

import com.example.orderservice.trip.catalog.CatalogProperties;
import com.example.orderservice.trip.catalog.RestListingCatalog;
import com.example.orderservice.web.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RestListingCatalogTest {

    static final CatalogProperties PROPERTIES = new CatalogProperties("http://place-service", "http://hotel-service",
            "http://transport-service", "http://tour-service", Duration.ofSeconds(1), Duration.ofSeconds(1));

    RestListingCatalog catalogAnswering(ClientHttpRequestInterceptor interceptor) {
        return new RestListingCatalog(RestClient.builder().requestInterceptor(interceptor).build(), PROPERTIES, TripFixtures.MAPPER, com.example.orderservice.resilience.CircuitBreakers.disabled());
    }

    ApiException placeFails(RestListingCatalog catalog) {
        try {
            catalog.place(UUID.randomUUID());
        } catch (ApiException expected) {
            return expected;
        }
        throw new AssertionError("Expected an ApiException");
    }

    ClientHttpRequestInterceptor status(HttpStatus status) {
        return (request, body, execution) -> new MockClientHttpResponse(new byte[0], status);
    }

    @Test
    void noLoadBalancerInstanceIsServiceUnavailable() {
        ApiException error = placeFails(catalogAnswering((request, body, execution) -> {
            throw new IllegalStateException("No instances available for place-service");
        }));
        assertThat(error.getStatus().value()).isEqualTo(503);
        assertThat(error.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void providerNotFoundAndServerErrorsMapToContractCodes() {
        assertThat(placeFails(catalogAnswering(status(HttpStatus.NOT_FOUND))).getCode()).isEqualTo("LISTING_NOT_FOUND");
        assertThat(placeFails(catalogAnswering(status(HttpStatus.BAD_GATEWAY))).getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        assertThat(placeFails(catalogAnswering(status(HttpStatus.FORBIDDEN))).getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void placeDisplayIsBuiltFromTheProviderBody() {
        ClientHttpRequestInterceptor ok = (request, body, execution) -> {
            MockClientHttpResponse response = new MockClientHttpResponse(
                    "{\"name\":\"Marble\",\"address\":\"Da Nang\",\"coverImageUrl\":\"http://img\"}".getBytes(), HttpStatus.OK);
            response.getHeaders().add("Content-Type", "application/json");
            return response;
        };
        assertThat(catalogAnswering(ok).place(UUID.randomUUID()).display().path("name").asText()).isEqualTo("Marble");
    }

    @Test
    void placesAreReadInOneBatchAndAMissingOneIsNotFound() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        List<String> calls = new ArrayList<>();
        RestListingCatalog catalog = catalogAnswering((request, body, execution) -> {
            calls.add(request.getURI().toString());
            MockClientHttpResponse response = new MockClientHttpResponse(
                    ("[{\"id\":\"" + first + "\",\"name\":\"Marble\",\"address\":null,\"coverImageUrl\":null}]").getBytes(), HttpStatus.OK);
            response.getHeaders().add("Content-Type", "application/json");
            return response;
        });

        assertThat(catalog.places(List.of(first)).get(first).display().path("name").asText()).isEqualTo("Marble");
        assertThatThrownBy(() -> catalog.places(List.of(first, second))).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.getCode()).isEqualTo("LISTING_NOT_FOUND"));
        assertThat(calls).containsExactly("http://place-service/places/batch?ids=" + first,
                "http://place-service/places/batch?ids=" + first + "," + second);
    }
}
