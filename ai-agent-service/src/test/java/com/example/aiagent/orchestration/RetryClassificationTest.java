package com.example.aiagent.orchestration;

import com.example.aiagent.model.ProviderException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.*;
import org.junit.jupiter.api.Test;
import static com.example.aiagent.orchestration.ResponseSemantics.ErrorCode.*;
import static org.assertj.core.api.Assertions.*;

/** Phase 6A: the fixed retryable table. Every known code/category must be classified explicitly; unknown = false. */
class RetryClassificationTest {
    static final Path MAIN = Path.of("src/main/java/com/example/aiagent");

    @Test void errorCodeTableHasTheAgreedValues() {
        var retryable = RetryClassification.ERROR_CODES.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).collect(Collectors.toSet());
        assertThat(retryable).containsExactlyInAnyOrder("SESSION_BUSY", "CAPACITY_EXHAUSTED", "UNAVAILABLE", "DEPENDENCY_UNAVAILABLE",
                "PLANNER_BUSY", "PLACES_UNAVAILABLE");
        for (String code : List.of("AGENT_DISABLED", "UNAUTHORIZED", "FORBIDDEN", "NOT_FOUND", "CONVERSATION_LIMIT", "STALE_REVISION",
                "SELECTION_NOT_ADMITTED", "CONFIRMATION_NOT_ADMITTED", "REQUEST_SUPERSEDED", "VALIDATION_ERROR", "INTERNAL_ERROR", "NO_CANDIDATES"))
            assertThat(RetryClassification.errorCode(code)).as(code).isFalse();
    }

    @Test void unknownValuesDefaultToNotRetryable() {
        assertThat(RetryClassification.errorCode("SOME_NEW_CODE")).isFalse();
        assertThat(RetryClassification.errorCode(null)).isFalse();
        assertThat(RetryClassification.turn("SOME_NEW_CATEGORY", "UNAVAILABLE", List.of(UNAVAILABLE))).isFalse();
        assertThat(RetryClassification.turn(null, "UNAVAILABLE", List.of())).isFalse();
    }

    @Test void everyPublicRejectionReasonIsClassified() {
        for (var reason : PublicAgentApplication.Reason.values())
            assertThat(RetryClassification.ERROR_CODES).as("Reason " + reason).containsKey(reason.name());
    }

    @Test void everyProviderCategoryAndReadErrorIsClassified() {
        for (var category : ProviderException.Category.values())
            assertThat(RetryClassification.TURN_CATEGORIES).as("MODEL_" + category).containsKey("MODEL_" + category.name());
        assertThat(RetryClassification.TRANSIENT_ERRORS.keySet()).containsExactlyInAnyOrder(ResponseSemantics.ErrorCode.values());
        var transientErrors = RetryClassification.TRANSIENT_ERRORS.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
        assertThat(transientErrors).containsExactlyInAnyOrder(TOOL_TIMEOUT, DEPENDENCY_TIMEOUT, DEPENDENCY_UNAVAILABLE, UNAVAILABLE);
        var retryableCategories = RetryClassification.TURN_CATEGORIES.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
        assertThat(retryableCategories).containsExactlyInAnyOrder("READ_UNAVAILABLE", "TURN_TIMEOUT", "MODEL_TIMEOUT", "MODEL_PROVIDER_TIMEOUT", "MODEL_UNAVAILABLE", ItineraryFlow.UNAVAILABLE);
    }

    /**
     * Forgetting guard: every category literal the turn code can produce ({@code safe("X")}, {@code Answer("X", ...)},
     * {@code Stop("X")}) must be in the table. A new literal without a classification fails here. The computed
     * {@code "MODEL_" + category} family is covered by the ProviderException enum test above.
     */
    @Test void everyCategoryLiteralInTheTurnCodeIsClassified() throws Exception {
        var pattern = Pattern.compile("(?:safe|Answer|Stop)\\(\"([A-Z][A-Z_]+)\"(?!\\s*\\+)");
        var found = new TreeSet<String>();
        try (var files = Files.walk(MAIN.resolve("orchestration"))) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                var matcher = pattern.matcher(Files.readString(file));
                while (matcher.find()) found.add(matcher.group(1));
            }
        }
        assertThat(found).as("literals found").contains("READ_UNAVAILABLE", "NLU_CLARIFICATION", "TURN_TIMEOUT", "SESSION_BUSY");
        assertThat(RetryClassification.TURN_CATEGORIES.keySet()).containsAll(found);
    }

    /** Every code the error envelope can carry is classified: fixed messages and directly written codes. */
    @Test void everyEnvelopeCodeInTheApiIsClassified() throws Exception {
        var pattern = Pattern.compile("(?:entry|write\\([^;]*?|respond\\([^;]*?|Invalid)\\(?\"([A-Z][A-Z_]+)\"");
        var found = new TreeSet<String>();
        try (var files = Files.walk(MAIN.resolve("api"))) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                var matcher = pattern.matcher(Files.readString(file));
                while (matcher.find()) found.add(matcher.group(1));
            }
        }
        assertThat(found).contains("UNAUTHORIZED", "PAYLOAD_TOO_LARGE", "DEPENDENCY_UNAVAILABLE", "VALIDATION_ERROR", "INTERNAL_ERROR");
        assertThat(RetryClassification.ERROR_CODES.keySet()).containsAll(found);
    }

    @Test void returnedTurnFlag() {
        // (b) data could not be read: transient READ error.
        assertThat(RetryClassification.turn("READ_UNAVAILABLE", "UNAVAILABLE", List.of(DEPENDENCY_UNAVAILABLE))).isTrue();
        assertThat(RetryClassification.turn("READ_UNAVAILABLE", "UNAVAILABLE", List.of(TOOL_TIMEOUT))).isTrue();
        // Location lookup failure path: READ_UNAVAILABLE with the generic UNAVAILABLE code.
        assertThat(RetryClassification.turn("READ_UNAVAILABLE", "UNAVAILABLE", List.of(UNAVAILABLE))).isTrue();
        // Permanent READ errors: retrying the same sentence reads the same thing.
        assertThat(RetryClassification.turn("READ_UNAVAILABLE", "UNAVAILABLE", List.of(NOT_PUBLIC_OR_MISSING))).isFalse();
        assertThat(RetryClassification.turn("READ_UNAVAILABLE", "UNAVAILABLE", List.of(INVALID_RESPONSE))).isFalse();
        // (b) PARTIAL answer with a transient error; without one it is not advertised.
        assertThat(RetryClassification.turn("GROUNDED", "PARTIAL", List.of(TOOL_TIMEOUT))).isTrue();
        assertThat(RetryClassification.turn("COMPARISON_PARTIAL", "PARTIAL", List.of())).isFalse();
        assertThat(RetryClassification.turn("GROUNDED", "PARTIAL", List.of(NOT_PUBLIC_OR_MISSING))).isFalse();
        // (a) model / turn timeouts.
        assertThat(RetryClassification.turn("MODEL_TIMEOUT", "UNAVAILABLE", List.of(UNAVAILABLE))).isTrue();
        assertThat(RetryClassification.turn("MODEL_UNAVAILABLE", "UNAVAILABLE", List.of(UNAVAILABLE))).isTrue();
        assertThat(RetryClassification.turn("TURN_TIMEOUT", "UNAVAILABLE", List.of(UNAVAILABLE))).isTrue();
        assertThat(RetryClassification.turn("MODEL_QUOTA_EXCEEDED", "UNAVAILABLE", List.of(UNAVAILABLE))).isFalse();
        assertThat(RetryClassification.turn("MODEL_BUDGET", "POLICY_STOP", List.of(POLICY_LOOP_STOP))).isFalse();
        // (c) clarifications: never retryable (the backend already asks a specific question).
        for (String c : List.of("NEED_DESTINATION", "NEED_DATES", "NEED_OCCUPANCY", "NLU_CLARIFICATION", "INVALID_CRITERIA", "SELECTION_REQUIRED"))
            assertThat(RetryClassification.turn(c, "CLARIFICATION", List.of())).as(c).isFalse();
        // Answers and empty results.
        assertThat(RetryClassification.turn("GROUNDED", "ANSWER", List.of())).isFalse();
        assertThat(RetryClassification.turn("GROUNDED", "EMPTY", List.of())).isFalse();
        assertThat(RetryClassification.turn("GROUNDING_REJECTED", "UNAVAILABLE", List.of(UNVERIFIED_CLAIM))).isFalse();
        assertThat(RetryClassification.turn("INSUFFICIENT_EVIDENCE", "UNAVAILABLE", List.of(UNAVAILABLE))).isFalse();
    }

    /** The flag follows the real ResponseSemantics mapping for safe answers (no hand-built semantics). */
    @Test void flagMatchesTheSemanticsOfSafeAnswers() {
        var gate = new GroundingGate();
        for (String category : RetryClassification.TURN_CATEGORIES.keySet()) {
            var semantics = ResponseSemantics.from(gate.safe(category), List.of());
            boolean expected = RetryClassification.TURN_CATEGORIES.get(category);
            assertThat(RetryClassification.turn(category, semantics.status().name(), semantics.errors())).as(category).isEqualTo(expected);
        }
    }
}
