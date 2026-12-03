"""Replay accepted offline cohorts, preserving historical oracles. Run from checkinn/.

No live Gemini, database or shared runtime. The opt-in Gateway harness starts its own
loopback Gateway and synthetic Agent/domain fixtures. Read its prerequisites first.
Outputs in this batch directory; original evidence is never overwritten.
"""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent
MAVEN = shutil.which('mvn')
env = {k: v for k, v in os.environ.items()
       if not k.upper().startswith(('GEMINI', 'GOOGLE', 'AGENT_', 'CHECKINN_GATEWAY_E2E'))}
results = []


def run(name, *args, gateway=False, observation=None):
    child = env.copy()
    if gateway:
        child['CHECKINN_GATEWAY_E2E'] = 'true'
    log = HERE / (name + '.log')
    command = [MAVEN, '-o', '-B', '-ntp', '-pl', 'ai-agent-service', *args, 'test']
    with log.open('w', encoding='utf-8') as out:
        result = subprocess.run(command, cwd=ROOT, env=child, stdout=out, stderr=subprocess.STDOUT)
    text = log.read_text(encoding='utf-8', errors='replace')
    summaries = [line for line in text.splitlines() if re.search(
        r'^Synthetic |^Historical 10A|^Context evaluation|^Gateway targeted|Tests run:|BUILD (SUCCESS|FAILURE)', line)]
    results.append({'track': name, 'exitCode': result.returncode, 'summaries': summaries})
    if observation:
        source = ROOT / 'ai-agent-service/target/gateway-e2e/observations.json'
        if source.exists():
            shutil.copyfile(source, HERE / observation)
    (HERE / 'regression-results.json').write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding='utf-8')
    print(name, result.returncode, flush=True)


if __name__ == '__main__':
    for cohort in ('development', 'main60', 'main60-reviewed', 'fresh12', 'current-policy', 'current-policy-v2', 'supplemental', 'routes-extra'):
        run('cohort-' + cohort, '-Dtest=FullSyntheticE2ETest', '-De2e.cohort=' + cohort)
    run('targeted-closure', '-Dtest=FullSyntheticE2ETest', '-De2e.root=../Docs/ai-agent/full-synthetic-e2e-closure-v1', '-De2e.cohort=targeted')
    run('historical', '-Dtest=HistoricalEvaluationTest')
    run('historical-context', '-Dtest=HistoricalEvaluationTest', '-Dcontext.historical=true')
    run('context-supported', '-Dtest=VietnameseGrammarFixTest,VietnameseNluTest,VietnameseContextEvaluationTest,VietnameseContextDevelopmentTest,ContextAcceptanceV2Test')
    run('gateway-original', '-Dtest=GatewayOrderedIngressE2ETest', gateway=True, observation='gateway-original.json')
    run('gateway-current-policy', '-Dtest=GatewayOrderedIngressE2ETest',
        '-Dgoi.dataset=../contextual-availability-recheck-v1/targeted-dataset-v1.json',
        gateway=True, observation='gateway-current-policy.json')
