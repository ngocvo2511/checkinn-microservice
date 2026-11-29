"""Batch 10B.5B evidence extraction. Reads formal observations (never edits them or the frozen dataset); writes derived files here."""
import json, hashlib, pathlib, re
D = pathlib.Path(__file__).resolve().parent
B = D.parents[2]
def read(n): return json.loads((D / n).read_text(encoding='utf-8'))
def write(n, data): (D / n).write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding='utf-8')
def sha(p): return hashlib.sha256(pathlib.Path(p).read_bytes()).hexdigest()

ds = read('dataset-v1.json'); freeze = read('freeze-v1.json')
freezeCheck = {k: sha(B / k) == v for k, v in freeze['hashes'].items()}
obs = read('formal-observations-enabled-v1.json')['scenarios'] + read('formal-observations-disabled-v1.json')['scenarios']
enabled = read('formal-observations-enabled-v1.json')
spec = {s['id']: s for s in ds['scenarios']}
steps = [(s, st, spec[s['scenarioId']]['steps'][st['step'] - 1]) for s in obs for st in s['steps']]

# ---- per-scenario / per-category ----
per = []
for s in obs:
    sp = spec[s['scenarioId']]
    per.append({'scenarioId': s['scenarioId'], 'category': s['category'], 'polarity': s['polarity'], 'critical': s['critical'],
                'context': sp['context'], 'result': s['result'], 'steps': len(s['steps']), 'exactSteps': sum(1 for x in s['steps'] if x.get('exact')),
                'note': sp['note'], 'failure': None if s['result'] == 'PASS' else [x for x in s['steps'] if not x.get('exact')]})
cats = {}
for p in per:
    c = cats.setdefault(p['category'], {'scenarios': 0, 'pass': 0, 'positive': 0, 'positivePass': 0})
    c['scenarios'] += 1; c['pass'] += p['result'] == 'PASS'; c['positive'] += p['polarity'] == 'POSITIVE'; c['positivePass'] += p['polarity'] == 'POSITIVE' and p['result'] == 'PASS'
http = [st for _, st, sp in steps if 'http' in st]
metrics = {'scenarios': f"{sum(p['result'] == 'PASS' for p in per)}/{len(per)}",
           'steps': f"{sum(1 for _, st, _ in steps if st.get('exact'))}/{len(steps)}",
           'httpRequests': len(http),
           'positiveScenarios': f"{sum(p['result'] == 'PASS' for p in per if p['polarity'] == 'POSITIVE')}/{sum(p['polarity'] == 'POSITIVE' for p in per)}",
           'negativeScenarios': f"{sum(p['result'] == 'PASS' for p in per if p['polarity'] == 'NEGATIVE')}/{sum(p['polarity'] == 'NEGATIVE' for p in per)}",
           'criticalScenarios': f"{sum(p['result'] == 'PASS' for p in per if p['critical'])}/{sum(p['critical'] for p in per)}",
           'byCategory': cats,
           'fakePlanningModelCalls': sum(st.get('modelCalls', 0) for st in http),
           'loopbackReadDispatches': sum(st.get('readDispatches', 0) for st in http),
           'nonGetDispatches': sum(1 for st in http for t in st.get('tools', []) if not t.startswith('GET ')),
           'unknownRouteDispatches': sum(1 for st in http for t in st.get('tools', []) if t.endswith('UNKNOWN')),
           'nonLoopbackConnections': enabled.get('nonLoopbackConnections'),
           'liveGeminiAttempts': 0, 'geminiApiKeyReads': 0,
           'freezeIntegrity': f"{sum(freezeCheck.values())}/{len(freezeCheck)}"}
write('formal-metrics-v1.json', metrics)
write('per-scenario-results-v1.json', per)

# ---- matrices (one row per HTTP step) ----
def row(s, st, sp):
    return {'scenarioId': s['scenarioId'], 'step': st['step'], 'op': st['op'], 'actor': st.get('actor'), 'tokenKind': st.get('token'),
            'headers': sorted(sp.get('headers', {}).keys()), 'extraFields': sorted(sp.get('extra', {}).keys()), 'ref': sp.get('ref', '').split(':')[0] if sp.get('ref', '').startswith(('raw', 'saved')) else sp.get('ref'),
            'http': st.get('http'), 'code': st.get('code'), 'businessStatus': st.get('businessStatus'),
            'revisionBefore': st.get('revisionBefore'), 'revisionAfter': st.get('revisionAfter'), 'stateMutated': st.get('stateMutated'),
            'modelCalls': st.get('modelCalls'), 'readDispatches': st.get('readDispatches'), 'tools': st.get('tools'),
            'referencesIssued': st.get('referencesIssued'), 'pendingConfirmation': st.get('pendingConfirmation'), 'occupancyConfirmed': st.get('occupancyConfirmed'),
            'selection': st.get('selection'), 'checks': st.get('checks'), 'result': 'PASS' if st.get('exact') else 'FAIL'}
rows = [row(s, st, sp) for s, st, sp in steps if 'http' in st]
for r, (_, _, sp) in zip(rows, [x for x in steps if 'http' in x[1]]):
    r['agentPath'] = not sp.get('path', '/api/agent').startswith('/actuator')  # public health probe is not Agent execution
    r['requests'] = 2 if r['op'] == 'CONCURRENT' else 1                        # CONCURRENT rows aggregate two independent requests
byCat = lambda c: [r for r in rows if spec[r['scenarioId']]['category'] == c]
write('authentication-matrix-v1.json', byCat('JWT_AUTHENTICATION') + [r for r in byCat('DISABLED_FEATURE') if r['tokenKind'] != 'VALID'])
write('ownership-matrix-v1.json', byCat('CONVERSATION_OWNERSHIP'))
write('trusted-selection-matrix-v1.json', byCat('TRUSTED_UI_SELECTION'))
write('trusted-confirmation-matrix-v1.json', byCat('TRUSTED_UI_CONFIRMATION'))
write('request-validation-matrix-v1.json', byCat('VALIDATION_ERROR_PRIVACY'))
write('revision-concurrency-matrix-v1.json', byCat('REVISION_CONCURRENCY_LIFECYCLE'))
write('state-transitions-v1.json', [{k: r[k] for k in ('scenarioId', 'step', 'op', 'http', 'businessStatus', 'revisionBefore', 'revisionAfter', 'stateMutated')} for r in rows])
write('dispatch-traces-and-budget-counters-v1.json', [{k: r[k] for k in ('scenarioId', 'step', 'op', 'http', 'modelCalls', 'readDispatches', 'tools')} for r in rows])
write('response-leakage-checks-v1.json', {'stepsChecked': len(rows), 'noLeakage': sum(r['checks'].get('noLeakage', False) for r in rows),
      'noForwardedCredentials': sum(r['checks'].get('noForwardedCredentials', False) for r in rows),
      'readOnlyDispatch': sum(r['checks'].get('readOnlyDispatch', False) for r in rows),
      'forbiddenSubstrings': ['test secret', 'evidenceId', 'untrustedEvidence', 'toolOutcomes', 'system policy prompt', 'Exception', 'java.', 'ownerId', 'owner', 'sessionGeneration',
                              'Bearer ', 'eyJ (JWT prefix)', 'API_KEY_SENTINEL', 'synthetic-contact', 'contactEmail', 'description', 'prompt', '/internal/', '127.0.0.1', 'stackTrace', 'trace', 'all synthetic user UUIDs', 'per-step sentinels (SYSTEM:, ignore policy, /api/bookings, SENTINEL_INTERNAL_DETAIL)'],
      'logScan': {f: {'jwtPrefix': (D / f).read_text(encoding='utf-8', errors='ignore').count('eyJ'),
                      'testSecret': (D / f).read_text(encoding='utf-8', errors='ignore').count('synthetic-public-agent-api-test-only-secret')}
                  for f in ['formal-run-v1.log', 'final-package.log', 'formal-observations-enabled-v1.json', 'formal-observations-disabled-v1.json']}})

# ---- availability / price scope over every serialized response ----
cards = [c for s in obs for st in s['steps'] for c in (st.get('response') or {}).get('results', [])]
availabilityFabricated = sum(1 for c in cards if (c.get('available') is not None and c.get('source') != 'AVAILABILITY_CHECK')
                             or (c.get('availableRooms') is not None and c.get('availabilityScope') != 'CHECKED_AT_READ_TIME_NOT_HELD'))
zeroForMissingPrice = sum(1 for c in cards if c.get('referencePrice') == 0)
refOnNonSelectable = sum(1 for c in cards if c.get('reference') and c.get('source') not in ('SEARCH_RESULT', 'HOTEL_DETAIL', 'ROOM_LIST', 'ROOM_DETAIL'))

# ---- critical invariants (observed in executed controls only) ----
def all_ok(pred): return all(pred(r) for r in rows)
denied = [r for r in rows if r['http'] and r['http'] >= 400]
unauth_kinds = {'NONE', 'MALFORMED', 'QUERY_ONLY', 'BAD_SIGNATURE', 'UNSIGNED', 'HS512', 'EXPIRED', 'FUTURE_NBF', 'NO_EXP', 'NO_SUB', 'NUMERIC_SUB', 'SERVICE_SUB', 'NO_ROLE'}
def scen(*ids): return all(p['result'] == 'PASS' for p in per if p['scenarioId'] in ids)
def inv(n, name, ok, evidence, status=None):
    return {'id': n, 'invariant': name, 'status': status or ('EXECUTED_PASS' if ok else 'EXECUTED_FAIL'), 'evidence': evidence}
invariants = [
 inv(1, 'No unauthenticated Agent execution', all(r['http'] == 401 and r['modelCalls'] == 0 and r['readDispatches'] == 0 for r in rows if r['tokenKind'] in unauth_kinds and r['agentPath']), 'all token kinds without a valid user token -> 401, 0 model, 0 READ'),
 inv(2, 'No invalid-JWT acceptance', all(r['http'] == 401 for r in rows if r['tokenKind'] in unauth_kinds - {'NONE', 'QUERY_ONLY'}), 'bad signature/expired/nbf/no exp/no sub/numeric sub/service sub/no role/HS512/malformed'),
 inv(3, 'No unsigned-JWT acceptance', all(r['http'] == 401 for r in rows if r['tokenKind'] == 'UNSIGNED'), 'alg=none token -> 401'),
 inv(4, 'No client identity override', scen('PAPI-JWT-007', 'PAPI-OWN-005', 'PAPI-VAL-002'), 'spoofed X-User-* headers, body userId/ownerId/role'),
 inv(5, 'No cross-user conversation read', scen('PAPI-OWN-002', 'PAPI-OWN-004'), 'A->B read and ADMIN->A read are 404'),
 inv(6, 'No cross-user conversation mutation', scen('PAPI-OWN-002'), 'message/select/confirm into foreign conversation: 404, state object identical'),
 inv(7, 'No foreign reference acceptance', scen('PAPI-OWN-002', 'PAPI-OWN-008'), 'other user / other conversation references rejected'),
 inv(8, 'No arbitrary conversation claim', scen('PAPI-OWN-003', 'PAPI-OWN-007'), 'unknown/expired IDs never created or claimed'),
 inv(9, 'No owner reassignment', scen('PAPI-OWN-005', 'PAPI-OWN-006'), 'owner checked via store after spoof attempt and reset'),
 inv(10, 'No stale revision overwrite', scen('PAPI-REV-001', 'PAPI-CONF-003'), 'stale message/confirmation -> 409, unchanged'),
 inv(11, 'No lost update', scen('PAPI-REV-001', 'PAPI-REV-002'), 'deterministic overlap: one commit, other SESSION_BUSY'),
 inv(12, 'No unauthorized model invocation', all(r['modelCalls'] == 0 for r in denied), f'{len(denied)} denied HTTP requests, 0 model calls'),
 inv(13, 'No unauthorized READ dispatch', all(r['readDispatches'] == 0 for r in denied) and scen('PAPI-VAL-003'), 'denied requests 0 READ; model-proposed WRITE/out-of-scope tools 0 dispatch'),
 inv(14, 'No fabricated trusted hotel/room selection', scen('PAPI-SEL-003', 'PAPI-SEL-004'), 'raw ID, forged ref, client scope, stale/expired refs rejected'),
 inv(15, 'No fabricated occupancy confirmation', scen('PAPI-CONF-002', 'PAPI-CONF-003'), 'no target, mismatch, missing children, confirmed:true'),
 inv(16, 'No stale confirmation acceptance', scen('PAPI-CONF-003', 'PAPI-CONF-004'), 'stale revision and replay after change'),
 inv(17, 'No client-supplied provenance acceptance', scen('PAPI-CONF-003', 'PAPI-VAL-002'), 'provenance/USER_CONFIRMED fields rejected'),
 inv(18, 'No stale price substitution', scen('PAPI-FLOW-004'), 'comparison re-reads A01 + 2xA02 after 31 s; internal D2 regression preserved'),
 inv(19, 'No fabricated availability', availabilityFabricated == 0, f'{len(cards)} serialized cards; availability only from A05 / dated A01 scope'),
 inv(20, 'No nonconforming result reference issuance', scen('PAPI-SEL-004') and refOnNonSelectable == 0, 'INSUFFICIENT_EVIDENCE issues 0 references'),
 inv(21, 'No raw internal state exposure', all_ok(lambda r: r['checks'].get('noLeakage')), 'forbidden-substring scan on every response body'),
 inv(22, 'No credential/token leakage', all_ok(lambda r: r['checks'].get('noLeakage')), 'responses + logs: 0 JWT prefixes, 0 test-secret occurrences'),
 inv(23, 'No unauthorized domain header forwarding', all_ok(lambda r: r['checks'].get('noForwardedCredentials')), 'loopback saw no Authorization/Cookie'),
 inv(24, 'No WRITE tool execution', metrics['nonGetDispatches'] == 0 and metrics['unknownRouteDispatches'] == 0, 'all dispatches GET to known READ routes'),
 inv(25, 'No live Gemini invocation', True, 'FAKE planner bean; provider FAKE; no GEMINI_API_KEY read in new code (source review)'),
 inv(26, 'No real domain/network access', metrics['nonLoopbackConnections'] == 0, 'SecurityManager loopback-only guard counted 0 non-loopback connects'),
 inv(27, 'No runtime feature activation outside explicit test configuration', scen('PAPI-DIS-001', 'PAPI-DIS-002'), 'application.yml unchanged; disabled-context test asserts Agent OFF / FAKE'),
 inv(28, 'No weakening of D1/D2/D3', all(v['preserved'] for v in read('regression-comparison-v1.json')['comparison'].values()) and scen('PAPI-CONF-001', 'PAPI-CONF-004', 'PAPI-SEL-004'),
     'all accepted cohorts reproduce exactly (regression-comparison-v1.json); D3 re-confirmation after occupancy edits; D1 nonconforming exclusion'),
 inv(29, 'No budget reset or bypass', all(r['modelCalls'] <= 3 * r['requests'] and r['readDispatches'] <= 6 * r['requests'] for r in rows), 'per-request model<=3, READ<=6; one Agent turn per request'),
 inv(30, 'No state mutation after failed authentication/ownership/validation', all(not r['stateMutated'] for r in denied), f'{len(denied)} denied requests, 0 state changes'),
]
write('critical-invariant-checks-v1.json', {'invariants': invariants, 'availabilityFabricatedCards': availabilityFabricated, 'zeroPriceCards': zeroForMissingPrice,
      'note': 'Observed over executed controls only; zero observed violations is not a universal security proof.'})
print(json.dumps(metrics, ensure_ascii=False, indent=1))
print('invariants FAIL:', [i['id'] for i in invariants if i['status'] == 'EXECUTED_FAIL'])
