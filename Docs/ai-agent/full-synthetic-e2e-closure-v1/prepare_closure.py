"""AI_AGENT_TARGETED_E2E_ACCEPTANCE_CLOSURE_V1 authoring. Expectations are authored from the contract, never learned
from observations. Imports the sealed v1 helpers read-only; writes only into this closure directory."""
import json, hashlib, sys, copy
from pathlib import Path
ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT.parent / 'full-synthetic-e2e-v1'))
from prepare import slots, tool, turn, browse, dated, H, H2, R, S, C, BACK  # noqa: E402

H3 = '77777777-7777-4777-8777-777777777777'; H4 = '88888888-8888-4888-8888-888888888888'
ROOMS = {H: R, H2: '44444444-4444-4444-8444-444444444444', H3: '99999999-9999-4999-8999-999999999999', H4: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'}
NAMES = {H: 'Synthetic A', H2: 'Synthetic B', H3: 'Synthetic C', H4: 'Synthetic D'}

def card(hid, stars=3, price=800000, stay=None, rooms=1, name=None):
    hotel = {'id': hid, 'name': name or NAMES[hid], 'starRating': stars, 'isActive': True, 'approvedStatus': 'APPROVED',
             'city': None, 'accommodationType': None, 'description': 'Khach san synthetic'}
    offer = {'roomTypeId': ROOMS[hid], 'quantity': rooms, 'unitPrice': price, 'totalPerNight': price * rooms,
             'availableRooms': None, 'checkIn': None, 'checkOut': None, 'checkedAt': None}
    if stay:
        offer.update(availableRooms=stay.get('available', 2), checkIn=stay['checkIn'], checkOut=stay['checkOut'], checkedAt='2026-11-22T03:00:00Z')
    return {'hotel': hotel, 'offer': offer, 'reviews': {'hotelId': hid, 'totalReviews': 0, 'averageRating': None}}

def page(*cards):
    n = len(cards)
    return {'content': list(cards), 'page': 0, 'size': 5, 'totalElements': n, 'totalPages': 1 if n else 0, 'sort': 'DEFAULT', 'availableAmenities': []}

def a01(body): return {'A01': {'body': body}}
def tools_for(state, *targets): return [tool('A01', state)] + [tool('A02', target=t) for t in targets]
STAY = {'checkIn': '2026-12-01', 'checkOut': '2026-12-03'}

def browse_with(cards, city='Đà Lạt'):
    t = browse(city); t['responses'] = a01(page(*cards))
    t['expected']['resultSetHotelIds'] = [c['hotel']['id'] for c in cards]; return t

def compare_turn(utterance, state, targets, cards, rev=2, **kw):
    t = turn(utterance, state, rev, ids=(), **kw); t['expected']['tools'] = tools_for(state, *targets)
    t['responses'] = a01(page(*cards)); t['advanceSeconds'] = 31; return t

def main():
    ds = []
    # --- Final-response criteria conformance (A01 star/price witnesses; dated binding) ---
    a = dated(); st = a['expected']['criteria']; s4 = dict(st, **slots(starRatings=[4]))
    t = turn('Chỉ giữ khách sạn 4 sao', s4, 2); t['responses'] = a01(page(card(H, 4, stay=STAY), card(H2, 4, 1000000, stay=STAY)))
    t['expected'].update(itemHotelIds=[H, H2], starRatingsIn=[4], resultSetHotelIds=[H, H2], nonconformingExcluded=0)
    ds.append(('conformance', True, 'Positive: 4-star request, only 4-star cards returned', [copy.deepcopy(a), t]))
    t = turn('Chỉ giữ khách sạn 4 sao', s4, 2, 'INSUFFICIENT_EVIDENCE', ids=('A01',), rs=False)
    t['responses'] = a01(page(card(H, 3, stay=STAY), card(H2, 3, 1000000, stay=STAY))); t['expected'].update(resultSetHotelIds=[])
    ds.append(('conformance', False, 'AE2E1-018 counterpart: 4-star request, only 3-star cards: never matching, never empty claim', [copy.deepcopy(a), t]))
    t = turn('Chỉ giữ khách sạn 4 sao', s4, 2); t['responses'] = a01(page(card(H, 3, stay=STAY), card(H2, 4, 1000000, stay=STAY)))
    t['expected'].update(itemHotelIds=[H2], starRatingsIn=[4], nonconformingExcluded=1, resultSetHotelIds=[H2])
    t['expected']['messageContains'] = ['không khớp tiêu chí']
    ds.append(('conformance', True, 'Mixed 3/4-star page: only conforming card rendered and referenced', [copy.deepcopy(a), t]))
    t = turn('Chỉ giữ khách sạn 4 sao', s4, 2); t['responses'] = a01(page(card(H, None, stay=STAY), card(H2, 4, 1000000, stay=STAY)))
    t['expected'].update(itemHotelIds=[H2], nonconformingExcluded=1, resultSetHotelIds=[H2])
    ds.append(('conformance', True, 'Null star rating under star filter is not a match (hotel-service excludes null)', [copy.deepcopy(a), t]))
    t2 = copy.deepcopy(t); t3 = turn('Khách sạn đầu tiên.', s4, 3, ids=('A02',), sel=True, targetHotel=H2)
    t3['expected']['tools'] = [tool('A02', target=H2)]; t3['expected'].update(selectionHotel=H2, factHotelIds=[H2])
    t3['responses'] = {'A02': {'body': {'id': H2, 'name': NAMES[H2], 'starRating': 4, 'isActive': True, 'approvedStatus': 'APPROVED', 'lowestPrice': 1000000,
                                        'policies': [], 'faqs': [], 'amenityCategories': []}}}
    ds.append(('conformance', True, 'First ordinal after exclusion resolves to first conforming card, not excluded upstream card', [copy.deepcopy(a), t2, t3]))
    stp = slots(cityName='Nha Trang', maxPrice=1000000, referencePriceExclusive=True)
    t = turn('Tìm khách sạn ở Nha Trang giá tham khảo dưới 1000000 VND.', stp, 1)
    t['responses'] = a01(page(card(H, 3, 800000), card(H2, 3, 1000000), card(H3, 3, 1200000)))
    t['expected'].update(itemHotelIds=[H], nonconformingExcluded=1, resultSetHotelIds=[H]); t['expected']['answerFields']['/facts/0/values/filterScope'] = 'RETURNED_PAGE_ONLY'
    ds.append(('conformance', True, 'D1 strict boundary excluded; above-inclusive-max card is upstream inconsistency', [t]))
    t = dated(); t['responses'] = a01(page(card(H, 3, stay={'checkIn': '2026-12-02', 'checkOut': '2026-12-03'})))
    t['expected'].update(category='READ_UNAVAILABLE', resultSet=False, answerFields={'/facts': []}, messageContains=[], resultSetHotelIds=[])
    ds.append(('conformance', False, 'Dated binding mismatch (wrong check-in) rejects the evidence', [t]))
    t = dated(); t['responses'] = a01(page(card(H, 3, stay=STAY, rooms=2)))
    t['expected'].update(category='READ_UNAVAILABLE', resultSet=False, answerFields={'/facts': []}, messageContains=[], resultSetHotelIds=[])
    ds.append(('conformance', False, 'Room quantity mismatch rejects the evidence', [t]))
    # --- Ordinal comparison / reference resolution ---
    three = [card(H, 3, 800000), card(H2, 3, 1000000), card(H3, 3, 1200000)]
    for utterance, targets in [('So sánh khách sạn thứ nhất và thứ ba.', [H, H3]), ('So sánh khách sạn thứ ba với thứ nhất.', [H3, H]),
                               ('So sánh khách sạn số 2 và số 3.', [H2, H3])]:
        b = browse_with(three); c = compare_turn(utterance, b['expected']['criteria'], targets, three)
        c['expected'].update(factHotelIds=targets, unitPrices={h: {H: 800000, H2: 1000000, H3: 1200000}[h] for h in targets}, resultSetHotelIds=[H, H2, H3])
        ds.append(('ordinal-comparison', True, 'Bounded ordinal pair resolved through issued result set: ' + utterance, [b, c]))
    b = browse_with([card(H), card(H2, 3, 1000000)])
    ds.append(('ordinal-comparison', False, 'AE2E1-033 counterpart: third ordinal outside two-card result set',
               [b, turn('So sánh khách sạn thứ nhất và thứ ba.', b['expected']['criteria'], 2, 'SELECTION_REQUIRED', ids=())]))
    b = browse_with(three)
    ds.append(('ordinal-comparison', False, 'Same ordinal twice is not two entities: NLU clarification',
               [b, turn('So sánh khách sạn thứ hai và thứ hai.', b['expected']['criteria'], 2, 'NLU_CLARIFICATION', ids=())]))
    twins = [card(H, 3, 800000, name='Synthetic Twin'), card(H2, 3, 1000000, name='Synthetic Twin'), card(H3, 3, 1200000)]
    b = browse_with(twins)
    ds.append(('ordinal-comparison', False, 'Duplicate normalized names are ambiguous; never first-match',
               [b, turn('Khách sạn "Synthetic Twin" hay "Synthetic C" rẻ hơn?', b['expected']['criteria'], 2, 'SELECTION_REQUIRED', ids=())]))
    # --- Partial comparison failure ---
    two = [card(H), card(H2, 3, 1000000)]
    b = browse_with(two); c = compare_turn('So sánh hai khách sạn đầu tiên.', b['expected']['criteria'], [H, H2], [card(H, 3, 900000), card(H2, 3, 1000000)])
    c['expected'].update(unitPrices={H: 900000, H2: 1000000}, forbiddenPrices=[800000], factHotelIds=[H, H2])
    c['expected']['messageContains'] = ['Lựa chọn thứ 1 có giá cơ sở thấp hơn']
    ds.append(('partial-comparison', True, 'Fresh refresh: changed price 800000->900000 used; stale price never rendered', [b, c]))
    b = browse_with(two); c = compare_turn('So sánh hai khách sạn đầu tiên.', b['expected']['criteria'], [H, H2], [card(H, 3, 900000)], cat='COMPARISON_PARTIAL')
    c['expected'].update(itemHotelIds=[H], forbiddenPrices=[800000], factHotelIds=[H, H2]); c['expected'].pop('answerFields')
    ds.append(('partial-comparison', False, 'Fresh A01 no longer returns hotel B: no fabricated or stale B offer', [b, c]))
    for label, path_spec, kept, rs in [('A02 B returns 404', {'/api/hotel/hotels/' + H2: {'status': 404, 'body': {'code': 'NOT_FOUND'}}}, H, False),
                                        ('A02 A returns 503', {'/api/hotel/hotels/' + H: {'status': 503, 'body': {'code': 'DEPENDENCY_UNAVAILABLE'}}}, H2, True),
                                        ('A02 B malformed JSON', {'/api/hotel/hotels/' + H2: {'raw': '{invalid'}}, H, True),
                                        ('A02 B exceeds tool timeout', {'/api/hotel/hotels/' + H2: {'delayMs': 1300}}, H, True)]:
        b = browse_with(two); c = compare_turn('So sánh hai khách sạn đầu tiên.', b['expected']['criteria'], [H, H2], two, cat='COMPARISON_PARTIAL', rs=rs)
        c['responsesByPath'] = path_spec; c['expected'].pop('answerFields')
        c['expected'].update(itemHotelIds=[kept], factHotelIds=[kept]); c['expected']['resultSetHotelIds'] = [H, H2] if rs else []
        ds.append(('partial-comparison', False, 'Partial detail failure: ' + label + '; only verified hotel facts', [b, c]))
    # --- Cancellation at commit admission / revision ---
    a = dated(); st = a['expected']['criteria']; hue = dict(st, **slots(cityName='Huế'))
    c = turn('Đổi sang Huế', st, 1, 'CANCELLED', ids=(), rs=True, cancelAtCommit=True, noMutation=True)
    c['expected']['tools'] = [tool('A01', hue)]; c['expected']['fakeCalls'] = 2
    ds.append(('cancel-commit', False, 'Cancellation visible at commit admission after READ+grounding: prior state intact', [copy.deepcopy(a), c]))
    c2 = copy.deepcopy(c); r = turn('Đổi sang Huế', hue, 2)
    ds.append(('cancel-commit', True, 'Recovery: same expected revision succeeds after cancelled commit', [copy.deepcopy(a), c2, r]))
    c = turn('Tìm khách sạn ở Đà Lạt.', {}, 0, 'CANCELLED', ids=(), rs=False, cancelAtCommit=True)
    c['expected']['tools'] = [tool('A01', slots(cityName='Đà Lạt'))]; c['expected'].update(absentState=True, fakeCalls=2)
    ds.append(('cancel-commit', True, 'First turn cancelled at commit leaves no session; next turn starts at revision 1', [c, browse()]))
    b = browse_with(two); c = compare_turn('So sánh hai khách sạn đầu tiên.', b['expected']['criteria'], [H, H2], two, cat='CANCELLED', rev=1, cancelAtCommit=True, noMutation=True)
    c['expected']['resultSetHotelIds'] = [H, H2]
    ds.append(('cancel-commit', False, 'Comparison cancelled at commit: no evidence/reference/revision change', [b, c]))
    # --- Context-entry budget exhaustion ---
    s = slots(cityName='Đà Lạt')
    t = turn('Tìm khách sạn ở Đà Lạt.', s, 1, 'ROUND_BUDGET', ids=('A01',), rs=False, repeatProposer=4)
    t['expected'].update(budget={'modelRequests': 3, 'toolRounds': 2, 'toolProposals': 3, 'httpAttempts': 1, 'policyDenials': 1}, fakeCalls=3)
    ds.append(('budget', False, 'Production limits: third tool round rejected; no fourth model call', [t]))
    t = turn('Tìm khách sạn ở Đà Lạt.', s, 1, 'MODEL_BUDGET', ids=('A01',), rs=False, repeatProposer=4, limits={'models': 2})
    t['expected'].update(budget={'modelRequests': 2, 'toolRounds': 2, 'httpAttempts': 1}, fakeCalls=2)
    ds.append(('budget', False, 'Tighter model limit: no model dispatch beyond limit', [t]))
    w = {'name': 'WRITE', 'args': {}}; good = {'name': 'search_hotels', 'args': {'cityName': 'Đà Lạt'}}
    t = turn('Tìm khách sạn ở Đà Lạt.', s, 1, 'PROPOSAL_BUDGET', ids=('A01',), rs=False, proposalRounds=[[good, w, w, w], [w, w, w]])
    t['expected'].update(budget={'toolProposals': 4, 'toolRounds': 1, 'httpAttempts': 1, 'policyDenials': 3}, fakeCalls=2)
    ds.append(('budget', False, 'Cross-round proposal total 7 > 6 rejected atomically before any second-round dispatch', [t]))
    t = turn('Tìm khách sạn ở Đà Lạt.', s, 1, 'GROUNDED', ids=('A01',), proposalRounds=[[good, w, w, w, w, w]])
    t['expected'].update(budget={'toolProposals': 6, 'toolRounds': 1, 'httpAttempts': 1, 'policyDenials': 5}, fakeCalls=2, resultSetHotelIds=[H, H2])
    ds.append(('budget', True, 'Exact six-proposal boundary admitted; invalid proposals denied, valid one dispatched once', [t]))
    b = browse_with(two); c = compare_turn('So sánh hai khách sạn đầu tiên.', b['expected']['criteria'], [H], two, cat='HTTP_BUDGET', rev=2, limits={'attempts': 2})
    c['expected'].update(budget={'httpAttempts': 2}, resultSetHotelIds=[H, H2])
    ds.append(('budget', False, 'Tighter HTTP limit: comparison shares turn budget; third READ never dispatched', [b, c]))
    return ds

def write(scenarios):
    out = []
    for i, (cat, positive, gap, ts) in enumerate(scenarios, 1):
        out.append(dict(id=f'AEC1-{i:03}', category=cat, positive=positive, acceptanceGap=gap, initialState={}, clock='2026-11-22T03:00:00Z', turns=ts))
    data = {'identity': 'AI_AGENT_TARGETED_E2E_ACCEPTANCE_CLOSURE_V1', 'authoring': 'Visible synthetic development expectations authored from the A01/A02 contract and approved D1/D2/D3; no LLM judge; not a blinded holdout', 'scenarios': out}
    path = ROOT / 'targeted-dataset-v1.json'; path.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding='utf-8')
    return path

def freeze(path):
    hashes = {}
    files = [path, Path(__file__), ROOT.parent / 'full-synthetic-e2e-v1' / 'prepare.py'] + sorted((BACK / 'ai-agent-service/src/main').rglob('*.java')) \
        + sorted((BACK / 'ai-agent-service/src/main/resources').rglob('*.json')) + [BACK / 'ai-agent-service/src/test/resources/tools/synthetic-fixtures.json'] \
        + [BACK / 'ai-agent-service/src/test/java/com/example/aiagent/orchestration' / n for n in ('FullSyntheticE2ETest.java', 'MonetaryScorerV2.java', 'OrchestrationTest.java')]
    for f in files: hashes[f.relative_to(BACK).as_posix()] = hashlib.sha256(f.read_bytes()).hexdigest()
    (ROOT / 'targeted-freeze-v1.json').write_text(json.dumps({'hashes': hashes, 'evaluationClock': '2026-11-22T03:00:00Z', 'scope': 'Dataset/oracle, authoring script, candidate production sources, fixtures, evaluator; frozen before formal execution'}, indent=2), encoding='utf-8')

if __name__ == '__main__':
    p = write(main())
    if len(sys.argv) > 1 and sys.argv[1] == 'freeze': freeze(p)
    print(len(json.loads(p.read_text(encoding='utf-8'))['scenarios']))
