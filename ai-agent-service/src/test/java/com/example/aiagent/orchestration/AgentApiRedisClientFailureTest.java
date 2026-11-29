package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.fasterxml.jackson.databind.node.*;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Production Redis adapter + Boot-configured Lettuce client (no fake session store) against test-owned loopback
 * endpoints only: a closed port (connection refused) and a silent TCP listener that never answers (command/handshake
 * timeout). Proves the real client bound and fail-closed 503 mapping. No Redis server is involved: this is NOT Redis
 * protocol/contract evidence. Writes evidence only when -Drev.out is set.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.timeout=500ms", "spring.data.redis.connect-timeout=500ms"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Core.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AgentApiRedisClientFailureTest {
    static final int PORT = freePort();
    static final ObjectNode REPORT = JSON.createObjectNode().put("transport",
            "real Lettuce client via production StringRedisTemplate adapter; loopback test-owned endpoints; no Redis server")
            .put("configuredCommandTimeoutMillis", 500).put("configuredConnectTimeoutMillis", 500);
    static final ArrayNode ROWS = REPORT.putArray("rows");
    static final List<Socket> HELD = new CopyOnWriteArrayList<>();
    static ServerSocket silent;
    @Autowired MockMvc mvc;

    @DynamicPropertySource static void redis(DynamicPropertyRegistry registry) { registry.add("spring.data.redis.port", () -> PORT); }
    static int freePort() { try (var s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { return s.getLocalPort(); } catch (IOException e) { throw new IllegalStateException(e); } }

    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void finish() throws Exception {
        PublicAgentApiAcceptanceTest.restore();
        if (silent != null) silent.close();
        for (var s : HELD) s.close();
        String dir = System.getProperty("rev.out");
        if (dir != null) Files.writeString(Path.of(dir).resolve("redis-client-failure-results-v1.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(REPORT));
    }
    @BeforeEach void isolate() { PublicApiHarness.reset(); }

    private ObjectNode attempt(String subcase, long maxMillis) throws Exception {
        int models = MODEL_CALLS.get(), dispatches = DISPATCHES.size();
        String t = token("VALID", "A");
        long start = System.nanoTime();
        var response = mvc.perform(post("/api/agent/conversations").contentType(MediaType.APPLICATION_JSON).content("{}")
                .header("Authorization", "Bearer " + t)).andReturn().getResponse();
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        var json = JSON.readTree(body);
        boolean leakFree = !body.contains(t) && !body.contains(Integer.toString(PORT)) && !body.contains("127.0.0.1") && !body.contains("edis")
                && !body.contains("Exception") && !body.contains("auth:");
        boolean ok = response.getStatus() == 503 && "DEPENDENCY_UNAVAILABLE".equals(json.path("code").asText()) && elapsed <= maxMillis
                && MODEL_CALLS.get() == models && DISPATCHES.size() == dispatches && leakFree;
        ROWS.addObject().put("control", subcase.startsWith("refused") ? "REV-11" : "REV-12").put("subcase", subcase).put("http", response.getStatus())
                .put("code", json.path("code").asText(null)).put("elapsedMillis", elapsed).put("maxAllowedMillis", maxMillis)
                .put("modelCalls", MODEL_CALLS.get() - models).put("readDispatches", DISPATCHES.size() - dispatches)
                .put("leakFree", leakFree).put("result", ok ? "PASS" : "FAIL");
        assertThat(ok).as(subcase + " status=" + response.getStatus() + " elapsed=" + elapsed).isTrue();
        return ROWS.get(ROWS.size() - 1) instanceof ObjectNode n ? n : null;
    }

    @Test @Order(1) void connectionRefusedFailsClosedFast() throws Exception {
        attempt("refused_first_request", 3_000);
        attempt("refused_repeat_request_no_cached_success", 3_000);
    }

    @Test @Order(2) void silentEndpointTimesOutWithinConfiguredBound() throws Exception {
        silent = new ServerSocket(PORT, 50, InetAddress.getLoopbackAddress());
        var acceptor = Thread.ofPlatform().daemon().start(() -> {
            try { while (!silent.isClosed()) HELD.add(silent.accept()); } catch (IOException closed) { /* test end */ }
        });
        // 500 ms connect/handshake or command timeout, plus generous tolerance for a busy CI host; never unbounded.
        var first = attempt("timeout_silent_endpoint_first", 4_000);
        var second = attempt("timeout_silent_endpoint_repeat", 4_000);
        assertThat(first.path("elapsedMillis").asLong()).isGreaterThanOrEqualTo(400);
        assertThat(second.path("elapsedMillis").asLong()).isGreaterThanOrEqualTo(400);
        assertThat(acceptor.isAlive()).isTrue();
    }
}
