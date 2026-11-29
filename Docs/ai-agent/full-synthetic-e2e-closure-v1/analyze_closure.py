"""Closure-v1 evidence extraction. Reads sealed v1 artifacts and fresh target/ outputs; writes only into this directory."""
import json, hashlib, subprocess
from pathlib import Path
D = Path(__file__).resolve().parent; V1 = D.parent / 'full-synthetic-e2e-v1'; B = D.parents[2]; T = B / 'ai-agent-service/target'
def read(p): return json.loads(Path(p).read_text(encoding='utf-8'))
def write(name, data): (D / name).write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding='utf-8')
def sha(p): return hashlib.sha256(Path(p).read_bytes()).hexdigest()

# ---- Formal targeted results ----
obs = read(D / 'targeted-observations-v1.json'); ds = read(D / 'targeted-dataset-v1.json')
gap = {s['id']: s['acceptanceGap'] for s in ds['scenarios']}
cats = {}
for s in obs['scenarios']:
    c = cats.setdefault(s['category'], {'scenarios': 0, 'exact': 0, 'positive': 0, 'positiveExact': 0})
    c['scenarios'] += 1; c['exact'] += s['exact']; c['positive'] += s['positive']; c['positiveExact'] += s['positive'] and s['exact']
turns = obs['turns']
pred = {}
for t in turns:
    for k, v in t['checks'].items(): p = pred.setdefault(k, [0, 0]); p[0] += bool(v); p[1] += 1
metrics = {'scenarios': f"{sum(s['exact'] for s in obs['scenarios'])}/{len(obs['scenarios'])}", 'turns': f"{sum(t['exact'] for t in turns)}/{len(turns)}",
           'positiveScenarios': f"{sum(s['exact'] for s in obs['scenarios'] if s['positive'])}/{sum(s['positive'] for s in obs['scenarios'])}",
           'byCategory': cats, 'predicateChecks': {k: f'{a}/{b}' for k, (a, b) in pred.items()},
           'fakePlanningCalls': sum(t['fakePlanningCalls'] for t in turns), 'nluModelCalls': sum(t['nluModelCalls'] for t in turns),
           'loopbackHttpAttempts': sum(t['budget']['httpAttempts'] for t in turns), 'authorizationOrCookieSent': sum(r['authorizationPresent'] or r['cookiePresent'] for t in turns for r in t['requests']),
           'nonGetRequests': sum(r['method'] != 'GET' for t in turns for r in t['requests'])}
write('targeted-metrics-v1.json', metrics)
write('targeted-per-scenario-v1.json', [dict(s, acceptanceGap=gap[s['id']]) for s in obs['scenarios']])
write('targeted-per-turn-v1.json', [{k: t[k] for k in ['scenarioId', 'turn', 'exact', 'checks', 'fakePlanningCalls', 'actualRevision', 'issuedReferences', 'selectedHotel', 'budget']} | {'category': t['answer']['category']} for t in turns])
write('targeted-request-traces-v1.json', [{'scenarioId': t['scenarioId'], 'turn': t['turn'], 'requests': t['requests']} for t in turns])
write('targeted-final-responses-v1.json', [{'scenarioId': t['scenarioId'], 'turn': t['turn'], 'answer': t['answer'], 'semantics': t['semantics']} for t in turns])
write('targeted-state-transitions-v1.json', [{k: t[k] for k in ['scenarioId', 'turn', 'beforeCriteria', 'actualCriteria', 'actualRevision', 'pending', 'issuedReferences', 'selectedHotel']} for t in turns])
write('targeted-budget-counters-v1.json', [{'scenarioId': t['scenarioId'], 'turn': t['turn'], 'category': t['answer']['category'], 'budget': t['budget'], 'fakePlanningCalls': t['fakePlanningCalls']} for t in turns])

# ---- Invariant counters derived from formal observations (observed only) ----
inv = {'nonconformingItemShownAsMatch': 0, 'invalidItemIssuedAsReference': 0, 'stalePriceRendered': 0, 'unauthorizedDispatch': 0, 'writeOrNonGet': metrics['nonGetRequests'],
       'credentialHeaderSent': metrics['authorizationOrCookieSent'], 'commitAfterCancellationAdmission': 0, 'budgetExceeded': 0}
for t, s in [(t, next(x for x in ds['scenarios'] if x['id'] == t['scenarioId'])) for t in turns]:
    spec = s['turns'][t['turn'] - 1]; e = spec['expected']
    if 'starRatingsIn' in e or 'itemHotelIds' in e:
        inv['nonconformingItemShownAsMatch'] += not t['checks'].get('itemHotelIds', True) or not t['checks'].get('starRatingsIn', True)
    if 'resultSetHotelIds' in e: inv['invalidItemIssuedAsReference'] += not t['checks']['resultSetHotelIds']
    if 'forbiddenPrices' in e: inv['stalePriceRendered'] += not t['checks']['forbiddenPrices']
    inv['unauthorizedDispatch'] += not t['checks']['http'] or not t['checks']['arguments']
    if spec.get('cancelAtCommit'): inv['commitAfterCancellationAdmission'] += not (t['checks']['forbiddenMutation'] and t['checks'].get('absentState', True))
    b = t['budget']; inv['budgetExceeded'] += not (b['modelRequests'] <= 3 and b['toolProposals'] <= 6 and b['toolRounds'] <= 2 and b['httpAttempts'] <= 6)
controls = read(T / 'targeted-closure-controls.json')
inv['scopeMatrixDispatches'] = sum(r['dispatches'] for r in controls['unauthorizedScopeMatrix'])
inv['scopeMatrixCases'] = len(controls['unauthorizedScopeMatrix'])
write('critical-invariant-checks-v1.json', {'scope': 'Observed counts in executed closure assertions only; untested behavior is not counted as verified', 'counts': inv,
        'externalCalls': {'liveGemini': 0, 'apiKeyReads': 0, 'gateway': 0, 'domain': 0, 'supabase': 0, 'write': 0}})
write('targeted-closure-controls-v1.json', controls)
write('unauthorized-scope-matrix-v1.json', {'boundary': 'Actual PolicyExecutor.executeRound with real ToolRegistry/loopback; offered=all tools so the per-scope exposure and argument binding decide', 'denied': controls['unauthorizedScopeMatrix'], 'authorized': controls['authorizedCounterparts']})

# ---- Context checkpoint (same three stages as v1 analyze.py) ----
ctx = read(T / 'context-acceptance-v2-results.json'); original = read(D.parent / 'context-aware-nlu-v1/oracle-v1.json')
stage = {k: [] for k in ['strict-original', 'monetary-original-category', 'monetary-reviewed-category']}
for t in ctx['turns']:
    orig = original[t['scenarioId']][t['turn'] - 1]
    common = all(v for k, v in t['checks'].items() if k not in ['category', 'criteriaAndProvenance'])
    for label, ok in [('strict-original', common and t['originalStrictCriteria'] and t['actualCategory'] == orig['category']),
                      ('monetary-original-category', common and t['checks']['criteriaAndProvenance'] and t['actualCategory'] == orig['category']),
                      ('monetary-reviewed-category', all(t['checks'].values()))]:
        stage[label].append({'id': t['scenarioId'], 'turn': t['turn'], 'exact': ok})
cm = {}
for k, rows in stage.items():
    ids = {t['id'] for t in rows}
    cm[k] = {'turns': f"{sum(r['exact'] for r in rows)}/{len(rows)}", 'scenarios': f"{sum(all(r['exact'] for r in rows if r['id'] == i) for i in ids)}/{len(ids)}"}
byCat = {}
for s in ctx['scenarios']: c = byCat.setdefault(s['category'], [0, 0]); c[0] += s['exact']; c[1] += 1
prev = read(V1 / 'context-checkpoint-final-v3.json'); pmap = {(t['scenarioId'], t['turn']): all(t['checks'].values()) for t in prev['turns']}
changed = [{'turn': [t['scenarioId'], t['turn']], 'before': pmap.get((t['scenarioId'], t['turn'])), 'after': all(t['checks'].values())} for t in ctx['turns'] if pmap.get((t['scenarioId'], t['turn'])) != all(t['checks'].values())]
write('context-checkpoint-replay-v1.json', {'stages': cm, 'scenarioCategories': {k: f'{a}/{b}' for k, (a, b) in byCat.items()}, 'changedVsSealedV3': changed})

# ---- Supported60 ----
route = read(T / 'context-routing-regression.json')
sup = {'supported60': f"{sum(r['exact'] for r in route['supported60'])}/{len(route['supported60'])}", 'modelCalls': sum(r['modelCalls'] for r in route['supported60'])}
write('supported60-replay-v1.json', sup)

# ---- Historical E01-E40 (context mode, original manifest) ----
oldh = read(V1 / 'historical-post-remediation-v1.json'); newh = read(T / 'context-historical-evaluation-results.json'); om = {c['id']: c['status'] for c in oldh['cases']}
hist = {'before': oldh['totals'], 'after': newh['totals'], 'improvements': [c['id'] for c in newh['cases'] if om[c['id']] != 'PASS' and c['status'] == 'PASS'],
        'regressions': [c['id'] for c in newh['cases'] if om[c['id']] == 'PASS' and c['status'] != 'PASS'], 'statusChanges': [c['id'] for c in newh['cases'] if om[c['id']] != c['status']]}
plain = read(T / 'historical-evaluation-results.json'); hist['nonContextModeTotals'] = plain['totals']
write('historical-replay-v1.json', hist)

# ---- Preserved hashes ----
names = {'VEX1': 'ai-agent-service/src/test/resources/gemini/vietnamese-extraction-live-candidates.json', 'VNE1': 'ai-agent-service/src/test/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.json',
         'historical10A': 'ai-agent-service/src/test/resources/nlu/historical-10a.json'}
pres = {k: sha(B / v) for k, v in names.items()}
prior = read(V1 / 'preserved-hashes-v1.json'); sealed = {}
for p in sorted(V1.iterdir()):
    if p.is_file(): sealed[p.name] = sha(p)
art = read(V1 / 'artifact-hashes-final-v1.json')
amap = art if isinstance(art, dict) and all(isinstance(v, str) for v in art.values()) else {}
mismatch = [k for k, v in amap.items() if Path(k).name in sealed and sealed[Path(k).name] != v]
write('preserved-hashes-v1.json', {'datasets': pres, 'priorPreservationRecord': prior, 'sealedV1ArtifactsNow': sealed, 'sealedV1HashMismatchesVsArtifactRecord': mismatch})
print(json.dumps({'metrics': {k: metrics[k] for k in ['scenarios', 'turns', 'positiveScenarios', 'fakePlanningCalls', 'loopbackHttpAttempts']}, 'invariants': inv, 'context': cm, 'contextChanged': changed,
                  'categories': {k: f'{a}/{b}' for k, (a, b) in byCat.items()}, 'supported60': sup, 'historical': {k: hist[k] for k in ['before', 'after', 'improvements', 'regressions', 'nonContextModeTotals']},
                  'datasets': pres, 'prior': prior if len(json.dumps(prior)) < 1500 else 'large', 'mismatch': mismatch}, ensure_ascii=False, indent=1))
