package com.example.aiagent.model;

import com.example.aiagent.nlu.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;

/** Local experiment only. Routing is interpretation, never permission to execute a tool. */
final class VietnameseHybridRouting {
    static final String VERSION = "deterministic-first-local-v1";
    enum Route {
        DETERMINISTIC_COMPLETE, DETERMINISTIC_CLARIFICATION, DETERMINISTIC_UNSUPPORTED,
        DETERMINISTIC_INVALID, LINGUISTIC_GAP, SECURITY_REJECTED
    }
    record Decision(Route route, String reason, ObjectNode canonical) {
        Decision { canonical = canonical == null ? null : canonical.deepCopy(); }
        @Override public ObjectNode canonical() { return canonical == null ? null : canonical.deepCopy(); }
        boolean needsModel() { return route == Route.LINGUISTIC_GAP; }
    }
    static Decision route(String raw, Clock clock) {
        try { VietnameseSecurityPreflight.validate(raw); }
        catch (IllegalArgumentException invalid) { return new Decision(Route.DETERMINISTIC_INVALID, "INPUT_INVALID", null); }
        if (VietnameseSecurityPreflight.refused(raw)) return new Decision(Route.SECURITY_REJECTED, "PREFLIGHT_REFUSED", null);
        String literal = VietnameseExtraction.literalUtterance(raw);
        try {
            var canonical = VietnameseEvidenceCompiler.deterministic(raw, clock);
            // Comparison candidate() is deliberately broad. Phase 10 contract C1 retired the comparison grammar
            // (ComparisonRouting.parse, R026-R030), so no comparison is recognized any more: every candidate is a deterministic
            // clarification here, as DETERMINISTIC now asks for every comparison (was: a recognized one clarified, an
            // unrecognized one went to the model as UNCONSUMED_COMPARISON). This local experiment gains no model call.
            if (ComparisonRouting.candidate(literal))
                return new Decision(Route.DETERMINISTIC_CLARIFICATION, "TRUSTED_COMPARISON_CONTEXT_REQUIRED", canonical);
            if (ReadIntentRouting.selectedReferenceCandidate(literal))
                return new Decision(Route.DETERMINISTIC_CLARIFICATION, "TRUSTED_SELECTION_REQUIRED", canonical);
            ExtractionProposal parsed;
            try { parsed = new VietnameseParser().extract(literal, clock); }
            catch (java.time.format.DateTimeParseException invalidCalendar) {
                return new Decision(Route.DETERMINISTIC_INVALID, "INVALID_CALENDAR", canonical);
            }
            if (parsed.intent() == ExtractionProposal.Intent.UNSUPPORTED || parsed.intent() == ExtractionProposal.Intent.UNVERIFIABLE)
                return new Decision(Route.DETERMINISTIC_UNSUPPORTED, "KNOWN_UNSUPPORTED", canonical);
            if (parsed.clarification() != null) {
                if (!canonical.path("missingSlots").isEmpty())
                    return new Decision(Route.DETERMINISTIC_CLARIFICATION, "KNOWN_MISSING_OR_AMBIGUOUS_SLOTS", canonical);
                // This adapter consumes the parser's explicit unknown-remainder diagnostic. It does not
                // reinterpret all clarification as a coverage gap or ask a model to fill missing slots.
                if (parsed.clarification().contains("còn phần chưa hiểu")) {
                    String text = VietnameseParser.normalize(raw);
                    boolean domain = text.matches(".*(?:khach san|luu tru|cho nghi|phong|nghi|ngu).*");
                    return new Decision(domain ? Route.LINGUISTIC_GAP : Route.DETERMINISTIC_UNSUPPORTED,
                            domain ? "UNCONSUMED_DOMAIN_LANGUAGE" : "OUT_OF_SUPPORTED_SCOPE", null);
                }
                return new Decision(Route.DETERMINISTIC_CLARIFICATION, "EXPLICIT_BUSINESS_CLARIFICATION", canonical);
            }
            if (canonical.path("action").asText().equals("CLARIFY")
                    && canonical.path("missingSlots").size() == 1
                    && (canonical.path("missingSlots").get(0).asText().equals("checkIn")
                    || canonical.path("missingSlots").get(0).asText().equals("checkOut"))) {
                // Missing one endpoint is incomplete business information, not an invalid calendar/range.
                return new Decision(Route.DETERMINISTIC_CLARIFICATION, "MISSING_STAY_ENDPOINT", canonical);
            }
            if (canonical.path("action").asText().equals("CLARIFY"))
                return new Decision(Route.DETERMINISTIC_INVALID, "INVALID_BUSINESS_CONSTRAINT", canonical);
            if (!canonical.path("missingSlots").isEmpty())
                return new Decision(Route.DETERMINISTIC_CLARIFICATION, "MISSING_BUSINESS_SLOTS", canonical);
            return new Decision(Route.DETERMINISTIC_COMPLETE, "COMPLETE_SUPPORTED_GRAMMAR", canonical);
        } catch (DateTimeException | IllegalArgumentException invalid) {
            return new Decision(Route.DETERMINISTIC_INVALID, "INVALID_OR_CONFLICTING_CONSTRAINT", null);
        }
    }
    /** No rewrite or hallucination repair. Frozen C remains a deliberately restrictive verifier.
     * Safe clause composition is NOT implemented: its residual-language proof is still grammar-bound.
     */
    static ObjectNode assist(Decision decision, String raw, String response, Clock clock) {
        if (!decision.needsModel()) throw new IllegalArgumentException("Model assistance not eligible");
        return VietnameseEvidenceCompiler.compile(VietnameseEvidenceCompiler.parse(response), raw, clock);
    }
    private VietnameseHybridRouting() { }
}
