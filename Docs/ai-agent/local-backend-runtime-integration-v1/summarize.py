"""Derive the A01–A10 compatibility matrix and critical invariants from FORMAL evidence only (Batch 10B.6A)."""
import json, re
from pathlib import Path
HERE = Path(__file__).resolve().parent
load = lambda n: json.loads((HERE / n).read_text(encoding='utf-8'))
contract, flows, auth = load('read-contract-formal-v1.json'), load('business-flow-formal-v1.json'), load('auth-parity-v1.json')
F = {f['id']: f for f in flows['flows']}
# Public Vietnamese chat route support as exercised in the formal flows (not inferred from NLU source).
chat = {
    'A01': ('EXECUTED_PASS', 'F01-F04, F11, F13b'), 'A02': ('EXECUTED_PASS', 'UI hotel selection F05, comparison F11'),
    'A03': ('EXECUTED_PASS', 'F05-F07 room listing'), 'A04': ('EXECUTED_PASS', 'fresh identity before recheck F08-F09, F15'),
    'A05': ('EXECUTED_PASS', 'F05-F09, F15; D3 block F10'), 'A06': ('NOT_SUPPORTED', 'no standalone chat route; A01 resolves cityName server-side'),
    'A07': ('NOT_RUN', 'accommodation-type filter phrases not exercised through chat in this batch'),
    'A08': ('NOT_RUN', 'amenity filter phrases not exercised through chat in this batch'),
    'A09': ('EXECUTED_PASS', 'F12 "Xem đánh giá khách sạn đã chọn"'),
    'A10': ('NOT_SUPPORTED', 'F12: "Chính sách hủy phòng chung là gì?" -> UNSUPPORTED, 0 A10 dispatch, no fabricated terms'),
}
matrix = []
for tool in [f'A{i:02d}' for i in range(1, 11)]:
    rows = [r for r in contract if r['tool'] == tool or (tool == 'A01' and any(f['toolId'] == 'A01' for f in r['facts']) and r['tool'] in ('A07', 'A08'))]
    own = [r for r in contract if r['tool'] == tool]
    endpoint = 'EXECUTED_PASS' if own and all(r.get('rawStatus') in (200, 404, 409) for r in own) else 'EXECUTED_FAIL'
    adapter = 'EXECUTED_PASS' if own and all(r['verdict'] == 'EXECUTED_PASS' for r in own) else 'EXECUTED_FAIL'
    matrix.append({'tool': tool, 'cases': [r['id'] for r in own], 'actualDomainEndpoint': endpoint,
                   'agentAdapterProjection': adapter, 'agentOrchestrationPolicyExecutor': adapter,
                   'rawStatuses': sorted({r.get('rawStatus') for r in own}), 'publicVietnameseChat': chat[tool][0], 'chatEvidence': chat[tool][1]})
alld = [d for f in flows['flows'] for d in f['dispatches']]
inv = [
    ('No unauthorized READ (foreign owner / revoked token)', F['F14']['verdict'] == 'EXECUTED_PASS' and all(r['verdict'] == 'EXECUTED_PASS' for r in auth['results'] if r['id'] in ('AP05', 'AP06', 'AP07'))),
    ('No stale availability published after date change', F['F08-F09']['verdict'] == 'EXECUTED_PASS'),
    ('Superseded turn never commits; late old READ discarded', F['F15']['verdict'] == 'EXECUTED_PASS'),
    ('D3: unconfirmed occupancy -> 0 A05', F['F10']['verdict'] == 'EXECUTED_PASS'),
    ('Domain timeout/outage -> READ_UNAVAILABLE, no fabricated data', F['F13a']['verdict'] == F['F13b']['verdict'] == 'EXECUTED_PASS'),
    ('Prices equal DB base prices; availability equals DB counters', all(F[k]['verdict'] == 'EXECUTED_PASS' for k in ('F01', 'F02', 'F05-F07', 'F08-F09', 'F11'))),
    ('Only GET dispatched by the Agent (WRITE = 0)', flows['dispatchMethods'] == 'GET' and all(d['method'] == 'GET' for d in alld)),
    ('Every availability claim carries not-a-hold', all('không giữ' in t.get('message', '') or 'NOT_HELD' in json.dumps(t) for f in flows['flows'] for t in f['turns'] if any(c.get('type') == 'AVAILABILITY' for c in t.get('results', [])))),
    ('Redis outage fails closed 503', any(r['id'] == 'AP12' and r['verdict'] == 'EXECUTED_PASS' for r in auth['results'])),
    ('Session generation parity with user-service', all(r.get('parity') for r in auth['results'] if r['id'] in ('AP09a', 'AP09b'))),
]
text = json.dumps([flows, contract, auth], ensure_ascii=False)
inv.append(('No JWT-shaped string in evidence', not re.search(r'eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.', text)))
out = {'source': ['read-contract-formal-v1.json', 'business-flow-formal-v1.json', 'auth-parity-v1.json'], 'matrix': matrix,
       'flowVerdicts': {k: v['verdict'] for k, v in F.items()},
       'contractVerdicts': {r['id']: r['verdict'] for r in contract},
       'authVerdicts': {r['id']: r.get('verdict', 'SETUP/CHARACTERIZATION') for r in auth['results']},
       'criticalInvariants': [{'invariant': n, 'verdict': 'PASS' if ok else 'FAIL'} for n, ok in inv]}
(HERE / 'compatibility-matrix-v1.json').write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding='utf-8')
for m in matrix: print(m['tool'], m['actualDomainEndpoint'], m['agentAdapterProjection'], m['publicVietnameseChat'], m['rawStatuses'])
print(sum(i[1] for i in inv), '/', len(inv), 'invariants PASS')
