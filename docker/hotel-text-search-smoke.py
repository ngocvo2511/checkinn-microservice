"""Hotel text search through the Gateway, on the verified checkinn-test stack only.

Hides one public hotel and changes one room price, then restores both, also when a check fails.
"""
import importlib.util
import json
from pathlib import Path
import time
import urllib.error
import urllib.parse
import urllib.request

spec = importlib.util.spec_from_file_location('security', Path(__file__).with_name('booking-security-smoke.py'))
h = importlib.util.module_from_spec(spec)
spec.loader.exec_module(h)

GATEWAY = 'http://localhost:8080/api/hotel'
ADMIN = '00000000-0000-0000-0000-0000000000ad'
QUERY = 'yên tĩnh gần biển, có ban công ngắm hoàng hôn'
# One page must hold every candidate, so the search stays within one city.
CITY = 'Đà Nẵng'
passed = 0


def check(condition, label):
    global passed
    print(json.dumps({'case': label, 'result': 'PASS' if condition else 'FAIL'}), flush=True)
    if not condition:
        raise AssertionError(label)
    passed += 1


def call(path, token=None, method='GET', **params):
    url = GATEWAY + path + ('?' + urllib.parse.urlencode(params) if params else '')
    request = urllib.request.Request(url, method=method, headers={'Authorization': 'Bearer ' + token} if token else {})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        raw = error.read()
        return error.code, json.loads(raw) if raw else None


def search(**params):
    code, body = call('/hotels/offers/page', size=50, cityName=CITY, **params)
    if code != 200:
        raise AssertionError(f'search answered {code}')
    return body


def ids(page):
    return [row['hotel']['id'] for row in page['content']]


def sql(statement):
    return h.sql('checkinn_hotel', statement)


def rebuild(token):
    before = int(sql('SELECT coalesce(max(id), 0) FROM search.index_runs').splitlines()[0])
    if call('/admin/search-index/rebuild', token, 'POST')[0] != 202:
        raise AssertionError('rebuild was not accepted')
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        status = sql(f"SELECT status FROM search.index_runs WHERE id > {before} AND kind = 'REBUILD' ORDER BY id DESC LIMIT 1").strip()
        if status in ('SUCCEEDED', 'FAILED'):
            return status == 'SUCCEEDED'
        time.sleep(1)
    return False


def main():
    h.verify_running_clone('hotel-service')
    config = json.loads(h.run(h.COMPOSE + ['config', '--format', 'json']))
    key = config['services']['hotel-service']['environment']['SECRET_KEY']
    admin, owner = h.token(key, ADMIN, 'ADMIN'), h.token(key, ADMIN, 'OWNER')

    check(call('/admin/search-index')[0] == 401 and call('/admin/search-index', owner)[0] == 403
          and call('/admin/search-index/rebuild', owner, 'POST')[0] == 403, 'index administration is refused to guests and owners')
    check(rebuild(admin), 'administrator rebuilds the index')
    status = call('/admin/search-index', admin)[1]
    check(status['keywordReady'] and status['semanticReady'] and status['lastRun']['embedded'] == status['entries'], 'index is ready and complete')

    pages = {mode: search(q=QUERY, mode=mode) for mode in ('KEYWORD', 'SEMANTIC', 'HYBRID')}
    check(all(page['search']['mode'] == mode for mode, page in pages.items()), 'each answer names its mode')
    check(len({tuple(sorted(ids(page))) for page in pages.values()}) == 1, 'all modes return the same hotels')
    check(search(q=QUERY, mode='HYBRID')['content'][0]['match'] == pages['HYBRID']['content'][0]['match'], 'a repeated search gives the same result')
    check(call('/hotels/offers/page', q='x')[0] == 400 and call('/hotels/offers/page')[0] == 400
          and call('/hotels/offers/page', q=QUERY, sort='PRICE_ASC')[0] == 400, 'invalid searches are refused')

    best = pages['HYBRID']['content'][0]
    hotel, room, price = best['hotel']['id'], best['offer']['roomTypeId'], best['offer']['unitPrice']
    stored = sql(f"SELECT base_price FROM room_types WHERE id = '{room}'").strip()
    try:
        cheaper = 12345
        sql(f"UPDATE room_types SET base_price = {cheaper} WHERE id = '{room}'")
        found = {row['hotel']['id']: row['offer']['unitPrice'] for row in search(q=QUERY, maxPrice=cheaper)['content']}
        check(found == {hotel: cheaper}, 'a new price is shown and filtered before the index is refreshed')
        sql(f"UPDATE room_types SET base_price = {stored} WHERE id = '{room}'")
        check(next(row for row in search(q=QUERY)['content'] if row['hotel']['id'] == hotel)['offer']['unitPrice'] == price, 'the old price is back')

        sql(f"UPDATE hotels SET is_active = false WHERE id = '{hotel}'")
        check(hotel not in ids(search(q=QUERY)), 'a hidden hotel is not returned although it is still indexed')
        check(rebuild(admin) and sql(f"SELECT count(*) FROM search.chunks WHERE hotel_id = '{hotel}'").strip() == '0', 'the next run removes the hidden hotel')
        sql(f"UPDATE hotels SET is_active = true WHERE id = '{hotel}'")
        # The scheduled refresh may index it between the two steps; then it is simply ranked again.
        check(hotel in ids(search(q=QUERY)), 'a public hotel is returned before it is indexed')
    finally:
        sql(f"UPDATE room_types SET base_price = {stored} WHERE id = '{room}'")
        sql(f"UPDATE hotels SET is_active = true WHERE id = '{hotel}'")
        restored = rebuild(admin)
    check(restored and ids(search(q=QUERY)) == ids(pages['HYBRID']), 'data and order are restored')
    print(json.dumps({'passed': passed}), flush=True)


if __name__ == '__main__':
    main()
