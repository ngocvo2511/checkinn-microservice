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

--phase8 (agent booking WRITE; needs checkinn.agent.write.enabled on the stack): with the --fixture account, MY_BOOKINGS
lists the caller's bookings as opaque references; the card for --booking-check-in (yyyy-mm-dd) is read with
BOOKING_DETAIL and previewed with CANCEL_PREVIEW (outcome must be --expect-outcome; --expect-refund checks the refund
request amount). The --fixture2 account (another existing CUSTOMER) cannot read the first conversation, use its booking
reference or its confirmation ID. The first account then confirms CANCEL_BOOKING once (CANCELLED), a repeated click is
replayed without a second cancel, and MY_BOOKINGS shows the booking CANCELLED. Redis agent:conversation:* values and
the agent container log are scanned for the caller's token (counts only). THIS CANCELS A REAL BOOKING OF THE ACCOUNT:
use synthetic test data only. Statuses, codes, outcomes and counts only; never references, IDs or amounts' owners.

--phase9 (conversation lifecycle): a typed message with a synthetic phone number and e-mail comes back in the GET
history as the typed sentence with both masked (9C), the account opens conversations until the 11th live one is refused (429
CONVERSATION_LIMIT), closes one with DELETE (204; GET then 404; a second DELETE 404) and opens another (201). With
--fixture2, the second account's DELETE of the first account's conversation is 404 and the conversation stays.

Every conversation a run creates is closed with DELETE at the end (also after a FAIL), so a rerun does not hit the
10-per-account limit; the cleanup line reports counts only.
"""
import argparse
import datetime
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

# Complete for the regex: destination, both dates and the whole occupancy group (adults, children, rooms).
CHECK_IN = datetime.date.today() + datetime.timedelta(days=14)
SENTENCE = (f'Tìm khách sạn ở Đà Lạt từ {CHECK_IN:%d/%m/%Y} đến {CHECK_IN + datetime.timedelta(days=2):%d/%m/%Y}, '
            '2 người lớn, 0 trẻ em, 1 phòng')
BASE = '/api/agent/conversations'


# (gateway, token, path) of every conversation this run created; closed with DELETE at the end (close_opened).
OPENED = []


def create(gateway, token):
    """POST a new conversation and remember it for the final cleanup; returns (status, value) like http()."""
    status, value = http(gateway, 'POST', BASE, {}, token)
    if status == 201 and isinstance(value, dict) and isinstance(value.get('conversationId'), str):
        OPENED.append((gateway, token, BASE + '/' + value['conversationId']))
    return status, value


def close_opened():
    """Phase 9: DELETE every conversation this run created (204, or 404 when already closed or expired). Counts only."""
    closed, failed = 0, 0
    while OPENED:
        gateway, token, path = OPENED.pop()
        status, _ = http(gateway, 'DELETE', path, None, token)
        if status in (204, 404):
            closed += 1
        else:
            failed += 1
    print(json.dumps({'case': 'cleanup: close this run\'s conversations', 'closed': closed, 'notClosed': failed}, ensure_ascii=False), flush=True)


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
    return subprocess.run(['docker', *args], check=True, capture_output=True, text=True, encoding='utf-8', errors='replace',
                          timeout=120).stdout.strip()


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
    status, created = create(gateway, token)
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


def personal(gateway, token, path, revision, read_type, reference=None):
    body = {'expectedRevision': revision, 'readType': read_type}
    if reference:
        body['reference'] = reference
    return http(gateway, 'POST', path + '/reads', body, token)


def phase8(gateway, project, token, other, check_in, expect_outcome, expect_refund):
    """Agent booking WRITE cases; exits on the first FAIL. Cancels the first account's booking at check_in."""
    status, created = create(gateway, token)
    report('phase8: create conversation', status == 201, http=status)
    path = BASE + '/' + created['conversationId']
    status, mine = personal(gateway, token, path, 0, 'MY_BOOKINGS')
    cards = (mine or {}).get('bookings') or []
    report('phase8: MY_BOOKINGS lists own bookings with opaque references', status == 200 and mine.get('status') == 'MY_BOOKINGS'
           and all(isinstance(c.get('reference'), str) and c['reference'].startswith('ref_') and 'bookingId' not in c for c in cards),
           http=status, bookings=len(cards))
    target = next((c for c in cards if c.get('checkIn') == check_in and c.get('status') in ('PENDING', 'PENDING_PAYMENT', 'CONFIRMED')), None)
    report('phase8: active booking for the check-in date is listed with DETAIL and CANCEL', target is not None
           and {'DETAIL', 'CANCEL'} <= set(target.get('actions') or []), status=(target or {}).get('status'), paymentState=(target or {}).get('paymentState'))
    status, detail = personal(gateway, token, path, mine['revision'], 'BOOKING_DETAIL', target['reference'])
    report('phase8: BOOKING_DETAIL by reference', status == 200 and len(detail.get('bookings') or []) == 1, http=status, status=(detail or {}).get('status'))
    reference = (detail['bookings'][0] or {}).get('reference')
    status, preview = personal(gateway, token, path, detail['revision'], 'CANCEL_PREVIEW', reference)
    card = (preview or {}).get('pendingWrite') or {}
    ok = status == 200 and preview.get('status') == 'NEED_CONFIRMATION' and card.get('outcome') == expect_outcome and card.get('confirmable') is True \
        and 'CONFIRM_CANCEL_BOOKING' in (preview.get('requiredActions') or [])
    if expect_refund is not None:
        ok = ok and card.get('refundAmount') == expect_refund and card.get('currency') == 'VND'
    else:
        ok = ok and card.get('refundAmount') is None
    report('phase8: CANCEL_PREVIEW issues a confirmable card with the expected outcome', ok, http=status, outcome=card.get('outcome'),
           refundMatches=(card.get('refundAmount') == expect_refund) if expect_refund is not None else card.get('refundAmount') is None)
    confirmation = card.get('confirmationId')

    if other:
        status, _ = http(gateway, 'GET', path, None, other)
        report('phase8: another account cannot read the conversation (404)', status == 404, http=status)
        status, _ = http(gateway, 'POST', path + '/confirmations', {'expectedRevision': preview['revision'], 'confirmationType': 'CANCEL_BOOKING',
                                                                    'confirmationId': confirmation}, other)
        report('phase8: another account cannot confirm in the conversation (404)', status == 404, http=status)
        status, own = create(gateway, other)
        own_path = BASE + '/' + own['conversationId']
        status, used = personal(gateway, other, own_path, 0, 'CANCEL_PREVIEW', reference)
        report('phase8: the reference is refused in another account\'s conversation (409 SELECTION_NOT_ADMITTED)',
               status == 409 and (used or {}).get('code') == 'SELECTION_NOT_ADMITTED', http=status, code=(used or {}).get('code'))
        status, used = http(gateway, 'POST', own_path + '/confirmations', {'expectedRevision': 0, 'confirmationType': 'CANCEL_BOOKING',
                                                                         'confirmationId': confirmation}, other)
        report('phase8: the confirmation ID is refused in another account\'s conversation (409 CONFIRMATION_NOT_ADMITTED)',
               status == 409 and (used or {}).get('code') == 'CONFIRMATION_NOT_ADMITTED', http=status, code=(used or {}).get('code'))
    else:
        skipped('phase8: another account', 'pass --fixture2 (a second existing CUSTOMER account)')

    status, text = http(gateway, 'POST', path + '/messages', {'message': 'Hủy đơn đặt phòng của tôi', 'expectedRevision': preview['revision']}, token)
    report('phase8: a cancel request in text is refused by the preflight, nothing cancelled', status == 200 and text.get('status') == 'UNSUPPORTED'
           and 'MY_BOOKINGS' in (text.get('suggestedReads') or []) and text.get('writeResult') is None, http=status, status=(text or {}).get('status'))
    status, stale = http(gateway, 'POST', path + '/confirmations', {'expectedRevision': text['revision'], 'confirmationType': 'CANCEL_BOOKING',
                                                                    'confirmationId': confirmation}, token)
    report('phase8: the card is no longer confirmable after a newer turn (409 CONFIRMATION_NOT_ADMITTED)',
           status == 409 and (stale or {}).get('code') == 'CONFIRMATION_NOT_ADMITTED', http=status, code=(stale or {}).get('code'))
    status, preview = personal(gateway, token, path, text['revision'], 'CANCEL_PREVIEW', reference)
    card = (preview or {}).get('pendingWrite') or {}
    report('phase8: a fresh preview issues a new card', status == 200 and card.get('confirmable') is True and card.get('confirmationId') != confirmation,
           http=status, outcome=card.get('outcome'), code=(preview or {}).get('code'))
    confirmation = card['confirmationId']
    status, done = http(gateway, 'POST', path + '/confirmations', {'expectedRevision': preview['revision'], 'confirmationType': 'CANCEL_BOOKING',
                                                                   'confirmationId': confirmation}, token, timeout=60)
    result = (done or {}).get('writeResult') or {}
    refund = expect_refund is not None
    report('phase8: CANCEL_BOOKING confirmed once: CANCELLED', status == 200 and result.get('outcome') == 'CANCELLED' and result.get('replayed') is False
           and result.get('refundRequested') is refund, http=status, outcome=result.get('outcome'), refundRequested=result.get('refundRequested'))
    status, again = http(gateway, 'POST', path + '/confirmations', {'expectedRevision': preview['revision'], 'confirmationType': 'CANCEL_BOOKING',
                                                                    'confirmationId': confirmation}, token, timeout=60)
    result = (again or {}).get('writeResult') or {}
    report('phase8: a repeated click is replayed, not cancelled again', status == 200 and result.get('outcome') == 'CANCELLED' and result.get('replayed') is True,
           http=status, replayed=result.get('replayed'))
    status, mine = personal(gateway, token, path, done['revision'], 'MY_BOOKINGS')
    after = next((c for c in (mine or {}).get('bookings') or [] if c.get('checkIn') == check_in), None)
    report('phase8: MY_BOOKINGS shows the booking CANCELLED without a CANCEL action', status == 200 and after is not None and after.get('status') == 'CANCELLED'
           and 'CANCEL' not in (after.get('actions') or []), http=status, status=(after or {}).get('status'))

    redis = [c for c in docker('ps', '-q', '--filter', 'label=com.docker.compose.project=' + project, '--filter', 'label=com.docker.compose.service=redis').split()]
    if len(redis) == 1:
        keys = [k for k in docker('exec', redis[0], 'redis-cli', '--scan', '--pattern', 'agent:conversation:*').split() if k]

        def value(key):
            kind = docker('exec', redis[0], 'redis-cli', 'TYPE', key)
            command = {'string': ['GET'], 'hash': ['HGETALL'], 'list': ['LRANGE', key, '0', '-1'], 'set': ['SMEMBERS'],
                       'zset': ['ZRANGE', key, '0', '-1']}.get(kind)
            if command is None:
                return ''
            return docker('exec', redis[0], 'redis-cli', command[0], *(command[1:] if len(command) > 1 else [key]))
        leaks = sum(1 for k in keys if token in value(k) or 'Bearer ' in value(k) or (other is not None and other in value(k)))
        report('phase8: no bearer token in Redis conversation values', leaks == 0, keys=len(keys), leaks=leaks)
    else:
        skipped('phase8: Redis scan', 'no single redis container in project ' + project)
    logs = subprocess.run(['docker', 'logs', agent_container(project)], capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=120)
    text = logs.stdout + logs.stderr
    report('phase8: no bearer token in the agent log', token not in text and (other is None or other not in text), lines=text.count('\n'))


def phase9(gateway, token, other):
    """Conversation lifecycle through the Gateway; exits on the first FAIL (cleanup still runs)."""
    status, first = create(gateway, token)
    report('phase9: create conversation', status == 201, http=status)
    path = BASE + '/' + first['conversationId']
    status, fresh = http(gateway, 'GET', path, None, token)
    report('phase9b: a new conversation has an empty history', status == 200 and (fresh or {}).get('history') == [] and 'history' not in first,
           http=status)
    phone = '09' + '1' * 8  # synthetic, never a real number
    email = 'smoke@example.invalid'  # reserved domain, never a real address
    status, turn = http(gateway, 'POST', path + '/messages',
                        {'message': 'Tìm khách sạn ở Đà Lạt, gọi ' + phone + ' hoặc ' + email, 'expectedRevision': 0}, token)
    report('phase9b: one message answered (no history field on /messages)', status == 200 and 'history' not in (turn or {}), http=status)
    status, snap = http(gateway, 'GET', path, None, token)
    history = (snap or {}).get('history') or []
    report('phase9b: GET returns USER/ASSISTANT text history without the raw number', status == 200
           and [h.get('role') for h in history] == ['USER', 'ASSISTANT'] and set(history[0]) == {'role', 'text'}
           and history[1].get('text') == (turn or {}).get('message') and phone not in json.dumps(snap, ensure_ascii=False),
           http=status, entries=len(history))
    raw = json.dumps(snap, ensure_ascii=False)
    report('phase9c: the USER line is the typed sentence, phone and e-mail masked', bool(history)
           and history[0].get('text') == 'Tìm khách sạn ở Đà Lạt, gọi [SĐT] hoặc [EMAIL]' and phone not in raw and email not in raw,
           http=status)
    if other:
        status, foreign = http(gateway, 'GET', path, None, other)
        report('phase9b: another account GET is 404 without history', status == 404 and 'history' not in (foreign or {}), http=status)
        status, foreign = http(gateway, 'DELETE', path, None, other)
        report('phase9: another account cannot delete the conversation (404 NOT_FOUND)', status == 404 and (foreign or {}).get('code') == 'NOT_FOUND',
               http=status, code=(foreign or {}).get('code'))
        status, _ = http(gateway, 'GET', path, None, token)
        report('phase9: the conversation is still there for its owner', status == 200, http=status)
    else:
        skipped('phase9: another account', 'pass --fixture2 (a second existing CUSTOMER account)')
    status, _ = http(gateway, 'DELETE', path, None, None)
    report('phase9: DELETE needs the owner token (401)', status == 401, http=status)
    limited = None
    for _ in range(11):  # this run's earlier conversations count too: open until the account limit refuses one
        status, value = create(gateway, token)
        if status != 201:
            limited = (status, value)
            break
    report('phase9: the 11th live conversation is refused (429 CONVERSATION_LIMIT)', limited is not None and limited[0] == 429
           and (limited[1] or {}).get('code') == 'CONVERSATION_LIMIT', http=limited and limited[0], code=limited and (limited[1] or {}).get('code'))
    status, body = http(gateway, 'DELETE', path, None, token)
    report('phase9: the owner closes one conversation (204, no body)', status == 204 and body is None, http=status)
    status, _ = http(gateway, 'GET', path, None, token)
    report('phase9: a closed conversation is gone (GET 404)', status == 404, http=status)
    status, _ = http(gateway, 'DELETE', path, None, token)
    report('phase9: closing it again is 404, not an error', status == 404, http=status)
    status, _ = create(gateway, token)
    report('phase9: the freed slot opens a new conversation (201)', status == 201, http=status)


def main():
    try:
        run()
    finally:
        close_opened()


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--gateway', default='http://127.0.0.1:8080')
    parser.add_argument('--project', default='checkinn-test', help='Compose project label of the running stack')
    parser.add_argument('--no-restart', action='store_true', help='Skip the restart/persistence step')
    parser.add_argument('--fixture', help='Private JSON file with email and password of an existing account (never printed)')
    parser.add_argument('--phase7', action='store_true', help='Also run the phase 7 typed READ cases (see the module docstring)')
    parser.add_argument('--city', default='Đà Lạt', help='City with published hotels on the target stack (phase 7)')
    parser.add_argument('--check-in', help='yyyy-mm-dd for the dated phase 7 search (AVAILABILITY); written as d/m/yyyy in the sentence')
    parser.add_argument('--check-out', help='yyyy-mm-dd for the dated phase 7 search (AVAILABILITY); written as d/m/yyyy in the sentence')
    parser.add_argument('--phase8', action='store_true', help='Run the phase 8 booking WRITE cases (CANCELS a synthetic booking; see the docstring)')
    parser.add_argument('--fixture2', help='Private JSON file of a second existing CUSTOMER account (phase 8 isolation cases)')
    parser.add_argument('--booking-check-in', help='yyyy-mm-dd check-in of the booking to cancel (phase 8)')
    parser.add_argument('--expect-outcome', default='CANCELLABLE_NO_CHARGE', help='Expected cancellation preview outcome (phase 8)')
    parser.add_argument('--expect-refund', type=float, help='Expected refund request amount in VND (phase 8, paid bookings)')
    parser.add_argument('--phase9', action='store_true', help='Run the phase 9 conversation lifecycle cases (see the docstring)')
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

    status, created = create(gateway, token)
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
    if args.phase8:
        if not args.booking_check_in:
            raise SystemExit('--phase8 needs --booking-check-in')
        other = None
        if args.fixture2:
            other, status = login_token(gateway, *credentials(args.fixture2))
            report('phase8: login with the second account', other is not None, http=status)
        phase8(gateway, args.project, token, other, args.booking_check_in, args.expect_outcome, args.expect_refund)
    if args.phase9:
        other = login_token(gateway, *credentials(args.fixture2))[0] if args.fixture2 else None
        phase9(gateway, token, other)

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
