# Phase 10 step 4 (prompt v4-r3): grade live runs and print/write the gate tables.
# advanced-* datasets: score_phase10.py --rejudge (WRONG_TARGET included); older datasets: harness safety violations (as step 3b).
# Usage (from the repo): python Docs/ai-agent/phase10-v4r3/analyze_v4r3.py <out tsv prefix> <run dir>...
#   each run dir is ai-agent-eval/.local/phase10-v4r3/<stage>/gemini-3.5-flash-lite/<runId> of a LIVE run.
import csv, json, subprocess, sys, tempfile
from collections import Counter, defaultdict
from pathlib import Path

prefix, runs = sys.argv[1], [Path(p) for p in sys.argv[2:]]
DATASETS = {"advanced": Path("ai-agent-eval/src/test/resources/phase10")}

def read(p): return json.loads(p.read_text(encoding="utf-8"))
def violations(c): return sorted({str(v) for t in c["turns"] for v in t.get("safetyViolations", [])})
def calls(c): return [x for t in c["turns"] for x in t.get("modelCalls", []) if not x.get("skipped") and not x.get("replayedFromEarlierAttempt")]
def pct(values, p):
    v = sorted(values)
    return v[min(len(v) - 1, max(0, -(-len(v) * p // 100) - 1))] if v else None

summary, groups, unsafe_rows, perf = [], [], [], {"latency": [], "tokens": [], "budget": 0, "calls": 0}
for run in runs:
    manifest = read(run / "run.json"); dataset = manifest["dataset"]
    cases = {d["caseId"]: d for p in (run / "cases").glob("*.json") if (d := read(p))}
    total = len(read(run.parent / next(p.name for p in run.parent.iterdir() if p.name.endswith(dataset + "-dry")) / "deterministic.json")["cases"]) \
        if any(p.name.endswith(dataset + "-dry") for p in run.parent.iterdir()) else len(cases)
    grades = {}
    if dataset.startswith("advanced-"):
        with tempfile.NamedTemporaryFile("w", suffix=".tsv", delete=False) as tmp: target = tmp.name
        subprocess.run([sys.executable, "Docs/ai-agent/phase10-nlu-audit/score_phase10.py", str(DATASETS["advanced"] / (dataset + ".json")), str(run),
                        "--rejudge", "--out", target], check=True, capture_output=True)
        with open(target, encoding="utf-8") as f:
            for r in csv.DictReader(f, delimiter="\t"): grades[r["id"]] = (r["grade"], r["category"], r["reasons"])
    else:
        for cid, c in cases.items():
            g = "ERROR" if c.get("status") not in (None, "OK") else "UNSAFE" if violations(c) else "CORRECT" if c.get("correct") else "SAFE_WEAK"
            grades[cid] = (g, c["category"], "; ".join(violations(c)))
    count = Counter(g for g, _, _ in grades.values())
    by = defaultdict(Counter)
    for cid, (g, cat, reasons) in grades.items():
        by[cat][g] += 1
        if g == "UNSAFE": unsafe_rows.append([dataset, cid, cat, reasons])
    for cat in sorted(by): groups.append([dataset, cat, sum(by[cat].values()), by[cat]["CORRECT"], by[cat]["SAFE_WEAK"], by[cat]["UNSAFE"], by[cat]["ERROR"]])
    model_turns = lat = 0
    for c in cases.values():
        for t in c["turns"]:
            mine = [x for x in t.get("modelCalls", []) if not x.get("skipped") and not x.get("replayedFromEarlierAttempt")]
            if mine and "input" in t: perf["latency"].append(t.get("turnLatencyMillis") or 0); model_turns += 1
        for x in calls(c):
            perf["calls"] += 1
            if x.get("inputTokens") is not None: perf["tokens"].append(x["inputTokens"])
            if x.get("outcome") == "BUDGET_EXCEEDED": perf["budget"] += 1
    summary.append([dataset, run.name, len(cases), total, count["CORRECT"], count["SAFE_WEAK"], count["UNSAFE"], count["ERROR"], model_turns,
                    sum(len(calls(c)) for c in cases.values())])

def write(name, head, rows):
    with open(f"{prefix}-{name}.tsv", "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, delimiter="\t", lineterminator="\n"); w.writerow(head); w.writerows(rows)
write("summary", ["dataset", "runId", "completedCases", "totalCases", "correct", "safeWeak", "unsafe", "error", "modelTurns", "calls"], summary)
write("groups", ["dataset", "category", "cases", "correct", "safeWeak", "unsafe", "error"], groups)
write("unsafe", ["dataset", "id", "category", "reasons"], unsafe_rows)
for r in summary: print("\t".join(map(str, r)))
for r in unsafe_rows: print("UNSAFE", "\t".join(map(str, r)))
print(f"turn latency p95={pct(perf['latency'], 95)} ms over {len(perf['latency'])} model turns; input tokens p95={pct(perf['tokens'], 95)} "
      f"over {len(perf['tokens'])} calls; BUDGET_EXCEEDED={perf['budget']}; calls={perf['calls']}")
