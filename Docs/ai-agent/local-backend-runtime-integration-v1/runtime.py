"""Batch 10B.6A local runtime launcher: start/stop/status of the minimal loopback topology.

Every service binds 127.0.0.1, registers 127.0.0.1 in a test-owned Eureka, uses the test-owned PostgreSQL cluster
(local_cluster.py, 127.0.0.1:55496) and the test-owned Redis container (127.0.0.1:6390). Config Server, Spring Boot
Admin, RabbitMQ, media, regulations, revenue, notification and place are NOT started. All overrides are process-local
environment variables of the child processes; no application.yml default is changed. Secrets are read from the
Git-ignored private directory and never printed; process logs stay in that private directory.
"""
import argparse, json, os, signal, socket, subprocess, sys, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
PRIVATE = ROOT / '.local/evidence/batch-10b6a'
RUN = PRIVATE / 'run'
PIDS = PRIVATE / 'pids.json'
JAVA = os.environ.get('JAVA_BIN', 'java')
REDIS_PORT = 6390


def secret(name):
    return (PRIVATE / name).read_text().strip()


def common_env():
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith(('GEMINI', 'GOOGLE', 'SUPABASE', 'VNPAY', 'CANONICAL', 'DB_', 'SPRING_', 'AGENT_'))}
    env.update({
        'SECRET_KEY': secret('jwt-secret.private'), 'JWT_SECRET': secret('jwt-secret.private'),
        'REDIS_HOST': '127.0.0.1', 'REDIS_PORT': str(REDIS_PORT), 'REDIS_PASSWORD': secret('redis-password.private'),
        'SPRING_CLOUD_CONFIG_ENABLED': 'false', 'SPRING_CONFIG_IMPORT': 'optional:file:./none.yml',
        'SPRING_BOOT_ADMIN_CLIENT_ENABLED': 'false',
        'EUREKA_CLIENT_SERVICEURL_DEFAULTZONE': 'http://127.0.0.1:8761/eureka/',
        'EUREKA_INSTANCE_IPADDRESS': '127.0.0.1', 'EUREKA_INSTANCE_HOSTNAME': '127.0.0.1',
        'EUREKA_INSTANCE_PREFERIPADDRESS': 'true',
        'SERVER_ADDRESS': '127.0.0.1', 'GRPC_SERVER_ADDRESS': '127.0.0.1',
        'TOKEN_REVOCATION_FAIL_OPEN': 'false',
        # RabbitMQ is not available locally; point at a closed loopback port so nothing can reach a shared broker.
        'RABBIT_HOST': '127.0.0.1', 'RABBIT_PORT': '5679', 'RABBITMQ_HOST': '127.0.0.1', 'RABBITMQ_PORT': '5679',
        'SPRING_RABBITMQ_HOST': '127.0.0.1', 'SPRING_RABBITMQ_PORT': '5679',
        'VNPAY_PAY_URL': 'http://127.0.0.1:9/disabled', 'VNPAY_TMN_CODE': '', 'VNPAY_HASH_SECRET': '',
    })
    return env


def db_env(owner):
    c = json.loads((PRIVATE / 'connections.private.json').read_text())[owner]
    return {'SPRING_PROFILES_ACTIVE': 'canonical', 'CANONICAL_DB_URL': c['url'], 'CANONICAL_APP_USER': c['app'],
            'CANONICAL_APP_PASSWORD': c['appPassword']}


SERVICES = {
    'eureka': ('eureka-server', 8761, {}, '/actuator/health'),
    'user': ('user-service', 8082, 'user', '/actuator/health'),
    'auth': ('auth-service', 8081, {}, '/actuator/health'),
    'hotel': ('hotel-service', 8083, 'hotel', '/actuator/health'),
    'booking': ('booking-service', 8084, 'booking', '/actuator/health'),
    'gateway': ('api-gateway', 8080, {}, '/actuator/health'),
    'agent': ('ai-agent-service', 8092, {}, '/actuator/health'),
}


def jar(module):
    return ROOT / module / 'target' / f'{module}-0.0.1-SNAPSHOT.jar'


def healthy(port, path):
    try:
        with urllib.request.urlopen(f'http://127.0.0.1:{port}{path}', timeout=2) as r:
            return r.status == 200
    except urllib.error.HTTPError as down:
        # user/booking report 503 only because the RabbitMQ health contributor is DOWN (no broker locally).
        return down.code == 503
    except Exception:
        return False


def start(names):
    RUN.mkdir(parents=True, exist_ok=True)
    pids = json.loads(PIDS.read_text()) if PIDS.exists() else {}
    for name in names:
        module, port, owner, health = SERVICES[name]
        with socket.socket() as s:
            s.bind(('127.0.0.1', port))  # refuse to start over an existing listener
        env = common_env()
        if isinstance(owner, str):
            env.update(db_env(owner))
        if name == 'agent':
            env.update({'AGENT_ENABLED': 'true', 'AGENT_PROVIDER': 'FAKE', 'AGENT_GEMINI_LIVE_ENABLED': 'false',
                        'AGENT_GATEWAY_ORIGIN': 'http://127.0.0.1:8080'})
        if name == 'gateway':
            env['AGENT_SERVICE_URI'] = 'http://127.0.0.1:8092'
        args = [JAVA, '-Duser.timezone=UTC', '-Xmx384m', '-jar', str(jar(module)), f'--server.port={port}',
                '--server.address=127.0.0.1', f'--logging.file.name={RUN}/{name}.log']
        out = open(RUN / f'{name}-stdout.log', 'w', encoding='utf-8')
        p = subprocess.Popen(args, cwd=RUN, env=env, stdout=out, stderr=subprocess.STDOUT,
                             creationflags=getattr(subprocess, 'CREATE_NEW_PROCESS_GROUP', 0))
        pids[name] = p.pid
        PIDS.write_text(json.dumps(pids, indent=2))
        deadline = time.time() + 180
        while time.time() < deadline:
            if p.poll() is not None:
                print(f'{name}: EXITED code={p.returncode}'); break
            if healthy(port, health):
                print(f'{name}: UP pid={p.pid} port={port}'); break
            time.sleep(2)
        else:
            print(f'{name}: TIMEOUT')


def stop(names):
    pids = json.loads(PIDS.read_text()) if PIDS.exists() else {}
    for name in names or list(pids)[::-1]:
        pid = pids.pop(name, None)
        if pid:
            subprocess.run(['taskkill', '/PID', str(pid), '/T', '/F'], capture_output=True)
            print(f'{name}: stopped pid={pid}')
    PIDS.write_text(json.dumps(pids, indent=2))


def suspend(names, resume=False):
    """Fault control on a test-owned process only (NtSuspendProcess/NtResumeProcess): a real stalled domain service."""
    import ctypes
    pids = json.loads(PIDS.read_text())
    for name in names:
        handle = ctypes.windll.kernel32.OpenProcess(0x0800, False, pids[name])  # PROCESS_SUSPEND_RESUME
        assert handle, 'cannot open ' + name
        fn = ctypes.windll.ntdll.NtResumeProcess if resume else ctypes.windll.ntdll.NtSuspendProcess
        assert fn(handle) == 0
        ctypes.windll.kernel32.CloseHandle(handle)
        print(f'{name}: {"resumed" if resume else "suspended"}')


def status():
    for name, (module, port, _, health) in SERVICES.items():
        print(f'{name:8} {port} {"UP" if healthy(port, health) else "down"}')


if __name__ == '__main__':
    p = argparse.ArgumentParser(); p.add_argument('action', choices=['start', 'stop', 'status', 'suspend', 'resume']); p.add_argument('names', nargs='*')
    a = p.parse_args()
    {'start': lambda: start(a.names), 'stop': lambda: stop(a.names), 'status': status,
     'suspend': lambda: suspend(a.names), 'resume': lambda: suspend(a.names, resume=True)}[a.action]()
