"""Itinerary planning, saving and chat against the isolated test stack (checkinn-test), synthetic guests only.

    plan      POST /plan and /evaluate; planning again while OSRM is stopped still answers and marks travel times as estimates
    save      the draft becomes one trip; the same request id returns the same trip, other content is refused
    chat      request, change of length, removal of a place and "lưu" in the conversation; the draft is saved through the trip API
    order     a hotel stay is added to the saved trip and an order is created from it (cancelled at the end)

Needs the App scope up with place-service data (docker/README.md, "Itinerary planning data"), order-service, hotel-service,
booking-service and ai-agent-service with CHECKINN_AGENT_ITINERARY_ENABLED=true (the Compose default). The fixed rules read
every chat message completely, so no language model is called whatever AGENT_NLU is.
Run from the backend root after `./stack.ps1 -Test -Action Up -Scope App`:

    python -X utf8 docker/itinerary-smoke.py [--only plan,save,chat,order]

Only the osrm-backend container of the test project is stopped, and started again if it was running.
"""
import argparse
import importlib.util
import json
import sys
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

_spec = importlib.util.spec_from_file_location('order_smoke', Path(__file__).with_name('order-saga-smoke.py'))
orders = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(orders)
c, call = orders.c, orders.call

DA_LAT = {'latitude': 11.9404, 'longitude': 108.4583, 'label': 'Đà Lạt'}
START = datetime.now(timezone(timedelta(hours=7))).date() + timedelta(days=12)


def request(days=2, **extra):
    return {'base': DA_LAT, 'startDate': str(START), 'endDate': str(START + timedelta(days=days - 1)), **extra}


def stops(plan):
    return [stop for day in plan['days'] for stop in day['stops']]


def order_of(plan):
    return [{'date': day['date'], 'stops': [{'placeId': s['placeId'], 'kind': s['kind']} for s in day['stops']]} for day in plan['days']]


def trip_body(plan, request_id):
    return {'requestId': request_id, 'title': 'Itinerary smoke', 'destination': 'Đà Lạt', 'startDate': plan['startDate'], 'endDate': plan['endDate'],
            'days': [{'date': day['date'], 'items': [{'placeId': s['placeId'], 'plannedStart': s['start'], 'plannedEnd': s['end']} for s in day['stops']]}
                     for day in plan['days']]}


def make_plan(token, **extra):
    status, plan = call('POST', '/api/agent/itineraries/plan', token, request(**extra))
    if status != 200:
        raise RuntimeError(f'plan answered {status} {(plan or {}).get("code")}')
    return plan


def plan_scenario(env):
    token, _ = env.user()
    check = env.check
    status, _ = call('POST', '/api/agent/itineraries/plan', None, request())
    check(status == 401, 'plan: refused without a token')
    plan = make_plan(token)
    ids = [stop['placeId'] for stop in stops(plan)]
    check(len(plan['days']) == 2 and len(ids) > 2 and len(ids) == len(set(ids)), 'plan: two days without a repeated place')
    check(all(stop['arrival'] <= stop['start'] < stop['end'] for stop in stops(plan)), 'plan: every stop has valid times')
    status, same = call('POST', '/api/agent/itineraries/evaluate', token, {**request(), 'days': order_of(plan)})
    check(status == 200 and same['days'] == plan['days'], 'evaluate: the same order gets the same times')

    edited = order_of(plan)
    edited[0]['stops'].reverse()
    status, moved = call('POST', '/api/agent/itineraries/evaluate', token, {**request(), 'days': edited})
    check(status == 200 and order_of(moved)[0]['stops'] == edited[0]['stops'], 'evaluate: an edited order is kept')

    running = bool(c.run(c.COMPOSE + ['ps', '--status', 'running', '-q', 'osrm-backend']).strip())
    if running:
        check(not any(stop['travelEstimated'] for stop in stops(plan)), 'plan: with OSRM running travel times are real')
        orders.stop_service('osrm-backend')
    try:
        without = make_plan(token, pace='RELAXED')
        check(any(stop['travelEstimated'] for stop in stops(without)), 'plan: without OSRM travel times are marked as estimates')
    finally:
        if running:
            orders.start_service('osrm-backend')


def save_plan(env, token, plan, label):
    request_id = str(uuid.uuid4())
    status, trip = call('POST', '/api/trips/from-itinerary', token, trip_body(plan, request_id))
    env.check(status == 201, label + ': trip created')
    env.trips.append((token, trip['id']))
    return request_id, trip


def save_scenario(env):
    token, _ = env.user()
    check = env.check
    plan = make_plan(token)
    request_id, trip = save_plan(env, token, plan, 'save')
    status, again = call('POST', '/api/trips/from-itinerary', token, trip_body(plan, request_id))
    check(status == 200 and again['id'] == trip['id'], 'save: the same request returns the same trip')
    status, _ = call('POST', '/api/trips/from-itinerary', token, {**trip_body(plan, request_id), 'title': 'Other title'})
    check(status == 409, 'save: the same id with other content is refused')
    status, read = call('GET', f'/api/trips/{trip["id"]}', token)
    items = [item for day in read['days'] for item in day['items']]
    check(status == 200 and [str(item['plannedStart'])[:5] for item in items] == [stop['start'] for stop in stops(plan)],
          'save: every stop is in the trip with its planned time')
    other, _ = env.user()
    status, _ = call('GET', f'/api/trips/{trip["id"]}', other)
    check(status == 404, 'save: another guest does not see the trip')


def chat_scenario(env):
    token, _ = env.user()
    check = env.check
    base = '/api/agent/conversations'
    status, view = call('POST', base, token, {})
    check(status == 201, 'chat: conversation created')
    path = f'{base}/{view["conversationId"]}'

    def say(message):
        answer_status, answer = call('POST', path + '/messages', token, {'message': message, 'expectedRevision': view['revision']})
        if answer_status != 200:
            raise RuntimeError(f'chat answered {answer_status} {(answer or {}).get("code")}')
        return answer

    view = say(f'Lên lịch trình 3 ngày ở Đà Lạt từ {START.day}/{START.month}/{START.year}, đi thong thả')
    check(view['status'] == 'ITINERARY' and len(view['itinerary']['plan']['days']) == 3, 'chat: a complete request gives an itinerary')
    view = say('đổi thành 2 ngày')
    check(len(view['itinerary']['plan']['days']) == 2, 'chat: the length changes')
    removed = next(stop for stop in stops(view['itinerary']['plan']) if stop['kind'] == 'SIGHT')
    view = say('bỏ ' + removed['name'])
    check(removed['placeId'] not in [stop['placeId'] for stop in stops(view['itinerary']['plan'])], 'chat: a removed place is gone')
    view = say('lưu lịch trình này')
    status, mine = call('GET', '/api/trips', token)
    check(status == 200 and mine['totalItems'] == 0, 'chat: the agent saves nothing itself')
    status, reloaded = call('GET', path, token)
    check(status == 200 and reloaded['itinerary'] == view['itinerary'], 'chat: the draft is back after a reload')
    other, _ = env.user()
    status, _ = call('GET', path, other)
    check(status == 404, 'chat: another guest gets 404')
    save_plan(env, token, view['itinerary']['plan'], 'chat')
    call('DELETE', path, token)


def order_scenario(env):
    token, _ = env.user()
    try:
        orders.setup_fixtures(env)
        _, trip = save_plan(env, token, make_plan(token), 'order')
        item_type, selection, date, _ = orders.hotel_item(env)
        day = next(day['id'] for day in trip['days'] if day['date'] == str(date))
        status, item = call('POST', f'/api/trips/{trip["id"]}/days/{day}/items', token, {'type': item_type, 'selection': selection})
        env.check(status == 201, 'order: a hotel stay is added to the saved trip')
        order = orders.place_order(env, token, trip['id'], [item['id']], 'order')
        orders.awaiting_payment(env, token, order, 'order')
    finally:
        orders.teardown_fixtures(env)


SCENARIOS = {'plan': plan_scenario, 'save': save_scenario, 'chat': chat_scenario, 'order': order_scenario}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--only', default=','.join(SCENARIOS), help='comma list of scenarios')
    names = parser.parse_args().only.split(',')
    if unknown := set(names) - set(SCENARIOS):
        parser.error('unknown scenario: ' + ', '.join(sorted(unknown)))
    c.verify_running_clone('place-service')
    env = orders.Env()
    env.trips = []
    results = {}
    for name in names:
        try:
            SCENARIOS[name](env)
            results[name] = 'PASS'
        except AssertionError:
            results[name] = 'FAIL'
        except Exception as error:
            results[name] = 'ERROR'
            print(json.dumps({'scenario': name, 'result': 'ERROR', 'error': f'{type(error).__name__}: {error}'[:200]}, ensure_ascii=False), flush=True)
    for token, trip in env.trips:
        call('DELETE', f'/api/trips/{trip}', token)
    print(json.dumps({'summary': results, 'checksPassed': env.check.passed}), flush=True)
    sys.exit(0 if all(result == 'PASS' for result in results.values()) else 1)


if __name__ == '__main__':
    main()
