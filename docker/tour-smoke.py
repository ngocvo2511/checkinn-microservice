"""tour-service checks against the isolated test stack (checkinn-test) with synthetic fixtures only.

Covers publication gating, operator/admin authorization, the LegProvider contract over the real gRPC port
(quote, hold, idempotent replay, capacity conflict, confirm, release, cancel) and the cutoff job that cancels
a departure below its minimum group size and publishes the provider-cancellation event. The overlay runs the
cutoff job every 30 s. Run from the backend root after `./stack.ps1 -Test -Action Up -Scope App`:

    python -X utf8 docker/tour-smoke.py
"""
import importlib.util
from datetime import datetime, timedelta, timezone
from pathlib import Path
import uuid

_spec = importlib.util.spec_from_file_location('common', Path(__file__).with_name('travel-smoke-common.py'))
c = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(c)

VIETNAM = timezone(timedelta(hours=7))


def main():
    c.verify_running_clone('tour-service')
    key, network = c.secret()
    check = c.Checks()
    operator, customer, admin = (str(uuid.uuid4()) for _ in range(3))
    op = c.jwt(key, operator, 'TOUR_OPERATOR')
    order = c.jwt(key, 'order-service', 'ORDER_SERVICE', audience='tour-service')
    rpc = c.grpc_caller(network, 'tour-service', 'tour-service:9101')
    city, _ = c.city_pair()
    tour = None
    today = datetime.now(VIETNAM).date()
    try:
        status, _ = c.http('POST', '/api/tours/operator/tours', c.jwt(key, customer, 'TRANSPORT_OPERATOR'), {'title': 'x'})
        check(status == 403, 'a bus operator cannot manage tours')
        status, _ = c.http('PUT', '/api/tours/operator/profile', op, {'displayName': 'Synthetic smoke tours'})
        check(status == 200, 'operator saves the public display name')
        status, made = c.http('POST', '/api/tours/operator/tours', op, {
            'title': 'Synthetic smoke tour', 'destinationCityId': city, 'durationDays': 1,
            'includedItems': ['Xe đưa đón'], 'policyCode': 'TOUR_FLEX'})
        check(status == 201 and made['status'] == 'DRAFT', 'tour starts as a draft')
        tour = made['id']
        status, _ = c.http('GET', f'/api/tours/{tour}')
        check(status == 404, 'a draft tour is not public')

        c.http('POST', f'/api/tours/operator/tours/{tour}/submit', op)
        status, approved = c.http('POST', f'/api/tours/admin/tours/{tour}/approve', c.jwt(key, admin, 'ADMIN'))
        check(status == 200 and approved['status'] == 'APPROVED', 'admin approves the tour')

        start = today + timedelta(days=20)
        body = {'tourId': tour, 'startDate': str(start), 'cutoffDate': str(start - timedelta(days=5)),
                'price': 1000000, 'capacity': 4, 'minGroupSize': 3}
        status, _ = c.http('POST', '/api/tours/operator/departures', op, {**body, 'minGroupSize': 9})
        check(status == 400, 'minimum group size cannot exceed capacity')
        status, departure = c.http('POST', '/api/tours/operator/departures', op, body)
        check(status == 201 and departure['status'] == 'OPEN', 'departure opens with free slots')
        dep = departure['id']

        status, public = c.http('GET', f'/api/tours/{tour}')
        check(status == 200 and public['departures'][0]['availableSlots'] == 4, 'the approved tour lists its bookable departure')

        item = {'tour': {'departureId': dep, 'slots': 2}}
        outcome, quoted = rpc('Quote', {'item': item}, order)
        check(outcome == 'OK' and quoted['quote']['totalPrice'] == '2000000', 'quote prices two slots')
        outcome, _ = rpc('Quote', {'item': item}, c.jwt(key, customer, 'CUSTOMER'))
        check(outcome == 'PermissionDenied', 'user tokens cannot call leg operations')
        hold = {'commandId': str(uuid.uuid4()), 'orderLegId': str(uuid.uuid4()), 'ownerUserId': customer,
                'item': item, 'quote': quoted['quote']}
        outcome, held = rpc('Hold', hold, order)
        check(held['outcome'] == 'HOLD_OUTCOME_HELD', 'slots are held')
        outcome, replay = rpc('Hold', hold, order)
        check(replay == held, 'a retried hold replays the original result')

        outcome, quote3 = rpc('Quote', {'item': {'tour': {'departureId': dep, 'slots': 3}}}, order)
        outcome, over = rpc('Hold', {**hold, 'commandId': str(uuid.uuid4()), 'orderLegId': str(uuid.uuid4()),
                                     'item': {'tour': {'departureId': dep, 'slots': 3}}, 'quote': quote3['quote']}, order)
        check(over['outcome'] == 'HOLD_OUTCOME_CONFLICT', 'holds never exceed capacity')

        outcome, confirmed = rpc('Confirm', {'commandId': str(uuid.uuid4()), 'holdRef': held['holdRef']}, order)
        check(confirmed['outcome'] == 'CONFIRM_OUTCOME_CONFIRMED', 'the hold is confirmed')
        counters = c.sql('checkinn_tour', f"SELECT held || '/' || sold FROM tour_departures WHERE id = '{dep}'")
        check(counters == '0/2', 'confirming moves slots from held to sold')

        outcome, one = rpc('Quote', {'item': {'tour': {'departureId': dep, 'slots': 1}}}, order)
        outcome, extra = rpc('Hold', {**hold, 'commandId': str(uuid.uuid4()), 'orderLegId': str(uuid.uuid4()),
                                      'item': {'tour': {'departureId': dep, 'slots': 1}}, 'quote': one['quote']}, order)
        for _ in range(2):
            outcome, released = rpc('Release', {'commandId': str(uuid.uuid4()), 'holdRef': extra['holdRef']}, order)
            check(released['outcome'] == 'RELEASE_OUTCOME_RELEASED', 'release is idempotent')

        # Move the cutoff into the past so the next cutoff run decides this departure: 2 sold < minimum 3.
        c.sql('checkinn_tour', f"UPDATE tour_departures SET cutoff_date = current_date - 1 WHERE id = '{dep}'")
        check(c.wait_for(lambda: c.sql('checkinn_tour', f"SELECT status FROM tour_departures WHERE id = '{dep}'") == 'CANCELLED', 75),
              'the cutoff job cancels a departure below its minimum group size')
        reason = c.sql('checkinn_tour', f"SELECT payload->>'reasonCode' FROM event_outbox WHERE payload->>'providerRef' = '{held['holdRef']}'")
        check(reason == 'MIN_GROUP_NOT_MET', 'the booked leg gets a provider-cancellation event')
        outcome, cancel = rpc('Cancel', {'commandId': str(uuid.uuid4()), 'legRef': held['holdRef'], 'initiator': 'CANCEL_INITIATOR_GUEST'}, order)
        check(cancel['refundableAmount'] == '2000000', 'a provider-cancelled leg reports a full refund')
        status, public = c.http('GET', f'/api/tours/{tour}')
        check(status == 200 and all(d['id'] != dep for d in public['departures']), 'the cancelled departure is no longer bookable')
    finally:
        if tour:
            c.sql('checkinn_tour', f"""
                DELETE FROM event_outbox WHERE payload->>'providerRef' IN
                    (SELECT h.id::text FROM tour_holds h JOIN tour_departures d ON d.id = h.departure_id WHERE d.tour_id = '{tour}');
                DELETE FROM tour_holds WHERE departure_id IN (SELECT id FROM tour_departures WHERE tour_id = '{tour}');
                DELETE FROM tour_departures WHERE tour_id = '{tour}';
                DELETE FROM tours WHERE id = '{tour}'""")
        c.sql('checkinn_tour', f"DELETE FROM operator_profiles WHERE operator_id = '{operator}'")
    print(f'PASSED {check.passed} tour checks')


if __name__ == '__main__':
    main()
