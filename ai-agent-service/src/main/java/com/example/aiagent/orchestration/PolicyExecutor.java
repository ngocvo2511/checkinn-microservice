package com.example.aiagent.orchestration;

import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import java.util.*;

/** Sole orchestration dispatch path. No tool rights originate in model or tool-output text. */
public final class PolicyExecutor {
    /** CATALOG (phase 7): the A07/A08 code catalogs read during HYBRID mapping of catalog phrases; no arguments, no identity. */
    public enum Intent { SEARCH, BROWSE, DETAIL, ROOM_DETAIL, ROOMS, AVAILABILITY, REVIEWS, LOCATIONS, CANCELLATION, CATALOG }
    public record Scope(Intent intent, String hotelId, String roomTypeId) { public Scope { Objects.requireNonNull(intent); } }
    public record Outcome(String category, String evidenceId, ToolResult.Status status, ResponseSemantics.ErrorCode error, boolean preferencesIgnored) {
        public Outcome(String category, String evidenceId, ToolResult.Status status, ResponseSemantics.ErrorCode error) { this(category, evidenceId, status, error, false); }
        public Outcome(String category, String evidenceId, ToolResult.Status status) { this(category, evidenceId, status, null); }
    }
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private final ToolRegistry registry;
    private final io.micrometer.tracing.Tracer tracer;
    public PolicyExecutor(ToolRegistry registry) { this(registry, null); }
    public PolicyExecutor(ToolRegistry registry, io.micrometer.tracing.Tracer tracer) { this.registry = registry; this.tracer = tracer; }

    public Set<ToolId> exposed(Scope scope, SearchCriteriaState criteria, EvidenceLedger evidence) {
        var ids = EnumSet.noneOf(ToolId.class);
        switch (scope.intent()) {
            case SEARCH, BROWSE -> {
                if ((criteria.hasDestination() || criteria.hasPreferences()) && (scope.intent() == Intent.BROWSE || criteria.hasDates() && criteria.hasOccupancy())) {
                    boolean needTypes = criteria.confirmed("accommodationTypes") != null && !criteria.confirmed("accommodationTypes").isEmpty();
                    boolean needAmenities = criteria.confirmed("amenityCodes") != null && !criteria.confirmed("amenityCodes").isEmpty();
                    if (needTypes && evidence.codes(ToolId.A07, "types").isEmpty()) ids.add(ToolId.A07);
                    if (needAmenities && evidence.codes(ToolId.A08, "amenities").isEmpty()) ids.add(ToolId.A08);
                    if (ids.isEmpty()) ids.add(ToolId.A01);
                }
            }
            case DETAIL -> { if (scope.hotelId() != null) ids.add(ToolId.A02); }
            case ROOM_DETAIL -> { if (scope.roomTypeId() != null) ids.add(ToolId.A04); }
            case ROOMS -> { if (scope.hotelId() != null) ids.add(ToolId.A03); }
            case AVAILABILITY -> {
                if (scope.roomTypeId() != null && criteria.hasDates() && criteria.hasOccupancy()) {
                    if (evidence.roomHotels().containsKey(scope.roomTypeId())) ids.add(ToolId.A05); else ids.add(ToolId.A04);
                }
            }
            case REVIEWS -> {
                if (scope.hotelId() != null && evidence.current().stream().noneMatch(r -> r.toolId() == ToolId.A01 && r.hotelIds().contains(scope.hotelId()))) ids.add(ToolId.A09);
            }
            case LOCATIONS -> { if (criteria.confirmed("cityName") != null) ids.add(ToolId.A06); }
            case CANCELLATION -> ids.add(ToolId.A10);
            case CATALOG -> { ids.add(ToolId.A07); ids.add(ToolId.A08); }
        }
        return Set.copyOf(ids);
    }
    /** Atomic admission of a complete response before any proposal executes. Sequential dispatch only. */
    public List<Outcome> executeRound(List<ToolExecutionRequest> proposals, Set<ToolId> offered, Scope scope,
                                      SearchCriteriaState criteria, EvidenceLedger evidence, TurnBudget budget, Set<String> executed) {
        if (proposals.isEmpty()) throw new IllegalArgumentException("Empty tool round");
        budget.reserveProposals(proposals.size()); budget.reserveRound();
        var outcomes = new ArrayList<Outcome>();
        for (var proposal : proposals) {
            var outcome = execute(proposal, offered, scope, criteria, evidence, budget, executed);
            boolean textSearchDown = proposal.name().equals(ToolId.A01.toolName()) && criteria.hasPreferences()
                    && outcome.error() == ResponseSemantics.ErrorCode.DEPENDENCY_UNAVAILABLE;
            outcomes.add(textSearchDown ? withoutPreferences(outcome, offered, scope, criteria, evidence, budget, executed) : outcome);
        }
        return List.copyOf(outcomes);
    }
    /** Same round, so a turn that already read the amenity catalogue can still fall back. Needs a destination. */
    private Outcome withoutPreferences(Outcome failed, Set<ToolId> offered, Scope scope, SearchCriteriaState criteria,
                                       EvidenceLedger evidence, TurnBudget budget, Set<String> executed) {
        var outcome = failed;
        if (criteria.hasDestination()) {
            var plain = criteria.withoutPreferences();
            budget.reserveProposals(1);
            outcome = execute(ToolExecutionRequest.builder().id(UUID.randomUUID().toString()).name(ToolId.A01.toolName())
                    .arguments(plain.searchArguments().toString()).build(), offered, scope, plain, evidence, budget, executed);
        }
        return new Outcome(outcome.category(), outcome.evidenceId(), outcome.status(), outcome.error(), true);
    }
    private Outcome execute(ToolExecutionRequest proposal, Set<ToolId> offered, Scope scope, SearchCriteriaState criteria,
                           EvidenceLedger evidence, TurnBudget budget, Set<String> executed) {
        budget.check();
        ToolId id = Arrays.stream(ToolId.values()).filter(t -> t.toolName().equals(proposal.name())).findFirst().orElse(null);
        if (id == null || !"GET".equals(id.method()) || !offered.contains(id) || !exposed(scope, criteria, evidence).contains(id)) return deny(budget, "TOOL_NOT_ALLOWED");
        var context = new ToolExecutionContext(criteria.revision(), criteria.occupancy("rooms"), criteria.occupancy("adults"),
                criteria.occupancy("children"), evidence.roomHotels(), evidence.codes(ToolId.A07, "types"), evidence.codes(ToolId.A08, "amenities"));
        if (tracer != null && tracer.currentSpan() != null) {
            var trace = tracer.currentSpan().context();
            context.traceparent("00-" + trace.traceId() + "-" + trace.spanId() + "-" + (Boolean.TRUE.equals(trace.sampled()) ? "01" : "00"));
        }
        JsonNode args;
        try {
            args = registry.validateProposal(id, proposal.arguments(), context);
            if (!matches(id, args, scope, criteria, evidence)) return deny(budget, "CRITERIA_OR_EVIDENCE_MISMATCH");
        } catch (RuntimeException invalid) { return deny(budget, "INVALID_PROPOSAL"); }
        var normalized = (ObjectNode) args.deepCopy();
        if (id == ToolId.A01) {
            if (!normalized.has("page")) normalized.put("page", 0);
            if (!normalized.has("size")) normalized.put("size", 5);
            if (!normalized.has("sort")) normalized.put("sort", normalized.has("q") ? "RELEVANCE" : "DEFAULT");
        }
        String relationship = id == ToolId.A05 ? evidence.roomHotels().get(scope.roomTypeId()) : "";
        String key = id + ":" + EvidenceLedger.fingerprint(normalized) + ":" + criteria.revision() + ":" + relationship;
        if (!executed.add(key)) return deny(budget, "DUPLICATE");
        budget.checkHttpAdmission(); budget.attach(context);
        var result = registry.execute(id, args, context);
        budget.check();
        if (result.error() != null) evidence.invalidate(id, normalized);
        var record = evidence.add(result, normalized);
        return new Outcome(result.error() == null ? "VERIFIED" : result.error().category().name(), record.map(EvidenceLedger.Record::id).orElse(null), result.status(), result.error() == null ? null : ResponseSemantics.classify(result.error()));
    }
    /** One atomic admission for the requested READ and its hotel binding. The primary answer keeps its own scope. */
    List<Outcome> executeCardRound(List<ToolExecutionRequest> proposals, Set<ToolId> offered, Scope scope,
                                   SearchCriteriaState criteria, EvidenceLedger evidence, TurnBudget budget, Set<String> executed) {
        if (proposals.size() != 1 || scope.hotelId() == null || scope.roomTypeId() != null
                || scope.intent() != Intent.ROOMS && scope.intent() != Intent.REVIEWS || offered.contains(ToolId.A02))
            throw new IllegalArgumentException("Expected a targeted hotel read");
        budget.reserveProposals(2);
        budget.reserveRound();
        var primary = execute(proposals.getFirst(), offered, scope, criteria, evidence, budget, executed);
        var args = JSON.createObjectNode().put("hotelId", scope.hotelId());
        var detail = ToolExecutionRequest.builder().id(UUID.randomUUID().toString()).name(ToolId.A02.toolName()).arguments(args.toString()).build();
        return List.of(primary, execute(detail, Set.of(ToolId.A02), new Scope(Intent.DETAIL, scope.hotelId(), null),
                criteria, evidence, budget, executed));
    }

    /** The fresh reads behind a booking card: the room, its availability for the confirmed stay, then the cancellation policy. */
    List<Outcome> executeBookingRound(String roomTypeId, SearchCriteriaState criteria, EvidenceLedger evidence, TurnBudget budget) {
        budget.reserveProposals(3); budget.reserveRound();
        var executed = new HashSet<String>(); var outcomes = new ArrayList<Outcome>();
        for (var id : List.of(ToolId.A04, ToolId.A05, ToolId.A10)) {
            var scope = new Scope(id == ToolId.A10 ? Intent.CANCELLATION : Intent.AVAILABILITY, null, id == ToolId.A10 ? null : roomTypeId);
            var args = DeterministicReadPlanner.arguments(id, scope, criteria);
            if (args == null) throw new IllegalArgumentException("Expected a room and a confirmed stay");
            var proposal = ToolExecutionRequest.builder().id(UUID.randomUUID().toString()).name(id.toolName()).arguments(args.toString()).build();
            var outcome = execute(proposal, Set.of(id), scope, criteria, evidence, budget, executed);
            outcomes.add(outcome);
            if (outcome.evidenceId() == null) break;
        }
        return List.copyOf(outcomes);
    }

    /** Bounded server-resolved pair, same turn budget and admission path as the planned READ proposals. */
    List<Outcome> refreshComparisonDetails(List<ResultSetReferences.Identity> identities, SearchCriteriaState criteria,
                                           EvidenceLedger evidence, TurnBudget budget, Set<String> executed) {
        if (identities.size() != 2) throw new IllegalArgumentException("Expected two identities");
        budget.reserveProposals(2); budget.reserveRound();
        var outcomes = new ArrayList<Outcome>();
        for (var identity : identities) {
            var args = JSON.createObjectNode().put("hotelId", identity.hotelId());
            var proposal = ToolExecutionRequest.builder().id(UUID.randomUUID().toString()).name(ToolId.A02.toolName()).arguments(args.toString()).build();
            outcomes.add(execute(proposal, Set.of(ToolId.A02), new Scope(Intent.DETAIL, identity.hotelId(), null), criteria, evidence, budget, executed));
        }
        return List.copyOf(outcomes);
    }
    private boolean matches(ToolId id, JsonNode args, Scope scope, SearchCriteriaState criteria, EvidenceLedger evidence) {
        if (id == ToolId.A01) {
            var expected = criteria.searchArguments();
            if (scope.intent() == Intent.BROWSE) {
                // D1: reference-price filters keep their exact inclusive VND semantics; never drop a stay/occupancy.
                if (List.of("checkIn", "checkOut", "rooms", "adults", "children").stream().anyMatch(expected::has)) return false;
            }
            var actual = (ObjectNode) args.deepCopy();
            for (String key : List.of("page", "size", "sort")) actual.remove(key);
            // JSON integer/decimal representations carry the same exact VND value. This is
            // comparison-only canonicalization after strict schema validation, with no rounding.
            for (String key : List.of("minPrice", "maxPrice"))
                if (actual.path(key).isNumber() && expected.path(key).isNumber()
                        && actual.get(key).decimalValue().compareTo(expected.get(key).decimalValue()) == 0)
                    actual.set(key, expected.get(key));
            return actual.equals(expected);
        }
        if (id == ToolId.A02 || id == ToolId.A03) return Objects.equals(scope.hotelId(), args.path("hotelId").asText());
        if (id == ToolId.A04 || id == ToolId.A05) {
            if (!Objects.equals(scope.roomTypeId(), args.path("roomTypeId").asText())) return false;
            if (id == ToolId.A05) return Objects.equals(criteria.confirmed("checkIn"), args.get("checkIn"))
                    && Objects.equals(criteria.confirmed("checkOut"), args.get("checkOut"))
                    && (scope.hotelId() == null || Objects.equals(scope.hotelId(), evidence.roomHotels().get(scope.roomTypeId())));
        }
        if (id == ToolId.A06) return Objects.equals(criteria.confirmed("cityName"), args.get("query"));
        if (id == ToolId.A09) return args.path("hotelIds").size() == 1 && Objects.equals(scope.hotelId(), args.path("hotelIds").get(0).asText());
        return true;
    }
    private Outcome deny(TurnBudget budget, String category) { budget.denied(); return new Outcome(category, null, ToolResult.Status.ERROR); }
}
