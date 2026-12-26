package com.example.aiagent.model;

import com.example.aiagent.config.AgentProperties;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/**
 * v4 chat runtime, offline only (synthetic transport, synthetic key; never the real key, never the provider): a failed
 * turn does not close the runtime, requests are counted per Pacific day, per key fingerprint and model, the warning and
 * the error are logged once, a limit or a 429 stops calls until the next Pacific day, and the count survives a restart.
 */
class GeminiDailyQuotaTest {
    static final String KEY = "synthetic-test-key-do-not-print-0001";
    static final String OTHER_KEY = "synthetic-test-key-do-not-print-0002";
    static final String MODEL = "gemini-3.5-flash-lite";
    Path directory;
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final List<String> logs = new CopyOnWriteArrayList<>();
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-08T09:00:00Z")); // 01:00 PST, 08/12 Pacific

    static final class MutableClock extends Clock {
        Instant now;
        MutableClock(Instant now) { this.now = now; }
        void advance(Duration step) { now = now.plus(step); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) {
            var outer = this;
            return new Clock() {
                @Override public ZoneId getZone() { return zone; }
                @Override public Clock withZone(ZoneId other) { return outer.withZone(other); }
                @Override public Instant instant() { return outer.now; }
            };
        }
        @Override public Instant instant() { return now; }
    }

    @BeforeEach void setup() throws Exception {
        Files.createDirectories(Path.of(".local"));
        directory = Files.createTempDirectory(Path.of(".local"), "rpd-offline-");
    }
    @AfterEach void cleanup() throws Exception {
        try (var files = Files.list(directory)) { for (Path file : files.toList()) Files.delete(file); }
        Files.delete(directory); meters.close();
    }
    GeminiDailyQuota quota(String key, int limit) { return quota(key, MODEL, limit); }
    GeminiDailyQuota quota(String key, String model, int limit) {
        return new GeminiDailyQuota(directory, GeminiDailyQuota.fingerprint(key), model, limit, 0.8, 1, null, clock,
                (level, message) -> logs.add(level + " " + message));
    }
    GeminiLlmProviderAdapter provider(GeminiDailyQuota quota, GeminiLlmProviderAdapter.Exchange exchange) {
        return new GeminiLlmProviderAdapter(GeminiRuntimeIntegrationTest.agent(), GeminiRuntimeIntegrationTest.limits(), meters,
                KEY, exchange, new GeminiBudget(), null, new GeminiSmokeDiagnostics(), quota);
    }
    static SuccessfulHttpResponse ok() {
        return SuccessfulHttpResponse.builder().statusCode(200).body(GeminiProviderTest.response("[{\"text\":\"{}\"}]")).build();
    }
    void generate(GeminiLlmProviderAdapter provider) {
        provider.generate(GeminiRuntimeIntegrationTest.request(), GeminiProviderTest.control());
    }
    /** Spaced like a single user chatting; the rolling minute bound is tested separately. */
    void reserve(GeminiDailyQuota quota, int times) {
        for (int i = 0; i < times; i++) {
            clock.advance(Duration.ofSeconds(6));
            quota.reserve(GeminiProviderTest.control(), 1);
            quota.release();
        }
    }
    long count(String level, String fragment) {
        return logs.stream().filter(line -> line.startsWith(level + " ") && line.contains(fragment)).count();
    }

    @Test void aFailedOrTimedOutTurnDoesNotStopTheNextTurnFromUsingTheModel() {
        for (String fault : List.of("TIMEOUT", "UNAVAILABLE", "MALFORMED")) {
            AtomicInteger calls = new AtomicInteger();
            var quota = quota(KEY, MODEL + "-" + fault.toLowerCase(Locale.ROOT).replace('_', '-'), 0);
            try (var provider = provider(quota, (wire, control, timeout) -> {
                if (calls.incrementAndGet() == 1) switch (fault) {
                    case "TIMEOUT" -> throw new ProviderException(ProviderException.Category.TIMEOUT);
                    case "UNAVAILABLE" -> throw new dev.langchain4j.exception.HttpException(503, "synthetic-body-never-publish");
                    default -> { return SuccessfulHttpResponse.builder().statusCode(200).body("{}").build(); }
                }
                return ok();
            })) {
                clock.advance(Duration.ofSeconds(6));
                assertThatThrownBy(() -> generate(provider)).as(fault).isInstanceOf(ProviderException.class);
                clock.advance(Duration.ofSeconds(6));
                assertThatCode(() -> generate(provider)).as(fault).doesNotThrowAnyException();
                assertThat(calls).as(fault).hasValue(2);
            }
            assertThat(quota.status().used()).as("failed requests are counted, never refunded").isEqualTo(2);
            assertThat(quota.status().exhausted()).isFalse();
        }
    }

    @Test void theWarningIsLoggedOncePerKeyModelAndDayAndSurvivesARestart() {
        var quota = quota(KEY, 10);
        reserve(quota, 7);
        assertThat(count("WARN", "Gemini RPD")).isZero();
        reserve(quota, 2); // 8/10 = 80 %, then 9/10
        assertThat(count("WARN", "Gemini RPD 80% (key " + GeminiDailyQuota.fingerprint(KEY) + ", " + MODEL + "): 8/10"))
                .isEqualTo(1);
        assertThat(count("WARN", "sắp hết quota ngày, chuẩn bị đổi key")).isEqualTo(1);
        var restarted = quota(KEY, 10);
        assertThat(restarted.status().used()).isEqualTo(9);
        assertThat(count("WARN", "sắp hết quota ngày")).as("not repeated after a restart").isEqualTo(1);
    }

    @Test void theLimitStopsCallsWithOneErrorUntilTheNextPacificDay() {
        var quota = quota(KEY, 3);
        AtomicInteger calls = new AtomicInteger();
        try (var provider = provider(quota, (wire, control, timeout) -> { calls.incrementAndGet(); return ok(); })) {
            for (int i = 0; i < 3; i++) { clock.advance(Duration.ofSeconds(6)); generate(provider); }
            for (int i = 0; i < 2; i++) {
                clock.advance(Duration.ofSeconds(6));
                assertThatThrownBy(() -> generate(provider)).isInstanceOfSatisfying(ProviderException.class,
                        denied -> assertThat(denied.category()).isEqualTo(ProviderException.Category.BUDGET_EXCEEDED));
            }
        }
        assertThat(calls).as("nothing sent past the limit").hasValue(3);
        assertThat(count("ERROR", "Gemini RPD 100%")).isEqualTo(1);
        assertThat(quota.status().exhausted()).isTrue();
        assertThat(quota(KEY, 3).status().exhausted()).as("a restart keeps the exhausted day").isTrue();
    }

    @Test void a429StopsCallsForTheDayEvenBelowTheLimit() {
        var quota = quota(KEY, 500);
        AtomicInteger calls = new AtomicInteger();
        try (var provider = provider(quota, (wire, control, timeout) -> {
            calls.incrementAndGet();
            throw new dev.langchain4j.exception.HttpException(429, "synthetic-body-never-publish");
        })) {
            clock.advance(Duration.ofSeconds(6));
            assertThatThrownBy(() -> generate(provider)).isInstanceOfSatisfying(ProviderException.class,
                    failure -> assertThat(failure.category()).isEqualTo(ProviderException.Category.QUOTA_EXCEEDED));
            clock.advance(Duration.ofSeconds(6));
            assertThatThrownBy(() -> generate(provider)).isInstanceOfSatisfying(ProviderException.class,
                    denied -> assertThat(denied.category()).isEqualTo(ProviderException.Category.BUDGET_EXCEEDED));
        }
        assertThat(calls).hasValue(1);
        assertThat(count("ERROR", "429/QUOTA_EXCEEDED")).isEqualTo(1);
        assertThat(logs).noneMatch(line -> line.contains("synthetic-body-never-publish"));
    }

    @Test void aNewPacificDayResetsTheCount() {
        var quota = quota(KEY, 2);
        reserve(quota, 2);
        assertThatThrownBy(() -> quota.reserve(GeminiProviderTest.control(), 1)).isInstanceOf(ProviderException.class);
        clock.now = Instant.parse("2026-12-09T07:59:00Z"); // 23:59 PST, still 08/12 in the quota zone
        assertThatThrownBy(() -> quota.reserve(GeminiProviderTest.control(), 1)).isInstanceOf(ProviderException.class);
        clock.now = Instant.parse("2026-12-09T08:00:00Z"); // midnight PST: 09/12 Pacific
        reserve(quota, 1);
        assertThat(quota.status()).satisfies(status -> {
            assertThat(status.pacificDay()).isEqualTo(LocalDate.of(2026, 12, 9));
            assertThat(status.used()).isEqualTo(1);
            assertThat(status.exhausted()).isFalse();
        });
        assertThat(quota(KEY, 2).status().used()).as("a restart reads the new day").isEqualTo(1);
    }

    @Test void anotherKeyFingerprintOrModelCountsSeparately() {
        reserve(quota(KEY, 500), 3);
        assertThat(GeminiDailyQuota.fingerprint(OTHER_KEY)).isNotEqualTo(GeminiDailyQuota.fingerprint(KEY));
        var other = quota(OTHER_KEY, 500);
        assertThat(other.status().used()).isZero();
        reserve(other, 1);
        assertThat(quota(KEY, "gemini-3.1-flash-lite", 500).status().used()).isZero();
        assertThat(quota(KEY, 500).status().used()).isEqualTo(3);
        assertThat(quota(OTHER_KEY, 500).status().used()).isEqualTo(1);
    }

    @Test void aRestartReloadsTheCountOfTheSameDay() {
        reserve(quota(KEY, 0), 4);
        assertThat(quota(KEY, 0).status().used()).isEqualTo(4);
    }

    @Test void anUnsetLimitWarnsOnceAndStillCounts() {
        var quota = quota(KEY, 0);
        reserve(quota, 3);
        assertThat(count("WARN", "Chưa đặt AGENT_GEMINI_RPD_LIMIT")).isEqualTo(1);
        assertThat(quota.status().used()).isEqualTo(3);
        assertThat(quota.status().toString()).contains("3/?");
    }

    @Test void inFlightAndRollingMinuteBoundsRefuseInsteadOfQueueing() {
        var quota = quota(KEY, 500);
        quota.reserve(GeminiProviderTest.control(), 1);
        assertThatThrownBy(() -> quota.reserve(GeminiProviderTest.control(), 1)).isInstanceOf(ProviderException.class);
        quota.release();
        for (int i = 1; i < GeminiDailyQuota.PER_MINUTE; i++) { quota.reserve(GeminiProviderTest.control(), 1); quota.release(); }
        assertThatThrownBy(() -> quota.reserve(GeminiProviderTest.control(), 1)).isInstanceOf(ProviderException.class);
        clock.advance(Duration.ofSeconds(61));
        assertThatCode(() -> { quota.reserve(GeminiProviderTest.control(), 1); quota.release(); }).doesNotThrowAnyException();
        assertThat(quota.status().used()).as("refused admissions are not counted").isEqualTo(GeminiDailyQuota.PER_MINUTE + 1);
    }

    @Test void theExposureCeilingAppliesOnlyWhenNoDailyLimitIsKnown() {
        var capped = new GeminiDailyQuota(directory, GeminiDailyQuota.fingerprint(KEY), MODEL, 0, 0.8, 1, 2, clock, (l, m) -> { });
        reserve(capped, 2);
        assertThatThrownBy(() -> capped.reserve(GeminiProviderTest.control(), 1)).isInstanceOf(ProviderException.class);
    }

    @Test void neitherTheKeyNorUserTextIsLoggedOrStored() throws Exception {
        var quota = quota(KEY, 3);
        try (var provider = provider(quota, (wire, control, timeout) -> ok())) {
            for (int i = 0; i < 4; i++) {
                clock.advance(Duration.ofSeconds(6));
                try { generate(provider); } catch (ProviderException expected) { }
            }
        }
        String fingerprint = GeminiDailyQuota.fingerprint(KEY);
        assertThat(fingerprint).matches("[0-9a-f]{8}");
        assertThat(String.join("\n", logs)).contains(fingerprint).doesNotContain(KEY, "synthetic-test-key", "Hội An");
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                assertThat(file.getFileName().toString()).isEqualTo(fingerprint + "-" + MODEL + ".state");
                assertThat(Files.readString(file)).doesNotContain(KEY, "synthetic-test-key", "Hội An")
                        .contains("day=2026-12-08", "used=3", "exhausted=true");
            }
        }
    }

    @Test void theCounterDirectoryMustStayBelowLocal() {
        assertThatThrownBy(() -> new GeminiDailyQuota(Path.of("target"), GeminiDailyQuota.fingerprint(KEY), MODEL, 0, 0.8, 1, null,
                clock, (l, m) -> { })).isInstanceOf(ProviderException.class);
        assertThatThrownBy(() -> GeminiDailyQuota.fingerprint(" ")).isInstanceOf(ProviderException.class);
    }

    // ---- start-up: HYBRID without a usable key runs DETERMINISTIC ------------------------------------------------------

    static AgentProperties agent(AgentProperties.Nlu nlu, String keyVariable) {
        return new AgentProperties(true, AgentProperties.Provider.GEMINI, MODEL, keyVariable, Duration.ofSeconds(10),
                Duration.ofSeconds(10), Duration.ofSeconds(30), 6, 6, 3, 2, 0, false).withNlu(nlu);
    }
    /** A variable name nobody sets: the real GEMINI_API_KEY is never looked up by this test. */
    static final String ABSENT = "CHECKINN_TEST_ABSENT_GEMINI_KEY";

    @Test void hybridWithoutAKeyStartsDeterministicWithAWarning() {
        assertThat(System.getenv(ABSENT)).isNull();
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(ProviderConfiguration.class);
        appender.start(); logger.addAppender(appender);
        try {
            for (boolean runtimeEnabled : new boolean[]{true, false}) {
                var configuration = new ProviderConfiguration(new GeminiRuntimeProperties(runtimeEnabled, "", false, 500, 0.8,
                        directory.toString()));
                var adapter = configuration.llmProviderAdapter(agent(AgentProperties.Nlu.HYBRID, ABSENT),
                        GeminiRuntimeIntegrationTest.limits(), meters);
                assertThat(adapter).isInstanceOf(UnavailableNluProvider.class);
                assertThatThrownBy(() -> adapter.generate(GeminiRuntimeIntegrationTest.request(), GeminiProviderTest.control()))
                        .isInstanceOfSatisfying(ProviderException.class,
                                disabled -> assertThat(disabled.category()).isEqualTo(ProviderException.Category.DISABLED));
            }
            assertThat(appender.list).hasSize(2).allSatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                assertThat(event.getFormattedMessage()).contains("DETERMINISTIC", ABSENT).doesNotContain(KEY);
            });
        } finally { logger.detachAppender(appender); }
    }

    /** Closing fix P3: DETERMINISTIC never calls the model, so a missing key is no start-up failure any more. */
    @Test void deterministicGeminiWithoutAKeyStartsAndRefusesEveryCall() {
        var configuration = new ProviderConfiguration(new GeminiRuntimeProperties(true, "", false, 500, 0.8, directory.toString()));
        var adapter = configuration.llmProviderAdapter(agent(AgentProperties.Nlu.DETERMINISTIC, ABSENT), GeminiRuntimeIntegrationTest.limits(), meters);
        assertThat(adapter).isInstanceOf(UnavailableNluProvider.class);
        GeminiProviderTest.error(() -> adapter.generate(GeminiRuntimeIntegrationTest.request(), GeminiProviderTest.control()), ProviderException.Category.DISABLED);
    }
    /** Without the chat runtime the Gemini provider is the synthetic smoke path: its gates still stop the start-up. */
    @Test void deterministicOutsideTheChatRuntimeKeepsItsGates() {
        var configuration = new ProviderConfiguration(new GeminiRuntimeProperties(false, "", false, 500, 0.8, directory.toString()));
        GeminiProviderTest.error(() -> configuration.llmProviderAdapter(agent(AgentProperties.Nlu.DETERMINISTIC, ABSENT),
                GeminiRuntimeIntegrationTest.limits(), meters), ProviderException.Category.CONFIGURATION);
    }
}
