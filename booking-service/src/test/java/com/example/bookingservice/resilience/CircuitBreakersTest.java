package com.example.bookingservice.resilience;

import static org.assertj.core.api.Assertions.*;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

class CircuitBreakersTest {
    private final CircuitBreakerRegistry registry = TestBreakers.registry();
    private final CircuitBreakers breakers = new CircuitBreakers(registry, true);

    @Test void timeoutsOpenTheBreakerAndTheNextCallIsNotSent() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> breakers.call("hotel-inventory", () -> { throw new ResourceAccessException("timeout"); }))
                    .isInstanceOf(ResourceAccessException.class);
        }
        assertThat(registry.circuitBreaker("hotel-inventory").getState()).isEqualTo(CircuitBreaker.State.OPEN);

        var sent = new AtomicInteger();
        long started = System.nanoTime();
        assertThatThrownBy(() -> breakers.call("hotel-inventory", sent::incrementAndGet))
                .isInstanceOfSatisfying(CircuitOpenException.class, open -> {
                    assertThat(open.breaker()).isEqualTo("hotel-inventory");
                    assertThat(open.retryAfter()).hasSeconds(15);
                });
        assertThat(System.nanoTime() - started).isLessThan(100_000_000L);
        assertThat(sent).hasValue(0);
    }

    @Test void aServiceWithNoInstanceLeftCountsAsAnOutageAndReachesCallersAsResourceAccess() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> breakers.call("hotel-catalog", () -> { throw new IllegalStateException("No instances available for hotel-service"); }))
                    .isInstanceOf(ResourceAccessException.class)
                    .hasRootCauseInstanceOf(IllegalStateException.class);
        }
        assertThat(registry.circuitBreaker("hotel-catalog").getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test void theRetryingLoadBalancerFormOfAMissingInstanceAlsoCounts() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> breakers.call("hotel-inventory", () -> {
                throw new IllegalArgumentException("Service Instance cannot be null, serviceId: hotel-service");
            })).isInstanceOf(ResourceAccessException.class);
        }
        assertThat(registry.circuitBreaker("hotel-inventory").getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test void otherIllegalStatesStayProgrammingErrors() {
        for (int i = 0; i < 20; i++) {
            assertThatThrownBy(() -> breakers.call("hotel-catalog", () -> { throw new IllegalStateException("bug"); }))
                    .isExactlyInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> breakers.call("hotel-catalog", () -> { throw new IllegalArgumentException("Catalog resource not found"); }))
                    .isExactlyInstanceOf(IllegalArgumentException.class);
        }
        assertThat(registry.circuitBreaker("hotel-catalog").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test void businessRejectionsNeverOpenTheBreaker() {
        for (int i = 0; i < 50; i++) {
            assertThatThrownBy(() -> breakers.call("hotel-inventory", () -> {
                throw HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict", null, null, StandardCharsets.UTF_8);
            })).isInstanceOf(HttpClientErrorException.class);
            assertThatThrownBy(() -> breakers.call("hotel-inventory", () -> { throw new IllegalArgumentException("not found"); }))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(registry.circuitBreaker("hotel-inventory").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test void serverErrorResultsCountAsFailures() {
        for (int i = 0; i < 10; i++) breakers.call("user-loyalty", () -> 503, status -> status >= 500);
        assertThat(registry.circuitBreaker("user-loyalty").getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test void oneDependencyFailingDoesNotOpenAnother() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> breakers.call("user-loyalty", () -> {
                throw new HttpServerErrorException(HttpStatus.BAD_GATEWAY);
            })).isInstanceOf(HttpServerErrorException.class);
        }
        assertThat(breakers.call("hotel-inventory", () -> "held")).isEqualTo("held");
        assertThat(registry.circuitBreaker("hotel-inventory").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test void successfulTrialCallsCloseAHalfOpenBreaker() {
        CircuitBreaker breaker = registry.circuitBreaker("hotel-catalog");
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
        for (int i = 0; i < 3; i++) breakers.call("hotel-catalog", () -> "room");
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test void failedTrialCallOpensTheBreakerAgain() {
        CircuitBreaker breaker = registry.circuitBreaker("hotel-catalog");
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> breakers.call("hotel-catalog", () -> { throw new ResourceAccessException("down"); }))
                    .isInstanceOf(ResourceAccessException.class);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test void ioCallsRejectedWhileOpenCarryTheCircuitOpenCause() {
        registry.circuitBreaker("user-loyalty").transitionToOpenState();
        assertThatThrownBy(() -> breakers.callIo("user-loyalty", () -> "sent", r -> false))
                .isInstanceOf(IOException.class)
                .satisfies(error -> assertThat(CircuitOpenException.in(error)).isPresent());
    }

    @Test void ioFailuresAndRedisTimeoutsCount() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> breakers.callIo("user-loyalty", () -> { throw new SocketTimeoutException("read"); }, r -> false))
                    .isInstanceOf(SocketTimeoutException.class);
            assertThatThrownBy(() -> breakers.call("hold-admission-store", () -> { throw new QueryTimeoutException("redis"); }))
                    .isInstanceOf(QueryTimeoutException.class);
        }
        assertThat(registry.circuitBreaker("user-loyalty").getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(registry.circuitBreaker("hold-admission-store").getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test void disabledBreakersAlwaysSendTheCall() {
        var off = new CircuitBreakers(registry, false);
        var sent = new AtomicInteger();
        for (int i = 0; i < 30; i++) {
            assertThatThrownBy(() -> off.call("hotel-inventory", () -> { sent.incrementAndGet(); throw new ResourceAccessException("timeout"); }))
                    .isInstanceOf(ResourceAccessException.class);
        }
        assertThat(sent).hasValue(30);
        assertThat(registry.circuitBreaker("hotel-inventory").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test void feignClassification() {
        var request = feign.Request.create(feign.Request.HttpMethod.POST, "http://user-service/x", java.util.Map.of(), null, StandardCharsets.UTF_8, null);
        assertThat(RemoteFailures.isFailure(new feign.RetryableException(-1, "io", feign.Request.HttpMethod.POST, (Long) null, request))).isTrue();
        assertThat(RemoteFailures.isFailure(new feign.FeignException.ServiceUnavailable("503", request, null, null))).isTrue();
        assertThat(RemoteFailures.isFailure(new feign.FeignException.Conflict("409", request, null, null))).isFalse();
        assertThat(RemoteFailures.isFailure(new feign.FeignException.BadRequest("400", request, null, null))).isFalse();
    }
}
