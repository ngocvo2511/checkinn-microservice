"""Chat agent smoke through the Gateway of a running Docker stack (Test by default).

Checks: the Gateway route reaches the agent (401 envelope with retryable=false); with an existing account the
agent creates a conversation, answers one regex-complete sentence (no Gemini request: the deterministic fast path
reads every slot) and, after a restart of the agent container only, still returns the same conversation (Redis store).

Credentials: an EXISTING account of the target stack, either from a private JSON fixture (--fixture, fields email and
password, read in-process and never printed or written) or from the shell (AGENT_SMOKE_LOGIN, AGENT_SMOKE_PASSWORD).
No account is created. Without them only the unauthenticated part runs and the rest is reported as SKIPPED.
Output: case names, PASS/FAIL/SKIPPED and HTTP statuses/codes only; never tokens, keys, ids or response bodies.

--phase7 (phase 7 READ coverage, no NLU): a refused cancellation question suggests CANCELLATION_POLICY and the typed
READ returns the general policy card; then, on the stack's own published data for --city (read only), a hotel from a
search is selected and every typed READ runs: HOTEL_DETAIL, ROOMS, REVIEWS, ROOM_DETAIL and, when --check-in/--check-out
give a dated search with results, AVAILABILITY. A stale revision and an unknown reference are refused as designed.
Data-dependent cases without data are SKIPPED with the reason. Card types and counts only, never card content.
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


PHASE7_REFUSED = 'Chính sách hủy phòng thế nào?'


def card_types(view):
    return [c.get('type') for c in (view or {}).get('results') or [] if isinstance(c, dict)]


def first_reference(view, card_type):
    for c in (view or {}).get('results') or []:
        if isinstance(c, dict) and c.get('type') == card_type and isinstance(c.get('reference'), str):
            return c['reference']
    return None


def facts(status, view):
    view = view if isinstance(view, dict) else {}
    return {'http': status, 'status': view.get('status'), 'code': view.get('code'), 'cards': card_types(view),
            'retryable': view.get('retryable')}


def vi_date(iso):
    """2027-01-20 -> 20/1/2027 (the form the deterministic reader parses)."""
    year, month, day = (int(x) for x in iso.split('-'))
    return '%d/%d/%d' % (day, month, year)


def phase7(gateway, token, city, check_in, check_out):
    """Typed READ cases through the Gateway; returns nothing, exits on the first FAIL."""
    status, created = http(gateway, 'POST', BASE, {}, token)
    report('phase7: create conversation', status == 201, http=status)
    path = BASE + '/' + created['conversationId']
    status, refused = http(gateway, 'POST', path + '/messages', {'message': PHASE7_REFUSED, 'expectedRevision': 0}, token)
    ok = status == 200 and refused.get('status') == 'UNSUPPORTED' and 'CANCELLATION_POLICY' in (refused.get('suggestedReads') or [])
    report('phase7: refused cancellation question suggests CANCELLATION_POLICY', ok, **facts(status, refused),
           suggestedReads=(refused or {}).get('suggestedReads'))
    status, policy = http(gateway, 'POST', path + '/reads', {'expectedRevision': refused['revision'], 'readType': 'CANCELLATION_POLICY'}, token)
    report('phase7: /reads CANCELLATION_POLICY returns the general policy card',
           status == 200 and policy.get('status') == 'GROUNDED' and 'CANCELLATION_POLICY' in card_types(policy), **facts(status, policy))
    status, stale = http(gateway, 'POST', path + '/reads', {'expectedRevision': refused['revision'], 'readType': 'CANCELLATION_POLICY'}, token)
    report('phase7: stale revision is refused (409 STALE_REVISION)', status == 409 and (stale or {}).get('code') == 'STALE_REVISION', http=status,
           code=(stale or {}).get('code'))
    unknown = 'ref_' + 'A' * 32
    status, rejected = http(gateway, 'POST', path + '/reads', {'expectedRevision': policy['revision'], 'readType': 'HOTEL_DETAIL', 'reference': unknown}, token)
    report('phase7: unknown/expired reference is refused (409 SELECTION_NOT_ADMITTED)',
           status == 409 and (rejected or {}).get('code') == 'SELECTION_NOT_ADMITTED', http=status, code=(rejected or {}).get('code'))
    status, anonymous = http(gateway, 'GET', path, None, None)
    report('phase7: conversation is not readable without the owner token (401)', status == 401, http=status)

    dated = bool(check_in and check_out)
    # The Vietnamese date reader takes d/m/yyyy, not ISO; an ISO date in the sentence is answered INVALID_NLU.
    sentence = ('Tìm khách sạn ở %s từ %s đến %s, 2 người lớn, 0 trẻ em, 1 phòng' % (city, vi_date(check_in), vi_date(check_out))) if dated \
        else 'Tìm khách sạn ở %s' % city
    status, search = http(gateway, 'POST', path + '/messages', {'message': sentence, 'expectedRevision': policy['revision']}, token)
    hotel = first_reference(search, 'HOTEL') or first_reference(search, 'AVAILABILITY')
    if status != 200 or hotel is None:
        report('phase7: search on stack data answers', status == 200, **facts(status, search))
        for case in ('select', 'HOTEL_DETAIL', 'ROOMS', 'REVIEWS', 'ROOM_DETAIL', 'AVAILABILITY'):
            skipped('phase7: ' + case, 'no selectable card for this search on the stack data')
        return
    report('phase7: search on stack data returns selectable cards', True, **facts(status, search), dated=dated)
    status, selected = http(gateway, 'POST', path + '/selections', {'expectedRevision': search['revision'], 'reference': hotel}, token)
    report('phase7: select a hotel from the results', status == 200 and (selected.get('selection') or {}).get('type') in ('HOTEL', 'ROOM'),
           **facts(status, selected), selection=(selected.get('selection') or {}).get('type') if isinstance(selected, dict) else None)
    view = selected
    for read_type, expected in (('HOTEL_DETAIL', 'HOTEL'), ('ROOMS', 'ROOM'), ('REVIEWS', 'REVIEW_SUMMARY')):
        status, after = http(gateway, 'POST', path + '/reads', {'expectedRevision': view['revision'], 'readType': read_type}, token)
        ok = status == 200 and after.get('status') in ('GROUNDED', 'READ_UNAVAILABLE') and (after.get('status') != 'GROUNDED' or expected in card_types(after) or read_type == 'REVIEWS')
        report('phase7: /reads ' + read_type + ' on the selected hotel', ok, **facts(status, after))
        view = after
        if read_type == 'ROOMS':
            rooms_view = after
    room = first_reference(rooms_view, 'ROOM')
    if room is None:
        skipped('phase7: ROOM_DETAIL', 'the selected hotel lists no room card')
        skipped('phase7: AVAILABILITY', 'the selected hotel lists no room card')
        return
    status, detail = http(gateway, 'POST', path + '/reads', {'expectedRevision': view['revision'], 'readType': 'ROOM_DETAIL', 'reference': room}, token)
    if status == 409 and (detail or {}).get('code') == 'SELECTION_NOT_ADMITTED':
        skipped('phase7: ROOM_DETAIL', 'the room reference expired after the REVIEWS turn; re-read rooms first')
        status, rooms_view = http(gateway, 'POST', path + '/reads', {'expectedRevision': view['revision'], 'readType': 'ROOMS'}, token)
        room = first_reference(rooms_view, 'ROOM'); view = rooms_view
        status, detail = http(gateway, 'POST', path + '/reads', {'expectedRevision': view['revision'], 'readType': 'ROOM_DETAIL', 'reference': room}, token)
    report('phase7: /reads ROOM_DETAIL with a room reference', status == 200 and detail.get('status') == 'GROUNDED' and 'ROOM' in card_types(detail),
           **facts(status, detail))
    if not dated:
        skipped('phase7: AVAILABILITY', 'needs --check-in/--check-out (a dated search with confirmed occupancy)')
        return
    status, availability = http(gateway, 'POST', path + '/reads', {'expectedRevision': detail['revision'], 'readType': 'AVAILABILITY'}, token)
    report('phase7: /reads AVAILABILITY on the selected room', status == 200 and availability.get('status') in ('GROUNDED', 'READ_UNAVAILABLE'),
           **facts(status, availability))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--gateway', default='http://127.0.0.1:8080')
    parser.add_argument('--project', default='checkinn-test', help='Compose project label of the running stack')
    parser.add_argument('--no-restart', action='store_true', help='Skip the restart/persistence step')
    parser.add_argument('--fixture', help='Private JSON file with email and password of an existing account (never printed)')
    parser.add_argument('--phase7', action='store_true', help='Also run the phase 7 typed READ cases (see the module docstring)')
    parser.add_argument('--city', default='Đà Lạt', help='City with published hotels on the target stack (phase 7)')
    parser.add_argument('--check-in', help='yyyy-mm-dd for the dated phase 7 search (AVAILABILITY); written as d/m/yyyy in the sentence')
    parser.add_argument('--check-out', help='yyyy-mm-dd for the dated phase 7 search (AVAILABILITY); written as d/m/yyyy in the sentence')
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
    if args.phase7:
        phase7(gateway, token, args.city, args.check_in, args.check_out)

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
