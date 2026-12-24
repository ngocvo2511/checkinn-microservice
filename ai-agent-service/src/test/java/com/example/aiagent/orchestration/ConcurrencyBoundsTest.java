package com.example.aiagent.orchestration;

import com.example.aiagent.model.ProviderException;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 1: process-wide concurrency bounds. A small concurrent load (8 simultaneous turns / READs) is admitted with the
 * defaults (previously a fixed pool of two rejected the third), while a configured bound still rejects with the existing
 * typed errors (MODEL_UNAVAILABLE, which HYBRID answers with the grammar's question / ADAPTER_BUSY) instead of queueing without limit. Loopback fakes only.
 */
class ConcurrencyBoundsTest {
    static final int LOAD = 8;
    static final ObjectMapper JSON = new ObjectMapper();
    final OrchestrationTest.MutableClock clock = new OrchestrationTest.MutableClock();
    final ExecutorService callers = Executors.newFixedThreadPool(LOAD, Thread.ofPlatform().daemon().factory());
    HttpServer server;
    final AtomicInteger inFlight = new AtomicInteger();
    final CountDownLatch release = new CountDownLatch(1);
    volatile int awaitedConcurrency = LOAD;

    @BeforeEach void start() throws Exception {
        JsonNode fixtures = JSON.readTree(getClass().getResourceAsStream("/tools/synthetic-fixtures.json"));
        byte[] detail = fixtures.path("DETAIL").path("body").toString().getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
        server.createContext("/", exchange -> {
            try {
                // Hold every exchange until the expected number is simultaneously in flight (or the test releases them).
                inFlight.incrementAndGet();
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (inFlight.get() < awaitedConcurrency && release.getCount() > 0 && System.nanoTime() < until) Thread.sleep(5);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, detail.length); exchange.getResponseBody().write(detail);
            } catch (Exception ignored) { /* cancelled exchange */ }
            finally { exchange.close(); }
        });
        server.start();
    }
    @AfterEach void stop() { release.countDown(); callers.shutdownNow(); server.stop(0); }

    ToolRegistry registry(int calls, int connections) {
        return new ToolRegistry(true, URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(1),
                Duration.ofSeconds(5), clock, calls, connections);
    }
    List<ToolResult> concurrentReads(ToolRegistry registry) throws Exception {
        var args = JSON.createObjectNode().put("hotelId", OrchestrationTest.H);
        var futures = new ArrayList<Future<ToolResult>>();
        for (int i = 0; i < LOAD; i++) futures.add(callers.submit(() ->
                registry.execute(ToolId.A02, args, new ToolExecutionContext(1L, 1, Map.of(), Set.of(), Set.of()))));
        return collect(futures);
    }
    static <T> List<T> collect(List<Future<T>> futures) throws Exception {
        var results = new ArrayList<T>(); for (var future : futures) results.add(future.get(20, TimeUnit.SECONDS)); return results;
    }

    @Test void defaultReadBoundAdmitsSmallConcurrentLoad() throws Exception {
        try (var registry = registry(ToolRegistry.DEFAULT_MAX_CONCURRENT_CALLS, ToolRegistry.DEFAULT_MAX_CONCURRENT_CALLS)) {
            var results = concurrentReads(registry);
            assertThat(results).allSatisfy(r -> {
                assertThat(r.error()).isNull();
                assertThat(r.status()).isNotEqualTo(ToolResult.Status.ERROR);
            });
        }
    }

    @Test void configuredReadBoundStillRejectsTypedWhenExceeded() throws Exception {
        awaitedConcurrency = Integer.MAX_VALUE; // the two admitted exchanges wait for the explicit release below
        try (var registry = registry(2, 2)) {
            var args = JSON.createObjectNode().put("hotelId", OrchestrationTest.H);
            var futures = new ArrayList<Future<ToolResult>>();
            for (int i = 0; i < LOAD; i++) futures.add(callers.submit(() ->
                    registry.execute(ToolId.A02, args, new ToolExecutionContext(1L, 1, Map.of(), Set.of(), Set.of()))));
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (futures.stream().filter(Future::isDone).count() < LOAD - 2 && System.nanoTime() < until) Thread.sleep(5);
            release.countDown();
            var results = collect(futures);
            var busy = results.stream().filter(r -> r.error() != null && "ADAPTER_BUSY".equals(r.error().code())).toList();
            assertThat(busy).hasSizeGreaterThanOrEqualTo(LOAD - 2)
                    .allSatisfy(r -> assertThat(r.error().category()).isEqualTo(ToolError.Category.POLICY_DENIED));
            assertThat(results.stream().filter(r -> r.error() == null)).hasSizeLessThanOrEqualTo(2);
        }
    }

    /** Batch 3e: through HYBRID (formerly the offline LLM path). A rejected call ends in the grammar's question, not MODEL_UNAVAILABLE. */
    record Load(int admitted, List<String> categories) {}
    Load concurrentExtractionTurns(int modelBound, CountDownLatch providerGate) throws Exception {
        var entered = new AtomicInteger();
        try (var registry = registry(2, 2);
             var agent = new AgentOrchestrator(OrchestrationTest.limits().withNlu(com.example.aiagent.config.AgentProperties.Nlu.HYBRID), (request, control) -> {
                 entered.incrementAndGet();
                 try { providerGate.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                 throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
             }, registry, new InMemoryConversationStore(clock), clock, new SimpleMeterRegistry(), null, modelBound)) {
            var futures = new ArrayList<Future<String>>();
            for (int i = 0; i < LOAD; i++) {
                String id = "concurrent-" + i;
                futures.add(callers.submit(() -> agent.turnVietnameseWithContext(id, 0, "Tìm giúp mình khách sạn ở Đà Lạt", new AtomicBoolean()).answer().category()));
            }
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            // Release once every admitted provider call is in flight and every rejected turn has returned.
            while (entered.get() + futures.stream().filter(Future::isDone).count() < LOAD && System.nanoTime() < until) Thread.sleep(5);
            providerGate.countDown();
            var categories = collect(futures);
            return new Load(entered.get(), categories);
        }
    }

    @Test void defaultModelBoundAdmitsSmallConcurrentLoad() throws Exception {
        var load = concurrentExtractionTurns(AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS, new CountDownLatch(1));
        assertThat(load.admitted()).isEqualTo(LOAD);
        assertThat(load.categories()).hasSize(LOAD).allSatisfy(c -> assertThat(c).isEqualTo("NLU_CLARIFICATION"));
    }

    @Test void configuredModelBoundStillRejectsTypedWhenExceeded() throws Exception {
        var load = concurrentExtractionTurns(2, new CountDownLatch(1));
        assertThat(load.admitted()).isBetween(1, 2);
        assertThat(load.categories()).hasSize(LOAD).allSatisfy(c -> assertThat(c).isEqualTo("NLU_CLARIFICATION"));
    }

    @Test void boundsAreValidated() {
        assertThatThrownBy(() -> registry(0, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry(65, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry(2, 0)).isInstanceOf(IllegalArgumentException.class);
        try (var registry = registry(2, 2)) {
            assertThatThrownBy(() -> new AgentOrchestrator(OrchestrationTest.limits(), (r, c) -> null, registry,
                    new InMemoryConversationStore(clock), clock, new SimpleMeterRegistry(), null, 0)).isInstanceOf(IllegalArgumentException.class);
        } catch (Exception e) { throw new AssertionError(e); }
    }
}
