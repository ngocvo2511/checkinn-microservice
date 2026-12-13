"""HYBRID (regex + Gemini) smoke through the Gateway of a running Docker stack whose agent has the Gemini key.

Each scenario is one synthetic sentence that the regex does not read completely, so it goes to the model: one Gemini
request per scenario. Each scenario uses a new conversation. Scenario E also confirms, through /confirmations, exactly
the proposals the server returned, to check that inferred values are applied only after confirmation (confirmations
do not call the model).

Credentials: an EXISTING account, from a private JSON fixture (--fixture: email, password; read in-process, never
printed or written) or from the shell (AGENT_SMOKE_LOGIN, AGENT_SMOKE_PASSWORD). No account is created.
Output per turn: HTTP status, status, outcome, retryable, the applied criteria, missing criteria, pending proposals /
confirmation, the number of results, error codes and latency. Never tokens, ids, answer text or hotel details.
"""
import argparse
import importlib.util
import json
import sys
import time
from pathlib import Path

_spec = importlib.util.spec_from_file_location('agent_smoke', Path(__file__).with_name('agent-smoke.py'))
smoke = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(smoke)

BASE = smoke.BASE
SCENARIOS = {
    'A': 'Lên Hà Nội tối mai xem hòa nhạc',
    'B': 'Motel ở Vũng Tàu, giá không quá 400k một đêm',
    'C': 'Huế quanh 500 nghìn một đêm',
    'D': 'Ở Phú Quốc 2 đêm từ ngày mai',
    'E': 'Hai vợ chồng muốn đi Đà Lạt',
}
CRITERIA = ('cityName', 'checkIn', 'checkOut', 'adults', 'children', 'rooms', 'occupancyConfirmed', 'minPrice', 'maxPrice',
            'referencePriceExclusive', 'starRatings', 'guestRatings', 'accommodationTypes', 'amenityCodes', 'hotelName')


def summary(scenario, step, status, view, millis):
    view = view if isinstance(view, dict) else {}
    criteria = view.get('criteria') or {}
    line = {'scenario': scenario, 'step': step, 'http': status, 'millis': millis,
            'status': view.get('status'), 'outcome': view.get('outcome'), 'retryable': view.get('retryable'),
            'code': view.get('code'), 'revision': view.get('revision'),
            'criteria': {k: criteria[k] for k in CRITERIA if criteria.get(k) not in (None, [], False)},
            'missing': view.get('missingCriteria'), 'pendingProposals': view.get('pendingProposals'),
            'pendingConfirmation': view.get('pendingConfirmation'), 'requiredActions': view.get('requiredActions'),
            'results': len(view.get('results') or []), 'errors': view.get('errors')}
    print(json.dumps({k: v for k, v in line.items() if v not in (None, [])}, ensure_ascii=False), flush=True)


def timed(gateway, method, path, body, token):
    started = time.monotonic()
    status, value = smoke.http(gateway, method, path, body, token, timeout=90)
    return status, value, int((time.monotonic() - started) * 1000)


def confirmations(view):
    """Exactly the tuples the server offered, as /confirmations bodies (without expectedRevision)."""
    bodies = []
    pending = view.get('pendingConfirmation')
    if isinstance(pending, dict) and pending.get('confirmationType') == 'OCCUPANCY':
        bodies.append({'confirmationType': 'OCCUPANCY', 'occupancy': {k: pending[k] for k in ('adults', 'children', 'rooms')}})
    for proposal in view.get('pendingProposals') or []:
        if proposal.get('confirmationType') == 'STAY_DATES':
            bodies.append({'confirmationType': 'STAY_DATES',
                           'stay': {'checkIn': proposal['checkIn'], 'checkOut': proposal['checkOut']}})
        elif proposal.get('confirmationType') == 'DESTINATION':
            bodies.append({'confirmationType': 'DESTINATION', 'destination': {'cityName': proposal['cityName']}})
    return bodies


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--gateway', default='http://127.0.0.1:8080')
    parser.add_argument('--fixture', help='Private JSON file with email and password of an existing account (never printed)')
    parser.add_argument('--only', default=''.join(SCENARIOS), help='Scenario letters to run, e.g. AC (default: all)')
    args = parser.parse_args()
    gateway = args.gateway.rstrip('/')
    login, password = smoke.credentials(args.fixture)
    if not login or not password:
        raise SystemExit('Pass --fixture or set AGENT_SMOKE_LOGIN and AGENT_SMOKE_PASSWORD')
    token, status = smoke.login_token(gateway, login, password)
    print(json.dumps({'step': 'login', 'http': status, 'ok': token is not None}), flush=True)
    if token is None:
        return 1

    for scenario in args.only.upper():
        sentence = SCENARIOS[scenario]
        status, created = smoke.http(gateway, 'POST', BASE, {}, token)
        if status != 201 or not isinstance(created, dict):
            summary(scenario, 'create', status, created, 0)
            continue
        path = BASE + '/' + created['conversationId']
        status, view, millis = timed(gateway, 'POST', path + '/messages', {'message': sentence, 'expectedRevision': 0}, token)
        summary(scenario, 'message', status, view, millis)
        if scenario != 'E' or status != 200 or not isinstance(view, dict):
            continue
        for body in confirmations(view):
            body['expectedRevision'] = view['revision']
            status, after, millis = timed(gateway, 'POST', path + '/confirmations', body, token)
            summary(scenario, 'confirm ' + body['confirmationType'], status, after, millis)
            if status != 200 or not isinstance(after, dict):
                break
            view = after
    return 0


if __name__ == '__main__':
    sys.exit(main())
