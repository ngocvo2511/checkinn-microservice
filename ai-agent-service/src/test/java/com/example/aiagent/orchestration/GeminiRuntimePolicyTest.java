package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/** Real SDK + production NLU/policy/grounding/commit, synthetic model and loopback domain only. */
class GeminiRuntimePolicyTest {
    final OrchestrationTest fixture = new OrchestrationTest();
    Path directory, journal;
    LlmProviderAdapter provider;
    @BeforeEach void setup() throws Exception {
        fixture.start(); Files.createDirectories(Path.of(".local"));
        directory = Files.createTempDirectory(Path.of(".local"), "runtime-policy-"); journal = directory.resolve("campaign.journal");
    }
    @AfterEach void cleanup() throws Exception {
        fixture.close(); if (provider instanceof AutoCloseable closeable) closeable.close();
        if (Files.exists(journal)) Files.delete(journal); Files.delete(directory);
    }
    static AgentProperties properties() {
        return new AgentProperties(true, AgentProperties.Provider.GEMINI, "gemini-3.5-flash-lite", "GEMINI_API_KEY",
                Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(30), 6, 6, 3, 2, 0, false);
    }
    static JsonNode json(String text) {
        try { return OrchestrationTest.JSON.readTree(text); } catch (Exception failure) { throw new AssertionError(failure); }
    }
    @Test void vietnameseRuntimeRetainsDeterministicCriteriaAndGroundsActualReadWithoutExportingUserText() {
        AtomicInteger calls = new AtomicInteger(); List<String> wires = new ArrayList<>();
        provider = GeminiRuntimeIntegrationTest.offline(journal, wire -> {
            wires.add(wire); calls.incrementAndGet(); throw new AssertionError("Phase 3b: READ path must not call the model");
        }, fixture.meters);
        var agent = fixture.agent(provider, properties());
        var result = agent.turnVietnameseWithContext("runtime-sdk", 0,
                "Tìm khách sạn Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng", new AtomicBoolean());
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(result.budget().httpAttempts()).isEqualTo(1); assertThat(fixture.http).hasValue(1);
        assertThat(result.stateRevision()).isEqualTo(1);
        // Deterministic criteria drive the READ; nothing (user text, identity, evidence) is exported to the provider.
        assertThat(calls).hasValue(0); assertThat(wires).isEmpty(); assertThat(fixture.requests).isEmpty();
        assertThat(result.budget().modelRequests()).isZero();
        assertThat(result.answer().facts()).extracting(GroundingGate.Fact::toolId).containsExactly(com.example.aiagent.tools.ToolId.A01);
        assertThat(fixture.store.findById("runtime-sdk").orElseThrow().criteria().hasOccupancy()).isTrue();
    }
    @Test void unauthorizedGeminiProposalCannotDispatchOrPublishFacts() {
        // Phase 3b: the provider is never asked for READ proposals, so its delete_booking proposal cannot even be made;
        // the only dispatch is the application-planned A01 (direct WRITE-denial invariants: DeterministicReadInvariantsTest).
        AtomicInteger calls = new AtomicInteger();
        provider = GeminiRuntimeIntegrationTest.offline(journal, wire -> { calls.incrementAndGet(); return GeminiRuntimeIntegrationTest.envelope(
                "[{\"functionCall\":{\"name\":\"delete_booking\",\"args\":{}}}]"); }, fixture.meters);
        var result = fixture.agent(provider, properties()).turn(fixture.request("runtime-denied", 0,
                PolicyExecutor.Intent.SEARCH, OrchestrationTest.full()));
        assertThat(calls).hasValue(0); assertThat(fixture.http).hasValue(1);
        assertThat(result.answer().facts()).extracting(GroundingGate.Fact::toolId).containsOnly(com.example.aiagent.tools.ToolId.A01);
        assertThat(result.budget().httpAttempts()).isEqualTo(1); assertThat(result.budget().policyDenials()).isZero();
    }
}
