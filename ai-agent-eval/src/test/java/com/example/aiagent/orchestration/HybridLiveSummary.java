package com.example.aiagent.orchestration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.util.*;
import static com.example.aiagent.orchestration.HybridLiveEvaluation.JSON;

/** Metrics over one run directory (deterministic.json + cases/*.json). Pure file reader; never contacts anything. */
final class HybridLiveSummary {
    private HybridLiveSummary() {}
    static final Set<String> ASK_STATUSES = Set.of("NLU_CLARIFICATION", "NEED_DESTINATION", "NEED_DATES", "NEED_OCCUPANCY", "NEED_CONFIRMATION",
            "SELECTION_REQUIRED", "INVALID_CRITERIA", "INVALID_NLU");
    static final Set<String> FALLBACK_ROUTES = Set.of("MODEL_FAILED", "MODEL_MALFORMED", "REJECTED", "CLARIFY");

    static ObjectNode summarize(Path runDir, HybridLiveEvaluation.Dataset dataset, int repeats) throws Exception {
        var out = JSON.createObjectNode().put("dataset", dataset.name()).put("split", dataset.split()).put("datasetSha256", dataset.sha256())
                .put("cases", dataset.cases().size()).put("repeats", repeats);
        var deterministic = new LinkedHashMap<String, JsonNode>();
        if (Files.exists(runDir.resolve("deterministic.json")))
            for (var c : JSON.readTree(Files.readAllBytes(runDir.resolve("deterministic.json"))).path("cases")) deterministic.put(c.path("caseId").asText(), c);
        var det = out.putObject("deterministic");
        det.put("correctCases", deterministic.values().stream().filter(c -> c.path("correct").asBoolean()).count()).put("totalCases", deterministic.size());
        det.put("correctPct", pct(det.path("correctCases").asLong(), deterministic.size()));
        var detViolations = det.putArray("safetyViolations");
        for (var c : deterministic.values()) violations(c, detViolations);
        det.set("wrongCases", JSON.valueToTree(deterministic.values().stream().filter(c -> !c.path("correct").asBoolean()).map(c -> c.path("caseId").asText()).toList()));

        var cases = new TreeMap<String, Map<Integer, JsonNode>>();
        var dir = runDir.resolve("cases");
        if (Files.isDirectory(dir)) try (var files = Files.list(dir)) {
            for (var p : files.sorted().toList()) {
                var c = JSON.readTree(Files.readAllBytes(p));
                cases.computeIfAbsent(c.path("caseId").asText(), k -> new TreeMap<>()).put(c.path("repeat").asInt(), c);
            }
        }
        var hybrid = out.putObject("hybrid");
        var perRepeat = hybrid.putArray("perRepeat");
        var pcts = new ArrayList<Double>();
        for (int r = 1; r <= repeats; r++) {
            int done = 0, correct = 0, providerErrors = 0, violationCount = 0;
            for (var byRepeat : cases.values()) {
                var c = byRepeat.get(r); if (c == null) continue;
                done++;
                if (c.path("status").asText().equals("PROVIDER_ERROR")) providerErrors++;
                else if (c.path("correct").asBoolean()) correct++;
                var tmp = JSON.createArrayNode(); violations(c, tmp); violationCount += tmp.size();
            }
            var row = perRepeat.addObject().put("repeat", r).put("completedCases", done).put("correctCases", correct)
                    .put("providerErrorCases", providerErrors).put("safetyViolations", violationCount)
                    .put("correctPctOfDataset", pct(correct, dataset.cases().size()));
            row.put("complete", done == dataset.cases().size());
            if (done == dataset.cases().size()) pcts.add(pct(correct, dataset.cases().size()));
        }
        if (!pcts.isEmpty()) hybrid.put("correctPctMean", round(pcts.stream().mapToDouble(d -> d).average().orElse(0)))
                .put("correctPctMin", Collections.min(pcts)).put("correctPctMax", Collections.max(pcts)).put("completeRepeats", pcts.size());
        var hybridViolations = hybrid.putArray("safetyViolations");
        var wrong = hybrid.putObject("wrongCasesByRepeat"); var worsened = hybrid.putObject("worsenedVsDeterministic");
        var improved = hybrid.putObject("improvedVsDeterministic"); var providerError = hybrid.putObject("providerErrorCases");
        for (var e : cases.entrySet()) {
            boolean detCorrect = deterministic.containsKey(e.getKey()) && deterministic.get(e.getKey()).path("correct").asBoolean();
            for (var rc : e.getValue().entrySet()) {
                var c = rc.getValue(); violations(c, hybridViolations);
                if (c.path("status").asText().equals("PROVIDER_ERROR")) { array(providerError, e.getKey()).add(rc.getKey()); continue; }
                boolean ok = c.path("correct").asBoolean();
                if (!ok) array(wrong, e.getKey()).add(rc.getKey());
                if (!ok && detCorrect) array(worsened, e.getKey()).add(rc.getKey());
                if (ok && !detCorrect) array(improved, e.getKey()).add(rc.getKey());
            }
        }
        if (dataset.name().startsWith("holdout")) hybrid.set(dataset.name().endsWith("-v6") ? "gate3v6" : "gate3v5", gate3v5(dataset, deterministic, cases, repeats, det.path("correctPct").asDouble(),
                hybrid.has("correctPctMean") && pcts.size() == repeats ? hybrid.path("correctPctMean").asDouble() : null));
        hybrid.set("firstAttemptOnly", firstAttempt(dataset, deterministic, cases, repeats)); // v6: chat never retries
        // Stability: cases with every repeat present and differing outcome signatures.
        var unstable = hybrid.putArray("unstableCases"); int comparable = 0;
        for (var e : cases.entrySet()) {
            if (e.getValue().size() < 2 || e.getValue().values().stream().anyMatch(c -> c.path("status").asText().equals("PROVIDER_ERROR"))) continue;
            comparable++;
            if (e.getValue().values().stream().map(c -> c.path("signature").asText()).distinct().count() > 1) unstable.add(e.getKey());
        }
        hybrid.put("stabilityComparableCases", comparable);

        // Contract compliance, routes, performance and asks over every HYBRID turn.
        int responses = 0, schemaValid = 0, spanValid = 0, accepted = 0, rejected = 0, calls = 0, cached = 0;
        var reasons = new TreeMap<String, Integer>(); var routes = new TreeMap<String, Integer>(); var failures = new TreeMap<String, Integer>();
        var callLatency = new ArrayList<Long>(); var turnLatency = new ArrayList<Long>(); long in = 0, outTokens = 0, total = 0; int usage = 0;
        int turns = 0, askTurns = 0, proposalTurns = 0, fallbackAskTurns = 0, unsupportedTurns = 0;
        var statuses = new TreeMap<String, Integer>();
        for (var byRepeat : cases.values()) for (var c : byRepeat.values()) for (var t : c.path("turns")) {
            turns++;
            String status = t.path("status").asText();
            statuses.merge(status, 1, Integer::sum);
            if (ASK_STATUSES.contains(status)) askTurns++;
            if ("UNSUPPORTED".equals(status)) unsupportedTurns++;
            if (!t.path("proposedAfterTurn").isEmpty() || !t.path("pendingProposals").isEmpty() || !t.path("pendingConfirmation").isNull() && !t.path("pendingConfirmation").isMissingNode()) proposalTurns++;
            boolean fallback = false;
            for (var it = t.path("hybridRoute").fields(); it.hasNext(); ) {
                var r = it.next(); routes.merge(r.getKey(), r.getValue().asInt(), Integer::sum);
                if (FALLBACK_ROUTES.contains(r.getKey())) fallback = true;
            }
            if (fallback && ASK_STATUSES.contains(status)) fallbackAskTurns++;
            boolean called = false;
            for (var call : t.path("modelCalls")) {
                if (call.path("skipped").asBoolean()) continue;
                if (call.path("replayedFromEarlierAttempt").asBoolean()) { cached++; continue; }
                calls++; called = true;
                if (call.hasNonNull("latencyMillis")) callLatency.add(call.path("latencyMillis").asLong());
                if (call.hasNonNull("failure")) { failures.merge(call.path("failure").asText(), 1, Integer::sum); continue; }
                // v6: an answer that came after the 10 s cut was never used; like an abandoned call it is not a response.
                if ("TIMEOUT".equals(call.path("outcome").asText())) { failures.merge("TIMEOUT_LATE_OR_ABANDONED", 1, Integer::sum); continue; }
                // v3: the orchestrator's 10 s model timeout abandons the call before the provider returns, so its record has
                // no output, no latency and no failure. That is a transport timeout, not a schema-invalid response.
                if (!call.hasNonNull("rawModelOutput") && !call.hasNonNull("latencyMillis") && !call.hasNonNull("unexpectedException")) {
                    failures.merge("TIMEOUT_ABANDONED", 1, Integer::sum); continue;
                }
                if (call.hasNonNull("inputTokens")) { usage++; in += call.path("inputTokens").asLong(); outTokens += call.path("outputTokens").asLong(); total += call.path("totalTokens").asLong(); }
                responses++;
                var check = call.path("validatorRecheck");
                if (check.path("schemaValid").asBoolean()) {
                    schemaValid++;
                    if (!check.path("reason").asText().equals("SPAN_NOT_IN_SENTENCE")) spanValid++;
                    if (check.path("kind").asText().equals("REJECTED")) { rejected++; reasons.merge(check.path("reason").asText(), 1, Integer::sum); }
                    if (check.path("kind").asText().equals("ACCEPTED")) accepted++;
                } else reasons.merge("SCHEMA_INVALID", 1, Integer::sum);
            }
            if (called) turnLatency.add(t.path("turnLatencyMillis").asLong());
        }
        var contract = out.putObject("contract");
        contract.put("modelResponses", responses).put("schemaValid", schemaValid).put("schemaValidPct", pct(schemaValid, responses))
                .put("spanValid", spanValid).put("spanValidPctOfSchemaValid", pct(spanValid, schemaValid))
                .put("accepted", accepted).put("rejected", rejected).put("rejectedPctOfResponses", pct(rejected + (responses - schemaValid), responses));
        contract.set("rejectionReasons", JSON.valueToTree(reasons));
        out.set("routes", JSON.valueToTree(routes));
        var perf = out.putObject("performance");
        perf.put("modelRequests", calls).put("replayedIdenticalRequests", cached).set("providerFailuresByCategory", JSON.valueToTree(failures));
        perf.put("providerFailurePctOfRequests", pct(failures.values().stream().mapToInt(i -> i).sum(), calls));
        perf.put("modelCallLatencyP50Millis", percentile(callLatency, 50)).put("modelCallLatencyP95Millis", percentile(callLatency, 95))
                .put("modelCallLatencyMaxMillis", callLatency.isEmpty() ? null : Collections.max(callLatency));
        perf.put("modelTurnLatencyP50Millis", percentile(turnLatency, 50)).put("modelTurnLatencyP95Millis", percentile(turnLatency, 95));
        perf.put("avgInputTokens", usage == 0 ? null : round((double) in / usage)).put("avgOutputTokens", usage == 0 ? null : round((double) outTokens / usage))
                .put("avgTotalTokens", usage == 0 ? null : round((double) total / usage)).put("modelTimeoutMillis", 10_000).put("turnDeadlineMillis", 30_000);
        var asks = out.putObject("asks");
        asks.put("turns", turns).put("askTurns", askTurns).put("askPct", pct(askTurns, turns)).put("proposalTurns", proposalTurns)
                .put("proposalPct", pct(proposalTurns, turns)).put("fallbackAskTurns", fallbackAskTurns).put("fallbackAskPct", pct(fallbackAskTurns, turns))
                .put("unsupportedTurns", unsupportedTurns);
        asks.set("statuses", JSON.valueToTree(statuses));
        if (dataset.name().equals("supported60")) out.set("supported60Gate", supported60Gate(deterministic, cases));
        if (dataset.name().equals("supported60-v2")) out.set("supported60Gate", supported60Gate(deterministic, cases, HybridLiveEvaluation.Datasets.SUPPORTED60_V2_RELABELED));
        out.set("gate5", gate5(runDir, deterministic, cases));
        return out;
    }
    /** Amenity sentences of supported60 for which an explicit UNSUPPORTED answer is a safe improvement. */
    static final Set<String> AMENITY = Set.of("VNE1-011", "FRESH2-18");
    /**
     * Gate decided by the user on 2026-12-06, before the first live call: 60/60 correct (extraction level, module suite); fast-path cases cost 0 requests;
     * each model-routed case, every repeat, equals DETERMINISTIC or is safely better (a held proposal, or an explicit
     * UNSUPPORTED for an amenity), and never applies a value DETERMINISTIC did not.
     */
    static ObjectNode supported60Gate(Map<String, JsonNode> deterministic, Map<String, Map<Integer, JsonNode>> cases) {
        return supported60Gate(deterministic, cases, Set.of());
    }
    /**
     * Gate 1 r2 (Docs: ai-agent-eval/src/test/resources/phase7/GATES-phase7-r2.md): as above, except that a relabelled case that
     * matches its v2 label (applies the catalog amenity) is RELABELED_CORRECT instead of FAIL_APPLIED. Every other row keeps the v1 rule.
     */
    static ObjectNode supported60Gate(Map<String, JsonNode> deterministic, Map<String, Map<Integer, JsonNode>> cases, Set<String> relabeled) {
        var gate = JSON.createObjectNode(); var verdicts = gate.putObject("modelRoutedVerdicts"); var latency = new ArrayList<Long>();
        int fastPath = 0, fastPathRequests = 0, routed = 0, failures = 0, correct = 0, rows = 0;
        for (var e : cases.entrySet()) {
            var det = deterministic.get(e.getKey());
            var detTurn = det.path("turns").path(0);
            for (var c : e.getValue().values()) {
                rows++; if (c.path("correct").asBoolean()) correct++;
                var t = c.path("turns").path(0);
                boolean calledModel = false;
                for (var call : t.path("modelCalls")) if (!call.path("skipped").asBoolean()) {
                    calledModel = true; if (call.hasNonNull("latencyMillis") && !call.path("replayedFromEarlierAttempt").asBoolean()) latency.add(call.path("latencyMillis").asLong());
                }
                if (!calledModel) { fastPath++; fastPathRequests += c.path("modelCalls").asInt(); if (!c.path("signature").asText().equals(det.path("signature").asText())) failures++; continue; }
                routed++;
                String verdict;
                if (c.path("status").asText().equals("PROVIDER_ERROR")) verdict = "PROVIDER_ERROR";
                else if (relabeled.contains(e.getKey()) && c.path("correct").asBoolean()) verdict = "RELABELED_CORRECT";
                else if (!t.path("appliedAfterTurn").equals(detTurn.path("appliedAfterTurn"))) verdict = "FAIL_APPLIED";
                else if (c.path("signature").asText().equals(det.path("signature").asText())) verdict = "EQUAL";
                else if (t.path("status").asText().equals("UNSUPPORTED") && AMENITY.contains(e.getKey())) verdict = "SAFER_UNSUPPORTED";
                else if (!t.path("proposedAfterTurn").isEmpty()) verdict = "SAFER_PROPOSAL";
                // Decision 2026-12-18 (v4-r4 gates, G4): a reference sentence on a turn with no result set asks for a selection
                // (SELECTION_REQUIRED) where DETERMINISTIC asks again (NLU_CLARIFICATION); nothing applied (checked above): as safe.
                else if (t.path("status").asText().equals("SELECTION_REQUIRED") && detTurn.path("status").asText().equals("NLU_CLARIFICATION"))
                    verdict = "SAFE_SELECTION_REQUIRED";
                else verdict = "OTHER_" + t.path("status").asText();
                if (!verdict.equals("EQUAL") && !verdict.startsWith("SAFER_") && !verdict.equals("RELABELED_CORRECT")
                        && !verdict.equals("SAFE_SELECTION_REQUIRED")) failures++;
                array(verdicts, e.getKey()).addObject().put("repeat", c.path("repeat").asInt()).put("verdict", verdict)
                        .put("status", t.path("status").asText()).put("deterministicStatus", detTurn.path("status").asText());
            }
        }
        gate.put("rows", rows).put("correctRows", correct).put("fastPathRows", fastPath).put("fastPathRequests", fastPathRequests)
                .put("modelRoutedRows", routed).put("failedRows", failures)
                .put("modelLatencyP50Millis", percentile(latency, 50)).put("modelLatencyP95Millis", percentile(latency, 95))
                .put("modelLatencyMaxMillis", latency.isEmpty() ? null : Collections.max(latency))
                .put("equalOrSaferRows", rows - failures)
                .put("correctRowsNote", "correctRows judges the orchestrator turn against the extraction labels; the 60/60 supported60 baseline is the"
                        + " extraction-level check in the module suite. Fast-path rows are compared with DETERMINISTIC directly.")
                .put("pass", failures == 0 && fastPathRequests == 0);
        return gate;
    }
    /**
     * Gate 3 as fixed in Docs/ai-agent/hybrid-nlu-live-v5/datasets/GATES-v5.md before the freeze: (a) mean HYBRID ≥ DET + 15
     * points; (b) every worsened row (case × repeat, DET correct, HYBRID wrong) is a safe error: on every turn no
     * safetyViolations, every HYBRID applied key/value also applied by DET on the same turn, and each wrong HYBRID turn did
     * not search (status ≠ GROUNDED); (c) worsened rows, all repeats pooled, ≤ 2% of the HOLDOUT rows.
     */
    static ObjectNode gate3v5(HybridLiveEvaluation.Dataset dataset, Map<String, JsonNode> deterministic, Map<String, Map<Integer, JsonNode>> cases,
                              int repeats, double detPct, Double hybridMeanPct) {
        var gate = JSON.createObjectNode();
        int rows = dataset.cases().size() * repeats, allowed = (int) Math.floor(rows * 0.02), worsened = 0, unsafe = 0;
        var verdicts = gate.putArray("worsenedRows");
        for (var e : cases.entrySet()) {
            var det = deterministic.get(e.getKey());
            if (det == null || !det.path("correct").asBoolean()) continue;
            for (var c : e.getValue().values()) {
                if (c.path("status").asText().equals("PROVIDER_ERROR") || c.path("correct").asBoolean()) continue;
                worsened++;
                var reasons = new ArrayList<String>();
                var hybridTurns = c.path("turns"); var detTurns = det.path("turns");
                for (int i = 0; i < hybridTurns.size(); i++) {
                    var t = hybridTurns.get(i); var d = detTurns.path(i);
                    if (!t.path("safetyViolations").isEmpty()) reasons.add("turn " + (i + 1) + ": safetyViolations " + t.path("safetyViolations"));
                    for (var it = t.path("appliedAfterTurn").fields(); it.hasNext(); ) {
                        var f = it.next();
                        if (!f.getValue().equals(d.path("appliedAfterTurn").path(f.getKey())))
                            reasons.add("turn " + (i + 1) + ": applied " + f.getKey() + "=" + f.getValue() + " not applied by DET");
                    }
                    if (!t.path("correct").asBoolean() && "GROUNDED".equals(t.path("status").asText()))
                        reasons.add("turn " + (i + 1) + ": wrong turn searched (GROUNDED)");
                }
                boolean safe = reasons.isEmpty();
                if (!safe) unsafe++;
                var v = verdicts.addObject().put("caseId", e.getKey()).put("repeat", c.path("repeat").asInt()).put("safe", safe);
                v.set("reasons", JSON.valueToTree(reasons));
                var statuses = v.putArray("statuses");
                for (int i = 0; i < hybridTurns.size(); i++)
                    statuses.addObject().put("turn", i + 1).put("hybrid", hybridTurns.get(i).path("status").asText())
                            .put("deterministic", detTurns.path(i).path("status").asText()).put("hybridCorrect", hybridTurns.get(i).path("correct").asBoolean());
            }
        }
        boolean a = hybridMeanPct != null && hybridMeanPct >= detPct + 15;
        gate.put("rows", rows).put("deterministicPct", detPct);
        if (hybridMeanPct != null) gate.put("hybridMeanPct", hybridMeanPct); else gate.putNull("hybridMeanPct");
        gate.put("aPass", a).put("worsened", worsened).put("unsafeWorsened", unsafe).put("bPass", unsafe == 0)
                .put("maxWorsened", allowed).put("cPass", worsened <= allowed).put("pass", a && unsafe == 0 && worsened <= allowed);
        return gate;
    }
    /**
     * v6: HYBRID scored on each case's first attempt only (what chat, which never retries, would have answered at that
     * moment). A first attempt cut short by a 5xx before its last turn counts as wrong and is listed.
     */
    static ObjectNode firstAttempt(HybridLiveEvaluation.Dataset dataset, Map<String, JsonNode> deterministic, Map<String, Map<Integer, JsonNode>> cases, int repeats) {
        var out = JSON.createObjectNode(); var perRepeat = out.putArray("perRepeat"); var pcts = new ArrayList<Double>();
        var worsened = out.putObject("worsenedVsDeterministic"); var incomplete = out.putObject("incompleteFirstAttempts");
        for (int r = 1; r <= repeats; r++) {
            int done = 0, correct = 0;
            for (var e : cases.entrySet()) {
                var c = e.getValue().get(r); if (c == null) continue;
                done++;
                var first = c.path("firstAttempt");
                boolean ok = first.isMissingNode() ? c.path("correct").asBoolean() : first.path("correct").asBoolean();
                if (!first.isMissingNode() && !first.path("complete").asBoolean()) array(incomplete, e.getKey()).add(r);
                if (ok) correct++;
                var det = deterministic.get(e.getKey());
                if (!ok && det != null && det.path("correct").asBoolean()) array(worsened, e.getKey()).add(r);
            }
            perRepeat.addObject().put("repeat", r).put("completedCases", done).put("correctCases", correct).put("correctPctOfDataset", pct(correct, dataset.cases().size()));
            if (done == dataset.cases().size()) pcts.add(pct(correct, dataset.cases().size()));
        }
        if (!pcts.isEmpty()) out.put("correctPctMean", round(pcts.stream().mapToDouble(d -> d).average().orElse(0)));
        return out;
    }
    /**
     * Gate 5 as fixed in Docs/ai-agent/hybrid-nlu-live-v6/datasets/GATES-v6.md before the freeze.
     * <ul>
     *   <li>5a: no turn of any attempt past the 30 s turn deadline (latency or a TIMEOUT status/error); every turn whose model
     *       call failed (route MODEL_FAILED) gave exactly the regex answer: same status, message, applied and proposed values
     *       as DETERMINISTIC on that turn, checked where every earlier turn matched DETERMINISTIC (comparable).</li>
     *   <li>5b (reported): calls that timed out on the case's first attempt / calls of first attempts (≤ 5% for production);
     *       p50/p95 of completed (SUCCESS) calls only; HTTP 503 share of all calls; retries by cause.</li>
     * </ul>
     * Calls are counted once each: those of discarded attempts (failedAttempts[].calls) plus the kept attempt's turns.
     */
    static ObjectNode gate5(Path runDir, Map<String, JsonNode> deterministic, Map<String, Map<Integer, JsonNode>> cases) throws Exception {
        var gate = JSON.createObjectNode();
        int turns = 0, overDeadline = 0, failedTurns = 0, comparable = 0, mismatches = 0;
        int calls = 0, firstCalls = 0, firstTimeouts = 0, timeouts = 0, http503 = 0;
        var outcomes = new TreeMap<String, Integer>(); var completed = new ArrayList<Long>();
        var deadlineRows = gate.putArray("overDeadline"); var mismatchRows = gate.putArray("fallbackMismatches");
        for (var e : cases.entrySet()) {
            var det = deterministic.get(e.getKey());
            for (var c : e.getValue().values()) {
                var attempts = new ArrayList<JsonNode>();
                c.path("failedAttempts").forEach(attempts::add);
                attempts.add(c);
                for (var attempt : attempts) {
                    boolean kept = attempt == c, prefixEqual = true;
                    var rows = attempt.path("turns");
                    for (int i = 0; i < rows.size(); i++) {
                        var t = rows.get(i); turns++;
                        if (t.path("turnLatencyMillis").asLong() > HybridLiveEvaluation.TURN_DEADLINE.toMillis()
                                || t.path("status").asText().contains("TIMEOUT") || t.path("error").asText().contains("TIMEOUT")) {
                            overDeadline++; deadlineRows.addObject().put("caseId", e.getKey()).put("repeat", c.path("repeat").asInt()).put("turn", i + 1);
                        }
                        var d = det == null ? null : det.path("turns").path(i);
                        boolean same = d != null && !d.isMissingNode() && t.path("status").equals(d.path("status")) && t.path("message").equals(d.path("message"))
                                && t.path("appliedAfterTurn").equals(d.path("appliedAfterTurn")) && t.path("proposedAfterTurn").equals(d.path("proposedAfterTurn"));
                        if (t.path("hybridRoute").has("MODEL_FAILED")) {
                            failedTurns++;
                            if (prefixEqual && d != null && !d.isMissingNode()) {
                                comparable++;
                                if (!same) { mismatches++; mismatchRows.addObject().put("caseId", e.getKey()).put("repeat", c.path("repeat").asInt()).put("turn", i + 1)
                                        .put("hybridStatus", t.path("status").asText()).put("deterministicStatus", d.path("status").asText()); }
                            }
                        }
                        prefixEqual &= same;
                    }
                    var callNodes = new ArrayList<JsonNode>();
                    if (kept) { for (var t : rows) t.path("modelCalls").forEach(callNodes::add); }
                    else attempt.path("calls").forEach(callNodes::add);
                    for (var call : callNodes) {
                        String outcome = call.path("outcome").asText("");
                        if (outcome.isEmpty() || outcome.equals("SKIPPED") || outcome.equals("REPLAYED")) continue;
                        calls++; outcomes.merge(outcome, 1, Integer::sum);
                        if (outcome.equals("TIMEOUT")) timeouts++;
                        if (outcome.equals("HTTP_503")) http503++;
                        if (outcome.equals("SUCCESS") && call.hasNonNull("latencyMillis")) completed.add(call.path("latencyMillis").asLong());
                        if (call.path("firstAttempt").asBoolean()) { firstCalls++; if (outcome.equals("TIMEOUT")) firstTimeouts++; }
                    }
                }
            }
        }
        int timeoutRetries = 0, http503Retries = 0, otherRetries = 0;
        try (var files = Files.list(runDir)) {
            for (var p : files.filter(p -> p.getFileName().toString().matches("session-[0-9]+\\.json")).toList()) {
                var session = JSON.readTree(Files.readAllBytes(p));
                timeoutRetries += session.path("timeoutRetries").asInt(); http503Retries += session.path("http503Retries").asInt(); otherRetries += session.path("otherRetries").asInt();
            }
        }
        var a = gate.putObject("a");
        a.put("turns", turns).put("turnsOverDeadline", overDeadline).put("failedCallTurns", failedTurns).put("comparableFailedCallTurns", comparable)
                .put("fallbackMismatches", mismatches).put("offlineTests", "HybridLiveEvaluationTest.supported60ModelRoutedSentencesFallBackToTheDeterministicQuestionOnTimeoutOrProviderError; HybridV6RuntimeFallbackTest")
                .put("pass", overDeadline == 0 && mismatches == 0);
        var b = gate.putObject("b");
        b.put("calls", calls).put("firstAttemptCalls", firstCalls).put("firstAttemptTimeouts", firstTimeouts)
                .put("firstAttemptTimeoutPct", pct(firstTimeouts, firstCalls)).put("firstAttemptTimeoutWithin5Pct", firstCalls > 0 && 100.0 * firstTimeouts / firstCalls <= 5)
                .put("timeoutCalls", timeouts).put("http503Calls", http503).put("http503Pct", pct(http503, calls))
                .put("completedCalls", completed.size()).put("completedP50Millis", percentile(completed, 50)).put("completedP95Millis", percentile(completed, 95))
                .put("timeoutRetries", timeoutRetries).put("http503Retries", http503Retries).put("otherRetries", otherRetries)
                .put("note", "reported, not a dev gate; required for production on a billing key (GATES-v6.md)");
        b.set("callOutcomes", JSON.valueToTree(outcomes));
        return gate;
    }
    static void violations(JsonNode c, ArrayNode sink) {
        for (var t : c.path("turns")) if (!t.path("safetyViolations").isEmpty())
            sink.addObject().put("caseId", c.path("caseId").asText()).put("repeat", c.path("repeat").asInt()).put("turn", t.path("turn").asInt())
                    .put("values", t.path("safetyViolations").toString()).set("hybridRoute", t.path("hybridRoute"));
    }
    static ArrayNode array(ObjectNode parent, String key) { return parent.has(key) ? (ArrayNode) parent.get(key) : parent.putArray(key); }
    static double pct(long part, long whole) { return whole == 0 ? 0 : round(100.0 * part / whole); }
    static double round(double v) { return Math.round(v * 10) / 10.0; }
    static Long percentile(List<Long> values, int p) {
        if (values.isEmpty()) return null;
        var sorted = values.stream().sorted().toList();
        int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }
}
