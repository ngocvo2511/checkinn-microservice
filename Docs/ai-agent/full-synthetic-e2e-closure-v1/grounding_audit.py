"""Independent structured grounding + criteria-conformance audit (closure v1). Joins rendered A01 cards to evidence by hotelId."""
import json, decimal
from pathlib import Path
D = Path(__file__).resolve().parent
def read(n): return json.loads((D / n).read_text(encoding='utf-8'))
files = {'targeted': 'targeted-observations-v1.json', **{c: f'replay-{c}-candidate-v1.json' for c in ['main60', 'main60-reviewed', 'fresh12', 'current-policy', 'current-policy-v2', 'supplemental', 'routes-extra']}}
summary = {}; failures = []
for cohort, name in files.items():
    x = read(name); g = c = 0
    for t in x['turns']:
        src = {e['id']: e for e in t.get('evidence', [])}; crit = t['actualCriteria']
        val = lambda k: crit.get(k, {}).get('value')
        for fact in t['answer']['facts']:
            rec = src.get(fact['evidenceId']); key = dict(cohort=cohort, scenarioId=t['scenarioId'], turn=t['turn'], toolId=fact['toolId'])
            if rec is None: failures.append(dict(key, reason='unbound evidence')); continue
            out, data = fact['values'], rec['facts']
            if fact['toolId'] == 'A01':
                byId = {i['hotelId']: i for i in data['items']}
                for card in out['items']:
                    g += 1; item = byId.get(card['hotelId'])
                    expect = None if item is None else {k: item[k] for k in ['hotelId', 'name', 'cityName', 'starRating', 'reviews'] if k in item} | {'baseOfferObservation': {k: item['offer'][k] for k in ['roomTypeId', 'quantity', 'unitPrice', 'totalPerNight', 'availableRooms', 'checkIn', 'checkOut', 'checkedAt'] if k in item['offer']}}
                    if expect != card: failures.append(dict(key, hotelId=card['hotelId'], reason='rendered card differs from evidence'))
                    c += 1; price = decimal.Decimal(str(card['baseOfferObservation']['unitPrice']))
                    ok = (not val('starRatings') or card.get('starRating') in val('starRatings')) and (val('minPrice') is None or price >= decimal.Decimal(str(val('minPrice')))) \
                        and (val('maxPrice') is None or price <= decimal.Decimal(str(val('maxPrice')))) and (not val('referencePriceExclusive') or price < decimal.Decimal(str(val('maxPrice'))))
                    if not ok: failures.append(dict(key, hotelId=card['hotelId'], reason='nonconforming card rendered as match'))
            else:
                for k, v in out.items():
                    if k in ('outcome', 'retrievedAt', 'checkedAt', 'reservationHold', 'scope', 'selectionOrdinal'): continue
                    g += 1
                    ref = [{f: r[f] for f in ['roomTypeId', 'hotelId', 'name', 'basePrice', 'capacity'] if f in r} for r in data['rooms']] if (fact['toolId'], k) == ('A03', 'rooms') else data.get(k)
                    # auditor v1.1: A03 rooms are a whitelist projection (same rule as sealed v1 audit); first draft compared whole objects
                    if ref != v: failures.append(dict(key, field=k, reason='rendered field differs from evidence'))
    summary[cohort] = {'groundedFieldGroups': g, 'conformanceChecks': c}
(D / 'grounding-and-conformance-audit-v1.json').write_text(json.dumps({'scope': 'Structured fields only (no free-text claim extraction); A01 joined by hotelId; conformance uses actual committed criteria', 'summary': summary, 'failures': failures}, ensure_ascii=False, indent=1), encoding='utf-8')
print(json.dumps(summary), len(failures)); [print(f) for f in failures[:10]]
