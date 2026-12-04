package com.example.aiagent.orchestration;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
class AdditionalReadCoverageTest {
    @Test void remainingReadScopesUseActualAgentPolicyAdaptersAndGrounding() throws Exception {
        var rows = JSON.createArrayNode();
        for (var id : List.of(ToolId.A06, ToolId.A07, ToolId.A08, ToolId.A09, ToolId.A10)) {
            var f = new OrchestrationTest(); f.start();
            try {
                var st = full(); String args = "{}"; PolicyExecutor.Intent intent = PolicyExecutor.Intent.SEARCH;
                switch (id) {
                    case A06 -> { intent = PolicyExecutor.Intent.LOCATIONS; args = "{\"query\":\"Synthetic\"}"; f.body = p -> "[{\"id\":\"" + H + "\",\"name\":\"Synthetic\",\"parentName\":null,\"parentId\":null,\"type\":\"PROVINCE\"}]"; }
                    // Phase 3b: a validated catalog (A07/A08) is followed by the application-planned A01 search in the same turn.
                    case A07 -> { st.putAll(patch("{\"accommodationTypes\":[\"HOTEL\"]}",SearchCriteriaState.Origin.USER_PROVIDED)); f.body = p -> p.contains("offers/page") ? f.fixtures.path("PAGE").path("body").toString() : "[{\"code\":\"HOTEL\",\"label\":\"Hotel\"}]"; }
                    case A08 -> { st.putAll(patch("{\"amenityCodes\":[\"WIFI\"]}",SearchCriteriaState.Origin.USER_PROVIDED)); f.body = p -> p.contains("offers/page") ? f.fixtures.path("PAGE").path("body").toString() : "[{\"code\":\"WIFI\",\"label\":\"Wifi\",\"active\":true,\"revision\":0}]"; }
                    case A09 -> { intent = PolicyExecutor.Intent.REVIEWS; args = "{\"hotelIds\":[\""+H+"\"]}"; f.body = p -> "[{\"hotelId\":\""+H+"\",\"totalReviews\":0,\"averageRating\":null}]"; }
                    case A10 -> { intent = PolicyExecutor.Intent.CANCELLATION; f.body = p -> "{\"version\":\"STANDARD_24H_V1\",\"checkInTime\":\"14:00\",\"timeZone\":\"Asia/Ho_Chi_Minh\",\"freeCancellationHours\":24}"; }
                    default -> throw new AssertionError();
                }
                assertThat(DeterministicReadPlanner.arguments(id, new PolicyExecutor.Scope(intent,H,R), SearchCriteriaState.empty().update(st, f.clock)).toString())
                        .isEqualTo(JSON.readTree(args).toString());
                boolean catalog = id == ToolId.A07 || id == ToolId.A08;
                var result = f.agent().turn(new AgentOrchestrator.Request(id.name(),0,"synthetic internal scoped request",new PolicyExecutor.Scope(intent,H,R),st,new AtomicBoolean()));
                assertThat(result.answer().category()).isEqualTo("GROUNDED"); assertThat(result.budget().httpAttempts()).isEqualTo(catalog ? 2 : 1);
                assertThat(result.budget().modelRequests()).isZero();
                if (catalog) assertThat(result.answer().facts()).extracting(GroundingGate.Fact::toolId).containsExactly(id, ToolId.A01);
                else assertThat(result.answer().facts()).singleElement().satisfies(v -> assertThat(v.toolId()).isEqualTo(id));
                var row=rows.addObject().put("id",id.name()).put("boundary","Internal scoped Request; not Vietnamese route").put("httpAttempts",result.budget().httpAttempts());
                row.set("answer",JSON.valueToTree(result.answer())); row.set("budget",JSON.valueToTree(result.budget()));
            } finally { f.close(); }
        }
        Files.writeString(Path.of("target/additional-read-coverage.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsString(rows));
    }
    @Test void inventoryComesFromActualRegistryDefinitions() throws Exception {
        var f = new OrchestrationTest(); f.start();
        try {
            var out=JSON.createArrayNode();
            for(var d:f.registry.definitions()) {
                var row=out.addObject().put("id",d.id().name()).put("name",d.name()).put("purpose",d.description()).put("method",d.method()).put("path",d.gatewayPathTemplate())
                        .put("timeoutMillis",d.timeout().toMillis()).put("maximumResponseBytes",d.maximumResponseBytes()).put("maximumOutputBytes",d.maximumOutputBytes()).put("errorMapping",d.errorMapping());
                row.set("inputSchema",d.inputSchema()); row.set("outputSchema",d.outputSchema());
            }
            assertThat(out).hasSize(10); Files.writeString(Path.of("target/read-tool-inventory.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsString(out));
        } finally { f.close(); }
    }
}
