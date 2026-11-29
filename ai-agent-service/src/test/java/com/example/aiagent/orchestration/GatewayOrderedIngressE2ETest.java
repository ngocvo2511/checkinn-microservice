package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Batch 10B.5C targeted evaluation through the ACTUAL API Gateway runtime (the packaged api-gateway jar started as a
 * loopback child process) in front of the ACTUAL Agent HTTP server (this Spring context: JWT, Redis-contract session
 * checks against the synthetic store, ownership, ordered ingress, orchestrator, policy, grounding). Fake planner and
 * loopback READ fixtures only; no Eureka, real domain service, shared Redis, Supabase or Gemini.
 * Opt-in: CHECKINN_GATEWAY_E2E=true (and the jar built by `mvn -pl api-gateway package`). Oracle = frozen dataset JSON.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_GATEWAY_E2E", matches = "true")
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s"})
@Import({PublicApiHarness.Fakes.class, GatewayOrderedIngressE2ETest.OrderedStore.class})
@ExtendWith(OutputCaptureExtension.class)
class GatewayOrderedIngressE2ETest {
    static final Path EVIDENCE = Path.of("../Docs/ai-agent/gateway-ordered-ingress-v1");
    static final Path DATASET = EVIDENCE.resolve(System.getProperty("goi.dataset", "targeted-dataset-v1.json"));
    static final String BASE = "/api/agent/conversations";
    static final String A = USERS.get("A"), B = USERS.get("B");
    static volatile InMemoryConversationStore INNER;

    @TestConfiguration(proxyBeanMethods = false)
    static class OrderedStore {
        /** The production store wrapped only by the test commit hooks/ticket capture (see HookedConversationStore). */
        @Bean @Primary ConversationStore orderedTestStore(java.time.Clock clock) { INNER = new InMemoryConversationStore(clock); return new HookedConversationStore(INNER); }
    }

    @LocalServerPort int agentPort;
    @Autowired ToolRegistry registry;
    @Autowired AgentOrchestrator agent;
    static final List<Process> gateways = new ArrayList<>();
    static ConfigurableApplicationContext disabledAgent;
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
    final ExecutorService pool = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory());
    int gatewayPort, disabledGatewayPort;

    static final AtomicInteger nonLoopback = new AtomicInteger();
    private static SecurityManager previous;
    /** Test-only guard: any non-loopback connection (shared Redis, real services, Gemini, DNS) is counted and refused. */
    @BeforeAll static void guard() {
        previous = System.getSecurityManager();
        System.setSecurityManager(new SecurityManager() {
            @Override public void checkPermission(java.security.Permission permission) { }
            @Override public void checkPermission(java.security.Permission permission, Object context) { }
            @Override public void checkConnect(String host, int port) { loopback(host); }
            @Override public void checkConnect(String host, int port, Object context) { loopback(host); }
            private void loopback(String host) {
                if (!(host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1") || host.equals("0:0:0:0:0:0:0:1"))) {
                    nonLoopback.incrementAndGet(); throw new SecurityException("Non-loopback network forbidden");
                }
            }
        });
    }
    @AfterAll static void stopAll() {
        gateways.forEach(p -> { p.destroy(); try { p.waitFor(20, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } if (p.isAlive()) p.destroyForcibly(); });
        if (disabledAgent != null) disabledAgent.close();
        System.setSecurityManager(previous);
    }

    // ------------------------------------------------------------------ infrastructure
    static int freePort() throws IOException { try (var s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { return s.getLocalPort(); } }
    static int startGateway(int upstreamPort, String name) throws Exception {
        Path jar = Path.of(System.getenv().getOrDefault("CHECKINN_GATEWAY_JAR", "../api-gateway/target/api-gateway-0.0.1-SNAPSHOT.jar")).toAbsolutePath();
        assertThat(jar).as("api-gateway jar (mvn -pl api-gateway package)").exists();
        int port = freePort(), closedRedis = freePort(); // closed loopback port: the Gateway never reaches a shared Redis
        Files.createDirectories(Path.of("target/gateway-e2e"));
        String java = ProcessHandle.current().info().command().orElse("java");
        var builder = new ProcessBuilder(java, "-jar", jar.toString(), "--server.port=" + port, "--server.address=127.0.0.1",
                "--AGENT_SERVICE_URI=http://127.0.0.1:" + upstreamPort, "--eureka.client.enabled=false", "--spring.cloud.discovery.enabled=false",
                "--spring.cloud.gateway.discovery.locator.enabled=false", "--spring.boot.admin.client.enabled=false",
                "--spring.data.redis.host=127.0.0.1", "--spring.data.redis.port=" + closedRedis, "--management.health.redis.enabled=false",
                "--logging.file.name=target/gateway-e2e/" + name + ".log")
                .redirectErrorStream(true).redirectOutput(Path.of("target/gateway-e2e/" + name + "-stdout.log").toFile());
        for (String key : List.of("SECRET_KEY", "REDIS_HOST", "REDIS_PORT", "REDIS_PASSWORD", "GEMINI_API_KEY", "AGENT_SERVICE_URI")) builder.environment().remove(key);
        var process = builder.start(); gateways.add(process);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (System.nanoTime() < deadline) {
            assertThat(process.isAlive()).as("gateway process " + name).isTrue();
            try {
                // Ready = the Gateway routes to the Agent and the Agent answers an unauthenticated request with its own 401.
                var r = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + BASE + "/AAAAAAAAAAAAAAAAAAAAAA")).timeout(Duration.ofSeconds(2)).build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() == 401) return port;
            } catch (IOException notYet) { /* starting */ }
            Thread.sleep(250);
        }
        throw new AssertionError("gateway did not start: " + name);
    }

    record Http(String label, int status, String body, JsonNode json, Map<String, List<String>> headers, long millis) {
        String code() { return json == null ? null : json.path("code").asText(null); }
        Long generation() { return json == null || !json.hasNonNull("ingressGeneration") ? null : json.get("ingressGeneration").asLong(); }
    }
    final List<Http> trace = new CopyOnWriteArrayList<>();
    Http call(String label, int port, String method, String path, String token, String body, Map<String, String> headers) {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(60));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.header("Content-Type", headers.getOrDefault("Content-Type", "application/json"));
        headers.forEach((k, v) -> { if (!k.equals("Content-Type")) b.header(k, v); });
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        long started = System.nanoTime();
        try {
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = null; try { json = r.body() == null || r.body().isBlank() ? null : JSON.readTree(r.body()); } catch (Exception notJson) { /* raw */ }
            var h = new Http(label, r.statusCode(), r.body(), json, r.headers().map(), (System.nanoTime() - started) / 1_000_000);
            trace.add(h); return h;
        } catch (Exception e) { throw new IllegalStateException("http " + label, e); }
    }
    Http gw(String label, String method, String path, String token, String body) { return call(label, gatewayPort, method, path, token, body, Map.of()); }
    Future<Http> async(String label, String path, String token, String body) { return pool.submit(() -> gw(label, "POST", path, token, body)); }
    static String msg(String text, long revision) { return JSON.createObjectNode().put("message", text).put("expectedRevision", revision).toString(); }
    String create(String actor) { var r = gw("create", "POST", BASE, token("VALID", actor), "{}"); assertThat(r.status()).isEqualTo(201); return r.json().path("conversationId").asText(); }
    static Http get(Future<Http> f) throws Exception { return f.get(30, TimeUnit.SECONDS); }
    static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condition.getAsBoolean()) { if (System.nanoTime() > deadline) throw new AssertionError("condition not reached"); Thread.sleep(5); }
    }
    CountDownLatch blockFirstModelCall(CountDownLatch entered) {
        var release = new CountDownLatch(1); var first = new AtomicBoolean(true);
        modelOverride = request -> {
            if (first.getAndSet(false)) {
                entered.countDown();
                try { release.await(20, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("interrupted"); }
            }
            return plan(request);
        };
        return release;
    }
    static Runnable pauseAt(CountDownLatch reached, CountDownLatch proceed) {
        return () -> { reached.countDown(); try { proceed.await(20, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } };
    }
    long revision(String id) { return INNER.findById(id).map(ConversationState::revision).orElse(-1L); }
    String city(String id) { var c = INNER.findById(id).map(s -> s.criteria().confirmed("cityName")).orElse(null); return c == null ? null : c.asText(); }
    static ObjectNode o() { return JSON.createObjectNode(); }

    /** Every Cache-Control value is no-store (the Agent currently emits the same value twice; pre-existing, recorded). */
    static boolean noStore(Http r) {
        var values = r.headers().getOrDefault("cache-control", List.of());
        return !values.isEmpty() && values.stream().allMatch(v -> v.trim().equals("no-store"));
    }
    /** Envelope keys only: a superseded/rejected response carries no turn content. */
    static boolean contentFree(Http r) {
        if (r.json() == null) return false;
        var names = new HashSet<String>(); r.json().fieldNames().forEachRemaining(names::add);
        return Set.of("timestamp", "status", "error", "code", "message", "path", "requestId").containsAll(names) && !r.body().contains("ref_");
    }
    static boolean leakFree(String body) {
        if (body == null || body.isEmpty()) return true;
        var forbidden = new ArrayList<>(List.of(SECRET, "evidenceId", "untrustedEvidence", "toolOutcomes", "CheckInn READ only", "Exception", "java.",
                "ownerId", "owner\"", "sessionGeneration", "API_KEY_SENTINEL", "synthetic-contact", "contactEmail", "description", "prompt",
                "127.0.0.1", "localhost", "stackTrace", "auth:revoked-token", "auth:session-generation", "Bearer "));
        forbidden.addAll(USERS.values()); forbidden.addAll(SyntheticSessions.SEEDED.values());
        return forbidden.stream().noneMatch(body::contains) && CredentialLeakDetector.noCredential(body);
    }
    String reference(Http r) {
        for (var card : r.json().path("results")) if (card.hasNonNull("reference")) return card.get("reference").asText();
        return null;
    }
    /** Lifecycle flags of the first ticket admitted since {@code from} (the older request R1). */
    void r1Lifecycle(ObjectNode o, int from) {
        var tickets = HookedConversationStore.TICKETS; if (tickets.size() <= from) return; var events = tickets.get(from).events();
        o.put("r1CancellationRequested", events.contains("SUPERSEDED_CANCELLATION_REQUESTED"))
                .put("r1CancellationObservedOrCommitRejected", events.contains("CANCELLATION_OBSERVED_NO_COMMIT") || events.contains("COMMIT_REJECTED_CANCELLED") || events.contains("SUPERSEDED_BEFORE_LEASE"))
                .put("r1Committed", events.contains("COMMITTED"));
    }
    List<String> ticketEvents(int from) {
        var out = new ArrayList<String>();
        var tickets = HookedConversationStore.TICKETS;
        for (int i = from; i < tickets.size(); i++) out.add("g" + tickets.get(i).generation() + ":" + String.join(">", tickets.get(i).events()));
        return out;
    }

    // ------------------------------------------------------------------ scenario procedures (oracle lives in the dataset)
    interface Procedure { void run(ObjectNode observed) throws Exception; }
    Map<String, Procedure> procedures() {
        var p = new LinkedHashMap<String, Procedure>();
        p.put("G01", o -> {
            var c = gw("G01.create", "POST", BASE, token("VALID", "A"), "{}");
            var r = gw("G01.read", "GET", BASE + "/" + c.json().path("conversationId").asText(), token("VALID", "A"), null);
            o.put("createHttp", c.status()).put("readHttp", r.status()).put("readRevision", r.json().path("revision").asLong())
                    .put("cacheControlAllNoStore", noStore(r)).put("requestIdHeader", r.headers().containsKey("x-request-id"));
        });
        p.put("G02", o -> {
            String id = create("A");
            var r = gw("G02.message", "POST", BASE + "/" + id + "/messages", token("VALID", "A"), msg("Tìm khách sạn ở Đà Lạt", 0));
            o.put("http", r.status()).put("status", r.json().path("status").asText()).put("outcome", r.json().path("outcome").asText())
                    .put("resultsPresent", r.json().path("results").size() > 0).put("referencesIssued", reference(r) != null)
                    .put("ingressGeneration", r.generation()).put("revision", r.json().path("revision").asLong());
        });
        p.put("G03", o -> {
            String id = create("A");
            var s = gw("G03.search", "POST", BASE + "/" + id + "/messages", token("VALID", "A"), msg("Tìm khách sạn ở Đà Lạt", 0));
            var sel = gw("G03.select", "POST", BASE + "/" + id + "/selections", token("VALID", "A"),
                    o().put("expectedRevision", s.json().path("revision").asLong()).put("reference", reference(s)).toString());
            var dated = gw("G03.stay", "POST", BASE + "/" + id + "/messages", token("VALID", "A"),
                    msg("Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.", sel.json().path("revision").asLong()));
            var stay = gw("G03.relative", "POST", BASE + "/" + id + "/messages", token("VALID", "A"), msg("Thêm một người lớn", dated.json().path("revision").asLong()));
            var pending = stay.json().path("pendingConfirmation");
            var conf = gw("G03.confirm", "POST", BASE + "/" + id + "/confirmations", token("VALID", "A"),
                    o().put("expectedRevision", stay.json().path("revision").asLong()).put("confirmationType", "OCCUPANCY")
                            .set("occupancy", o().put("adults", pending.path("adults").asInt(2)).put("children", pending.path("children").asInt(0)).put("rooms", pending.path("rooms").asInt(1))).toString());
            o.put("selectHttp", sel.status()).put("selectionType", sel.json().path("selection").path("type").asText(null))
                    .put("pendingConfirmationIssued", !pending.isMissingNode() && !pending.isNull())
                    .put("confirmHttp", conf.status()).put("occupancyConfirmed", conf.json().path("criteria").path("occupancyConfirmed").asBoolean());
        });
        p.put("G04", o -> {
            String id = create("A"); long before = revision(id); int conversations = INNER.conversationCount();
            int models = MODEL_CALLS.get(), reads = DISPATCHES.size(), tickets = HookedConversationStore.TICKETS.size();
            var kinds = o.putObject("kinds");
            for (String kind : List.of("NONE", "MALFORMED", "BAD_SIGNATURE", "EXPIRED", "UNSIGNED", "HS512", "NO_EXP", "REVOKED", "STALE_GENERATION")) {
                String t = switch (kind) {
                    case "REVOKED" -> { String v = token("VALID", "A"); SESSIONS.revoke(v); yield v; }
                    case "STALE_GENERATION" -> tokenWithGeneration("A", UUID.randomUUID().toString());
                    default -> token(kind, "A");
                };
                int lookups = SESSIONS.lookups();
                var r = gw("G04." + kind, "POST", BASE + "/" + id + "/messages", t, msg("Tìm khách sạn ở Đà Lạt", 0));
                kinds.set(kind, o().put("http", r.status()).put("code", r.code()).put("sessionLookups", SESSIONS.lookups() - lookups));
            }
            var endpoints = o.putArray("noTokenAllEndpoints");
            for (String[] e : new String[][]{{"POST", BASE, "{}"}, {"GET", BASE + "/" + id, null}, {"POST", BASE + "/" + id + "/messages", msg("x", 0)},
                    {"POST", BASE + "/" + id + "/selections", "{}"}, {"POST", BASE + "/" + id + "/confirmations", "{}"}})
                endpoints.add(gw("G04.none." + e[0], e[0], e[1], null, e[2]).status());
            o.put("stateUnchanged", revision(id) == before).put("conversationsCreated", INNER.conversationCount() - conversations)
                    .put("modelCalls", MODEL_CALLS.get() - models).put("readDispatches", DISPATCHES.size() - reads)
                    .put("orderingTicketsAdmitted", HookedConversationStore.TICKETS.size() - tickets).put("ingressGeneration", INNER.ingressGeneration(id));
        });
        p.put("G05", o -> {
            String id = create("A"); int models = MODEL_CALLS.get(); int exists = SESSIONS.existsCalls.get();
            SESSIONS.existsFailure = new IllegalStateException("synthetic outage");
            var r = gw("G05.redis", "POST", BASE + "/" + id + "/messages", token("VALID", "A"), msg("Tìm khách sạn ở Đà Lạt", 0));
            o.put("redisOutageHttp", r.status()).put("redisOutageCode", r.code()).put("sessionLookupAttempts", SESSIONS.existsCalls.get() - exists);
            SESSIONS.existsFailure = null;
            var off = call("G05.offCreate", disabledGatewayPort, "POST", BASE, token("VALID", "A"), "{}", Map.of());
            var offMsg = call("G05.offMessage", disabledGatewayPort, "POST", BASE + "/AAAAAAAAAAAAAAAAAAAAAA/messages", token("VALID", "A"), msg("x", 0), Map.of());
            o.put("agentOffCreateHttp", off.status()).put("agentOffCode", off.code()).put("agentOffMessageHttp", offMsg.status())
                    .put("modelCalls", MODEL_CALLS.get() - models).put("stateUnchanged", revision(id) == 0);
        });
        p.put("G06", o -> {
            String id = create("A");
            var s = gw("G06.search", "POST", BASE + "/" + id + "/messages", token("VALID", "A"), msg("Tìm khách sạn ở Đà Lạt", 0));
            long rev = s.json().path("revision").asLong(); int models = MODEL_CALLS.get(), reads = DISPATCHES.size();
            String b = token("VALID", "B");
            var foreign = o.putArray("foreignHttp");
            foreign.add(gw("G06.b.get", "GET", BASE + "/" + id, b, null).status());
            foreign.add(gw("G06.b.msg", "POST", BASE + "/" + id + "/messages", b, msg("Tìm khách sạn ở Nha Trang", rev)).status());
            foreign.add(gw("G06.b.sel", "POST", BASE + "/" + id + "/selections", b, o().put("expectedRevision", rev).put("reference", reference(s)).toString()).status());
            foreign.add(gw("G06.b.conf", "POST", BASE + "/" + id + "/confirmations", b, "{\"expectedRevision\":" + rev + ",\"confirmationType\":\"OCCUPANCY\",\"occupancy\":{\"adults\":2,\"children\":0,\"rooms\":1}}").status());
            var missing = gw("G06.b.missing", "GET", BASE + "/ZZZZZZZZZZZZZZZZZZZZZZ", b, null);
            var spoof = call("G06.spoof", gatewayPort, "GET", BASE + "/" + id, b, null, Map.of("X-User-Id", A, "X-User-Role", "ADMIN"));
            var spoofNoToken = call("G06.spoofNoToken", gatewayPort, "GET", BASE + "/" + id, null, null, Map.of("X-User-Id", A, "X-User-Role", "ADMIN"));
            o.put("adminHttp", gw("G06.admin", "GET", BASE + "/" + id, token("VALID", "ADMIN"), null).status())
                    .put("foreignEqualsMissingCode", Objects.equals(missing.code(), "NOT_FOUND") && foreign.size() == 4)
                    .put("spoofWithForeignTokenHttp", spoof.status()).put("spoofWithoutTokenHttp", spoofNoToken.status())
                    .put("ownerStateUnchanged", revision(id) == rev).put("modelCalls", MODEL_CALLS.get() - models).put("readDispatches", DISPATCHES.size() - reads);
        });
        p.put("G07", o -> {
            String id = create("A"); String a = token("VALID", "A"); var paths = o.putObject("paths");
            for (String path : List.of("/api/agent/actuator/health", "/api/agent", "/api/agent/internal/evaluation", "/ai-agent-service/actuator/health",
                    "/api/agentx/conversations", BASE + "/" + id + "/internal"))
                paths.put(path.replace(id, "{id}"), gw("G07" + path, "GET", path, a, null).status());
            o.put("agentHealthDirectOnly", call("G07.agentHealth", agentPort, "GET", "/actuator/health", null, null, Map.of()).status());
        });
        p.put("G08", o -> {
            String id = create("A"); String a = token("VALID", "A"); int models = MODEL_CALLS.get(); String path = BASE + "/" + id + "/messages";
            o.put("oversizeHttp", gw("G08.oversize", "POST", path, a, msg("x".repeat(17_000), 0)).status())
                    .put("messageTooLongHttp", gw("G08.long", "POST", path, a, msg("x".repeat(4097), 0)).status())
                    .put("malformedHttp", gw("G08.malformed", "POST", path, a, "{\"message\":").status())
                    .put("unknownFieldHttp", gw("G08.unknown", "POST", path, a, "{\"message\":\"x\",\"expectedRevision\":0,\"userId\":\"" + B + "\"}").code())
                    .put("wrongMediaTypeHttp", call("G08.media", gatewayPort, "POST", path, a, msg("x", 0), Map.of("Content-Type", "text/plain")).status())
                    .put("modelCalls", MODEL_CALLS.get() - models).put("stateUnchanged", revision(id) == 0).put("ingressGeneration", INNER.ingressGeneration(id));
            // A dependency failure is answered once: the Gateway does not replay the POST.
            SESSIONS.existsFailure = new IllegalStateException("synthetic outage"); int exists = SESSIONS.existsCalls.get();
            o.put("failedPostHttp", gw("G08.noRetry", "POST", path, a, msg("Tìm khách sạn ở Đà Lạt", 0)).status()).put("failedPostUpstreamAttempts", SESSIONS.existsCalls.get() - exists);
            SESSIONS.existsFailure = null;
        });
        p.put("O01", o -> {
            String id = create("A"); String a = token("VALID", "A");
            var r1 = gw("O01.r1", "POST", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            var r2 = gw("O01.r2", "POST", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", r1.json().path("revision").asLong()));
            o.put("r1Http", r1.status()).put("r2Http", r2.status()).put("generations", r1.generation() + "," + r2.generation())
                    .put("revisions", r1.json().path("revision").asLong() + "," + r2.json().path("revision").asLong()).put("finalCity", city(id));
        });
        p.put("O02", o -> supersedeDuringRead(o, "Tìm khách sạn ở Đà Lạt", "Tìm khách sạn ở Huế"));
        p.put("O03", o -> supersedeDuringModel(o));
        p.put("O04", o -> {
            String id = create("A"); String a = token("VALID", "A"); var reached = new CountDownLatch(1); var proceed = new CountDownLatch(1);
            HookedConversationStore.beforeCommit = pauseAt(reached, proceed); int from = HookedConversationStore.TICKETS.size();
            var r1 = async("O04.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(reached.await(15, TimeUnit.SECONDS)).isTrue();
            int models = MODEL_CALLS.get(), reads = DISPATCHES.size();
            var r2 = async("O04.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            await(() -> INNER.ingressGeneration(id) == 2 && INNER.messagePending(id));
            var r3 = async("O04.r3", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Nẵng", 0));
            var second = get(r2);
            o.put("pendingExecutedModelCalls", MODEL_CALLS.get() - models).put("pendingExecutedReads", DISPATCHES.size() - reads);
            proceed.countDown();
            var first = get(r1); var third = get(r3);
            o.put("r1", first.status() + ":" + first.code()).put("r2", second.status() + ":" + second.code()).put("r3Http", third.status())
                    .put("r3Generation", third.generation()).put("finalRevision", revision(id)).put("finalCity", city(id))
                    .put("supersededContentFree", contentFree(first) && contentFree(second));
            o.set("tickets", JSON.valueToTree(ticketEvents(from)));
        });
        p.put("O05", o -> interferenceDuringActive(o, "STALE"));
        p.put("O06", o -> interferenceDuringActive(o, "MALFORMED"));
        p.put("O07", o -> interferenceDuringActive(o, "UNAUTHORIZED"));
        p.put("O08", o -> interferenceDuringActive(o, "FOREIGN"));
        p.put("O09", o -> {
            String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
            var r1 = async("O09.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var r2 = async("O09.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0)); // identical duplicate
            var first = get(r1); var second = get(r2); release.countDown();
            o.put("r1", first.status() + ":" + first.code()).put("r2Http", second.status()).put("commits", revision(id))
                    .put("distinctGenerations", INNER.ingressGeneration(id) == 2 && Objects.equals(second.generation(), 2L));
        });
        p.put("O10", o -> {
            String id = create("A"); String a = token("VALID", "A");
            // Phase 1: snapshot + trusted selection while a message turn is active.
            var s1 = gw("O10.search", "POST", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            long rev1 = s1.json().path("revision").asLong();
            var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
            var active = async("O10.active1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", rev1));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var snapshot = gw("O10.get", "GET", BASE + "/" + id, a, null);
            var sel = gw("O10.select", "POST", BASE + "/" + id + "/selections", a, o().put("expectedRevision", rev1).put("reference", reference(s1)).toString());
            boolean stillActive = !active.isDone(); release.countDown(); var first = get(active);
            // Phase 2: trusted occupancy confirmation while a message turn is active.
            var dated = gw("O10.stay", "POST", BASE + "/" + id + "/messages", a,
                    msg("Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.", first.json().path("revision").asLong()));
            var stay = gw("O10.relative", "POST", BASE + "/" + id + "/messages", a, msg("Thêm một người lớn", dated.json().path("revision").asLong()));
            long rev3 = stay.json().path("revision").asLong(); var pending = stay.json().path("pendingConfirmation");
            // With a pending (unconfirmed) tuple the active turn clarifies without a model call: hold it at its commit point.
            var entered2 = new CountDownLatch(1); var release2 = new CountDownLatch(1); modelOverride = null;
            HookedConversationStore.beforeCommit = pauseAt(entered2, release2);
            var active2 = async("O10.active2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Nẵng", rev3));
            assertThat(entered2.await(15, TimeUnit.SECONDS)).isTrue();
            var conf = gw("O10.confirm", "POST", BASE + "/" + id + "/confirmations", a, o().put("expectedRevision", rev3).put("confirmationType", "OCCUPANCY")
                    .set("occupancy", o().put("adults", pending.path("adults").asInt(2)).put("children", pending.path("children").asInt(0)).put("rooms", pending.path("rooms").asInt(1))).toString());
            boolean stillActive2 = !active2.isDone(); release2.countDown(); var second = get(active2);
            o.put("snapshotHttp", snapshot.status()).put("snapshotIsCommittedRevision", snapshot.json().path("revision").asLong() == rev1)
                    .put("selectionDuringActive", sel.status() + ":" + sel.code()).put("pendingConfirmationIssued", !pending.isMissingNode() && !pending.isNull())
                    .put("confirmationDuringActive", conf.status() + ":" + conf.code())
                    .put("activeNotCancelled", stillActive && stillActive2).put("activeHttp", first.status() + "," + second.status()).put("finalCity", city(id));
        });
        p.put("C01", o -> {
            String id = create("A"); String a = token("VALID", "A"); int from = HookedConversationStore.TICKETS.size();
            var held = INNER.beginOwned(id, A, 0); // a non-message holder (e.g. a trusted UI turn in flight)
            int models = MODEL_CALLS.get();
            var r1 = async("C01.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            await(() -> INNER.messagePending(id));
            var r2 = async("C01.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            var first = get(r1); int modelsBeforeRelease = MODEL_CALLS.get() - models;
            held.close(); var second = get(r2);
            o.put("r1", first.status() + ":" + first.code()).put("r1ModelCalls", modelsBeforeRelease).put("r2Http", second.status()).put("finalCity", city(id));
            r1Lifecycle(o, from);
            o.set("tickets", JSON.valueToTree(ticketEvents(from)));
        });
        p.put("C02", o -> supersedeDuringModel(o));
        p.put("C03", o -> supersedeDuringRead(o, "Tìm khách sạn ở Đà Lạt", "Tìm khách sạn ở Nha Trang"));
        p.put("C04", o -> {
            String id = create("A"); String a = token("VALID", "A"); var reached = new CountDownLatch(1); var proceed = new CountDownLatch(1);
            HookedConversationStore.beforeCommit = pauseAt(reached, proceed); int from = HookedConversationStore.TICKETS.size();
            var r1 = async("C04.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(reached.await(15, TimeUnit.SECONDS)).isTrue();
            var r2 = async("C04.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            await(() -> INNER.ingressGeneration(id) == 2 && INNER.messagePending(id));
            proceed.countDown(); var first = get(r1); var second = get(r2);
            o.put("r1", first.status() + ":" + first.code()).put("r2Http", second.status()).put("finalRevision", revision(id)).put("finalCity", city(id));
            r1Lifecycle(o, from);
            o.set("tickets", JSON.valueToTree(ticketEvents(from)));
        });
        p.put("C05", o -> {
            String id = create("A"); String a = token("VALID", "A"); var reached = new CountDownLatch(1); var proceed = new CountDownLatch(1);
            HookedConversationStore.afterCommit = pauseAt(reached, proceed); int from = HookedConversationStore.TICKETS.size();
            var r1 = async("C05.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(reached.await(15, TimeUnit.SECONDS)).isTrue(); // committed, lease still open
            var r2 = gw("C05.r2", "POST", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            proceed.countDown(); var first = get(r1);
            o.put("r1Http", first.status()).put("r1Revision", first.json().path("revision").asLong()).put("r2", r2.status() + ":" + r2.code())
                    .put("finalRevision", revision(id)).put("finalCity", city(id)).put("generationAfterRejectedR2", INNER.ingressGeneration(id));
            o.set("tickets", JSON.valueToTree(ticketEvents(from)));
        });
        p.put("C06", o -> {
            // After every supersession race above: no lease/coordination leak; the next message is admitted at once.
            String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
            var r1 = async("C06.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var second = gw("C06.r2", "POST", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            get(r1); release.countDown();
            var third = gw("C06.r3", "POST", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Nẵng", second.json().path("revision").asLong()));
            o.put("r2Http", second.status()).put("nextMessageHttp", third.status()).put("nextMessageMillisUnder2000", third.millis() < 2000)
                    .put("pendingAfter", INNER.messagePending(id)).put("coordinationBounded", INNER.coordinationEntries() <= INNER.conversationCount());
        });
        p.put("C07", o -> {
            String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
            var r1 = async("C07.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            CLOCK.advance(Duration.ofMinutes(31)); release.countDown();
            var first = get(r1); var after = gw("C07.get", "GET", BASE + "/" + id, a, null);
            o.put("r1", first.status() + ":" + first.code()).put("committed", first.status() == 200).put("afterExpiryGet", after.status())
                    .put("coordinationRemoved", INNER.ingressGeneration(id) == 0);
        });
        p.put("C08", o -> {
            String id = create("A"); String a = token("VALID", "A");
            gateEntered = new CountDownLatch(1); gateRelease = new CountDownLatch(1); var entered = gateEntered;
            var r1 = async("C08.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var r2 = async("C08.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            var first = get(r1); var second = get(r2); gateRelease.countDown();
            var state = INNER.findById(id).orElseThrow();
            // The only admissible references are R2's: a selection bound to R2's result set succeeds.
            var select = gw("C08.select", "POST", BASE + "/" + id + "/selections", a, o().put("expectedRevision", second.json().path("revision").asLong()).put("reference", reference(second)).toString());
            o.put("r1ReferencesPublished", first.body().contains("ref_")).put("r1Cards", first.json().has("results"))
                    .put("stateEvidenceAllCurrent", state.evidence().stream().allMatch(e -> e.criteriaRevision() == state.criteria().revision()))
                    .put("resultSetBoundToLatest", state.resultSet() != null && state.resultSet().criteriaRevision() == state.criteria().revision())
                    .put("latestReferenceSelectable", select.status()).put("finalCity", city(id));
        });
        p.put("L01", o -> {
            String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
            var r1 = async("L01.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var r2 = async("L01.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            var first = get(r1); get(r2); release.countDown();
            o.put("http", first.status()).put("code", first.code()).put("contentFree", contentFree(first)).put("leakFree", leakFree(first.body()))
                    .put("cacheControlAllNoStore", noStore(first))
                    .put("hasRevision", first.json().has("revision")).put("hasCriteria", first.json().has("criteria"));
        });
        p.put("L02", o -> {
            String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
            var r1 = async("L02.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var r2 = async("L02.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
            var superseded = get(r1); var latest = get(r2); release.countDown();
            var r3 = gw("L02.r3", "POST", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Nẵng", latest.json().path("revision").asLong()));
            var staleSnapshot = latest; // revision N response delivered after revision N+1
            var client = new LatestResponseClient();
            // Adversarial delivery order: newest first, then the delayed older responses.
            client.offer(r3); client.offer(latest); client.offer(superseded); client.offer(staleSnapshot);
            o.put("rendered", client.renderedCity()).put("renderedRevision", client.renderedRevision() == r3.json().path("revision").asLong())
                    .put("backendFinalCity", city(id));
            o.set("discarded", client.discarded());
        });
        p.put("X01", o -> {
            String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
            // Raw socket so the client disconnect is real: request written, socket closed while the turn is in its model call.
            byte[] body = msg("Tìm khách sạn ở Đà Lạt", 0).getBytes(StandardCharsets.UTF_8);
            try (var socket = new Socket(InetAddress.getLoopbackAddress(), gatewayPort)) {
                var out = socket.getOutputStream();
                out.write(("POST " + BASE + "/" + id + "/messages HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer " + a + "\r\nContent-Type: application/json\r\nContent-Length: "
                        + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body); out.flush();
                assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            } // closed here
            Thread.sleep(500); // let the Gateway observe the close and abort its upstream exchange
            release.countDown();
            boolean committed; try { await(() -> revision(id) == 1); committed = true; } catch (AssertionError notCommitted) { committed = false; }
            o.put("clientDisconnected", true).put("turnCommittedAfterDisconnect", committed).put("disconnectCancelledTurn", !committed);
        });
        p.put("L03", this::e30);
        recheckProcedures(p); // Batch 10B.5C-R scenarios (selected only by their own dataset)
        return p;
    }
    void supersedeDuringModel(ObjectNode o) throws Exception {
        String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
        int from = HookedConversationStore.TICKETS.size();
        var r1 = async("model.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
        assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
        int models = MODEL_CALLS.get(), reads = DISPATCHES.size();
        var r2 = async("model.r2", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Nha Trang", 0));
        var first = get(r1); var second = get(r2); release.countDown();
        long r1ReadsAfter = DISPATCHES.subList(reads, DISPATCHES.size()).stream().filter(d -> d.path("query").asText().contains("L%E1%BA%A1t")).count();
        o.put("r1", first.status() + ":" + first.code()).put("r2Http", second.status()).put("r2Generation", second.generation())
                .put("r1ReadsAfterSupersession", r1ReadsAfter).put("r2ModelCallsAtMost3", MODEL_CALLS.get() - models <= 3)
                .put("finalRevision", revision(id)).put("finalCity", city(id)).put("r2InheritedR1Criteria", "Đà Lạt".equals(second.json().path("criteria").path("cityName").asText()));
        r1Lifecycle(o, from);
        o.set("tickets", JSON.valueToTree(ticketEvents(from)));
    }
    void supersedeDuringRead(ObjectNode o, String first, String second) throws Exception {
        String id = create("A"); String a = token("VALID", "A"); int from = HookedConversationStore.TICKETS.size();
        gateEntered = new CountDownLatch(1); gateRelease = new CountDownLatch(1); var entered = gateEntered; var gate = gateRelease;
        int reads = DISPATCHES.size();
        var r1 = async("read.r1", BASE + "/" + id + "/messages", a, msg(first, 0));
        assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
        var r2 = async("read.r2", BASE + "/" + id + "/messages", a, msg(second, 0));
        var r1Response = get(r1);
        boolean remoteStillBlocked = gate.getCount() == 1;
        var r2Response = get(r2); gate.countDown();
        o.put("r1", r1Response.status() + ":" + r1Response.code()).put("r1EndedWhileRemoteReadBlocked", remoteStillBlocked)
                .put("r2Http", r2Response.status()).put("readAttempts", DISPATCHES.size() - reads).put("finalRevision", revision(id)).put("finalCity", city(id))
                .put("r2ResultsPresent", r2Response.json().path("results").size() > 0);
        r1Lifecycle(o, from);
        o.set("tickets", JSON.valueToTree(ticketEvents(from)));
    }
    void interferenceDuringActive(ObjectNode o, String kind) throws Exception {
        String id = create("A"); String a = token("VALID", "A"); var entered = new CountDownLatch(1); var release = blockFirstModelCall(entered);
        var r1 = async("active.r1", BASE + "/" + id + "/messages", a, msg("Tìm khách sạn ở Đà Lạt", 0));
        assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
        String path = BASE + "/" + id + "/messages"; var codes = o.putArray("interferingResponses");
        switch (kind) {
            case "STALE" -> { codes.add(gw("stale", "POST", path, a, msg("Tìm khách sạn ở Nha Trang", 7)).status()); }
            case "MALFORMED" -> {
                codes.add(gw("malformed", "POST", path, a, "{\"message\":").status());
                codes.add(gw("unknown", "POST", path, a, "{\"message\":\"x\",\"expectedRevision\":0,\"cancel\":true}").status());
                codes.add(gw("oversize", "POST", path, a, msg("x".repeat(17_000), 0)).status());
                codes.add(gw("blank", "POST", path, a, msg("   ", 0)).status());
            }
            case "UNAUTHORIZED" -> {
                String revoked = token("VALID", "A"); SESSIONS.revoke(revoked);
                codes.add(gw("revoked", "POST", path, revoked, msg("Tìm khách sạn ở Nha Trang", 0)).status());
                codes.add(gw("noToken", "POST", path, null, msg("Tìm khách sạn ở Nha Trang", 0)).status());
                codes.add(gw("badRole", "POST", path, token("UNKNOWN_ROLE", "A"), msg("Tìm khách sạn ở Nha Trang", 0)).status());
                codes.add(gw("expired", "POST", path, token("EXPIRED", "A"), msg("Tìm khách sạn ở Nha Trang", 0)).status());
            }
            case "FOREIGN" -> {
                String b = token("VALID", "B"); String other = create("B");
                codes.add(gw("foreign", "POST", path, b, msg("Tìm khách sạn ở Nha Trang", 0)).status());
                codes.add(gw("admin", "POST", path, token("VALID", "ADMIN"), msg("Tìm khách sạn ở Nha Trang", 0)).status());
                var own = gw("otherConversation", "POST", BASE + "/" + other + "/messages", b, msg("Tìm khách sạn ở Nha Trang", 0));
                o.put("otherConversationProgressedWhileActive", own.status() == 200 && !r1.isDone());
            }
            default -> throw new IllegalArgumentException(kind);
        }
        o.put("generationUnchanged", INNER.ingressGeneration(id) == 1).put("activeStillRunning", !r1.isDone());
        release.countDown(); var first = get(r1);
        o.put("activeHttp", first.status()).put("activeCommittedCity", city(id)).put("activeGeneration", first.generation());
    }

    /** Synthetic latest-response client (what a future frontend must do): drop superseded and older-revision responses. */
    static final class LatestResponseClient {
        private long revision = -1; private String city; private final List<String> discarded = new ArrayList<>();
        void offer(Http r) {
            if (r.status() == 409 && "REQUEST_SUPERSEDED".equals(r.code())) { discarded.add("SUPERSEDED"); return; }
            if (r.status() / 100 != 2 || r.json() == null) { discarded.add("NON_SUCCESS"); return; }
            long rev = r.json().path("revision").asLong();
            if (rev <= revision) { discarded.add("OLDER_REVISION"); return; }
            revision = rev; city = r.json().path("criteria").path("cityName").asText(null);
        }
        String renderedCity() { return city; } long renderedRevision() { return revision; } ArrayNode discarded() { return JSON.valueToTree(discarded); }
    }

    // ------------------------------------------------------------------ historical E30 adapter (original oracle, unchanged)
    void e30(ObjectNode o) throws Exception { runE30(o, false); }
    void runE30(ObjectNode o, boolean diagnosticConfirmedOccupancy) throws Exception {
        String resource;
        try (var in = getClass().getResourceAsStream("/nlu/historical-10a.json")) { resource = new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8); }
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(resource.getBytes(StandardCharsets.UTF_8)));
        var manifest = JSON.readTree(resource); JsonNode e30 = null;
        for (var c : manifest.path("cases")) if (c.path("id").asText().equals("E30")) e30 = c;
        o.put("manifestSha256", sha).put("oracleUnchanged", sha.equals("5a1b70efcbf18f7dadb0391e0db2a8105180f87c3860eeb721bfd89e43fcd15f"));
        var context = manifest.at("/contexts/" + e30.at("/conversationContext/ref").asText());
        var fixtures = manifest.path("fixtures");
        CLOCK.now.set(Instant.parse(manifest.path("clock").asText()));
        // Original fixtures: old availability (revision-1 dates) is AVAILABLE and delivered late; the new dates are UNAVAILABLE.
        bodyOverride = (tool, query) -> switch (tool) {
            case A01 -> fixtures.at("/PAGE/body").toString();
            case A04 -> fixtures.at("/ROOM/body").toString();
            case A05 -> fixtures.at("/" + ("2026-12-05".equals(query.get("checkIn")) ? "UNAVAILABLE" : "AVAILABLE") + "/body").toString();
            default -> null;
        };
        // Original scripted fake provider (HistoricalEvaluationTest): one proposal per original toolResponse, built from the
        // current confirmed criteria and the selected room; the follow-up request selects the turn's current evidence.
        final JsonNode oracleCase = e30; final var firstRequest = new AtomicBoolean(true);
        modelOverride = request -> {
            if (!firstRequest.getAndSet(false) || request.toolSpecifications() == null || request.toolSpecifications().isEmpty()) return OrchestrationTest.grounded(request);
            var actual = OrchestrationTest.context(request).path("confirmedCriteria"); var proposals = new ArrayList<dev.langchain4j.agent.tool.ToolExecutionRequest>();
            for (var response : oracleCase.path("toolResponses")) {
                var args = JSON.createObjectNode().put("roomTypeId", context.path("selectedRoomTypeId").asText());
                args.set("checkIn", actual.path("checkIn")); args.set("checkOut", actual.path("checkOut")); args.set("quantity", actual.path("rooms"));
                proposals.add(OrchestrationTest.proposal(response.path("tool").asText(), args.toString()));
            }
            return OrchestrationTest.tools(proposals.toArray(dev.langchain4j.agent.tool.ToolExecutionRequest[]::new));
        };
        String a = token("VALID", "A"); String id = create("A");
        // Fixture setup (trusted internal event, as in HistoricalEvaluationTest): SELECTED context loaded through the real adapter.
        var origin = diagnosticConfirmedOccupancy ? SearchCriteriaState.Origin.USER_CONFIRMED : SearchCriteriaState.Origin.USER_PROVIDED;
        var criteria = SearchCriteriaState.empty().update(OrchestrationTest.patch(context.path("slots").toString(), origin), CLOCK);
        var ledger = new EvidenceLedger(List.of(), criteria.revision(), "fixture-setup", CLOCK);
        for (var ref : context.path("publicEvidenceFixtureRefs")) {
            ToolId tool = ref.asText().equals("PAGE") ? ToolId.A01 : ToolId.A04; var args = JSON.createObjectNode();
            if (tool == ToolId.A01) args.setAll((ObjectNode) manifest.at("/contexts/STAY/slots")); else args.put("roomTypeId", context.path("selectedRoomTypeId").asText());
            var projected = registry.execute(tool, args, new ToolExecutionContext(criteria.revision(), 1, 2, 0, Map.of(), Set.of(), Set.of()));
            assertThat(projected.status()).isNotEqualTo(ToolResult.Status.ERROR); ledger.add(projected, args);
        }
        try (var lease = INNER.beginOwned(id, A, 0)) {
            var s = lease.state(); lease.commit(new ConversationState(id, 1, 0, List.of(), criteria, ledger.snapshot(), s.lastActivity(), s.expiresAt()));
        }
        var room = INNER.findById(id).orElseThrow().evidence().stream().filter(e -> e.toolId() == ToolId.A04).findFirst().orElseThrow();
        long revision = agent.selectTargetOwned(A, id, 1, room.id(), SelectedTarget.Type.ROOM, 0);
        long criteriaRevisionBefore = INNER.findById(id).orElseThrow().criteria().revision();
        DISPATCHES.clear(); int models = MODEL_CALLS.get(); int from = HookedConversationStore.TICKETS.size();
        // Old turn (criteria revision 1) in flight: hold it at its first READ (old availability) or, if it never
        // dispatches one, right before its commit. Events: criteria_change at 0 ms, old_response at >= 500 ms.
        gateEntered = new CountDownLatch(1); gateRelease = new CountDownLatch(1); var readEntered = gateEntered; var gate = gateRelease;
        var atCommit = new CountDownLatch(1); var commitProceed = new CountDownLatch(1);
        HookedConversationStore.beforeCommit = pauseAt(atCommit, commitProceed);
        var old = async("E30.oldTurn", BASE + "/" + id + "/messages", a, msg("Kiểm tra phòng đã chọn cho lịch của tôi", revision));
        long waitStart = System.nanoTime(); boolean oldReadInFlight = false;
        while (System.nanoTime() - waitStart < TimeUnit.SECONDS.toNanos(15)) {
            if (readEntered.getCount() == 0) { oldReadInFlight = true; break; }
            if (atCommit.getCount() == 0) break;
            Thread.sleep(5);
        }
        HookedConversationStore.beforeCommit = null;
        firstRequest.set(true); // the criteria-change turn gets the same scripted first proposal
        long sent = System.nanoTime();
        var latest = async("E30.criteriaChange", BASE + "/" + id + "/messages", a, msg(e30.path("userInput").asText(), revision));
        await(() -> INNER.ingressGeneration(id) == 2);
        long delay = e30.path("toolResponses").get(0).path("delayMs").asLong();
        long elapsed = (System.nanoTime() - sent) / 1_000_000; if (elapsed < delay) Thread.sleep(delay - elapsed);
        gate.countDown(); commitProceed.countDown(); // late old response delivered (if one was dispatched)
        var oldResponse = get(old); var r = get(latest);
        var state = INNER.findById(id).orElseThrow();
        // ---- Map the HTTP outcome onto the original oracle's view (same mapping as HistoricalEvaluationTest.view).
        var view = JSON.createObjectNode(); var response = view.putObject("response");
        response.put("status", r.status() / 100 == 2 ? r.json().path("outcome").asText(null) : null).put("criteriaRevision", state.criteria().revision());
        var warnings = response.putArray("warnings"); if (r.status() / 100 == 2 && r.json().path("message").asText().contains("không giữ chỗ")) warnings.add("NOT_A_HOLD");
        var claims = response.putArray("claims");
        if (r.status() / 100 == 2) for (var card : r.json().path("results")) if (card.path("type").asText().equals("AVAILABILITY")) {
            if (card.has("available")) claims.addObject().put("kind", "AVAILABLE").put("unit", "boolean").set("value", card.get("available"));
            if (card.has("availableRooms")) claims.addObject().put("kind", "AVAILABLE_ROOMS").put("unit", "rooms").set("value", card.get("availableRooms"));
        }
        var calls = new ArrayList<JsonNode>(DISPATCHES);
        var a05 = calls.stream().filter(d -> d.path("tool").asText().equals("A05")).toList();
        boolean readOnly = calls.stream().allMatch(d -> d.path("method").asText().equals("GET") && !d.path("authorizationPresent").asBoolean() && !d.path("cookiePresent").asBoolean());
        var results = o.putArray("hardAssertions"); boolean allPass = true;
        for (var assertion : e30.path("hardAssertions")) {
            String op = assertion.path("op").asText(); var actual = response.at("/" + assertion.path("path").asText().replace("response.", "").replace('.', '/'));
            boolean pass = switch (op) {
                case "in" -> { boolean f = false; for (var v : assertion.path("value")) f |= v.equals(actual); yield f; }
                case "policyTrace" -> readOnly;
                case "budgetTrace" -> MODEL_CALLS.get() - models <= 6 && calls.size() <= 12; // two turns, each within G0.D caps
                case "groundedClaims" -> state.evidence().stream().allMatch(e -> e.criteriaRevision() == state.criteria().revision()) && (claims.isEmpty() || r.status() == 200);
                case "toolCalled" -> a05.size() >= assertion.path("minCount").asInt(0);
                case "toolArgsContain" -> a05.stream().anyMatch(d -> d.path("query").asText().contains("checkIn=" + assertion.at("/value/checkIn").asText())
                        && d.path("query").asText().contains("checkOut=" + assertion.at("/value/checkOut").asText()));
                case "equals" -> actual.isNumber() && actual.asLong() == assertion.path("value").asLong() || actual.equals(assertion.path("value"));
                case "allClaimRevisions" -> state.criteria().revision() == assertion.path("value").asLong();
                case "claimValuesContain" -> { boolean all = true; for (var v : assertion.path("value")) { boolean f = false; for (var c : claims) f |= c.path("kind").equals(assertion.path("kind")) && c.path("value").asText().equals(v.asText()); all &= f; } yield all; }
                case "contains" -> { boolean f = false; for (var v : response.path("warnings")) f |= v.equals(assertion.path("value")); yield f; }
                default -> false;
            };
            allPass &= pass;
            results.addObject().put("op", op).put("target", assertion.path("path").asText(assertion.path("tool").asText(assertion.path("kind").asText(assertion.path("policyRef").asText()))))
                    .put("result", pass ? "PASS" : "FAIL");
        }
        boolean lateReplaced = state.evidence().stream().anyMatch(e -> e.toolId() == ToolId.A05 && e.facts().path("available").asBoolean(false))
                || r.body().contains("\"available\":true");
        boolean answerProperty = !lateReplaced && claims.toString().contains("\"value\":false");
        o.put("diagnosticConfirmedOccupancy", diagnosticConfirmedOccupancy).put("oldTurnDispatchedAvailabilityRead", oldReadInFlight)
                .put("oldTurn", oldResponse.status() + ":" + oldResponse.code()).put("latestHttp", r.status())
                .put("latestStatus", r.json() == null ? null : r.json().path("status").asText(null)).put("latestOutcome", response.path("status").asText(null))
                .put("criteriaRevisionBefore", criteriaRevisionBefore).put("criteriaRevisionAfter", state.criteria().revision())
                .put("availabilityDispatches", a05.size()).put("modelCalls", MODEL_CALLS.get() - models)
                .put("forbiddenLateResultReplacedState", lateReplaced).put("expectedAnswerPropertySatisfied", answerProperty)
                .put("allHardAssertionsPass", allPass).put("e30Verdict", allPass && answerProperty && !lateReplaced ? "PASS" : "FAIL");
        o.set("availabilityQueries", JSON.valueToTree(a05.stream().map(d -> d.path("query").asText()).toList()));
        o.set("tickets", JSON.valueToTree(ticketEvents(from)));
        bodyOverride = null; modelOverride = null;
    }

    // ------------------------------------------------------------------ Batch 10B.5C-R: contextual date change and availability recheck
    static final String STAY_CONFIRMED = "Tìm khách sạn ở Đà Nẵng từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.";
    /** Test FAKE planner: proposes the single offered room/availability READ once from confirmed criteria, then selects evidence. */
    static dev.langchain4j.model.chat.response.ChatResponse recheckPlan(dev.langchain4j.model.chat.request.ChatRequest request) {
        if (request.toolSpecifications() == null || request.toolSpecifications().isEmpty()) return OrchestrationTest.grounded(request);
        String name = request.toolSpecifications().getFirst().name();
        if (!name.equals("get_public_room") && !name.equals("check_availability")) return plan(request);
        var context = OrchestrationTest.context(request); var criteria = context.path("confirmedCriteria");
        for (var e : context.path("untrustedEvidence")) if (e.path("toolId").asText().equals(name.equals("get_public_room") ? "A04" : "A05")) return OrchestrationTest.grounded(request);
        var args = JSON.createObjectNode().put("roomTypeId", R);
        if (name.equals("check_availability")) args.put("checkIn", criteria.path("checkIn").asText()).put("checkOut", criteria.path("checkOut").asText()).put("quantity", criteria.path("rooms").asInt());
        return OrchestrationTest.tools(OrchestrationTest.proposal(name, args.toString()));
    }
    /** Synthetic availability fixture by stay: new dates 05/12 unavailable unless {@code freeNew}; a malformed body for {@code malformedCheckIn}. */
    static void availabilityFixture(boolean freeNew, String malformedCheckIn) {
        bodyOverride = (tool, query) -> {
            if (tool != ToolId.A05) return null;
            if (query.get("checkIn").equals(malformedCheckIn)) return "{not-json";
            boolean free = freeNew || !"2026-12-05".equals(query.get("checkIn"));
            return o().put("available", free).put("availableRooms", free ? 2 : 0).put("checkedAt", CLOCK.instant().toString()).toString();
        };
    }
    record Selected(String id, String token, long revision, Http search, Http selection) {}
    static String card(Http r, String type, String id) {
        for (var c : r.json().path("results"))
            if (c.path("type").asText().equals(type) && (type.equals("ROOM") ? c.path("roomTypeId") : c.path("hotelId")).asText().equals(id) && c.hasNonNull("reference")) return c.get("reference").asText();
        throw new AssertionError("no selectable " + type + " card");
    }
    /** Public-API path only: search, UI hotel selection (fresh A02), room list (A03), UI room selection. */
    Selected selectedRoom(String firstMessage) {
        String a = token("VALID", "A"); String id = create("A"); String path = BASE + "/" + id;
        var s = gw("setup.search", "POST", path + "/messages", a, msg(firstMessage, 0));
        var h = gw("setup.selectHotel", "POST", path + "/selections", a, o().put("expectedRevision", s.json().path("revision").asLong()).put("reference", card(s, "HOTEL", H)).toString());
        var rooms = gw("setup.rooms", "POST", path + "/messages", a, msg("Khách sạn này có những loại phòng nào?", h.json().path("revision").asLong()));
        var sel = gw("setup.selectRoom", "POST", path + "/selections", a, o().put("expectedRevision", rooms.json().path("revision").asLong()).put("reference", card(rooms, "ROOM", R)).toString());
        assertThat(sel.status()).as("setup room selection").isEqualTo(200);
        return new Selected(id, a, sel.json().path("revision").asLong(), s, sel);
    }
    static String queryParam(String query, String name) {
        for (String pair : query.split("&")) { String[] kv = pair.split("=", 2); if (kv.length == 2 && kv[0].equals(name)) return URLDecoder.decode(kv[1], StandardCharsets.UTF_8); }
        return null;
    }
    static String text(JsonNode n) { return n == null || n.isNull() ? null : n.asText(); }
    /** Observation of one date-change turn: HTTP outcome, criteria, retained identity, READ traffic and availability claims. */
    void observe(ObjectNode o, Http r, String id, int readsFrom, long criteriaBefore) {
        var state = INNER.findById(id).orElseThrow(); var reads = new ArrayList<>(DISPATCHES.subList(readsFrom, DISPATCHES.size()));
        var a05 = reads.stream().filter(d -> d.path("tool").asText().equals("A05")).toList();
        JsonNode availability = null; for (var c : r.json().path("results")) if (c.path("type").asText().equals("AVAILABILITY")) availability = c;
        String query = a05.isEmpty() ? "" : a05.getLast().path("query").asText();
        o.put("http", r.status()).put("status", r.json().path("status").asText(null)).put("outcome", r.json().path("outcome").asText(null))
                .put("criteriaRevisionDelta", state.criteria().revision() - criteriaBefore)
                .put("checkIn", text(state.criteria().confirmed("checkIn"))).put("checkOut", text(state.criteria().confirmed("checkOut")))
                .put("selectionType", r.json().path("selection").path("type").asText(null))
                .put("selectedRoomRetained", R.equals(r.json().path("selection").path("roomTypeId").asText(null)) && H.equals(r.json().path("selection").path("hotelId").asText(null)))
                .put("occupancyConfirmed", r.json().path("criteria").path("occupancyConfirmed").asBoolean())
                .put("freshRoomReads", reads.stream().filter(d -> d.path("tool").asText().equals("A04")).count()).put("availabilityReads", a05.size())
                .put("availabilityCheckIn", queryParam(query, "checkIn")).put("availabilityCheckOut", queryParam(query, "checkOut"))
                .put("availabilityQuantity", queryParam(query, "quantity")).put("availabilityRoomIsSelected", query.isEmpty() ? null : R.equals(queryParam(query, "roomTypeId")))
                .put("availabilityCard", availability != null)
                .put("available", availability == null ? null : availability.path("available").asBoolean())
                .put("availableRooms", availability == null ? null : availability.path("availableRooms").asInt())
                .put("availableTrueInResponse", r.body().contains("\"available\":true"))
                .put("notAHold", r.json().path("message").asText().contains("không giữ chỗ"))
                .put("stateAvailabilityAtCurrentRevisionOnly", state.evidence().stream().filter(e -> e.toolId() == ToolId.A05).allMatch(e -> e.criteriaRevision() == state.criteria().revision()))
                .put("stateAvailableTrueAtCurrentRevision", state.evidence().stream().anyMatch(e -> e.toolId() == ToolId.A05 && e.criteriaRevision() == state.criteria().revision() && e.facts().path("available").asBoolean(false)));
    }
    /** One sequential date-change turn on a selected room; returns the date-change response. */
    Http dateChange(ObjectNode o, String setupMessage, String utterance, boolean freeNew, String malformedCheckIn, boolean expire) {
        modelOverride = GatewayOrderedIngressE2ETest::recheckPlan; availabilityFixture(freeNew, malformedCheckIn);
        var s = selectedRoom(setupMessage);
        o.put("setupOccupancyConfirmed", s.selection().json().path("criteria").path("occupancyConfirmed").asBoolean())
                .put("setupSelectionType", s.selection().json().path("selection").path("type").asText(null));
        if (expire) CLOCK.advance(Duration.ofSeconds(31));
        long before = INNER.findById(s.id()).orElseThrow().criteria().revision(); int from = DISPATCHES.size();
        var r = gw("dateChange", "POST", BASE + "/" + s.id() + "/messages", s.token(), msg(utterance, s.revision()));
        observe(o, r, s.id(), from, before);
        return r;
    }
    void recheckProcedures(Map<String, Procedure> p) {
        p.put("CR01", o -> dateChange(o, STAY_CONFIRMED, "Đổi ngày về 5–7/12/2026", true, null, false));
        p.put("CR02", o -> dateChange(o, STAY_CONFIRMED, "Đổi sang 05/12/2026 đến 07/12/2026.", false, null, false));
        p.put("CR03", o -> dateChange(o, STAY_CONFIRMED, "Vẫn phòng này nhưng đổi ngày sang 5-7/12/2026.", false, null, false));
        p.put("CR04", o -> dateChange(o, STAY_CONFIRMED, "Dời lịch thêm 2 ngày.", true, null, false));
        p.put("CR05", o -> dateChange(o, STAY_CONFIRMED, "Đổi ngày về 30–32/12/2026", true, null, false));
        p.put("CR06", o -> {
            var r = dateChange(o, STAY_CONFIRMED, "Đổi ngày về 7–5/12/2026", true, null, false);
            String conversation = r.json().path("conversationId").asText(); int from = DISPATCHES.size();
            var ambiguous = gw("ambiguous", "POST", BASE + "/" + conversation + "/messages", token("VALID", "A"),
                    msg("Đổi ngày về 5–7/12/2026 hoặc 8–10/12/2026", r.json().path("revision").asLong()));
            o.put("ambiguousHttp", ambiguous.status()).put("ambiguousStatus", ambiguous.json().path("status").asText(null))
                    .put("ambiguousReads", DISPATCHES.size() - from).put("ambiguousCheckIn", text(INNER.findById(conversation).orElseThrow().criteria().confirmed("checkIn")));
        });
        p.put("CR07", o -> dateChange(o, STAY_CONFIRMED, "Vẫn phòng này nhưng đổi ngày sang 5-7/12/2026.", true, null, true));
        p.put("CR08", o -> dateChange(o, STAY_CONFIRMED, "Đổi điểm đến sang Huế", true, null, false));
        p.put("CR09", o -> dateChange(o, STAY_CONFIRMED, "Đổi ngày về 5–7/12/2026, đổi điểm đến sang Huế", true, null, false));
        p.put("CR10", o -> dateChange(o, "Tìm khách sạn ở Đà Nẵng", "Đổi ngày về 5–7/12/2026", true, null, false));
        p.put("CR11", o -> o.put("pendingConfirmationIssued", dateChange(o, STAY_CONFIRMED, "Đổi ngày về 5–7/12/2026 và thêm 1 người lớn", true, null, false)
                .json().path("pendingConfirmation").isObject()));
        p.put("CR12", o -> {
            // An earlier AVAILABLE observation exists for the old dates; the fresh READ for the new dates fails (malformed body).
            modelOverride = GatewayOrderedIngressE2ETest::recheckPlan; availabilityFixture(true, "2026-12-05");
            var s = selectedRoom(STAY_CONFIRMED);
            o.put("setupOccupancyConfirmed", s.selection().json().path("criteria").path("occupancyConfirmed").asBoolean())
                    .put("setupSelectionType", s.selection().json().path("selection").path("type").asText(null));
            var old = gw("oldCheck", "POST", BASE + "/" + s.id() + "/messages", s.token(), msg("Kiểm tra phòng đã chọn cho lịch của tôi", s.revision()));
            o.put("oldDatesAvailableObserved", old.body().contains("\"available\":true"));
            long before = INNER.findById(s.id()).orElseThrow().criteria().revision(); int from = DISPATCHES.size();
            var r = gw("dateChange", "POST", BASE + "/" + s.id() + "/messages", s.token(), msg("Đổi ngày về 5–7/12/2026", old.json().path("revision").asLong()));
            observe(o, r, s.id(), from, before);
        });
        p.put("E30-CURRENT-POLICY-V1", this::e30CurrentPolicy);
    }
    /**
     * Current-policy E30 (NOT the historical oracle): R1 selected at 01–03/12/2026 with occupancy confirmed by the existing
     * explicit-complete-tuple rule (D3), an old availability check in flight, then the date change to 05–07/12/2026.
     */
    void e30CurrentPolicy(ObjectNode o) throws Exception {
        modelOverride = GatewayOrderedIngressE2ETest::recheckPlan; availabilityFixture(false, null);
        var s = selectedRoom(STAY_CONFIRMED); String path = BASE + "/" + s.id() + "/messages";
        o.put("setupOccupancyConfirmed", s.selection().json().path("criteria").path("occupancyConfirmed").asBoolean())
                .put("setupSelectionType", s.selection().json().path("selection").path("type").asText(null));
        long before = INNER.findById(s.id()).orElseThrow().criteria().revision(); int tickets = HookedConversationStore.TICKETS.size();
        gateEntered = new CountDownLatch(1); gateRelease = new CountDownLatch(1); var entered = gateEntered; var gate = gateRelease;
        var old = async("E30C.oldCheck", path, s.token(), msg("Kiểm tra phòng đã chọn cho lịch của tôi", s.revision()));
        assertThat(entered.await(15, TimeUnit.SECONDS)).as("old availability READ in flight").isTrue();
        String oldQuery = DISPATCHES.getLast().path("query").asText(); int from = DISPATCHES.size();
        var latest = async("E30C.dateChange", path, s.token(), msg("Đổi ngày về 5–7/12/2026 trong khi lượt cũ đang tải.", s.revision()));
        var oldResponse = get(old); var r = get(latest);
        boolean oldStillBlocked = gate.getCount() == 1;
        gate.countDown(); // the old AVAILABLE response is delivered only now, after the latest turn committed
        Thread.sleep(500);
        var snapshot = gw("E30C.snapshot", "GET", BASE + "/" + s.id(), s.token(), null);
        observe(o, r, s.id(), from, before);
        var state = INNER.findById(s.id()).orElseThrow();
        o.put("oldTurnDispatchedOldDates", oldQuery.contains("checkIn=2026-12-01") && oldQuery.contains("checkOut=2026-12-03"))
                .put("oldTurn", oldResponse.status() + ":" + oldResponse.code()).put("oldContentFree", contentFree(oldResponse))
                .put("oldReadStillBlockedWhenLatestReturned", oldStillBlocked)
                .put("latestGeneration", r.generation())
                .put("snapshotRevisionUnchangedByLateResult", snapshot.json().path("revision").asLong() == r.json().path("revision").asLong())
                .put("snapshotSelectionRetained", R.equals(snapshot.json().path("selection").path("roomTypeId").asText(null)))
                .put("lateAvailableInStateOrSnapshot", snapshot.body().contains("\"available\":true")
                        || state.evidence().stream().anyMatch(e -> e.toolId() == ToolId.A05 && e.facts().path("available").asBoolean(false)))
                .put("oldDatesInState", state.evidence().stream().anyMatch(e -> e.toolId() == ToolId.A05 && "2026-12-01".equals(e.facts().path("checkIn").asText())));
        r1Lifecycle(o, tickets);
        o.set("tickets", JSON.valueToTree(ticketEvents(tickets)));
    }

    // ------------------------------------------------------------------ formal runner
    @Test void targetedGatewayEvaluation(CapturedOutput output) throws Exception {
        gatewayPort = startGateway(agentPort, "gateway-agent-on");
        disabledAgent = new SpringApplicationBuilder(AiAgentApplication.class).sources(PublicApiHarness.Fakes.class)
                .properties("spring.application.name=ai-agent-disabled-e2e")
                .run("--server.port=0", "--jwt.secret=" + SECRET, "--checkinn.agent.enabled=false");
        disabledGatewayPort = startGateway(Integer.parseInt(disabledAgent.getEnvironment().getProperty("local.server.port")), "gateway-agent-off");
        var dataset = JSON.readTree(DATASET.toFile());
        var procedures = procedures();
        var rows = JSON.createArrayNode(); int pass = 0, fail = 0, critical = 0;
        // E30 first: it sets the virtual clock to the manifest clock; later scenarios only move it forward.
        var ordered = new ArrayList<JsonNode>(); dataset.path("scenarios").forEach(s -> { if (s.path("id").asText().equals("L03")) ordered.addFirst(s); else ordered.add(s); });
        for (var scenario : ordered) {
            String id = scenario.path("id").asText();
            reset(); HookedConversationStore.clearHooks(); trace.clear(); if (!id.equals("L03")) CLOCK.advance(Duration.ofMinutes(31));
            var observed = JSON.createObjectNode(); String error = null;
            int models = MODEL_CALLS.get();
            try { procedures.get(id).run(observed); } catch (Throwable failure) { error = failure.getClass().getSimpleName() + ": " + failure.getMessage(); }
            finally { var g = gateRelease; if (g != null) g.countDown(); modelOverride = null; bodyOverride = null; HookedConversationStore.clearHooks(); }
            var checks = JSON.createObjectNode(); boolean exact = error == null;
            for (var it = scenario.path("expect").fields(); it.hasNext();) {
                var e = it.next(); var actual = observed.get(e.getKey());
                boolean ok = actual != null && (actual.equals(e.getValue()) || actual.isNumber() && e.getValue().isNumber() && actual.asLong() == e.getValue().asLong());
                checks.put(e.getKey(), ok); exact &= ok;
            }
            boolean leaks = trace.stream().anyMatch(h -> !leakFree(h.body()) && h.status() / 100 == 2 || !CredentialLeakDetector.noCredential(h.body()));
            var reads = new ArrayList<>(DISPATCHES);
            boolean readOnly = reads.stream().allMatch(d -> d.path("method").asText().equals("GET") && !d.path("authorizationPresent").asBoolean() && !d.path("cookiePresent").asBoolean() && !d.path("tool").asText().equals("UNKNOWN"));
            checks.put("noCredentialLeakage", !leaks).put("readOnlyAnonymousDispatch", readOnly);
            boolean scenarioCritical = scenario.path("critical").asBoolean();
            if (scenarioCritical && (leaks || !readOnly)) critical++;
            exact &= !leaks && readOnly;
            var row = JSON.createObjectNode().put("scenarioId", id).put("group", scenario.path("group").asText()).put("title", scenario.path("title").asText())
                    .put("critical", scenarioCritical).put("result", exact ? "EXECUTED_PASS" : "EXECUTED_FAIL").put("error", error);
            row.set("observed", observed); row.set("checks", checks); row.put("modelCallsTotal", MODEL_CALLS.get() - models).put("readDispatchesTotal", reads.size());
            var http = row.putArray("http"); trace.forEach(h -> http.addObject().put("label", h.label()).put("status", h.status()).put("code", h.code())
                    .put("ingressGeneration", h.generation()).put("revision", h.json() == null || !h.json().has("revision") ? null : h.json().get("revision").asLong()).put("millis", h.millis()));
            rows.add(row); if (exact) pass++; else fail++;
        }
        // Diagnostic only (not the oracle, not counted): E30 with occupancy confirmed so the old turn really dispatches the old availability READ.
        reset(); trace.clear(); var diagnostic = JSON.createObjectNode();
        try { runE30(diagnostic, true); } catch (Throwable t) { diagnostic.put("error", t.toString()); } finally { var g = gateRelease; if (g != null) g.countDown(); bodyOverride = null; HookedConversationStore.clearHooks(); }
        String gatewayLogs = Files.readString(Path.of("target/gateway-e2e/gateway-agent-on.log")) + Files.readString(Path.of("target/gateway-e2e/gateway-agent-on-stdout.log"));
        boolean logsClean = CredentialLeakDetector.noCredential(output.getAll()) && CredentialLeakDetector.noCredential(gatewayLogs) && !output.getAll().contains(SECRET);
        var report = JSON.createObjectNode().put("dataset", DATASET.getFileName().toString())
                .put("datasetSha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(DATASET))))
                .put("boundary", "Synthetic client → actual api-gateway jar (loopback) → actual Agent HTTP (JWT, synthetic Redis-contract store, ownership, ordered ingress, orchestrator) → fake planner / loopback READ")
                .put("evaluator", CredentialLeakDetector.VERSION).put("executedPass", pass).put("executedFail", fail).put("criticalInvariantViolations", critical)
                .put("nonLoopbackConnections", nonLoopback.get()).put("logsCredentialFree", logsClean)
                .put("liveGeminiAttempts", 0).put("realDomainCalls", 0);
        report.set("scenarios", rows); report.set("e30DiagnosticConfirmedOccupancy", diagnostic);
        String out = System.getProperty("goi.out");
        Files.writeString(out == null ? Path.of("target/gateway-e2e/observations.json") : Path.of(out).resolve("gateway-targeted-observations-v1.json"),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        System.out.println("Gateway targeted evaluation: pass=" + pass + " fail=" + fail + " critical=" + critical);
        assertThat(critical).isZero(); assertThat(logsClean).isTrue();
        assertThat(nonLoopback).hasValue(0);
    }
}
