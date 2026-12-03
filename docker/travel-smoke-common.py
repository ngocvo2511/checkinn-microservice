"""Shared helpers for transport-smoke.py and tour-smoke.py. Test overlay (checkinn-test) only."""
import base64
import hashlib
import hmac
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import time
import urllib.error
import urllib.request

_spec = importlib.util.spec_from_file_location('security', Path(__file__).with_name('booking-security-smoke.py'))
security = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(security)

COMPOSE = security.COMPOSE
run = security.run
sql = security.sql
verify_running_clone = security.verify_running_clone
GATEWAY = 'http://localhost:8080'
LAST_STATUS = [None]


def b64(value):
    return base64.urlsafe_b64encode(value).rstrip(b'=')


def jwt(key, subject, role, audience=None, lifetime=300):
    now = int(time.time())
    payload = {'sub': subject, 'role': role, 'iat': now, 'exp': now + lifetime}
    if audience:
        payload['aud'] = audience
    data = b64(b'{"alg":"HS256","typ":"JWT"}') + b'.' + b64(json.dumps(payload).encode())
    return (data + b'.' + b64(hmac.new(key.encode(), data, hashlib.sha256).digest())).decode()


class Checks:
    def __init__(self):
        self.passed = 0

    def __call__(self, condition, label):
        record = {'case': label, 'result': 'PASS' if condition else 'FAIL'}
        if not condition:
            record['lastHttpStatus'] = LAST_STATUS[0]
        print(json.dumps(record, ensure_ascii=False), flush=True)
        if not condition:
            raise AssertionError(label)
        self.passed += 1


def http(method, path, token=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(GATEWAY + path, data=data, method=method)
    if token:
        request.add_header('Authorization', 'Bearer ' + token)
    if data is not None:
        request.add_header('Content-Type', 'application/json')
    try:
        with urllib.request.urlopen(request, timeout=25) as response:
            text = response.read().decode('utf-8')
            LAST_STATUS[0] = response.status
            return response.status, json.loads(text) if text else None
    except urllib.error.HTTPError as error:
        text = error.read().decode('utf-8', errors='replace')
        error.close()
        LAST_STATUS[0] = error.code
        try:
            return error.code, json.loads(text) if text else None
        except ValueError:
            return error.code, None


def secret():
    config = json.loads(run(COMPOSE + ['config', '--format', 'json']))
    key = config['services']['auth-service']['environment']['SECRET_KEY']
    if not key or len(key) < 32:
        raise RuntimeError('Test overlay SECRET_KEY is missing')
    return key, config['networks']['checkinn']['name']


def grpc_caller(network, service_dir, target):
    proto = Path(__file__).resolve().parent.parent / service_dir / 'src/main/proto'
    base = ['docker', 'run', '--rm', '-i', '--network', network, '--mount',
            'type=bind,source=' + str(proto) + ',target=/protos,readonly', 'fullstorydev/grpcurl:v1.9.3',
            '-plaintext', '-max-time', '15', '-import-path', '/protos', '-proto', 'leg_provider.proto']

    def call(method, body, token):
        # Short-lived synthetic token for a local container; the body goes through stdin and nothing is printed.
        args = base + ['-H', 'authorization: Bearer ' + token, '-d', '@', target, 'checkinn.leg.v1.LegProvider/' + method]
        try:
            result = subprocess.run(args, input=json.dumps(body), capture_output=True, text=True, encoding='utf-8', timeout=120)
        except subprocess.TimeoutExpired:
            # The exception text would include the command line and with it the bearer token.
            raise RuntimeError(f'grpcurl {method} timed out; the test stack may be overloaded') from None
        if result.returncode == 0:
            return 'OK', json.loads(result.stdout) if result.stdout.strip() else {}
        match = re.search(r'Code: ([A-Za-z]+)', result.stderr)
        return (match.group(1) if match else 'TRANSPORT_ERROR'), None

    return call


def city_pair():
    rows = run(COMPOSE + ['exec', '-T', 'postgres-test', 'psql', '-X', '-U', 'checkinn_test', '-d', 'checkinn_hotel',
                          '-Atc', 'SELECT id FROM cities ORDER BY hotel_count DESC, name LIMIT 2']).splitlines()
    if len(rows) < 2:
        raise RuntimeError('The hotel clone needs at least two cities')
    return rows[0], rows[1]


def wait_for(predicate, seconds, step=2):
    deadline = time.time() + seconds
    while time.time() < deadline:
        if predicate():
            return True
        time.sleep(step)
    return predicate()
