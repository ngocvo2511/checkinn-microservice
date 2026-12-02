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
            wires.add(wire); int n = calls.incrementAndGet();
            if (n == 1) return GeminiRuntimeIntegrationTest.envelope("[{\"functionCall\":{\"name\":\"search_hotels\",\"args\":"
                    + OrchestrationTest.searchArgs().replace("Synthetic", "Đà Lạt") + "}}]");
            var root = json(wire); var context = json(root.path("contents").get(root.path("contents").size() - 1).path("parts").get(0).path("text").asText());
            var answer = OrchestrationTest.JSON.createObjectNode(); var ids = answer.putArray("evidenceIds");
            context.path("untrustedEvidence").forEach(e -> ids.add(e.path("evidenceId").asText()));
            var parts = OrchestrationTest.JSON.createArrayNode(); parts.addObject().put("text", answer.toString());
            return GeminiRuntimeIntegrationTest.envelope(parts.toString());
        }, fixture.meters);
        var agent = fixture.agent(provider, properties());
        var result = agent.turnVietnameseWithContext("runtime-sdk", 0,
                "Tìm khách sạn Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng", new AtomicBoolean());
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(result.budget().httpAttempts()).isEqualTo(1); assertThat(fixture.http).hasValue(1);
        assertThat(calls).hasValue(2); assertThat(result.stateRevision()).isEqualTo(1);
        assertThat(json(wires.getFirst()).path("tools").get(0).path("functionDeclarations").get(0).path("parameters").path("required"))
                .contains(OrchestrationTest.JSON.getNodeFactory().textNode("rooms"), OrchestrationTest.JSON.getNodeFactory().textNode("adults"),
                        OrchestrationTest.JSON.getNodeFactory().textNode("children"));
        assertThat(wires).allSatisfy(wire -> {
            assertThat(wire).doesNotContain("Tìm khách sạn", "Authorization", "ownerId");
            var root = json(wire); var contents = root.path("contents");
            var context = json(contents.get(contents.size() - 1).path("parts").get(0).path("text").asText());
            assertThat(context.toString()).doesNotContain("description", "address", "reviewText");
        });
        assertThat(fixture.requests).allSatisfy(request -> assertThat(request.messages()).hasSize(2));
        assertThat(fixture.store.findById("runtime-sdk").orElseThrow().criteria().hasOccupancy()).isTrue();
    }
    @Test void unauthorizedGeminiProposalCannotDispatchOrPublishFacts() {
        provider = GeminiRuntimeIntegrationTest.offline(journal, wire -> GeminiRuntimeIntegrationTest.envelope(
                "[{\"functionCall\":{\"name\":\"delete_booking\",\"args\":{}}}]"), fixture.meters);
        var result = fixture.agent(provider, properties()).turn(fixture.request("runtime-denied", 0,
                PolicyExecutor.Intent.SEARCH, OrchestrationTest.full()));
        assertThat(fixture.http).hasValue(0); assertThat(result.answer().facts()).isEmpty();
        assertThat(result.budget().httpAttempts()).isZero();
    }
}
