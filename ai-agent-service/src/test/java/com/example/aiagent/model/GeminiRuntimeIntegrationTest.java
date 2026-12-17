package com.example.aiagent.model;

import com.example.aiagent.config.AgentProperties;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/** Actual pinned SDK serialization/deserialization; transport synthetic, never provider acceptance. */
public class GeminiRuntimeIntegrationTest {
    Path directory, journal;
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    @BeforeEach void setup() throws Exception {
        Files.createDirectories(Path.of(".local"));
        directory = Files.createTempDirectory(Path.of(".local"), "runtime-offline-");
        journal = directory.resolve("campaign.journal");
    }
    @AfterEach void cleanup() throws Exception {
        if (Files.exists(journal)) Files.delete(journal);
        Files.delete(directory); meters.close();
    }
    static AgentProperties agent() {
        return new AgentProperties(true, AgentProperties.Provider.GEMINI, "gemini-3.5-flash-lite", "GEMINI_API_KEY",
                Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(30), 6, 6, 3, 2, 0, false);
    }
    static GeminiProperties limits() {
        return GeminiProviderTest.limits("max-input-tokens=32768", "max-output-tokens=1024", "max-process-requests=60",
                "reviewed-model-id=gemini-3.5-flash-lite",
                "max-exposure-usd=1", "input-usd-per-million-upper-bound=0.30", "output-usd-per-million-upper-bound=2.50");
    }
    /** Test-only transport seam for orchestration checks; never reads a key or reaches the provider. */
    public static LlmProviderAdapter offline(Path journal, java.util.function.Function<String, String> response,
                                             SimpleMeterRegistry meters) {
        return new GeminiLlmProviderAdapter(agent(), limits(), meters, "synthetic-key",
                (wire, control, timeout) -> SuccessfulHttpResponse.builder().statusCode(200).body(response.apply(wire.body())).build(),
                new GeminiBudget(), null, new GeminiSmokeDiagnostics(), new GeminiRuntimeBudget(journal.toString()));
    }
    public static String envelope(String parts) { return GeminiProviderTest.response(parts); }
    GeminiLlmProviderAdapter provider(GeminiLlmProviderAdapter.Exchange exchange) {
        return new GeminiLlmProviderAdapter(agent(), limits(), meters, "synthetic-key", exchange, new GeminiBudget(),
                null, new GeminiSmokeDiagnostics(), new GeminiRuntimeBudget(journal.toString()));
    }
    static ChatRequest request() {
        return ChatRequest.builder().messages(UserMessage.from("{\"confirmedCriteria\":{\"cityName\":\"Hội An\"}}"))
                .toolSpecifications(ToolSpecification.builder().name("search_hotels").description("Search public hotels")
                        .parameters(JsonObjectSchema.builder().addStringProperty("cityName").required("cityName").build()).build()).build();
    }
    @Test void runtimeUsesExistingSdkAndOnlyOfferedToolsThenParsesProposal() throws Exception {
        try (var provider = provider((wire, control, timeout) -> {
            com.fasterxml.jackson.databind.JsonNode body;
            try { body = GeminiLlmProviderAdapter.JSON.readTree(wire.body()); }
            catch (Exception failure) { throw new AssertionError(failure); }
            assertThat(wire.url()).endsWith("/gemini-3.5-flash-lite:generateContent");
            assertThat(body.path("generationConfig").has("candidateCount")).isFalse();
            assertThat(body.path("generationConfig").path("maxOutputTokens").asInt()).isEqualTo(1024);
            assertThat(wire.body()).contains("search_hotels", "cityName").doesNotContain("check_availability", "Authorization");
            return SuccessfulHttpResponse.builder().statusCode(200).body(GeminiProviderTest.response(
                    "[{\"functionCall\":{\"name\":\"search_hotels\",\"args\":{\"cityName\":\"Hội An\"}}}]")).build();
        })) {
            var response = provider.generate(request(), new LlmProviderAdapter.CallControl(Duration.ofSeconds(10)));
            assertThat(response.aiMessage().toolExecutionRequests()).singleElement().satisfies(p -> {
                assertThat(p.name()).isEqualTo("search_hotels"); assertThat(p.arguments()).contains("Hội An");
            });
        }
        assertThat(Files.readString(journal)).contains("RESERVED|1", "USAGE|1|12|8|20");
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"MALFORMED", "UNKNOWN_USAGE", "QUOTA", "AUTH", "SAFETY"})
    void providerFaultsStopCampaignWithoutSecondDispatch(String fault) {
        AtomicInteger calls = new AtomicInteger();
        try (var provider = provider((wire, control, timeout) -> {
            calls.incrementAndGet();
            if (fault.equals("QUOTA") || fault.equals("AUTH")) throw new dev.langchain4j.exception.HttpException(
                    fault.equals("QUOTA") ? 429 : 401, "synthetic-body-never-publish");
            String body = fault.equals("UNKNOWN_USAGE") ? GeminiProviderTest.text().replace("usageMetadata", "missingUsage")
                    : fault.equals("SAFETY") ? "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}" : "{}";
            return SuccessfulHttpResponse.builder().statusCode(200).body(body).build();
        })) {
            assertThatThrownBy(() -> provider.generate(request(), GeminiProviderTest.control())).isInstanceOf(ProviderException.class);
            assertThatThrownBy(() -> provider.generate(request(), GeminiProviderTest.control())).isInstanceOf(ProviderException.class);
            assertThat(calls).hasValue(1);
        }
    }
    @Test void cancellationBeforeDispatchAndDurableJournalCannotBeReset() {
        AtomicInteger calls = new AtomicInteger();
        try (var provider = provider((wire, control, timeout) -> { calls.incrementAndGet(); throw new AssertionError(); })) {
            var control = GeminiProviderTest.control(); control.cancel();
            assertThatThrownBy(() -> provider.generate(request(), control)).isInstanceOf(ProviderException.class);
            assertThat(calls).hasValue(0);
        }
        assertThatThrownBy(() -> new GeminiRuntimeBudget(journal.toString())).isInstanceOf(ProviderException.class);
    }
    @Test void inFlightCancellationAbortsExchangeAndSealsUnknownOutcome() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1); var aborted = new java.util.concurrent.CountDownLatch(1);
        try (var provider = provider((wire, control, timeout) -> {
            try (var registration = control.onCancel(aborted::countDown)) {
                entered.countDown();
                if (!aborted.await(2, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("missing abort");
                control.check(); throw new AssertionError("cancelled dispatch returned");
            } catch (ProviderException failure) { throw failure; }
            catch (Exception failure) { throw new AssertionError(failure); }
        }); var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var control = GeminiProviderTest.control();
            var future = pool.submit(() -> provider.generate(request(), control));
            assertThat(entered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue(); control.cancel();
            assertThatThrownBy(() -> future.get(2, java.util.concurrent.TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ProviderException.class);
        }
        assertThat(Files.readString(journal)).contains("RESERVED|1", "STOP|1", "UNKNOWN_IN_FLIGHT").doesNotContain("USAGE|");
    }
    /**
     * Phase 10 PR A (step 3b report, section 6): the turn deadline cancels the model future with interruption, so the adapter
     * records the failure on an interrupted thread. The journal write must not close the FileChannel
     * (ClosedByInterruptException) and turn the original TIMEOUT/CANCELLED into BUDGET_EXCEEDED; STOP is written and the
     * interrupt flag survives.
     */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ProviderException.Category.class, names = {"TIMEOUT", "CANCELLED"})
    void interruptedCallKeepsItsOriginalCategoryAndTheJournalRecordsStop(ProviderException.Category category) throws Exception {
        var interruptedAfter = new java.util.concurrent.atomic.AtomicBoolean();
        try (var provider = provider((wire, control, timeout) -> {
            Thread.currentThread().interrupt(); // what future.cancel(true) does to the model thread mid-call
            if (category == ProviderException.Category.CANCELLED) { control.cancel(); control.check(); }
            throw new ProviderException(category);
        }); var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var future = pool.submit(() -> {
                try { provider.generate(request(), GeminiProviderTest.control()); return null; }
                catch (ProviderException failure) { interruptedAfter.set(Thread.currentThread().isInterrupted()); return failure; }
            });
            var failure = future.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(failure).isNotNull();
            assertThat(failure.category()).isEqualTo(category).isNotEqualTo(ProviderException.Category.BUDGET_EXCEEDED);
            assertThat(interruptedAfter).as("interrupt flag restored").isTrue();
            assertThat(meters.counter("agent.gemini.accounting.failures").count()).isZero();
        }
        assertThat(Files.readString(journal)).contains("RESERVED|1", "STOP|1").doesNotContain("USAGE|");
    }
    /** A journal that cannot record the failure still fails closed, and the caller still sees the original category. */
    @Test void accountingFailureNeverReplacesTheOriginalCategory() throws Exception {
        var runtime = new GeminiRuntimeAccounting() {
            public void reserve(LlmProviderAdapter.CallControl control, long tokenBound) { }
            public void complete(int input, int output, int total) { }
            public void response(String raw) { }
            public Duration remaining() { return Duration.ofMinutes(1); }
            public void failed(ProviderException.Category category) { throw new ProviderException(ProviderException.Category.BUDGET_EXCEEDED); }
            public void close() { }
        };
        try (var provider = new GeminiLlmProviderAdapter(agent(), limits(), meters, "synthetic-key",
                (wire, control, timeout) -> { throw new ProviderException(ProviderException.Category.TIMEOUT); }, new GeminiBudget(),
                null, new GeminiSmokeDiagnostics(), runtime)) {
            assertThatThrownBy(() -> provider.generate(request(), GeminiProviderTest.control()))
                    .isInstanceOfSatisfying(ProviderException.class, f -> assertThat(f.category()).isEqualTo(ProviderException.Category.TIMEOUT));
        }
        assertThat(meters.counter("agent.gemini.accounting.failures").count()).isEqualTo(1.0);
    }
    /** Interrupted while waiting for the 5 s spacing: CANCELLED (not BUDGET_EXCEEDED), the flag kept, no reservation made. */
    @Test void interruptWhileWaitingForSpacingIsCancelledNotBudget() throws Exception {
        try (var budget = new GeminiRuntimeBudget(journal.toString(), 2); var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            budget.reserve(GeminiProviderTest.control(), 17408); budget.complete(12, 8, 20);
            var interruptedAfter = new java.util.concurrent.atomic.AtomicBoolean();
            var thrown = new java.util.concurrent.atomic.AtomicReference<ProviderException>();
            var waiting = new java.util.concurrent.CountDownLatch(1);
            pool.submit(() -> {
                waiting.countDown();
                try { budget.reserve(GeminiProviderTest.control(), 17408); }
                catch (ProviderException failure) { thrown.set(failure); interruptedAfter.set(Thread.currentThread().isInterrupted()); }
            });
            assertThat(waiting.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            Thread.sleep(200);
            pool.shutdownNow(); // interrupts the reservation waiting for the 5 s spacing
            assertThat(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(thrown.get()).isNotNull();
            assertThat(thrown.get().category()).isEqualTo(ProviderException.Category.CANCELLED);
            assertThat(interruptedAfter).isTrue();
        }
        assertThat(Files.readString(journal)).contains("RESERVED|1").doesNotContain("RESERVED|2");
    }
    @Test void exhaustedOrInFlightBudgetRejectsAndReservationsAreNeverRefunded() {
        try (var budget = new GeminiRuntimeBudget(journal.toString(), 1)) {
            budget.reserve(GeminiProviderTest.control(), 17408);
            assertThatThrownBy(() -> budget.reserve(GeminiProviderTest.control(), 17408)).isInstanceOf(ProviderException.class);
            budget.complete(12, 8, 20);
            assertThatThrownBy(() -> budget.reserve(GeminiProviderTest.control(), 17408)).isInstanceOf(ProviderException.class);
        }
    }
    @Test void syntheticDiagnosticsAreBoundedAndOptIn() throws Exception {
        Path raw = directory.resolve("campaign.journal.response-1.json");
        try (var budget = new GeminiRuntimeBudget(journal.toString(), 1, Clock.systemUTC(), true)) {
            budget.reserve(GeminiProviderTest.control(), 17408); budget.response("{\"synthetic\":true}"); budget.complete(1, 1, 2);
        }
        assertThat(Files.readString(raw)).isEqualTo("{\"synthetic\":true}"); Files.delete(raw);
    }
    @Test void runtimeOptInDoesNotRelaxHistoricalFixtureLimits() {
        limits().validateRuntime(agent());
        assertThatThrownBy(() -> limits().validate(agent())).isInstanceOf(ProviderException.class);
    }
    @Test void knownUsageResumePreservesAttemptsAndUnknownInFlightCannotResume() throws Exception {
        try (var budget = new GeminiRuntimeBudget(journal.toString(), 2)) {
            budget.reserve(GeminiProviderTest.control(), 17408); budget.complete(12, 8, 20);
        }
        try (var resumed = new GeminiRuntimeBudget(journal.toString(), 2)) {
            assertThatThrownBy(() -> resumed.reserve(new LlmProviderAdapter.CallControl(Duration.ofMillis(50)), 17408))
                    .isInstanceOf(ProviderException.class); // original spacing is retained
        }
        assertThat(Files.readString(journal)).contains("RESUMED|1");
        Files.delete(journal);
        try (var budget = new GeminiRuntimeBudget(journal.toString(), 2)) { budget.reserve(GeminiProviderTest.control(), 17408); }
        assertThatThrownBy(() -> new GeminiRuntimeBudget(journal.toString(), 2)).isInstanceOf(ProviderException.class);
    }
    /** v4-r4 journal v2: each reservation records its own bound; small requests are limited by spacing, not by the caps. */
    @Test void journalV2ReservesEachRequestsOwnBound() throws Exception {
        var now = new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-12-18T00:00:00Z"));
        var clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        try (var budget = new GeminiRuntimeBudget(journal.toString(), 60, clock)) {
            assertThatThrownBy(() -> budget.reserve(GeminiProviderTest.control(), GeminiRuntimeBudget.MAX_RESERVATION + 1))
                    .isInstanceOf(ProviderException.class);
            for (int i = 0; i < 12; i++) { // 12 x 6000 = 72000: twelve per minute fit (the old full-cap rule allowed 11)
                budget.reserve(GeminiProviderTest.control(), 6000); budget.complete(2400, 80, 2480);
                now.updateAndGet(t -> t.plusSeconds(5));
            }
        }
        assertThat(Files.readString(journal)).startsWith("OPEN2|60|32768|1024|3600|200000\n").contains("RESERVED|12|").contains("|6000\n");
        try (var resumed = new GeminiRuntimeBudget(journal.toString(), 60, clock)) {
            now.updateAndGet(t -> t.plusSeconds(5));
            resumed.reserve(GeminiProviderTest.control(), 33792); resumed.complete(10, 1, 11);
            now.updateAndGet(t -> t.plusSeconds(5));
            // window: 11 x 6000 + 33792 = 99792; five more full-cap bounds would pass 200000
            for (int i = 0; i < 3; i++) { resumed.reserve(GeminiProviderTest.control(), 33792); resumed.complete(10, 1, 11); now.updateAndGet(t -> t.plusSeconds(5)); }
            assertThatThrownBy(() -> resumed.reserve(new LlmProviderAdapter.CallControl(Duration.ofMillis(50)), 33792))
                    .isInstanceOf(ProviderException.class);
        }
    }
    /** A v1 journal (full-cap reservations) is never resumed under the v2 rules. */
    @Test void aVersionOneJournalIsRefusedNotReinterpreted() throws Exception {
        Files.writeString(journal, "OPEN|60|16384|1024|3600\nRESERVED|1|" + Instant.now().minusSeconds(30) + "|17408\nUSAGE|1|12|8|20\n");
        assertThatThrownBy(() -> new GeminiRuntimeBudget(journal.toString(), 60)).isInstanceOf(ProviderException.class);
    }
    @Test void rollingRateTokenReservationAndAggregateDeadlineAreEnforced() {
        var now = new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-11-30T00:00:00Z"));
        var clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        try (var budget = new GeminiRuntimeBudget(journal.toString(), 60, clock)) {
            budget.reserve(GeminiProviderTest.control(), 17408); budget.complete(12, 8, 20);
            assertThatThrownBy(() -> budget.reserve(new LlmProviderAdapter.CallControl(Duration.ofMillis(50)), 17408))
                    .isInstanceOf(ProviderException.class); // minimum 5s spacing
            for (int i = 1; i < 11; i++) {
                now.updateAndGet(t -> t.plusSeconds(5)); budget.reserve(GeminiProviderTest.control(), 17408); budget.complete(12, 8, 20);
            }
            now.updateAndGet(t -> t.plusSeconds(5));
            assertThatThrownBy(() -> budget.reserve(new LlmProviderAdapter.CallControl(Duration.ofMillis(50)), 17408))
                    .isInstanceOf(ProviderException.class); // 12th reservation = 208896 > rolling 200000
            now.updateAndGet(t -> t.plusSeconds(5)); budget.reserve(GeminiProviderTest.control(), 17408); budget.complete(12, 8, 20);
            now.updateAndGet(t -> t.plusSeconds(3600));
            assertThatThrownBy(() -> budget.reserve(GeminiProviderTest.control(), 17408)).isInstanceOf(ProviderException.class);
        }
    }
}
