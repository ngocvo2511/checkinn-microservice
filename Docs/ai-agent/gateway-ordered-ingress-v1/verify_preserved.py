"""Batch 10B.5C: read-only verification that earlier sealed evidence is untouched (writes only into this directory)."""
import hashlib, json, os, pathlib

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[2]  # checkinn/
DOCS = ROOT / "Docs/ai-agent"
OUT = HERE / "preserved-hash-verification-v1.json"
START = (HERE / "preflight-git-status.txt").stat().st_mtime  # written at batch preflight, before any edit


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def check(name, hashes):
    rows = {"manifest": name, "total": len(hashes), "matched": 0, "mismatch": [], "missing": []}
    for rel, expected in hashes.items():
        p = ROOT / rel
        if not p.exists(): rows["missing"].append(rel)
        elif sha(p) == expected: rows["matched"] += 1
        else: rows["mismatch"].append(rel)
    return rows


def load(rel): return json.loads((ROOT / rel).read_text(encoding="utf-8"))


manifests = [
    check("Docs/ai-agent/full-synthetic-e2e-v1/artifact-hashes-final-v1.json", load("Docs/ai-agent/full-synthetic-e2e-v1/artifact-hashes-final-v1.json")),
    check("Docs/ai-agent/full-synthetic-e2e-closure-v1/targeted-freeze-v1.json", load("Docs/ai-agent/full-synthetic-e2e-closure-v1/targeted-freeze-v1.json")["hashes"]),
    check("Docs/ai-agent/public-agent-api-v1/freeze-v1.json", load("Docs/ai-agent/public-agent-api-v1/freeze-v1.json")["hashes"]),
]
# 10B.5B-R recorded current hashes of the 10B.5B public-agent-api-v1 evidence for future comparison.
prior = load("Docs/ai-agent/jwt-revocation-parity-v1/preserved-hash-verification-v1.json")
papi = next((v for k, v in prior.items() if isinstance(v, dict) and any(str(x).startswith("Docs/ai-agent/public-agent-api-v1/") for x in v)), None)
if papi:
    manifests.append(check("jwt-revocation-parity-v1/preserved-hash-verification-v1.json (public-agent-api-v1 evidence)", papi))

# Source files changed by earlier batches show up as mismatches in their own freezes; this batch's changes are listed.
batch_changes = set()
for group in load("Docs/ai-agent/gateway-ordered-ingress-v1/candidate-freeze-v1.json")["hashes"].values():
    batch_changes.update(group)
for m in manifests:
    m["mismatchChangedByThisBatch"] = [r for r in m["mismatch"] if r in batch_changes]
    m["mismatchNotThisBatch"] = [r for r in m["mismatch"] if r not in batch_changes]

# Any Docs/ai-agent file outside this batch's directory modified after the batch preflight = sealed evidence touched.
OWN_REPORTS = {"BATCH10B5C_GATEWAY_ORDERED_INGRESS_AND_E30_REPORT.md", "AI_AGENT_AUTHENTICATED_ORDERED_INGRESS_AND_SUPERSESSION_V1.md",
               "AI_AGENT_GATEWAY_INTEGRATION_AND_RESPONSE_ORDERING_V1.md", "AI_AGENT_GATEWAY_CONCURRENCY_AND_E30_EVALUATION_V1.md"}  # new in this batch
touched = []
for dirpath, _, files in os.walk(DOCS):
    d = pathlib.Path(dirpath)
    if d == HERE or HERE in d.parents: continue
    for f in files:
        p = d / f
        if p.stat().st_mtime > START and f not in OWN_REPORTS: touched.append(str(p.relative_to(ROOT)).replace("\\", "/"))

OUT.write_text(json.dumps({"batch": "10B.5C", "referenceTime": "mtime of preflight-git-status.txt",
                           "manifests": manifests, "docsFilesModifiedOutsideThisBatchDir": touched,
                           "historicalManifestSha256": sha(ROOT / "ai-agent-service/src/test/resources/nlu/historical-10a.json")},
                          indent=1) + "\n", encoding="utf-8")
print(json.dumps({m["manifest"][:60]: [m["matched"], m["total"], len(m["mismatchChangedByThisBatch"]), len(m["mismatchNotThisBatch"])] for m in manifests}))
print("touched outside batch dir:", touched)
