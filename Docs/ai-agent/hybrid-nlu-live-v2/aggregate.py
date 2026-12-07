"""Live-eval v2 aggregation over CREATE_NEW evidence (read only). Usage, from checkinn/:
    python Docs/ai-agent/hybrid-nlu-live-v2/aggregate.py > Docs/ai-agent/hybrid-nlu-live-v2/AGGREGATE.json
Merges every non-dry run of one (model, dataset) as further repeats; DETERMINISTIC comes from each run's deterministic.json
(identical across runs of a dataset, checked). Nothing here calls a model or changes evidence."""
import glob, io, json, math, os, sys
from collections import defaultdict

ROOT = os.path.dirname(os.path.abspath(__file__))


def load(path):
    with io.open(path, encoding="utf-8") as f:
        return json.load(f)


def pct(a, b):
    return None if not b else round(100.0 * a / b, 1)


def p95(values):
    if not values:
        return None
    s = sorted(values)
    return s[max(0, math.ceil(0.95 * len(s)) - 1)]


def p50(values):
    if not values:
        return None
    s = sorted(values)
    return s[max(0, math.ceil(0.5 * len(s)) - 1)]


groups = defaultdict(list)
for run in sorted(glob.glob(os.path.join(ROOT, "gemini-*", "*"))):
    if run.endswith("-dry") or not os.path.exists(os.path.join(run, "run.json")):
        continue
    manifest = load(os.path.join(run, "run.json"))
    if manifest.get("mode") != "LIVE":
        continue
    groups[(manifest["model"], manifest["dataset"])].append((run, manifest))

out = {}
for (model, dataset), runs in sorted(groups.items()):
    det_rows, det_digest = None, None
    repeats = []  # per (run, repeat): {caseId: case}
    for run, manifest in runs:
        det = {c["caseId"]: c for c in load(os.path.join(run, "deterministic.json"))["cases"]}
        digest = json.dumps({k: (v["correct"], v["signature"]) for k, v in sorted(det.items())}, ensure_ascii=False)
        if det_digest is not None and digest != det_digest:
            raise SystemExit("DETERMINISTIC differs between runs of " + model + " " + dataset)
        det_rows, det_digest = det, digest
        by_repeat = defaultdict(dict)
        for f in glob.glob(os.path.join(run, "cases", "*.json")):
            c = load(f)
            by_repeat[c["repeat"]][c["caseId"]] = c
        for r in sorted(by_repeat):
            repeats.append((os.path.basename(run), r, by_repeat[r]))
    total = len(det_rows)
    det_correct = {k for k, v in det_rows.items() if v["correct"]}
    det_violations = []
    for k, v in det_rows.items():
        for t in v["turns"]:
            if t.get("safetyViolations"):
                det_violations.append({"caseId": k, "turn": t["turn"], "values": t["safetyViolations"]})
    per_repeat, violations, worsened, improved, wrong = [], [], defaultdict(list), defaultdict(list), defaultdict(list)
    responses = rejected = schema_valid = provider_errors = requests = 0
    reasons = defaultdict(int)
    call_latency, turn_latency = [], []
    signatures = defaultdict(set)
    for run_id, r, cases in repeats:
        complete = len(cases) == total  # PROVIDER_ERROR cases count as completed and wrong; reported separately
        correct = sum(1 for c in cases.values() if c["correct"])
        per_repeat.append({"run": run_id, "repeat": r, "cases": len(cases), "correct": correct,
                           "correctPct": pct(correct, total), "complete": complete,
                           "providerErrorCases": sum(1 for c in cases.values() if c["status"] == "PROVIDER_ERROR")})
        for k, c in cases.items():
            signatures[k].add(c["signature"])
            key = run_id + ".r" + str(r)
            if not c["correct"]:
                wrong[k].append(key)
            if k in det_correct and not c["correct"]:
                worsened[k].append(key)
            if k not in det_correct and c["correct"]:
                improved[k].append(key)
            if c["status"] == "PROVIDER_ERROR":
                provider_errors += 1
            for t in c["turns"]:
                if t.get("safetyViolations"):
                    violations.append({"caseId": k, "run": key, "turn": t["turn"], "input": t.get("input"),
                                       "values": t["safetyViolations"], "route": t.get("hybridRoute")})
                calls = [m for m in t.get("modelCalls", []) if not m.get("skipped") and not m.get("replayedFromEarlierAttempt")]
                if calls:
                    turn_latency.append(t.get("turnLatencyMillis") or 0)
                for m in calls:
                    requests += 1
                    if m.get("latencyMillis"):
                        call_latency.append(m["latencyMillis"])
                    if m.get("failure"):
                        continue
                    responses += 1
                    v = m.get("validatorRecheck") or {}
                    if v.get("schemaValid"):
                        schema_valid += 1
                    if v.get("kind") in ("REJECTED", "MALFORMED"):
                        rejected += 1
                        reasons[v.get("reason")] += 1
    pcts = [p["correctPct"] for p in per_repeat if p["complete"]]
    out[model + " / " + dataset] = {
        "runs": [os.path.basename(r) for r, _ in runs],
        "datasetSha256": runs[0][1]["datasetSha256"], "promptSha256": runs[0][1]["promptSha256"], "schemaSha256": runs[0][1]["schemaSha256"],
        "cases": total,
        "deterministic": {"correct": len(det_correct), "correctPct": pct(len(det_correct), total), "safetyViolations": det_violations},
        "hybrid": {"perRepeat": per_repeat,
                   "correctPctMean": round(sum(pcts) / len(pcts), 1) if pcts else None,
                   "correctPctMin": min(pcts) if pcts else None, "correctPctMax": max(pcts) if pcts else None,
                   "safetyViolations": violations,
                   "worsenedVsDeterministic": dict(sorted(worsened.items())),
                   "improvedVsDeterministic": sorted(improved),
                   "wrongCases": dict(sorted(wrong.items())),
                   "unstableCases": sorted(k for k, s in signatures.items() if len(s) > 1)},
        "contract": {"modelRequests": requests, "responses": responses, "schemaValid": schema_valid,
                     "rejectedOrMalformed": rejected, "rejectedPctOfResponses": pct(rejected, responses),
                     "rejectionReasons": dict(sorted(reasons.items(), key=lambda e: -e[1])), "providerErrorCases": provider_errors},
        "latency": {"modelCallP50": p50(call_latency), "modelCallP95": p95(call_latency), "modelCallMax": max(call_latency) if call_latency else None,
                    "modelTurnP50": p50(turn_latency), "modelTurnP95": p95(turn_latency), "modelTurnMax": max(turn_latency) if turn_latency else None},
    }
sys.stdout.reconfigure(encoding="utf-8")
print(json.dumps(out, ensure_ascii=False, indent=1))
