"""Final distinct price scenario + actual pending-READ supersession. Same budget, no retry.
The failed first/second phase observations remain unchanged. Local domain suspend is
the existing 10B.6A test-owned fault control; the model finishes before supersession.
"""
import json
import time
from concurrent.futures import ThreadPoolExecutor
import run_live as c
import runtime_batch as runtime

OUTPUT = c.HERE / 'live-closure-results-v1.json'


def save(): OUTPUT.write_text(json.dumps(c.ROWS, ensure_ascii=False, indent=2), encoding='utf-8')
c.save = save


def starts():
    path = c.LIVE / 'read-starts.jsonl'
    return path.read_text().splitlines() if path.exists() else []


def main():
    assert not OUTPUT.exists(), 'single-use closure client'
    users = json.loads((c.PRIVATE / 'test-users.private.json').read_text())
    status, login, _ = c.call('POST', '/api/auth/login', {'usernameOrEmail': users['C']['username'], 'password': users['C']['password']})
    assert status == 200; c.TOKEN = login['token']
    response = c.turn(c.create(), 'Tìm khách sạn ở Đà Nẵng từ 03/12/2026 đến 05/12/2026 cho 2 người lớn 0 trẻ em 1 phòng giá tối đa 1 triệu một đêm 3 sao', pause=False)
    data = response[1]
    c.record('C03-price', response, {'grounded': c.grounded(data), 'onlyH2': [x.get('hotelId') for x in data.get('results', []) if x['type'] == 'HOTEL'] == [c.H2],
                                   'price': c.card(data, 'HOTEL', c.H2).get('referencePrice') == 800000})
    if not c.ROWS[-1]['pass']: raise RuntimeError('price contract still failed; no further model attempts')
    state = c.create(); before = len(starts())
    runtime.runtime.suspend(['hotel'])
    try:
        with ThreadPoolExecutor(max_workers=1) as pool:
            old = pool.submit(c.turn, state, 'Tìm khách sạn ở Đà Nẵng từ 08/12/2026 đến 10/12/2026, 2 người lớn, 0 trẻ em, 1 phòng', False)
            deadline = time.monotonic() + 9
            while len(starts()) == before:
                if old.done() or time.monotonic() > deadline: raise RuntimeError('pending actual READ was not observed')
                time.sleep(0.02)
            newer = c.turn(state, 'Đặt phòng và thanh toán giúp tôi', pause=False)
            previous = old.result(timeout=15)
        c.record('C12-old', previous, {'readActuallyStarted': len(starts()) > before,
                                     'superseded': previous[0] == 409 and previous[1].get('code') == 'REQUEST_SUPERSEDED'})
        c.record('C12-new', newer, {'newCommitted': newer[0] == 200 and newer[1].get('revision') == state['revision'] + 1,
                                  'noStaleFacts': not newer[1].get('results')})
    finally:
        runtime.runtime.suspend(['hotel'], resume=True)
    time.sleep(1)
    snapshot = c.call('GET', c.BASE + '/' + state['conversationId'], token=c.TOKEN)
    c.record('C12-snapshot', snapshot, {'onlyNewRevision': snapshot[1].get('revision') == state['revision'] + 1,
                                     'noOldFacts': not snapshot[1].get('results')})


if __name__ == '__main__':
    try: main()
    except Exception as failure:
        save(); print('STOP:', type(failure).__name__, str(failure), flush=True); raise SystemExit(1)
