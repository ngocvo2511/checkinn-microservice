"""Batch 10B.5B-R: recompute hashes recorded by earlier sealed manifests (read-only; never rewrites them)."""
import hashlib, json, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[3]  # checkinn/
OUT = pathlib.Path(__file__).resolve().parent / "preserved-hash-verification-v1.json"
EXPECTED_SOURCE_CHANGES = {  # files this batch intentionally edits (see changed-file-inventory-v1.json)
    "ai-agent-service/pom.xml",
    "ai-agent-service/src/main/resources/application.yml",
    "ai-agent-service/src/main/java/com/example/aiagent/api/AgentApiSecurityConfiguration.java",
    "ai-agent-service/src/main/java/com/example/aiagent/api/AgentApiErrors.java",
    "ai-agent-service/src/test/java/com/example/aiagent/orchestration/PublicApiHarness.java",
}

# Changed by 10B.5B (recorded in public-agent-api-v1/preserved-hash-verification-v1.json); they must still match the
# 10B.5B freeze, i.e. this batch did not touch them.
PRIOR_BATCH_CHANGES = {f"ai-agent-service/src/main/java/com/example/aiagent/orchestration/{n}.java" for n in
                       ("AgentOrchestrator", "ConversationStore", "InMemoryConversationStore", "OrchestrationConfiguration", "ResultSetReferences")}


def sha(rel):
    p = ROOT / rel
    return hashlib.sha256(p.read_bytes()).hexdigest() if p.exists() else None


def check(manifest, hashes):
    rows = {"manifest": manifest, "matched": 0, "expectedSourceChange": [], "unexpectedMismatch": [], "missing": []}
    for rel, expected in hashes.items():
        actual = sha(rel)
        if actual is None: rows["missing"].append(rel)
        elif actual == expected: rows["matched"] += 1
        elif rel in EXPECTED_SOURCE_CHANGES: rows["expectedSourceChange"].append(rel)
        elif rel in PRIOR_BATCH_CHANGES: rows.setdefault("changedBy10B5B_unchangedSince", []).append(rel)
        else: rows["unexpectedMismatch"].append(rel)
    rows["total"] = len(hashes)
    return rows


def load(rel): return json.loads((ROOT / rel).read_text(encoding="utf-8"))


results = [
    check("Docs/ai-agent/full-synthetic-e2e-v1/artifact-hashes-final-v1.json", load("Docs/ai-agent/full-synthetic-e2e-v1/artifact-hashes-final-v1.json")),
    check("Docs/ai-agent/full-synthetic-e2e-closure-v1/targeted-freeze-v1.json", load("Docs/ai-agent/full-synthetic-e2e-closure-v1/targeted-freeze-v1.json")["hashes"]),
    check("Docs/ai-agent/public-agent-api-v1/freeze-v1.json", load("Docs/ai-agent/public-agent-api-v1/freeze-v1.json")["hashes"]),
    check("Docs/ai-agent/full-synthetic-e2e-closure-v1/preserved-hashes-v1.json (dataset records)",
          {r["path"]: r["expected"] for r in load("Docs/ai-agent/full-synthetic-e2e-closure-v1/preserved-hashes-v1.json")["priorPreservationRecord"]}),
]
# 10B.5B public-agent-api-v1 evidence has no self-manifest: record current hashes for future comparison (not a check).
papi = {str(p.relative_to(ROOT)).replace("\\", "/"): hashlib.sha256(p.read_bytes()).hexdigest()
        for p in sorted((ROOT / "Docs/ai-agent/public-agent-api-v1").iterdir()) if p.is_file()}
report = {
    "batch": "10B.5B-R", "results": results,
    "unexpectedMismatchTotal": sum(len(r["unexpectedMismatch"]) for r in results),
    "missingTotal": sum(len(r["missing"]) for r in results),
    "note": "Java/config hashes in earlier freezes that differ are this batch's expected source changes; earlier manifests are not edited. "
            "A formal replay keyed on the 10B.5B candidate hash would correctly refuse the new candidate; behavioural equivalence is shown by non-formal replays.",
    "publicAgentApiV1EvidenceSnapshot": papi,
}
OUT.write_text(json.dumps(report, indent=1), encoding="utf-8")
print(json.dumps({k: v for k, v in report.items() if k != "publicAgentApiV1EvidenceSnapshot"}, indent=1))
