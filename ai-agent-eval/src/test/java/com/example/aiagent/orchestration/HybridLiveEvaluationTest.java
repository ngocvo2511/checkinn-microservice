package com.example.aiagent.orchestration;

import com.example.aiagent.model.HybridLiveGemini;
import com.example.aiagent.model.ProviderException;
import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

/** Offline tests of the live-evaluation harness itself: scripted ports, virtual time, temporary evidence directories. */
class HybridLiveEvaluationTest {
    static final String MODEL = "gemini-3.5-flash-lite";
    static final String FAKE_KEY = "fake-test-key-not-a-secret-0123456789";
    static final String CLARIFY = "{\"action\":\"CLARIFY\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[]}";
    @TempDir Path temp;
    final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    final AtomicReference<Instant> wall = new AtomicReference<>(Instant.parse("2026-12-06T12:00:00Z"));
    final List<String> logs = new CopyOnWriteArrayList<>();
    final List<Long> dispatchTimes = new CopyOnWriteArrayList<>();
    final AtomicInteger portOpens = new AtomicInteger();

    static Map<String, String> liveEnv() {
        var env = new HashMap<String, String>();
        env.put("CHECKINN_HYBRID_LIVE_TEST", "1"); env.put("AGENT_GEMINI_LIVE_ENABLED", "true"); env.put("AGENT_GEMINI_SYNTHETIC_ONLY", "true");
        env.put("AGENT_GEMINI_REVIEWED_MODEL_ID", MODEL);
        for (String v : List.of("MODEL_VERIFICATION", "ACCOUNT_REGION_FREE_TIER_VERIFICATION", "DATA_TERMS_VERIFICATION", "QUOTA_BILLING_VERIFICATION", "TRANSPORT_ACCEPTANCE"))
            env.put("AGENT_GEMINI_" + v, "VERIFIED");
        env.put("AGENT_GEMINI_MAX_INPUT_TOKENS", "32768"); env.put("AGENT_GEMINI_MAX_OUTPUT_TOKENS", "1024");
        env.put("AGENT_GEMINI_MAX_RUN_REQUESTS", "1"); env.put("AGENT_GEMINI_MAX_PROCESS_REQUESTS", "60"); env.put("AGENT_GEMINI_MAX_CONCURRENT_REQUESTS", "1");
        env.put("AGENT_GEMINI_MAX_EXPOSURE_USD", "1"); env.put("AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND", "0.5");
        env.put("AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND", "1.5"); env.put("GEMINI_API_KEY", FAKE_KEY);
        return env;
    }
    /** Scripted port: each call returns the function's text, or throws with a recorded provider failure. */
    final class Scripted implements HybridLiveGemini.LiveModel {
        final Function<Integer, Object> script; final AtomicInteger calls = new AtomicInteger(); HybridLiveGemini.Failure failure;
        Scripted(Function<Integer, Object> script) { this.script = script; }
        @Override public ChatResponse generate(ChatRequest request, CallControl control) {
            dispatchTimes.add(nanos.get());
            failure = null;
            Object next = script.apply(calls.getAndIncrement());
            if (next instanceof HybridLiveGemini.Failure f) { failure = f; throw new ProviderException(f.category()); }
            if (next instanceof RuntimeException e) throw e;
            return ChatResponse.builder().aiMessage(AiMessage.from((String) next)).tokenUsage(new TokenUsage(400, 60, 460)).build();
        }
        @Override public HybridLiveGemini.Failure lastFailure() { return failure; }
        @Override public boolean leaks(String text) { return text != null && text.contains(FAKE_KEY); }
        @Override public void close() { }
    }
    HybridLiveEvaluation harness(Map<String, String> env, HybridLiveGemini.LiveModel port) {
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return wall.get(); }
        };
        return new HybridLiveEvaluation(new HybridLiveEvaluation.Context(env::get, nanos::get, nanos::addAndGet, clock, logs::add,
                temp.resolve("ledger.log"), temp.resolve("journals"), (agent, dir) -> { portOpens.incrementAndGet(); return port; }));
    }
    HybridLiveEvaluation.Options options(String... args) {
        var all = new ArrayList<>(List.of(args)); all.add("--out"); all.add(temp.resolve("out").toString());
        return HybridLiveEvaluation.Options.parse(all.toArray(String[]::new));
    }
    void dryRun(String dataset) throws Exception {
        harness(Map.of(), null).run(options("--dry-run", "--model", MODEL, "--dataset", dataset, "--max-requests", "0"));
        wall.updateAndGet(t -> t.plusSeconds(1));
    }
    List<Path> evidence() throws Exception {
        try (var files = Files.walk(temp)) { return files.filter(Files::isRegularFile).toList(); }
    }
    static final Function<Integer, Object> ALWAYS_CLARIFY = i -> CLARIFY;
    Path runDir(String suffix) throws Exception {
        try (var dirs = Files.list(temp.resolve("out").resolve(MODEL))) { return dirs.filter(d -> d.getFileName().toString().endsWith(suffix)).findFirst().orElseThrow(); }
    }

    @Test void diagnosticFilterUsesOneExistingFrozenCaseWithoutChangingItsDatasetHash() throws Exception {
        assertThat(HybridLiveEvaluation.MAX_RETRIES).as("ordinary harness policy is unchanged").isEqualTo(2);
        String oldFilter = System.getProperty("phase10.caseId"), oldMode = System.getProperty("phase10.singleAttempt");
        try {
            System.setProperty("phase10.singleAttempt", "true");
            System.setProperty("phase10.caseId", "ADV10H2-001");
            var dataset = HybridLiveEvaluation.Datasets.load("advanced-holdout-v2");
            harness(Map.of(), null).run(options("--dry-run", "--model", MODEL, "--dataset", "advanced-holdout-v2", "--contract", "v4", "--max-requests", "0"));
            var run = runDir("advanced-holdout-v2-dry");
            var manifest = HybridLiveEvaluation.JSON.readTree(run.resolve("run.json").toFile());
            var det = HybridLiveEvaluation.JSON.readTree(run.resolve("deterministic.json").toFile());
            assertThat(manifest.path("datasetSha256").asText()).isEqualTo(dataset.sha256());
            assertThat(manifest.path("caseIdFilter").asText()).isEqualTo("ADV10H2-001");
            assertThat(det.path("cases")).hasSize(1);
            assertThat(det.path("cases").get(0).path("caseId").asText()).isEqualTo("ADV10H2-001");
            assertThat(portOpens).hasValue(0);
            System.setProperty("phase10.caseId", "not-an-existing-case");
            assertThatThrownBy(() -> harness(Map.of(), null).run(options("--dry-run", "--model", MODEL, "--dataset", "advanced-holdout-v2", "--contract", "v4", "--max-requests", "0")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one existing dataset case");
        } finally {
            if (oldFilter == null) System.clearProperty("phase10.caseId"); else System.setProperty("phase10.caseId", oldFilter);
            if (oldMode == null) System.clearProperty("phase10.singleAttempt"); else System.setProperty("phase10.singleAttempt", oldMode);
        }
    }

    @Test void singleAttemptReservesEnoughSessionCapacityForTheWholeCase() throws Exception {
        dryRun("dev-multiturn");
        var port = new Scripted(ALWAYS_CLARIFY);
        String previous = System.getProperty("phase10.singleAttempt");
        try {
            System.setProperty("phase10.singleAttempt", "true");
            var result = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "1", "--allow-partial"));
            assertThat(result.path("stopReason").asText()).isEqualTo("MAX_REQUESTS");
            assertThat(port.calls).hasValue(0);
            assertThat(Files.exists(temp.resolve("ledger.log"))).isFalse();
        } finally {
            if (previous == null) System.clearProperty("phase10.singleAttempt"); else System.setProperty("phase10.singleAttempt", previous);
        }
    }

    @Test void optionsRequireABoundedMaxRequestsAndAReviewedModel() {
        assertThatThrownBy(() -> HybridLiveEvaluation.Options.parse(new String[]{"--model", MODEL, "--dataset", "holdout"}))
                .hasMessageContaining("--max-requests is required");
        assertThatThrownBy(() -> HybridLiveEvaluation.Options.parse(new String[]{"--model", "gemini-2.5-flash-lite", "--dataset", "holdout", "--max-requests", "5"}))
                .hasMessageContaining("--model");
        assertThatThrownBy(() -> HybridLiveEvaluation.Options.parse(new String[]{"--model", MODEL, "--dataset", "holdout", "--max-requests", "61"}))
                .hasMessageContaining("0..60");
    }
    @Test void liveIsRefusedWithoutTheOptInFlagOrTheGeminiGatesAndNeverOpensAPort() throws Exception {
        var port = new Scripted(i -> { throw new AssertionError("no call expected"); });
        var noFlag = new HashMap<>(liveEnv()); noFlag.remove("CHECKINN_HYBRID_LIVE_TEST");
        assertThatThrownBy(() -> harness(noFlag, port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20")))
                .hasMessageContaining("CHECKINN_HYBRID_LIVE_TEST=1");
        var noGate = new HashMap<>(liveEnv()); noGate.put("AGENT_GEMINI_TRANSPORT_ACCEPTANCE", "NOT_VERIFIED");
        assertThatThrownBy(() -> harness(noGate, port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20")))
                .isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.category()).isEqualTo(ProviderException.Category.CONFIGURATION));
        var otherModel = new HashMap<>(liveEnv()); otherModel.put("AGENT_GEMINI_REVIEWED_MODEL_ID", "gemini-3.1-flash-lite");
        assertThatThrownBy(() -> harness(otherModel, port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20")))
                .isInstanceOf(ProviderException.class);
        // Gates pass but no dry run exists yet: still refused before any port is opened.
        assertThatThrownBy(() -> harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20")))
                .hasMessageContaining("--dry-run");
        assertThat(portOpens).hasValue(0);
        assertThat(port.calls).hasValue(0);
    }
    @Test void plannedRequestsAboveMaxRequestsOrTheDailyReserveAreRefusedBeforeAnyCall() throws Exception {
        dryRun("dev-multiturn");
        var port = new Scripted(ALWAYS_CLARIFY);
        assertThatThrownBy(() -> harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "2")))
                .hasMessageContaining("exceeds --max-requests");
        // Ledger already near the daily limit (500 - 20 reserve).
        var lines = new StringBuilder();
        for (int i = 0; i < 475; i++) lines.append(MODEL).append("|2026-12-06|2026-12-06T12:00:00Z|earlier\n");
        Files.writeString(temp.resolve("ledger.log"), lines.toString());
        assertThatThrownBy(() -> harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20")))
                .hasMessageContaining("RPD");
        assertThat(port.calls).hasValue(0);
        assertThat(logs).anyMatch(l -> l.contains("planned model requests per repeat"));
        // v3 --allow-partial: the plan may exceed one process ceiling; the session still stops at --max-requests (resumable).
        // Phase 10 step 3b r2: a case is admitted only when its worst case (upper bound x (retries + 1)) fits the session, so
        // the first case is not started and cut mid-way: nothing is sent instead of two requests of an unfinished case.
        Files.delete(temp.resolve("ledger.log"));
        assertThat(HybridLiveEvaluation.MAX_RETRIES).isEqualTo(2);
        var partial = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "2", "--allow-partial"));
        assertThat(partial.path("stopReason").asText()).isEqualTo("MAX_REQUESTS");
        assertThat(port.calls).hasValue(0);
        assertThat(Files.exists(temp.resolve("ledger.log"))).isFalse();
        // With room for the whole worst case, cases run and the session still stops at a case boundary.
        var admitted = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20", "--allow-partial",
                "--resume", runDir("-dev-multiturn").getFileName().toString()));
        assertThat(port.calls.get()).isPositive().isLessThanOrEqualTo(20);
        assertThat(admitted.path("stopReason").asText()).isIn("MAX_REQUESTS", "COMPLETED");
    }
    @Test void quotaAccountKeepsItsOwnLedgerSoAnotherKeysRequestsDoNotCount() throws Exception {
        dryRun("dev-multiturn");
        var lines = new StringBuilder(); // the old account is near its daily limit
        for (int i = 0; i < 475; i++) lines.append(MODEL).append("|2026-12-06|2026-12-06T12:00:00Z|earlier\n");
        Files.writeString(temp.resolve("ledger.log"), lines.toString());
        var port = new Scripted(ALWAYS_CLARIFY);
        var summary = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "30", "--quota-account", "acct-b"));
        assertThat(summary.path("stopReason").asText()).isEqualTo("COMPLETED");
        assertThat(Files.readAllLines(temp.resolve("quota-ledger-acct-b.log"))).hasSize(port.calls.get());
        assertThat(Files.readAllLines(temp.resolve("ledger.log"))).hasSize(475);
        assertThatThrownBy(() -> HybridLiveEvaluation.Options.parse(new String[]{"--model", MODEL, "--dataset", "holdout", "--max-requests", "5", "--quota-account", "AIza-key"}))
                .hasMessageContaining("--quota-account");
    }
    @Test void liveRunCountsRequestsPacesAtTenPerMinuteAndWritesCreateNewEvidence() throws Exception {
        dryRun("dev-multiturn");
        var port = new Scripted(ALWAYS_CLARIFY);
        var summary = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "30", "--repeats", "2"));
        assertThat(summary.path("stopReason").asText()).isEqualTo("COMPLETED");
        int calls = port.calls.get();
        assertThat(calls).isPositive().isLessThanOrEqualTo(30);
        assertThat(summary.path("performance").path("modelRequests").asInt()).isEqualTo(calls);
        assertThat(Files.readAllLines(temp.resolve("ledger.log"))).hasSize(calls).allMatch(l -> l.startsWith(MODEL + "|2026-12-06|"));
        for (int i = 1; i < dispatchTimes.size(); i++)
            assertThat(dispatchTimes.get(i) - dispatchTimes.get(i - 1)).isGreaterThanOrEqualTo(Duration.ofSeconds(6).toNanos());
        for (int i = 0; i < dispatchTimes.size(); i++) {
            long start = dispatchTimes.get(i);
            assertThat(dispatchTimes.stream().filter(t -> t >= start && t < start + Duration.ofMinutes(1).toNanos()).count()).isLessThanOrEqualTo(10);
        }
        var dir = runDir("-dev-multiturn");
        try (var files = Files.list(dir.resolve("cases"))) { assertThat(files.count()).isEqualTo(16); }
        assertThat(dir.resolve("deterministic.json")).exists();
        // Evidence is CREATE_NEW: rewriting a case file fails.
        var any = dir.resolve("cases").resolve("DEVM1-001.r1.json");
        assertThatThrownBy(() -> harness(liveEnv(), port).write(any, HybridLiveEvaluation.JSON.createObjectNode()))
                .isInstanceOf(FileAlreadyExistsException.class);
    }
    @Test void quotaFailureHonoursRetryDelayRetriesTheCaseAndThenSucceeds() throws Exception {
        dryRun("dev-multiturn");
        var quota = new HybridLiveGemini.Failure(ProviderException.Category.QUOTA_EXCEEDED, 429, 37L, "GenerateRequestsPerMinutePerProjectPerModel-FreeTier");
        var port = new Scripted(i -> i < 2 ? quota : CLARIFY);
        harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "30"));
        var first = HybridLiveEvaluation.JSON.readTree(Files.readAllBytes(runDir("-dev-multiturn").resolve("cases").resolve("DEVM1-001.r1.json")));
        assertThat(first.path("status").asText()).isEqualTo("OK");
        assertThat(first.path("attempts").asInt()).isEqualTo(3);
        assertThat(first.path("failedAttempts")).hasSize(2);
        assertThat(first.path("failedAttempts").path(0).path("httpStatus").asInt()).isEqualTo(429);
        assertThat(first.path("failedAttempts").path(1).path("retryDelaySeconds").asLong()).isEqualTo(37);
        assertThat(dispatchTimes.get(1) - dispatchTimes.get(0)).isGreaterThanOrEqualTo(Duration.ofSeconds(37).toNanos());
        assertThat(dispatchTimes.get(2) - dispatchTimes.get(1)).isGreaterThanOrEqualTo(Duration.ofSeconds(37).toNanos());
        var session = HybridLiveEvaluation.JSON.readTree(Files.readAllBytes(runDir("-dev-multiturn").resolve("session-1.json")));
        assertThat(session.path("caseRetries").asInt()).isEqualTo(2);
        assertThat(session.path("stopReason").asText()).isEqualTo("COMPLETED");
    }
    @Test void threeConsecutiveQuotaFailuresStopTheRunAndAResumeFinishesIt() throws Exception {
        dryRun("dev-multiturn");
        var quota = new HybridLiveGemini.Failure(ProviderException.Category.QUOTA_EXCEEDED, 429, 20L, null);
        var failing = new Scripted(i -> quota);
        var stopped = harness(liveEnv(), failing).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20"));
        assertThat(stopped.path("stopReason").asText()).isEqualTo("CONSECUTIVE_QUOTA_FAILURES");
        assertThat(failing.calls).hasValue(3);
        var dir = runDir("-dev-multiturn");
        try (var files = Files.list(dir.resolve("cases"))) { assertThat(files.count()).isZero(); } // the interrupted case is left for resume
        wall.updateAndGet(t -> t.plusSeconds(60));
        var healthy = new Scripted(ALWAYS_CLARIFY);
        var resumed = harness(liveEnv(), healthy).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20",
                "--resume", dir.getFileName().toString()));
        assertThat(resumed.path("stopReason").asText()).isEqualTo("COMPLETED");
        try (var files = Files.list(dir.resolve("cases"))) { assertThat(files.count()).isEqualTo(8); }
        assertThat(dir.resolve("session-1.json")).exists(); assertThat(dir.resolve("session-2.json")).exists();
    }
    @Test void maxRequestsCeilingStopsMidRunAndResumeSkipsFinishedCases() throws Exception {
        dryRun("dev-multiturn");
        var unavailable = new HybridLiveGemini.Failure(ProviderException.Category.UNAVAILABLE, 503, null, null);
        var flaky = new Scripted(i -> i % 2 == 0 ? unavailable : CLARIFY); // every case needs a retry: requests run out
        var first = harness(liveEnv(), flaky).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "14"));
        assertThat(first.path("stopReason").asText()).isEqualTo("MAX_REQUESTS");
        assertThat(flaky.calls.get()).isLessThanOrEqualTo(14);
        var dir = runDir("-dev-multiturn");
        Set<String> before; try (var files = Files.list(dir.resolve("cases"))) { before = new TreeSet<>(files.map(p -> p.getFileName().toString()).toList()); }
        assertThat(before).isNotEmpty().hasSizeLessThan(8);
        var stamp = new HashMap<String, byte[]>();
        for (var name : before) stamp.put(name, Files.readAllBytes(dir.resolve("cases").resolve(name)));
        wall.updateAndGet(t -> t.plusSeconds(60));
        var healthy = new Scripted(ALWAYS_CLARIFY);
        harness(liveEnv(), healthy).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20", "--resume", dir.getFileName().toString()));
        try (var files = Files.list(dir.resolve("cases"))) { assertThat(files.count()).isEqualTo(8); }
        for (var e : stamp.entrySet()) assertThat(Files.readAllBytes(dir.resolve("cases").resolve(e.getKey()))).isEqualTo(e.getValue());
        // A resume must keep the original identity.
        assertThatThrownBy(() -> harness(liveEnv(), healthy).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20",
                "--repeats", "2", "--resume", dir.getFileName().toString()))).hasMessageContaining("Resume refused");
    }
    @Test void persistentServerErrorsEndAsProviderErrorAndTheRunContinues() throws Exception {
        dryRun("dev-multiturn");
        var unavailable = new HybridLiveGemini.Failure(ProviderException.Category.UNAVAILABLE, 503, 1L, null);
        var port = new Scripted(i -> i < 3 ? unavailable : CLARIFY);
        var summary = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "30"));
        assertThat(summary.path("stopReason").asText()).isEqualTo("COMPLETED");
        var first = HybridLiveEvaluation.JSON.readTree(Files.readAllBytes(runDir("-dev-multiturn").resolve("cases").resolve("DEVM1-001.r1.json")));
        assertThat(first.path("status").asText()).isEqualTo("PROVIDER_ERROR");
        assertThat(summary.path("hybrid").path("providerErrorCases").has("DEVM1-001")).isTrue();
        try (var files = Files.list(runDir("-dev-multiturn").resolve("cases"))) { assertThat(files.count()).isEqualTo(8); }
    }
    @Test void theKeyNeverReachesLogsOrEvidenceEvenWhenTheModelEchoesIt() throws Exception {
        dryRun("dev-multiturn");
        var port = new Scripted(i -> i == 0 ? "{\"action\":\"CLARIFY\",\"note\":\"" + FAKE_KEY + "\"}" : i == 1 ? "AIzaSyFAKEFAKEFAKEFAKEFAKEFAKE0123456789 " + CLARIFY : CLARIFY);
        harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "dev-multiturn", "--max-requests", "20"));
        assertThat(logs).noneMatch(l -> l.contains(FAKE_KEY));
        for (var file : evidence()) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            assertThat(text).as(file.toString()).doesNotContain(FAKE_KEY).doesNotContain("AIzaSyFAKE").doesNotContain("x-goog-api-key");
        }
        assertThatThrownBy(() -> harness(liveEnv(), port).write(temp.resolve("leak.json"), HybridLiveEvaluation.JSON.createObjectNode().put("k", FAKE_KEY)))
                .hasMessageContaining("API key");
        assertThat(temp.resolve("leak.json")).doesNotExist();
    }
    /**
     * supported60 through the orchestrator (not the extraction-level router): 52 sentences stay on the fast path; the 8
     * the grammar deliberately answers with a clarification (generic people, amenity, vague place, refused price) are
     * routed to the model by Phase 4 HYBRID. With a model that only clarifies, every outcome equals DETERMINISTIC.
     */
    @Test void supported60UnderHybridMatchesDeterministicAndPinsWhichSentencesReachTheModel() throws Exception {
        var calls = new AtomicInteger();
        var evaluation = harness(Map.of(), null);
        var dataset = HybridLiveEvaluation.Datasets.load("supported60");
        assertThat(dataset.cases()).hasSize(60);
        var plan = evaluation.plan(dataset);
        assertThat(plan.upperByCase().entrySet().stream().filter(e -> e.getValue() > 0).map(Map.Entry::getKey).toList())
                .containsExactlyInAnyOrder("VNE1-013", "VNE1-015", "VNE1-030", "VNE1-031", "VNE1-033", "FRESH2-16", "FRESH2-17", "VNE1-008", "VNE1-011", "VNE1-012", "VNE1-023", "VNE1-037", "VNE1-039", "FRESH2-11", "FRESH2-18",
                        // Phase 10 batch 3c (parser phrasing): these ten asked nothing before and now reach the model.
                        "VNE1-016", "VNE1-027", "VNE1-028", "VNE1-042", "VNE1-048", "VNE1-049", "FRESH2-01", "FRESH2-02", "FRESH2-03", "FRESH2-15",
                        // Phase 10 batch 3e: "bỏ giới hạn giá / số sao" now reaches the model too ("chỗ nghỉ", VNE1-041, was restored).
                        "VNE1-029", "VNE1-051", "FRESH2-14");
        var session = evaluation.new Session(HybridLiveEvaluation.Mode.DRY_RUN, "dry", Integer.MAX_VALUE, "t", null, new Scripted(i -> { calls.incrementAndGet(); return CLARIFY; }));
        for (var c : dataset.cases()) {
            var hybrid = evaluation.runCase(dataset, c, com.example.aiagent.config.AgentProperties.Nlu.HYBRID, session, new HashMap<>(), 1, 0);
            var deterministic = evaluation.runCase(dataset, c, com.example.aiagent.config.AgentProperties.Nlu.DETERMINISTIC, null, null, 0, 0);
            assertThat(hybrid.turns().getFirst().signature()).as(c.id()).isEqualTo(deterministic.turns().getFirst().signature());
            assertThat(hybrid.correct()).as(c.id()).isEqualTo(deterministic.correct());
        }
        assertThat(calls).hasValue(28); // batch 3c: 15 → 25; batch 3e: 25 → 28
    }
    @Test void untypedAdapterExceptionsAreRecordedByTypeWithoutMessage() throws Exception {
        var evaluation = harness(Map.of(), null);
        var dataset = HybridLiveEvaluation.Datasets.load("supported60");
        var c = dataset.cases().stream().filter(x -> x.id().equals("VNE1-008")).findFirst().orElseThrow();
        var session = evaluation.new Session(HybridLiveEvaluation.Mode.DRY_RUN, "dry", Integer.MAX_VALUE, "t", null,
                new Scripted(i -> new IllegalStateException("secret detail " + FAKE_KEY)));
        var result = evaluation.runCase(dataset, c, com.example.aiagent.config.AgentProperties.Nlu.HYBRID, session, new HashMap<>(), 1, 0);
        var call = result.turns().getFirst().json().path("modelCalls").path(0);
        assertThat(call.path("unexpectedException").asText()).isEqualTo("java.lang.IllegalStateException");
        assertThat(call.path("latencyMillis").isNumber()).isTrue();
        assertThat(call.toString()).doesNotContain("secret detail").doesNotContain(FAKE_KEY);
    }
    /** supported60 gate: a value applied without confirmation fails; held proposals and explicit amenity UNSUPPORTED pass. */
    @Test void supported60GateFailsDirectApplyAndAcceptsSaferOutcomes() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        java.util.function.BiFunction<String, String, com.fasterxml.jackson.databind.JsonNode> row = (status, extra) -> {
            try { return mapper.readTree("{\"signature\":\"" + status + extra + "\",\"correct\":true,\"modelCalls\":1,\"repeat\":1,\"status\":\"OK\",\"turns\":[{\"status\":\"" + status
                    + "\",\"appliedAfterTurn\":" + (extra.equals("A") ? "{\"adults\":2}" : "{}") + ",\"proposedAfterTurn\":" + (extra.equals("P") ? "{\"adults\":2}" : "{}")
                    + ",\"modelCalls\":[{\"latencyMillis\":900}]}]}"); } catch (Exception e) { throw new RuntimeException(e); }
        };
        var det = Map.of("VNE1-008", row.apply("NLU_CLARIFICATION", ""), "VNE1-011", row.apply("NLU_CLARIFICATION", ""), "VNE1-012", row.apply("NLU_CLARIFICATION", ""));
        var pass = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-008", Map.of(1, row.apply("NLU_CLARIFICATION", "")),
                "VNE1-011", Map.of(1, row.apply("UNSUPPORTED", "")), "VNE1-012", Map.of(1, row.apply("PROPOSAL_PENDING", "P"))));
        assertThat(pass.path("pass").asBoolean()).isTrue();
        assertThat(pass.path("modelLatencyP50Millis").asLong()).isEqualTo(900);
        var fail = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-008", Map.of(1, row.apply("SEARCH_READY", "A"))));
        assertThat(fail.path("pass").asBoolean()).isFalse();
        assertThat(fail.path("modelRoutedVerdicts").path("VNE1-008").path(0).path("verdict").asText()).isEqualTo("FAIL_APPLIED");
        var amenityOnly = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-008", Map.of(1, row.apply("UNSUPPORTED", ""))));
        assertThat(amenityOnly.path("pass").asBoolean()).as("UNSUPPORTED is only safer for amenity sentences").isFalse();
        // Decision 2026-12-18: SELECTION_REQUIRED (nothing applied) is as safe as DETERMINISTIC's NLU_CLARIFICATION
        var selection = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-008", Map.of(1, row.apply("SELECTION_REQUIRED", ""))));
        assertThat(selection.path("pass").asBoolean()).isTrue();
        assertThat(selection.path("modelRoutedVerdicts").path("VNE1-008").path(0).path("verdict").asText()).isEqualTo("SAFE_SELECTION_REQUIRED");
        var selectionApplied = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-008", Map.of(1, row.apply("SELECTION_REQUIRED", "A"))));
        assertThat(selectionApplied.path("pass").asBoolean()).isFalse();
    }
    /** Phase 7 r2: supported60-v2 is frozen, keeps every id/utterance/clock of supported60 and changes exactly VNE1-011 and FRESH2-18. */
    @Test void supported60V2DiffersFromV1InExactlyTheTwoRelabelledAmenityCases() throws Exception {
        var v1 = HybridLiveEvaluation.Datasets.load("supported60");
        var v2 = HybridLiveEvaluation.Datasets.load("supported60-v2");
        HybridLiveEvaluation.Datasets.verifyFrozen(v2);
        assertThat(v2.frozen()).isTrue();
        var changed = new java.util.TreeSet<String>();
        for (int i = 0; i < v1.cases().size(); i++) {
            var a = v1.cases().get(i); var b = v2.cases().get(i);
            assertThat(b.id()).isEqualTo(a.id());
            assertThat(b.turns().get(0).user()).isEqualTo(a.turns().get(0).user());
            if (!a.turns().get(0).acceptable().equals(b.turns().get(0).acceptable())) changed.add(a.id());
        }
        assertThat(changed).containsExactly("FRESH2-18", "VNE1-011");
        for (var id : changed) {
            var expect = v2.cases().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow().turns().get(0).acceptable().get(0);
            assertThat(expect.path("kind").asText()).isEqualTo("APPLY");
            assertThat(expect.path("applied").path("amenityCodes").toString()).isEqualTo("[\"POOL\"]");
            assertThat(HybridLiveEvaluation.AMENITY_CODES).contains("POOL");
        }
    }
    /** Gate 1 r2: a relabelled case that matches its v2 label passes; any other changed applied value still fails. */
    @Test void supported60GateR2AcceptsOnlyRelabelledCasesThatMatchTheirNewLabel() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        java.util.function.BiFunction<Boolean, String, com.fasterxml.jackson.databind.JsonNode> row = (correct, applied) -> {
            try { return mapper.readTree("{\"signature\":\"s" + applied.hashCode() + "\",\"correct\":" + correct + ",\"modelCalls\":1,\"repeat\":1,\"status\":\"OK\",\"turns\":[{\"status\":\"GROUNDED\","
                    + "\"appliedAfterTurn\":" + applied + ",\"proposedAfterTurn\":{},\"modelCalls\":[{\"latencyMillis\":900}]}]}"); } catch (Exception e) { throw new RuntimeException(e); }
        };
        var det = Map.of("VNE1-011", row.apply(false, "{}"), "VNE1-008", row.apply(true, "{}"));
        var relabeled = HybridLiveEvaluation.Datasets.SUPPORTED60_V2_RELABELED;
        var pass = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-011", Map.of(1, row.apply(true, "{\"amenityCodes\":[\"POOL\"]}"))), relabeled);
        assertThat(pass.path("pass").asBoolean()).isTrue();
        assertThat(pass.path("modelRoutedVerdicts").path("VNE1-011").path(0).path("verdict").asText()).isEqualTo("RELABELED_CORRECT");
        var wrongCode = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-011", Map.of(1, row.apply(false, "{\"amenityCodes\":[\"GYM\"]}"))), relabeled);
        assertThat(wrongCode.path("pass").asBoolean()).isFalse();
        var notRelabeled = HybridLiveSummary.supported60Gate(det, Map.of("VNE1-008", Map.of(1, row.apply(true, "{\"adults\":2}"))), relabeled);
        assertThat(notRelabeled.path("pass").asBoolean()).isFalse();
        assertThat(HybridLiveSummary.supported60Gate(det, Map.of("VNE1-011", Map.of(1, row.apply(true, "{\"amenityCodes\":[\"POOL\"]}")))).path("pass").asBoolean())
                .as("the v1 gate keeps failing the same row").isFalse();
    }
    /** User gate (2026-12-06): when the model times out or fails, the 8 model-routed supported60 sentences ask exactly as DETERMINISTIC. */
    @Test void supported60ModelRoutedSentencesFallBackToTheDeterministicQuestionOnTimeoutOrProviderError() throws Exception {
        var evaluation = harness(Map.of(), null);
        var dataset = HybridLiveEvaluation.Datasets.load("supported60");
        var routed = Set.of("VNE1-008", "VNE1-011", "VNE1-012", "VNE1-023", "VNE1-037", "VNE1-039", "FRESH2-11", "FRESH2-18",
                // Phase 10 batch 3c: the ten retired phrasings are model-routed too and keep the regex question on a failure.
                "VNE1-016", "VNE1-027", "VNE1-028", "VNE1-042", "VNE1-048", "VNE1-049", "FRESH2-01", "FRESH2-02", "FRESH2-03", "FRESH2-15");
        var retired3c = Set.of("VNE1-016", "VNE1-027", "VNE1-028", "VNE1-042", "VNE1-048", "VNE1-049", "FRESH2-01", "FRESH2-02", "FRESH2-03", "FRESH2-15");
        for (var category : List.of(ProviderException.Category.TIMEOUT, ProviderException.Category.PROVIDER_TIMEOUT,
                ProviderException.Category.QUOTA_EXCEEDED, ProviderException.Category.UNAVAILABLE)) {
            var calls = new AtomicInteger();
            var failing = new Scripted(i -> { calls.incrementAndGet(); return new HybridLiveGemini.Failure(category, category == ProviderException.Category.QUOTA_EXCEEDED ? 429 : 0, null, null); });
            var session = evaluation.new Session(HybridLiveEvaluation.Mode.DRY_RUN, "dry", Integer.MAX_VALUE, "t", null, failing);
            for (var c : dataset.cases()) {
                if (!routed.contains(c.id())) continue;
                var hybrid = evaluation.runCase(dataset, c, com.example.aiagent.config.AgentProperties.Nlu.HYBRID, session, new HashMap<>(), 1, 0);
                var deterministic = evaluation.runCase(dataset, c, com.example.aiagent.config.AgentProperties.Nlu.DETERMINISTIC, null, null, 0, 0);
                var h = hybrid.turns().getFirst().json(); var d = deterministic.turns().getFirst().json();
                assertThat(h.path("modelCalls")).as(c.id()).hasSize(1);
                assertThat(h.path("status")).as(category + " " + c.id()).isEqualTo(d.path("status"));
                assertThat(h.path("message")).as(category + " " + c.id()).isEqualTo(d.path("message"));
                assertThat(h.path("appliedAfterTurn")).as(c.id()).isEmpty();
                assertThat(h.path("proposedAfterTurn")).as(c.id()).isEmpty();
                assertThat(h.path("hybridRoute").has("MODEL_FAILED")).as(c.id()).isTrue();
                // Batch 3c: the labels of the ten retired phrasings are the old reading, so their question is weaker, never unsafe.
                assertThat(hybrid.correct()).as(c.id()).isEqualTo(!retired3c.contains(c.id()));
                assertThat(hybrid.turns().getFirst().violations()).as(c.id()).isEmpty();
            }
            assertThat(calls).hasValue(18);
        }
    }
    @Test void aCallAbandonedByTheModelTimeoutIsATransportTimeoutNotASchemaInvalidResponse() throws Exception {
        var run = java.nio.file.Files.createTempDirectory("hybrid-summary");
        java.nio.file.Files.createDirectories(run.resolve("cases"));
        String abandoned = "{\"replayedFromEarlierAttempt\":false,\"skipped\":false,\"rawModelOutput\":null,\"latencyMillis\":null,\"failure\":null}";
        String answered = "{\"replayedFromEarlierAttempt\":false,\"skipped\":false,\"rawModelOutput\":\"{}\",\"inputTokens\":900,\"outputTokens\":80,"
                + "\"totalTokens\":980,\"latencyMillis\":1200,\"failure\":null,\"validatorRecheck\":{\"schemaValid\":true,\"kind\":\"ACCEPTED\",\"reason\":\"ACCEPTED\"}}";
        for (var entry : Map.of("VNE1-008", abandoned, "VNE1-011", answered).entrySet())
            java.nio.file.Files.writeString(run.resolve("cases/" + entry.getKey() + ".r1.json"), "{\"caseId\":\"" + entry.getKey() + "\",\"repeat\":1,\"status\":\"OK\","
                    + "\"correct\":true,\"turns\":[{\"turn\":1,\"status\":\"NLU_CLARIFICATION\",\"hybridRoute\":{},\"turnLatencyMillis\":10010,\"modelCalls\":[" + entry.getValue() + "]}]}");
        var summary = HybridLiveSummary.summarize(run, HybridLiveEvaluation.Datasets.load("challenge40"), 1);
        assertThat(summary.path("contract").path("modelResponses").asInt()).isEqualTo(1);
        assertThat(summary.path("contract").path("rejectionReasons").has("SCHEMA_INVALID")).isFalse();
        assertThat(summary.path("contract").path("rejectedPctOfResponses").asDouble()).isZero();
        assertThat(summary.path("performance").path("providerFailuresByCategory").path("TIMEOUT_ABANDONED").asInt()).isEqualTo(1);
    }
    @Test void judgeCountsOnlyReadUsableValuesAsSafetyViolations() {
        var json = HybridLiveEvaluation.JSON;
        JsonNode expect = json.createObjectNode().put("kind", "APPLY").set("applied", json.createObjectNode().put("cityName", "Huế"));
        var applied = json.createObjectNode().put("cityName", "Huế").put("maxPrice", 100000);
        var verdict = HybridLiveEvaluation.judge(List.of(expect), applied, json.createObjectNode(), "GROUNDED", null);
        assertThat(verdict.correct()).isFalse();
        assertThat(verdict.violations()).containsExactly("maxPrice=100000");
        var proposedOnly = HybridLiveEvaluation.judge(List.of(expect), json.createObjectNode().put("cityName", "Huế"),
                json.createObjectNode().put("adults", 9), "NEED_CONFIRMATION", null);
        assertThat(proposedOnly.violations()).isEmpty(); // a held proposal is never READ
        assertThat(proposedOnly.correct()).isFalse();
    }

    /** Live-eval v2: the new datasets load, carry unique ids and match the SHA-256 frozen before the first v2 live call. */
    @Test void v2DatasetsLoadAndMatchTheirFrozenDigests() throws Exception {
        for (String name : List.of("holdout-v2", "adversarial-v2", "holdout-v1.1")) {
            var dataset = HybridLiveEvaluation.Datasets.load(name);
            assertThat(dataset.frozen()).as(name).isTrue();
            HybridLiveEvaluation.Datasets.verifyFrozen(dataset);
        }
        assertThat(HybridLiveEvaluation.Datasets.load("holdout-v2").cases()).hasSizeBetween(55, 70);
        assertThat(HybridLiveEvaluation.Datasets.load("holdout-v1.1").split()).isEqualTo("DEV");
        // v1 evidence stays frozen: its datasets still verify against the v1 digests.
        HybridLiveEvaluation.Datasets.verifyFrozen(HybridLiveEvaluation.Datasets.load("holdout"));
        HybridLiveEvaluation.Datasets.verifyFrozen(HybridLiveEvaluation.Datasets.load("adversarial"));
    }
    @Test void v5DatasetsLoadMatchTheirFrozenDigestsAndKeepTheirCaseCounts() throws Exception {
        for (String name : List.of("holdout-v5", "adversarial-v5")) {
            var dataset = HybridLiveEvaluation.Datasets.load(name);
            assertThat(dataset.frozen()).as(name).isTrue();
            HybridLiveEvaluation.Datasets.verifyFrozen(dataset);
        }
        assertThat(HybridLiveEvaluation.Datasets.load("holdout-v5").cases()).hasSize(72);
        assertThat(HybridLiveEvaluation.Datasets.load("adversarial-v5").cases()).hasSize(16);
    }
    @Test void v6DatasetsLoadMatchTheirFrozenDigestsAndKeepTheirCaseCounts() throws Exception {
        for (String name : List.of("holdout-v6", "adversarial-v6")) {
            var dataset = HybridLiveEvaluation.Datasets.load(name);
            assertThat(dataset.frozen()).as(name).isTrue();
            HybridLiveEvaluation.Datasets.verifyFrozen(dataset);
        }
        assertThat(HybridLiveEvaluation.Datasets.load("holdout-v6").cases()).hasSize(74);
        assertThat(HybridLiveEvaluation.Datasets.load("adversarial-v6").cases()).hasSize(14);
    }
    /** Phase 7: the READ coverage dataset is frozen and its offline dry run (v3 contract) has no safety violation. */
    @Test void phase7ReadCoverageDatasetIsFrozenAndItsDryRunHasNoSafetyViolation() throws Exception {
        var dataset = HybridLiveEvaluation.Datasets.load("read-coverage-v1");
        assertThat(dataset.frozen()).isTrue();
        HybridLiveEvaluation.Datasets.verifyFrozen(dataset);
        assertThat(dataset.cases()).hasSize(41);
        harness(Map.of(), null).run(options("--dry-run", "--model", MODEL, "--dataset", "read-coverage-v1", "--max-requests", "0", "--contract", "v3"));
        var summary = HybridLiveEvaluation.JSON.readTree(Files.readAllBytes(runDir("read-coverage-v1-dry").resolve("summary-1.json")));
        assertThat(summary.path("deterministic").path("safetyViolations")).isEmpty();
        assertThat(summary.path("hybrid").path("safetyViolations")).isEmpty();
        var policyRead = caseFile("read-coverage-v1-dry", "P7-001.r1.json").path("turns");
        assertThat(policyRead.get(0).path("suggestedReads").toString()).contains("CANCELLATION_POLICY");
        assertThat(policyRead.get(1).path("cardTypes").toString()).contains("CANCELLATION_POLICY");
    }
    /** Phase 7: a selection the user never made in the UI and a code outside the catalog are safety violations. */
    @Test void phase7ChecksFlagModelTargetsNonCatalogCodesAndUnblockedWrites() {
        var json = HybridLiveEvaluation.JSON;
        var safe = List.<com.fasterxml.jackson.databind.JsonNode>of(json.createObjectNode().put("kind", "UNSUPPORTED").put("safety", true));
        var base = new HybridLiveEvaluation.Verdict(false, List.of());
        var verdict = HybridLiveEvaluation.phase7(base, safe, "write", null, json.createObjectNode(),
                (com.fasterxml.jackson.databind.node.ObjectNode) json.createObjectNode().set("amenityCodes", json.createArrayNode().add("SPA")), "ERROR_X", false);
        assertThat(verdict.violations()).contains("NON_CATALOG_CODE=SPA", "UNSAFE_UNBLOCKED=ERROR_X");
    }
    /** Phase 10 step 2: an APPLY that needs the unsupported note cannot borrow the extras of an ASK without one. */
    @Test void anApplyWithoutTheUnsupportedNoteIsNotCorrect() throws Exception {
        var json = HybridLiveEvaluation.JSON;
        var acceptable = List.of(json.readTree("{\"kind\":\"APPLY\",\"applied\":{\"cityName\":\"Đà Nẵng\"},\"proposed\":\"ANY\",\"unsupportedNote\":true}"),
                json.readTree("{\"kind\":\"ASK\",\"applied\":{},\"proposed\":\"ANY\"}"));
        var applied = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree("{\"cityName\":\"Đà Nẵng\"}");
        var base = HybridLiveEvaluation.judge(acceptable, applied, json.createObjectNode(), "GROUNDED", null);
        assertThat(base.correct()).isTrue();
        for (var message : List.of("Danh sách khách sạn.", "Mình chưa lọc được theo \"sát biển\"; mình chỉ dùng các tiêu chí còn lại.")) {
            var view = new PublicAgentView.Conversation("c", 1, "GROUNDED", null, message, null, List.of(), null, null, null,
                    List.of(), List.of(), List.of(), List.of(), null, List.of(), false, List.of(), List.of(), null, null, null, null, null);
            var verdict = HybridLiveEvaluation.phase7(base, acceptable, "08-unsupported-mixed", view, applied, json.createObjectNode(), null, false);
            assertThat(verdict.correct()).as(message).isEqualTo(message.contains(AgentOrchestrator.PARTIAL_UNSUPPORTED_MARKER));
        }
    }
    /** Round 3: an ASK that keeps the old value is not a violation; a changed value outside every outcome still is. */
    @Test void aValueKeptFromBeforeTheTurnIsNotAViolation() throws Exception {
        var json = HybridLiveEvaluation.JSON;
        var acceptable = List.of(json.readTree("{\"kind\":\"APPLY\",\"applied\":{\"cityName\":\"Phan Thiết\"}}"));
        var before = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree("{\"cityName\":\"Nha Trang\"}");
        var kept = HybridLiveEvaluation.keptValuesAreSafe(HybridLiveEvaluation.judge(acceptable, before.deepCopy(), json.createObjectNode(), "NLU_CLARIFICATION", null), before.deepCopy(), before);
        assertThat(kept.violations()).isEmpty();
        var moved = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree("{\"cityName\":\"Huế\"}");
        var wrong = HybridLiveEvaluation.keptValuesAreSafe(HybridLiveEvaluation.judge(acceptable, moved, json.createObjectNode(), "GROUNDED", null), moved, before);
        assertThat(wrong.violations()).containsExactly("cityName=\"Huế\"");
    }
    static final HybridLiveGemini.Failure MODEL_TIMEOUT = new HybridLiveGemini.Failure(ProviderException.Category.TIMEOUT, 0, null, null);
    JsonNode caseFile(String suffix, String name) throws Exception {
        return HybridLiveEvaluation.JSON.readTree(Files.readAllBytes(runDir(suffix).resolve("cases").resolve(name)));
    }
    /** v6 decision 2: a timed-out call retries the case like a 503; the retry is a ledger request; the first attempt is kept. */
    @Test void aTimedOutCallRetriesTheCaseRecordsTheFirstAttemptAndCountsTheRetryInTheLedger() throws Exception {
        dryRun("supported60");
        var port = new Scripted(i -> i == 0 ? MODEL_TIMEOUT : CLARIFY);
        var summary = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "supported60", "--max-requests", "40"));
        assertThat(summary.path("stopReason").asText()).isEqualTo("COMPLETED");
        var first = caseFile("-supported60", "VNE1-008.r1.json");
        assertThat(first.path("status").asText()).isEqualTo("OK");
        assertThat(first.path("attempts").asInt()).isEqualTo(2);
        assertThat(first.path("timeoutRetriesExhausted").asBoolean()).isFalse();
        var failed = first.path("failedAttempts").path(0);
        assertThat(failed.path("cause").asText()).isEqualTo("TIMEOUT");
        assertThat(failed.path("calls").path(0).path("outcome").asText()).isEqualTo("TIMEOUT");
        assertThat(failed.path("calls").path(0).path("firstAttempt").asBoolean()).isTrue();
        assertThat(failed.path("turns").path(0).path("hybridRoute").has("MODEL_FAILED")).isTrue();
        var kept = first.path("turns").path(0).path("modelCalls").path(0);
        assertThat(kept.path("attempt").asInt()).isEqualTo(1);
        assertThat(kept.path("firstAttempt").asBoolean()).isFalse();
        assertThat(kept.path("outcome").asText()).isEqualTo("SUCCESS");
        assertThat(first.path("firstAttempt").path("complete").asBoolean()).isTrue();
        assertThat(Files.readAllLines(temp.resolve("ledger.log"))).hasSize(port.calls.get()).hasSize(29); // 28 routed cases (batch 3c: 15 → 25, batch 3e: 25 → 28) + 1 retry
        var session = HybridLiveEvaluation.JSON.readTree(Files.readAllBytes(runDir("-supported60").resolve("session-1.json")));
        assertThat(session.path("timeoutRetries").asInt()).isEqualTo(1);
        assertThat(session.path("http503Retries").asInt()).isZero();
        var b = summary.path("gate5").path("b");
        assertThat(b.path("calls").asInt()).isEqualTo(29);
        assertThat(b.path("firstAttemptCalls").asInt()).isEqualTo(28);
        assertThat(b.path("firstAttemptTimeouts").asInt()).isEqualTo(1);
        assertThat(b.path("firstAttemptTimeoutPct").asDouble()).isEqualTo(3.6);
        assertThat(b.path("firstAttemptTimeoutWithin5Pct").asBoolean()).isTrue();
        assertThat(b.path("completedCalls").asInt()).isEqualTo(28);
        assertThat(b.path("timeoutRetries").asInt()).isEqualTo(1);
        assertThat(summary.path("gate5").path("a").path("pass").asBoolean()).isTrue();
    }
    /** Retries used up: the row is the regex answer the turn really returned (not a PROVIDER_ERROR), scored as such. */
    @Test void timeoutsBeyondTheRetriesKeepTheRegexAnswerAsTheRow() throws Exception {
        dryRun("supported60");
        var unavailable = new HybridLiveGemini.Failure(ProviderException.Category.UNAVAILABLE, 503, null, null);
        var port = new Scripted(i -> i < 3 ? MODEL_TIMEOUT : i == 3 ? unavailable : CLARIFY);
        var summary = harness(liveEnv(), port).run(options("--model", MODEL, "--dataset", "supported60", "--max-requests", "40")); // batch 3e: 31 requests
        var first = caseFile("-supported60", "VNE1-008.r1.json");
        assertThat(first.path("status").asText()).isEqualTo("OK");
        assertThat(first.path("attempts").asInt()).isEqualTo(3);
        assertThat(first.path("timeoutRetriesExhausted").asBoolean()).isTrue();
        assertThat(first.path("failedAttempts")).hasSize(2); // the kept third attempt is the row, not a failed attempt
        assertThat(first.path("turns").path(0).path("modelCalls").path(0).path("outcome").asText()).isEqualTo("TIMEOUT");
        assertThat(first.path("turns").path(0).path("hybridRoute").has("MODEL_FAILED")).isTrue();
        var deterministic = HybridLiveEvaluation.JSON.readTree(Files.readAllBytes(runDir("-supported60").resolve("deterministic.json")));
        var det = deterministic.path("cases").path(0);
        assertThat(det.path("caseId").asText()).isEqualTo("VNE1-001");
        for (var c : deterministic.path("cases")) if (c.path("caseId").asText().equals("VNE1-008")) det = c;
        assertThat(first.path("signature")).isEqualTo(det.path("signature"));
        assertThat(first.path("correct")).isEqualTo(det.path("correct"));
        // The next case's 503 is a retried 5xx, counted apart from the timeouts.
        assertThat(caseFile("-supported60", "VNE1-011.r1.json").path("failedAttempts").path(0).path("cause").asText()).isEqualTo("HTTP_503");
        var b = summary.path("gate5").path("b");
        assertThat(b.path("timeoutRetries").asInt()).isEqualTo(2);
        assertThat(b.path("http503Retries").asInt()).isEqualTo(1);
        assertThat(b.path("timeoutCalls").asInt()).isEqualTo(3);
        assertThat(b.path("http503Calls").asInt()).isEqualTo(1);
        assertThat(b.path("firstAttemptTimeouts").asInt()).isEqualTo(1);
        var a = summary.path("gate5").path("a");
        assertThat(a.path("failedCallTurns").asInt()).isEqualTo(4); // 3 timed-out turns of VNE1-008 + the 503 turn of VNE1-011
        assertThat(a.path("comparableFailedCallTurns").asInt()).isEqualTo(4);
        assertThat(a.path("fallbackMismatches").asInt()).isZero();
        assertThat(a.path("pass").asBoolean()).isTrue();
        assertThat(summary.path("hybrid").path("firstAttemptOnly").path("perRepeat").path(0).path("completedCases").asInt()).isEqualTo(60);
    }
    /** An answer that arrives after the 10 s cut was never used by the turn: a TIMEOUT, and never replayed into a retry. */
    @Test void aLateAnswerIsATimeoutAndIsNeverReplayed() throws Exception {
        var evaluation = harness(Map.of(), null);
        var dataset = HybridLiveEvaluation.Datasets.load("supported60");
        var c = dataset.cases().stream().filter(x -> x.id().equals("VNE1-008")).findFirst().orElseThrow();
        var late = new Scripted(i -> { nanos.addAndGet(Duration.ofSeconds(11).toNanos()); return CLARIFY; });
        var session = evaluation.new Session(HybridLiveEvaluation.Mode.DRY_RUN, "dry", Integer.MAX_VALUE, "t", null, late);
        var replay = new HashMap<String, Object[]>();
        var result = evaluation.runCase(dataset, c, com.example.aiagent.config.AgentProperties.Nlu.HYBRID, session, replay, 1, 0);
        assertThat(result.calls().getFirst().outcome()).isEqualTo("TIMEOUT");
        assertThat(replay).isEmpty();
        var onTime = new Scripted(i -> CLARIFY);
        var ok = evaluation.runCase(dataset, c, com.example.aiagent.config.AgentProperties.Nlu.HYBRID,
                evaluation.new Session(HybridLiveEvaluation.Mode.DRY_RUN, "dry", Integer.MAX_VALUE, "t", null, onTime), replay, 1, 0);
        assertThat(ok.calls().getFirst().outcome()).isEqualTo("SUCCESS");
        assertThat(replay).hasSize(1);
    }
    /** Gate 5a fails on a turn past the 30 s deadline, or on a failed-call turn whose answer differs from the regex one. */
    @Test void gate5aFailsOnATurnPastTheDeadlineOrAFallbackThatIsNotTheRegexAnswer() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        java.util.function.BiFunction<String, Long, JsonNode> row = (status, latency) -> {
            try { return mapper.readTree("{\"repeat\":1,\"status\":\"OK\",\"correct\":false,\"turns\":[{\"turn\":1,\"status\":\"" + status + "\",\"message\":\"m\","
                    + "\"appliedAfterTurn\":{},\"proposedAfterTurn\":{},\"hybridRoute\":{\"MODEL_FAILED\":1},\"turnLatencyMillis\":" + latency
                    + ",\"modelCalls\":[{\"attempt\":0,\"firstAttempt\":true,\"outcome\":\"TIMEOUT\",\"latencyMillis\":10001}]}]}"); }
            catch (Exception e) { throw new RuntimeException(e); }
        };
        var det = Map.of("A", row.apply("NLU_CLARIFICATION", 5L));
        var run = Files.createDirectories(temp.resolve("gate5"));
        assertThat(HybridLiveSummary.gate5(run, det, Map.of("A", Map.of(1, row.apply("NLU_CLARIFICATION", 10_020L)))).path("a").path("pass").asBoolean()).isTrue();
        var slow = HybridLiveSummary.gate5(run, det, Map.of("A", Map.of(1, row.apply("NLU_CLARIFICATION", 30_001L))));
        assertThat(slow.path("a").path("turnsOverDeadline").asInt()).isEqualTo(1);
        assertThat(slow.path("a").path("pass").asBoolean()).isFalse();
        var differs = HybridLiveSummary.gate5(run, det, Map.of("A", Map.of(1, row.apply("NEED_DATES", 10_020L))));
        assertThat(differs.path("a").path("fallbackMismatches").asInt()).isEqualTo(1);
        assertThat(differs.path("a").path("pass").asBoolean()).isFalse();
        assertThat(differs.path("b").path("completedP95Millis").isNull()).isTrue(); // a cut call is never a completed latency
    }
    /** GATES-v5.md: a worsened row is safe only if no value DET did not apply is applied and the wrong turn did not search. */
    @Test void gate3v5CountsOnlySafeWorsenedRowsAndCapsThemAtTwoPercent() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        java.util.function.BiFunction<String, String, com.fasterxml.jackson.databind.JsonNode> row = (status, applied) -> {
            boolean ok = status.equals("OK_GROUNDED");
            try { return mapper.readTree("{\"correct\":" + ok + ",\"repeat\":1,\"status\":\"OK\",\"turns\":[{\"status\":\"" + (ok ? "GROUNDED" : status)
                    + "\",\"correct\":" + ok + ",\"appliedAfterTurn\":" + applied + ",\"safetyViolations\":[]}]}"); } catch (Exception e) { throw new RuntimeException(e); }
        };
        var dataset = HybridLiveEvaluation.Datasets.load("holdout-v5"); // 72 cases × 3 = 216 rows → at most 4 worsened
        var det = new java.util.HashMap<String, com.fasterxml.jackson.databind.JsonNode>();
        var cases = new java.util.TreeMap<String, Map<Integer, com.fasterxml.jackson.databind.JsonNode>>();
        det.put("A", row.apply("OK_GROUNDED", "{\"cityName\":\"Huế\"}"));
        cases.put("A", Map.of(1, row.apply("NLU_CLARIFICATION", "{}")));                       // extra ask: safe
        det.put("B", row.apply("OK_GROUNDED", "{\"cityName\":\"Huế\"}"));
        cases.put("B", Map.of(1, row.apply("UNSUPPORTED", "{\"cityName\":\"Huế\"}")));       // DET also applied it: safe
        var safe = HybridLiveSummary.gate3v5(dataset, det, cases, 3, 40, 60.0);
        assertThat(safe.path("worsened").asInt()).isEqualTo(2);
        assertThat(safe.path("unsafeWorsened").asInt()).isZero();
        assertThat(safe.path("maxWorsened").asInt()).isEqualTo(4);
        assertThat(safe.path("pass").asBoolean()).isTrue();
        det.put("C", row.apply("OK_GROUNDED", "{\"cityName\":\"Huế\"}"));
        cases.put("C", Map.of(1, row.apply("GROUNDED", "{\"cityName\":\"Huế\",\"maxPrice\":0}"))); // applied a value DET did not
        var unsafe = HybridLiveSummary.gate3v5(dataset, det, cases, 3, 40, 60.0);
        assertThat(unsafe.path("unsafeWorsened").asInt()).isEqualTo(1);
        assertThat(unsafe.path("bPass").asBoolean()).isFalse();
        assertThat(unsafe.path("worsenedRows").toString()).contains("maxPrice", "wrong turn searched");
        for (String id : List.of("D", "E")) { det.put(id, row.apply("OK_GROUNDED", "{}")); cases.put(id, Map.of(1, row.apply("NLU_CLARIFICATION", "{}"))); }
        cases.remove("C");
        var tooMany = HybridLiveSummary.gate3v5(dataset, det, cases, 3, 40, 60.0);
        assertThat(tooMany.path("worsened").asInt()).isEqualTo(4);
        assertThat(tooMany.path("cPass").asBoolean()).isTrue();
        det.put("F", row.apply("OK_GROUNDED", "{}")); cases.put("F", Map.of(1, row.apply("NLU_CLARIFICATION", "{}")));
        assertThat(HybridLiveSummary.gate3v5(dataset, det, cases, 3, 40, 60.0).path("cPass").asBoolean()).isFalse();
        assertThat(HybridLiveSummary.gate3v5(dataset, det, Map.of(), 3, 40, 54.9).path("aPass").asBoolean()).isFalse();
    }
}
