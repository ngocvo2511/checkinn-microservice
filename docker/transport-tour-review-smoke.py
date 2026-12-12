"""Bus and tour review checks with loyalty rewards against the isolated test stack (checkinn-test), synthetic data only.

Legs are created through the real LegProvider gRPC port (hold, confirm) with an order-service token, so no payment is
needed. "Finished" is simulated by editing departure times on the test clone databases only.

Scenarios: bus leg before arrival (403), finished bus leg review (201, points granted, duplicate 409, public list without
identifiers, edit without extra points, operator cannot edit, delete revokes points, rewrite earns nothing), tour leg
before its end (403), finished tour leg review (201, points, admin delete revokes) and gateway routing of the tour review
paths (/api/tours/legs/{id}/review and /api/tours/reviews/{id} must reach the review handlers, not /api/tours/{tourId}).

Needs the App scope up with user-service (migration V4 applied, see docker/migrate-test-canonical.py), transport-service,
tour-service, regulations-service and hotel-service. Sets REVIEW_REWARD_POINTS to 20 for the run and restores it. Run
from the backend root:

    python -X utf8 docker/transport-tour-review-smoke.py
"""
import argparse
import importlib.util
import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
import uuid

_spec = importlib.util.spec_from_file_location('common', Path(__file__).with_name('travel-smoke-common.py'))
c = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(c)
_rr_spec = importlib.util.spec_from_file_location('rr', Path(__file__).with_name('review-reward-smoke.py'))
rr = importlib.util.module_from_spec(_rr_spec)
_rr_spec.loader.exec_module(rr)

VIETNAM = timezone(timedelta(hours=7))
REWARD = 20
TEXT = 'Synthetic review text for the smoke run'
FORBIDDEN = ('userId', 'authorUserId', 'orderLegId', 'orderId', 'departureId', 'holdId', 'seat', 'routeId', 'tourId')


def points(user):
    row = c.sql('checkinn_user', f"SELECT available_points FROM loyalty_points WHERE user_id = '{user}'")
    return int(row) if row else 0


def task(database, review, kind):
    return c.sql(database, f"SELECT status || '/' || coalesce(outcome, '') FROM review_reward_tasks "
                           f"WHERE review_id = '{review}' AND kind = '{kind}'")


def hold_leg(rpc, order, owner, item):
    outcome, quoted = rpc('Quote', {'item': item}, order)
    leg = str(uuid.uuid4())
    outcome, held = rpc('Hold', {'commandId': str(uuid.uuid4()), 'orderLegId': leg, 'ownerUserId': owner,
                                 'item': item, 'quote': quoted['quote']}, order)
    outcome, confirmed = rpc('Confirm', {'commandId': str(uuid.uuid4()), 'holdRef': held['holdRef']}, order)
    return leg, confirmed['outcome'] == 'CONFIRM_OUTCOME_CONFIRMED'


def bus_scenario(check, key, network, regulation_env, admin):
    prefix = '/api/transport'
    operator, customer, stranger = (str(uuid.uuid4()) for _ in range(3))
    op, user, other = (c.jwt(key, operator, 'TRANSPORT_OPERATOR'), c.jwt(key, customer, 'CUSTOMER'), c.jwt(key, stranger, 'CUSTOMER'))
    order = c.jwt(key, 'order-service', 'ORDER_SERVICE', audience='transport-service')
    rpc = c.grpc_caller(network, 'transport-service', 'transport-service:9100')
    origin, destination = c.city_pair()
    route = None
    try:
        c.http('PUT', f'{prefix}/operator/profile', op, {'displayName': 'Review smoke coaches'})
        _, vehicle = c.http('POST', f'{prefix}/operator/vehicles', op, {'plateLabel': 'RVW-' + operator[:6], 'layoutCode': 'SLEEPER_34_V1'})
        _, made = c.http('POST', f'{prefix}/operator/routes', op, {'originCityId': origin, 'destinationCityId': destination})
        route = made['id']
        c.http('POST', f'{prefix}/operator/routes/{route}/submit', op)
        status, _ = c.http('POST', f'{prefix}/admin/routes/{route}/approve', admin)
        check(status == 200, 'bus: route approved')
        start = datetime.now(VIETNAM).replace(microsecond=0) + timedelta(days=3)
        status, departure = c.http('POST', f'{prefix}/operator/departures', op, {
            'routeId': route, 'vehicleId': vehicle['id'], 'departureAt': start.isoformat(),
            'arrivalAt': (start + timedelta(hours=6)).isoformat(), 'seatPrice': 300000})
        check(status == 201, 'bus: departure scheduled')
        dep = departure['id']
        leg, ok = hold_leg(rpc, order, customer, {'bus': {'departureId': dep, 'seatCodes': ['A01']}})
        check(ok, 'bus: seat held and confirmed through LegProvider')
        body = {'rating': 9, 'title': 'Good coach', 'content': TEXT}

        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', user, body)
        check(status == 403, 'bus: a leg that has not arrived cannot be reviewed')
        status, lookup = c.http('GET', f'{prefix}/legs/{leg}/review', user)
        check(status == 200 and lookup['eligible'] is False and lookup['review'] is None, 'bus: lookup says not eligible yet')

        c.sql('checkinn_transport', "UPDATE departures SET departure_at = now() - interval '5 hours', "
                                    f"arrival_at = now() - interval '1 hour' WHERE id = '{dep}'")
        status, lookup = c.http('GET', f'{prefix}/legs/{leg}/review', user)
        check(status == 200 and lookup['eligible'] is True, 'bus: lookup says eligible once the bus has arrived')
        status, _ = c.http('GET', f'{prefix}/legs/{leg}/review', other)
        check(status == 403, 'bus: another user cannot look up the leg')
        status, _ = c.http('GET', f'{prefix}/legs/{uuid.uuid4()}/review', user)
        check(status == 404, 'bus: unknown leg is 404')
        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', other, body)
        check(status == 403, 'bus: another user cannot review the leg')
        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', user, {**body, 'rating': 11})
        check(status == 400, 'bus: rating above 10 is rejected')
        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', user, {**body, 'content': 'short'})
        check(status == 400, 'bus: content under 10 characters is rejected')

        before = points(customer)
        status, review = c.http('POST', f'{prefix}/legs/{leg}/review', user, body)
        check(status == 201 and review['routeId'] == route and review['orderLegId'] == leg, 'bus: finished leg is reviewed')
        rid = review['id']
        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', user, body)
        check(status == 409, 'bus: a second review of the leg is a duplicate')
        check(c.wait_for(lambda: points(customer) == before + REWARD, 60), 'bus: review earns the reward points')
        check(task('checkinn_transport', rid, 'GRANT').startswith('DONE'), 'bus: GRANT task is DONE')

        status, page = c.http('GET', f'{prefix}/routes/{route}/reviews')
        text = json.dumps(page)
        check(status == 200 and page['count'] == 1 and page['averageRating'] == 9.0
              and page['items'][0]['label'] == 'VERIFIED_TRAVELLER', 'bus: public list has count, average and label')
        check(not any(name in json.dumps(page['items']) for name in FORBIDDEN) and customer not in text and leg not in text,
              'bus: public reviews carry no user, order, leg or route identifiers')
        status, mine = c.http('GET', f'{prefix}/operator/routes/{route}/reviews', op)
        check(status == 200 and mine['count'] == 1, 'bus: the route operator sees the reviews')
        status, _ = c.http('GET', f'{prefix}/operator/routes/{route}/reviews', c.jwt(key, stranger, 'TRANSPORT_OPERATOR'))
        check(status == 403, 'bus: another operator cannot read them')

        status, edited = c.http('PUT', f'{prefix}/reviews/{rid}', user, {**body, 'rating': 7})
        check(status == 200 and edited['rating'] == 7, 'bus: the author edits the review')
        status, _ = c.http('PUT', f'{prefix}/reviews/{rid}', op, body)
        check(status == 403, 'bus: the operator cannot edit a review')
        status, _ = c.http('DELETE', f'{prefix}/reviews/{rid}', other)
        check(status == 403, 'bus: another user cannot delete it')
        check(points(customer) == before + REWARD and c.sql('checkinn_transport', f"SELECT count(*) FROM review_reward_tasks WHERE review_id = '{rid}'") == '1',
              'bus: editing grants nothing more')

        status, _ = c.http('DELETE', f'{prefix}/reviews/{rid}', user)
        check(status == 204, 'bus: the author deletes the review')
        check(c.wait_for(lambda: points(customer) == before, 60), 'bus: delete revokes the points')
        check(task('checkinn_transport', rid, 'REVOKE').startswith('DONE'), 'bus: REVOKE task is DONE')

        status, again = c.http('POST', f'{prefix}/legs/{leg}/review', user, body)
        check(status == 201, 'bus: the leg can be reviewed again after delete')
        check(c.wait_for(lambda: task('checkinn_transport', again['id'], 'GRANT').startswith('DONE'), 60), 'bus: the rewritten review is processed')
        check(points(customer) == before, 'bus: a rewritten review earns no points')
        status, _ = c.http('DELETE', f'{prefix}/reviews/{again["id"]}', admin)
        check(status == 204, 'bus: an admin can delete a review')
    finally:
        if route:
            c.sql('checkinn_transport', f"""
                DELETE FROM review_reward_tasks WHERE order_leg_id IN (SELECT order_leg_id FROM seat_holds WHERE departure_id IN (SELECT id FROM departures WHERE route_id = '{route}'));
                DELETE FROM route_reviews WHERE route_id = '{route}';
                DELETE FROM event_outbox WHERE payload->>'providerRef' IN (SELECT h.id::text FROM seat_holds h JOIN departures d ON d.id = h.departure_id WHERE d.route_id = '{route}');
                DELETE FROM seat_allocations WHERE departure_id IN (SELECT id FROM departures WHERE route_id = '{route}');
                DELETE FROM seat_holds WHERE departure_id IN (SELECT id FROM departures WHERE route_id = '{route}');
                DELETE FROM departures WHERE route_id = '{route}';
                DELETE FROM vehicles WHERE operator_id = '{operator}';
                DELETE FROM routes WHERE id = '{route}'""")
        c.sql('checkinn_transport', f"DELETE FROM operator_profiles WHERE operator_id = '{operator}'")


def tour_scenario(check, key, network, admin):
    prefix = '/api/tours'
    operator, customer, stranger = (str(uuid.uuid4()) for _ in range(3))
    op, user, other = (c.jwt(key, operator, 'TOUR_OPERATOR'), c.jwt(key, customer, 'CUSTOMER'), c.jwt(key, stranger, 'CUSTOMER'))
    order = c.jwt(key, 'order-service', 'ORDER_SERVICE', audience='tour-service')
    rpc = c.grpc_caller(network, 'tour-service', 'tour-service:9101')
    city, _ = c.city_pair()
    tour = None
    today = datetime.now(VIETNAM).date()
    try:
        c.http('PUT', f'{prefix}/operator/profile', op, {'displayName': 'Review smoke tours'})
        _, made = c.http('POST', f'{prefix}/operator/tours', op, {
            'title': 'Review smoke tour', 'destinationCityId': city, 'durationDays': 1,
            'includedItems': ['Xe đưa đón'], 'policyCode': 'TOUR_FLEX'})
        tour = made['id']
        c.http('POST', f'{prefix}/operator/tours/{tour}/submit', op)
        status, _ = c.http('POST', f'{prefix}/admin/tours/{tour}/approve', admin)
        check(status == 200, 'tour: approved')
        start = today + timedelta(days=20)
        status, departure = c.http('POST', f'{prefix}/operator/departures', op, {
            'tourId': tour, 'startDate': str(start), 'cutoffDate': str(start - timedelta(days=5)),
            'price': 1000000, 'capacity': 4, 'minGroupSize': 1})
        check(status == 201, 'tour: departure opened')
        dep = departure['id']
        leg, ok = hold_leg(rpc, order, customer, {'tour': {'departureId': dep, 'slots': 1}})
        check(ok, 'tour: slot held and confirmed through LegProvider')
        body = {'rating': 10, 'title': None, 'content': TEXT}

        status, lookup = c.http('GET', f'{prefix}/legs/{leg}/review', user)
        check(status == 200 and lookup['eligible'] is False and lookup['review'] is None,
              'routing: GET /api/tours/legs/{id}/review reaches the leg lookup')
        status, _ = c.http('GET', f'{prefix}/legs/{uuid.uuid4()}/review', user)
        check(status == 404, 'routing: unknown leg lookup is a review 404')
        status, _ = c.http('PUT', f'{prefix}/reviews/{uuid.uuid4()}', user, body)
        check(status == 404, 'routing: PUT /api/tours/reviews/{id} reaches the review handler')
        status, _ = c.http('DELETE', f'{prefix}/reviews/{uuid.uuid4()}', user)
        check(status == 404, 'routing: DELETE /api/tours/reviews/{id} reaches the review handler')
        status, public = c.http('GET', f'{prefix}/{tour}')
        check(status == 200 and public['id'] == tour, 'routing: GET /api/tours/{tourId} still serves the tour')

        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', user, body)
        check(status == 403, 'tour: a tour that has not ended cannot be reviewed')
        c.sql('checkinn_tour', f"UPDATE tour_departures SET start_date = current_date - 3, cutoff_date = current_date - 10 WHERE id = '{dep}'")
        status, lookup = c.http('GET', f'{prefix}/legs/{leg}/review', user)
        check(status == 200 and lookup['eligible'] is True, 'tour: lookup says eligible once the tour has ended')
        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', other, body)
        check(status == 403, 'tour: another user cannot review the leg')

        before = points(customer)
        status, review = c.http('POST', f'{prefix}/legs/{leg}/review', user, body)
        check(status == 201 and review['tourId'] == tour, 'tour: finished leg is reviewed')
        rid = review['id']
        status, _ = c.http('POST', f'{prefix}/legs/{leg}/review', user, body)
        check(status == 409, 'tour: a second review of the leg is a duplicate')
        check(c.wait_for(lambda: points(customer) == before + REWARD, 60), 'tour: review earns the reward points')
        status, page = c.http('GET', f'{prefix}/{tour}/reviews')
        check(status == 200 and page['count'] == 1 and page['averageRating'] == 10.0
              and not any(name in json.dumps(page['items']) for name in FORBIDDEN), 'tour: public list has no identifiers')
        status, mine = c.http('GET', f'{prefix}/operator/tours/{tour}/reviews', op)
        check(status == 200 and mine['count'] == 1, 'tour: the tour operator sees the reviews')
        status, _ = c.http('PUT', f'{prefix}/reviews/{rid}', op, body)
        check(status == 403, 'tour: the operator cannot edit a review')
        status, _ = c.http('DELETE', f'{prefix}/reviews/{rid}', admin)
        check(status == 204, 'tour: an admin deletes the review')
        check(c.wait_for(lambda: points(customer) == before, 60), 'tour: delete revokes the points')
    finally:
        if tour:
            c.sql('checkinn_tour', f"""
                DELETE FROM review_reward_tasks WHERE order_leg_id IN (SELECT order_leg_id FROM tour_holds WHERE departure_id IN (SELECT id FROM tour_departures WHERE tour_id = '{tour}'));
                DELETE FROM tour_reviews WHERE tour_id = '{tour}';
                DELETE FROM event_outbox WHERE payload->>'providerRef' IN (SELECT h.id::text FROM tour_holds h JOIN tour_departures d ON d.id = h.departure_id WHERE d.tour_id = '{tour}');
                DELETE FROM tour_holds WHERE departure_id IN (SELECT id FROM tour_departures WHERE tour_id = '{tour}');
                DELETE FROM tour_departures WHERE tour_id = '{tour}';
                DELETE FROM tours WHERE id = '{tour}'""")
        c.sql('checkinn_tour', f"DELETE FROM operator_profiles WHERE operator_id = '{operator}'")


def main():
    for service in ['transport-service', 'tour-service', 'user-service']:
        c.verify_running_clone(service)
    key, network = c.secret()
    check = c.Checks()
    admin = c.jwt(key, str(uuid.uuid4()), 'ADMIN')
    env = rr.Env(argparse.Namespace())
    previous = env.regulation()
    try:
        env.set_regulation(REWARD, previous)
        check(env.wait(lambda: env.reward_value() == REWARD, 20), 'setup: reward regulation read back')
        bus_scenario(check, key, network, env, admin)
        tour_scenario(check, key, network, admin)
    finally:
        env.set_regulation(previous['value'] if previous else 0, previous)
    print(f'PASSED {check.passed} transport/tour review checks')


if __name__ == '__main__':
    main()
