package com.example.bookingservice.resilience;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.example.bookingservice.integration.hotel.HotelAvailabilityClient;
import com.example.bookingservice.integration.hotel.HotelCatalogClient;
import com.example.bookingservice.integration.hotel.dto.HoldRequest;
import com.example.bookingservice.integration.loyalty.LoyaltyFeignConfiguration;
import com.example.bookingservice.security.JwtService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

class ProtectedClientsTest {
    private final HoldRequest hold = new HoldRequest(UUID.randomUUID(), LocalDate.now().plusDays(3), LocalDate.now().plusDays(4), 1, UUID.randomUUID());

    private HotelAvailabilityClient inventory(RestTemplate rest, CircuitBreakers breakers) {
        var jwt = mock(JwtService.class);
        when(jwt.generateInventoryServiceToken()).thenReturn("service-token");
        var client = new HotelAvailabilityClient(rest, jwt, breakers);
        ReflectionTestUtils.setField(client, "hotelServiceUrl", "http://hotel.test");
        return client;
    }

    @Test void inventoryOutageOpensTheBreakerAndStopsSendingHolds() {
        var rest = new RestTemplate();
        var server = MockRestServiceServer.bindTo(rest).build();
        server.expect(times(10), requestTo("http://hotel.test/api/v1/availability/hold")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        var registry = TestBreakers.registry();
        var client = inventory(rest, new CircuitBreakers(registry, true));
        for (int i = 0; i < 10; i++) assertThatThrownBy(() -> client.holdRooms(hold)).isInstanceOf(HttpServerErrorException.class);

        assertThatThrownBy(() -> client.holdRooms(hold)).isInstanceOf(CircuitOpenException.class);
        assertThatThrownBy(() -> client.confirmHold(UUID.randomUUID())).isInstanceOf(CircuitOpenException.class);
        server.verify();
        assertThat(registry.circuitBreaker(CircuitBreakers.HOTEL_INVENTORY).getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test void soldOutRoomTypeKeepsTheInventoryBreakerClosed() {
        var rest = new RestTemplate();
        var server = MockRestServiceServer.bindTo(rest).build();
        server.expect(times(50), requestTo("http://hotel.test/api/v1/availability/hold")).andRespond(withStatus(HttpStatus.CONFLICT));
        var registry = TestBreakers.registry();
        var client = inventory(rest, new CircuitBreakers(registry, true));
        for (int i = 0; i < 50; i++) assertThatThrownBy(() -> client.holdRooms(hold)).isInstanceOf(HttpClientErrorException.class);
        server.verify();
        assertThat(registry.circuitBreaker(CircuitBreakers.HOTEL_INVENTORY).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test void openCatalogBreakerAnswersDependencyUnavailableWithRetryAfter() {
        var registry = TestBreakers.registry();
        registry.circuitBreaker(CircuitBreakers.HOTEL_CATALOG).transitionToOpenState();
        var client = new HotelCatalogClient(new RestTemplate(), new CircuitBreakers(registry, true));
        ReflectionTestUtils.setField(client, "hotelServiceUrl", "http://hotel.test");
        assertThatThrownBy(() -> client.getRoom("room-1")).isInstanceOfSatisfying(DependencyUnavailableException.class, error -> {
            assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(error.getHeaders().getFirst("Retry-After")).isEqualTo("15");
        });
    }

    @Test void loyaltyServerErrorsOpenTheBreakerAndLaterCallsAreNotSent() throws Exception {
        var registry = TestBreakers.registry();
        var capability = new LoyaltyFeignConfiguration().loyaltyCircuitBreaker(new CircuitBreakers(registry, true));
        var sent = new AtomicInteger();
        var request = feign.Request.create(feign.Request.HttpMethod.POST, "http://user-service/api/loyalty-points/reserve",
                Map.of(), null, StandardCharsets.UTF_8, null);
        feign.Client failing = (r, options) -> {
            sent.incrementAndGet();
            return feign.Response.builder().status(503).reason("Unavailable").request(r).headers(Map.of()).build();
        };
        var client = (feign.Client) feign.Capability.enrich(failing, feign.Client.class, java.util.List.of(capability));
        for (int i = 0; i < 10; i++) assertThat(client.execute(request, new feign.Request.Options()).status()).isEqualTo(503);

        assertThatThrownBy(() -> client.execute(request, new feign.Request.Options()))
                .isInstanceOf(IOException.class)
                .satisfies(error -> assertThat(CircuitOpenException.in(error)).isPresent());
        assertThat(sent).hasValue(10);
    }

    @Test void loyaltyBusinessRejectionsKeepTheBreakerClosed() throws Exception {
        var registry = TestBreakers.registry();
        feign.Client conflict = (r, options) -> feign.Response.builder().status(409).reason("Conflict").request(r).headers(Map.of()).build();
        var client = (feign.Client) feign.Capability.enrich(conflict, feign.Client.class,
                java.util.List.of(new LoyaltyFeignConfiguration().loyaltyCircuitBreaker(new CircuitBreakers(registry, true))));
        var request = feign.Request.create(feign.Request.HttpMethod.POST, "http://user-service/x", Map.of(), null, StandardCharsets.UTF_8, null);
        for (int i = 0; i < 30; i++) client.execute(request, new feign.Request.Options());
        assertThat(registry.circuitBreaker(CircuitBreakers.USER_LOYALTY).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
