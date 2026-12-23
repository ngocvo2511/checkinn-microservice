package com.example.aiagent.orchestration;

import com.example.aiagent.model.ProviderException;
import java.util.*;

/**
 * Phase 6A: the single place that says whether the user may send the SAME request again with the current revision
 * ({@code retryable}). It is advice for a user-initiated "Thử lại" button only: the backend never retries by itself and no
 * status code depends on it. Every value not listed here is {@code false}; the tests check that every known error code,
 * turn category and error code is listed explicitly, so a new one cannot be forgotten silently.
 */
public final class RetryClassification {
    private RetryClassification() {}

    /** Error envelope codes ({@code AgentApiErrors}). true = busy or temporarily failing; the same request may succeed later. */
    public static final Map<String, Boolean> ERROR_CODES = Map.ofEntries(
            Map.entry("SESSION_BUSY", true), Map.entry("CAPACITY_EXHAUSTED", true),
            Map.entry("UNAVAILABLE", true), Map.entry("DEPENDENCY_UNAVAILABLE", true),
            Map.entry("PLANNER_BUSY", true), Map.entry("PLACES_UNAVAILABLE", true),
            // Disabled is its own user-visible case and is not cured by retrying.
            Map.entry("AGENT_DISABLED", false),
            // The client already has a specific flow for these (reload, reselect, re-confirm, new conversation, sign-in).
            Map.entry("STALE_REVISION", false), Map.entry("REQUEST_SUPERSEDED", false), Map.entry("SELECTION_NOT_ADMITTED", false),
            Map.entry("CONFIRMATION_NOT_ADMITTED", false), Map.entry("CONVERSATION_LIMIT", false), Map.entry("NOT_FOUND", false),
            // Phase 8: write commands off, or the caller's own bearer refused by booking-service: retrying the same request cannot help.
            Map.entry("WRITE_DISABLED", false), Map.entry("UNAUTHENTICATED", false),
            Map.entry("UNAUTHORIZED", false), Map.entry("FORBIDDEN", false),
            // The same request would be rejected again.
            Map.entry("INVALID_REQUEST", false), Map.entry("MALFORMED_JSON", false), Map.entry("UNKNOWN_FIELD", false),
            Map.entry("VALIDATION_ERROR", false), Map.entry("PAYLOAD_TOO_LARGE", false), Map.entry("UNSUPPORTED_MEDIA_TYPE", false),
            Map.entry("METHOD_NOT_ALLOWED", false), Map.entry("NO_CANDIDATES", false),
            // Unknown server fault: not advertised as transient.
            Map.entry("INTERNAL_ERROR", false));

    /**
     * Turn categories ({@code PublicAgentView.Conversation.status}) of a returned turn WITHOUT verified data. true only for
     * transient causes: the READ or model did not answer in time / was unavailable.
     */
    static final Map<String, Boolean> TURN_CATEGORIES = turnCategories();

    /** Per-READ error codes ({@code errors}). Transient = timeout or unavailable dependency. */
    static final Map<ResponseSemantics.ErrorCode, Boolean> TRANSIENT_ERRORS = transientErrors();

    private static Map<String, Boolean> turnCategories() {
        var m = new HashMap<String, Boolean>();
        // (b) data could not be read; (a) the turn or the model timed out / was unavailable.
        m.put("READ_UNAVAILABLE", true); m.put("TURN_TIMEOUT", true); m.put(ItineraryFlow.UNAVAILABLE, true);
        // Answers, clarifications and refusals: retrying the same sentence gives the same result.
        for (String c : List.of(ItineraryFlow.DONE, ItineraryFlow.QUESTION, "GROUNDED", "COMPARISON_PARTIAL", "NEED_DESTINATION", "NEED_DATES", "NEED_OCCUPANCY", "NEED_CONFIRMATION",
                "NLU_CLARIFICATION", "INVALID_CRITERIA", "INVALID_NLU", "SELECTION_REQUIRED", "UNSUPPORTED", "INSUFFICIENT_EVIDENCE",
                "GROUNDING_REJECTED", "UNVERIFIED_CLAIM", "INTERNAL_FAILURE", "INVALID_REQUEST", "DISABLED",
                // Turn budgets (POLICY_STOP): the same request would hit the same bound.
                "MODEL_BUDGET", "PROPOSAL_BUDGET", "ROUND_BUDGET", "HTTP_BUDGET", "POLICY_LOOP_STOP",
                // Store outcomes; on the public API they become HTTP rejections (AgentApiErrors) before a view is built.
                "NOT_FOUND", "EXPIRED", "SUPERSEDED", "REVISION_CONFLICT", "SESSION_BUSY", "SESSION_CAPACITY", "OWNER_CAPACITY",
                "CANCELLED", "STATE_TOO_LARGE", "STATE_NOT_STORABLE")) m.put(c, false);
        for (var category : ProviderException.Category.values()) m.put("MODEL_" + category.name(), switch (category) {
            case TIMEOUT, PROVIDER_TIMEOUT, UNAVAILABLE -> true;
            // Disabled/misconfigured/out of budget or quota/refused/malformed: not cured by an immediate retry.
            case DISABLED, CONFIGURATION, SYNTHETIC_BOUNDARY, BUDGET_EXCEEDED, CANCELLED, MALFORMED_RESPONSE, SAFETY_REFUSAL,
                 QUOTA_EXCEEDED, UNKNOWN_USAGE, UNSUPPORTED_PROTOCOL -> false;
        });
        return Map.copyOf(m);
    }

    private static Map<ResponseSemantics.ErrorCode, Boolean> transientErrors() {
        var m = new EnumMap<ResponseSemantics.ErrorCode, Boolean>(ResponseSemantics.ErrorCode.class);
        for (var code : ResponseSemantics.ErrorCode.values()) m.put(code, switch (code) {
            case TOOL_TIMEOUT, DEPENDENCY_TIMEOUT, DEPENDENCY_UNAVAILABLE, UNAVAILABLE -> true;
            case NOT_PUBLIC_OR_MISSING, APPROVAL_REQUIRED, RESPONSE_TOO_LARGE, INVALID_RESPONSE, POLICY_LOOP_STOP, UNVERIFIED_CLAIM,
                 SELECTION_REQUIRED, STATE_CONFLICT, CANCELLED -> false;
        });
        return Collections.unmodifiableMap(m);
    }

    /** Error envelope flag. Unknown code = false. */
    public static boolean errorCode(String code) { return code != null && Boolean.TRUE.equals(ERROR_CODES.get(code)); }

    /**
     * Returned-turn flag. A clarification is always false. A listed transient category is true unless every reported READ
     * error is permanent (e.g. only NOT_PUBLIC_OR_MISSING). A PARTIAL answer is true when one of its READ errors is transient.
     */
    static boolean turn(String category, String outcome, List<ResponseSemantics.ErrorCode> errors) {
        if (category == null || ResponseSemantics.Status.CLARIFICATION.name().equals(outcome)) return false;
        boolean transientError = errors.stream().anyMatch(e -> Boolean.TRUE.equals(TRANSIENT_ERRORS.get(e)));
        if (Boolean.TRUE.equals(TURN_CATEGORIES.get(category))) return errors.isEmpty() || transientError;
        return ResponseSemantics.Status.PARTIAL.name().equals(outcome) && transientError;
    }
}
