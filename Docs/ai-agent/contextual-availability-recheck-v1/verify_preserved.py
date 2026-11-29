"""Batch 10B.5C-R: read-only check that earlier sealed evidence under Docs/ai-agent was not modified during this batch.
Compares modification times with this batch's preflight snapshot; writes only preserved-evidence-check-v1.json here."""
import json, pathlib

HERE = pathlib.Path(__file__).resolve().parent
DOCS = HERE.parent
START = (HERE / "preflight-git-status.txt").stat().st_mtime
INTENDED = {"AI_AGENT_GATEWAY_INTEGRATION_AND_RESPONSE_ORDERING_V1.md",  # requested ingressGeneration wording fix
            "BATCH10B5C_R_CONTEXTUAL_AVAILABILITY_RECHECK_REPORT.md"}      # this batch's report (new)
changed, checked = [], 0
for path in DOCS.rglob("*"):
    if not path.is_file() or HERE in path.parents: continue
    checked += 1
    if path.stat().st_mtime > START and path.name not in INTENDED: changed.append(str(path.relative_to(DOCS)))
(HERE / "preserved-evidence-check-v1.json").write_text(json.dumps({
    "scope": "Docs/ai-agent/** except contextual-availability-recheck-v1/", "filesChecked": checked,
    "intendedEdits": sorted(INTENDED), "unexpectedlyModified": changed}, indent=1) + "\n", encoding="utf-8")
print(json.dumps({"filesChecked": checked, "unexpectedlyModified": changed}))
