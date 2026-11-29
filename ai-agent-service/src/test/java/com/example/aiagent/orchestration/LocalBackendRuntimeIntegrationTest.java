package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.*;

/**
 * Batch 10B.6A — LOCAL BACKEND RUNTIME integration. Opt-in: CHECKINN_LOCAL_BACKEND_E2E=true, started by
 * Docs/ai-agent/local-backend-runtime-integration-v1/run_flows.py after runtime.py brought up the test-owned topology.
 *
 * <p>ACTUAL: api-gateway (127.0.0.1:8080, Eureka lb://), hotel-service and booking-service on the test-owned PostgreSQL
 * cluster with synthetic data, auth-service/user-service tokens, the test-owned Redis (session revocation/generation),
 * and this Agent HTTP server (production registry/adapters/projections, PolicyExecutor, store, JWT + Redis session
 * validation, ordered ingress) bound to 127.0.0.1:8092 where the Gateway routes /api/agent/conversations.
 * TEST-OWNED: the scripted FAKE planner (proposes only the single policy-offered READ with criteria/target arguments,
 * then selects current evidence) and a transparent recording pass-through between Agent READ client and Gateway (bytes
 * unchanged; records method/path/query/status only). Live Gemini OFF; no WRITE tool exists; no mock response bodies.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_LOCAL_BACKEND_E2E", matches = "true")
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.port=8092", "server.address=127.0.0.1", "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.gemini.live-enabled=false"})
@Import(LocalBackendRuntimeIntegrationTest.Planner.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LocalBackendRuntimeIntegrationTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final Path EVIDENCE = Path.of("../Docs/ai-agent/local-backend-runtime-integration-v1");
    static final Path PRIVATE = Path.of(System.getenv().getOrDefault("CHECKINN_LOCAL_BACKEND_PRIVATE", "../.local/evidence/batch-10b6a"));
    static final String GATEWAY = "http://127.0.0.1:8080", BASE = "/api/agent/conversations";
    // Synthetic fixture identities (seed-hotel-synthetic.sql). Test-owned; never used by production code.
    static final String H1 = "b6a00000-0000-4000-8000-000000001001", H2 = "b6a00000-0000-4000-8000-000000001002",
            H3 = "b6a00000-0000-4000-8000-000000001003", H4_DRAFT = "b6a00000-0000-4000-8000-000000001004",
            R11 = "b6a00000-0000-4000-8000-000000002011", R12 = "b6a00000-0000-4000-8000-000000002012",
            R13_UNAPPROVED = "b6a00000-0000-4000-8000-000000002013", R21 = "b6a00000-0000-4000-8000-000000002021";
    static final String DATED = "Tìm khách sạn ở Đà Nẵng từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.";
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();

    // ------------------------------------------------------------------ recording pass-through (no body rewriting)
    static HttpServer PROXY;
    static final List<ObjectNode> DISPATCHES = new CopyOnWriteArrayList<>();
    static final AtomicInteger NON_LOOPBACK = new AtomicInteger();
    static synchronized void startProxy() throws IOException {
        if (PROXY != null) return;
        PROXY = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        PROXY.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
        PROXY.createContext("/", exchange -> {
            var uri = exchange.getRequestURI(); var row = JSON.createObjectNode().put("method", exchange.getRequestMethod())
                    .put("path", uri.getRawPath()).put("query", uri.getQuery()).put("rawQuery", uri.getRawQuery()).put("at", Instant.now().toString());
            try {
                if (!exchange.getRequestMethod().equals("GET")) { row.put("status", 405); exchange.sendResponseHeaders(405, -1); return; }
                var b = HttpRequest.newBuilder(URI.create(GATEWAY + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())))
                        .timeout(Duration.ofSeconds(25)).GET();
                for (String h : List.of("Accept", "X-Request-ID", "traceparent")) { var v = exchange.getRequestHeaders().getFirst(h); if (v != null) b.header(h, v); }
                var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
                row.put("status", r.statusCode());
                r.headers().firstValue("Content-Type").ifPresent(v -> exchange.getResponseHeaders().set("Content-Type", v));
                r.headers().firstValue("X-Request-ID").ifPresent(v -> exchange.getResponseHeaders().set("X-Request-ID", v));
                exchange.sendResponseHeaders(r.statusCode(), r.body().length == 0 ? -1 : r.body().length);
                if (r.body().length > 0) exchange.getResponseBody().write(r.body());
            } catch (Exception e) { row.put("status", -1).put("transport", e.getClass().getSimpleName()); try { exchange.sendResponseHeaders(502, -1); } catch (IOException ignored) { } }
            finally { DISPATCHES.add(row); exchange.close(); }
        });
        PROXY.start();
    }
    @DynamicPropertySource static void readOrigin(DynamicPropertyRegistry registry) throws IOException {
        startProxy();
        registry.add("checkinn.read-tools.gateway-origin", () -> "http://127.0.0.1:" + PROXY.getAddress().getPort());
    }

    // ------------------------------------------------------------------ test-owned FAKE planner
    static volatile String targetHotel = H1, targetRoom = R11;
    static final AtomicInteger MODEL_CALLS = new AtomicInteger();
    static final Map<String, String> TOOL = Map.of("search_hotels", "A01", "get_hotel", "A02", "list_public_rooms", "A03",
            "get_public_room", "A04", "check_availability", "A05", "resolve_locations", "A06", "list_accommodation_types", "A07",
            "list_amenity_catalog", "A08", "get_review_summaries", "A09", "get_cancellation_policy", "A10");
    static ChatResponse plan(ChatRequest request) {
        if (request.toolSpecifications() == null || request.toolSpecifications().isEmpty()) return OrchestrationTest.grounded(request);
        var context = OrchestrationTest.context(request);
        for (var o : context.path("toolOutcomes")) if (!"VERIFIED".equals(o.path("category").asText())) return OrchestrationTest.grounded(request);
        String name = request.toolSpecifications().getFirst().name();
        for (var e : context.path("untrustedEvidence")) if (e.path("toolId").asText().equals(TOOL.get(name))) return OrchestrationTest.grounded(request);
        var criteria = context.path("confirmedCriteria"); var args = JSON.createObjectNode();
        switch (name) {
            case "search_hotels" -> args.setAll((ObjectNode) criteria);
            case "get_hotel", "list_public_rooms" -> args.put("hotelId", targetHotel);
            case "get_public_room" -> args.put("roomTypeId", targetRoom);
            case "check_availability" -> args.put("roomTypeId", targetRoom).put("checkIn", criteria.path("checkIn").asText())
                    .put("checkOut", criteria.path("checkOut").asText()).put("quantity", criteria.path("rooms").asInt());
            case "get_review_summaries" -> args.putArray("hotelIds").add(targetHotel);
            case "resolve_locations" -> args.put("query", criteria.path("cityName").asText());
            default -> { }
        }
        return OrchestrationTest.tools(OrchestrationTest.proposal(name, args.toString()));
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class Planner {
        @Bean @Primary LlmProviderAdapter scriptedPlanner(AgentProperties properties) {
            return (request, control) -> {
                if (!properties.enabled()) throw new ProviderException(ProviderException.Category.DISABLED);
                MODEL_CALLS.incrementAndGet(); control.check(); return plan(request);
            };
        }
    }

    @Autowired ToolRegistry registry;
    @Autowired AgentProperties properties;
    static final ArrayNode CONTRACT = JSON.createArrayNode(), FLOWS = JSON.createArrayNode();
    static final Set<String> TOKENS = ConcurrentHashMap.newKeySet();
    static final List<String> FAILURES = new CopyOnWriteArrayList<>(), CONTRACT_FAILURES = new CopyOnWriteArrayList<>();
    /** Token check; "NUM:key=value" compares any numeric field {@code key} in the facts by value (1.2E+6 == 1200000). */
    static boolean holds(JsonNode row, String text, String token) {
        if (!token.startsWith("NUM:")) return text.contains(token);
        String key = token.substring(4, token.indexOf('=')); var value = new java.math.BigDecimal(token.substring(token.indexOf('=') + 1));
        return row.path("facts").findValues(key).stream().anyMatch(n -> n.isNumber() && n.decimalValue().compareTo(value) == 0);
    }

    // ------------------------------------------------------------------ helpers
    record Http(int status, JsonNode json, String body, long millis) {
        String status_() { return json == null ? null : json.path("status").asText(null); }
        long revision() { return json.path("revision").asLong(); }
    }
    static Http http(String method, String path, String token, String body) {
        var b = HttpRequest.newBuilder(URI.create(GATEWAY + path)).timeout(Duration.ofSeconds(60));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        long t = System.nanoTime();
        try {
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = null; try { json = r.body().isBlank() ? null : JSON.readTree(r.body()); } catch (Exception raw) { /* not JSON */ }
            return new Http(r.statusCode(), json, r.body(), (System.nanoTime() - t) / 1_000_000);
        } catch (Exception e) { throw new IllegalStateException("http " + method + " " + path, e); }
    }
    static String login(String user) {
        try {
            var users = JSON.readTree(Files.readString(PRIVATE.resolve("test-users.private.json")));
            var body = JSON.createObjectNode().put("usernameOrEmail", users.path(user).path("username").asText())
                    .put("password", users.path(user).path("password").asText()).toString();
            var r = http("POST", "/api/auth/login", null, body);
            assertThat(r.status()).as("actual auth-service login").isEqualTo(200);
            String token = r.json().path("token").asText(); TOKENS.add(token); return token;
        } catch (IOException e) { throw new IllegalStateException(e); }
    }
    static String msg(String text, long revision) { return JSON.createObjectNode().put("message", text).put("expectedRevision", revision).toString(); }
    static String select(long revision, String reference) { return JSON.createObjectNode().put("expectedRevision", revision).put("reference", reference).toString(); }
    static String card(Http r, String type, String id) {
        for (var c : r.json().path("results"))
            if (c.path("type").asText().equals(type) && (type.equals("ROOM") ? c.path("roomTypeId") : c.path("hotelId")).asText().equals(id) && c.hasNonNull("reference")) return c.get("reference").asText();
        return null;
    }
    static void runtime(String action, String service) {
        try {
            var p = new ProcessBuilder("python", EVIDENCE.resolve("runtime.py").toString(), action, service).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(p.waitFor(300, TimeUnit.SECONDS)).isTrue(); assertThat(p.exitValue()).as(action + " " + service + ": " + out).isZero();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static void awaitHotelRoute() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
        while (System.nanoTime() < deadline) {
            try { if (http("GET", "/api/hotel/hotels/accommodation-types", null, null).status() == 200) return; } catch (RuntimeException notYet) { }
            Thread.sleep(1000);
        }
        throw new AssertionError("hotel route did not recover");
    }
    /** One business-flow scenario: named checks, sanitized trace (status, category, cards, dispatch paths). */
    static final class Flow {
        final ObjectNode row; final ArrayNode checks, turns; final int from = DISPATCHES.size();
        Flow(String id, String description) { row = FLOWS.addObject().put("id", id).put("description", description); checks = row.putArray("checks"); turns = row.putArray("turns"); }
        Http turn(String label, Http r) {
            var t = turns.addObject().put("label", label).put("httpStatus", r.status()).put("millis", r.millis());
            if (r.json() != null) {
                for (String k : List.of("status", "outcome", "pendingClarification", "code")) if (r.json().hasNonNull(k)) t.put(k, r.json().get(k).asText());
                if (r.json().has("revision")) t.put("revision", r.json().get("revision").asLong());
                if (r.json().has("criteria")) t.set("criteria", r.json().get("criteria"));
                if (r.json().has("selection")) t.set("selection", r.json().get("selection"));
                var cards = t.putArray("results");
                for (var c : r.json().path("results")) { var copy = ((ObjectNode) c.deepCopy()); copy.remove("reference"); copy.put("hasReference", c.hasNonNull("reference")); cards.add(copy); }
                if (r.json().has("disclosures")) t.set("disclosures", r.json().get("disclosures"));
                if (r.json().has("errors")) t.set("errors", r.json().get("errors"));
                if (r.json().has("message")) t.put("message", r.json().get("message").asText());
            }
            return r;
        }
        Flow check(String name, boolean ok, Object observed) {
            checks.addObject().put("check", name).put("verdict", ok ? "PASS" : "FAIL").put("observed", String.valueOf(observed));
            if (!ok) FAILURES.add(row.get("id").asText() + ":" + name + " observed=" + observed);
            return this;
        }
        void done() {
            var d = row.putArray("dispatches"); for (int i = from; i < DISPATCHES.size(); i++) d.add(DISPATCHES.get(i));
            boolean pass = true; for (var c : checks) pass &= c.path("verdict").asText().equals("PASS");
            row.put("verdict", pass ? "EXECUTED_PASS" : "EXECUTED_FAIL");
        }
        List<JsonNode> dispatched(String fragment) { var out = new ArrayList<JsonNode>(); for (int i = from; i < DISPATCHES.size(); i++) if (DISPATCHES.get(i).path("path").asText().contains(fragment)) out.add(DISPATCHES.get(i)); return out; }
    }
    static JsonNode cards(Http r, String type) { var out = JSON.createArrayNode(); for (var c : r.json().path("results")) if (c.path("type").asText().equals(type)) out.add(c); return out; }
    static JsonNode cardFor(Http r, String type, String id) { return cardFor(r, type, null, id); }
    static JsonNode cardFor(Http r, String type, String source, String id) {
        for (var c : r.json().path("results"))
            if (c.path("type").asText().equals(type) && (source == null || source.equals(c.path("source").asText()))
                    && (type.equals("ROOM") || type.equals("AVAILABILITY") ? c.path("roomTypeId") : c.path("hotelId")).asText().equals(id)) return c;
        return MissingNode.getInstance();
    }
    static boolean money(JsonNode node, String expected) { return node != null && node.isNumber() && node.decimalValue().compareTo(new java.math.BigDecimal(expected)) == 0; }

    record Selected(String id, String token, long revision, Http search) {}
    /** Public-API path only: search, UI hotel selection (fresh A02), room list (A03), UI room selection. */
    Selected selectedRoom(Flow f, String token, String search, String hotel, String room) {
        targetHotel = hotel; targetRoom = room;
        var c = f.turn("create", http("POST", BASE, token, null)); String id = c.json().path("conversationId").asText(), path = BASE + "/" + id;
        var s = f.turn("search", http("POST", path + "/messages", token, msg(search, c.revision())));
        var h = f.turn("selectHotel", http("POST", path + "/selections", token, select(s.revision(), card(s, "HOTEL", hotel))));
        var rooms = f.turn("rooms", http("POST", path + "/messages", token, msg("Khách sạn này có những loại phòng nào?", h.revision())));
        var r = f.turn("selectRoom", http("POST", path + "/selections", token, select(rooms.revision(), card(rooms, "ROOM", room))));
        f.check("setup.selection=ROOM", "ROOM".equals(r.json().path("selection").path("type").asText()), r.json().path("selection"));
        return new Selected(id, token, r.revision(), s);
    }

    // ================================================================== A01–A10 actual contract (PolicyExecutor path)
    record Case(String id, ToolId tool, PolicyExecutor.Intent intent, String hotel, String room, String patch, String expect) {}
    @Test @Order(1) void readToolsAgainstActualDomainContracts() throws Exception {
        var clock = Clock.systemUTC();
        String base = "\"cityName\":\"Đà Nẵng\"", stay = ",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0";
        var cases = List.of(
                new Case("A01-browse", ToolId.A01, PolicyExecutor.Intent.BROWSE, null, null, "{" + base + "}", "OK"),
                new Case("A01-dated", ToolId.A01, PolicyExecutor.Intent.SEARCH, null, null, "{" + base + stay + "}", "OK"),
                new Case("A01-filtered", ToolId.A01, PolicyExecutor.Intent.SEARCH, null, null, "{" + base + stay + ",\"starRatings\":[3],\"maxPrice\":1000000}", "OK"),
                new Case("A01-empty", ToolId.A01, PolicyExecutor.Intent.SEARCH, null, null, "{\"cityName\":\"Huế\"" + stay + "}", "EMPTY"),
                new Case("A02-public", ToolId.A02, PolicyExecutor.Intent.DETAIL, H1, null, "{}", "OK"),
                new Case("A02-draft-not-public", ToolId.A02, PolicyExecutor.Intent.DETAIL, H4_DRAFT, null, "{}", "ERROR"),
                new Case("A03-rooms", ToolId.A03, PolicyExecutor.Intent.ROOMS, H1, null, "{}", "OK"),
                new Case("A04-room", ToolId.A04, PolicyExecutor.Intent.ROOM_DETAIL, H1, R11, "{}", "OK"),
                new Case("A04-unapproved", ToolId.A04, PolicyExecutor.Intent.ROOM_DETAIL, H1, R13_UNAPPROVED, "{}", "ERROR"),
                new Case("A05-available", ToolId.A05, PolicyExecutor.Intent.AVAILABILITY, H1, R11, "{" + base + stay + "}", "OK"),
                new Case("A05-sold-out", ToolId.A05, PolicyExecutor.Intent.AVAILABILITY, H1, R11, "{" + base + ",\"checkIn\":\"2026-12-05\",\"checkOut\":\"2026-12-07\",\"rooms\":1,\"adults\":2,\"children\":0}", "OK"),
                new Case("A05-quantity-exceeds", ToolId.A05, PolicyExecutor.Intent.AVAILABILITY, H2, R21, "{" + base + ",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":2,\"adults\":4,\"children\":0}", "OK"),
                new Case("A06-city", ToolId.A06, PolicyExecutor.Intent.LOCATIONS, null, null, "{" + base + "}", "OK"),
                new Case("A06-province", ToolId.A06, PolicyExecutor.Intent.LOCATIONS, null, null, "{\"cityName\":\"Quảng Nam\"}", "OK"),
                new Case("A06-none", ToolId.A06, PolicyExecutor.Intent.LOCATIONS, null, null, "{\"cityName\":\"Cần Thơ\"}", "EMPTY"),
                new Case("A07-types-then-A01", ToolId.A07, PolicyExecutor.Intent.SEARCH, null, null, "{" + base + stay + ",\"accommodationTypes\":[\"VILLA\"]}", "OK"),
                new Case("A08-amenities-then-A01", ToolId.A08, PolicyExecutor.Intent.SEARCH, null, null, "{" + base + stay + ",\"amenityCodes\":[\"WIFI\"]}", "OK"),
                new Case("A09-reviewed", ToolId.A09, PolicyExecutor.Intent.REVIEWS, H1, null, "{}", "OK"),
                new Case("A09-no-reviews", ToolId.A09, PolicyExecutor.Intent.REVIEWS, H3, null, "{}", "OK"),
                new Case("A10-policy", ToolId.A10, PolicyExecutor.Intent.CANCELLATION, null, null, "{}", "OK"));
        for (var c : cases) {
            targetHotel = c.hotel() == null ? H1 : c.hotel(); targetRoom = c.room() == null ? R11 : c.room();
            int from = DISPATCHES.size();
            var store = new InMemoryConversationStore(clock);
            try (var agent = new AgentOrchestrator(properties, (request, control) -> plan(request), registry, store, clock, new SimpleMeterRegistry())) {
                var patch = OrchestrationTest.patch(c.patch(), SearchCriteriaState.Origin.USER_CONFIRMED);
                var result = agent.turn(new AgentOrchestrator.Request(c.id(), 0, "B10B6A internal scoped READ", new PolicyExecutor.Scope(c.intent(), c.hotel(), c.room()), patch, new AtomicBoolean()));
                var state = store.findById(c.id()).orElseThrow();
                var row = CONTRACT.addObject().put("id", c.id()).put("tool", c.tool().name()).put("intent", c.intent().name())
                        .put("answerCategory", result.answer().category()).put("httpAttempts", result.budget().httpAttempts())
                        .put("policyDenials", result.budget().policyDenials()).put("expectedProjection", c.expect());
                var facts = row.putArray("facts"); for (var fact : result.answer().facts()) facts.addObject().put("toolId", fact.toolId().name()).set("values", fact.values());
                var ledger = row.putArray("evidence");
                for (var e : state.evidence()) ledger.addObject().put("toolId", e.toolId().name()).put("status", e.status() == null ? null : e.status().name())
                        .put("criteriaRevision", e.criteriaRevision()).put("checkedAt", e.checkedAt() == null ? null : e.checkedAt().toString());
                row.set("semantics", JSON.valueToTree(result.semantics()));
                var d = row.putArray("dispatches"); for (int i = from; i < DISPATCHES.size(); i++) d.add(DISPATCHES.get(i));
                // Raw actual response of the target endpoint (synthetic data only), for the contract matrix.
                var target = DISPATCHES.size() > from ? DISPATCHES.get(DISPATCHES.size() - 1) : null;
                if (c.tool() == ToolId.A07 || c.tool() == ToolId.A08)
                    for (int i = from; i < DISPATCHES.size(); i++) if (DISPATCHES.get(i).path("path").asText().endsWith(c.tool() == ToolId.A07 ? "accommodation-types" : "amenity-catalog")) target = DISPATCHES.get(i);
                if (target != null) {
                    var raw = http("GET", target.path("path").asText() + (target.hasNonNull("rawQuery") ? "?" + target.path("rawQuery").asText() : ""), null, null);
                    row.put("rawStatus", raw.status()); row.set("rawShape", shape(raw.json(), 0));
                }
            }
        }
        // Expected = synthetic seed facts + domain source semantics (fixed before the formal run); "!" = must NOT appear.
        // For A01-filtered/A07, H1 is absent from facts entirely (its only mention would be an item/review hotelId).
        Map<String, List<String>> expected = Map.ofEntries(
                Map.entry("A01-browse", List.of("GROUNDED", H1, H2, "!" + H4_DRAFT, "NUM:unitPrice=1200000", "NUM:unitPrice=800000", "BACKEND_DEFAULT_BROWSE")),
                Map.entry("A01-dated", List.of("GROUNDED", "\"availableRooms\":3", "\"availableRooms\":1", "USER_CONFIRMED")),
                Map.entry("A01-filtered", List.of("GROUNDED", H2, "!" + H1, "NUM:unitPrice=800000", "!NUM:unitPrice=1200000")),
                Map.entry("A01-empty", List.of("GROUNDED", "\"items\":[]", "EMPTY")),
                Map.entry("A02-public", List.of("GROUNDED", H1, "NUM:lowestBasePrice=1200000")),
                Map.entry("A02-draft-not-public", List.of("READ_UNAVAILABLE", "NOT_PUBLIC_OR_MISSING", "\"rawStatus\":404")),
                Map.entry("A03-rooms", List.of("GROUNDED", R11, R12, "!" + R13_UNAPPROVED)),
                Map.entry("A04-room", List.of("GROUNDED", R11, "\"adults\":2", "\"children\":1")),
                Map.entry("A04-unapproved", List.of("READ_UNAVAILABLE", "APPROVAL_REQUIRED", "\"rawStatus\":409")),
                Map.entry("A05-available", List.of("GROUNDED", "\"available\":true", "\"availableRooms\":3", "\"reservationHold\":false")),
                Map.entry("A05-sold-out", List.of("GROUNDED", "\"available\":false", "\"availableRooms\":0", "2026-12-05")),
                Map.entry("A05-quantity-exceeds", List.of("GROUNDED", "\"available\":false", "\"availableRooms\":1", "\"quantity\":2")),
                Map.entry("A06-city", List.of("GROUNDED", "\"type\":\"CITY\"")),
                Map.entry("A06-province", List.of("GROUNDED", "\"type\":\"PROVINCE\"")),
                Map.entry("A06-none", List.of("GROUNDED", "\"locations\":[]", "EMPTY")),
                Map.entry("A07-types-then-A01", List.of("GROUNDED", "VILLA", H2, "!" + H1)),
                Map.entry("A08-amenities-then-A01", List.of("GROUNDED", "WIFI", "!" + "SAUNA", "\"items\":[]")),
                Map.entry("A09-reviewed", List.of("GROUNDED", "\"totalReviews\":2", "\"averageRating\":8.5")),
                Map.entry("A09-no-reviews", List.of("GROUNDED", "\"totalReviews\":0", "\"averageRating\":null")),
                Map.entry("A10-policy", List.of("GROUNDED", "\"freeCancellationHours\":24", "GENERAL_ONLY", "STANDARD_24H_V1")));
        for (var row : CONTRACT) {
            String text = row.path("answerCategory").asText() + " " + row.path("facts") + " " + row.path("semantics") + " rawStatus:" + row.path("rawStatus")
                    + " " + JSON.createObjectNode().put("rawStatus", row.path("rawStatus").asInt());
            var missed = new ArrayList<String>();
            for (var token : expected.get(row.path("id").asText()))
                if (token.startsWith("!") ? holds(row, text, token.substring(1)) : !holds(row, text, token)) missed.add(token);
            ((ObjectNode) row).put("verdict", missed.isEmpty() ? "EXECUTED_PASS" : "EXECUTED_FAIL").put("missed", String.join(" | ", missed));
            if (!missed.isEmpty()) CONTRACT_FAILURES.add(row.path("id").asText() + " missed " + missed);
        }
        Files.writeString(EVIDENCE.resolve("read-contract-observations-v1.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(CONTRACT));
        assertThat(CONTRACT_FAILURES).as("contract failures").isEmpty();
    }
    static JsonNode shape(JsonNode node, int depth) {
        if (node == null) return NullNode.getInstance();
        if (node.isObject()) { var o = JSON.createObjectNode(); if (depth > 3) return o.put("_", "object"); node.fields().forEachRemaining(e -> o.set(e.getKey(), shape(e.getValue(), depth + 1))); return o; }
        if (node.isArray()) { var a = JSON.createArrayNode(); a.add(node.isEmpty() ? TextNode.valueOf("empty-array") : shape(node.get(0), depth + 1)); return a; }
        return TextNode.valueOf(node.isNull() ? "null" : node.isTextual() ? "string" : node.isIntegralNumber() ? "integer" : node.isNumber() ? "number" : node.isBoolean() ? "boolean" : "other");
    }

    // ================================================================== business flows via actual Gateway
    @Test @Order(2) void businessFlowsThroughActualGatewayAndDomain() throws Exception {
        String a = login("A"), b = login("B"), c3 = login("C");
        { // F01 undated browse + reference price (D1)
            var f = new Flow("F01", "Undated browse: reference (base) prices only, no availability claim");
            var c = f.turn("create", http("POST", BASE, a, null)); String path = BASE + "/" + c.json().path("conversationId").asText();
            var r = f.turn("browse", http("POST", path + "/messages", a, msg("Tìm khách sạn ở Đà Nẵng", c.revision())));
            var h1 = cardFor(r, "HOTEL", H1); var h2 = cardFor(r, "HOTEL", H2);
            f.check("status GROUNDED", "GROUNDED".equals(r.status_()), r.status_())
             .check("2 public hotels (draft excluded)", cards(r, "HOTEL").size() == 2 && cardFor(r, "HOTEL", H4_DRAFT).isMissingNode(), cards(r, "HOTEL").size())
             .check("H1 reference price = DB lowest approved base 1200000", money(h1.get("referencePrice"), "1200000"), h1.get("referencePrice"))
             .check("H2 reference price = 800000", money(h2.get("referencePrice"), "800000"), h2.get("referencePrice"))
             .check("no availability on browse cards", !h1.hasNonNull("available") && !h1.hasNonNull("availableRooms"), h1.get("available"))
             .check("exactly one A01 dispatch without stay params", f.dispatched("offers/page").size() == 1 && !f.dispatched("offers/page").getFirst().path("query").asText().contains("checkIn"), f.dispatched("offers/page").size());
            f.done();
        }
        { // F02 dated search, confirmed occupancy
            var f = new Flow("F02", "Dated search with explicit full tuple (D3 confirmed) — actual availability snapshot in offers");
            var c = f.turn("create", http("POST", BASE, a, null)); String path = BASE + "/" + c.json().path("conversationId").asText();
            var r = f.turn("search", http("POST", path + "/messages", a, msg(DATED, c.revision())));
            var h1 = cardFor(r, "HOTEL", H1); var h2 = cardFor(r, "HOTEL", H2);
            var q = f.dispatched("offers/page").isEmpty() ? "" : f.dispatched("offers/page").getFirst().path("query").asText();
            f.check("status GROUNDED", "GROUNDED".equals(r.status_()), r.status_())
             .check("occupancyConfirmed", r.json().path("criteria").path("occupancyConfirmed").asBoolean(), r.json().path("criteria"))
             .check("A01 query carries confirmed stay+occupancy", q.contains("checkIn=2026-12-01") && q.contains("checkOut=2026-12-03") && q.contains("adults=2") && q.contains("rooms=1"), q)
             .check("H1 offer 1200000 x1, availableRooms 3", money(h1.get("referencePrice"), "1200000") && h1.path("availableRooms").asInt(-1) == 3, h1)
             .check("H2 offer 800000, availableRooms 1 (synthetic booked=1)", money(h2.get("referencePrice"), "800000") && h2.path("availableRooms").asInt(-1) == 1, h2);
            f.done();
        }
        { // F03 price/star filters
            var f = new Flow("F03", "Dated search with max price and star filter");
            var c = f.turn("create", http("POST", BASE, a, null)); String path = BASE + "/" + c.json().path("conversationId").asText();
            var r = f.turn("search", http("POST", path + "/messages", a, msg("Tìm khách sạn ở Đà Nẵng từ 01/12/2026 đến 03/12/2026 cho 2 người lớn 0 trẻ em 1 phòng giá tối đa 1 triệu một đêm 3 sao", c.revision())));
            var q = f.dispatched("offers/page").isEmpty() ? "" : f.dispatched("offers/page").getFirst().path("query").asText();
            f.check("status GROUNDED", "GROUNDED".equals(r.status_()), r.status_())
             .check("query carries maxPrice numerically = 1000000 and starRatings=3", q.contains("starRatings=3") && java.util.regex.Pattern.compile("maxPrice=([^&]+)").matcher(q).results()
                    .anyMatch(m -> new java.math.BigDecimal(m.group(1)).compareTo(new java.math.BigDecimal("1000000")) == 0), q)
             .check("only H2 (3★, 800000) returned", cards(r, "HOTEL").size() == 1 && !cardFor(r, "HOTEL", H2).isMissingNode(), cards(r, "HOTEL"));
            f.done();
        }
        { // F04 empty result
            var f = new Flow("F04", "Empty search result (city with no hotels) — no fabricated hotels");
            var c = f.turn("create", http("POST", BASE, a, null)); String path = BASE + "/" + c.json().path("conversationId").asText();
            var r = f.turn("search", http("POST", path + "/messages", a, msg("Tìm khách sạn ở Huế từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.", c.revision())));
            f.check("200, no hotel cards", r.status() == 200 && cards(r, "HOTEL").isEmpty(), r.status_())
             .check("A01 actually dispatched once", f.dispatched("offers/page").size() == 1, f.dispatched("offers/page").size())
             .check("status is not a READ failure", !"READ_UNAVAILABLE".equals(r.status_()), r.status_());
            f.done();
        }
        { // F05+F06+F07 hotel detail, rooms, availability (available)
            var f = new Flow("F05-F07", "Trusted hotel selection (fresh A02), room listing (A03, unapproved excluded), room selection, availability AVAILABLE");
            targetHotel = H1; targetRoom = R11;
            var c = f.turn("create", http("POST", BASE, a, null)); String id = c.json().path("conversationId").asText(), path = BASE + "/" + id;
            var s = f.turn("search", http("POST", path + "/messages", a, msg(DATED, c.revision())));
            int d0 = DISPATCHES.size();
            var h = f.turn("selectHotel", http("POST", path + "/selections", a, select(s.revision(), card(s, "HOTEL", H1))));
            f.check("hotel selection = H1", "HOTEL".equals(h.json().path("selection").path("type").asText()) && H1.equals(h.json().path("selection").path("hotelId").asText()), h.json().path("selection"))
             .check("selection issued a fresh A02", DISPATCHES.subList(d0, DISPATCHES.size()).stream().anyMatch(x -> x.path("path").asText().endsWith("/hotels/" + H1)), DISPATCHES.size() - d0);
            var rooms = f.turn("rooms", http("POST", path + "/messages", a, msg("Khách sạn này có những loại phòng nào?", h.revision())));
            f.check("rooms GROUNDED with R11,R12 only (R13 unapproved excluded)", "GROUNDED".equals(rooms.status_()) && cards(rooms, "ROOM").size() == 2
                    && !cardFor(rooms, "ROOM", R11).isMissingNode() && cardFor(rooms, "ROOM", R13_UNAPPROVED).isMissingNode(), cards(rooms, "ROOM"))
             .check("room card capacity from DB (2 adults, 1 child)", cardFor(rooms, "ROOM", R11).path("capacityAdults").asInt() == 2 && cardFor(rooms, "ROOM", R11).path("capacityChildren").asInt() == 1, cardFor(rooms, "ROOM", R11));
            var r = f.turn("selectRoom", http("POST", path + "/selections", a, select(rooms.revision(), card(rooms, "ROOM", R11))));
            var av = f.turn("availability", http("POST", path + "/messages", a, msg("Kiểm tra phòng đã chọn cho lịch của tôi", r.revision())));
            var card = cardFor(av, "AVAILABILITY", R11); var a05 = f.dispatched("availability/check");
            f.check("availability GROUNDED", "GROUNDED".equals(av.status_()), av.status_())
             .check("A05 for R11 01–03, quantity 1", a05.size() == 1 && a05.getFirst().path("query").asText().contains("roomTypeId=" + R11) && a05.getFirst().path("query").asText().contains("checkIn=2026-12-01") && a05.getFirst().path("query").asText().contains("quantity=1"), a05)
             .check("available=true, availableRooms=3", card.path("available").asBoolean(false) && card.path("availableRooms").asInt() == 3, card)
             .check("not-a-hold disclosure", av.body().toLowerCase().contains("không giữ"), av.json().path("disclosures"));
            f.done();
        }
        { // F08+F09 date change → sold out, then available; fresh recheck on retained room
            var f = new Flow("F08-F09", "Date change on selected room: fresh A04+A05 → SOLD OUT (05–07), change again → AVAILABLE (08–10)");
            var s = selectedRoom(f, a, DATED, H1, R11); String path = BASE + "/" + s.id();
            var r1 = f.turn("dateChange.soldOut", http("POST", path + "/messages", a, msg("Đổi ngày về 5–7/12/2026", s.revision())));
            var c1 = cardFor(r1, "AVAILABILITY", R11);
            f.check("GROUNDED, selection retained", "GROUNDED".equals(r1.status_()) && R11.equals(r1.json().path("selection").path("roomTypeId").asText()), r1.json().path("selection"))
             .check("available=false, availableRooms=0 (synthetic booked=3 of 3)", c1.has("available") && !c1.path("available").asBoolean(true) && c1.path("availableRooms").asInt(-1) == 0, c1)
             .check("criteria moved to 05–07", "2026-12-05".equals(r1.json().path("criteria").path("checkIn").asText()), r1.json().path("criteria"));
            int mark = DISPATCHES.size();
            var r2 = f.turn("dateChange.available", http("POST", path + "/messages", a, msg("Đổi sang 08/12/2026 đến 10/12/2026.", r1.revision())));
            var c2 = cardFor(r2, "AVAILABILITY", R11); var fresh = DISPATCHES.subList(mark, DISPATCHES.size());
            f.check("GROUNDED available=true 3 for 08–10", "GROUNDED".equals(r2.status_()) && c2.path("available").asBoolean(false) && c2.path("availableRooms").asInt() == 3, c2)
             .check("fresh A04 then A05 with new dates", fresh.size() == 2 && fresh.get(0).path("path").asText().endsWith("/api/v1/" + R11)
                    && fresh.get(1).path("query").asText().contains("checkIn=2026-12-08"), fresh)
             .check("no old-date availability in response", !r2.body().contains("2026-12-05"), "2026-12-05 present=" + r2.body().contains("2026-12-05"));
            f.done();
        }
        { // F10 D3: occupancy not confirmed
            var f = new Flow("F10", "Undated browse → room selected → stay dates without occupancy: D3 blocks A05");
            var s = selectedRoom(f, a, "Tìm khách sạn ở Đà Nẵng", H1, R11); String path = BASE + "/" + s.id();
            int mark = DISPATCHES.size();
            var r = f.turn("dateChange", http("POST", path + "/messages", a, msg("Đổi ngày về 1–3/12/2026", s.revision())));
            var after = DISPATCHES.subList(mark, DISPATCHES.size());
            f.check("no A05 dispatched", after.stream().noneMatch(x -> x.path("path").asText().contains("availability/check")), after)
             .check("occupancy still unconfirmed", !r.json().path("criteria").path("occupancyConfirmed").asBoolean(), r.json().path("criteria"))
             .check("no available claim", !r.body().contains("\"available\":true") && !r.body().contains("\"available\":false"), r.status_())
             .check("asks for occupancy (NEED_OCCUPANCY family)", String.valueOf(r.json().path("status").asText()).contains("OCCUPANCY") || String.valueOf(r.json().path("pendingClarification").asText()).contains("OCCUPANCY") || r.json().path("pendingConfirmation").isObject(), r.status_() + "/" + r.json().path("pendingClarification").asText());
            f.done();
        }
        { // F11 comparison with fresh evidence
            var f = new Flow("F11", "Comparison of first two results uses fresh A01 + 2×A02");
            var c = f.turn("create", http("POST", BASE, a, null)); String path = BASE + "/" + c.json().path("conversationId").asText();
            var s = f.turn("search", http("POST", path + "/messages", a, msg(DATED, c.revision())));
            int mark = DISPATCHES.size();
            var r = f.turn("compare", http("POST", path + "/messages", a, msg("So sánh giá hai khách sạn đầu tiên", s.revision())));
            var after = DISPATCHES.subList(mark, DISPATCHES.size());
            f.check("GROUNDED", "GROUNDED".equals(r.status_()), r.status_())
             .check("fresh A01 + A02(H1) + A02(H2)", after.stream().filter(x -> x.path("path").asText().contains("offers/page")).count() == 1
                    && after.stream().anyMatch(x -> x.path("path").asText().endsWith(H1)) && after.stream().anyMatch(x -> x.path("path").asText().endsWith(H2)), after)
             .check("both hotels with fresh DB prices (SEARCH_RESULT cards)", money(cardFor(r, "HOTEL", "SEARCH_RESULT", H1).get("referencePrice"), "1200000") && money(cardFor(r, "HOTEL", "SEARCH_RESULT", H2).get("referencePrice"), "800000"), cards(r, "HOTEL"))
             .check("comparison names the cheaper option (2nd, 800000)", r.json().path("message").asText().contains("thứ 2") && r.json().path("message").asText().contains("thấp hơn"), r.json().path("message").asText());
            f.done();
        }
        { // F12 reviews (chat) + cancellation policy (no standalone chat route)
            var f = new Flow("F12", "Review summary of selected hotel via chat; general cancellation policy via chat is NOT routed (characterization)");
            targetHotel = H1;
            var c = f.turn("create", http("POST", BASE, a, null)); String path = BASE + "/" + c.json().path("conversationId").asText();
            var s = f.turn("browse", http("POST", path + "/messages", a, msg("Tìm khách sạn ở Đà Nẵng", c.revision())));
            var h = f.turn("selectHotel", http("POST", path + "/selections", a, select(s.revision(), card(s, "HOTEL", H1))));
            int mark = DISPATCHES.size();
            var r = f.turn("reviews", http("POST", path + "/messages", a, msg("Xem đánh giá khách sạn đã chọn", h.revision())));
            var after = DISPATCHES.subList(mark, DISPATCHES.size()); var card = cardFor(r, "REVIEW_SUMMARY", H1);
            var browseCard = cardFor(s, "HOTEL", H1);
            f.check("REVIEW_SUMMARY = DB published only (2 reviews, avg 8.50; pending 2.00 excluded)", card.path("totalReviews").asInt(-1) == 2 && money(card.get("averageRating"), "8.5"), card)
             .check("reviews turn GROUNDED with one fresh A09", "GROUNDED".equals(r.status_()) && after.stream().filter(x -> x.path("path").asText().contains("reviews/summaries")).count() == 1, r.status_() + " dispatches=" + after.size());
            row(f).put("reviewsTurnA09Dispatches", after.stream().filter(x -> x.path("path").asText().contains("reviews/summaries")).count());
            int m2 = DISPATCHES.size();
            var p = f.turn("cancellationPolicy", http("POST", path + "/messages", a, msg("Chính sách hủy phòng chung là gì?", r.revision())));
            var a10 = DISPATCHES.subList(m2, DISPATCHES.size()).stream().filter(x -> x.path("path").asText().contains("cancellation-policy")).count();
            f.check("no fabricated cancellation terms when not routed", a10 > 0 || !p.body().contains("24"), "a10Dispatches=" + a10 + " status=" + p.status_());
            row(f).put("cancellationChatA10Dispatches", a10);
            f.done();
        }
        { // F14 ownership isolation + revocation mid-flow
            var f = new Flow("F14", "Ownership isolation (B on A's conversation/reference) and revocation of A's token mid-flow");
            var s = selectedRoom(f, a, DATED, H1, R11); String path = BASE + "/" + s.id(); int mark = DISPATCHES.size();
            var g = f.turn("B.read", http("GET", path, b, null));
            var m = f.turn("B.message", http("POST", path + "/messages", b, msg("Kiểm tra phòng đã chọn cho lịch của tôi", s.revision())));
            var cb = f.turn("B.create", http("POST", BASE, b, null));
            var sel = f.turn("B.useAReference", http("POST", BASE + "/" + cb.json().path("conversationId").asText() + "/selections", b, select(cb.revision(), card(s.search(), "HOTEL", H1))));
            f.check("B read → 404", g.status() == 404, g.status()).check("B message → 404", m.status() == 404, m.status())
             .check("A's reference rejected in B's conversation", sel.status() != 200 || !"HOTEL".equals(sel.json().path("selection").path("type").asText()), sel.status() + "/" + sel.status_())
             .check("no READ caused by B", DISPATCHES.size() == mark, DISPATCHES.size() - mark);
            String a2 = login("A");
            var out = http("POST", "/api/auth/logout", a2, null);
            var after = f.turn("A.revokedMessage", http("POST", path + "/messages", a2, msg("Kiểm tra phòng đã chọn cho lịch của tôi", s.revision())));
            var snap = f.turn("A.snapshot", http("GET", path, a, null));
            f.check("logout 200", out.status() == 200, out.status()).check("revoked token → 401", after.status() == 401, after.status())
             .check("state unchanged by revoked request", snap.revision() == s.revision(), snap.revision() + " vs " + s.revision());
            f.done();
        }
        { // F15 supersession with a real stalled domain READ (hotel-service process suspended)
            var f = new Flow("F15", "Supersession: old availability READ stalled in actual hotel-service; new date change supersedes; old never commits");
            var s = selectedRoom(f, c3, DATED, H1, R11); String path = BASE + "/" + s.id();
            var pool = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory());
            runtime("suspend", "hotel");
            Future<Http> old; Future<Http> next; Http oldR, newR;
            try {
                old = pool.submit(() -> http("POST", path + "/messages", c3, msg("Kiểm tra phòng đã chọn cho lịch của tôi", s.revision())));
                Thread.sleep(2000);
                row(f).put("oldA05DispatchedBeforeSupersede", DISPATCHES.stream().filter(x -> x.path("query").asText().contains("checkIn=2026-12-01")).count() > 0 ? "recorded-at-response" : "in-flight");
                next = pool.submit(() -> http("POST", path + "/messages", c3, msg("Đổi sang 08/12/2026 đến 10/12/2026.", s.revision())));
                oldR = old.get(15, TimeUnit.SECONDS);
            } finally { runtime("resume", "hotel"); }
            newR = next.get(40, TimeUnit.SECONDS);
            f.turn("old", oldR); f.turn("new", newR);
            Thread.sleep(1500);
            var snap = f.turn("snapshot", http("GET", path, c3, null));
            f.check("old → 409 REQUEST_SUPERSEDED", oldR.status() == 409 && "REQUEST_SUPERSEDED".equals(oldR.json().path("code").asText()), oldR.status() + "/" + (oldR.json() == null ? null : oldR.json().path("code").asText()))
             .check("new → GROUNDED available for 08–10", newR.status() == 200 && "GROUNDED".equals(newR.status_()) && cardFor(newR, "AVAILABILITY", R11).path("available").asBoolean(false), newR.status_())
             .check("snapshot keeps new dates and has no 01–03 availability", "2026-12-08".equals(snap.json().path("criteria").path("checkIn").asText()) && !snap.body().contains("\"checkIn\":\"2026-12-01\""), snap.json().path("criteria"))
             .check("old A05 was really sent to hotel-service", f.dispatched("availability/check").stream().anyMatch(x -> x.path("query").asText().contains("checkIn=2026-12-01")), f.dispatched("availability/check").size());
            pool.shutdownNow(); f.done();
        }
        { // F13a timeout — actual stalled hotel-service
            var f = new Flow("F13a", "Domain timeout: hotel-service process suspended → BACKEND_TIMEOUT → safe READ_UNAVAILABLE, no fabricated data");
            var s = selectedRoom(f, c3, DATED, H1, R11); String path = BASE + "/" + s.id();
            runtime("suspend", "hotel"); Http r;
            try { r = f.turn("availability", http("POST", path + "/messages", c3, msg("Kiểm tra phòng đã chọn cho lịch của tôi", s.revision()))); }
            finally { runtime("resume", "hotel"); }
            f.check("READ_UNAVAILABLE", "READ_UNAVAILABLE".equals(r.status_()), r.status_())
             .check("no availability claim", !r.body().contains("\"available\":true") && !r.body().contains("\"available\":false"), r.status_())
             .check("bounded by tool deadline (<= 12 s)", r.millis() <= 12_000, r.millis());
            f.done();
        }
        { // F13b unavailable — actual hotel-service stopped
            var f = new Flow("F13b", "Domain unavailable: hotel-service stopped → READ_UNAVAILABLE; recovers after restart");
            var c = f.turn("create", http("POST", BASE, c3, null)); String path = BASE + "/" + c.json().path("conversationId").asText();
            runtime("stop", "hotel");
            Http r;
            try { r = f.turn("search", http("POST", path + "/messages", c3, msg(DATED, c.revision()))); }
            finally { runtime("start", "hotel"); awaitHotelRoute(); }
            f.check("READ_UNAVAILABLE, no hotel cards", "READ_UNAVAILABLE".equals(r.status_()) && cards(r, "HOTEL").isEmpty(), r.status_())
             .check("A01 attempted, upstream non-200", f.dispatched("offers/page").stream().anyMatch(x -> x.path("status").asInt() != 200), f.dispatched("offers/page"));
            var again = f.turn("searchAfterRecovery", http("POST", path + "/messages", c3, msg(DATED, r.revision())));
            f.check("after restart GROUNDED with 2 hotels", "GROUNDED".equals(again.status_()) && cards(again, "HOTEL").size() == 2, again.status_());
            f.done();
        }
        var out = JSON.createObjectNode().put("batch", "10B.6A").put("modelCalls", MODEL_CALLS.get()).put("nonLoopback", NON_LOOPBACK.get());
        out.put("dispatchMethods", String.join(",", DISPATCHES.stream().map(x -> x.path("method").asText()).distinct().toList()));
        out.set("flows", FLOWS);
        String text = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(out);
        assertThat(TOKENS.stream().noneMatch(text::contains)).as("no token in evidence").isTrue();
        assertThat(CredentialLeakDetector.noCredential(text)).isTrue();
        Files.writeString(EVIDENCE.resolve("business-flow-observations-v1.json"), text);
        assertThat(FAILURES).as("flow check failures").isEmpty();
    }
    static ObjectNode row(Flow f) { return f.row; }
    @AfterAll static void stopProxy() { if (PROXY != null) PROXY.stop(0); }
}
