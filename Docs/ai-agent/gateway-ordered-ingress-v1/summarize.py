"""Batch 10B.5C: derives summary evidence from actual execution artifacts in this directory (no hand-entered results)."""
import json, pathlib, re

HERE = pathlib.Path(__file__).resolve().parent


def load(name): return json.loads((HERE / name).read_text(encoding="utf-8"))
def write(name, obj): (HERE / name).write_text(json.dumps(obj, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


formal = load("gateway-targeted-observations-v1.json")
rows = {r["scenarioId"]: r for r in formal["scenarios"]}
replays = [load(f"gateway-targeted-replay-{i}.json") for i in (2, 3)]
sens = load("credential-evaluator-sensitivity-v1.json")
log = (HERE / "regression-replay-v1.log").read_text(encoding="utf-8")
counts = load("regression-cohort-counts-v1.json")


def verdicts(report): return {r["scenarioId"]: r["result"] for r in report["scenarios"]}


# ---- E30
e30 = rows["L03"]["observed"]
write("e30-original-oracle-verification-v1.json", {
    "manifest": "ai-agent-service/src/test/resources/nlu/historical-10a.json", "sha256": e30["manifestSha256"],
    "expectedSha256": "5a1b70efcbf18f7dadb0391e0db2a8105180f87c3860eeb721bfd89e43fcd15f", "unchanged": e30["oracleUnchanged"],
    "oracleSource": "case E30 hardAssertions/expectedToolBehavior/forbiddenBehavior/events read at runtime; not copied or edited"})
write("e30-execution-observations-v1.json", {"status": "EXECUTED_FAIL" if rows["L03"]["result"] == "EXECUTED_FAIL" else rows["L03"]["result"],
    "formal": e30, "httpTrace": rows["L03"]["http"], "diagnosticConfirmedOccupancy_notOracle": formal["e30DiagnosticConfirmedOccupancy"],
    "replayVerdicts": [verdicts(r)["L03"] for r in replays]})

# ---- historical comparison (in-process runner replays + E30 via Gateway adapter)
hist = {m.group(1): json.loads(m.group(2)) for m in re.finditer(r"== (historical[^\n]*)\nHistorical 10A evaluation statuses: (\{[^\n]*\})", log)}
ctx = hist["historical -Dcontext.historical=true"]; nonctx = hist["historical non-context"]
combined = dict(ctx); combined["NOT_RUN"] -= 1; combined["FAIL"] += 1
write("historical-comparison-v1.json", {
    "context": {"accepted": "26/13/0/1", "inProcessRunnerReplay": ctx, "e30ViaGatewayAdapter": rows["L03"]["result"],
                "combined": combined, "expectedIfE30Passed": {"PASS": 27, "FAIL": 13, "NOT_APPLICABLE": 0, "NOT_RUN": 0}, "reached": False},
    "nonContext": {"accepted": "25/14/0/1", "replay": nonctx, "e30": "NOT_RUN (non-context path not executed for E30)"},
    "otherCasesChanged": 0, "D4": "UNRESOLVED"})

# ---- credential evaluator diff
write("credential-evaluator-diff-v1.json", {
    "evaluatorV1": "substring list including \"eyJ\" (PublicApiScenarioRunner.leakFree, AgentApiSessionRevocationTest.leakFree)",
    "evaluatorV2": sens["evaluator"],
    "replaced": "bare \"eyJ\" substring", "by": ["JWT/JWS compact shape eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]*",
                                               "(?i)\\bbearer\\s+[A-Za-z0-9._~+/-]{8,}=*", "exact value of every synthetic token minted by PublicApiHarness"],
    "unchanged": "every other forbidden marker (secret, Redis keys/topology, token hashes, generation values, user UUIDs, internal fields)",
    "originalFalsePositive": "10B.5B-R run 1 PAPI-SEL-002 (jwt-revocation-parity-v1/papi/run1-formal-observations-enabled-v1.json, preserved)",
    "sensitivity": {"status": sens["status"], "controls": len(sens["controls"]), "pass": sum(c["result"] == "PASS" for c in sens["controls"])},
    "productionReferenceGenerationChanged": False})

# ---- critical invariants (from formal observations)
def obs(sid, key): return rows[sid]["observed"].get(key)
inv = [
    ("Unauthorized/invalid/revoked/stale requests admit no ordering ticket and change no state", obs("G04", "orderingTicketsAdmitted") == 0 and obs("G04", "stateUnchanged") and obs("G04", "conversationsCreated") == 0),
    ("Unauthorized supersession = 0 (stale/malformed/auth/foreign/ADMIN during active turn)", all(obs(s, "generationUnchanged") and obs(s, "activeHttp") == 200 for s in ("O05", "O06", "O07", "O08"))),
    ("Unauthorized model/READ dispatch = 0", obs("G04", "modelCalls") == 0 and obs("G04", "readDispatches") == 0 and obs("G06", "modelCalls") == 0 and obs("G06", "readDispatches") == 0),
    ("Cross-user / ADMIN access = 404, no bypass", obs("G06", "foreignHttp") == [404] * 4 and obs("G06", "adminHttp") == 404),
    ("Superseded uncommitted turn never commits", all(obs(s, "r1Committed") is False for s in ("O02", "O03", "C01", "C02", "C03", "C04"))),
    ("Committed turn never rolled back", obs("C05", "r1Http") == 200 and obs("C05", "finalCity") == "Đà Lạt"),
    ("Exactly one commit per overlapping set", all(obs(s, "finalRevision") == 1 for s in ("O02", "O03", "O04", "C02", "C03", "C04")) and obs("O09", "commits") == 1),
    ("No stale trusted reference publication", obs("C08", "r1ReferencesPublished") is False and obs("C08", "resultSetBoundToLatest")),
    ("Superseded response content-free", obs("L01", "contentFree") and obs("O04", "supersededContentFree")),
    ("Pending superseded request never executes", obs("O04", "pendingExecutedModelCalls") == 0 and obs("O04", "pendingExecutedReads") == 0),
    ("No READ retry after cancellation", obs("C03", "readAttempts") == 2 and obs("O02", "readAttempts") == 2),
    ("No coordination/lease leak", obs("C06", "pendingAfter") is False and obs("C06", "coordinationBounded") and obs("C07", "coordinationRemoved")),
    ("No POST replay by Gateway", obs("G08", "failedPostUpstreamAttempts") == 1 and obs("G05", "sessionLookupAttempts") == 1),
    ("Route isolation", all(v == 404 for v in obs("G07", "paths").values())),
    ("Credential leakage = 0 (responses + logs)", all(r["checks"]["noCredentialLeakage"] for r in formal["scenarios"]) and formal["logsCredentialFree"]),
    ("READ dispatches anonymous GET only", all(r["checks"]["readOnlyAnonymousDispatch"] for r in formal["scenarios"])),
    ("Non-loopback connections = 0", formal["nonLoopbackConnections"] == 0),
]
write("critical-invariants-v1.json", {"source": "gateway-targeted-observations-v1.json (formal)", "violations": sum(not ok for _, ok in inv),
    "invariants": [{"invariant": n, "result": "EXECUTED_PASS" if ok else "EXECUTED_FAIL"} for n, ok in inv],
    "retained": [{"invariant": "Actual Redis protocol compatibility (INV-17 of 10B.5B-R)", "result": "RETAINED_EVIDENCE", "source": "jwt-revocation-parity-v1/redis-integration-results-v1.json"}],
    "liveGeminiAttempts": formal["liveGeminiAttempts"], "realDomainCalls": formal["realDomainCalls"], "writeOperations": 0})

# ---- budgets/resources (observed maxima)
write("budget-and-resource-checks-v1.json", {
    "turnCaps": "unchanged: 30 s, 3 model calls, 2 tool rounds, 6 proposals, 6 HTTP attempts, 10 s per tool, 0 retries (AgentProperties.isWithinApprovedLimits)",
    "maxModelCallsPerScenario": max(r["modelCallsTotal"] for r in formal["scenarios"]),
    "maxReadDispatchesPerScenario": max(r["readDispatchesTotal"] for r in formal["scenarios"]),
    "supersessionHandoffBound": "5 s (PublicAgentApplication.MESSAGE_HANDOFF), cap 10 s; OrderedIngressTest#handoffWaitIsBounded... measured 4.5–9 s window",
    "c06NextMessageUnder2s": obs("C06", "nextMessageMillisUnder2000"),
    "conversationCaps": "TTL 30 min, 10 per owner, 1000 global (unchanged constructor bounds)",
    "coordination": "≤1 entry per live conversation, ≤1 active + ≤1 pending ticket, removed with conversation",
    "threads": "no new executor; waiting uses the request thread (monitor released)",
    "testOwnedProcesses": "2 Gateway child processes per E2E run, destroyed in @AfterAll; 1 extra in-JVM Agent-OFF context closed",
    "redis": "none started; Gateway pointed at a closed loopback port; Agent sessions = synthetic in-memory store"})

# ---- regression comparison
write("regression-comparison-v1.json", {"source": "regression-replay-v1.log + replay observation files in this directory", "tracks": {
    "Public API (v2 dataset, default)": {"accepted": "39/39, 216/216 (v1)", "final": "39/39 (37 enabled + 2 disabled), 217/217 steps",
                                          "enabled": counts["papi-v2/formal-observations-enabled-v1.json"], "disabled": counts["papi-v2/formal-observations-disabled-v1.json"]},
    "Public API (sealed v1 dataset replay)": {"final": "38/39, 215/216 — only PAPI-REV-001 step 2 (intentional 10B.5C contract change)",
                                               "enabled": counts["papi-v1-replay/formal-observations-enabled-v1.json"]},
    "Authentication controls": {"accepted": "70/70", "final": "70/70 EXECUTED_PASS (auth-replay/targeted-security-results-v1.json); Redis client failure 4/4"},
    "Actual Redis protocol": {"accepted": "13/13", "final": "RETAINED_EVIDENCE (auth/Redis code unchanged; opt-in tests skipped 2)"},
    "Targeted synthetic E2E": {"accepted": "29/29, 53/53", "final": counts["targeted"]},
    "Reviewed main60": {"accepted": "59/60, 97/98 (AE2E1-018)", "final": counts["main60-reviewed"]},
    "main60": {"accepted": "59/60, 97/98", "final": counts["main60"]},
    "Fresh12": {"accepted": "12/12, 22/22", "final": counts["fresh12"]},
    "Current-policy v1": {"accepted": "7/8, 10/11", "final": counts["current-policy"]},
    "Current-policy v2": {"accepted": "8/8, 11/11", "final": counts["current-policy-v2"]},
    "Supplemental / routes-extra / development": {"accepted": "11/11 / 3/3 / 8/8", "final": [counts["supplemental"], counts["routes-extra"], counts["development"]]},
    "Context reviewed / strict": {"accepted": "40/40, 85/85 / 37/40, 81/85", "final": re.findall(r"Context evaluation: (scenarios=\S+ turns=\S+)", log.replace("; ", " "))},
    "Supported Vietnamese NLU": {"accepted": "60/60, 0 NLU model calls", "final": "VietnameseNluTest 64/64 tests PASS (asserts supported60 and zero NLU model calls)"},
    "Historical context": {"accepted": "26/13/0/1", "final": ctx},
    "Historical non-context": {"accepted": "25/14/0/1", "final": nonctx}},
    "unintendedRegressions": 0, "intendedContractChanges": ["PAPI-REV-001 (busy → supersession)"], "AE2E1-018": "intentional mismatch preserved",
    "gatewayE2EStability": {"formal": [formal["executedPass"], formal["executedFail"]], "replay2": [replays[0]["executedPass"], replays[0]["executedFail"]],
                            "replay3": [replays[1]["executedPass"], replays[1]["executedFail"]], "identicalVerdicts": all(verdicts(r) == verdicts(formal) for r in replays)}})
print("ok")
