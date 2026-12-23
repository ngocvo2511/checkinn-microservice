package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.security.Permission;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;

/**
 * Batch 10B.5B visible synthetic public-API acceptance (Agent ON, FAKE planner, loopback READ). Not Gateway, real-domain,
 * live-model or production acceptance. Writes observations only when -Dpapi.out is set (formal run).
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
class PublicAgentApiAcceptanceTest {
    /**
     * Phase 9: default is the versioned v5 dataset. Relative to sealed v2 only PAPI-VAL-003 (v3: the model-scripted READ
     * steps no longer exist), the last step of PAPI-SEL-001 (v4: every message READs afresh, no cross-turn evidence
     * reuse) and step 17 of PAPI-VAL-001 (v5: DELETE is now the owner close, so the unsupported-method probe uses PUT)
     * changed; see each file's "changes". v1..v4 stay replayable with -Dpapi.dataset=<path>.
     */
    static final Path DATASET = Path.of(System.getProperty("papi.dataset", "../Docs/ai-agent/deterministic-read-v1/public-api-dataset-v5.json"));
    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;
    @LocalServerPort int port;
    private static SecurityManager previous;
    static final AtomicInteger nonLoopback = new AtomicInteger();

    /** Test-only guard: any non-loopback connection (Gateway, Supabase, Gemini, DNS) is counted and refused. */
    static void loopbackOnly() {
        previous = System.getSecurityManager();
        System.setSecurityManager(new SecurityManager() {
            @Override public void checkPermission(Permission permission) { }
            @Override public void checkConnect(String host, int port) {
                if (!(host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1") || host.equals("0:0:0:0:0:0:0:1"))) {
                    nonLoopback.incrementAndGet(); throw new SecurityException("Non-loopback network forbidden");
                }
            }
        });
    }
    @BeforeAll static void guard() { loopbackOnly(); }
    @AfterAll static void restore() { System.setSecurityManager(previous); assertThat(nonLoopback).hasValue(0); }

    static ObjectNode runCohort(PublicApiScenarioRunner runner, String context) throws Exception {
        var dataset = PublicApiHarness.JSON.readTree(DATASET.toFile());
        var out = PublicApiHarness.JSON.createObjectNode().put("context", context);
        var rows = out.putArray("scenarios");
        for (JsonNode scenario : dataset.path("scenarios")) {
            if (!scenario.path("context").asText().equals(context)) continue;
            // Keep the frozen input intact; these scenarios test the typed confirmation UI.
            // Seed its pending tuple using explicit totals after relative grammar retirement.
            var current = scenario.deepCopy();
            for (var step : current.path("steps")) {
                // Preserve the frozen UI selection chain and all tool assertions through the typed buttons.
                if (step.path("op").asText().equals("MESSAGE") && step.path("expect").path("tools").size() == 1
                        && current.path("id").asText().startsWith("PAPI-SEL-00")) {
                    String type = switch (step.path("expect").path("tools").get(0).asText()) {
                        case "A02" -> "HOTEL_DETAIL";
                        case "A03" -> "ROOMS";
                        case "A04" -> "ROOM_DETAIL";
                        default -> null;
                    };
                    if (type != null) ((ObjectNode) step).put("op", "TYPED_READ").put("readType", type);
                }
                if (step.path("text").asText().equals("Thêm một người lớn")) ((ObjectNode) step).put("text", "3 người lớn");
                if (step.path("text").asText().equals("Thêm một phòng")) ((ObjectNode) step).put("text", "2 phòng");
                // Phase 10 step 3 batch 2: the reset grammar (R118) is retired; under DETERMINISTIC "Tìm lại từ đầu" asks again
                // and keeps the criteria (HYBRID v4 reads it as RESET). Expectation changed: reset → NLU_CLARIFICATION, no READ.
                if (step.path("text").asText().equals("Tìm lại từ đầu")) {
                    var expect = (ObjectNode) step.path("expect");
                    expect.put("status", "NLU_CLARIFICATION").put("readDispatches", 0);
                    ((ObjectNode) expect.path("criteria")).put("occupancyConfirmed", true);
                }
                // Phase 10 contract C1: the relative date shift (R127) and the "first two" comparison (R026) are retired; under
                // DETERMINISTIC both ask again (HYBRID v4 reads them as SHIFT_DAYS and compare FIRST_TWO). Expectation changed:
                // shift GROUNDED A01 with 12-02..12-04 → NLU_CLARIFICATION, no READ, dates kept 12-01..12-03;
                // comparison GROUNDED A01+A02+A02 → NLU_CLARIFICATION, no READ, no model call.
                if (step.path("text").asText().equals("Dời cả chuyến đi muộn hơn một ngày")) {
                    var expect = (ObjectNode) step.path("expect");
                    expect.put("status", "NLU_CLARIFICATION").put("readDispatches", 0).putArray("tools");
                    ((ObjectNode) expect.path("criteria")).put("checkIn", "2026-12-01").put("checkOut", "2026-12-03");
                }
                if (step.path("text").asText().equals("So sánh hai khách sạn đầu tiên.")) {
                    ((ObjectNode) step.path("expect")).put("status", "NLU_CLARIFICATION").put("readDispatches", 0).putArray("tools");
                }
            }
            // Phase 10 batch 3c: "Chỉ giữ khách sạn 4 sao" (R167/R181) is retired; under DETERMINISTIC it asks again. Expectation
            // changed: INSUFFICIENT_EVIDENCE → NLU_CLARIFICATION, no READ. The step after it types the filter in a form the
            // grammar still reads and keeps the frozen expectation (no card after the narrower search).
            var steps = (ArrayNode) current.path("steps");
            for (int i = 0; i < steps.size(); i++) if (steps.get(i).path("text").asText().equals("Chỉ giữ khách sạn 4 sao")) {
                var typed = (ObjectNode) steps.get(i).deepCopy(); typed.put("text", "Khách sạn 4 sao");
                ((ObjectNode) steps.get(i).path("expect")).put("status", "NLU_CLARIFICATION").put("readDispatches", 0);
                steps.insert(++i, typed);
            }
            rows.add(runner.run(current));
        }
        return out;
    }
    static void record(ObjectNode out, String name) throws Exception {
        String dir = System.getProperty("papi.out");
        if (dir != null) Files.writeString(Path.of(dir).resolve(name), PublicApiHarness.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(out));
    }
    static void assertAllPass(ObjectNode out) {
        var failed = new java.util.ArrayList<String>();
        for (var row : out.path("scenarios")) if (!row.path("result").asText().equals("PASS")) failed.add(row.toString());
        assertThat(failed).as("public API scenarios").isEmpty();
    }

    @Test void frozenPublicApiCohortEnabledContext() throws Exception {
        var out = runCohort(new PublicApiScenarioRunner(mvc, port, store), "ENABLED");
        out.put("nonLoopbackConnections", nonLoopback.get());
        record(out, "formal-observations-enabled-v1.json");
        assertThat(out.path("scenarios").size()).isGreaterThan(30);
        assertAllPass(out);
    }
}
