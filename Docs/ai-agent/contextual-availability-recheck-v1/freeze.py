"""Batch 10B.5C-R candidate freeze: hashes the candidate source, test harness and frozen datasets before the formal run.
Usage: python freeze.py           -> writes candidate-freeze-v1.json (refuses to overwrite)
       python freeze.py --verify  -> recomputes and prints whether every frozen file is unchanged (writes nothing)"""
import datetime, hashlib, json, pathlib, sys

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[2]  # checkinn/
OUT = HERE / "candidate-freeze-v1.json"
AGENT = "ai-agent-service/src/main/java/com/example/aiagent/"
TEST = "ai-agent-service/src/test/java/com/example/aiagent/orchestration/"
FILES = {
    "production": [AGENT + "nlu/VietnameseContextResolver.java", AGENT + "orchestration/SelectedTarget.java", AGENT + "orchestration/AgentOrchestrator.java"],
    "tests": [TEST + "ContextualAvailabilityRecheckTest.java", TEST + "GatewayOrderedIngressE2ETest.java", TEST + "PublicApiHarness.java",
              TEST + "HookedConversationStore.java", TEST + "OrchestrationTest.java"],
    "datasets": ["Docs/ai-agent/contextual-availability-recheck-v1/targeted-dataset-v1.json",
                 "ai-agent-service/src/test/resources/nlu/historical-10a.json"],
}


def sha(rel):
    return hashlib.sha256((ROOT / rel).read_bytes()).hexdigest()


hashes = {group: {rel: sha(rel) for rel in rels} for group, rels in FILES.items()}
if "--verify" in sys.argv:
    frozen = json.loads(OUT.read_text(encoding="utf-8"))["hashes"]
    changed = [rel for group in frozen for rel, h in frozen[group].items() if sha(rel) != h]
    print(json.dumps({"frozenFiles": sum(len(v) for v in frozen.values()), "changedSinceFreeze": changed}))
    sys.exit(1 if changed else 0)
if OUT.exists():
    sys.exit("candidate-freeze-v1.json exists; a new candidate needs a new version")
OUT.write_text(json.dumps({
    "batch": "10B.5C-R", "candidate": "v1", "frozenAt": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
    "note": "Two development Gateway runs (target/ only) preceded this freeze. They found two implementation defects (invalid/ambiguous "
            "stay text reached INVALID_NLU through the safety parse instead of a clarification) and one harness omission (CR12 setup "
            "fields); both were fixed in code/harness, the dataset expectations were not changed. Historical E30 expectations are the "
            "original manifest oracle (historical-10a.json, unchanged).",
    "hashes": hashes}, indent=1) + "\n", encoding="utf-8")
print("frozen", sum(len(v) for v in hashes.values()), "files")
