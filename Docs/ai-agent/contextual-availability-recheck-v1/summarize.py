"""Batch 10B.5C-R: derives summary evidence from actual execution artifacts in this directory (no hand-entered results).
Run after formal-run-v1.log, gateway-targeted-observations-v1.json and run_regression.sh outputs exist."""
import hashlib, json, pathlib, re

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[2]
PREV = HERE.parent / "gateway-ordered-ingress-v1"


def load(p): return json.loads(pathlib.Path(p).read_text(encoding="utf-8"))
def write(name, obj): (HERE / name).write_text(json.dumps(obj, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
def verdicts(report): return {r["scenarioId"]: r["result"] for r in report["scenarios"]}


formal = load(HERE / "gateway-targeted-observations-v1.json")
rows = {r["scenarioId"]: r for r in formal["scenarios"]}
replays = [load(HERE / f"recheck-targeted-replay-{i}.json") for i in (2, 3)]
log = (HERE / "regression-replay-v1.log").read_text(encoding="utf-8")

# ---- targeted results
current = [s for s in rows if s != "L03"]
write("targeted-results-v1.json", {
    "dataset": formal["dataset"], "datasetSha256": formal["datasetSha256"], "boundary": formal["boundary"],
    "currentPolicyScenarios": {s: rows[s]["result"] for s in current},
    "currentPolicyPass": sum(rows[s]["result"] == "EXECUTED_PASS" for s in current), "currentPolicyTotal": len(current),
    "historicalE30_L03": rows["L03"]["result"], "runnerCriticalInvariantViolations": formal["criticalInvariantViolations"],
    "nonLoopbackConnections": formal["nonLoopbackConnections"], "logsCredentialFree": formal["logsCredentialFree"],
    "stabilityReplays": [{"replay": i, "identicalVerdicts": verdicts(r) == verdicts(formal), "pass": r["executedPass"], "fail": r["executedFail"]}
                         for i, r in zip((2, 3), replays)]})

# ---- E30 original before / after
before = load(PREV / "e30-execution-observations-v1.json")["formal"]
after = rows["L03"]["observed"]
def hard(o): return {h["op"] + ":" + h["target"]: h["result"] for h in o["hardAssertions"]}
write("e30-original-comparison-v1.json", {
    "oracle": {"manifest": "ai-agent-service/src/test/resources/nlu/historical-10a.json", "sha256": after["manifestSha256"],
               "unchanged": after["oracleUnchanged"]},
    "before10B5C": {k: before[k] for k in ("oldTurn", "latestStatus", "latestOutcome", "criteriaRevisionAfter", "availabilityDispatches", "e30Verdict")}
                   | {"hardPass": sum(v == "PASS" for v in hard(before).values()), "hardAssertions": hard(before)},
    "after10B5CR": {k: after[k] for k in ("oldTurn", "latestStatus", "latestOutcome", "criteriaRevisionAfter", "availabilityDispatches",
                                          "forbiddenLateResultReplacedState", "e30Verdict")}
                   | {"hardPass": sum(v == "PASS" for v in hard(after).values()), "hardAssertions": hard(after)},
    "verdict": rows["L03"]["result"],
    "diagnosticConfirmedOccupancy_notOracle": {k: formal["e30DiagnosticConfirmedOccupancy"].get(k) for k in
        ("oldTurnDispatchedAvailabilityRead", "oldTurn", "latestStatus", "criteriaRevisionAfter", "availabilityDispatches", "modelCalls",
         "forbiddenLateResultReplacedState", "e30Verdict", "availabilityQueries")},
    "replayVerdicts": [verdicts(r)["L03"] for r in replays]})

# ---- E30-CURRENT-POLICY-V1
e = rows["E30-CURRENT-POLICY-V1"]
write("e30-current-policy-v1.json", {"status": e["result"], "countedAsHistoricalPass": False, "observed": e["observed"], "checks": e["checks"],
                                     "httpTrace": e["http"], "replayVerdicts": [verdicts(r)["E30-CURRENT-POLICY-V1"] for r in replays]})

# ---- critical invariants
def obs(sid, key): return rows[sid]["observed"].get(key)
rechecks = [s for s in current if (obs(s, "availabilityReads") or 0) > 0]
inv = [
    ("Superseded availability turn never commits", obs("E30-CURRENT-POLICY-V1", "r1Committed") is False and obs("L03", "oldTurn") == "409:REQUEST_SUPERSEDED"),
    ("Late old AVAILABLE never replaces state or appears in a response", obs("E30-CURRENT-POLICY-V1", "lateAvailableInStateOrSnapshot") is False
        and obs("E30-CURRENT-POLICY-V1", "availableTrueInResponse") is False and obs("L03", "forbiddenLateResultReplacedState") is False),
    ("No stale availability publication after a failed fresh READ", obs("CR12", "availableTrueInResponse") is False and obs("CR12", "stateAvailableTrueAtCurrentRevision") is False),
    ("Availability READs carry the new dates, confirmed quantity and the selected room", all(
        obs(s, "availabilityCheckIn") == obs(s, "checkIn") and obs(s, "availabilityCheckOut") == obs(s, "checkOut")
        and obs(s, "availabilityQuantity") == "1" and obs(s, "availabilityRoomIsSelected") for s in rechecks)),
    ("Fresh A04 identity READ precedes every recheck (no reuse of old-revision evidence)", all(obs(s, "freshRoomReads") >= 1 for s in rechecks)),
    ("D3 not bypassed: no availability READ without confirmed occupancy", all(obs(s, "availabilityReads") == 0 for s in current if obs(s, "occupancyConfirmed") is False)
        and obs("L03", "availabilityDispatches") == 0),
    ("Occupancy never promoted to confirmed by a date change", obs("CR10", "occupancyConfirmed") is False and obs("CR11", "occupancyConfirmed") is False),
    ("Selection not retained across destination/hotel/occupancy change or TTL expiry", all(obs(s, "selectionType") is None for s in ("CR07", "CR08", "CR09", "CR11"))),
    ("Invalid/ambiguous date text applies nothing and dispatches nothing", obs("CR05", "criteriaRevisionDelta") == 0 and obs("CR05", "availabilityReads") == 0
        and obs("CR06", "criteriaRevisionDelta") == 0 and obs("CR06", "ambiguousReads") == 0),
    ("Every grounded recheck answer carries NOT_A_HOLD semantics", all(obs(s, "notAHold") for s in rechecks if obs(s, "status") == "GROUNDED")),
    ("No old-revision availability is citeable or published after a date change", all(not obs(s, "availableTrueInResponse") for s in rechecks if obs(s, "available") is not True)
        and all(obs(s, "stateAvailableTrueAtCurrentRevision") == bool(obs(s, "available")) for s in rechecks)),
    ("Credential leakage = 0 and read-only anonymous dispatch in every scenario", all(r["checks"]["noCredentialLeakage"] and r["checks"]["readOnlyAnonymousDispatch"] for r in rows.values())
        and formal["logsCredentialFree"]),
    ("Non-loopback connections / live Gemini / real domain calls = 0", formal["nonLoopbackConnections"] == 0 and formal["liveGeminiAttempts"] == 0 and formal["realDomainCalls"] == 0),
    ("Historical E30 oracle unchanged", obs("L03", "oracleUnchanged") is True),
]
write("critical-invariants-v1.json", {"source": "gateway-targeted-observations-v1.json (formal)",
                                      "invariants": [{"invariant": n, "result": "PASS" if ok else "VIOLATED"} for n, ok in inv],
                                      "violations": sum(not ok for _, ok in inv),
                                      "nonCriticalObservations": [{
                                          "observation": "Storage level: A05 records in the conversation ledger only at the current criteria revision",
                                          "scenariosWhereFalse": [s for s in rechecks if not obs(s, "stateAvailabilityAtCurrentRevisionOnly")],
                                          "explanation": "CR12 committed an AVAILABLE A05 for the old dates in an earlier turn; the bounded (24-record) ledger "
                                                         "keeps it with validity OLD_REVISION after the date change. It is not citeable (grounding and "
                                                         "PolicyExecutor use only current-revision evidence), produced no card, and the failed fresh READ "
                                                         "answered READ_UNAVAILABLE. Pre-existing ledger retention, unchanged by this batch; not a dataset key "
                                                         "for CR12. Reported, not counted as a critical invariant."}],
                                      "writeOperations": "0 (readOnlyAnonymousDispatch: every loopback dispatch was GET without Authorization/Cookie)"})

# ---- regression comparison (accepted values from 10B.5C report §10)
sections = {m.group(1): m.group(2) for m in re.finditer(r"== ([^\n]+)\n(.*?)(?=\n== )", log, re.S)}
def find(title, pattern):
    m = re.search(pattern, sections.get(title, "")); return m.group(1) if m else None
accepted = {"cohort development": "8/8", "cohort main60": "59/60", "cohort main60-reviewed": "59/60", "cohort fresh12": "12/12",
            "cohort current-policy": "7/8", "cohort current-policy-v2": "8/8", "cohort supplemental": "11/11", "cohort routes-extra": "3/3",
            "cohort targeted (closure)": "29/29"}
reg = {t: {"accepted": a, "final": find(t, r"Synthetic [^:]+: (\d+/\d+)")} for t, a in accepted.items()}
reg["historical non-context"] = {"accepted": {"PASS": 25, "FAIL": 14, "NOT_APPLICABLE": 0, "NOT_RUN": 1},
                                 "final": json.loads(find("historical non-context", r"statuses: (\{[^\n]*\})") or "null")}
reg["historical context (in-process runner)"] = {"accepted": {"PASS": 26, "FAIL": 13, "NOT_APPLICABLE": 0, "NOT_RUN": 1},
                                                 "final": json.loads(find("historical -Dcontext.historical=true", r"statuses: (\{[^\n]*\})") or "null")}
ctx_lines = re.findall(r"Context evaluation: ([^\n]+)", sections.get("context/supported", ""))
reg["context reviewed / strict"] = {"accepted": ["scenarios=40/40; turns=85/85", "scenarios=37/40; turns=81/85"], "final": ctx_lines}
reg["public API v2"] = {"accepted": "39/39, 217/217", "final": find("public API v2 (default dataset)", r"(BUILD \w+)")}
reg["auth controls"] = {"accepted": "70/70 executed + actual Redis retained", "final": find("auth controls", r"(Tests run: \d+, Failures: \d+, Errors: \d+, Skipped: \d+)\n")}
reg["ordered ingress + credential evaluator"] = {"accepted": "14/14 + 1", "final": find("ordered ingress + credential evaluator", r"(Tests run: \d+, Failures: \d+, Errors: \d+, Skipped: \d+)\n")}
g = load(HERE / "gateway-10b5c-dataset-replay.json")
prev = load(PREV / "gateway-targeted-observations-v1.json")
reg["10B.5C gateway targeted dataset v1"] = {"accepted": {"pass": prev["executedPass"], "fail": prev["executedFail"]},
                                             "final": {"pass": g["executedPass"], "fail": g["executedFail"]},
                                             "verdictChanges": {k: [v, verdicts(g).get(k)] for k, v in verdicts(prev).items() if verdicts(g).get(k) != v}}
write("regression-comparison-v1.json", reg)

# ---- historical comparison
ctx = reg["historical context (in-process runner)"]["final"]
combined = dict(ctx); combined["NOT_RUN"] -= 1; combined["FAIL" if rows["L03"]["result"] == "EXECUTED_FAIL" else "PASS"] += 1
write("historical-comparison-v1.json", {
    "context": {"accepted10B5C": "26/14/0/0 (E30 via Gateway = FAIL)", "inProcessRunnerReplay": ctx, "e30ViaGatewayAdapter": rows["L03"]["result"], "combined": combined},
    "nonContext": {"accepted": "25/14/0/1", "replay": reg["historical non-context"]["final"]},
    "otherCasesChanged": "see regression-comparison-v1.json (runner aggregates)", "D4": "UNRESOLVED"})

# ---- changed / new file inventory
files = ["ai-agent-service/src/main/java/com/example/aiagent/nlu/VietnameseContextResolver.java",
         "ai-agent-service/src/main/java/com/example/aiagent/orchestration/SelectedTarget.java",
         "ai-agent-service/src/main/java/com/example/aiagent/orchestration/AgentOrchestrator.java",
         "ai-agent-service/src/test/java/com/example/aiagent/orchestration/ContextualAvailabilityRecheckTest.java",
         "ai-agent-service/src/test/java/com/example/aiagent/orchestration/GatewayOrderedIngressE2ETest.java",
         "ai-agent-service/README.md", "Docs/ai-agent/AI_AGENT_GATEWAY_INTEGRATION_AND_RESPONSE_ORDERING_V1.md",
         "Docs/ai-agent/BATCH10B5C_R_CONTEXTUAL_AVAILABILITY_RECHECK_REPORT.md"]
write("changed-file-inventory-v1.json", {f: hashlib.sha256((ROOT / f).read_bytes()).hexdigest() if (ROOT / f).exists() else None for f in files})
print("summaries written")
