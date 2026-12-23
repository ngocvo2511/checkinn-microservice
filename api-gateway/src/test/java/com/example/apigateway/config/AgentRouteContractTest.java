package com.example.apigateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.yaml.snakeyaml.Yaml;

/**
 * Batch 10B.5C: the actual Gateway runtime routes the five Public Agent API endpoints to a loopback upstream unchanged
 * (method, path, query, body, Authorization), strips client identity headers, proxies upstream status/headers/body,
 * never retries a POST, applies the route-specific timeout (not the global one) and exposes nothing else of the Agent.
 * The upstream is a JDK HttpServer; no Eureka, Agent, Redis or other service is involved.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "eureka.client.enabled=false", "spring.cloud.discovery.enabled=false",
        "spring.cloud.gateway.discovery.locator.enabled=false", "spring.boot.admin.client.enabled=false",
        "spring.cloud.gateway.httpclient.response-timeout=1s", "spring.cloud.gateway.httpclient.connect-timeout=300",
        "AGENT_GATEWAY_RESPONSE_TIMEOUT_MS=3000"})
class AgentRouteContractTest {
    record Seen(String method, String path, String query, String body, String authorization, boolean userIdHeader, boolean roleHeader) {}
    static final List<Seen> seen = new CopyOnWriteArrayList<>();
    static final HttpServer upstream = start();
    static final String BEARER = "Bearer synthetic.compact.token-for-routing-only";

    static HttpServer start() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
            server.createContext("/", exchange -> {
                try {
                    String path = exchange.getRequestURI().getRawPath();
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    var headers = exchange.getRequestHeaders();
                    seen.add(new Seen(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(), body,
                            headers.getFirst("Authorization"), headers.containsKey("X-User-Id"), headers.containsKey("X-User-Role")));
                    int status = path.endsWith("/fail503") ? 503 : exchange.getRequestMethod().equals("POST") && path.equals("/api/agent/conversations") ? 201 : 200;
                    if (path.endsWith("/slow")) Thread.sleep(2000);
                    if (path.endsWith("/hang")) Thread.sleep(6000);
                    if (exchange.getRequestMethod().equals("DELETE")) { // Phase 9: 204 without a body
                        exchange.getResponseHeaders().set("Cache-Control", "no-store");
                        exchange.sendResponseHeaders(204, -1);
                        return;
                    }
                    byte[] out = (status == 503
                            ? "{\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\",\"message\":\"Service temporarily unavailable\",\"requestId\":\"upstream-req-1\"}"
                            : "{\"conversationId\":\"AAAAAAAAAAAAAAAAAAAAAA\",\"revision\":0,\"echo\":" + (body.isEmpty() ? "null" : body) + "}").getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("Cache-Control", "no-store");
                    exchange.getResponseHeaders().set("X-Request-ID", "upstream-req-1");
                    exchange.sendResponseHeaders(status, out.length);
                    exchange.getResponseBody().write(out);
                } catch (Exception closed) { /* Gateway closed the exchange (timeout) */ }
                finally { exchange.close(); }
            });
            server.start();
            return server;
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }
    @AfterAll static void stop() { upstream.stop(0); }
    @DynamicPropertySource static void agentUri(DynamicPropertyRegistry registry) {
        registry.add("AGENT_SERVICE_URI", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
    }
    @LocalServerPort int port;
    WebTestClient client() { return WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).responseTimeout(Duration.ofSeconds(15)).build(); }
    @BeforeEach void clear() { seen.clear(); }

    @Test void sixEndpointsForwardMethodPathBodyAndAuthorizationUnchangedAndStripIdentityHeaders() {
        String id = "AAAAAAAAAAAAAAAAAAAAAA";
        record Call(HttpMethod method, String path, String body) {}
        var calls = List.of(new Call(HttpMethod.POST, "/api/agent/conversations", "{}"),
                new Call(HttpMethod.GET, "/api/agent/conversations/" + id, null),
                new Call(HttpMethod.POST, "/api/agent/conversations/" + id + "/messages", "{\"message\":\"Tìm khách sạn ở Đà Lạt\",\"expectedRevision\":0}"),
                new Call(HttpMethod.POST, "/api/agent/conversations/" + id + "/selections", "{\"expectedRevision\":1,\"reference\":\"ref_abcdefghijklmnopqrstuvwxyzABCDEF\"}"),
                new Call(HttpMethod.POST, "/api/agent/conversations/" + id + "/confirmations", "{\"expectedRevision\":2,\"confirmationType\":\"OCCUPANCY\",\"occupancy\":{\"adults\":2,\"children\":0,\"rooms\":1}}"),
                new Call(HttpMethod.POST, "/api/agent/conversations/" + id + "/reads", "{\"expectedRevision\":3,\"readType\":\"CANCELLATION_POLICY\"}"));
        for (var call : calls) {
            var request = client().method(call.method()).uri(call.path()).header("Authorization", BEARER)
                    .header("X-User-Id", "spoofed-user").header("X-User-Role", "ADMIN");
            var response = (call.body() == null ? request : request.contentType(MediaType.APPLICATION_JSON).bodyValue(call.body())).exchange();
            response.expectStatus().isEqualTo(call.method() == HttpMethod.POST && call.path().equals("/api/agent/conversations") ? 201 : 200)
                    .expectHeader().valueEquals("Cache-Control", "no-store")
                    .expectHeader().valueEquals("X-Request-ID", "upstream-req-1")
                    .expectBody().jsonPath("$.conversationId").isEqualTo(id);
        }
        assertThat(seen).hasSize(6);
        for (int i = 0; i < calls.size(); i++) {
            var s = seen.get(i); var c = calls.get(i);
            assertThat(s.method()).isEqualTo(c.method().name());
            assertThat(s.path()).isEqualTo(c.path());
            assertThat(s.body()).isEqualTo(c.body() == null ? "" : c.body());
            assertThat(s.authorization()).isEqualTo(BEARER); // never rewritten or dropped
            assertThat(s.userIdHeader()).isFalse(); assertThat(s.roleHeader()).isFalse();
        }
    }

    /** Phase 9: DELETE of one conversation is routed unchanged (204, no body) and the browser preflight allows it. */
    @Test void deleteIsForwardedAndAllowedByCorsPreflight() {
        String path = "/api/agent/conversations/AAAAAAAAAAAAAAAAAAAAAA";
        client().delete().uri(path).header("Authorization", BEARER).header("X-User-Id", "spoofed-user").exchange()
                .expectStatus().isNoContent().expectHeader().valueEquals("Cache-Control", "no-store").expectBody().isEmpty();
        assertThat(seen).singleElement().satisfies(s -> {
            assertThat(s.method()).isEqualTo("DELETE"); assertThat(s.path()).isEqualTo(path);
            assertThat(s.authorization()).isEqualTo(BEARER); assertThat(s.userIdHeader()).isFalse();
        });
        client().options().uri(path).header("Origin", "http://localhost:3000").header("Access-Control-Request-Method", "DELETE")
                .header("Access-Control-Request-Headers", "authorization").exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:3000")
                .expectHeader().value("Access-Control-Allow-Methods", methods -> assertThat(methods).contains("DELETE"));
        assertThat(seen).hasSize(1); // the preflight is answered by the Gateway, never forwarded
    }

    @Test void queryIsPreserved() {
        // Pre-encoded URI: WebTestClient's string template would re-encode '%' itself.
        client().get().uri(java.net.URI.create("http://127.0.0.1:" + port + "/api/agent/conversations/AAAAAAAAAAAAAAAAAAAAAA?view=snapshot&x=%C4%90"))
                .exchange().expectStatus().isOk();
        assertThat(seen).singleElement().satisfies(s -> assertThat(s.query()).isEqualTo("view=snapshot&x=%C4%90"));
    }

    @Test void onlyTheConversationResourceIsRoutedAndApiV1StaysWithHotelService() {
        for (String path : List.of("/api/agent/actuator/health", "/api/agent", "/api/agent/internal/evaluation", "/api/agent/itineraries", "/api/agent/itineraries/other", "/api/agentx/conversations",
                "/ai-agent-service/actuator/health", "/ai-agent-service/api/agent/conversations"))
            client().get().uri(path).exchange().expectStatus().isNotFound();
        // /api/v1/** keeps its hotel-service route (no Eureka instance here → Gateway 503), never the Agent.
        client().get().uri("/api/v1/agent/conversations").exchange().expectStatus().isEqualTo(503);
        assertThat(seen).isEmpty();
    }

    @Test void upstreamErrorIsProxiedUnchangedAndPostIsNeverRetried() {
        client().post().uri("/api/agent/conversations/AAAAAAAAAAAAAAAAAAAAAA/fail503").contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"x\",\"expectedRevision\":0}").exchange()
                .expectStatus().isEqualTo(503).expectHeader().valueEquals("Cache-Control", "no-store")
                .expectBody().jsonPath("$.code").isEqualTo("DEPENDENCY_UNAVAILABLE").jsonPath("$.requestId").isEqualTo("upstream-req-1");
        assertThat(seen).hasSize(1);
    }

    @Test void routeSpecificTimeoutAppliesInsteadOfGlobalAndTimeoutIsNotReplayed() throws Exception {
        // 2s upstream > 1s global timeout, < 3s route timeout: the Agent route is not cut by the global default.
        client().post().uri("/api/agent/conversations/AAAAAAAAAAAAAAAAAAAAAA/slow").contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}").exchange().expectStatus().isOk();
        long started = System.nanoTime();
        client().post().uri("/api/agent/conversations/AAAAAAAAAAAAAAAAAAAAAA/hang").contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}").exchange().expectStatus().isEqualTo(504).expectBody().jsonPath("$.code").isEqualTo("DEPENDENCY_TIMEOUT");
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
        assertThat(elapsedMillis).isBetween(2500L, 5500L);
        Thread.sleep(500);
        assertThat(seen.stream().filter(s -> s.path().endsWith("/hang"))).hasSize(1); // no automatic replay after timeout
    }

    @Test @SuppressWarnings("unchecked") void configuredRouteHasNoRetryAndLocatorExcludesAgent() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
            Map<String, Object> root = new Yaml().load(in);
            var gateway = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) root.get("spring")).get("cloud")).get("gateway");
            var routes = (List<Map<String, Object>>) gateway.get("routes");
            var agent = routes.stream().filter(r -> "ai-agent-service".equals(r.get("id"))).toList();
            assertThat(agent).hasSize(1);
            assertThat(String.valueOf(agent.getFirst().get("filters"))).doesNotContain("Retry", "RewritePath", "StripPrefix", "SetRequestHeader", "AddRequestHeader");
            assertThat(String.valueOf(gateway.get("default-filters"))).doesNotContain("Retry");
            assertThat(routes.stream().filter(r -> !"ai-agent-service".equals(r.get("id"))).map(r -> String.valueOf(r.get("predicates")))
                    .filter(p -> p.contains("/api/agent")))
                    .containsExactly("[Path=/api/agent/itineraries/plan]", "[Path=/api/agent/itineraries/evaluate]");
            for (var limited : Map.of("ai-agent-itinerary-plan", 3, "ai-agent-itinerary-evaluate", 1).entrySet()) {
                var filters = String.valueOf(routes.stream().filter(r -> limited.getKey().equals(r.get("id"))).findFirst().orElseThrow().get("filters"));
                assertThat(filters).contains("RemoveRequestHeader=X-User-Id", "RemoveRequestHeader=X-User-Role", "RequestRateLimiter",
                        "redis-rate-limiter.replenishRate=1", "redis-rate-limiter.burstCapacity=60",
                        "redis-rate-limiter.requestedTokens=" + limited.getValue(), "#{@socialUserKeyResolver}").doesNotContain("Retry", "RewritePath");
            }
            var locator = (Map<String, Object>) ((Map<String, Object>) gateway.get("discovery")).get("locator");
            var include = new SpelExpressionParser().parseExpression((String) locator.get("include-expression"));
            java.util.function.Predicate<String> included = id -> Boolean.TRUE.equals(include.getValue(new DefaultServiceInstance("i", id, "localhost", 80, false), Boolean.class));
            assertThat(included.test("AI-AGENT-SERVICE")).isFalse(); assertThat(included.test("ai-agent-service")).isFalse();
            assertThat(included.test("TRAVEL-SOCIAL-SERVICE")).isFalse(); assertThat(included.test("HOTEL-SERVICE")).isTrue();
        }
    }
}
