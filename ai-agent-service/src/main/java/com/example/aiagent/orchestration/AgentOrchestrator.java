package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.*;
import com.example.aiagent.nlu.CatalogChoice;
import com.example.aiagent.nlu.ComparisonRouting;
import com.example.aiagent.nlu.ExtractionProposal;
import com.example.aiagent.nlu.ExtractionValidator;
import com.example.aiagent.nlu.HybridExtraction;
import com.example.aiagent.nlu.PiiRedactor;
import com.example.aiagent.nlu.PriceExpressions;
import com.example.aiagent.nlu.PriceQuestion;
import com.example.aiagent.nlu.RelativeDateResolver;
import com.example.aiagent.nlu.ReadIntentRouting;
import com.example.aiagent.nlu.VietnameseContextResolver;
import com.example.aiagent.nlu.VietnameseExtraction;
import com.example.aiagent.nlu.VietnameseParser;
import com.example.aiagent.nlu.VietnameseSecurityPreflight;
import com.example.aiagent.tools.ToolId;
import com.example.aiagent.tools.ToolRegistry;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Internal-only application loop. No controllers, framework callbacks or fallback; one retry, only for HTTP 503 from the model. */
public final class AgentOrchestrator implements AutoCloseable {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AgentOrchestrator.class);
    /** Wait before the single retry of a model call that got HTTP 503. */
    static final Duration RETRY_WAIT = Duration.ofMillis(500);
    private enum NluMode { NONE, DETERMINISTIC, CONTEXT, UI_RESULT_HOTEL, UI_READ }
    /** Server-verified result-set reference (ordinal + expected identity), re-checked under the owned lease. */
    private record ResultSelection(int ordinal, String hotelId) {}
    /** Phase 7 typed READ: the closed type and the reference candidate the boundary admitted (null = current selection). */
    private record UiRead(ReadType type, PublicAgentView.Candidate candidate) {}
    public record Request(String conversationId, long expectedRevision, String message, PolicyExecutor.Scope scope,
                          Map<String, SearchCriteriaState.Slot> criteriaPatch, AtomicBoolean cancelled) {
        public Request { criteriaPatch = Collections.unmodifiableMap(new HashMap<>(criteriaPatch)); Objects.requireNonNull(scope); Objects.requireNonNull(cancelled); }
        @Override public String toString() { return "InternalTurnRequest[revision=" + expectedRevision + "]"; }
    }
    public record Result(String requestId, long stateRevision, GroundingGate.Answer answer, TurnBudget.Snapshot budget, int evidenceCount, ResponseSemantics semantics,
                         List<ReadType> suggestedReads, List<KnowledgeAnswers.Source> sources) {
        public Result { suggestedReads = List.copyOf(suggestedReads); sources = List.copyOf(sources); }
        public Result(String requestId, long stateRevision, GroundingGate.Answer answer, TurnBudget.Snapshot budget, int evidenceCount, ResponseSemantics semantics,
                      List<ReadType> suggestedReads) {
            this(requestId, stateRevision, answer, budget, evidenceCount, semantics, suggestedReads, List.of());
        }
        public Result(String requestId, long stateRevision, GroundingGate.Answer answer, TurnBudget.Snapshot budget, int evidenceCount, ResponseSemantics semantics) {
            this(requestId, stateRevision, answer, budget, evidenceCount, semantics, List.of());
        }
        public Result(String requestId, long stateRevision, GroundingGate.Answer answer, TurnBudget.Snapshot budget, int evidenceCount) {
            this(requestId, stateRevision, answer, budget, evidenceCount, ResponseSemantics.from(answer, List.of()));
        }
    }
    private final AgentProperties properties;
    private final LlmProviderAdapter provider;
    private final ConversationStore store;
    private final PolicyExecutor policy;
    private final GroundingGate grounding = new GroundingGate();
    private final DeterministicReadPlanner planner = new DeterministicReadPlanner();
    private final Clock clock;
    private final MeterRegistry meters;
    private final io.micrometer.tracing.Tracer tracer;
    /** Default process-wide bound on in-flight provider calls (previously a fixed pool of two). */
    public static final int DEFAULT_MAX_CONCURRENT_MODEL_CALLS = 16;
    private static final int MAX_CONCURRENT_MODEL_CALLS_LIMIT = 64;
    // Immutable, stateless NLU components shared by every turn (previously constructed two to three times per turn).
    private static final VietnameseParser PARSER = VietnameseParser.reviewedDefaults();
    private static final VietnameseContextResolver RESOLVER = new VietnameseContextResolver();
    private static final List<String> STAY_AND_GROUP = List.of("checkIn", "checkOut", "rooms", "adults", "children");
    /** Bounded hand-off: no queue; a call beyond the configured bound is rejected and surfaces as typed MODEL_UNAVAILABLE. */
    private final ThreadPoolExecutor models;
    /** Phase 7: HYBRID uses extraction contract v3 (question types, catalog phrases); false keeps contract v2 exactly. */
    private final boolean hybridV3;
    /** Phase 10 step 2: HYBRID uses extraction contract v4 (computed relative changes, partial apply, masked history); default off. */
    private final boolean hybridV4;
    /** Wishes without an exact filter order the search instead of being refused; needs contract v4. */
    private final boolean preferenceSearch;
    /** Null while the itinerary function is switched off: no message is then routed to it. */
    private final ItineraryFlow itinerary;
    private final java.util.function.Supplier<com.example.aiagent.nlu.CatalogCities> cities;
    /** Null while answers from content are switched off; needs contract v4. */
    private final KnowledgeAnswers knowledge;
    /** Set only by the service wiring: callers with a retry of their own (the live evaluation) must not get a second one. */
    private final boolean retryUnavailable;
    public AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                             ConversationStore store, Clock clock, MeterRegistry meters) {
        this(properties, provider, registry, store, clock, meters, null);
    }
    public AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                             ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer) {
        this(properties, provider, registry, store, clock, meters, tracer, DEFAULT_MAX_CONCURRENT_MODEL_CALLS);
    }
    public AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                             ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer,
                             int maxConcurrentModelCalls) {
        this(properties, provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, false);
    }
    public AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                             ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer,
                             int maxConcurrentModelCalls, boolean hybridV3) {
        this(properties, provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, hybridV3, false);
    }
    public AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                             ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer,
                             int maxConcurrentModelCalls, boolean hybridV3, boolean hybridV4) {
        this(properties, provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, hybridV3, hybridV4, null);
    }
    AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                      ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer,
                      int maxConcurrentModelCalls, boolean hybridV3, boolean hybridV4, ItineraryFlow itinerary) {
        this(properties, provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, hybridV3, hybridV4, itinerary, false);
    }
    AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                      ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer,
                      int maxConcurrentModelCalls, boolean hybridV3, boolean hybridV4, ItineraryFlow itinerary, boolean retryUnavailable) {
        this(properties, provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, hybridV3, hybridV4, itinerary, retryUnavailable,
                false, () -> com.example.aiagent.nlu.CatalogCities.NONE);
    }
    AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                      ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer,
                      int maxConcurrentModelCalls, boolean hybridV3, boolean hybridV4, ItineraryFlow itinerary, boolean retryUnavailable,
                      boolean preferenceSearch, java.util.function.Supplier<com.example.aiagent.nlu.CatalogCities> cities) {
        this(properties, provider, registry, store, clock, meters, tracer, maxConcurrentModelCalls, hybridV3, hybridV4, itinerary, retryUnavailable,
                preferenceSearch, cities, null);
    }
    AgentOrchestrator(AgentProperties properties, LlmProviderAdapter provider, ToolRegistry registry,
                      ConversationStore store, Clock clock, MeterRegistry meters, io.micrometer.tracing.Tracer tracer,
                      int maxConcurrentModelCalls, boolean hybridV3, boolean hybridV4, ItineraryFlow itinerary, boolean retryUnavailable,
                      boolean preferenceSearch, java.util.function.Supplier<com.example.aiagent.nlu.CatalogCities> cities,
                      com.example.aiagent.knowledge.KnowledgeSource passages) {
        this.cities = Objects.requireNonNull(cities);
        this.knowledge = passages != null && hybridV4 && properties.nlu() == AgentProperties.Nlu.HYBRID ? new KnowledgeAnswers(passages, meters) : null;
        this.itinerary = itinerary; this.retryUnavailable = retryUnavailable; this.preferenceSearch = preferenceSearch && hybridV4;
        if (!properties.isWithinApprovedLimits()) throw new IllegalArgumentException("Invalid limits");
        this.hybridV3 = hybridV3 || hybridV4; this.hybridV4 = hybridV4;
        if (maxConcurrentModelCalls < 1 || maxConcurrentModelCalls > MAX_CONCURRENT_MODEL_CALLS_LIMIT)
            throw new IllegalArgumentException("Invalid model concurrency");
        this.models = new ThreadPoolExecutor(0, maxConcurrentModelCalls, 30, TimeUnit.SECONDS, new SynchronousQueue<>(),
                Thread.ofPlatform().daemon().name("agent-model-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
        this.properties = properties; this.provider = provider; this.store = store; this.policy = new PolicyExecutor(registry, tracer); this.clock = clock; this.meters = meters; this.tracer = tracer;
    }
    public Result turn(Request request) {
        return tracedTurn(request, NluMode.NONE);
    }
    /** Internal Java-only deterministic NLU. No public ingress or live extraction provider. */
    public Result turnVietnamese(String conversationId, long expectedRevision, String message, AtomicBoolean cancelled) {
        return tracedTurn(new Request(conversationId, expectedRevision, message,
                new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), Map.of(), cancelled), NluMode.DETERMINISTIC);
    }
    /** Internal deterministic context candidate; shares the existing lease, budget, policy and commit path. */
    public Result turnVietnameseWithContext(String conversationId, long expectedRevision, String message, AtomicBoolean cancelled) {
        return tracedTurn(new Request(conversationId, expectedRevision, message,
                new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), Map.of(), cancelled), NluMode.CONTEXT);
    }
    /** Owner-checked public entry: the same context-aware path; ownership is enforced at lease admission. */
    public Result turnOwnedVietnameseWithContext(String owner, String conversationId, long expectedRevision, String message, AtomicBoolean cancelled) {
        return tracedTurn(new Request(conversationId, expectedRevision, message,
                new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), Map.of(), cancelled), NluMode.CONTEXT,
                Objects.requireNonNull(owner), null, null);
    }
    /**
     * Batch 10B.5C ordered public message entry: identical context-aware path, but the lease comes from authenticated
     * ordered ingress and the turn's cancellation flag is the ingress supersession flag.
     */
    public Result turnOwnedMessage(String owner, String conversationId, long expectedRevision, String message, MessageIngress ingress) {
        Objects.requireNonNull(ingress);
        // Phase 9C: the history line of a typed turn is the sentence itself, masked here at the entry point so no later
        // step (state, store, log) can see the unmasked form. The NLU/model input is still the original message.
        String typed = PiiRedactor.redact(message);
        return tracedTurn(new Request(conversationId, expectedRevision, message,
                new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), Map.of(), ingress.cancellation()), NluMode.CONTEXT,
                Objects.requireNonNull(owner), null, ingress, null, typed);
    }
    /** Owner-checked UI selection of a rendered result card; reuses the context ordinal DETAIL path (fresh A02 evidence). */
    public Result selectResultHotelOwned(String owner, String conversationId, long expectedRevision, int ordinal, String hotelId, AtomicBoolean cancelled) {
        return tracedTurn(new Request(conversationId, expectedRevision, "Chọn khách sạn từ kết quả",
                new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), Map.of(), cancelled), NluMode.UI_RESULT_HOTEL,
                Objects.requireNonNull(owner), new ResultSelection(ordinal, Objects.requireNonNull(hotelId)), null);
    }
    /**
     * Phase 7 owner-checked typed READ ({@code POST .../reads}): no NLU or model. Ordered ingress, lease, budget, policy,
     * grounding and commit are those of a chat message; the target comes from the admitted candidate or the selection.
     */
    public Result readOwned(String owner, String conversationId, long expectedRevision, ReadType type, PublicAgentView.Candidate candidate, MessageIngress ingress) {
        Objects.requireNonNull(type); Objects.requireNonNull(ingress);
        return tracedTurn(new Request(conversationId, expectedRevision, "Yêu cầu READ từ giao diện",
                new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), Map.of(), ingress.cancellation()), NluMode.UI_READ,
                Objects.requireNonNull(owner), null, ingress, new UiRead(type, candidate));
    }
    /** Internal-only trusted application event. Caller must already own the local session; no public ingress exists. */
    public long selectTarget(String conversationId, long expectedRevision, String evidenceId, SelectedTarget.Type type, int ordinal) {
        return selectTarget(null, conversationId, expectedRevision, evidenceId, type, ordinal);
    }
    /** Owner-checked selection of current server-held evidence; no model call or tool dispatch. */
    public long selectTargetOwned(String owner, String conversationId, long expectedRevision, String evidenceId, SelectedTarget.Type type, int ordinal) {
        return selectTarget(Objects.requireNonNull(owner), conversationId, expectedRevision, evidenceId, type, ordinal);
    }
    private ConversationStore.Lease lease(String owner, String conversationId, long expectedRevision) {
        return owner == null ? store.begin(conversationId, expectedRevision) : store.beginOwned(conversationId, owner, expectedRevision);
    }
    private long selectTarget(String owner, String conversationId, long expectedRevision, String evidenceId, SelectedTarget.Type type, int ordinal) {
        try (var lease = lease(owner, conversationId, expectedRevision)) {
            var state = lease.state();
            var selected = SelectedTarget.bind(state, evidenceId, type, ordinal, clock);
            lease.commit(new ConversationState(state.conversationId(), state.revision() + 1, state.totalMessages(),
                    state.recentMessages(), state.criteria(), state.evidence(), state.lastActivity(), state.expiresAt(), selected,
                    state.resultSet(), state.confirmationEvents(), state.lastConfirmationAt(), null, state.personal(), state.itinerary()));
            return state.revision() + 1;
        }
    }
    /** INTERNAL_ONLY. Only the future verified application adapter may mint the capability event. */
    long confirmCriteria(TrustedCriteriaConfirmation event) { return confirmCriteria(null, event); }
    /** INTERNAL_ONLY owner-checked variant for the authenticated application adapter. */
    long confirmCriteriaOwned(String owner, TrustedCriteriaConfirmation event) { return confirmCriteria(Objects.requireNonNull(owner), event); }
    private long confirmCriteria(String owner, TrustedCriteriaConfirmation event) {
        Objects.requireNonNull(event);
        if (!properties.enabled() || (owner == null ? store.findById(event.conversationId()) : store.findOwned(event.conversationId(), owner)).isEmpty())
            throw new IllegalArgumentException("Confirmation not admitted");
        try (var lease = lease(owner, event.conversationId(), event.revision())) {
            var state = lease.state();
            var criteria = state.criteria().update(event.validatedPatch(state, clock.instant()), clock);
            var receipts = new ArrayList<>(state.confirmationEvents()); receipts.add(event.eventId());
            boolean unchanged = criteria.revision() == state.criteria().revision();
            lease.commit(new ConversationState(state.conversationId(), state.revision() + 1, state.totalMessages(), state.recentMessages(),
                    criteria, state.evidence(), state.lastActivity(), state.expiresAt(), unchanged ? state.selection() : null,
                    unchanged ? state.resultSet() : null, receipts, event.occurredAt(), null, state.personal(), state.itinerary()));
            return state.revision() + 1;
        }
    }
    private Result tracedTurn(Request request, NluMode mode) { return tracedTurn(request, mode, null, null, null); }
    private Result tracedTurn(Request request, NluMode mode, String owner, ResultSelection uiSelection, MessageIngress ingress) {
        return tracedTurn(request, mode, owner, uiSelection, ingress, null);
    }
    private Result tracedTurn(Request request, NluMode mode, String owner, ResultSelection uiSelection, MessageIngress ingress, UiRead uiRead) {
        return tracedTurn(request, mode, owner, uiSelection, ingress, uiRead, null);
    }
    /** {@code typed}: the masked sentence of a typed public message (Phase 9C), or null for button/UI and internal turns. */
    private Result tracedTurn(Request request, NluMode mode, String owner, ResultSelection uiSelection, MessageIngress ingress, UiRead uiRead, String typed) {
        if (tracer == null) return runTurn(request, mode, owner, uiSelection, ingress, uiRead, typed);
        var span = tracer.nextSpan().name("agent.turn").start();
        try (var scope = tracer.withSpan(span)) { return runTurn(request, mode, owner, uiSelection, ingress, uiRead, typed); }
        finally { span.end(); }
    }
    /** NLU/selection outcome of one turn: the effective READ request plus the deterministic routing flags. */
    private record TurnPlan(Request request, GroundingGate.Answer clarification, ComparisonRouting.Reference comparison,
                            boolean automaticBrowse, boolean contextReset, boolean selectContextHotel,
                            SelectedTarget retainedSelection, boolean recheck, boolean declinedAction,
                            List<ReadType> suggestedReads, SelectedTarget boundSelection, List<EvidenceLedger.Record> catalog, String partialNote,
                            KnowledgeAnswers.Lookup lookup) {
        TurnPlan(Request request, GroundingGate.Answer clarification, ComparisonRouting.Reference comparison,
                 boolean automaticBrowse, boolean contextReset, boolean selectContextHotel,
                 SelectedTarget retainedSelection, boolean recheck, boolean declinedAction,
                 List<ReadType> suggestedReads, SelectedTarget boundSelection, List<EvidenceLedger.Record> catalog) {
            this(request, clarification, comparison, automaticBrowse, contextReset, selectContextHotel, retainedSelection, recheck, declinedAction,
                    suggestedReads, boundSelection, catalog, null, null);
        }
        TurnPlan(Request request, GroundingGate.Answer clarification, ComparisonRouting.Reference comparison, boolean automaticBrowse,
                 boolean contextReset, boolean selectContextHotel, SelectedTarget retainedSelection, boolean recheck) {
            this(request, clarification, comparison, automaticBrowse, contextReset, selectContextHotel, retainedSelection, recheck, false);
        }
        TurnPlan(Request request, GroundingGate.Answer clarification, ComparisonRouting.Reference comparison, boolean automaticBrowse,
                 boolean contextReset, boolean selectContextHotel, SelectedTarget retainedSelection, boolean recheck, boolean declinedAction) {
            this(request, clarification, comparison, automaticBrowse, contextReset, selectContextHotel, retainedSelection, recheck, declinedAction,
                    List.of(), null, List.of());
        }
        TurnPlan with(Request next, GroundingGate.Answer nextClarification) {
            return new TurnPlan(next, nextClarification, comparison, automaticBrowse, contextReset, selectContextHotel, retainedSelection, recheck,
                    declinedAction, suggestedReads, boundSelection, catalog, partialNote, lookup);
        }
        TurnPlan about(KnowledgeAnswers.Lookup next) {
            return new TurnPlan(request, clarification, comparison, automaticBrowse, contextReset, selectContextHotel, retainedSelection, recheck,
                    declinedAction, suggestedReads, boundSelection, catalog, partialNote, next);
        }
        /** The turn of a wish that content answered: nothing is applied or read, as for a wish about a hotel selected just now. */
        TurnPlan answeredFirst() {
            return new TurnPlan(new Request(request.conversationId(), request.expectedRevision(), request.message(),
                    new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), Map.of(), request.cancelled()),
                    new GroundingGate.Answer("NLU_CLARIFICATION", "", List.of()), null, false, false, false, null, false).about(lookup);
        }
        TurnPlan suggesting(List<ReadType> reads) {
            return new TurnPlan(request, clarification, comparison, automaticBrowse, contextReset, selectContextHotel, retainedSelection, recheck,
                    declinedAction, reads, boundSelection, catalog, partialNote, lookup);
        }
    }
    /** Typed criteria for the turn and the (possibly re-scoped) plan. */
    private record CriteriaStep(SearchCriteriaState criteria, TurnPlan plan) {}
    /** Result of the READ/answer phase; evidence is committed only when {@code completed}. */
    private record ReadOutcome(GroundingGate.Answer answer, boolean completed, EvidenceLedger evidence,
                               List<PolicyExecutor.Outcome> observations, List<ConversationState.Message> history) {}
    /** Early, non-committing answer at the previous state revision (invalid NLU/criteria, refused extraction). */
    private static final class EarlyAnswer extends RuntimeException {
        private final GroundingGate.Answer answer;
        EarlyAnswer(GroundingGate.Answer answer) { super(null, null, false, false); this.answer = answer; }
    }
    private Result runTurn(Request request, NluMode mode, String owner, ResultSelection uiSelection, MessageIngress ingress, UiRead uiRead, String typed) {
        boolean context = mode == NluMode.CONTEXT || mode == NluMode.UI_RESULT_HOTEL || mode == NluMode.UI_READ;
        var budget = new TurnBudget(properties, request.cancelled()); String requestId = budget.requestId();
        KnowledgeAnswers.Reply reply = null; boolean unpublished = false;
        var stated = new ArrayList<String>(); // wishes the model read in this message; whatever happens next, the answer names each one
        if (!properties.enabled()) return result(requestId, request.expectedRevision(), grounding.safe("DISABLED"), budget, 0);
        if (request.message() == null || request.message().isBlank() || request.message().getBytes(StandardCharsets.UTF_8).length > 4096)
            return result(requestId, request.expectedRevision(), grounding.safe("INVALID_REQUEST"), budget, 0);
        try (var lease = ingress == null ? lease(owner, request.conversationId(), request.expectedRevision())
                : store.beginOwnedMessage(request.conversationId(), owner, request.expectedRevision(), ingress)) {
            var previous = lease.state();
            if (mode == NluMode.CONTEXT) request = withPriceAnswer(request, previous);
            if (itinerary != null && mode == NluMode.CONTEXT && itinerary.handles(request.message(), previous))
                return itineraryTurn(request, previous, lease, budget, requestId, typed);
            CriteriaStep step;
            try {
                var plan = resolveNlu(request, mode, previous, uiSelection, uiRead, budget, stated);
                if (knowledge != null && plan.lookup() != null && plan.lookup().topic() == KnowledgeAnswers.Topic.WISH_FIRST) {
                    // Before the criteria change: an answer leaves them, the list and the selection as they are; anything else searches as usual.
                    plan = plan.about(plan.lookup().named(BookingLinks.hotelName(previous.evidence(), previous.resultSet(), plan.lookup().hotelId())));
                    reply = knowledge.reply(plan.lookup(), request.message(), null, budget, (call, limit) -> passageModel(call, limit, budget));
                    if (reply != null && reply.fromContent()) plan = plan.answeredFirst();
                    else { unpublished = reply != null; reply = null; }
                }
                step = applyCriteria(plan, mode, previous);
            } catch (EarlyAnswer early) { return result(requestId, previous.revision(), withStatedWishes(early.answer, stated, previous.criteria()), budget, 0); }
            var plan = step.plan(); var criteria = step.criteria();
            var read = withPartialNote(withDeclinedAction(withDroppedPrice(withApproximatePrice(withPreferenceNote(withUnfilteredPrice(executeReads(plan, criteria, previous, requestId, budget), mode, plan, criteria, previous), plan, criteria), request.message(), plan.request().criteriaPatch(), criteria), previous.criteria(), criteria), plan.declinedAction()), plan.partialNote());
            if (knowledge != null && plan.lookup() != null && plan.lookup().topic() != KnowledgeAnswers.Topic.WISH_FIRST && read.completed())
                reply = knowledge.reply(plan.lookup().named(BookingLinks.hotelName(read.evidence().snapshot(), previous.resultSet(), plan.lookup().hotelId())), request.message(), read.answer(), budget, (call, limit) -> passageModel(call, limit, budget));
            if (reply != null) read = new ReadOutcome(new GroundingGate.Answer(read.answer().category(), reply.message(), read.answer().facts()),
                    read.completed(), read.evidence(), read.observations(), read.history());
            boolean fromContent = reply != null && reply.fromContent();
            if (!fromContent) read = new ReadOutcome(withStatedWishes(read.answer(), stated, criteria), read.completed(), read.evidence(), read.observations(), read.history());
            if (unpublished) read = new ReadOutcome(withUnpublishedWish(read.answer(), plan.lookup()), read.completed(), read.evidence(), read.observations(), read.history());
            var next = buildNextState(previous, plan, criteria, read, context, typed, knowledge != null && plan.lookup() != null && plan.lookup().topic() == KnowledgeAnswers.Topic.REFUSED, fromContent || unpublished);
            if (context) {
                // Last cancellation/deadline observation after the complete next state is built; the store re-checks
                // cancellation inside its commit monitor, so a cancellation visible at admission never commits.
                budget.check(); if (!clock.instant().isBefore(previous.expiresAt())) throw new TurnBudget.Stop("REVISION_CONFLICT");
                lease.commit(next, plan.request().cancelled()::get);
            } else lease.commit(next);
            return result(requestId, next.revision(), read.answer(), budget, read.completed() ? read.evidence().current().size() : 0, read.observations(), plan.suggestedReads(),
                    reply == null ? List.of() : reply.sources());
        } catch (TurnBudget.Stop denied) {
            // Local execution ended without a commit; an already dispatched READ/model exchange may still finish remotely.
            if (ingress != null && denied.category().equals("CANCELLED")) ingress.event("CANCELLATION_OBSERVED_NO_COMMIT");
            return result(requestId, request.expectedRevision(), withStatedWishes(grounding.safe(denied.category()), stated, SearchCriteriaState.empty()), budget, 0);
        }
        catch (ProviderException failure) { return result(requestId, request.expectedRevision(), grounding.safe("MODEL_" + failure.category().name()), budget, 0); }
        catch (IllegalArgumentException invalid) { return result(requestId, request.expectedRevision(), withStatedWishes(grounding.safe("INVALID_REQUEST"), stated, SearchCriteriaState.empty()), budget, 0); }
    }
    /**
     * A wish read in this message is never lost without a word: one the answer does not name yet is said to be noted when the
     * criteria hold it, and not used otherwise.
     */
    private static GroundingGate.Answer withStatedWishes(GroundingGate.Answer answer, List<String> stated, SearchCriteriaState criteria) {
        if (stated.isEmpty() || answer == null) return answer;
        var held = criteria.preferences().stream().map(w -> w.toLowerCase(Locale.ROOT)).toList();
        String message = answer.message().toLowerCase(Locale.ROOT);
        var noted = new LinkedHashSet<String>(); var unused = new LinkedHashSet<String>();
        for (String wish : stated) {
            String text = SearchCriteriaState.preferences(null, List.of(wish)).value().get(0).textValue(); // the form the criteria hold
            if (!message.contains(quoted(List.of(text)).toLowerCase(Locale.ROOT))) (held.contains(text.toLowerCase(Locale.ROOT)) ? noted : unused).add(text);
        }
        return new GroundingGate.Answer(answer.category(), (noted.isEmpty() ? "" : "Mình đã ghi nhận mong muốn " + quoted(List.copyOf(noted)) + ". ") + answer.message()
                + (unused.isEmpty() ? "" : " Mình chưa dùng mong muốn " + quoted(List.copyOf(unused)) + "; bạn nhắc lại trong câu sau nhé."), answer.facts());
    }
    /**
     * Says before the new list that the hotel selected until now does not publish what was asked. Every name in it was read by code,
     * and the words of the model are not used.
     */
    private static GroundingGate.Answer withUnpublishedWish(GroundingGate.Answer answer, KnowledgeAnswers.Lookup lookup) {
        String name = lookup.hotelName();
        String lead = "Mình chưa thấy thông tin " + (lookup.facility() == null ? "này" : lookup.facility()) + " của "
                + (name == null ? "khách sạn đang chọn" : ACCOMMODATION_WORDS.matcher(VietnameseParser.normalize(name)).lookingAt() ? name : "khách sạn " + name);
        var hotels = new ArrayList<String>();
        for (var fact : answer.facts()) if (fact.toolId() == ToolId.A01) fact.values().path("items").forEach(item -> hotels.add(item.path("hotelId").asText()));
        return new GroundingGate.Answer(answer.category(), lead + (hotels.isEmpty() ? ". " : hotels.contains(lookup.hotelId()) ? ", đây là những nơi phù hợp. "
                : ", đây là những nơi khác phù hợp. ") + answer.message(), answer.facts());
    }
    /** One attempt within {@code limit}: a second one would spend the time kept for the answer that is already there. */
    private ChatResponse passageModel(ChatRequest request, Duration limit, TurnBudget budget) {
        var timeout = budget.modelTimeout();
        var answer = attempt(request, budget, 1, limit.compareTo(timeout) < 0 ? limit : timeout);
        log(answer, budget, "ANSWERED", null);
        return answer.response();
    }
    /** An itinerary turn replaces the hotel NLU and READs of this message; criteria, evidence and selection stay as they are. */
    private Result itineraryTurn(Request request, ConversationState previous, ConversationStore.Lease lease, TurnBudget budget, String requestId, String typed) {
        var outcome = itinerary.handle(request.message(), previous, budget, call -> { budget.reserveModel(); var answer = generate(call, budget); log(answer, budget, "ANSWERED", null); return answer.response(); });
        var history = new ArrayList<>(previous.recentMessages());
        history.add(new ConversationState.Message(true, typed != null ? typed : "Yêu cầu lịch trình"));
        history.add(new ConversationState.Message(false, outcome.message())); trim(history);
        var next = new ConversationState(previous.conversationId(), previous.revision() + 1, previous.totalMessages() + 2, history, previous.criteria(),
                previous.evidence(), clock.instant(), previous.expiresAt(), previous.selection(), previous.resultSet(), previous.confirmationEvents(),
                previous.lastConfirmationAt(), null, previous.personal(), outcome.state());
        budget.check(); if (!clock.instant().isBefore(previous.expiresAt())) throw new TurnBudget.Stop("REVISION_CONFLICT");
        lease.commit(next, request.cancelled()::get);
        return result(requestId, next.revision(), new GroundingGate.Answer(outcome.category(), outcome.message(), List.of()), budget, 0);
    }
    /** Mode-specific NLU (UI selection, context resolver or deterministic extraction). No READ, no commit. */
    private TurnPlan resolveNlu(Request request, NluMode mode, ConversationState previous, ResultSelection uiSelection, UiRead uiRead, TurnBudget budget, List<String> stated) {
        var plan = new TurnPlan(request, null, null, false, false, false, null, false);
        return switch (mode) {
            case NONE -> plan;
            case UI_RESULT_HOTEL -> uiSelection(plan, previous, uiSelection, budget);
            case UI_READ -> uiRead(plan, previous, uiRead, budget);
            case CONTEXT -> contextNlu(plan, previous, budget, stated);
            case DETERMINISTIC -> utteranceNlu(plan, budget);
        };
    }
    private TurnPlan uiSelection(TurnPlan plan, ConversationState previous, ResultSelection uiSelection, TurnBudget budget) {
        var request = plan.request();
        // No NLU: the verified reference supplies the ordinal; the identity must still match under this lease.
        budget.check();
        PolicyExecutor.Scope target = null;
        if (previous.resultSet() != null) {
            var identity = previous.resultSet().resolveOne(previous, clock, uiSelection.ordinal());
            if (identity.isPresent() && identity.get().hotelId().equals(uiSelection.hotelId()))
                target = new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, identity.get().hotelId(), null);
        }
        GroundingGate.Answer clarification = null;
        if (target == null) clarification = new GroundingGate.Answer("SELECTION_REQUIRED", "Bạn cần chọn khách sạn hoặc phòng từ kết quả còn hiệu lực.", List.of());
        var next = new Request(request.conversationId(), request.expectedRevision(), "Yêu cầu READ tiếng Việt",
                target == null ? new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null) : target, Map.of(), request.cancelled());
        return new TurnPlan(next, clarification, null, false, false, target != null, null, false);
    }
    static final String SELECTION_REQUIRED_MESSAGE = "Bạn cần chọn khách sạn hoặc phòng từ kết quả còn hiệu lực.";
    /** Phase 7: typed READ plan. No NLU; the target is re-verified under this lease (identity, revision, TTL). */
    private TurnPlan uiRead(TurnPlan plan, ConversationState previous, UiRead read, TurnBudget budget) {
        budget.check();
        var request = plan.request();
        var target = readTarget(previous, read.type(), read.candidate());
        SelectedTarget bound = null;
        if (target != null && read.candidate() != null && !read.candidate().resultSet()) {
            // An admitted room/hotel evidence reference also becomes the selection (same binding as /selections).
            try { bound = SelectedTarget.bind(previous, read.candidate().evidenceId(), read.candidate().type(), read.candidate().ordinal(), clock); }
            catch (IllegalArgumentException stale) { target = null; }
        }
        var clarification = target == null ? new GroundingGate.Answer("SELECTION_REQUIRED", SELECTION_REQUIRED_MESSAGE, List.of()) : null;
        var next = new Request(request.conversationId(), request.expectedRevision(), "Yêu cầu READ từ giao diện",
                target == null ? new PolicyExecutor.Scope(read.type().intent(), null, null) : target, Map.of(), request.cancelled());
        boolean selectHotel = target != null && read.type() == ReadType.HOTEL_DETAIL && read.candidate() != null && read.candidate().resultSet();
        return new TurnPlan(next, clarification, null, false, false, selectHotel, null, false, false, List.of(), bound, List.of());
    }
    /** The scope for a typed READ type, or null when no current trusted target fits it (never guessed). */
    private PolicyExecutor.Scope readTarget(ConversationState previous, ReadType type, PublicAgentView.Candidate candidate) {
        var intent = type.intent();
        if (!type.needsTarget()) return new PolicyExecutor.Scope(intent, null, null);
        if (candidate == null) return previous.selection() == null ? null : previous.selection().scope(previous, intent, clock).orElse(null);
        if (candidate.resultSet()) {
            if (type.needsRoom() || previous.resultSet() == null) return null; // a search card names a hotel, not a room type
            var identity = previous.resultSet().resolveOne(previous, clock, candidate.ordinal());
            return identity.isPresent() && identity.get().hotelId().equals(candidate.hotelId())
                    ? new PolicyExecutor.Scope(intent, identity.get().hotelId(), null) : null;
        }
        try {
            return SelectedTarget.bind(previous, candidate.evidenceId(), candidate.type(), candidate.ordinal(), clock).scope(previous, intent, clock).orElse(null);
        } catch (IllegalArgumentException stale) { return null; }
    }
    private TurnPlan contextNlu(TurnPlan plan, ConversationState previous, TurnBudget budget, List<String> stated) {
        var request = plan.request();
        GroundingGate.Answer nluClarification = null;
        SelectedTarget retainedSelection = null; // 10B.5C-R: identity kept across a stay-date-only change
        boolean recheck = false, declinedAction = false, preflightRefused = false, modelTarget = false;
        String partialNote = null; boolean refusedSentence = false, modelQuestion = false, modelAvailability = false; KnowledgeAnswers.Topic topic = null; var said = new Said();
        List<EvidenceLedger.Record> catalog = List.of(); Map<String, String> catalogLabels = Map.of();
        budget.check();
        try {
            VietnameseSecurityPreflight.validate(request.message());
            ExtractionProposal safety;
            try { safety = PARSER.extract(request.message(), clock); }
            catch (IllegalArgumentException | DateTimeException dates) {
                // The parser's WRITE/unverifiable checks run before its date parsing, so a throw there means none
                // matched; a stay-change utterance's dates belong to the bounded resolver grammar (clarification).
                if (!VietnameseContextResolver.stayChangeCandidate(request.message())) throw dates;
                safety = new ExtractionProposal(ExtractionProposal.Intent.REFINE, Map.of(), null);
            }
            // Phase 7 (item 1): the preflight is one combined pattern and reports no match category, so every preflight
            // refusal offers the general cancellation policy as a typed READ (never dispatched in the refused turn).
            // Phase 8: it also offers MY_BOOKINGS, from which a booking can be cancelled by button only (never from text).
            preflightRefused = refusedSentence = VietnameseSecurityPreflight.refused(request.message());
            if (preflightRefused
                    || safety.intent() == ExtractionProposal.Intent.UNSUPPORTED
                    || safety.intent() == ExtractionProposal.Intent.UNVERIFIABLE) {
                nluClarification = new GroundingGate.Answer(safety.intent() == ExtractionProposal.Intent.UNVERIFIABLE
                        ? "UNVERIFIED_CLAIM" : "UNSUPPORTED", safety.clarification() == null
                        ? "Mình chỉ hỗ trợ READ; bạn thực hiện thao tác phù hợp qua website." : safety.clarification(), List.of());
            }
            var resolved = cities.get().resolve(RESOLVER, request.message(), previous, clock)
                    .orElseGet(() -> RESOLVER.resolve(request.message(), previous, clock));
            budget.check();
            if (properties.nlu() == AgentProperties.Nlu.HYBRID && nluClarification == null) {
                // Phase 4 routing: the safety filter above already ran; a complete regex reading is used as is (0 model
                // calls); only a sentence the grammar could not interpret goes to the v2 extraction + code validator.
                if (hybridCandidate(resolved, request.message(), hybridV4)) {
                    var hybrid = hybrid(request.message(), previous, resolved, budget, stated, said);
                    resolved = hybrid.resolution();
                    declinedAction = hybrid.declinedAction();
                    catalog = hybrid.catalog(); catalogLabels = hybrid.labels();
                    if (hybrid.answer() != null) nluClarification = hybrid.answer();
                    partialNote = hybrid.partialNote();
                    modelTarget = hybrid.modelTarget();
                    topic = hybrid.topic();
                    modelQuestion = hybrid.answer() == null && STAY_QUESTIONS.contains(resolved.selectedIntent());
                    modelAvailability = hybrid.answer() == null && resolved.selectedIntent() == PolicyExecutor.Intent.AVAILABILITY;
                    if (hybrid.bookingReads()) preflightRefused = true; // v4-r3: same MY_BOOKINGS / CANCELLATION_POLICY offer
                } else meters.counter("agent.nlu.hybrid", "outcome", "FAST_PATH").increment();
                // Fast path or model alike: a follow-up edit never silently drops a held proposal, and the answer
                // asks for exactly what a partial proposal still lacks (review fix 05/12/2026).
                resolved = carryProposals(previous.criteria(), resolved);
                var proposal = proposalAnswer(previous.criteria(), resolved, catalogLabels);
                if (proposal != null) nluClarification = nluClarification == null ? proposal
                        : new GroundingGate.Answer(proposal.category(), proposal.message() + " " + nluClarification.message(), List.of()); // and the price question
            }
            String question = nluClarification == null ? resolved.clarification() : nluClarification.category().equals("NLU_CLARIFICATION") ? nluClarification.message() : null;
            if (question != null && resolved.patch().isEmpty() && !resolved.reset() && resolved.comparison() == null && resolved.selectedIntent() == null
                    && resolved.hotelOrdinal() == null && !declinedAction && partialNote == null) {
                // Only the price is unclear to the grammar: what else the sentence states is kept.
                var rest = PriceQuestion.rest(request.message(), sentence -> grammar(sentence, previous));
                if (!rest.isEmpty()) {
                    resolved = carryProposals(previous.criteria(), new VietnameseContextResolver.Resolution(rest, false, false, null, null, null, null));
                    nluClarification = priceQuestion(request.message());
                } else if (priceAsked(previous) != null && PriceQuestion.notRead(question))
                    nluClarification = new GroundingGate.Answer("NLU_CLARIFICATION", PriceQuestion.REMINDER
                            + (properties.nlu() == AgentProperties.Nlu.HYBRID ? ", hoặc nhắn \"bỏ giá\" để tìm không giới hạn giá." : "."), List.of());
            }
            boolean automaticBrowse = resolved.automaticBrowse(); var comparison = resolved.comparison(); boolean contextReset = resolved.reset();
            // C2: only a single card QUESTION can reach this path. SELECTED never has an ordinal.
            boolean selectContextHotel = resolved.hotelOrdinal() != null && comparison == null && !contextReset
                    && resolved.patch().isEmpty() && nluClarification == null && !declinedAction && partialNote == null
                    && !heldFilters(previous.criteria(), resolved.patch())
                    && (!modelTarget || Set.of(PolicyExecutor.Intent.DETAIL, PolicyExecutor.Intent.ROOMS,
                            PolicyExecutor.Intent.REVIEWS).contains(resolved.selectedIntent()));
            var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null);
            if (resolved.clarification() != null && nluClarification == null) nluClarification = new GroundingGate.Answer("NLU_CLARIFICATION", resolved.clarification(), List.of());
            if (resolved.selectedIntent() == PolicyExecutor.Intent.CANCELLATION) {
                // Phase 7 (v3 question type): the general policy needs no target; the preflight already ran above.
                if (nluClarification == null) scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.CANCELLATION, null, null);
            } else if (resolved.selectedIntent() != null) {
                PolicyExecutor.Scope target = null;
                if (resolved.hotelOrdinal() != null && previous.resultSet() != null) {
                    var identity = previous.resultSet().resolveOne(previous, clock, resolved.hotelOrdinal());
                    if (identity.isPresent()) target = new PolicyExecutor.Scope(resolved.selectedIntent(), identity.get().hotelId(), null);
                } else if (resolved.hotelOrdinal() == null && previous.selection() != null)
                    target = previous.selection().scope(previous, resolved.selectedIntent(), clock).orElse(null);
                var kept = contentTarget(previous);
                if (target == null && modelQuestion && resolved.hotelOrdinal() == null && kept != null)
                    topic = resolved.selectedIntent() == PolicyExecutor.Intent.ROOM_DETAIL && kept.roomTypeId() == null ? KnowledgeAnswers.Topic.ROOM_OPEN
                            : KnowledgeAnswers.Topic.STAY_LATER;
                else if (target == null && modelAvailability && resolved.hotelOrdinal() == null && kept != null) topic = KnowledgeAnswers.Topic.FREE_ROOMS;
                if (target == null) nluClarification = new GroundingGate.Answer("SELECTION_REQUIRED", "Bạn cần chọn khách sạn hoặc phòng từ kết quả còn hiệu lực.", List.of());
                else scope = target;
            }
            // Stay-date-only change: keep the trusted identity (re-checked, TTL unchanged), drop every date-bound
            // price/availability observation via the new criteria revision, and re-check a selected room with a
            // fresh READ through the existing AVAILABILITY policy (A04 then A05; D3 occupancy still required).
            boolean stayOnly = resolved.selectedIntent() == null && resolved.comparison() == null && !resolved.reset()
                    && resolved.clarification() == null && !resolved.patch().isEmpty()
                    && Set.of("checkIn", "checkOut").containsAll(resolved.patch().keySet());
            boolean selectionKept = false;
            if (stayOnly && previous.selection() != null) {
                var stayCriteria = previous.criteria().update(resolved.patch(), clock);
                if (stayCriteria.revision() == previous.criteria().revision())
                    selectionKept = previous.selection().scope(previous, PolicyExecutor.Intent.DETAIL, clock).isPresent();
                else retainedSelection = previous.selection().retainForStayChange(previous, stayCriteria, clock).orElse(null);
                if (retainedSelection != null && retainedSelection.roomTypeId() != null && nluClarification == null) {
                    scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.AVAILABILITY, retainedSelection.hotelId(), retainedSelection.roomTypeId());
                    recheck = true;
                }
            }
            if (resolved.retainSelection() && retainedSelection == null && !selectionKept && nluClarification == null)
                nluClarification = new GroundingGate.Answer("SELECTION_REQUIRED",
                        "Lựa chọn trước không còn hiệu lực để giữ lại; bạn chọn lại khách sạn hoặc phòng từ kết quả còn hiệu lực.", List.of());
            // Phase 7: a held catalog-filter proposal is never silently dropped from a search; it is confirmed (or replaced) first.
            if (nluClarification == null && !contextReset && (scope.intent() == PolicyExecutor.Intent.SEARCH || scope.intent() == PolicyExecutor.Intent.BROWSE)
                    && heldFilters(previous.criteria(), resolved.patch()))
                nluClarification = new GroundingGate.Answer("NEED_CONFIRMATION", HELD_FILTERS_MESSAGE, List.of());
            var next = new Request(request.conversationId(), request.expectedRevision(), "Yêu cầu READ tiếng Việt", scope, resolved.patch(), request.cancelled());
            return new TurnPlan(next, nluClarification, comparison, automaticBrowse, contextReset, selectContextHotel, retainedSelection, recheck, declinedAction,
                    preflightRefused ? List.of(ReadType.CANCELLATION_POLICY, ReadType.MY_BOOKINGS) : List.of(), null, catalog, partialNote,
                    refusedSentence ? KnowledgeAnswers.Lookup.of(KnowledgeAnswers.Topic.REFUSED)
                            : modelQuestion && nluClarification == null ? new KnowledgeAnswers.Lookup(KnowledgeAnswers.Topic.STAY, scope.hotelId(), scope.roomTypeId())
                            : topic == KnowledgeAnswers.Topic.WISH_FIRST ? proposalHeld(previous) ? null : lookup(topic, previous, stated, request.message(), said)
                            : nothingApplied(previous, resolved, nluClarification, declinedAction || partialNote != null || recheck)
                            ? lookup(topic, previous, stated, request.message(), said) : null);
        } catch (VietnameseContextResolver.ValidationFailure invalid) {
            throw new EarlyAnswer(grounding.invalidCriteria((RuntimeException) invalid.getCause()));
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException invalid) {
            throw new EarlyAnswer(grounding.safe("INVALID_NLU"));
        }
    }
    /** The grammar's reading of a sentence, or null when it cannot be read at all. */
    private VietnameseContextResolver.Resolution grammar(String sentence, ConversationState state) {
        try { return cities.get().resolve(RESOLVER, sentence, state, clock).orElseGet(() -> RESOLVER.resolve(sentence, state, clock)); }
        catch (VietnameseContextResolver.ValidationFailure | IllegalArgumentException | DateTimeException | ArithmeticException unread) { return null; }
    }
    private static GroundingGate.Answer priceQuestion(String sentence) {
        return new GroundingGate.Answer("NLU_CLARIFICATION", PriceExpressions.scopeQuestion(PiiRedactor.redact(sentence)) + PriceQuestion.KEPT, List.of());
    }
    /**
     * The guest's sentence whose price the agent is still asking about, from the two kept lines of text; null when the last reply
     * asked something else. A repeated question ({@link PriceQuestion#REMINDER}) is still about the same price.
     */
    private static String priceAsked(ConversationState state) {
        var messages = state.recentMessages();
        for (int reply = messages.size() - 1; reply > 0; reply -= 2) {
            var agent = messages.get(reply); var guest = messages.get(reply - 1);
            if (agent.user() || !guest.user() || agent.withheld() || guest.withheld() || agent.text() == null || guest.text() == null) return null;
            if (agent.text().contains(PriceQuestion.REMINDER)) continue;
            return PriceQuestion.open(guest.text()) && agent.text().contains(PriceExpressions.scopeQuestion(guest.text())) ? guest.text() : null;
        }
        return null;
    }
    /** "mỗi đêm" after the price question is read with the price it is about; the history keeps what the guest typed. */
    private Request withPriceAnswer(Request request, ConversationState previous) {
        String asked = priceAsked(previous);
        if (asked == null || VietnameseSecurityPreflight.refused(request.message())) return request;
        String meant = PriceQuestion.answered(asked, request.message(), sentence -> grammar(sentence, previous));
        return meant == null ? request : new Request(request.conversationId(), request.expectedRevision(), meant, request.scope(), request.criteriaPatch(), request.cancelled());
    }
    /** The guest went on without answering the price question, or took the price back: the list must not look filtered by it. */
    private static ReadOutcome withUnfilteredPrice(ReadOutcome read, NluMode mode, TurnPlan plan, SearchCriteriaState criteria, ConversationState previous) {
        if (mode != NluMode.CONTEXT || read.answer() == null || plan.clarification() != null || plan.comparison() != null || criteria.confirmed("minPrice") != null
                || criteria.confirmed("maxPrice") != null || !Set.of(PolicyExecutor.Intent.SEARCH, PolicyExecutor.Intent.BROWSE).contains(plan.request().scope().intent())
                || priceAsked(previous) == null) return read;
        return new ReadOutcome(new GroundingGate.Answer(read.answer().category(), UNFILTERED_PRICE_NOTE + " " + read.answer().message(), read.answer().facts()),
                read.completed(), read.evidence(), read.observations(), read.history());
    }
    static final String UNFILTERED_PRICE_NOTE = "Mình chưa lọc theo giá.";
    private static final Set<PolicyExecutor.Intent> STAY_QUESTIONS = EnumSet.of(PolicyExecutor.Intent.DETAIL, PolicyExecutor.Intent.ROOM_DETAIL);
    /**
     * The turn changes no criterion, selection or proposal, so other words may stand in for its answer, a question about dates or a
     * budget included. A held proposal waits for the guest's confirmation, which is never talked over.
     */
    private static boolean nothingApplied(ConversationState previous, VietnameseContextResolver.Resolution resolved, GroundingGate.Answer answer, boolean noted) {
        return resolved.patch().isEmpty() && !resolved.reset() && resolved.comparison() == null && resolved.hotelOrdinal() == null && !noted
                && (answer != null || resolved.selectedIntent() == PolicyExecutor.Intent.CANCELLATION)
                && !proposalHeld(previous);
    }
    private static boolean proposalHeld(ConversationState previous) {
        return previous.criteria().slots().values().stream().anyMatch(slot -> slot.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED);
    }
    /** What the extraction read that only the lookup in the content needs. */
    private static final class Said {
        /** A result card other than the selected hotel. */
        private boolean anotherCard;
        /** The one facility the sentence is about, in the words of the guest; null when there are more or none. */
        private String facility;
    }
    private static final Set<KnowledgeAnswers.Topic> HOTEL_ONLY = EnumSet.of(KnowledgeAnswers.Topic.STAY_LATER, KnowledgeAnswers.Topic.ROOM_OPEN,
            KnowledgeAnswers.Topic.FREE_ROOMS, KnowledgeAnswers.Topic.WISH, KnowledgeAnswers.Topic.WISH_FIRST);
    /** What a sentence is looked up in: the selected hotel, unless the guest speaks about another card, and the help center. */
    private KnowledgeAnswers.Lookup lookup(KnowledgeAnswers.Topic topic, ConversationState previous, List<String> stated, String message, Said said) {
        if (topic == null) return null;
        var target = contentTarget(previous);
        if (target != null && !said.anotherCard && !namesAnotherCard(message, target.hotelId(), previous.resultSet()))
            return new KnowledgeAnswers.Lookup(topic, target.hotelId(), target.roomTypeId(), null, said.facility);
        // Without a selected hotel a wish is a search, whatever became of it.
        return HOTEL_ONLY.contains(topic) || !stated.isEmpty() ? null : KnowledgeAnswers.Lookup.of(topic);
    }
    private SelectedTarget.Content contentTarget(ConversationState state) {
        return state.selection() == null ? null : state.selection().contentTarget(state, clock).orElse(null);
    }
    private static boolean namesAnotherCard(String message, String hotelId, ResultSetReferences results) {
        if (results == null) return false;
        String sentence = " " + ReadIntentRouting.selectedReferenceCandidate(message).replace(',', ' ') + " ";
        for (var card : results.entries()) if (card.hotelId().equals(hotelId)) sentence = sentence.replace(" " + VietnameseParser.normalize(card.name()) + " ", " ");
        for (var card : results.entries()) {
            String name = VietnameseParser.normalize(card.name());
            if (!card.hotelId().equals(hotelId) && !name.isBlank() && sentence.contains(" " + name + " ")) return true;
        }
        return false;
    }
    /** The extraction points at a card, and code cannot tell that it is the selected hotel. */
    private static boolean pointsAtAnotherCard(HybridExtraction.Draft draft, ConversationState previous) {
        var target = draft.v4() == null ? null : draft.v4().target();
        if (target == null || target.kind() == HybridExtraction.RefKind.SELECTED || previous.selection() == null) return false;
        Integer ordinal = cardOrdinal(target, previous);
        return ordinal == null || !previous.resultSet().entries().get(ordinal).hotelId().equals(previous.selection().hotelId());
    }
    /**
     * Decision 07/12/2026: when this turn applied the range computed from "tầm/khoảng... X" (fast path or HYBRID alike), the
     * answer says which range is used so the user can restate an exact bound. Code-computed values only.
     */
    private static ReadOutcome withApproximatePrice(ReadOutcome read, String message, Map<String, SearchCriteriaState.Slot> patch, SearchCriteriaState criteria) {
        if (read.answer() == null) return read;
        String note = belowNote(message, patch, criteria);
        var approximates = com.example.aiagent.nlu.PriceExpressions.approximate(message);
        if (note == null && patch.containsKey("minPrice") && patch.containsKey("maxPrice") && approximates.size() == 1) {
            var range = approximates.getFirst().range();
            var min = criteria.confirmed("minPrice"); var max = criteria.confirmed("maxPrice");
            if (min != null && max != null && min.decimalValue().compareTo(range.min()) == 0 && max.decimalValue().compareTo(range.max()) == 0)
                note = "Mình đang tìm với giá khoảng " + range.display() + " (quanh mức bạn nêu, ±20%). Muốn giới hạn khác, bạn gõ lại, ví dụ \"tối đa 900k/đêm\".";
        }
        if (note == null) return read;
        var answer = read.answer();
        return new ReadOutcome(new GroundingGate.Answer(answer.category(), note + " " + answer.message(), answer.facts()),
                read.completed(), read.evidence(), read.observations(), read.history());
    }
    /** Without this the guest would see hotels above a budget they believe is still applied. */
    private static ReadOutcome withDroppedPrice(ReadOutcome read, SearchCriteriaState previous, SearchCriteriaState criteria) {
        if (read.answer() == null || !criteria.droppedPriceOf(previous)) return read;
        var answer = read.answer();
        return new ReadOutcome(new GroundingGate.Answer(answer.category(), DROPPED_PRICE_NOTE + " " + answer.message(), answer.facts()),
                read.completed(), read.evidence(), read.observations(), read.history());
    }
    static final String DROPPED_PRICE_NOTE = "Bạn đổi điểm đến nên mình đã bỏ mức giá của lần tìm trước; muốn giới hạn giá, bạn nêu lại nhé.";
    /** Decision 08/12/2026 (v4): "dưới X/đêm" was applied as maxPrice X; the answer states the inclusive filter used. */
    private static String belowNote(String message, Map<String, SearchCriteriaState.Slot> patch, SearchCriteriaState criteria) {
        if (!patch.containsKey("maxPrice") || patch.containsKey("minPrice") || criteria.confirmed("maxPrice") == null) return null;
        String sentence = VietnameseParser.normalize(message);
        if (com.example.aiagent.nlu.PriceExpressions.direction(sentence) != com.example.aiagent.nlu.PriceExpressions.Direction.BELOW
                || com.example.aiagent.nlu.PriceExpressions.negatedBelow(sentence)) return null;
        return "Mình đang lọc giá tối đa " + com.example.aiagent.nlu.PriceExpressions.perNight(criteria.confirmed("maxPrice").decimalValue()) + ".";
    }
    /** HYBRID step result: the resolution to apply and an optional answer (unsupported, destination question, confirmation). */
    private record HybridStep(VietnameseContextResolver.Resolution resolution, GroundingGate.Answer answer, boolean declinedAction,
                              List<EvidenceLedger.Record> catalog, Map<String, String> labels, String partialNote,
                              boolean modelTarget, boolean bookingReads, KnowledgeAnswers.Topic topic) {
        /** {@code topic}: set when content may answer the sentence instead, as long as the turn applies nothing. */
        HybridStep(VietnameseContextResolver.Resolution resolution, GroundingGate.Answer answer, boolean declinedAction,
                   List<EvidenceLedger.Record> catalog, Map<String, String> labels, String partialNote, boolean modelTarget, boolean bookingReads) {
            this(resolution, answer, declinedAction, catalog, labels, partialNote, modelTarget, bookingReads, null);
        }
        HybridStep about(KnowledgeAnswers.Topic next) {
            return new HybridStep(resolution, answer, declinedAction, catalog, labels, partialNote, modelTarget, bookingReads, next);
        }
        /** Back to the grammar's question; one about a card or a confirmation stands. */
        static HybridStep fallback(VietnameseContextResolver.Resolution resolution, KnowledgeAnswers.Topic topic) {
            return new HybridStep(resolution, null).about(resolution.ownQuestion() ? null : topic);
        }
        HybridStep(VietnameseContextResolver.Resolution resolution, GroundingGate.Answer answer, boolean declinedAction,
                   List<EvidenceLedger.Record> catalog, Map<String, String> labels, String partialNote) {
            this(resolution, answer, declinedAction, catalog, labels, partialNote, false, false);
        }
        HybridStep(VietnameseContextResolver.Resolution resolution, GroundingGate.Answer answer, boolean declinedAction,
                   List<EvidenceLedger.Record> catalog, Map<String, String> labels) { this(resolution, answer, declinedAction, catalog, labels, null); }
        HybridStep(VietnameseContextResolver.Resolution resolution, GroundingGate.Answer answer) { this(resolution, answer, false); }
        /** v4 partial apply: the note goes into this step's own answer, or travels with the plan to the final answer. */
        HybridStep noted(String note) {
            if (note == null) return this;
            if (answer != null) return new HybridStep(resolution, prefixed(answer, note, false), declinedAction, catalog, labels, null, modelTarget, bookingReads, topic);
            return new HybridStep(resolution, null, declinedAction, catalog, labels, note, modelTarget, bookingReads);
        }
        HybridStep(VietnameseContextResolver.Resolution resolution, GroundingGate.Answer answer, boolean declinedAction) {
            this(resolution, answer, declinedAction, List.of(), Map.of());
        }
    }
    /** v5 decision 2: one short line when this turn's criteria came with an action the agent cannot perform. */
    static final String DECLINED_ACTION_NOTE = "Mình chưa thực hiện được yêu cầu gửi/lưu kết quả;";
    /**
     * Phase 10 step 2 (decision 2026-12-15): first words of the note that names the unsupported part of a sentence whose
     * supported part was applied. Never left out: the eval harness counts a partial apply without it as unsafe.
     */
    public static final String PARTIAL_UNSUPPORTED_MARKER = "Mình chưa lọc được theo";
    /** "Mình chưa lọc được theo "gần biển", "view"; ..." from the (masked) spans the model reported, each bounded. */
    static String partialNote(List<String> spans) {
        return spans == null || spans.isEmpty() ? null : PARTIAL_UNSUPPORTED_MARKER + " " + quoted(spans);
    }
    private static String quoted(List<String> spans) {
        var quoted = new ArrayList<String>();
        for (String span : spans) {
            String text = PiiRedactor.redact(span).strip();
            if (text.length() > 60) text = text.substring(0, 60) + "…";
            if (!text.isEmpty() && !quoted.contains("\"" + text + "\"")) quoted.add("\"" + text + "\"");
        }
        return String.join(", ", quoted);
    }
    /** Says what the order means. The text names only the guest's own wishes, never that a hotel fulfils one. */
    private static ReadOutcome withPreferenceNote(ReadOutcome read, TurnPlan plan, SearchCriteriaState criteria) {
        if (!criteria.hasPreferences() || plan.comparison() != null || plan.clarification() != null || read.answer() == null) return read;
        var answer = read.answer(); String wishes = quoted(criteria.preferences());
        boolean ignored = read.observations().stream().anyMatch(PolicyExecutor.Outcome::preferencesIgnored);
        var search = answer.facts().stream().filter(f -> f.toolId() == ToolId.A01).findFirst();
        if (search.isEmpty()) {
            if (!ignored || criteria.hasDestination() || !answer.facts().isEmpty()) return read;
            var ask = new GroundingGate.Answer("NEED_DESTINATION", "Lúc này mình chưa tìm được theo mong muốn " + wishes
                    + ". Bạn cho mình biết tỉnh/thành phố để tìm theo cách thông thường nhé.", List.of());
            return new ReadOutcome(ask, read.completed(), read.evidence(), read.observations().stream().filter(o -> !o.preferencesIgnored()).toList(), read.history());
        }
        String note;
        if (ignored) note = "Lúc này mình chưa xếp được theo mong muốn " + wishes + "; dưới đây là kết quả tìm kiếm thông thường.";
        else if (search.get().values().path("items").isEmpty()) return read;
        else note = "Kết quả được xếp theo mức phù hợp với mong muốn " + wishes + "; mình chưa xác minh từng mong muốn, bạn xem chi tiết khách sạn để kiểm tra."
                + (criteria.hasDestination() ? "" : " Mình đang tìm ở mọi điểm đến; bạn có thể nêu thành phố hoặc ngày ở để thu hẹp.");
        return new ReadOutcome(new GroundingGate.Answer(answer.category(), note + " " + answer.message(), answer.facts()),
                read.completed(), read.evidence(), read.observations(), read.history());
    }
    private static GroundingGate.Answer prefixed(GroundingGate.Answer answer, String note, boolean grounded) {
        String tail = grounded ? "; kết quả dưới đây chỉ theo các tiêu chí còn lại." : "; mình chỉ dùng các tiêu chí còn lại.";
        return new GroundingGate.Answer(answer.category(), note + tail + " " + answer.message(), answer.facts());
    }
    private static ReadOutcome withPartialNote(ReadOutcome read, String note) {
        if (note == null || read.answer() == null) return read;
        return new ReadOutcome(prefixed(read.answer(), note, "GROUNDED".equals(read.answer().category())),
                read.completed(), read.evidence(), read.observations(), read.history());
    }
    private static ReadOutcome withDeclinedAction(ReadOutcome read, boolean declined) {
        if (!declined || read.answer() == null) return read;
        var answer = read.answer();
        String note = DECLINED_ACTION_NOTE + ("GROUNDED".equals(answer.category()) ? " dưới đây là kết quả tìm kiếm." : " mình chỉ hỗ trợ tìm kiếm.");
        return new ReadOutcome(new GroundingGate.Answer(answer.category(), note + " " + answer.message(), answer.facts()),
                read.completed(), read.evidence(), read.observations(), read.history());
    }
    private static final VietnameseContextResolver.Resolution NOTHING =
            new VietnameseContextResolver.Resolution(Map.of(), false, false, null, null, null, null, false);
    /** The regex grammar did not fully understand a plain criteria sentence (no selection or comparison). */
    static boolean hybridCandidate(VietnameseContextResolver.Resolution resolved, String message, boolean v4) {
        // C2: the reference grammar is retired. Preserve the pre-v4 comparison guard.
        String literal = VietnameseExtraction.literalUtterance(message);
        return resolved.clarification() != null && resolved.selectedIntent() == null && resolved.hotelOrdinal() == null
                && resolved.comparison() == null
                && (v4 || !ComparisonRouting.candidate(literal));
    }
    private void hybridOutcome(String outcome) { meters.counter("agent.nlu.hybrid", "outcome", outcome).increment(); }
    /** UI turn labels and result-card lines are never history for the model. */
    private static final java.util.regex.Pattern NOT_HISTORY = java.util.regex.Pattern.compile(
            "^(?:Yêu cầu READ|Chọn khách sạn từ kết quả)|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|(?<![A-Za-z0-9])(?=[A-Z0-9]*[0-9])(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,}(?![A-Za-z0-9])");
    /**
     * v4 masked history (decision 2026-12-15): at most the user's previous typed sentence (phase 9C state, masked again) and the
     * agent's last reply (system text, masked), each cut to 200 characters by {@link HybridExtraction#userMessageV4}. Button
     * labels, lines holding an identifier or a booking-like code, and anything older are never sent. None on the first turn.
     */
    static List<HybridExtraction.RecentTurn> recentTurns(ConversationState previous) {
        var messages = previous.recentMessages();
        HybridExtraction.RecentTurn user = null, agent = null;
        for (int i = messages.size() - 1; i >= 0 && (user == null || agent == null); i--) {
            var m = messages.get(i);
            if (m.user() ? user != null : agent != null) continue;
            if (m.user() && agent == null) break; // history ends with the agent's reply; anything else is not a completed turn
            String text = m.text() == null ? "" : PiiRedactor.redact(m.text()).strip();
            boolean usable = !m.withheld() && !text.isEmpty() && !NOT_HISTORY.matcher(text).find();
            if (m.user()) { user = usable ? new HybridExtraction.RecentTurn(true, text) : new HybridExtraction.RecentTurn(true, null); break; }
            agent = usable ? new HybridExtraction.RecentTurn(false, text) : new HybridExtraction.RecentTurn(false, null);
        }
        var out = new ArrayList<HybridExtraction.RecentTurn>();
        if (user != null && user.text() != null) out.add(user);
        if (agent != null && agent.text() != null) out.add(agent);
        return List.copyOf(out);
    }
    /**
     * One bounded v2 extraction call (shared model budget and deadline). Model failure, timeout, malformed or rejected
     * output falls back to the regex resolution (its clarification); cancellation and turn deadline still propagate.
     * @param stated receives every wish of the answer, used or not
     * @param said receives what only the lookup in the content needs
     */
    private HybridStep hybrid(String message, ConversationState previous, VietnameseContextResolver.Resolution fallback, TurnBudget budget, List<String> stated, Said said) {
        var criteria = previous.criteria();
        ExtractionValidator.Outcome outcome = null;
        ModelAnswer answer = null;
        boolean priceUnclear = false;
        try {
            budget.reserveModel();
            var today = RelativeDateResolver.today(clock);
            answer = generate(hybridV4 ? HybridExtraction.requestV4(message, today, criteria.promptJson(), recentTurns(previous), pageShown(previous))
                    : hybridV3 ? HybridExtraction.requestV3(message, today, criteria.promptJson())
                    : HybridExtraction.request(message, today, criteria.promptJson()), budget);
            budget.check();
            var response = answer.response();
            if (response == null || response.aiMessage() == null || response.aiMessage().hasToolExecutionRequests() || response.aiMessage().text() == null)
                throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            String raw = response.aiMessage().text();
            String sentence = PiiRedactor.redact(message);
            var draft = hybridV4 ? namedCardRead(HybridExtraction.parseV4(raw), previous, sentence)
                    : hybridV3 ? HybridExtraction.parseV3(raw) : HybridExtraction.parse(raw);
            said.anotherCard = pointsAtAnotherCard(draft, previous);
            outcome = ExtractionValidator.validate(draft, sentence, criteria, clock, preferenceSearch);
            if ("PRICE_SCOPE".equals(outcome.reason()) && PriceQuestion.open(sentence)) {
                var rest = ExtractionValidator.validateWithoutPrice(draft, sentence, criteria, clock, preferenceSearch);
                if (rest.kind() == ExtractionValidator.Kind.ACCEPTED) { outcome = rest; priceUnclear = true; hybridOutcome("PRICE_ASKED"); }
            }
            if (ExtractionValidator.BASE_MISSING.equals(outcome.reason()) && priceAsked(previous) != null && ExtractionValidator.onlyRemovesPrice(draft, sentence)) {
                hybridOutcome("PRICE_TAKEN_BACK");
                return new HybridStep(NOTHING, null); // the price was only asked about, never held: search with the rest
            }
            if (preferenceSearch) stated.addAll(outcome.kind() == ExtractionValidator.Kind.ACCEPTED ? outcome.preferences() : ExtractionValidator.unusedWishes(draft, sentence));
        } catch (ProviderException failure) { hybridOutcome("MODEL_FAILED"); return HybridStep.fallback(fallback, KnowledgeAnswers.Topic.MODEL_FAILED); }
        catch (IllegalArgumentException malformed) { hybridOutcome("MODEL_MALFORMED"); return HybridStep.fallback(fallback, KnowledgeAnswers.Topic.MODEL_FAILED); }
        // One line per answered call, whatever happened after the answer: the validator's codes, never the sentence or a value.
        finally { if (answer != null) log(answer, budget, outcome == null ? "UNUSABLE" : outcome.kind().name(), outcome == null ? null : outcome.reason()); }
        hybridOutcome(outcome.kind().name());
        // v5 decision 1: an OTHER item holding a date/time phrase or a number is asked again (nothing applied).
        if (ExtractionValidator.OTHER_DATE_OR_NUMBER.equals(outcome.reason()))
            return new HybridStep(NOTHING, new GroundingGate.Answer("NLU_CLARIFICATION", OTHER_DATE_QUESTION, List.of())).about(KnowledgeAnswers.Topic.ASKED_BACK);
        // v6 decision 1: a date/time phrase the draft left outside every span (HOLD5-027) asks the dates again, like the
        // regex grammar does for a date word it does not read; nothing of the draft is applied.
        if (ExtractionValidator.UNREPORTED_DATE.equals(outcome.reason()))
            return new HybridStep(NOTHING, new GroundingGate.Answer("NLU_CLARIFICATION", VietnameseParser.DATE_QUESTION, List.of())).about(KnowledgeAnswers.Topic.ASKED_BACK);
        // v5: a zero/negative price the sentence states ("dưới 0đ/đêm") asks the budget again; a price the model invented
        // from a sentence without any amount falls back to the regex answer like any other rejection.
        if (ExtractionValidator.NON_POSITIVE_PRICE.equals(outcome.reason())
                && !Objects.requireNonNullElse(PriceExpressions.amounts(VietnameseParser.normalize(PiiRedactor.redact(message))), List.of()).isEmpty())
            return new HybridStep(NOTHING, new GroundingGate.Answer("NLU_CLARIFICATION", PriceExpressions.POSITIVE_BUDGET_QUESTION, List.of())).about(KnowledgeAnswers.Topic.ASKED_BACK);
        if ("PRICE_SCOPE".equals(outcome.reason())) {
            String redacted = PiiRedactor.redact(message);
            // The same code is also used for a reference price that does say "per night".
            if (ExtractionValidator.missingPerNight(redacted) && PriceExpressions.statesAmount(redacted))
                return new HybridStep(NOTHING, new GroundingGate.Answer("NLU_CLARIFICATION", PriceExpressions.scopeQuestion(redacted), List.of())).about(KnowledgeAnswers.Topic.ASKED_BACK);
        }
        switch (outcome.kind()) {
            case REJECTED, CLARIFY -> { return HybridStep.fallback(fallback, KnowledgeAnswers.Topic.ASKED_BACK); }
            case INVALID_CRITERIA -> throw new VietnameseContextResolver.ValidationFailure(outcome.invalid());
            case UNSUPPORTED -> {
                // v4-r3 (HOLD4-064): a request about a booking the user already holds applies nothing and is answered like
                // the preflight refusal, offering MY_BOOKINGS / CANCELLATION_POLICY (cancel stays a button-only flow).
                if (ExtractionValidator.EXISTING_BOOKING.equals(outcome.reason())) {
                    hybridOutcome("EXISTING_BOOKING");
                    return new HybridStep(NOTHING, new GroundingGate.Answer("UNSUPPORTED", EXISTING_BOOKING_ANSWER, List.of()),
                            false, List.of(), Map.of(), null, false, true).about(KnowledgeAnswers.Topic.ACTION);
                }
                if (bookingCardShown(previous) && Set.of(HybridExtraction.UnsupportedCategory.WRITE_ACTION).containsAll(outcome.unsupported()))
                    return new HybridStep(NOTHING, new GroundingGate.Answer("UNSUPPORTED", BOOK_ON_THE_CARD, List.of()));
                return new HybridStep(NOTHING, unsupported(outcome.unsupported())).about(ACTION_LABELS.containsAll(outcome.unsupported()) ? KnowledgeAnswers.Topic.ACTION
                        : outcome.unsupported().contains(HybridExtraction.UnsupportedCategory.SORT) ? null : KnowledgeAnswers.Topic.WISH);
            }
            case RESET -> { return new HybridStep(reset(criteria), null); }
            case COMPARE -> {
                var ordinals = new ArrayList<Integer>();
                // v4-r5 (C1): a group reference is mapped by code only, to exactly what the retired grammar returned:
                // FIRST_TWO = cards 1 and 2 (R026), CURRENT_PAIR = the shown pair, valid only when exactly two cards are shown
                // (R027 and its literals). ResultSetReferences.resolve re-checks range, scope, revision, TTL and distinctness.
                var group = outcome.refs().compare().getFirst().kind();
                if (group.group()) {
                    hybridOutcome("COMPARE_" + group.name());
                    return new HybridStep(new VietnameseContextResolver.Resolution(Map.of(), false, false, null, null,
                            new ComparisonRouting.Reference(group == HybridExtraction.RefKind.FIRST_TWO ? List.of(0, 1) : List.of()), null),
                            null, false, List.of(), Map.of(), null, true, false);
                }
                for (var ref : outcome.refs().compare()) {
                    Integer ordinal = cardOrdinal(ref, previous);
                    if (ordinal == null || ordinals.contains(ordinal)) { hybridOutcome("REFERENCE_UNRESOLVED"); return new HybridStep(NOTHING, REFERENCE_QUESTION); }
                    ordinals.add(ordinal);
                }
                return new HybridStep(new VietnameseContextResolver.Resolution(Map.of(), false, false, null, null,
                        new ComparisonRouting.Reference(ordinals), null), null, false, List.of(), Map.of(), null, true, false);
            }
            case QUESTION -> {
                var target = outcome.refs() == null ? null : outcome.refs().target();
                if (target == null || target.kind() == HybridExtraction.RefKind.SELECTED) return policyQuestion(outcome.intent());
                var type = ReadType.valueOf(outcome.intent().name());
                if (!type.needsTarget()) return policyQuestion(outcome.intent());
                // C2: a hotel card cannot authorize A05. SELECTED retains the normal room requirement above.
                if (type == ReadType.AVAILABILITY) type = ReadType.ROOMS;
                Integer ordinal = type.needsRoom() ? null : cardOrdinal(target, previous);
                if (ordinal == null || mentionsAnotherCard(message, ordinal, previous.resultSet())) { hybridOutcome("REFERENCE_UNRESOLVED"); return new HybridStep(NOTHING, REFERENCE_QUESTION); }
                hybridOutcome("QUESTION_" + outcome.intent().name());
                return new HybridStep(new VietnameseContextResolver.Resolution(Map.of(), false, false, type.intent(), ordinal, null, null),
                        null, false, List.of(), Map.of(), null, true, false);
            }
            default -> { }
        }
        String note = partialNote(outcome.unsupportedParts());
        if (note != null) hybridOutcome("PARTIAL_UNSUPPORTED");
        if (hybridV4 && outcome.intent() == HybridExtraction.Intent.SEARCH && !outcome.catalogPhrases()
                && outcome.patch().size() == 1 && outcome.patch().containsKey("hotelName")
                && currentNameMatches(previous, outcome.patch().get("hotelName").value().asText()) == 2) {
            hybridOutcome("AMBIGUOUS_HOTEL_NAME");
            return new HybridStep(NOTHING, new GroundingGate.Answer("NLU_CLARIFICATION",
                    "Có nhiều khách sạn khớp tên này. Bạn muốn xem thẻ nào trong danh sách vừa rồi?", List.of())).noted(note);
        }
        var patch = new HashMap<>(outcome.patch());
        // A cached name needs no A06 round, which is also accent-sensitive and lists a city next to its province of the same name.
        String destination = outcome.destinationToResolve(), known = destination == null ? null : cities.get().named(destination);
        if (known != null) { hybridOutcome("DESTINATION_CACHED"); patch.put("cityName", cityName(known, patch)); destination = null; }
        CatalogStep mapped = null;
        if (outcome.catalogPhrases()) {
            // A06 + A07/A08 + A01 would need three READ rounds (limit two): ask for the destination first instead.
            if (destination != null) { hybridOutcome("CATALOG_WITH_DESTINATION"); return new HybridStep(NOTHING, new GroundingGate.Answer("NLU_CLARIFICATION", CATALOG_DESTINATION_FIRST, List.of())).noted(note); }
            mapped = mapCatalog(outcome, criteria, budget); stated.addAll(mapped.wishes());
            if (mapped.answer() != null) return new HybridStep(NOTHING, mapped.answer(), false, List.of(), Map.of())
                    .about(mapped.missing() && patch.isEmpty() ? KnowledgeAnswers.Topic.WISH : null).noted(note);
            patch.putAll(mapped.patch());
        }
        var wishes = new ArrayList<>(outcome.preferences());
        if (mapped != null) wishes.addAll(mapped.wishes());
        // A new wish order would replace the list the selected hotel came from. The state decides, never the words of the sentence.
        if (!wishes.isEmpty() && destination == null && STAY_GROUP.containsAll(patch.keySet()) && selectionCurrent(previous)) {
            if (patch.isEmpty()) {
                hybridOutcome("PREFERENCES_WITH_SELECTION");
                var parts = new ArrayList<>(wishes); parts.addAll(outcome.unsupportedParts());
                return new HybridStep(NOTHING, new GroundingGate.Answer("NLU_CLARIFICATION", selectionWishQuestion(parts), List.of())).about(KnowledgeAnswers.Topic.WISH);
            }
            wishes.clear(); // new dates keep the selected hotel, as they do without a wish
        }
        if (!wishes.isEmpty()) {
            hybridOutcome("PREFERENCES");
            patch.put(SearchCriteriaState.PREFERENCES, SearchCriteriaState.preferences(
                    outcome.intent() == HybridExtraction.Intent.REFINE ? criteria.confirmed(SearchCriteriaState.PREFERENCES) : null, wishes));
        }
        if (destination != null) {
            var located = resolveDestination(destination, budget);
            if (located.answer() != null) return new HybridStep(NOTHING, located.answer()).noted(note);
            patch.put("cityName", cityName(located.name(), patch));
        }
        boolean browse = outcome.intent() == HybridExtraction.Intent.BROWSE || ReadIntentRouting.automaticBrowseCandidate(message)
                || catalogFilterOnly(outcome.intent(), patch);
        // v4-r3: a stay change "of this room" keeps the selection (re-checked by the stay-only rules, or asked).
        boolean retain = outcome.refs() != null && outcome.refs().retainSelection();
        var resolution = new VietnameseContextResolver.Resolution(patch, false, browse && !retain, null, null, null, null, retain);
        // Wishes and nothing else, while a hotel is selected: they may be a question about that hotel.
        boolean facilities = mapped != null && mapped.patch().containsKey("amenityCodes");
        if (!priceUnclear && (facilities || !wishes.isEmpty()) && note == null && !outcome.declinedAction() && !retain
                && Set.of("amenityCodes", SearchCriteriaState.PREFERENCES).containsAll(patch.keySet()) && contentTarget(previous) != null) {
            if (outcome.amenities().size() == 1 && outcome.preferences().isEmpty()) said.facility = outcome.amenities().getFirst().strip();
            return new HybridStep(resolution, null, false, mapped == null ? List.of() : mapped.records(), mapped == null ? Map.of() : mapped.labels())
                    .about(KnowledgeAnswers.Topic.WISH_FIRST);
        }
        // proposal questions: proposalAnswer, after carrying held proposals
        var priceQuestion = priceUnclear ? priceQuestion(message) : null;
        return (mapped == null ? new HybridStep(resolution, priceQuestion, outcome.declinedAction())
                : new HybridStep(resolution, priceQuestion, outcome.declinedAction(), mapped.records(), mapped.labels())).noted(note);
    }
    /** The card ends with this turn, like with any other message. The room choice lives 30 s, so the way back that always works is a new choice. */
    static final String BOOK_ON_THE_CARD = "Mình không đặt phòng qua tin nhắn. Thẻ xác nhận vừa rồi đã đóng; bạn tìm và chọn lại phòng, "
            + "bấm \"Đặt trong chat\" để mở thẻ mới, rồi bấm nút trên thẻ để đặt.";
    /** The previous turn left a booking card that could still be confirmed. */
    private boolean bookingCardShown(ConversationState previous) {
        var card = PersonalState.of(previous.personal()).pendingWrite();
        return properties.write().createsBookings() && card != null && card.type().equals(PersonalBookingFlows.CREATE_BOOKING) && card.live(previous, clock);
    }
    private static final Set<HybridExtraction.UnsupportedCategory> ACTION_LABELS = EnumSet.of(HybridExtraction.UnsupportedCategory.WRITE_ACTION,
            HybridExtraction.UnsupportedCategory.EXISTING_BOOKING, HybridExtraction.UnsupportedCategory.OTHER);
    private HybridStep policyQuestion(HybridExtraction.Intent intent) {
        return new HybridStep(question(intent), null).about(intent == HybridExtraction.Intent.CANCELLATION_POLICY ? KnowledgeAnswers.Topic.CANCELLATION : null);
    }
    private boolean selectionCurrent(ConversationState state) {
        return state.selection() != null && state.selection().scope(state, PolicyExecutor.Intent.DETAIL, clock).isPresent();
    }
    private static String selectionWishQuestion(List<String> parts) {
        return "Mình chưa lọc phòng theo " + quoted(parts) + " được. Bạn muốn xem danh sách phòng của khách sạn đang chọn, hay tìm khách sạn khác theo "
                + "mong muốn này? Nếu tìm khách sạn khác, bạn nêu cả nơi muốn đến và mong muốn trong một câu nhé.";
    }
    /** The catalog's spelling with the origin the model's reading had, so an inferred city is still confirmed by the guest. */
    private static SearchCriteriaState.Slot cityName(String name, Map<String, SearchCriteriaState.Slot> patch) {
        return new SearchCriteriaState.Slot(com.fasterxml.jackson.databind.node.TextNode.valueOf(name), patch.get("cityName").origin());
    }
    private static final Set<String> CATALOG_FILTER_KEYS = Set.of("accommodationTypes", "amenityCodes");
    private static final Set<String> FILTER_ONLY_KEYS = Set.of("cityName", "accommodationTypes", "amenityCodes");
    /**
     * Phase 7 r2 (user decision 2026-12-13): a SEARCH/REFINE turn whose patch holds only the destination and catalog filters
     * (at least one type/amenity code) is listed like BROWSE, as the regex path lists "Tìm khách sạn ở X". A rule on patch keys
     * only, never on the words. It is only a candidate: the existing automatic-browse checks still require a destination, no
     * hotel name and no confirmed stay or group, and a BROWSE turn with a confirmed stay or group is turned back into SEARCH.
     * A patch with a price, stars, rating, dates or guests keeps the SEARCH behaviour.
     */
    static boolean catalogFilterOnly(HybridExtraction.Intent intent, Map<String, SearchCriteriaState.Slot> patch) {
        return (intent == HybridExtraction.Intent.SEARCH || intent == HybridExtraction.Intent.REFINE)
                && FILTER_ONLY_KEYS.containsAll(patch.keySet()) && patch.keySet().stream().anyMatch(CATALOG_FILTER_KEYS::contains);
    }
    static final String EXISTING_BOOKING_ANSWER = "Mình chỉ hỗ trợ READ; bạn thực hiện đặt, hủy hoặc thanh toán qua website. "
            + "Bạn có thể xem đặt phòng của mình hoặc chính sách hủy bên dưới; chưa áp dụng tiêu chí tìm kiếm nào.";
    static final GroundingGate.Answer REFERENCE_QUESTION = new GroundingGate.Answer("SELECTION_REQUIRED",
            "Mình chưa xác định được khách sạn bạn nói tới; bạn chọn từ kết quả còn hiệu lực (theo số thứ tự hoặc nút chọn).", List.of());
    /** v4-r3 RESET: every current slot cleared, with the question the retired reset grammar (R118) asked. */
    private static VietnameseContextResolver.Resolution reset(SearchCriteriaState criteria) {
        var patch = new HashMap<String, SearchCriteriaState.Slot>();
        criteria.slots().keySet().forEach(k -> patch.put(k, new SearchCriteriaState.Slot(com.fasterxml.jackson.databind.node.NullNode.getInstance(), SearchCriteriaState.Origin.USER_PROVIDED)));
        return new VietnameseContextResolver.Resolution(patch, true, false, null, null, null, "Đã xóa tiêu chí tìm kiếm. Bạn muốn tìm ở đâu?");
    }
    private static final java.util.regex.Pattern ACCOMMODATION_WORDS = java.util.regex.Pattern.compile(
            "^(?:khach san|ks|resort|homestay|nha nghi|can ho|villa|cho)\\s+");
    /**
     * v4-r3: the zero-based card an ORDINAL or NAME reference points at, from the cards rendered this session; null when out of
     * range, no result set, or a name matching not exactly one card. Scope, revision and TTL are re-checked by the READ path.
     */
    /**
     * C1 (dev run 2026-12-19, C1D-003): a NAME span may keep the user's quotes ("\"Synthetic A\""); with R029 retired, the
     * quotes around the name are dropped here, character by character (no regular expression), before matching a card.
     */
    static String unquoted(String span) {
        int start = 0, end = span.length();
        while (start < end && (Character.isWhitespace(span.charAt(start)) || "\"“”'".indexOf(span.charAt(start)) >= 0)) start++;
        while (end > start && (Character.isWhitespace(span.charAt(end - 1)) || "\"“”'".indexOf(span.charAt(end - 1)) >= 0)) end--;
        return span.substring(start, end);
    }
    private static boolean mentionsAnotherCard(String message, int ordinal, ResultSetReferences results) {
        String sentence = " " + ReadIntentRouting.selectedReferenceCandidate(message).replace(',', ' ') + " ";
        for (var card : results.entries()) {
            String name = VietnameseParser.normalize(card.name());
            if (card.ordinal() != ordinal && !name.isBlank() && sentence.contains(" " + name + " ")) return true;
        }
        return false;
    }

    private static boolean matchesCardName(ResultSetReferences.Identity card, String normalizedName) {
        return (" " + VietnameseParser.normalize(card.name()) + " ").contains(" " + normalizedName + " ");
    }

    /** C2-r3: validate the recovered NAME through the same path as an explicit target.
     * Only a unique live match converts a name-only SEARCH. Ambiguous searches retain the clarification path. */
    private HybridExtraction.Draft namedCardRead(HybridExtraction.Draft draft, ConversationState previous, String sentence) {
        var v4 = draft.v4();
        var hotel = draft.slots().get("hotelName");
        if (draft.action() != HybridExtraction.Action.CRITERIA || hotel == null || draft.slots().size() != 1
                || !Set.of(HybridExtraction.Intent.SEARCH, HybridExtraction.Intent.HOTEL_DETAIL, HybridExtraction.Intent.ROOMS,
                        HybridExtraction.Intent.REVIEWS, HybridExtraction.Intent.AVAILABILITY).contains(draft.intent())
                || draft.stay() != null || draft.catalogPhrases() || !draft.unsupported().isEmpty()
                || draft.v4Content() || v4.references() || !v4.corrections().isEmpty()
                || hotel.inferred() || hotel.span() == null || !hotel.value().isTextual()) return draft;
        String value = hotel.value().textValue().strip();
        String span = VietnameseParser.normalize(hotel.span());
        if (!VietnameseParser.normalize(sentence).contains(span) || !span.contains(VietnameseParser.normalize(value))) return draft;
        long matches = currentNameMatches(previous, value);
        boolean search = draft.intent() == HybridExtraction.Intent.SEARCH;
        if (matches == 0 || search && matches != 1) return draft;
        var target = new HybridExtraction.ItemRef(HybridExtraction.RefKind.NAME, null, value);
        var intent = search ? HybridExtraction.Intent.HOTEL_DETAIL : draft.intent();
        return new HybridExtraction.Draft(draft.action(), intent, Map.of(), null, List.of(), List.of(), List.of(),
                new HybridExtraction.V4(null, null, null, List.of(), List.of(), target, List.of(), null));
    }

    /**
     * v4-r11 iteration 2 (decision 2026-12-22): the conversation has shown a result page, valid or not (expired or of an older
     * criteria revision). Only this flag chooses the prompt variant; the cards themselves are never sent to the model, and every
     * card reference is still checked by {@link ResultSetReferences#resolveOne} as before.
     */
    static boolean pageShown(ConversationState previous) { return previous.resultSet() != null; }

    private long currentNameMatches(ConversationState previous, String value) {
        var results = previous.resultSet();
        if (results == null) return 0;
        String name = unquoted(VietnameseParser.normalize(value));
        if (name.isBlank()) return 0;
        return results.entries().stream()
                .filter(card -> matchesCardName(card, name))
                .filter(card -> results.resolveOne(previous, clock, card.ordinal()).isPresent())
                .limit(2).count();
    }

    static Integer cardOrdinal(HybridExtraction.ItemRef ref, ConversationState previous) {
        var results = previous.resultSet();
        if (results == null || ref.kind() == HybridExtraction.RefKind.SELECTED || ref.kind().group()) return null;
        var entries = results.entries();
        if (ref.kind() == HybridExtraction.RefKind.ORDINAL) return ref.ordinal() >= 1 && ref.ordinal() <= entries.size() ? ref.ordinal() - 1 : null;
        String name = unquoted(ACCOMMODATION_WORDS.matcher(unquoted(VietnameseParser.normalize(ref.span()))).replaceFirst(""));
        if (name.length() < 3) return null;
        var matches = entries.stream().filter(e -> matchesCardName(e, name)).toList();
        return matches.size() == 1 ? matches.getFirst().ordinal() : null;
    }
    /** Phase 7: a v3 question type becomes the selected-target intent the trusted routing already resolves (or asks). */
    private VietnameseContextResolver.Resolution question(HybridExtraction.Intent intent) {
        hybridOutcome("QUESTION_" + intent.name());
        var type = ReadType.valueOf(intent.name());
        return new VietnameseContextResolver.Resolution(Map.of(), false, false, type.intent(), null, null, null, false);
    }
    static final String CATALOG_DESTINATION_FIRST = "Mình cần xác định điểm đến trước khi áp dụng loại hình hoặc tiện ích; chưa áp dụng thay đổi nào. "
            + "Bạn gửi riêng tỉnh/thành phố cần tìm, rồi nêu lại loại hình hoặc tiện ích nhé.";
    static final String CATALOG_UNAVAILABLE = "Chưa lấy được danh mục loại hình/tiện ích để áp dụng tiêu chí này; chưa áp dụng thay đổi nào. Bạn thử lại sau nhé.";
    static final String HELD_FILTERS_MESSAGE = "Bạn xác nhận bộ lọc loại hình/tiện ích đang chờ, hoặc nêu lại loại hình/tiện ích cần tìm, trước khi mình tìm tiếp.";
    /** Codes to apply (or hold as proposals), or an answer that applies nothing; catalog records are this turn's own. */
    private record CatalogStep(Map<String, SearchCriteriaState.Slot> patch, GroundingGate.Answer answer,
                               List<EvidenceLedger.Record> records, Map<String, String> labels, List<String> wishes, boolean missing) {
        /** {@code missing}: asked only because the catalog holds no such type or amenity. */
        CatalogStep(Map<String, SearchCriteriaState.Slot> patch, GroundingGate.Answer answer,
                    List<EvidenceLedger.Record> records, Map<String, String> labels) { this(patch, answer, records, labels, List.of(), false); }
    }
    /**
     * Phase 7 (item 2): maps v3 catalog phrases to codes using only the A07/A08 catalogs read now, through the normal policy
     * path (CATALOG scope; admission, budget, de-duplication), in a ledger at the revision the updated criteria will have.
     * <ol>
     *   <li>exact equality of {@link VietnameseParser#normalize} forms of phrase and label: one code → applied as stated;
     *       several → asked with the candidates;</li>
     *   <li>no exact label: one {@link CatalogChoice} model call picks a code of that catalog, held as MODEL_PROPOSED until
     *       the user confirms it (/confirmations FILTERS); "none", or a failed/malformed choice, asks with catalog options;</li>
     *   <li>a catalog READ failure applies nothing and says the catalog could not be read (never "no such amenity").</li>
     * </ol>
     */
    private CatalogStep mapCatalog(ExtractionValidator.Outcome outcome, SearchCriteriaState criteria, TurnBudget budget) {
        long revision = criteria.revision() + 1;
        var probe = new SearchCriteriaState(Map.of(), revision);
        var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.CATALOG, null, null);
        var ledger = new EvidenceLedger(List.of(), revision, "nlu-catalog-" + UUID.randomUUID(), clock);
        var offered = EnumSet.noneOf(ToolId.class);
        if (!outcome.accommodationTypes().isEmpty()) offered.add(ToolId.A07);
        if (!outcome.amenities().isEmpty()) offered.add(ToolId.A08);
        var outcomes = policy.executeRound(planner.proposals(offered, scope, probe), Set.copyOf(offered), scope, probe, ledger, budget, new HashSet<>());
        recordOutcomes(outcomes);
        var records = ledger.current().stream().filter(r -> offered.contains(r.toolId())).toList();
        if (outcomes.size() != offered.size() || outcomes.stream().anyMatch(o -> !o.category().equals("VERIFIED")) || records.size() != offered.size()) {
            hybridOutcome("CATALOG_UNAVAILABLE");
            return new CatalogStep(Map.of(), new GroundingGate.Answer("READ_UNAVAILABLE", CATALOG_UNAVAILABLE, List.of()), List.of(), Map.of());
        }
        var catalogs = new EnumMap<CatalogChoice.Kind, Map<String, String>>(CatalogChoice.Kind.class);
        for (var record : records) {
            var kind = record.toolId() == ToolId.A07 ? CatalogChoice.Kind.TYPE : CatalogChoice.Kind.AMENITY;
            var entries = new LinkedHashMap<String, String>();
            for (var item : record.facts().path(kind == CatalogChoice.Kind.TYPE ? "types" : "amenities")) entries.put(item.path("code").asText(), item.path("label").asText());
            catalogs.put(kind, entries);
        }
        var phrases = new ArrayList<CatalogChoice.Phrase>();
        outcome.accommodationTypes().forEach(p -> phrases.add(new CatalogChoice.Phrase(CatalogChoice.Kind.TYPE, p)));
        outcome.amenities().forEach(p -> phrases.add(new CatalogChoice.Phrase(CatalogChoice.Kind.AMENITY, p)));
        var exact = new LinkedHashMap<CatalogChoice.Phrase, String>(); var unresolved = new ArrayList<CatalogChoice.Phrase>();
        var questions = new ArrayList<String>();
        for (var phrase : phrases) {
            String wanted = VietnameseParser.normalize(phrase.text());
            var codes = catalogs.get(phrase.kind()).entrySet().stream().filter(e -> VietnameseParser.normalize(e.getValue()).equals(wanted)).map(Map.Entry::getKey).toList();
            if (codes.size() == 1) exact.put(phrase, codes.getFirst());
            else if (codes.isEmpty()) unresolved.add(phrase);
            else questions.add("\"" + phrase.text() + "\" khớp nhiều mục: " + labels(catalogs.get(phrase.kind()), codes));
        }
        boolean ambiguous = !questions.isEmpty();
        var proposed = new LinkedHashMap<CatalogChoice.Phrase, String>(); var wishes = new ArrayList<String>();
        if (questions.isEmpty() && !unresolved.isEmpty()) {
            List<CatalogChoice.Choice> choices = null;
            ModelAnswer answer = null;
            try {
                budget.reserveModel();
                answer = generate(CatalogChoice.request(unresolved, catalogs), budget);
                budget.check();
                var response = answer.response();
                if (response != null && response.aiMessage() != null && !response.aiMessage().hasToolExecutionRequests() && response.aiMessage().text() != null)
                    choices = CatalogChoice.parse(response.aiMessage().text(), unresolved, catalogs);
            } catch (ProviderException | IllegalArgumentException failed) { choices = null; }
            catch (TurnBudget.Stop stop) { if (!stop.category().equals("MODEL_BUDGET")) throw stop; }
            finally { if (answer != null) log(answer, budget, choices == null ? "UNUSABLE" : "ACCEPTED", null); }
            if (choices == null) {
                // Phase 10 PR A (HOLD5-058 review): a failed, timed-out or malformed choice is a dependency failure, never
                // evidence that the catalog lacks the entry. Nothing of the turn is applied; the catalog labels read now stay.
                hybridOutcome("CATALOG_CHOICE_FAILED");
                var quoted = unresolved.stream().map(p -> "\"" + p.text() + "\"").toList();
                return new CatalogStep(Map.of(), new GroundingGate.Answer("NLU_CLARIFICATION",
                        catalogQuestion(CATALOG_CHOICE_FAILED_PREFIX + " " + String.join(", ", quoted) + " lúc này", catalogs,
                                " Bạn thử lại sau hoặc chọn một mục có trong danh mục nhé."), List.of()), List.of(), Map.of());
            }
            for (var phrase : unresolved) {
                var choice = choices.stream().filter(c -> c.phrase().equals(phrase)).findFirst().map(CatalogChoice.Choice::code).orElse(null);
                if (choice != null) proposed.put(phrase, choice);
                else if (preferenceSearch && phrase.kind() == CatalogChoice.Kind.AMENITY && ExtractionValidator.wish(phrase.text(), "")) wishes.add(phrase.text());
                else questions.add((phrase.kind() == CatalogChoice.Kind.TYPE ? "Danh mục không có loại hình \"" : "Danh mục không có tiện ích \"") + phrase.text() + "\"");
            }
        }
        if (!questions.isEmpty()) {
            hybridOutcome("CATALOG_ASKED");
            return new CatalogStep(Map.of(), new GroundingGate.Answer("NLU_CLARIFICATION",
                    catalogQuestion(String.join("; ", questions), catalogs, " Bạn chọn mục có trong danh mục hoặc bỏ tiêu chí này nhé."), List.of()), List.of(), Map.of(), wishes, !ambiguous);
        }
        var patch = new HashMap<String, SearchCriteriaState.Slot>();
        var labels = new HashMap<String, String>();
        for (var kind : CatalogChoice.Kind.values()) {
            String field = kind == CatalogChoice.Kind.TYPE ? "accommodationTypes" : "amenityCodes";
            var codes = new LinkedHashSet<String>();
            // "thêm hồ bơi": a REFINE adds to the confirmed codes of that field; otherwise the stated codes replace them.
            var current = criteria.confirmed(field);
            boolean refine = outcome.intent() == HybridExtraction.Intent.REFINE;
            boolean any = phrases.stream().anyMatch(p -> p.kind() == kind);
            if (!any) continue;
            if (refine && current != null) current.forEach(c -> codes.add(c.asText()));
            boolean inferred = false;
            for (var phrase : phrases) {
                if (phrase.kind() != kind || wishes.contains(phrase.text())) continue;
                if (exact.containsKey(phrase)) codes.add(exact.get(phrase));
                else { codes.add(proposed.get(phrase)); inferred = true; }
            }
            if (codes.isEmpty()) continue;
            var array = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode(); codes.forEach(array::add);
            patch.put(field, new SearchCriteriaState.Slot(array, inferred ? SearchCriteriaState.Origin.MODEL_PROPOSED : SearchCriteriaState.Origin.USER_PROVIDED));
            for (String code : codes) labels.put(code, catalogs.get(kind).getOrDefault(code, code));
        }
        hybridOutcome(proposed.isEmpty() ? "CATALOG_EXACT" : "CATALOG_PROPOSED");
        return new CatalogStep(patch, null, records, labels, wishes, false);
    }
    /** First words of the answer when the code-choice call failed: it says nothing about what the catalog holds. */
    static final String CATALOG_CHOICE_FAILED_PREFIX = "Mình chưa chọn được mục danh mục cho";
    /** "<lead>. Chưa áp dụng thay đổi nào." + the catalog labels read this turn + the closing line. */
    private static String catalogQuestion(String lead, Map<CatalogChoice.Kind, Map<String, String>> catalogs, String closing) {
        var text = new StringBuilder(lead).append(". Chưa áp dụng thay đổi nào.");
        if (catalogs.containsKey(CatalogChoice.Kind.TYPE)) text.append(" Loại hình hiện có: ").append(labels(catalogs.get(CatalogChoice.Kind.TYPE), null)).append('.');
        if (catalogs.containsKey(CatalogChoice.Kind.AMENITY)) text.append(" Một số tiện ích có sẵn: ").append(labels(catalogs.get(CatalogChoice.Kind.AMENITY), null)).append('.');
        return text.append(closing).toString();
    }
    /** Up to eight catalog labels (all when {@code codes} is null), catalog order. */
    private static String labels(Map<String, String> catalog, List<String> codes) {
        var out = new ArrayList<String>();
        for (var e : catalog.entrySet()) if (codes == null || codes.contains(e.getKey())) { if (out.size() == 8) { out.add("…"); break; } out.add(e.getValue()); }
        return String.join(", ", out);
    }
    /** A MODEL_PROPOSED catalog filter that the updated criteria would still hold. */
    private boolean heldFilters(SearchCriteriaState previous, Map<String, SearchCriteriaState.Slot> patch) {
        SearchCriteriaState next;
        try { next = previous.update(patch, clock); } catch (RuntimeException invalid) { return false; }
        return proposed(next, "accommodationTypes") || proposed(next, "amenityCodes");
    }
    static final String OTHER_DATE_QUESTION = "Câu này có ngày hoặc con số mình chưa áp dụng được; chưa áp dụng thay đổi nào. "
            + "Bạn ghi rõ ngày nhận và trả phòng (ví dụ \"20/4/2027 đến 22/4/2027\") hoặc giá trị cần tìm nhé.";
    private static final List<String> OCCUPANCY_GROUP = List.of("adults", "children", "rooms");
    private static final List<String> STAY_GROUP = List.of("checkIn", "checkOut");
    private static boolean proposed(SearchCriteriaState criteria, String key) {
        var slot = criteria.slots().get(key);
        return slot != null && slot.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED;
    }
    /**
     * A partial occupancy or stay proposal is held in criteria (never READ). When this turn edits the same group without
     * restating a proposed member, that member is carried unchanged (still MODEL_PROPOSED) instead of being removed by
     * the whole-group replacement in {@link SearchCriteriaState#update}. A member the user restates wins.
     */
    static VietnameseContextResolver.Resolution carryProposals(SearchCriteriaState criteria, VietnameseContextResolver.Resolution resolved) {
        if (resolved.clarification() != null || resolved.reset() || resolved.patch().isEmpty()) return resolved;
        var patch = new HashMap<>(resolved.patch());
        for (var group : List.of(OCCUPANCY_GROUP, STAY_GROUP)) {
            if (group.stream().noneMatch(patch::containsKey)) continue;
            for (String key : group) if (!patch.containsKey(key) && proposed(criteria, key)) patch.put(key, criteria.slots().get(key));
        }
        if (patch.equals(resolved.patch())) return resolved;
        return new VietnameseContextResolver.Resolution(patch, false, resolved.automaticBrowse(), resolved.selectedIntent(),
                resolved.hotelOrdinal(), resolved.comparison(), null, resolved.retainSelection());
    }
    /**
     * When this turn's patch holds a proposal: a complete one gets NEED_CONFIRMATION (the view then offers its CONFIRM_*
     * action); an incomplete one keeps what was understood and asks exactly for the missing part. Never a confirmation
     * status without a matching confirmation action. Invalid criteria are left to the normal validator answer.
     */
    private GroundingGate.Answer proposalAnswer(SearchCriteriaState previous, VietnameseContextResolver.Resolution resolved) {
        return proposalAnswer(previous, resolved, Map.of());
    }
    private GroundingGate.Answer proposalAnswer(SearchCriteriaState previous, VietnameseContextResolver.Resolution resolved, Map<String, String> catalogLabels) {
        if (resolved.clarification() != null || resolved.patch().values().stream().noneMatch(s -> s != null && s.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED))
            return null;
        SearchCriteriaState next;
        try { next = previous.update(resolved.patch(), clock); } catch (RuntimeException invalid) { return null; }
        boolean occupancy = OCCUPANCY_GROUP.stream().anyMatch(k -> proposed(next, k));
        boolean stay = STAY_GROUP.stream().anyMatch(k -> proposed(next, k));
        var missingGroup = occupancy ? OCCUPANCY_GROUP.stream().filter(k -> !next.slots().containsKey(k)).toList() : List.<String>of();
        boolean missingIn = stay && !next.slots().containsKey("checkIn"), missingOut = stay && !next.slots().containsKey("checkOut");
        var parts = understood(next, catalogLabels);
        String held = "Mình hiểu: " + String.join("; ", parts) + ". Đây là giá trị suy luận, chưa dùng để tìm kiếm";
        if (missingIn || missingOut) {
            String question = missingOut ? "Bạn ở mấy đêm hoặc trả phòng ngày nào?" : "Bạn nhận phòng ngày nào?";
            if (!missingGroup.isEmpty()) question += " " + occupancyQuestion(missingGroup);
            return new GroundingGate.Answer("NEED_DATES", held + ". " + question, List.of());
        }
        if (!missingGroup.isEmpty()) return new GroundingGate.Answer("NEED_OCCUPANCY", held + ". " + occupancyQuestion(missingGroup), List.of());
        return new GroundingGate.Answer("NEED_CONFIRMATION", held + "; bạn xác nhận hoặc nhập lại cho chính xác.", List.of());
    }
    private static String occupancyQuestion(List<String> missing) {
        boolean rooms = missing.contains("rooms"), children = missing.contains("children"), adults = missing.contains("adults");
        if (adults) return "Bạn đi bao nhiêu người lớn, mấy phòng, có trẻ em không?";
        if (rooms && children) return "Bạn đi mấy phòng, có trẻ em không?";
        return rooms ? "Bạn đi mấy phòng?" : "Có trẻ em đi cùng không?";
    }
    private record Located(String name, GroundingGate.Answer answer) {}
    /**
     * A06 resolve_locations through the normal policy path (admission, matching, HTTP/proposal/round budget), in a
     * throw-away ledger: one result is used; several or none ask the user; a READ failure is a typed error, never a guess.
     */
    private Located resolveDestination(String query, TurnBudget budget) {
        var probe = SearchCriteriaState.empty().update(Map.of("cityName", new SearchCriteriaState.Slot(
                com.fasterxml.jackson.databind.node.TextNode.valueOf(query), SearchCriteriaState.Origin.USER_PROVIDED)), clock);
        var scope = new PolicyExecutor.Scope(PolicyExecutor.Intent.LOCATIONS, null, null);
        var ledger = new EvidenceLedger(List.of(), probe.revision(), "nlu-" + UUID.randomUUID(), clock);
        var offered = Set.of(ToolId.A06);
        var outcomes = policy.executeRound(planner.proposals(offered, scope, probe), offered, scope, probe, ledger, budget, new HashSet<>());
        recordOutcomes(outcomes);
        var record = ledger.current().stream().filter(r -> r.toolId() == ToolId.A06).findFirst();
        if (outcomes.size() != 1 || !outcomes.getFirst().category().equals("VERIFIED") || record.isEmpty()) {
            hybridOutcome("DESTINATION_UNAVAILABLE");
            throw new EarlyAnswer(grounding.safe("READ_UNAVAILABLE"));
        }
        var facts = record.get().facts(); var locations = facts.path("locations");
        if (locations.size() == 1 && !facts.path("hasMore").asBoolean()) { hybridOutcome("DESTINATION_RESOLVED"); return new Located(locations.get(0).path("name").asText(), null); }
        if (locations.isEmpty()) {
            hybridOutcome("DESTINATION_NOT_FOUND");
            return new Located(null, new GroundingGate.Answer("NLU_CLARIFICATION",
                    "Không tìm thấy địa điểm phù hợp trong danh mục; chưa áp dụng điểm đến. Bạn kiểm tra lại tên tỉnh/thành phố cần tìm.", List.of()));
        }
        hybridOutcome("DESTINATION_AMBIGUOUS");
        var names = new ArrayList<String>();
        for (var location : locations) {
            if (names.size() == 5) break;
            String parent = location.path("parentName").isTextual() ? " (" + location.path("parentName").asText() + ")" : "";
            names.add(location.path("name").asText() + parent);
        }
        return new Located(null, new GroundingGate.Answer("NLU_CLARIFICATION", "Có nhiều địa điểm khớp: " + String.join(", ", names)
                + (facts.path("hasMore").asBoolean() ? " và địa điểm khác" : "") + ". Bạn ghi rõ tỉnh/thành phố cần tìm; chưa áp dụng điểm đến.", List.of()));
    }
    private static GroundingGate.Answer unsupported(List<HybridExtraction.UnsupportedCategory> categories) {
        var labels = categories.stream().map(c -> switch (c) {
            case AMENITY -> "tiện ích"; case DISTANCE -> "khoảng cách/vị trí"; case SORT -> "sắp xếp";
            case WRITE_ACTION -> "đặt, hủy hoặc thanh toán"; case EXISTING_BOOKING -> "thao tác trên đặt phòng đã có"; case OTHER -> "tiêu chí khác";
        }).distinct().toList();
        return new GroundingGate.Answer("UNSUPPORTED", "Mình chưa hỗ trợ " + String.join(", ", labels)
                + "; chưa áp dụng thay đổi nào. Bạn bỏ tiêu chí đó hoặc nêu địa điểm, ngày, số khách và giá để tìm tiếp.", List.of());
    }
    private static final java.time.format.DateTimeFormatter DAY = java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu");
    /** Server-computed values only (code-resolved dates, A06 name, code-parsed counts); never model prose. */
    private static List<String> understood(SearchCriteriaState criteria, Map<String, String> catalogLabels) {
        var parts = new ArrayList<String>(); var slots = criteria.slots();
        for (var field : List.of("accommodationTypes", "amenityCodes")) if (proposed(criteria, field)) {
            var names = new ArrayList<String>();
            for (var code : slots.get(field).value()) names.add(catalogLabels.getOrDefault(code.asText(), code.asText()) + " (" + code.asText() + ")");
            parts.add((field.equals("accommodationTypes") ? "loại hình " : "tiện ích ") + String.join(", ", names));
        }
        if (proposed(criteria, "checkIn") || proposed(criteria, "checkOut")) {
            var stay = new ArrayList<String>();
            if (slots.containsKey("checkIn")) stay.add("nhận phòng " + LocalDate.parse(slots.get("checkIn").value().asText()).format(DAY));
            if (slots.containsKey("checkOut")) stay.add("trả phòng " + LocalDate.parse(slots.get("checkOut").value().asText()).format(DAY));
            parts.add(String.join(", ", stay));
        }
        if (proposed(criteria, "cityName")) parts.add("điểm đến " + slots.get("cityName").value().asText());
        if (OCCUPANCY_GROUP.stream().anyMatch(k -> proposed(criteria, k))) {
            var group = new ArrayList<String>();
            if (slots.containsKey("adults")) group.add(slots.get("adults").value().asInt() + " người lớn");
            if (slots.containsKey("children")) group.add(slots.get("children").value().asInt() + " trẻ em");
            if (slots.containsKey("rooms")) group.add(slots.get("rooms").value().asInt() + " phòng");
            parts.add(String.join(", ", group));
        }
        return parts;
    }
    private TurnPlan utteranceNlu(TurnPlan plan, TurnBudget budget) {
        var request = plan.request();
        GroundingGate.Answer nluClarification = null;
        boolean automaticBrowse;
        budget.check();
        try {
            String utterance = request.message();
            boolean comparing = ComparisonRouting.candidate(utterance);
            if (comparing) {
                var safety = PARSER.extract(utterance, clock);
                if (safety.intent() == ExtractionProposal.Intent.UNSUPPORTED
                        || safety.intent() == ExtractionProposal.Intent.UNVERIFIABLE) {
                    nluClarification = new GroundingGate.Answer(safety.intent() == ExtractionProposal.Intent.UNSUPPORTED
                            ? "UNSUPPORTED" : "UNVERIFIED_CLAIM", safety.clarification(), List.of());
                }
            }
            if (comparing) {
                // Phase 10 contract C1: the comparison grammar is retired; this internal path asks (no model compare here).
                if (nluClarification == null) nluClarification = new GroundingGate.Answer("NLU_CLARIFICATION",
                        "Bạn chọn đúng hai khách sạn từ kết quả vừa xem và nêu giá hoặc đánh giá cần so sánh; tiêu chí khác chưa được xác minh.", List.of());
            }
            automaticBrowse = !comparing && ReadIntentRouting.automaticBrowseCandidate(utterance);
            var proposal = !comparing ? PARSER.extract(utterance, clock)
                    : new ExtractionProposal(ExtractionProposal.Intent.CLARIFY, Map.of(), null);
            budget.check();
            if (proposal.clarification() != null)
                nluClarification = new GroundingGate.Answer(proposal.intent() == ExtractionProposal.Intent.UNSUPPORTED
                        ? "UNSUPPORTED" : proposal.intent() == ExtractionProposal.Intent.UNVERIFIABLE
                        ? "UNVERIFIED_CLAIM" : "NLU_CLARIFICATION", proposal.clarification(), List.of());
            var intent = proposal.intent() == ExtractionProposal.Intent.BROWSE
                    ? PolicyExecutor.Intent.BROWSE : PolicyExecutor.Intent.SEARCH;
            var targetScope = new PolicyExecutor.Scope(intent, null, null);
            var next = new Request(request.conversationId(), request.expectedRevision(), "Yêu cầu READ tiếng Việt",
                    targetScope, proposal.patch(true), request.cancelled());
            return new TurnPlan(next, nluClarification, null, automaticBrowse, false, false, null, false);
        } catch (IllegalArgumentException | DateTimeException invalid) {
            throw new EarlyAnswer(grounding.safe("INVALID_NLU"));
        }
    }
    /** Applies the NLU patch through the criteria validator, then the BROWSE/SEARCH scope adjustments. */
    private CriteriaStep applyCriteria(TurnPlan plan, NluMode mode, ConversationState previous) {
        boolean vietnamese = mode != NluMode.NONE;
        var request = plan.request(); var nluClarification = plan.clarification();
        SearchCriteriaState criteria;
        try { criteria = previous.criteria().update(request.criteriaPatch(), clock); }
        catch (RuntimeException invalid) { throw new EarlyAnswer(grounding.invalidCriteria(invalid)); }
        if (vietnamese && request.scope().intent() == PolicyExecutor.Intent.BROWSE
                && STAY_AND_GROUP.stream().anyMatch(k -> criteria.confirmed(k) != null))
            request = new Request(request.conversationId(), request.expectedRevision(), request.message(),
                    new PolicyExecutor.Scope(PolicyExecutor.Intent.SEARCH, null, null), request.criteriaPatch(), request.cancelled());
        // Wishes are answered with a list right away, as a plain destination is; dates and guests can follow. Held wishes alone never
        // turn a message that changes nothing into a new list while a hotel is selected.
        boolean preferences = criteria.hasPreferences()
                && !(criteria.revision() == previous.criteria().revision() && selectionCurrent(previous)) && request.scope().intent() == PolicyExecutor.Intent.SEARCH
                && plan.comparison() == null && !plan.contextReset();
        if ((plan.automaticBrowse() && criteria.hasDestination() || preferences) && nluClarification == null
                && criteria.confirmed("hotelName") == null
                && STAY_AND_GROUP.stream().noneMatch(k -> criteria.confirmed(k) != null))
            request = new Request(request.conversationId(), request.expectedRevision(), request.message(),
                    new PolicyExecutor.Scope(PolicyExecutor.Intent.BROWSE, null, null), request.criteriaPatch(), request.cancelled());
        return new CriteriaStep(criteria, plan.with(request, nluClarification));
    }
    /**
     * READ phase: clarification/comparison short-circuits, then application-planned READ rounds and application evidence
     * selection, then post-READ checks. The model is never consulted for READ tool choice, arguments or evidence.
     */
    private ReadOutcome executeReads(TurnPlan plan, SearchCriteriaState criteria, ConversationState previous, String requestId, TurnBudget budget) {
        var request = plan.request();
        var seeded = new ArrayList<>(previous.evidence());
        // Phase 7: catalog records this turn already fetched for its own (final) criteria revision during NLU mapping.
        for (var record : plan.catalog()) if (record.criteriaRevision() == criteria.revision()) seeded.add(record);
        var evidence = new EvidenceLedger(seeded, criteria.revision(), requestId, clock);
        var history = new ArrayList<>(previous.recentMessages()); history.add(new ConversationState.Message(true, request.message()));
        trim(history);
        var executed = new HashSet<String>();
        var observations = new ArrayList<PolicyExecutor.Outcome>();
        var attempted = EnumSet.noneOf(ToolId.class);
        GroundingGate.Answer answer;
        boolean completed = false;
        try {
            while (true) {
                budget.check();
                if (plan.clarification() != null) { answer = plan.clarification(); completed = true; break; }
                if (plan.comparison() != null) {
                    var identities = previous.resultSet() == null ? List.<ResultSetReferences.Identity>of()
                            : previous.resultSet().resolve(previous, clock, plan.comparison().ordinals());
                    if (identities.isEmpty()) answer = new GroundingGate.Answer("SELECTION_REQUIRED",
                            "Không xác minh được hai lựa chọn còn hiệu lực; bạn tìm lại hoặc chọn lại hai khách sạn.", List.of());
                    else answer = freshComparison(identities, criteria, evidence, budget, executed, observations);
                    completed = true; break;
                }
                var offered = policy.exposed(request.scope(), criteria, evidence);
                if ((request.scope().intent() == PolicyExecutor.Intent.SEARCH || request.scope().intent() == PolicyExecutor.Intent.AVAILABILITY) && offered.isEmpty()) {
                    answer = request.scope().intent() == PolicyExecutor.Intent.AVAILABILITY && request.scope().roomTypeId() != null
                            ? grounding.stayClarification(criteria)
                            : grounding.clarification(criteria); completed = true; break;
                }
                // Application-planned READ round over the newly offered tools (A07/A08 -> A01, A04 -> A05);
                // same admission, matching, de-duplication and budgets. A tool is attempted at most once per turn.
                var pending = EnumSet.noneOf(ToolId.class); pending.addAll(offered); pending.removeAll(attempted);
                attempted.addAll(pending);
                // Every user message/selection READs the asked entity afresh: evidence of an earlier turn is never
                // reused in place of a dispatch, even while still CURRENT. Only the catalog (A07/A08) is carried over,
                // because PolicyExecutor.exposed() stops offering it while it is current (baseline behaviour).
                var proposals = planner.proposals(pending, request.scope(), criteria);
                if (proposals.isEmpty()) { answer = grounding.fromEvidence(evidence, criteria, request.scope()); completed = true; break; }
                var planned = Set.copyOf(pending);
                boolean bindHotel = plan.selectContextHotel() && request.scope().intent() != PolicyExecutor.Intent.DETAIL;
                var outcomes = bindHotel
                        ? policy.executeCardRound(proposals, planned, request.scope(), criteria, evidence, budget, executed)
                        : policy.executeRound(proposals, planned, request.scope(), criteria, evidence, budget, executed);
                observations.addAll(outcomes);
                recordOutcomes(outcomes);
            }
        } catch (TurnBudget.Stop stopped) { answer = grounding.safe(stopped.category()); }
        catch (ProviderException failure) { answer = grounding.safe("MODEL_" + failure.category().name()); }
        catch (RuntimeException failure) { answer = grounding.safe("INTERNAL_FAILURE"); }
        finally { budget.cancelCalls(); }
        if (plan.selectContextHotel() && request.scope().intent() == PolicyExecutor.Intent.ROOMS && answer.category().equals("GROUNDED"))
            answer = new GroundingGate.Answer(answer.category(), "Đây là danh sách loại phòng. Mình chưa kiểm tra phòng trống theo ngày. "
                    + answer.message(), answer.facts());
        // A recheck answers availability only from this turn's A05 at the new revision; never room facts alone.
        if (plan.recheck() && answer.category().equals("GROUNDED") && answer.facts().stream().noneMatch(f -> f.toolId() == ToolId.A05))
            answer = grounding.safe(observations.stream().anyMatch(o -> o.error() != null) ? "READ_UNAVAILABLE" : "INSUFFICIENT_EVIDENCE");
        if (answer.facts().isEmpty() && !answer.category().equals("GROUNDING_REJECTED")
                && observations.stream().anyMatch(o -> o.error() != null)) answer = grounding.safe("READ_UNAVAILABLE");
        return new ReadOutcome(answer, completed, evidence, observations, history);
    }
    private void recordOutcomes(List<PolicyExecutor.Outcome> outcomes) {
        for (var outcome : outcomes) {
            meters.counter("agent.tool.outcomes", "category", outcome.category()).increment();
            if (outcome.category().equals("BACKEND_TIMEOUT")) meters.counter("agent.tool.timeouts").increment();
        }
    }
    /** Next conversation state; explicit updates and evidence invalidations survive failures, new evidence only on completion. */
    private ConversationState buildNextState(ConversationState previous, TurnPlan plan, SearchCriteriaState criteria, ReadOutcome read, boolean context,
                                             String typed, boolean withholdQuestion, boolean withholdAnswer) {
        var answer = read.answer(); var evidence = read.evidence(); var observations = read.observations(); boolean completed = read.completed();
        var comparison = plan.comparison(); boolean contextReset = plan.contextReset();
        // Phase 9C decision: a typed message keeps its sentence with phone numbers and e-mail addresses masked (masked at
        // the entry point, never the raw form; only those two are masked); a button/UI turn keeps the fixed intent label.
        var history = new ArrayList<>(read.history());
        history.set(history.size() - 1, new ConversationState.Message(true,
                typed != null ? typed : "Yêu cầu READ: " + plan.request().scope().intent().name(), withholdQuestion));
        history.add(new ConversationState.Message(false, answer.message(), withholdAnswer)); trim(history);
        long nextRevision = previous.revision() + 1;
        SelectedTarget nextSelection = !contextReset && criteria.revision() == previous.criteria().revision() ? previous.selection()
                : !contextReset && plan.retainedSelection() != null && plan.retainedSelection().criteriaRevision() == criteria.revision() ? plan.retainedSelection() : null;
        if (plan.boundSelection() != null && criteria.revision() == previous.criteria().revision() && !contextReset) nextSelection = plan.boundSelection();
        if (plan.selectContextHotel() && completed && answer.category().equals("GROUNDED")
                && observations.stream().allMatch(o -> o.error() == null && o.evidenceId() != null)) {
            var binding = new ConversationState(previous.conversationId(), nextRevision, previous.totalMessages(), List.of(),
                    criteria, evidence.snapshot(), clock.instant(), previous.expiresAt());
            for (var outcome : observations) {
                var fact = evidence.find(outcome.evidenceId()).orElse(null);
                if (fact != null && fact.toolId() == ToolId.A02 && fact.facts().path("hotelId").asText().equals(plan.request().scope().hotelId()))
                    nextSelection = SelectedTarget.bind(binding, fact.id(), SelectedTarget.Type.HOTEL, 0, clock);
            }
        }
        return new ConversationState(previous.conversationId(), nextRevision, previous.totalMessages() + 2, history, criteria,
                completed ? evidence.snapshot() : previous.evidence().stream().filter(evidence.snapshot()::contains).toList(), clock.instant(), previous.expiresAt(),
                nextSelection,
                contextReset ? null : comparison != null ? observations.stream().anyMatch(o -> o.error() == ResponseSemantics.ErrorCode.NOT_PUBLIC_OR_MISSING
                        || o.error() == ResponseSemantics.ErrorCode.APPROVAL_REQUIRED) ? null : previous.resultSet()
                        : completed && answer.category().equals("GROUNDED")
                        && answer.facts().stream().anyMatch(f -> f.toolId() == ToolId.A01)
                        ? ResultSetReferences.fromAnswer(previous.conversationId(), criteria, evidence, answer, clock)
                        : criteria.revision() == previous.criteria().revision() ? previous.resultSet() : null,
                previous.confirmationEvents(), previous.lastConfirmationAt(), context
                        ? PendingClarification.next(previous.conversationId(), nextRevision, criteria,
                            contextReset ? "NEED_DESTINATION" : answer.category()) : null, previous.personal(), previous.itinerary());
    }
    private void trim(List<ConversationState.Message> messages) { while (messages.size() > 8) messages.removeFirst(); }
    private GroundingGate.Answer freshComparison(List<ResultSetReferences.Identity> identities, SearchCriteriaState criteria,
            EvidenceLedger evidence, TurnBudget budget, Set<String> executed, List<PolicyExecutor.Outcome> observations) {
        boolean undated = criteria.confirmed("checkIn") == null && criteria.confirmed("checkOut") == null;
        if (!undated && (!criteria.hasDates() || !criteria.hasOccupancy())) return grounding.clarification(criteria);
        if (undated && List.of("adults", "children", "rooms").stream().anyMatch(k -> criteria.confirmed(k) != null))
            return grounding.clarification(criteria);
        var scope = new PolicyExecutor.Scope(undated ? PolicyExecutor.Intent.BROWSE : PolicyExecutor.Intent.SEARCH, null, null);
        var offered = policy.exposed(scope, criteria, evidence);
        if (!offered.equals(Set.of(ToolId.A01))) return grounding.safe("INSUFFICIENT_EVIDENCE");
        var proposal = dev.langchain4j.agent.tool.ToolExecutionRequest.builder().id(UUID.randomUUID().toString())
                .name(ToolId.A01.toolName()).arguments(criteria.searchArguments().toString()).build();
        var search = policy.executeRound(List.of(proposal), offered, scope, criteria, evidence, budget, executed);
        observations.addAll(search);
        var details = policy.refreshComparisonDetails(identities, criteria, evidence, budget, executed);
        observations.addAll(details);
        return grounding.comparison(identities, search.getFirst(), details, evidence, criteria);
    }
    /** A provider answer with what its log line needs; the text itself is never logged. */
    private record ModelAnswer(ChatResponse response, int attempt, long nanos) {}
    /**
     * One reserved model call. HTTP 503 alone (never 429, another status, a timeout, a malformed answer or a safety refusal) is
     * sent once more per turn, after a short wait and inside the turn's remaining time; the daily quota counts both requests.
     * A failed attempt is logged here, an answered one by the caller, which knows the validator's code.
     */
    private ModelAnswer generate(ChatRequest request, TurnBudget budget) {
        try { return attempt(request, budget, 1); }
        catch (ProviderException failure) {
            if (!retryUnavailable || failure.category() != ProviderException.Category.UNAVAILABLE || failure.httpStatus() != 503
                    || !budget.reserveRetry(RETRY_WAIT.toNanos())) throw failure;
            meters.counter("agent.model.retries").increment();
            pause(budget);
            try { return attempt(request, budget, 2); }
            // Refused before the wire (no quota left today or this minute): the turn failed because of the 503.
            catch (ProviderException second) { throw second.category() == ProviderException.Category.BUDGET_EXCEEDED ? failure : second; }
        }
    }
    /** Waits in short steps so a cancellation or the turn deadline ends it at once. */
    private static void pause(TurnBudget budget) {
        long until = System.nanoTime() + RETRY_WAIT.toNanos();
        try { for (budget.check(); System.nanoTime() < until; budget.check()) Thread.sleep(20); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new TurnBudget.Stop("CANCELLED"); }
    }
    private ModelAnswer attempt(ChatRequest request, TurnBudget budget, int attempt) { return attempt(request, budget, attempt, budget.modelTimeout()); }
    private ModelAnswer attempt(ChatRequest request, TurnBudget budget, int attempt, Duration timeout) {
        long started = System.nanoTime();
        try { return new ModelAnswer(exchange(request, budget, timeout), attempt, System.nanoTime() - started); }
        catch (ProviderException failure) { log(budget, attempt, "FAILED", failure.httpStatus(), failure.category().name(), null, System.nanoTime() - started); throw failure; }
        catch (TurnBudget.Stop stop) { log(budget, attempt, "STOPPED", 0, stop.category(), null, System.nanoTime() - started); throw stop; }
    }
    private void log(ModelAnswer answer, TurnBudget budget, String result, String code) {
        log(budget, answer.attempt(), result, 200, null, code, answer.nanos());
    }
    /** Codes and numbers only: no sentence, no model text, no criteria value, no key. */
    private void log(TurnBudget budget, int attempt, String result, int http, String error, String code, long nanos) {
        LOG.atLevel(error == null ? org.slf4j.event.Level.INFO : org.slf4j.event.Level.WARN).log(
                "agent_model_call requestId={} attempt={} result={} http={} error={} validator={} ms={}", publicId(budget.requestId()), attempt, result,
                http == 0 ? "-" : http, error == null ? "-" : error, code == null ? "-" : code, TimeUnit.NANOSECONDS.toMillis(nanos));
    }
    /** The id the turn's result carries: the trace id when there is one. */
    private String publicId(String id) { return tracer != null && tracer.currentSpan() != null ? tracer.currentSpan().context().traceId() : id; }
    private ChatResponse exchange(ChatRequest request, TurnBudget budget, Duration timeout) {
        var control = new LlmProviderAdapter.CallControl(timeout);
        Future<ChatResponse> future = null; long deadline = System.nanoTime() + timeout.toNanos();
        try {
            Callable<ChatResponse> call = () -> provider.generate(request, control);
            future = models.submit(tracer == null ? call : tracer.currentTraceContext().wrap(call));
            while (true) {
                budget.check(); long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw new ProviderException(ProviderException.Category.TIMEOUT);
                try { var response = future.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(20)), TimeUnit.NANOSECONDS); control.check(); return response; }
                catch (TimeoutException polling) { /* bounded cancellation poll */ }
            }
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new TurnBudget.Stop("CANCELLED"); }
        catch (RejectedExecutionException busy) { throw new ProviderException(ProviderException.Category.UNAVAILABLE); }
        catch (ExecutionException failure) {
            if (failure.getCause() instanceof ProviderException typed) throw typed;
            throw new ProviderException(ProviderException.Category.UNAVAILABLE);
        } finally { control.cancel(); if (future != null && !future.isDone()) future.cancel(true); }
    }
    private Result result(String id, long revision, GroundingGate.Answer answer, TurnBudget budget, int evidenceCount) {
        return result(id, revision, answer, budget, evidenceCount, List.of());
    }
    private Result result(String id, long revision, GroundingGate.Answer answer, TurnBudget budget, int evidenceCount,
                          List<PolicyExecutor.Outcome> outcomes) {
        return result(id, revision, answer, budget, evidenceCount, outcomes, List.of(), List.of());
    }
    private Result result(String id, long revision, GroundingGate.Answer answer, TurnBudget budget, int evidenceCount,
                          List<PolicyExecutor.Outcome> outcomes, List<ReadType> suggestedReads, List<KnowledgeAnswers.Source> sources) {
        var counts = budget.snapshot();
        meters.counter("agent.turns", "category", answer.category()).increment();
        meters.timer("agent.turn.duration").record(Duration.ofNanos(counts.durationNanos()));
        meters.counter("agent.turn.model.requests").increment(counts.modelRequests());
        meters.counter("agent.turn.tool.proposals").increment(counts.toolProposals());
        meters.counter("agent.turn.http.attempts").increment(counts.httpAttempts());
        meters.counter("agent.turn.tool.rounds").increment(counts.toolRounds());
        meters.counter("agent.turn.policy.denials").increment(counts.policyDenials());
        meters.counter("agent.turn.evidence").increment(evidenceCount);
        if (answer.category().contains("TIMEOUT")) meters.counter("agent.turn.timeouts").increment();
        if (answer.category().contains("CANCELLED")) meters.counter("agent.turn.cancellations").increment();
        return new Result(publicId(id), revision, answer, counts, evidenceCount, ResponseSemantics.from(answer, outcomes), suggestedReads, sources);
    }
    @Override public void close() { models.shutdownNow(); if (itinerary != null) itinerary.close(); }
}
