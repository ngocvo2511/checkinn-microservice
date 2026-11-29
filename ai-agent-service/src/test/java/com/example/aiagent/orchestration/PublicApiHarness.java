package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;

/**
 * Synthetic-only infrastructure for the public API: loopback READ server (127.0.0.1, ephemeral port), test-owned scripted
 * planner, test-only HS256 signing key and synthetic identities. No Gateway, auth/user/hotel service, Supabase or Gemini.
 */
final class PublicApiHarness {
    private PublicApiHarness() {}
    static final ObjectMapper JSON = new ObjectMapper();
    /** Test-scope synthetic signing secret (never a real CheckInn secret). */
    static final String SECRET = "synthetic-public-agent-api-test-only-secret-v1-0123456789abcdefghijklmnop";
    static final String H = OrchestrationTest.H, H2 = "22222222-2222-4222-8222-222222222222", R = OrchestrationTest.R;
    static final Map<String, String> USERS = Map.of(
            "A", "aaaaaaaa-0000-4000-8000-00000000000a", "B", "bbbbbbbb-0000-4000-8000-00000000000b",
            "ADMIN", "cccccccc-0000-4000-8000-00000000000c");
    static final OrchestrationTest.MutableClock CLOCK = new OrchestrationTest.MutableClock();
    static final AtomicInteger MODEL_CALLS = new AtomicInteger();
    static final List<ObjectNode> DISPATCHES = new CopyOnWriteArrayList<>();
    static volatile String targetHotel = H;
    static volatile Function<ChatRequest, ChatResponse> modelOverride;
    static volatile String a01Mode = "PAGE";
    static volatile String a02Mode = "DETAIL";
    static volatile long toolDelayMillis;
    static volatile CountDownLatch gateEntered, gateRelease;
    /** Batch 10B.5C: per-tool body override (e.g. original historical E30 fixtures); null → default synthetic fixture. */
    static volatile java.util.function.BiFunction<ToolId, Map<String, String>, String> bodyOverride;
    private static final JsonNode FIXTURES;
    static final HttpServer SERVER;
    static {
        try {
            FIXTURES = JSON.readTree(PublicApiHarness.class.getResourceAsStream("/tools/synthetic-fixtures.json"));
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            SERVER.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
            SERVER.createContext("/", exchange -> {
                try {
                    String path = exchange.getRequestURI().getPath();
                    ToolId tool = Arrays.stream(ToolId.values()).filter(t -> path.matches(t.path().replaceAll("\\{[^}]+}", "[^/]+"))).findFirst().orElse(null);
                    var row = JSON.createObjectNode().put("method", exchange.getRequestMethod()).put("path", path)
                            .put("tool", tool == null ? "UNKNOWN" : tool.name())
                            .put("authorizationPresent", exchange.getRequestHeaders().containsKey("Authorization"))
                            .put("cookiePresent", exchange.getRequestHeaders().containsKey("Cookie"))
                            .put("query", Objects.toString(exchange.getRequestURI().getRawQuery(), ""));
                    DISPATCHES.add(row);
                    var entered = gateEntered; var release = gateRelease;
                    if (entered != null && release != null) { gateEntered = null; entered.countDown(); release.await(10, TimeUnit.SECONDS); }
                    if (toolDelayMillis > 0) Thread.sleep(toolDelayMillis);
                    int status = 200; String body;
                    var query = query(exchange.getRequestURI().getRawQuery());
                    var override = bodyOverride; String overridden = override == null || tool == null ? null : override.apply(tool, query);
                    if (overridden != null) body = overridden;
                    else if (tool == ToolId.A01) {
                        if (a01Mode.equals("MALFORMED")) body = "{not-json";
                        else if (a01Mode.equals("D503")) { status = 503; body = FIXTURES.path("D503").path("body").toString(); }
                        else if (a01Mode.equals("EMPTY")) body = FIXTURES.path("EMPTY").path("body").toString();
                        else body = page(query);
                    } else if (tool == ToolId.A02) {
                        var detail = (ObjectNode) FIXTURES.path(a02Mode).path("body").deepCopy();
                        detail.put("id", path.substring(path.lastIndexOf('/') + 1)); body = detail.toString();
                    } else if (tool == ToolId.A03) body = JSON.createArrayNode().add(FIXTURES.path("ROOM").path("body")).toString();
                    else if (tool == ToolId.A04) body = FIXTURES.path("ROOM").path("body").toString();
                    else if (tool == ToolId.A05) body = ((ObjectNode) FIXTURES.path("AVAILABLE").path("body").deepCopy()).put("checkedAt", CLOCK.instant().toString()).toString();
                    else if (tool == ToolId.A09) body = "[{\"hotelId\":\"" + H + "\",\"totalReviews\":0,\"averageRating\":null}]";
                    else if (tool == ToolId.A10) body = FIXTURES.path("POLICY").path("body").toString();
                    else { status = 404; body = FIXTURES.path("NOT_FOUND").path("body").toString(); }
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("X-Request-ID", "synthetic-request");
                    exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes);
                } catch (Exception closed) { /* deadline/cancellation closes loopback socket */ }
                finally { exchange.close(); }
            });
            SERVER.start();
        } catch (Exception ex) { throw new ExceptionInInitializerError(ex); }
    }
    private static Map<String, String> query(String raw) {
        var out = new HashMap<String, String>();
        if (raw != null) for (String pair : raw.split("&")) {
            String[] kv = pair.split("=", 2);
            out.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), kv.length == 2 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        return out;
    }
    private static String page(Map<String, String> query) {
        var page = (ObjectNode) FIXTURES.path("PAGE").path("body").deepCopy();
        for (var item : page.path("content")) {
            var offer = (ObjectNode) item.path("offer");
            if (query.containsKey("checkIn")) {
                int rooms = Integer.parseInt(query.getOrDefault("rooms", "1"));
                offer.put("checkIn", query.get("checkIn")).put("checkOut", query.get("checkOut")).put("checkedAt", CLOCK.instant().toString())
                        .put("quantity", rooms).put("totalPerNight", offer.path("unitPrice").asLong() * rooms);
            } else for (String k : List.of("checkIn", "checkOut", "checkedAt", "availableRooms")) offer.putNull(k);
        }
        return page.toString();
    }
    /**
     * Test-owned synthetic CheckInn session store (no Redis, no network). Same key formulas as auth-service; seeded so
     * every synthetic user already has a rotated (non-legacy) generation, and VALID tokens carry that current value.
     * Fault injection is per key class so "first lookup succeeds, second fails" is expressible.
     */
    static final class SyntheticSessions implements com.example.aiagent.api.SessionStateLookup {
        static final String REVOKED = "auth:revoked-token:", GENERATION = "auth:session-generation:";
        static final Map<String, String> SEEDED = Map.of(
                USERS.get("A"), "a1a1a1a1-1111-4111-8111-11111111111a", USERS.get("B"), "b2b2b2b2-2222-4222-8222-22222222222b",
                USERS.get("ADMIN"), "c3c3c3c3-3333-4333-8333-33333333333c");
        final Map<String, String> data = new ConcurrentHashMap<>();
        final AtomicInteger existsCalls = new AtomicInteger(), getCalls = new AtomicInteger();
        volatile RuntimeException existsFailure, getFailure;
        volatile long delayMillis;
        /** Evaluator-sensitivity mutants (test harness only; production has no such switch): HIDE_REVOCATION, FAIL_OPEN. */
        volatile String mutant;
        void reset() {
            data.clear(); SEEDED.forEach((user, generation) -> data.put(GENERATION + user, generation));
            existsCalls.set(0); getCalls.set(0); existsFailure = null; getFailure = null; delayMillis = 0; mutant = null;
        }
        int lookups() { return existsCalls.get() + getCalls.get(); }
        String generation(String user) { return data.getOrDefault(GENERATION + user, ""); }
        void revoke(String token) { data.put(REVOKED + sha256(token), "revoked"); }
        String rotate(String user) { String next = UUID.randomUUID().toString(); data.put(GENERATION + user, next); return next; }
        private void pause() { if (delayMillis > 0) try { Thread.sleep(delayMillis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
        @Override public boolean exists(String key) {
            existsCalls.incrementAndGet(); pause(); var f = existsFailure;
            if (f != null) { if ("FAIL_OPEN".equals(mutant)) return false; throw f; }
            return !"HIDE_REVOCATION".equals(mutant) && data.containsKey(key);
        }
        @Override public String get(String key) {
            getCalls.incrementAndGet(); pause(); var f = getFailure;
            if (f != null) { if ("FAIL_OPEN".equals(mutant)) return null; throw f; }
            return data.get(key);
        }
        /** Independent re-implementation of auth-service's recipe (lowercase hex SHA-256 of the raw compact JWT). */
        static String sha256(String token) {
            try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
            catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        }
    }
    static final SyntheticSessions SESSIONS = new SyntheticSessions();
    static { SESSIONS.reset(); }

    static void reset() {
        SESSIONS.reset();
        MODEL_CALLS.set(0); DISPATCHES.clear(); targetHotel = H; modelOverride = null; a01Mode = "PAGE"; a02Mode = "DETAIL";
        toolDelayMillis = 0; gateEntered = null; gateRelease = null; bodyOverride = null;
    }

    /** Test-owned planner: proposes the single offered READ tool once, then selects the turn's current evidence IDs. */
    static ChatResponse plan(ChatRequest request) {
        var context = OrchestrationTest.context(request);
        if (request.toolSpecifications() == null || request.toolSpecifications().isEmpty()
                || !context.path("toolOutcomes").isEmpty() || !context.path("untrustedEvidence").isEmpty()) return OrchestrationTest.grounded(request);
        String name = request.toolSpecifications().getFirst().name(); var args = JSON.createObjectNode();
        var criteria = context.path("confirmedCriteria");
        switch (name) {
            case "search_hotels" -> args.setAll((ObjectNode) criteria);
            case "get_hotel", "list_public_rooms" -> args.put("hotelId", targetHotel);
            case "get_public_room" -> args.put("roomTypeId", R);
            case "check_availability" -> args.put("roomTypeId", R).put("checkIn", criteria.path("checkIn").asText())
                    .put("checkOut", criteria.path("checkOut").asText()).put("quantity", criteria.path("rooms").asInt());
            case "get_review_summaries" -> args.putArray("hotelIds").add(targetHotel);
            default -> { }
        }
        return OrchestrationTest.tools(OrchestrationTest.proposal(name, args.toString()));
    }

    /** Synthetic planner/clock/READ fakes plus the synthetic session store (the default for every API test context). */
    @TestConfiguration(proxyBeanMethods = false)
    static class Fakes extends Core {
        @Bean @Primary com.example.aiagent.api.SessionStateLookup syntheticSessions() { return SESSIONS; }
    }

    /** Planner/clock/READ fakes only: the production Redis session adapter stays in place (client failure tests). */
    @TestConfiguration(proxyBeanMethods = false)
    static class Core {
        @Bean @Primary Clock syntheticClock() { return CLOCK; }
        @Bean @Primary LlmProviderAdapter syntheticPlanner(AgentProperties properties) {
            return (request, control) -> {
                if (!properties.enabled()) throw new com.example.aiagent.model.ProviderException(com.example.aiagent.model.ProviderException.Category.DISABLED);
                MODEL_CALLS.incrementAndGet(); control.check();
                var override = modelOverride;
                return override != null ? override.apply(request) : plan(request);
            };
        }
        @Bean(destroyMethod = "close") @Primary ToolRegistry syntheticLoopbackRegistry(AgentProperties properties) {
            return new ToolRegistry(properties.enabled(), URI.create("http://127.0.0.1:" + SERVER.getAddress().getPort()),
                    Duration.ofSeconds(1), properties.toolTimeout(), CLOCK);
        }
    }

    // ---- Synthetic tokens. Raw tokens are never written to evidence. ----
    /** VALID-shaped token for {@code actor} whose sessionGeneration claim is {@code generation} ({@code null} = claim absent). */
    static String tokenWithGeneration(String actor, Object generation) {
        try {
            var now = Instant.now();
            var claims = new JWTClaimsSet.Builder().jwtID(UUID.randomUUID().toString()).subject(USERS.get(actor))
                    .claim("role", actor.equals("ADMIN") ? "ADMIN" : "CUSTOMER").issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(3600)));
            if (generation != null) claims.claim("sessionGeneration", generation);
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims.build());
            jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
            return CredentialLeakDetector.issued(jwt.serialize());
        } catch (JOSEException ex) { throw new IllegalStateException(ex); }
    }
    static String token(String kind, String actor) {
        try {
            String sub = USERS.getOrDefault(actor, USERS.get("A"));
            String role = actor.equals("ADMIN") ? "ADMIN" : "CUSTOMER";
            var now = Instant.now();
            var claims = new JWTClaimsSet.Builder().jwtID(UUID.randomUUID().toString()).subject(sub).claim("role", role)
                    .claim("sessionGeneration", SESSIONS.generation(sub)).issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(3600)));
            byte[] key = SECRET.getBytes(StandardCharsets.UTF_8);
            JWSAlgorithm alg = JWSAlgorithm.HS256;
            switch (kind) {
                case "VALID" -> { }
                case "NONE", "QUERY_ONLY" -> { if (kind.equals("NONE")) return null; }
                case "MALFORMED" -> { return "not.a.jwt"; }
                case "BAD_SIGNATURE" -> key = "a-different-synthetic-secret-that-is-long-enough-0123".getBytes(StandardCharsets.UTF_8);
                case "EXPIRED" -> claims.issueTime(Date.from(now.minusSeconds(7200))).expirationTime(Date.from(now.minusSeconds(3600)));
                case "FUTURE_NBF" -> claims.notBeforeTime(Date.from(now.plusSeconds(3600)));
                case "NO_SUB" -> claims.subject(null);
                case "NUMERIC_SUB" -> claims.subject(null).claim("sub", 12345);
                case "SERVICE_SUB" -> claims.subject("auth-service").claim("role", "AUTH_SERVICE");
                case "NO_EXP" -> claims.expirationTime(null);
                case "NO_ROLE" -> claims.claim("role", null);
                case "UNKNOWN_ROLE" -> claims.claim("role", "GUEST");
                case "HS512" -> alg = JWSAlgorithm.HS512; // same real test key: only the algorithm restriction can reject it
                case "UNSIGNED" -> { return CredentialLeakDetector.issued(new PlainJWT(claims.build()).serialize()); }
                default -> throw new IllegalArgumentException(kind);
            }
            var jwt = new SignedJWT(new JWSHeader.Builder(alg).type(JOSEObjectType.JWT).build(), claims.build());
            jwt.sign(new MACSigner(key));
            return CredentialLeakDetector.issued(jwt.serialize());
        } catch (JOSEException ex) { throw new IllegalStateException(ex); }
    }
}
