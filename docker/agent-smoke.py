"""Chat agent smoke through the Gateway of a running Docker stack (Test by default).

Checks: the Gateway route reaches the agent (401 envelope with retryable=false); with an existing account the
agent creates a conversation, answers one regex-complete sentence (no Gemini request: the deterministic fast path
reads every slot) and, after a restart of the agent container only, still returns the same conversation (Redis store).

Credentials: an EXISTING account of the target stack, either from a private JSON fixture (--fixture, fields email and
password, read in-process and never printed or written) or from the shell (AGENT_SMOKE_LOGIN, AGENT_SMOKE_PASSWORD).
No account is created. Without them only the unauthenticated part runs and the rest is reported as SKIPPED.
Output: case names, PASS/FAIL/SKIPPED and HTTP statuses/codes only; never tokens, keys, ids or response bodies.
"""
import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

# Complete for the regex: destination, both dates and the whole occupancy group (adults, children, rooms).
SENTENCE = 'Tìm khách sạn ở Đà Lạt từ 20/12/2026 đến 22/12/2026, 2 người lớn, 0 trẻ em, 1 phòng'
BASE = '/api/agent/conversations'


def http(gateway, method, path, body=None, token=None, timeout=60):
    data = None if body is None else json.dumps(body).encode('utf-8')
    request = urllib.request.Request(gateway + path, data=data, method=method)
    request.add_header('Accept', 'application/json')
    if data is not None:
        request.add_header('Content-Type', 'application/json')
    if token:
        request.add_header('Authorization', 'Bearer ' + token)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            status, text = response.status, response.read().decode('utf-8')
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read().decode('utf-8', 'replace')
    try:
        value = json.loads(text) if text else None
    except ValueError:
        value = None
    return status, value


def credentials(fixture):
    """(login, password) from the fixture file, else from the shell; (None, None) when neither is set."""
    if fixture:
        with open(fixture, encoding='utf-8-sig') as source:
            value = json.load(source)
        login, password = value.get('email'), value.get('password')
        if not isinstance(login, str) or not isinstance(password, str) or not login or not password:
            raise SystemExit('The fixture needs non-empty string fields email and password')
        return login, password
    return os.environ.get('AGENT_SMOKE_LOGIN'), os.environ.get('AGENT_SMOKE_PASSWORD')


def login_token(gateway, login, password):
    """Bearer token of an existing account, or None; returns (token, http status)."""
    status, value = http(gateway, 'POST', '/api/auth/login', {'usernameOrEmail': login, 'password': password})
    token = value.get('token') if status == 200 and isinstance(value, dict) else None
    return (token if isinstance(token, str) and token.count('.') == 2 else None), status


def report(case, ok, **facts):
    print(json.dumps({'case': case, 'result': 'PASS' if ok else 'FAIL', **facts}, ensure_ascii=False), flush=True)
    if not ok:
        raise SystemExit(1)


def skipped(case, reason):
    print(json.dumps({'case': case, 'result': 'SKIPPED', 'reason': reason}, ensure_ascii=False), flush=True)


def docker(*args):
    return subprocess.run(['docker', *args], check=True, capture_output=True, text=True, timeout=120).stdout.strip()


def agent_container(project):
    ids = docker('ps', '-q', '--filter', 'label=com.docker.compose.project=' + project,
                 '--filter', 'label=com.docker.compose.service=ai-agent-service').split()
    if len(ids) != 1:
        raise SystemExit('Expected one running ai-agent-service container in project ' + project + ', found ' + str(len(ids)))
    return ids[0]


def wait_healthy(container, seconds=240):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if docker('inspect', '--format', '{{.State.Health.Status}}', container) == 'healthy':
            return True
        time.sleep(2)
    return False


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--gateway', default='http://127.0.0.1:8080')
    parser.add_argument('--project', default='checkinn-test', help='Compose project label of the running stack')
    parser.add_argument('--no-restart', action='store_true', help='Skip the restart/persistence step')
    parser.add_argument('--fixture', help='Private JSON file with email and password of an existing account (never printed)')
    args = parser.parse_args()
    gateway = args.gateway.rstrip('/')

    container = agent_container(args.project)
    report('agent container healthy', wait_healthy(container, 30))
    # Not part of the agent: any port published by the agent container would bypass the Gateway.
    report('agent publishes no host port', docker('port', container) == '')

    status, value = http(gateway, 'POST', BASE, {})
    report('Gateway routes to agent; unauthenticated is 401 envelope, not retryable',
           status == 401 and isinstance(value, dict) and value.get('code') == 'UNAUTHORIZED' and value.get('retryable') is False,
           http=status, code=(value or {}).get('code'), retryable=(value or {}).get('retryable'))

    login, password = credentials(args.fixture)
    if not login or not password:
        for case in ('login', 'create conversation', 'regex-complete message', 'restart keeps conversation'):
            skipped(case, 'pass --fixture or set AGENT_SMOKE_LOGIN and AGENT_SMOKE_PASSWORD (existing account of this stack)')
        return
    token, status = login_token(gateway, login, password)
    report('login with existing account', token is not None, http=status)

    status, created = http(gateway, 'POST', BASE, {}, token)
    ok = status == 201 and isinstance(created, dict) and created.get('revision') == 0 and created.get('retryable') is False
    report('create conversation', ok, http=status, status=(created or {}).get('status'))
    conversation = created['conversationId']

    status, turn = http(gateway, 'POST', BASE + '/' + conversation + '/messages',
                        {'message': SENTENCE, 'expectedRevision': 0}, token, timeout=60)
    ok = status == 200 and isinstance(turn, dict) and turn.get('conversationId') == conversation \
        and isinstance(turn.get('retryable'), bool) and turn.get('outcome') != 'CLARIFICATION'
    # GROUNDED (ANSWER/EMPTY) depends on the stack's data; READ_UNAVAILABLE is reported with its retryable flag.
    report('regex-complete message answered without clarification', ok, http=status, status=(turn or {}).get('status'),
           outcome=(turn or {}).get('outcome'), retryable=(turn or {}).get('retryable'), errors=(turn or {}).get('errors'))
    revision = turn['revision']

    if args.no_restart:
        skipped('restart keeps conversation', '--no-restart')
        return
    docker('restart', container)
    report('agent healthy after restart', wait_healthy(container))
    status, after = http(gateway, 'GET', BASE + '/' + conversation, None, token)
    ok = status == 200 and isinstance(after, dict) and after.get('conversationId') == conversation \
        and after.get('revision') == revision and after.get('status') == 'SNAPSHOT'
    report('restart keeps conversation (Redis store)', ok, http=status, sameRevision=isinstance(after, dict) and after.get('revision') == revision)


if __name__ == '__main__':
    sys.exit(main())
