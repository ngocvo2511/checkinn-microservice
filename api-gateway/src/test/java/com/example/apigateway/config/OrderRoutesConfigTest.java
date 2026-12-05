package com.example.apigateway.config;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPatternParser;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Guards the order-service route: trips, orders and order admin paths reach lb://order-service unchanged. */
class OrderRoutesConfigTest {

    static List<Map<String, Object>> routes;
    static String includeExpression;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void load() throws Exception {
        try (InputStream in = OrderRoutesConfigTest.class.getResourceAsStream("/application.yml")) {
            Map<String, Object> root = new Yaml().load(in);
            Map<String, Object> gateway = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) root.get("spring")).get("cloud")).get("gateway");
            routes = (List<Map<String, Object>>) gateway.get("routes");
            includeExpression = (String) ((Map<String, Object>) ((Map<String, Object>) gateway.get("discovery")).get("locator"))
                    .get("include-expression");
        }
    }

    @SuppressWarnings("unchecked")
    static String firstMatchingUri(String path) {
        PathPatternParser parser = new PathPatternParser();
        PathContainer container = PathContainer.parsePath(path);
        for (Map<String, Object> route : routes) {
            for (String predicate : (List<String>) route.get("predicates")) {
                if (predicate.startsWith("Path=") && Arrays.stream(predicate.substring(5).split(","))
                        .anyMatch(pattern -> parser.parse(pattern.trim()).matches(container))) {
                    return route.get("uri").toString();
                }
            }
        }
        return null;
    }

    private static Map<String, Object> orderRoute() {
        return routes.stream().filter(route -> "order-service".equals(route.get("id"))).findFirst().orElseThrow();
    }

    @Test
    void tripOrderAndAdminOrderPathsRouteToOrderService() {
        for (String path : List.of("/api/trips", "/api/trips/7d0c/days/1/items", "/api/orders", "/api/orders/abc/legs/x/replace",
                "/api/orders/payments/vnpay/ipn", "/api/orders/payments/vnpay/return", "/api/admin/orders/refunds",
                "/api/admin/orders/attention")) {
            assertThat(firstMatchingUri(path)).as(path).isEqualTo("lb://order-service");
        }
    }

    @Test
    void otherAdminAndBookingPathsAreUnaffected() {
        assertThat(firstMatchingUri("/api/bookings/123")).isEqualTo("lb://booking-service");
        assertThat(firstMatchingUri("/api/admin/ordersX")).isNotEqualTo("lb://order-service");
        assertThat(firstMatchingUri("/api/tours/1")).isEqualTo("lb://tour-service");
    }

    @Test
    void discoveryLocatorDoesNotExposeOrderService() {
        var include = new org.springframework.expression.spel.standard.SpelExpressionParser().parseExpression(includeExpression);
        java.util.function.Predicate<String> included = serviceId -> Boolean.TRUE.equals(include.getValue(
                new org.springframework.cloud.client.DefaultServiceInstance("i", serviceId, "localhost", 80, false), Boolean.class));
        assertThat(included.test("ORDER-SERVICE")).isFalse();
        assertThat(included.test("order-service")).isFalse();
        assertThat(included.test("BOOKING-SERVICE")).isTrue();
    }

    @Test
    void pathsPassThroughAndIdentityHeadersAreStripped() {
        String filters = String.valueOf(orderRoute().get("filters"));
        assertThat(filters).doesNotContain("RewritePath", "StripPrefix");
        assertThat(filters).contains("RemoveRequestHeader=X-User-Id", "RemoveRequestHeader=X-User-Role");
    }
}
