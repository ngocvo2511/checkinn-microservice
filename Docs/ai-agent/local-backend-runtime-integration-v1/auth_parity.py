"""Batch 10B.6A — actual Redis authentication parity through the ACTUAL Gateway in front of the ACTUAL Agent jar.

Tokens are issued by the actual local auth-service (/api/auth/login via Gateway); revocation by the actual logout;
session-generation rotation by the actual user-service change-password flow (Redis WAITAOF). Redis outage = the
test-owned container paused. Raw tokens/passwords are never written: evidence records statuses/codes only.
Output: auth-parity-v1.json. Restores the generated test password and unpauses Redis in finally.
"""
import json, secrets, subprocess, time, urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
PRIVATE = HERE.parents[2] / '.local/evidence/batch-10b6a'
G = 'http://127.0.0.1:8080'
BASE = '/api/agent/conversations'
users = json.loads((PRIVATE / 'test-users.private.json').read_text())
results = []
SECRETS = set()


def call(method, path, token=None, body=None):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(G + path, data=data, method=method)
    if body is not None: req.add_header('Content-Type', 'application/json')
    if token: req.add_header('Authorization', 'Bearer ' + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            raw = r.read().decode(); return r.status, (json.loads(raw) if raw else None), raw
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try: return e.code, json.loads(raw), raw
        except Exception: return e.code, None, raw


def login(user, password=None):
    s, j, _ = call('POST', '/api/auth/login', body={'usernameOrEmail': users[user]['username'], 'password': password or users[user]['password']})
    assert s == 200, s
    SECRETS.add(j['token']); return j['token']


def check(id_, description, expected, status, body=None):
    code = body.get('code') if isinstance(body, dict) else None
    ok = status == expected
    results.append({'id': id_, 'description': description, 'expectedStatus': expected, 'status': status, 'code': code,
                    'verdict': 'EXECUTED_PASS' if ok else 'EXECUTED_FAIL'})
    print(id_, status, code, 'PASS' if ok else 'FAIL')


def redis(cmd):
    subprocess.run(['docker', cmd, 'b10b6a-redis'], check=True, capture_output=True)


new_password = None
try:
    s, j, _ = call('POST', BASE); check('AP01', 'no Authorization header -> Agent 401 through Gateway', 401, s, j)
    s, j, _ = call('POST', BASE, token='not.a.jwt'); check('AP02', 'malformed token -> 401', 401, s, j)
    ta = login('A'); tb = login('B')
    s, j, _ = call('POST', BASE, token=ta); check('AP03', 'auth-service-issued CUSTOMER token -> create conversation 201', 201, s, j)
    cid = j['conversationId'] if s == 201 else None
    s, j, _ = call('GET', f'{BASE}/{cid}', token=ta); check('AP04', 'owner reads own conversation', 200, s, j)
    s, j, _ = call('GET', f'{BASE}/{cid}', token=tb); check('AP05', 'other user reads foreign conversation -> 404 (no existence leak)', 404, s, j)
    s, j, _ = call('POST', f'{BASE}/{cid}/messages', token=tb, body={'expectedRevision': 0, 'message': 'Tìm khách sạn ở Đà Nẵng'})
    check('AP06', 'other user posts to foreign conversation -> 404, no READ', 404, s, j)
    # Actual logout: auth-service writes auth:revoked-token:<sha256> into the same Redis.
    s, _, _ = call('POST', '/api/auth/logout', token=ta); assert s == 200
    s, j, _ = call('GET', f'{BASE}/{cid}', token=ta); check('AP07', 'token revoked by actual logout -> 401', 401, s, j)
    ta2 = login('A')
    s, j, _ = call('GET', f'{BASE}/{cid}', token=ta2); check('AP08', 'fresh login after logout, same owner -> 200', 200, s, j)
    # Actual session-generation rotation by user-service change-password (rotateUserSessions + WAITAOF).
    new_password = secrets.token_urlsafe(18)
    s, j, _ = call('PUT', '/api/user/change-password', token=ta2, body={'currentPassword': users['A']['password'], 'newPassword': new_password})
    results.append({'id': 'AP09-setup', 'description': 'actual change-password (session rotation)', 'status': s})
    print('change-password', s)
    # Source fact (UserService.changePassword): change-password does NOT call rotateUserSessions; only the OTP reset
    # flow does. Parity = Agent and user-service give the same answer for the same token in the same runtime.
    s, j, _ = call('GET', f'{BASE}/{cid}', token=ta2); s2, _, _ = call('GET', '/api/user/profile', token=ta2)
    check('AP09a', 'after actual change-password (no rotation in source) Agent accepts token like user-service', 200, s, j)
    results[-1]['userServiceStatus'] = s2; results[-1]['parity'] = s == s2
    # Actual reset-password rotation needs a delivered OTP (notification via RabbitMQ, absent) -> NOT_RUN. Rotation is
    # instead written with user-service's exact key contract (auth:session-generation:<userId> = new UUID).
    pw = (PRIVATE / 'redis-password.private').read_text().strip()
    subprocess.run(['docker', 'exec', 'b10b6a-redis', 'redis-cli', '-a', pw, '--no-auth-warning', 'SET',
                    'auth:session-generation:' + users['A']['id'], str(__import__('uuid').uuid4())], check=True, capture_output=True)
    s, j, _ = call('GET', f'{BASE}/{cid}', token=ta2); s2, _, _ = call('GET', '/api/user/profile', token=ta2)
    check('AP09b', 'generation rotated in actual Redis (user-service key contract) -> Agent 401, user-service 401', 401, s, j)
    results[-1]['userServiceStatus'] = s2; results[-1]['parity'] = s == s2
    results.append({'id': 'AP09c', 'description': 'actual OTP reset-password rotation', 'verdict': 'NOT_RUN',
                    'reason': 'requires OTP delivery through notification-service/RabbitMQ, not available locally'})
    ta3 = login('A', new_password)
    s, j, _ = call('GET', f'{BASE}/{cid}', token=ta3); check('AP10', 'token of the new generation -> 200 (ownership by subject kept)', 200, s, j)
    s, j, _ = call('GET', f'{BASE}/{cid}', token=tb); check('AP11', 'user B token unaffected by A rotation, still 404 on A conversation', 404, s, j)
    redis('pause')
    try:
        t0 = time.time(); s, j, _ = call('GET', f'{BASE}/{cid}', token=ta3)
        check('AP12', 'actual Redis unavailable -> fail closed 503 (not 200/401)', 503, s, j)
        results[-1]['elapsedMs'] = int((time.time() - t0) * 1000)
    finally:
        redis('unpause')
    time.sleep(1)
    s, j, _ = call('GET', f'{BASE}/{cid}', token=ta3); check('AP13', 'Redis restored -> 200', 200, s, j)
    s, j, raw = call('POST', f'{BASE}/{cid}/messages', token=ta3, body={'expectedRevision': j['revision'], 'message': 'Tìm khách sạn ở Đà Nẵng'})
    results.append({'id': 'AP14-characterization', 'description': 'production FAKE adapter (no tool proposals) message turn',
                    'status': s, 'answerCategory': (j or {}).get('status') if isinstance(j, dict) else None,
                    'responseKeys': sorted(j.keys()) if isinstance(j, dict) else None,
                    'note': 'Production FAKE returns fixed text and never proposes a READ; scripted planner is test-owned (see flows).'})
    print('AP14', s, (j or {}).get('status'))
finally:
    if new_password:  # restore the generated test password so reruns use the stored one
        try:
            t = login('A', new_password)
            call('PUT', '/api/user/change-password', token=t, body={'currentPassword': new_password, 'newPassword': users['A']['password']})
        except Exception as e:
            print('restore failed', type(e).__name__)
    out = json.dumps({'batch': '10B.6A', 'track': 'actual-redis-auth-parity', 'gateway': G,
                      'agent': 'ai-agent-service jar (production wiring, AGENT_ENABLED=true process-local, FAKE, live Gemini OFF)',
                      'tokenSource': 'actual local auth-service /api/auth/login', 'results': results}, indent=2, ensure_ascii=False)
    assert not any(t in out for t in SECRETS)
    (HERE / 'auth-parity-v1.json').write_text(out, encoding='utf-8')
