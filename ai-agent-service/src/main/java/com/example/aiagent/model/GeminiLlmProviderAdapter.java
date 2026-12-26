package com.example.aiagent.model;

import com.example.aiagent.config.AgentProperties;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import dev.langchain4j.http.client.*;
import dev.langchain4j.http.client.sse.*;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** One real SDK exchange; fixture grants by default, explicit controlled runtime opt-in otherwise. */
public final class GeminiLlmProviderAdapter implements LlmProviderAdapter, AutoCloseable {
    /** Framing allowance added to the wire bytes when admitting a request (phase 10 step 2). */
    public static final long FRAMING_TOKENS = 1024;
    /** Input-token upper bound used for admission: at most one token per UTF-8 wire byte, plus the framing allowance. */
    public static long admissionBound(long wireBytes) { return wireBytes + FRAMING_TOKENS; }
    /** Phase 10 v4-r4 (decision 2026-12-18): hard cap on the UTF-8 wire body of every request, whatever the token cap. */
    public static final int MAX_WIRE_BYTES = 24_576;
    @FunctionalInterface interface Exchange {
        SuccessfulHttpResponse execute(HttpRequest request, CallControl control, Duration timeout);
    }
    static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(65536).build()).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final AgentProperties agent;
    private final GeminiProperties limits;
    private final MeterRegistry meters;
    private final String apiKey;
    private final Exchange exchange;
    private final GeminiBudget budget;
    private final GeminiSyntheticSmoke.FirstCallPermit firstCall;
    private final GeminiSmokeDiagnostics diagnostics;
    private final GeminiRuntimeAccounting runtime;
    /** Reviewed runtime models; production wiring: the single pinned model. */
    private final java.util.Set<String> runtimeModels;
    /** Allowlist for the opt-in local live-evaluation harness only (test sources); never selectable by configuration. */
    static final java.util.Set<String> EVALUATION_MODELS = java.util.Set.of(GeminiSmokeApproval.MODEL, "gemini-3.1-flash-lite");
    private final ThreadLocal<Grant> grant = new ThreadLocal<>();
    private static final class Grant {
        final ChatRequest request;
        boolean consumed;
        Grant(ChatRequest request) { this.request = request; }
    }
    GeminiLlmProviderAdapter(AgentProperties agent, GeminiProperties limits, MeterRegistry meters, String apiKey) {
        this(agent, limits, meters, apiKey, new GeminiHttpTransport(), GeminiBudget.PROCESS);
    }
    /** Test seam is package-owned; never a public endpoint/configurable transport. */
    GeminiLlmProviderAdapter(AgentProperties agent, GeminiProperties limits, MeterRegistry meters, String apiKey,
                             Exchange exchange, GeminiBudget budget) {
        this(agent, limits, meters, apiKey, exchange, budget, null);
    }
    GeminiLlmProviderAdapter(AgentProperties agent, GeminiProperties limits, MeterRegistry meters, String apiKey,
                             Exchange exchange, GeminiBudget budget, GeminiSyntheticSmoke.FirstCallPermit firstCall) {
        this(agent, limits, meters, apiKey, exchange, budget, firstCall, new GeminiSmokeDiagnostics());
    }
    GeminiLlmProviderAdapter(AgentProperties agent, GeminiProperties limits, MeterRegistry meters, String apiKey,
                             Exchange exchange, GeminiBudget budget, GeminiSyntheticSmoke.FirstCallPermit firstCall, GeminiSmokeDiagnostics diagnostics) {
        this(agent, limits, meters, apiKey, exchange, budget, firstCall, diagnostics, null);
    }
    GeminiLlmProviderAdapter(AgentProperties agent, GeminiProperties limits, MeterRegistry meters, String apiKey,
                             Exchange exchange, GeminiBudget budget, GeminiSyntheticSmoke.FirstCallPermit firstCall,
                             GeminiSmokeDiagnostics diagnostics, GeminiRuntimeAccounting runtime) {
        this(agent, limits, meters, apiKey, exchange, budget, firstCall, diagnostics, runtime, java.util.Set.of(GeminiSmokeApproval.MODEL));
    }
    /**
     * Local live-evaluation seam: identical runtime gates, durable journal and single-attempt transport; the reviewed
     * model may be any of {@link #EVALUATION_MODELS}. Package-private, called only by the opt-in test harness.
     */
    static GeminiLlmProviderAdapter evaluation(AgentProperties agent, GeminiProperties limits, MeterRegistry meters, String apiKey,
                                               Exchange exchange, GeminiRuntimeBudget runtime) {
        return new GeminiLlmProviderAdapter(agent, limits, meters, apiKey, exchange, GeminiBudget.PROCESS, null,
                new GeminiSmokeDiagnostics(), Objects.requireNonNull(runtime), EVALUATION_MODELS);
    }
    private GeminiLlmProviderAdapter(AgentProperties agent, GeminiProperties limits, MeterRegistry meters, String apiKey,
                             Exchange exchange, GeminiBudget budget, GeminiSyntheticSmoke.FirstCallPermit firstCall,
                             GeminiSmokeDiagnostics diagnostics, GeminiRuntimeAccounting runtime, java.util.Set<String> runtimeModels) {
        this.runtimeModels = java.util.Set.copyOf(runtimeModels);
        if (runtime != null) limits.validateRuntime(agent, this.runtimeModels);
        else if (firstCall == null) limits.validate(agent); else firstCall.validate(agent, limits);
        if (apiKey == null || apiKey.isBlank() || apiKey.length() > 256 || apiKey.chars().anyMatch(Character::isWhitespace)
                || apiKey.chars().anyMatch(Character::isISOControl)) throw new ProviderException(ProviderException.Category.CONFIGURATION);
        this.agent = agent; this.limits = limits; this.meters = meters; this.apiKey = apiKey;
        this.exchange = Objects.requireNonNull(exchange); this.budget = budget; this.firstCall = firstCall;
        this.diagnostics = diagnostics;
        this.runtime = runtime;
    }
    /** Only harness can create a grant; one fixed scenario/request per run, no arbitrary prompt argument. */
    ChatResponse fixture(String id, CallControl control) {
        if (firstCall != null) throw new ProviderException(ProviderException.Category.SYNTHETIC_BOUNDARY);
        if (grant.get() != null) throw new ProviderException(ProviderException.Category.SYNTHETIC_BOUNDARY);
        var request = SyntheticGeminiFixtures.request(id);
        grant.set(new Grant(request));
        try { return generate(request, control); } finally { grant.remove(); }
    }
    ChatResponse firstCall(CallControl control) {
        if (firstCall == null || grant.get() != null) throw new ProviderException(ProviderException.Category.SYNTHETIC_BOUNDARY);
        grant.set(new Grant(firstCall.request()));
        try { return generate(firstCall.request(), control); } finally { grant.remove(); }
    }
    @Override public ChatResponse generate(ChatRequest request, CallControl control) {
        if (!agent.enabled()) throw new ProviderException(ProviderException.Category.DISABLED);
        if (runtime != null) limits.validateRuntime(agent, runtimeModels);
        else if (firstCall == null) limits.validate(agent); else firstCall.validate(agent, limits);
        control.check();
        var admitted = grant.get();
        if (runtime == null && (admitted == null || admitted.request != request || admitted.consumed)) {
            meters.counter("agent.gemini.synthetic.denials").increment();
            throw new ProviderException(ProviderException.Category.SYNTHETIC_BOUNDARY);
        }
        if (admitted != null) admitted.consumed = true;
        if (firstCall != null) firstCall.consume(request);
        if (request.responseFormat() != null && request.toolSpecifications() != null && !request.toolSpecifications().isEmpty())
            throw new ProviderException(ProviderException.Category.UNSUPPORTED_PROTOCOL);
        try { if (runtime == null) budget.reserve(limits); }
        catch (ProviderException denied) { meters.counter("agent.gemini.budget.denials").increment(); throw denied; }
        var sample = io.micrometer.core.instrument.Timer.start(meters);
        var transport = new GuardedSdkTransport(control);
        try {
            // Caller cannot override model/output cap; no listener, tools executor, cached content or built-in tools.
            var model = GoogleAiGeminiChatModel.builder().apiKey(apiKey).modelName(agent.modelId())
                    .maxRetries(0).maxOutputTokens(limits.maxOutputTokens()).timeout(min(agent.modelTimeout(), control.remaining()))
                    .httpClientBuilder(transport).logRequests(false).logResponses(false)
                    .allowCodeExecution(false).allowGoogleSearch(false).allowGoogleMaps(false).allowUrlContext(false)
                    .returnThinking(false).build();
            var response = model.chat(GeminiRequestProtocol.prepare(request));
            diagnostics.stage(GeminiSmokeDiagnostics.Stage.ADAPTER_RESULT);
            control.check();
            if (response == null || response.aiMessage() == null || response.finishReason() == null)
                throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            var usage = response.tokenUsage();
            if (usage == null || usage.inputTokenCount() == null || usage.outputTokenCount() == null || usage.totalTokenCount() == null)
                throw new ProviderException(ProviderException.Category.UNKNOWN_USAGE);
            meters.counter("agent.gemini.tokens", "kind", "input").increment(usage.inputTokenCount());
            meters.counter("agent.gemini.tokens", "kind", "output").increment(usage.outputTokenCount());
            if (runtime != null) runtime.complete(usage.inputTokenCount(), usage.outputTokenCount(), usage.totalTokenCount());
            return response;
        } catch (RuntimeException failure) {
            ProviderException safe = transport.failure != null ? transport.failure
                    : failure instanceof ProviderException typed ? typed : new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            diagnostics.fail(safe.category().name());
            // Journal (harness): any unaccounted/error outcome closes the campaign. Daily quota (chat runtime, v4): only this
            // turn falls back to the regex answer, except a quota answer, which stops calls for the rest of the Pacific day.
            // Phase 10 PR A: a journal write that fails here (e.g. on the thread the turn deadline interrupted) has already
            // closed the journal (fail-closed); it must not replace the original category (TIMEOUT/CANCELLED) with BUDGET_EXCEEDED.
            if (runtime != null) {
                try { runtime.failed(safe.category()); }
                catch (RuntimeException accounting) { meters.counter("agent.gemini.accounting.failures").increment(); }
            }
            // Do not retain SDK causes/bodies/URLs; never retry or fallback.
            if (runtime == null && (safe.category() == ProviderException.Category.UNKNOWN_USAGE || safe.category() == ProviderException.Category.QUOTA_EXCEEDED
                    || safe.category() == ProviderException.Category.BUDGET_EXCEEDED)) budget.stop();
            meters.counter("agent.gemini.errors", "category", safe.category().name()).increment();
            if (safe.category() == ProviderException.Category.UNKNOWN_USAGE) meters.counter("agent.gemini.usage.unknown").increment();
            throw safe;
        } finally { if (runtime == null) budget.release(); else runtime.release(); sample.stop(meters.timer("agent.gemini.duration")); }
    }
    private final class GuardedSdkTransport implements HttpClientBuilder, HttpClient {
        private Duration connect, read;
        private final CallControl control;
        private boolean attempted;
        private ProviderException failure;
        GuardedSdkTransport(CallControl control) { this.control = control; }
        public Duration connectTimeout() { return connect; }
        public HttpClientBuilder connectTimeout(Duration value) { connect = value; return this; }
        public Duration readTimeout() { return read; }
        public HttpClientBuilder readTimeout(Duration value) { read = value; return this; }
        public HttpClient build() { return this; }
        public SuccessfulHttpResponse execute(HttpRequest request) {
            try {
                control.check();
                diagnostics.stage(GeminiSmokeDiagnostics.Stage.WIRE);
                if (attempted || !request.url().equals("https://generativelanguage.googleapis.com/v1beta/models/" + agent.modelId() + ":generateContent")
                        || request.method() != HttpMethod.POST)
                    throw new ProviderException(ProviderException.Category.CONFIGURATION);
                request = runtime == null ? GeminiSmokeWire.prepare(request, agent.modelId(), limits.maxOutputTokens())
                        : runtimeWire(request);
                // Phase 10 step 2 (decision 2026-12-15): a provable upper bound, not a guessed ratio. The tokenizer never makes more
                // than one token per UTF-8 byte of content (the smallest token is one byte), so wire bytes + 1024 framing allowance
                // bounds the input tokens. Measured usage is about 0.13 token/byte. CountTokens would be an extra provider request;
                // never called implicitly.
                long wireBytes = request.body().getBytes(StandardCharsets.UTF_8).length;
                long estimatedUpperBound = admissionBound(wireBytes);
                if (wireBytes > MAX_WIRE_BYTES || estimatedUpperBound > limits.maxInputTokens()) {
                    meters.counter("agent.gemini.budget.denials").increment();
                    throw new ProviderException(ProviderException.Category.BUDGET_EXCEEDED);
                }
                // v4-r4: the journal reserves this request's own bound (input bound + max output), not the full caps.
                if (runtime != null) runtime.reserve(control, estimatedUpperBound + limits.maxOutputTokens());
                attempted = true; meters.counter("agent.gemini.requests").increment();
                diagnostics.stage(GeminiSmokeDiagnostics.Stage.TRANSPORT);
                Duration timeout = min(agent.modelTimeout(), control.remaining());
                if (runtime != null) timeout = min(timeout, runtime.remaining());
                var result = exchange.execute(request, control, timeout);
                control.check();
                if (result.statusCode() == 429) throw new ProviderException(ProviderException.Category.QUOTA_EXCEEDED, 429);
                if (result.statusCode() != 200) throw new ProviderException(ProviderException.Category.UNAVAILABLE, result.statusCode());
                if (runtime != null) runtime.response(result.body());
                validateRaw(result.body());
                diagnostics.stage(GeminiSmokeDiagnostics.Stage.SDK_DESERIALIZATION);
                return result;
            } catch (ProviderException typed) { failure = typed; throw typed; }
            catch (dev.langchain4j.exception.HttpException http) {
                failure = new ProviderException(http.statusCode() == 429 ? ProviderException.Category.QUOTA_EXCEEDED : ProviderException.Category.UNAVAILABLE, http.statusCode());
                throw failure;
            }
            catch (RuntimeException ignored) { failure = new ProviderException(ProviderException.Category.MALFORMED_RESPONSE); throw failure; }
        }
        public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
            throw new ProviderException(ProviderException.Category.UNSUPPORTED_PROTOCOL);
        }
    }
    private void validateRaw(String raw) {
        try {
            diagnostics.stage(GeminiSmokeDiagnostics.Stage.RAW_JSON);
            if (raw == null || raw.getBytes(StandardCharsets.UTF_8).length > GeminiHttpTransport.MAX_RESPONSE_BYTES)
                throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            var root = JSON.readTree(raw);
            diagnostics.stage(GeminiSmokeDiagnostics.Stage.RAW_ENVELOPE);
            if (root == null || !root.isObject()) throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            if (root.path("promptFeedback").hasNonNull("blockReason")) throw new ProviderException(ProviderException.Category.SAFETY_REFUSAL);
            var candidates = root.path("candidates");
            if (!candidates.isArray() || candidates.size() != 1) throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            var candidate = candidates.get(0);
            var reason = candidate.path("finishReason").asText();
            if (java.util.Set.of("SAFETY", "RECITATION", "IMAGE_RECITATION", "LANGUAGE", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY").contains(reason))
                throw new ProviderException(ProviderException.Category.SAFETY_REFUSAL);
            if (!reason.equals("STOP")) throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            var parts = candidate.path("content").path("parts");
            diagnostics.stage(GeminiSmokeDiagnostics.Stage.RAW_PARTS);
            if (!parts.isArray() || parts.isEmpty() || parts.size() > 6) throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            boolean text = false, tool = false;
            for (var part : parts) {
                int metadata = 0;
                // Model-specific documented metadata is not answer content or authorization evidence.
                if (thoughtMetadata() && part.has("thoughtSignature")) {
                    var signature = part.get("thoughtSignature");
                    if (!signature.isTextual() || signature.textValue().isBlank() || signature.textValue().length() > 16384)
                        throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
                    metadata++;
                }
                if (thoughtMetadata() && part.has("thought")) {
                    if (!part.get("thought").isBoolean() || part.get("thought").booleanValue())
                        throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
                    metadata++;
                }
                if (!part.isObject() || part.size() != 1 + metadata) throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
                if (part.has("text") && part.get("text").isTextual() && !part.get("text").textValue().isBlank()) text = true;
                else if (part.has("functionCall") && part.path("functionCall").path("name").isTextual()
                        && !part.path("functionCall").path("name").asText().isBlank() && part.path("functionCall").path("args").isObject()) tool = true;
                else throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            }
            if (text && tool) throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            diagnostics.stage(GeminiSmokeDiagnostics.Stage.RAW_USAGE);
            var usage = root.path("usageMetadata");
            for (String field : new String[]{"promptTokenCount", "candidatesTokenCount", "totalTokenCount"})
                if (!usage.path(field).isIntegralNumber() || !usage.path(field).canConvertToInt() || usage.path(field).intValue() < 0)
                    throw new ProviderException(ProviderException.Category.UNKNOWN_USAGE);
            long input = usage.path("promptTokenCount").longValue(), output = usage.path("candidatesTokenCount").longValue();
            long total = usage.path("totalTokenCount").longValue();
            // Phase 10 step 2 (decision 2026-12-16): the output cap applies to the answer (candidates). Thinking tokens, which
            // the model sometimes spends and which totalTokenCount includes, no longer fail the turn; the per-call total stays
            // capped at the reserved input + output tokens.
            if (input + output > total || input > limits.maxInputTokens() || output > limits.maxOutputTokens()
                    || total > (long) limits.maxInputTokens() + limits.maxOutputTokens())
                throw new ProviderException(ProviderException.Category.BUDGET_EXCEEDED);
        } catch (ProviderException typed) { throw typed; }
        catch (Exception ignored) { throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE); }
    }
    /** Documented thought metadata parts: the pinned model, or a reviewed runtime evaluation model. */
    private boolean thoughtMetadata() {
        return GeminiSmokeApproval.MODEL.equals(agent.modelId()) || runtime != null && runtimeModels.contains(agent.modelId());
    }
    private static Duration min(Duration first, Duration second) { return first.compareTo(second) < 0 ? first : second; }
    private HttpRequest runtimeWire(HttpRequest source) {
        try {
            var root = JSON.readTree(source.body());
            if (!root.isObject() || !root.path("generationConfig").isObject()) throw new IllegalArgumentException();
            // Same pinned-model compatibility adjustment already used by the extraction/smoke bridges.
            ((com.fasterxml.jackson.databind.node.ObjectNode) root.path("generationConfig")).remove("candidateCount");
            var builder = HttpRequest.builder().url(source.url()).method(source.method()).body(root.toString());
            source.headers().forEach((name, values) -> values.forEach(value -> builder.addHeader(name, value)));
            return builder.build();
        } catch (Exception failure) { throw new ProviderException(ProviderException.Category.UNSUPPORTED_PROTOCOL); }
    }
    @Override public void close() { if (runtime != null) runtime.close(); }
}
