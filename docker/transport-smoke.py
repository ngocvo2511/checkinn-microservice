"""transport-service checks against the isolated test stack (checkinn-test) with synthetic fixtures only.

Covers publication gating, operator/admin authorization, the seat map, and the LegProvider contract over the
real gRPC port: quote, hold, idempotent replay, seat conflict, confirm, release, lazy expiry, caller
authorization and operator cancellation with its outbox event. Run from the backend root after
`./stack.ps1 -Test -Action Up -Scope App`:

    python -X utf8 docker/transport-smoke.py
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
    c.verify_running_clone('transport-service')
    key, network = c.secret()
    check = c.Checks()
    operator, stranger, customer, admin = (str(uuid.uuid4()) for _ in range(4))
    op = c.jwt(key, operator, 'TRANSPORT_OPERATOR')
    order = c.jwt(key, 'order-service', 'ORDER_SERVICE', audience='transport-service')
    rpc = c.grpc_caller(network, 'transport-service', 'transport-service:9100')
    origin, destination = c.city_pair()
    route = departure = None
    try:
        status, _ = c.http('POST', '/api/transport/operator/routes', c.jwt(key, customer, 'CUSTOMER'),
                           {'operatorId': operator, 'originCityId': origin, 'destinationCityId': destination})
        check(status == 403, 'customer cannot create a route even with an operator id in the body')

        status, _ = c.http('PUT', '/api/transport/operator/profile', op, {'displayName': 'Synthetic smoke coaches'})
        check(status == 200, 'operator saves the public display name')
        status, vehicle = c.http('POST', '/api/transport/operator/vehicles', op, {'plateLabel': 'SMOKE-' + operator[:6], 'layoutCode': 'SLEEPER_34_V1'})
        check(status == 201 and vehicle['capacity'] == 34, 'vehicle with a fixed layout is created')
        status, created = c.http('POST', '/api/transport/operator/routes', op, {'originCityId': origin, 'destinationCityId': destination})
        check(status == 201 and created['status'] == 'DRAFT' and created['operatorId'] == operator, 'route starts as an owned draft')
        route = created['id']

        status, _ = c.http('PUT', f'/api/transport/operator/routes/{route}', c.jwt(key, stranger, 'TRANSPORT_OPERATOR'),
                           {'originCityId': origin, 'destinationCityId': destination})
        check(status == 403, 'another operator cannot edit the route')
        start = datetime.now(VIETNAM).replace(microsecond=0) + timedelta(days=2)
        body = {'routeId': route, 'vehicleId': vehicle['id'], 'departureAt': start.isoformat(),
                'arrivalAt': (start + timedelta(hours=6)).isoformat(), 'seatPrice': 300000}
        status, _ = c.http('POST', '/api/transport/operator/departures', op, body)
        check(status == 409, 'departures need an approved route')

        status, _ = c.http('POST', f'/api/transport/operator/routes/{route}/submit', op)
        check(status == 200, 'operator submits the route')
        status, _ = c.http('POST', f'/api/transport/admin/routes/{route}/approve', op)
        check(status == 403, 'operators cannot approve')
        status, approved = c.http('POST', f'/api/transport/admin/routes/{route}/approve', c.jwt(key, admin, 'ADMIN'))
        check(status == 200 and approved['status'] == 'APPROVED', 'admin approves the route')

        status, made = c.http('POST', '/api/transport/operator/departures', op, body)
        check(status == 201 and made['seatCapacity'] == 34, 'departure is scheduled on the approved route')
        departure = made['id']
        status, _ = c.http('POST', '/api/transport/operator/departures', op, body)
        check(status == 409, 'a vehicle cannot run two overlapping departures')

        status, found = c.http('GET', f'/api/transport/departures/search?originCityId={origin}&destinationCityId={destination}&date={start.date()}&size=50')
        check(status == 200 and any(d['id'] == departure for d in found['items']), 'anonymous search lists the public departure')

        def leg(seats):
            bus = {'bus': {'departureId': departure, 'seatCodes': seats}}
            _, priced = rpc('Quote', {'item': bus}, order)
            return {'commandId': str(uuid.uuid4()), 'orderLegId': str(uuid.uuid4()), 'ownerUserId': customer,
                    'item': bus, 'quote': priced['quote']}

        item = {'bus': {'departureId': departure, 'seatCodes': ['A01', 'A02']}}
        outcome, quoted = rpc('Quote', {'item': item}, order)
        check(outcome == 'OK' and quoted['quote']['totalPrice'] == '600000', 'quote prices two seats')
        outcome, _ = rpc('Quote', {'item': item}, c.jwt(key, customer, 'CUSTOMER'))
        check(outcome == 'PermissionDenied', 'user tokens cannot call leg operations')
        outcome, _ = rpc('Quote', {'item': item}, c.jwt(key, 'order-service', 'ORDER_SERVICE', audience='tour-service'))
        check(outcome == 'PermissionDenied', 'a token minted for another provider is rejected')

        hold = {'commandId': str(uuid.uuid4()), 'orderLegId': str(uuid.uuid4()), 'ownerUserId': customer,
                'item': item, 'quote': quoted['quote']}
        outcome, held = rpc('Hold', hold, order)
        check(outcome == 'OK' and held['outcome'] == 'HOLD_OUTCOME_HELD', 'seats are held')
        outcome, replay = rpc('Hold', hold, order)
        check(replay == held, 'a retried hold replays the original result')
        outcome, reused = rpc('Hold', {**hold, 'item': {'bus': {'departureId': departure, 'seatCodes': ['A09']}}}, order)
        check(outcome == 'AlreadyExists', 'a reused command id with different input is an idempotency conflict')

        status, seats = c.http('GET', f'/api/transport/departures/{departure}/seats')
        states = {s['code']: s['status'] for s in seats['seats']}
        check(states['A01'] == 'UNAVAILABLE' and states['A03'] == 'AVAILABLE', 'public seat map hides who holds a seat')

        outcome, taken = rpc('Hold', leg(['A02', 'A03']), order)
        check(taken['outcome'] == 'HOLD_OUTCOME_CONFLICT', 'a held seat cannot be held again and nothing is partially held')

        outcome, confirmed = rpc('Confirm', {'commandId': str(uuid.uuid4()), 'holdRef': held['holdRef']}, order)
        check(confirmed['outcome'] == 'CONFIRM_OUTCOME_CONFIRMED', 'the hold is confirmed')
        outcome, unreleased = rpc('Release', {'commandId': str(uuid.uuid4()), 'holdRef': held['holdRef']}, order)
        check(unreleased['outcome'] == 'RELEASE_OUTCOME_ALREADY_CONFIRMED' and unreleased['legRef'] == confirmed['legRef'],
              'releasing a confirmed leg frees nothing and points to the leg to cancel')

        outcome, short = rpc('Hold', leg(['A05']), order)
        check(short['outcome'] == 'HOLD_OUTCOME_HELD', 'a single seat is held with its own quote')
        c.sql('checkinn_transport', f"UPDATE seat_allocations SET expires_at = now() - interval '1 minute' WHERE hold_id = '{short['holdRef']}';"
                                    f"UPDATE seat_holds SET expires_at = now() - interval '1 minute' WHERE id = '{short['holdRef']}'")
        outcome, retaken = rpc('Hold', leg(['A05']), order)
        check(retaken['outcome'] == 'HOLD_OUTCOME_HELD', 'an expired hold no longer blocks its seat')
        outcome, late = rpc('Confirm', {'commandId': str(uuid.uuid4()), 'holdRef': short['holdRef']}, order)
        check(late['outcome'] == 'CONFIRM_OUTCOME_HOLD_EXPIRED', 'an expired hold whose seat was taken cannot be confirmed')
        for _ in range(2):
            outcome, released = rpc('Release', {'commandId': str(uuid.uuid4()), 'holdRef': retaken['holdRef']}, order)
            check(released['outcome'] == 'RELEASE_OUTCOME_RELEASED', 'release is idempotent')

        status, _ = c.http('POST', f'/api/transport/operator/departures/{departure}/cancel', op, {'reason': 'Synthetic smoke cancellation'})
        check(status == 200, 'operator cancels the departure')
        status, _ = c.http('GET', f'/api/transport/departures/{departure}')
        check(status == 404, 'a cancelled departure is no longer public')
        events = c.sql('checkinn_transport', f"SELECT count(*) FROM event_outbox WHERE payload->>'providerRef' = '{held['holdRef']}'")
        check(events == '1', 'one provider-cancellation event is recorded for the confirmed leg')
        check(c.wait_for(lambda: c.sql('checkinn_transport', f"SELECT state FROM event_outbox WHERE payload->>'providerRef' = '{held['holdRef']}'") == 'DELIVERED', 30),
              'the outbox relay delivers the event with a broker confirm')
        outcome, cancel = rpc('Cancel', {'commandId': str(uuid.uuid4()), 'legRef': held['holdRef'], 'initiator': 'CANCEL_INITIATOR_GUEST'}, order)
        check(cancel['outcome'] == 'CANCEL_OUTCOME_CANCELLED' and cancel['refundableAmount'] == '600000',
              'a provider-cancelled leg reports a full refund')
    finally:
        if departure:
            c.sql('checkinn_transport', f"""
                DELETE FROM event_outbox WHERE payload->>'providerRef' IN (SELECT id::text FROM seat_holds WHERE departure_id = '{departure}');
                DELETE FROM seat_allocations WHERE departure_id = '{departure}';
                DELETE FROM seat_holds WHERE departure_id = '{departure}';
                DELETE FROM departures WHERE id = '{departure}'""")
        if route:
            c.sql('checkinn_transport', f"DELETE FROM departures WHERE route_id = '{route}'; DELETE FROM routes WHERE id = '{route}'")
        c.sql('checkinn_transport', f"DELETE FROM vehicles WHERE operator_id = '{operator}'; DELETE FROM operator_profiles WHERE operator_id = '{operator}'")
    print(f'PASSED {check.passed} transport checks')


if __name__ == '__main__':
    main()
