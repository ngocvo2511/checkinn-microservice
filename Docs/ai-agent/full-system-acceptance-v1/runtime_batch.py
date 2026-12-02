"""10B.8: reuse 10B.6A's disposable cluster/domain launcher; production Agent jar.
Secrets and synthetic raw data stay gitignored. Never targets shared/hosted databases.
The user confirmed eligibility/quota/data terms and the new 40-attempt budget in chat.
No model dispatch is made by setup/domain-up/agent-up; only the formal client sends messages.
"""
import importlib.util
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
OLD = HERE.parent / 'local-backend-runtime-integration-v1'
PRIVATE = ROOT / '.local/evidence/batch-10b6a'
# Keep this value unchanged for every phase/restart of one authorized session.
LIVE = (ROOT / os.environ.get('CHECKINN_GEMINI_RUNTIME_DIR', '.local/evidence/batch-10b8')).resolve()
if not LIVE.is_relative_to((ROOT / '.local').resolve()):
    raise RuntimeError('Runtime evidence must remain below gitignored .local/')


def module(name):
    spec = importlib.util.spec_from_file_location('b6b_' + name, OLD / (name + '.py'))
    result = importlib.util.module_from_spec(spec); spec.loader.exec_module(result)
    return result


cluster = module('local_cluster')
runtime = module('runtime')


def docker(*args):
    result = subprocess.run(['docker', *args], capture_output=True, text=True)
    if result.returncode:
        raise RuntimeError('test-owned Docker operation failed: ' + args[0])
    return result.stdout


def preflight():
    cluster.owned()
    connections = json.loads((PRIVATE / 'connections.private.json').read_text())
    if set(connections) != {'user', 'hotel', 'booking'}:
        raise RuntimeError('Unexpected retained fixture inventory')
    for owner, connection in connections.items():
        if connection['url'] != f'jdbc:postgresql://127.0.0.1:55496/b10b6a_{owner}?currentSchema=public':
            raise RuntimeError('Refuse non-isolated datasource target')
    if docker('inspect', '--format', '{{index .Config.Labels "checkinn.batch"}}', 'b10b6a-redis').strip() != '10b6b':
        raise RuntimeError('Unexpected Redis fixture ownership')


def agent_up():
    if os.environ.get('CHECKINN_GEMINI_OPERATOR_VERIFIED') != 'true':
        raise RuntimeError('Verify current model/account/quota/data terms, then set CHECKINN_GEMINI_OPERATOR_VERIFIED=true for this process')
    preflight()
    LIVE.mkdir(parents=True, exist_ok=True)
    env = runtime.common_env()
    env.update({'GEMINI_API_KEY': os.environ['GEMINI_API_KEY'], 'AGENT_ENABLED': 'true', 'AGENT_PROVIDER': 'GEMINI',
                'GEMINI_MODEL_ID': 'gemini-3.5-flash-lite', 'AGENT_GATEWAY_ORIGIN': 'http://127.0.0.1:18080',
                'AGENT_GEMINI_LIVE_ENABLED': 'true', 'AGENT_GEMINI_SYNTHETIC_ONLY': 'true',
                'AGENT_GEMINI_REVIEWED_MODEL_ID': 'gemini-3.5-flash-lite',
                'AGENT_GEMINI_MAX_INPUT_TOKENS': '16384', 'AGENT_GEMINI_MAX_OUTPUT_TOKENS': '1024',
                'AGENT_GEMINI_MAX_RUN_REQUESTS': '3', 'AGENT_GEMINI_MAX_PROCESS_REQUESTS': '40',
                'AGENT_GEMINI_MAX_CONCURRENT_REQUESTS': '1', 'AGENT_GEMINI_MAX_EXPOSURE_USD': '1',
                'AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND': '0.30',
                'AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND': '2.50'})
    for gate in ('MODEL_VERIFICATION', 'ACCOUNT_REGION_FREE_TIER_VERIFICATION', 'DATA_TERMS_VERIFICATION',
                 'QUOTA_BILLING_VERIFICATION', 'TRANSPORT_ACCEPTANCE'):
        env['AGENT_GEMINI_' + gate] = 'VERIFIED'
    with socket.socket() as check: check.bind(('127.0.0.1', 8092))
    pids = json.loads(runtime.PIDS.read_text())
    if 'proxy' not in pids:
        with socket.socket() as check: check.bind(('127.0.0.1', 18080))
        proxy = subprocess.Popen([sys.executable, str(HERE / 'read_proxy.py')], cwd=ROOT, env=runtime.common_env(),
                                 creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        pids['proxy'] = proxy.pid; runtime.PIDS.write_text(json.dumps(pids))
    args = ['java', '-Duser.timezone=UTC', '-Xmx384m', '-jar', str(runtime.jar('ai-agent-service')),
            '--checkinn.gemini-runtime.enabled=true', '--checkinn.gemini-runtime.synthetic-diagnostics=true',
            '--checkinn.gemini-runtime.journal=' + str(LIVE / 'campaign.journal'),
            '--logging.file.name=' + str(LIVE / 'agent.log')]
    with (LIVE / 'agent-stdout.log').open('w', encoding='utf-8') as output:
        process = subprocess.Popen(args, cwd=ROOT, env=env, stdout=output, stderr=subprocess.STDOUT,
                                   creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
    pids = json.loads(runtime.PIDS.read_text()); pids['agent'] = process.pid
    runtime.PIDS.write_text(json.dumps(pids))
    for _ in range(90):
        if process.poll() is not None: raise RuntimeError('Agent initialization failed; inspect private log')
        if runtime.healthy(8092, '/actuator/health'):
            print('production Gemini Agent ready; no model dispatch yet', flush=True); return
        time.sleep(1)
    raise RuntimeError('Agent startup deadline')


def agent_down():
    pids = json.loads(runtime.PIDS.read_text()); pid = int(pids['agent'])
    command = subprocess.check_output(['powershell', '-NoProfile', '-Command',
        f"(Get-CimInstance Win32_Process -Filter 'ProcessId={pid}').CommandLine"], text=True)
    assert str(LIVE / 'campaign.journal') in command, 'refuse to stop an unowned Agent'
    subprocess.run(['taskkill', '/PID', str(pid), '/T', '/F'], capture_output=True, check=True)
    del pids['agent']; runtime.PIDS.write_text(json.dumps(pids))
    print('test-owned Agent stopped; journal retained without reset', flush=True)


def proxy_down():
    pids = json.loads(runtime.PIDS.read_text()); pid = int(pids['proxy'])
    command = subprocess.check_output(['powershell', '-NoProfile', '-Command',
        f"(Get-CimInstance Win32_Process -Filter 'ProcessId={pid}').CommandLine"], text=True)
    assert str(HERE / 'read_proxy.py') in command, 'refuse to stop an unowned recorder'
    subprocess.run(['taskkill', '/PID', str(pid), '/T', '/F'], capture_output=True, check=True)
    del pids['proxy']; runtime.PIDS.write_text(json.dumps(pids))


def stop():
    pids = json.loads(runtime.PIDS.read_text()) if runtime.PIDS.exists() else {}
    for name, pid in reversed(list(pids.items())):
        command = subprocess.check_output(['powershell', '-NoProfile', '-Command',
            f"(Get-CimInstance Win32_Process -Filter 'ProcessId={int(pid)}').CommandLine"], text=True).strip()
        if command:
            expected = str(LIVE / 'campaign.journal') if name == 'agent' else str(HERE / 'read_proxy.py') if name == 'proxy' else str(runtime.RUN)
            assert expected.replace('\\', '/') in command.replace('\\', '/'), 'refuse to stop unowned PID'
            subprocess.run(['taskkill', '/PID', str(pid), '/T', '/F'], capture_output=True, check=True)
        print('stopped test-owned', name, flush=True)
    runtime.PIDS.write_text('{}')
    cluster.stop()
    assert docker('inspect', '--format', '{{index .Config.Labels "checkinn.batch"}}', 'b10b6a-redis').strip() == '10b6b'
    docker('stop', 'b10b6a-redis')


def seal():
    # Run only after stopping the owned Agent: exclusive file lock must no longer be held.
    if 'agent' in json.loads(runtime.PIDS.read_text()):
        raise RuntimeError('Stop owned Agent before sealing')
    journal = LIVE / 'campaign.journal'
    raw = journal.read_text()
    if not raw.endswith('\n'):
        raise RuntimeError('Partial journal; retain and inspect, never reset')
    if any(line.startswith('STOP|') for line in raw.splitlines()):
        print('already sealed'); return
    attempts = sum(line.startswith('RESERVED|') for line in raw.splitlines())
    with journal.open('a') as output:
        output.write('STOP|' + str(attempts) + '\n'); output.flush(); os.fsync(output.fileno())
    print('sealed campaign at', attempts, '/40; no reset')

if __name__ == '__main__':
    action = sys.argv[1]
    if action == 'domain-up':
        preflight()
        runtime.start(['eureka', 'user', 'auth', 'hotel', 'gateway'])
    elif action == 'agent-up': agent_up()
    elif action == 'agent-down': agent_down()
    elif action == 'proxy-down': proxy_down()
    elif action == 'stop': stop()
    elif action == 'seal': seal()
    else: raise ValueError('unknown action')
