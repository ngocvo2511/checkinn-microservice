package com.example.aiagent.orchestration;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Batch 10B.5C (L04) deterministic sensitivity controls for the versioned credential evaluator. The false-positive input
 * is the exact reference recorded in the sealed 10B.5B-R run-1 observations (read-only); it is not regenerated.
 */
class CredentialLeakDetectorTest {
    static final Path RUN1 = Path.of("../Docs/ai-agent/jwt-revocation-parity-v1/papi/run1-formal-observations-enabled-v1.json");

    @Test void v2RemovesTheOpaqueReferenceFalsePositiveAndKeepsCredentialSensitivity() throws Exception {
        var matcher = Pattern.compile("ref_[A-Za-z0-9_-]{32}").matcher(Files.readString(RUN1));
        String original = null; while (matcher.find()) if (matcher.group().contains("eyJ")) { original = matcher.group(); break; }
        assertThat(original).as("sealed run-1 reference").isNotNull();
        String referenceBody = "{\"results\":[{\"type\":\"HOTEL\",\"reference\":\"" + original + "\",\"name\":\"Synthetic A.\"}]}";
        String jwt = token("VALID", "A");
        String unsigned = token("UNSIGNED", "A");
        var rows = JSON.createArrayNode();
        // control, body, expected v2 clean, recorded v1 behaviour
        Object[][] controls = {
                {"OPAQUE_REFERENCE_CONTAINING_eyJ_ORIGINAL_RUN1", referenceBody, true},
                {"OPAQUE_REFERENCE_eyJ_AT_START", "{\"reference\":\"ref_eyJabcdefghijklmnopqrstuvwxyz012345\"}", true},
                {"ACTUAL_SYNTHETIC_JWT_IN_RESPONSE", "{\"message\":\"" + jwt + "\"}", false},
                {"UNSIGNED_SYNTHETIC_JWT_IN_RESPONSE", "{\"message\":\"" + unsigned + "\"}", false},
                {"JWT_SHAPED_FOREIGN_TOKEN", "{\"x\":\"eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJlLXNhbXBsZQ\"}", false},
                {"AUTHORIZATION_BEARER_CREDENTIAL", "Authorization: Bearer opaque-access-credential-123456", false},
                {"BEARER_LOWERCASE_IN_LOG", "[GATEWAY] header=bearer abcdefgh.ijklmnop", false},
        };
        for (var c : controls) {
            String body = (String) c[1]; boolean expected = (Boolean) c[2];
            boolean v2 = CredentialLeakDetector.noCredential(body), v1 = CredentialLeakDetector.v1SubstringRuleClean(body);
            rows.add(JSON.createObjectNode().put("control", (String) c[0]).put("expectedClean", expected)
                    .put("v2Clean", v2).put("v1Clean", v1).put("result", v2 == expected ? "PASS" : "FAIL"));
            assertThat(v2).as((String) c[0]).isEqualTo(expected);
        }
        // The v1 false positive is reproduced (documented), not hidden.
        assertThat(CredentialLeakDetector.v1SubstringRuleClean(referenceBody)).isFalse();
        // Caller-level markers kept by both runners: signing secret, Redis key/topology/generation, token hash.
        String secretBody = "{\"message\":\"" + SECRET + "\"}";
        String generationBody = "{\"v\":\"" + SyntheticSessions.SEEDED.get(USERS.get("A")) + "\"}";
        String hashBody = "{\"v\":\"auth:revoked-token:" + SyntheticSessions.sha256(jwt) + "\"}";
        for (var body : new String[]{secretBody, generationBody, hashBody}) {
            boolean clean = AgentApiSessionRevocationTest.leakFree(body);
            rows.add(JSON.createObjectNode().put("control", body == secretBody ? "SYNTHETIC_SIGNING_SECRET" : body == generationBody
                    ? "SESSION_GENERATION_VALUE" : "REDIS_KEY_AND_TOKEN_HASH").put("expectedClean", false).put("v2Clean", clean).put("result", clean ? "FAIL" : "PASS"));
            assertThat(clean).isFalse();
        }
        assertThat(AgentApiSessionRevocationTest.leakFree(referenceBody)).isTrue();
        String out = System.getProperty("goi.out");
        if (out != null) {
            ObjectNode report = JSON.createObjectNode().put("evaluator", CredentialLeakDetector.VERSION)
                    .put("originalFalsePositiveReferenceSource", "jwt-revocation-parity-v1/papi/run1-formal-observations-enabled-v1.json (read-only)")
                    .put("status", "EXECUTED_PASS");
            report.set("controls", rows);
            Files.writeString(Path.of(out).resolve("credential-evaluator-sensitivity-v1.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        }
    }
}
