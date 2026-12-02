"""Derive portable verification evidence from this batch's executed logs/source.

Run only after the closure package and regression script finish. No provider,
credential lookup, database access or verification/approval artifact generation.
"""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]


def package(name):
    text = (HERE / name).read_text(encoding='utf-8', errors='replace')
    assert 'BUILD SUCCESS' in text and 'BUILD FAILURE' not in text
    totals = re.findall(r'Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)', text)[-1]
    summary = dict(zip(('tests', 'failures', 'errors', 'skipped'), map(int, totals)))
    assert summary['failures'] == summary['errors'] == 0
    return {'log': name, 'result': 'BUILD_SUCCESS', **summary}


if __name__ == '__main__':
    regression = json.loads((HERE / 'regression-results.json').read_text(encoding='utf-8'))
    assert len(regression) == 14 and all(row['exitCode'] == 0 for row in regression)
    comparison = json.loads((HERE / 'gateway-verdict-comparison.json').read_text(encoding='utf-8'))
    assert all(row['identicalScenarioVerdicts'] and row['criticalInvariantViolations'] == 0 for row in comparison)
    tests = {}
    price_cases = []
    for path in sorted((ROOT / 'ai-agent-service/target/surefire-reports').glob('TEST-*.xml')):
        suite = ET.parse(path).getroot()
        if suite.attrib['name'].endswith(('GeminiRuntimeIntegrationTest', 'GeminiRuntimePolicyTest')):
            tests[suite.attrib['name']] = {k: suite.attrib[k] for k in ('tests', 'failures', 'errors', 'skipped', 'time')}
        for case in suite.findall('testcase'):
            if case.attrib['name'].startswith('exactPriceValueComparison'):
                assert case.find('failure') is None and case.find('error') is None
                price_cases.append(case.attrib['name'])
    paths = [
        'ai-agent-service/src/main/java/com/example/aiagent/model/' + name
        for name in ('GeminiLlmProviderAdapter.java', 'GeminiProperties.java', 'ProviderConfiguration.java',
                     'GeminiRuntimeBudget.java', 'GeminiRuntimeProperties.java')]
    paths += ['ai-agent-service/src/main/java/com/example/aiagent/orchestration/AgentOrchestrator.java',
              'ai-agent-service/src/test/java/com/example/aiagent/model/GeminiRuntimeIntegrationTest.java',
              'ai-agent-service/src/test/java/com/example/aiagent/orchestration/GeminiRuntimePolicyTest.java',
              'ai-agent-service/src/main/java/com/example/aiagent/orchestration/PolicyExecutor.java',
              'ai-agent-service/src/test/java/com/example/aiagent/orchestration/OrchestrationTest.java',
              str((HERE / 'formal-scenarios-v1.json').relative_to(ROOT)).replace('\\', '/')]
    live = json.loads((HERE / 'live-accounting-v1.json').read_text())
    core = json.loads((HERE / 'core-outcomes-v1.json').read_text())
    assert core['coveragePass'] == core['coverageTotal'] == 12 and live['status'] == 'CLOSED_KNOWN_USAGE'
    skipped = [{'class': name, 'skipped': int(count)} for count, name in re.findall(
        r'Tests run: \d+, Failures: 0, Errors: 0, Skipped: ([1-9]\d*).*? -- in ([\w.]+)',
        (HERE / 'agent-package-current.log').read_text(encoding='utf-8', errors='replace'))]
    data = {
        'status': 'CONTROLLED_GEMINI_RUNTIME_INTEGRATION_DEVELOPMENT_TARGET_MET',
        'head': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
        'agent': package('agent-package-current.log'), 'gateway': package('gateway-package-current.log'),
        'newOfflineTests': tests, 'exactPriceComparisonCases': price_cases, 'defaultSuiteSkippedClasses': skipped,
        'regressionTracks': len(regression), 'gatewayComparisons': comparison,
        'live': {k: v for k, v in live.items() if k != 'perAttempt'},
        'coreCoverage': {'pass': 12, 'total': 12, 'scope': core['scope']},
        'sha256': {name: hashlib.sha256((ROOT / name).read_bytes()).hexdigest() for name in paths},
    }
    (HERE / 'verification-summary.json').write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps({'agent': data['agent'], 'gateway': data['gateway'], 'live': data['live']}, indent=2))
