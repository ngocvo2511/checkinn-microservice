package com.example.apigateway.config;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.factory.RequestRateLimiterGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.util.pattern.PathPatternParser;
import org.yaml.snakeyaml.Yaml;
import reactor.core.publisher.Mono;

import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountSecurityRoutesTest {

    static Map<String, Object> gateway;
    static List<Map<String, Object>> routes;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void load() throws Exception {
        try (InputStream in = AccountSecurityRoutesTest.class.getResourceAsStream("/application.yml")) {
            Map<String, Object> root = new Yaml().load(in);
            gateway = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) root.get("spring")).get("cloud")).get("gateway");
            routes = (List<Map<String, Object>>) gateway.get("routes");
        }
    }

    @SuppressWarnings("unchecked")
    static String firstMatchingRoute(String path) {
        PathPatternParser parser = new PathPatternParser();
        PathContainer container = PathContainer.parsePath(path);
        for (Map<String, Object> route : routes) {
            for (String predicate : (List<String>) route.get("predicates")) {
                if (predicate.startsWith("Path=") && Arrays.stream(predicate.substring(5).split(","))
                        .anyMatch(pattern -> parser.parse(pattern.trim()).matches(container))) {
                    return route.get("id").toString();
                }
            }
        }
        return null;
    }

    static MockServerWebExchange exchange(String path, String remote, String forwardedFor) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.post(path)
                .remoteAddress(new InetSocketAddress(remote, 50000));
        if (forwardedFor != null) request.header("X-Forwarded-For", forwardedFor);
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, Route.async()
                .id("auth-login").uri(URI.create("lb://auth-service")).predicate(ignored -> true).build());
        return exchange;
    }

    @Test
    void discoveryLocatorIsDisabled() {
        @SuppressWarnings("unchecked")
        Map<String, Object> locator = (Map<String, Object>) ((Map<String, Object>) gateway.get("discovery")).get("locator");
        assertThat(locator.get("enabled")).isEqualTo(false);
    }

    @Test
    void sensitiveAuthPathsHitRateLimitedRoutesBeforeTheGenericOne() {
        assertThat(firstMatchingRoute("/api/auth/login")).isEqualTo("auth-login");
        assertThat(firstMatchingRoute("/api/auth/register")).isEqualTo("auth-register");
        assertThat(firstMatchingRoute("/api/auth/register-owner")).isEqualTo("auth-register");
        assertThat(firstMatchingRoute("/api/auth/otp/verify")).isEqualTo("auth-otp");
        assertThat(firstMatchingRoute("/api/auth/otp/resend")).isEqualTo("auth-otp");
        assertThat(firstMatchingRoute("/api/auth/forgot-password")).isEqualTo("auth-password-reset");
        assertThat(firstMatchingRoute("/api/auth/reset-password")).isEqualTo("auth-password-reset");
        assertThat(firstMatchingRoute("/api/auth/refresh")).isEqualTo("auth-service");
    }

    @Test
    void rateLimitedAuthRoutesKeepTheAuthRewrite() {
        for (Map<String, Object> route : routes) {
            if (route.get("id").toString().startsWith("auth-") && !route.get("id").equals("auth-service")) {
                assertThat(String.valueOf(route.get("filters"))).contains("RewritePath=/api/auth/(?<segment>.*)", "clientIpKeyResolver");
            }
        }
    }

    @Test
    void everyServiceStillHasAnExplicitRoute() {
        for (String path : List.of("/api/user/me", "/api/hotel/x", "/api/reports/x", "/api/regulations/x", "/api/agent/conversations",
                "/api/v1/rooms", "/api/bookings/1", "/api/payments/x", "/api/places/x", "/api/social/posts", "/api/transport/x",
                "/api/tours/1", "/api/orders/1", "/api/trips")) {
            assertThat(firstMatchingRoute(path)).as(path).isNotNull();
        }
        assertThat(firstMatchingRoute("/user-service/api/otp/verify")).isNull();
    }

    static boolean blocked(String rawPath) {
        MockServerWebExchange ex = MockServerWebExchange.from(MockServerHttpRequest.method(org.springframework.http.HttpMethod.GET, URI.create(rawPath)));
        return InternalPathBlockFilter.isBlocked(ex.getRequest().getPath().pathWithinApplication());
    }

    @Test
    void internalAndActuatorSegmentsAreBlockedIncludingEncodedForms() {
        assertThat(blocked("/api/bookings/internal/x")).isTrue();
        assertThat(blocked("/actuator/health")).isTrue();
        assertThat(blocked("/api/user/ACTUATOR/env")).isTrue();
        assertThat(blocked("/api/user/internal;x=1/y")).isTrue();
        assertThat(blocked("/api/hotel/%69nternal/hotels/1/owner")).isTrue();
        assertThat(blocked("/api/hotel/%41ctuator/health")).isTrue();
        assertThat(blocked("/api/hotel/%49NTERNAL;a=b/x")).isTrue();
        assertThat(blocked("/api/bookings/1")).isFalse();
        assertThat(blocked("/api/hotel/internals")).isFalse();
    }

    @Test
    void filterAnswers404WithoutCallingTheChain() {
        InternalPathBlockFilter filter = new InternalPathBlockFilter();
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(org.mockito.ArgumentMatchers.any())).thenReturn(Mono.empty());
        MockServerWebExchange blocked = MockServerWebExchange.from(MockServerHttpRequest.method(org.springframework.http.HttpMethod.GET,
                URI.create("/api/hotel/%69nternal/hotels/1/owner")));
        filter.filter(blocked, chain).block();
        assertThat(blocked.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        MockServerWebExchange allowed = MockServerWebExchange.from(MockServerHttpRequest.get("/api/bookings/1"));
        filter.filter(allowed, chain).block();
        assertThat(allowed.getResponse().getStatusCode()).isNull();
    }

    @Test
    void forwardedForIsIgnoredUnlessThePeerIsTrusted() {
        KeyResolver untrusted = new RateLimitKeyConfig().clientIpKeyResolver(List.of());
        assertThat(untrusted.resolve(exchange("/api/auth/login", "203.0.113.7", "1.2.3.4")).block()).isEqualTo("auth-login:ip:203.0.113.7");
        KeyResolver trusted = new RateLimitKeyConfig().clientIpKeyResolver(List.of("10.0.0.1", "10.0.0.2"));
        assertThat(trusted.resolve(exchange("/api/auth/login", "10.0.0.1", "9.9.9.9, 198.51.100.4, 10.0.0.2")).block())
                .isEqualTo("auth-login:ip:198.51.100.4");
        assertThat(trusted.resolve(exchange("/api/auth/login", "203.0.113.7", "1.2.3.4")).block()).isEqualTo("auth-login:ip:203.0.113.7");
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void eleventhRequestFromTheSameIpGets429() {
        Map<String, AtomicInteger> used = new HashMap<>();
        RateLimiter limiter = mock(RateLimiter.class);
        when(limiter.isAllowed(anyString(), anyString())).thenAnswer(call -> {
            boolean allowed = used.computeIfAbsent(call.getArgument(1), k -> new AtomicInteger()).incrementAndGet() <= 10;
            return Mono.just(new RateLimiter.Response(allowed, Map.of()));
        });
        KeyResolver resolver = new RateLimitKeyConfig().clientIpKeyResolver(List.of());
        var filter = new RequestRateLimiterGatewayFilterFactory(limiter, resolver).apply(c -> { });
        GatewayFilterChain chain = ex -> Mono.empty();
        for (int i = 1; i <= 11; i++) {
            MockServerWebExchange ex = exchange("/api/auth/login", "203.0.113.7", null);
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).isEqualTo(i <= 10 ? null : HttpStatus.TOO_MANY_REQUESTS);
        }
        MockServerWebExchange other = exchange("/api/auth/login", "203.0.113.8", null);
        filter.filter(other, chain).block();
        assertThat(other.getResponse().getStatusCode()).isNull();
    }
}
