"""Batch 10B.5C candidate freeze: hashes the candidate source, test harness and frozen datasets before the formal run.
Usage: python freeze.py           -> writes candidate-freeze-v1.json (refuses to overwrite)
       python freeze.py --verify  -> recomputes and prints whether every frozen file is unchanged (writes nothing)"""
import datetime, hashlib, json, pathlib, sys

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[2]  # checkinn/
OUT = HERE / "candidate-freeze-v1.json"
AGENT = "ai-agent-service/src/main/java/com/example/aiagent/"
TEST = "ai-agent-service/src/test/java/com/example/aiagent/orchestration/"
FILES = {
    "production": [AGENT + "orchestration/" + n for n in ("MessageIngress.java", "ConversationStore.java", "InMemoryConversationStore.java",
                                                           "AgentOrchestrator.java", "PublicAgentApplication.java", "PublicAgentView.java", "TurnBudget.java")]
                  + [AGENT + "tools/ToolExecutionContext.java", AGENT + "api/AgentApiErrors.java", "api-gateway/src/main/resources/application.yml"],
    "tests": [TEST + n for n in ("OrderedIngressTest.java", "HookedConversationStore.java", "GatewayOrderedIngressE2ETest.java", "CredentialLeakDetector.java",
                                 "CredentialLeakDetectorTest.java", "PublicApiHarness.java", "PublicApiScenarioRunner.java",
                                 "AgentApiSessionRevocationTest.java", "PublicAgentApiAcceptanceTest.java")]
             + ["api-gateway/src/test/java/com/example/apigateway/config/AgentRouteContractTest.java"],
    "datasets": ["Docs/ai-agent/gateway-ordered-ingress-v1/targeted-dataset-v1.json", "Docs/ai-agent/gateway-ordered-ingress-v1/public-api-dataset-v2.json",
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
    "batch": "10B.5C", "candidate": "v1", "frozenAt": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
    "note": "Development runs (target/ only) preceded this freeze; formal observations are written only after it. "
            "E30 expectations are the original manifest oracle (historical-10a.json, unchanged).",
    "hashes": hashes}, indent=1) + "\n", encoding="utf-8")
print("frozen", sum(len(v) for v in hashes.values()), "files")
