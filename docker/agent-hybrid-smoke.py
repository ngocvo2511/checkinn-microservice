"""HYBRID (regex + Gemini) smoke through the Gateway of a running Docker stack whose agent has the Gemini key.

Each scenario is one synthetic sentence that the regex does not read completely, so it goes to the model: one Gemini
request per scenario. Each scenario uses a new conversation. Scenario E also confirms, through /confirmations, exactly
the proposals the server returned, to check that inferred values are applied only after confirmation (confirmations
do not call the model).

Credentials: an EXISTING account, from a private JSON fixture (--fixture: email, password; read in-process, never
printed or written) or from the shell (AGENT_SMOKE_LOGIN, AGENT_SMOKE_PASSWORD). No account is created.
Output per turn: HTTP status, status, outcome, retryable, the applied criteria, missing criteria, pending proposals /
confirmation, the number of results, error codes and latency. Never tokens, ids, answer text or hotel details.

--phase7 (HYBRID contract v3 on): questions about the selected hotel, a cancellation question the preflight does not
refuse, catalog filters (exact label applied; non-exact -> FILTERS proposal confirmed through /confirmations with exactly
the proposed codes; not in the catalog -> nothing applied) and filter-only searches listed without dates. Phrases come
from the operator after reading the stack's catalogs (--type-phrase, --amenity-phrase, --fuzzy-phrase, --missing-phrase).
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


def card_types(view):
    return [c.get('type') for c in (view or {}).get('results') or [] if isinstance(c, dict)]


def verdict(name, ok, **facts):
    print(json.dumps({'phase7': name, 'result': 'PASS' if ok else 'FAIL', **facts}, ensure_ascii=False), flush=True)


def skipped(case, reason):
    print(json.dumps({'case': case, 'result': 'SKIPPED', 'reason': reason}, ensure_ascii=False), flush=True)


def phase7(gateway, token, args):
    def conversation():
        status, created = smoke.http(gateway, 'POST', BASE, {}, token)
        return BASE + '/' + created['conversationId'], 0
    def say(label, path, revision, sentence):
        status, view, millis = timed(gateway, 'POST', path + '/messages', {'message': sentence, 'expectedRevision': revision}, token)
        summary(label, 'message', status, view, millis)
        return status, view if isinstance(view, dict) else {}
    # Selected-target questions: regex browse, UI selection of the first hotel card, then natural questions.
    path, rev = conversation()
    status, view = say('P1', path, rev, 'Tìm khách sạn ở ' + args.city)
    hotel = next((c.get('reference') for c in view.get('results') or [] if c.get('type') == 'HOTEL' and c.get('reference')), None)
    if hotel is None:
        skipped('selected-target questions (P1)', 'no hotel card for this city on the stack data')
    else:
        status, selected, millis = timed(gateway, 'POST', path + '/selections', {'expectedRevision': view['revision'], 'reference': hotel}, token)
        summary('P1', 'select', status, selected, millis)
        status, rooms = say('P1', path, selected['revision'], 'Khách sạn này có những loại phòng nào?')
        verdict('rooms question about the selected hotel', rooms.get('status') == 'GROUNDED' and 'ROOM' in card_types(rooms), cards=card_types(rooms))
        status, reviews = say('P1', path, rooms['revision'], 'Mọi người nhận xét về nơi này thế nào?')
        verdict('reviews question about the selected hotel', reviews.get('status') in ('GROUNDED', 'READ_UNAVAILABLE'),
                status=reviews.get('status'), cards=card_types(reviews))
    path, rev = conversation()
    status, policy = say('P2', path, rev, 'Hủy trước bao lâu thì được miễn phí?')
    verdict('policy question not refused by the preflight', policy.get('status') == 'GROUNDED' and 'CANCELLATION_POLICY' in card_types(policy),
            cards=card_types(policy))
    amenities = bool(args.amenity_phrase)  # an empty phrase means the stack's amenity catalog is empty
    no_amenities = 'the stack amenity catalog is empty (--amenity-phrase "")'
    path, rev = conversation()
    sentence = ('Tìm %s có %s ở %s' % (args.type_phrase, args.amenity_phrase, args.city)) if amenities else 'Tìm %s ở %s' % (args.type_phrase, args.city)
    status, exact = say('P3', path, rev, sentence)
    criteria = exact.get('criteria') or {}
    verdict('exact catalog labels applied' + ('' if amenities else ' (type only)'), bool(criteria.get('accommodationTypes'))
            and (bool(criteria.get('amenityCodes')) or not amenities) and exact.get('status') in ('GROUNDED', 'NEED_DATES'), status=exact.get('status'))
    if not amenities:
        skipped('non-exact phrase becomes a FILTERS proposal (P4)', no_amenities)
    else:
        path, rev = conversation()
        status, fuzzy = say('P4', path, rev, 'Tìm chỗ có %s ở %s' % (args.fuzzy_phrase, args.city))
        proposal = next((p for p in fuzzy.get('pendingProposals') or [] if p.get('confirmationType') == 'FILTERS'), None)
        if proposal is None:
            verdict('non-exact phrase becomes a FILTERS proposal', False, status=fuzzy.get('status'), applied=(fuzzy.get('criteria') or {}).get('amenityCodes'))
        else:
            body = {'confirmationType': 'FILTERS', 'expectedRevision': fuzzy['revision'],
                    'filters': {'accommodationTypes': proposal.get('accommodationTypes') or [], 'amenityCodes': proposal.get('amenityCodes') or []}}
            status, confirmed, millis = timed(gateway, 'POST', path + '/confirmations', body, token)
            summary('P4', 'confirm FILTERS', status, confirmed, millis)
            verdict('FILTERS proposal applied only after /confirmations', not (fuzzy.get('criteria') or {}).get('amenityCodes')
                    and status == 200 and bool(((confirmed or {}).get('criteria') or {}).get('amenityCodes') or ((confirmed or {}).get('criteria') or {}).get('accommodationTypes')),
                    statusAfter=(confirmed or {}).get('status'))
    path, rev = conversation()
    status, missing = say('P5', path, rev, 'Khách sạn ở %s có %s không?' % (args.city, args.missing_phrase))
    verdict('phrase outside the catalog applies nothing', not (missing.get('criteria') or {}).get('amenityCodes')
            and not (missing.get('pendingProposals')), status=missing.get('status'))
    for label, first, second in (('P6a', 'Tìm %s ở %s' % (args.type_phrase, args.city), None),
                                 ('P6b', 'Khách sạn có %s ở %s' % (args.amenity_phrase, args.city), None),
                                 ('P6c', 'Tìm khách sạn ở ' + args.city, 'có %s nữa nhé' % args.amenity_phrase)):
        if not amenities and label != 'P6a':
            skipped('filter-only search listed without dates (' + label + ')', no_amenities)
            continue
        path, rev = conversation()
        status, view = say(label, path, rev, first)
        if second:
            status, view = say(label, path, view['revision'], second)
        criteria = view.get('criteria') or {}
        verdict('filter-only search listed without dates (' + label + ')', view.get('status') == 'GROUNDED'
                and bool(criteria.get('accommodationTypes') or criteria.get('amenityCodes')) and not criteria.get('checkIn'), status=view.get('status'),
                results=len(view.get('results') or []))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--gateway', default='http://127.0.0.1:8080')
    parser.add_argument('--fixture', help='Private JSON file with email and password of an existing account (never printed)')
    parser.add_argument('--only', default=''.join(SCENARIOS), help='Scenario letters to run, e.g. AC (default: all; "" with --phase7 for none)')
    parser.add_argument('--phase7', action='store_true', help='Run the phase 7 scenarios after the letters')
    parser.add_argument('--city', default='Đà Lạt')
    parser.add_argument('--type-phrase', default='villa', help='Phrase equal to an accommodation-type label of the stack catalog')
    parser.add_argument('--amenity-phrase', default='hồ bơi', help='Phrase equal to an amenity label of the stack catalog; "" when the catalog is empty (amenity cases SKIPPED)')
    parser.add_argument('--fuzzy-phrase', default='chỗ đậu ô tô', help='Phrase meaning a catalog amenity without its exact label')
    parser.add_argument('--missing-phrase', default='sân golf', help='Facility the stack catalog does not have')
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
    if args.phase7:
        phase7(gateway, token, args)
    return 0


if __name__ == '__main__':
    sys.exit(main())
