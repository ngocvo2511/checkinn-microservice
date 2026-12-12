package com.example.orderservice.resilience;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.example.orderservice.web.ApiException;
import com.example.orderservice.loyalty.LoyaltyCallResult;
import com.example.orderservice.loyalty.LoyaltyProperties;
import com.example.orderservice.loyalty.LoyaltyRequest;
import com.example.orderservice.loyalty.RestUserLoyaltyClient;
import com.example.orderservice.security.OrderServiceTokenProvider;
import com.example.orderservice.trip.catalog.CatalogProperties;
import com.example.orderservice.trip.catalog.RestListingCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerRequest;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

class OrderClientBreakersTest {
    private final CircuitBreakerRegistry registry = TestBreakers.registry();
    private final CircuitBreakers breakers = new CircuitBreakers(registry, true);
    private final LoadBalancerClient loadBalancer = mock(LoadBalancerClient.class);
    private final AtomicInteger sent = new AtomicInteger();

    private RestUserLoyaltyClient loyalty() {
        return new RestUserLoyaltyClient(LoyaltyProperties.defaults(), loadBalancer,
                new OrderServiceTokenProvider("unit-only-order-signing-key-not-production-0123456789", Clock.systemUTC()),
                new ObjectMapper(), breakers);
    }

    private void userServiceAnswers(HttpStatus status) throws IOException {
        when(loadBalancer.execute(eq("user-service"), any(LoadBalancerRequest.class))).thenAnswer(call -> {
            sent.incrementAndGet();
            return new MockClientHttpResponse("{\"code\":\"POINTS_INSUFFICIENT\"}".getBytes(), status);
        });
    }

    private static LoyaltyRequest reserve() {
        return new LoyaltyRequest.Reserve(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 100, 1_000_000,
                Instant.now().plusSeconds(600));
    }

    private CircuitBreaker.State state(String name) {
        return registry.circuitBreaker(name).getState();
    }

    @Test void loyaltyOutageOpensTheBreakerAndLaterCommandsStayUnknownWithoutBeingSent() throws Exception {
        userServiceAnswers(HttpStatus.SERVICE_UNAVAILABLE);
        var client = loyalty();
        for (int i = 0; i < 10; i++) {
            assertThat(client.send(reserve())).isEqualTo(new LoyaltyCallResult.Unknown("HTTP_503"));
        }
        assertThat(state(CircuitBreakers.USER_LOYALTY)).isEqualTo(CircuitBreaker.State.OPEN);

        assertThat(client.send(reserve())).isEqualTo(new LoyaltyCallResult.Unknown("CIRCUIT_OPEN"));
        assertThat(sent).hasValue(10);
    }

    @Test void unreachableUserServiceCountsAndStaysUnknown() throws Exception {
        when(loadBalancer.execute(eq("user-service"), any(LoadBalancerRequest.class))).thenThrow(new IOException("connection refused"));
        var client = loyalty();
        for (int i = 0; i < 10; i++) assertThat(client.send(reserve())).isInstanceOf(LoyaltyCallResult.Unknown.class);
        assertThat(state(CircuitBreakers.USER_LOYALTY)).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test void loyaltyRejectionsKeepTheBreakerClosed() throws Exception {
        userServiceAnswers(HttpStatus.CONFLICT);
        var client = loyalty();
        for (int i = 0; i < 30; i++) {
            assertThat(client.send(reserve())).isEqualTo(new LoyaltyCallResult.Rejected(409, "POINTS_INSUFFICIENT"));
        }
        assertThat(state(CircuitBreakers.USER_LOYALTY)).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    private RestListingCatalog catalog(HttpStatus status) {
        var rest = RestClient.builder().requestInterceptor((request, body, execution) -> {
            sent.incrementAndGet();
            return new MockClientHttpResponse("{}".getBytes(), status);
        }).build();
        return new RestListingCatalog(rest, new CatalogProperties("http://place-service", "http://hotel-service",
                "http://transport-service", "http://tour-service", Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new ObjectMapper(), breakers);
    }

    @Test void catalogOutageOpensTheBreakerAndAnswersTheExistingUnavailableError() {
        var catalog = catalog(HttpStatus.BAD_GATEWAY);
        ApiException first = catchThrowableOfType(() -> catalog.place(UUID.randomUUID()), ApiException.class);
        for (int i = 1; i < 10; i++) catchThrowable(() -> catalog.place(UUID.randomUUID()));
        assertThat(state(CircuitBreakers.LISTING_CATALOG)).isEqualTo(CircuitBreaker.State.OPEN);

        ApiException open = catchThrowableOfType(() -> catalog.place(UUID.randomUUID()), ApiException.class);
        assertThat(open.getStatus()).isEqualTo(first.getStatus());
        assertThat(open.getCode()).isEqualTo(first.getCode());
        assertThat(sent).hasValue(10);
    }

    @Test void aCatalogServiceWithNoInstanceLeftOpensTheBreaker() {
        var rest = RestClient.builder().requestInterceptor((request, body, execution) -> {
            sent.incrementAndGet();
            throw new IllegalStateException("No instances available for place-service");
        }).build();
        var catalog = new RestListingCatalog(rest, new CatalogProperties("http://place-service", "http://hotel-service",
                "http://transport-service", "http://tour-service", Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new ObjectMapper(), breakers);
        for (int i = 0; i < 10; i++) assertThatThrownBy(() -> catalog.place(UUID.randomUUID())).isInstanceOf(ApiException.class);
        assertThat(state(CircuitBreakers.LISTING_CATALOG)).isEqualTo(CircuitBreaker.State.OPEN);
        assertThatThrownBy(() -> catalog.place(UUID.randomUUID())).isInstanceOf(ApiException.class);
        assertThat(sent).hasValue(10);
    }

    @Test void missingListingsKeepTheCatalogBreakerClosed() {
        var catalog = catalog(HttpStatus.NOT_FOUND);
        for (int i = 0; i < 30; i++) catchThrowable(() -> catalog.place(UUID.randomUUID()));
        assertThat(state(CircuitBreakers.LISTING_CATALOG)).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
