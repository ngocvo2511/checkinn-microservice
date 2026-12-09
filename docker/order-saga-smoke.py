"""order-service saga checks with fault injection against the isolated test stack (checkinn-test), synthetic data only.

Scenarios (each builds its own trip, fixtures and users; none prints tokens, emails or identifiers):

  seat-taken      another guest holds the seat first: HOLD_FAILED/CONFLICT, NEEDS_REPLACEMENT, required leg cannot be
                  dropped, replacement leaves the other holds untouched
  hold-expired    a required bus hold expires on the provider before the payment callback: CONFIRM_FAILED, compensation,
                  full refund, REFUNDED once an admin completes the manual refunds
  confirm-timeout hotel-service is stopped after payment: Confirm is retried and the order reaches CONFIRMED once it is
                  back, with one hotel booking
  tour-cancelled  the tour operator cancels a confirmed departure: PROVIDER cancel, PROVIDER_CANCELLED refund, other legs stay
  duplicate-ipn   the same signed IPN twice: RspCode 02, one payment, one PAID transition
  duplicate-event the same LegCancelledByProvider message id published again: no second refund (runs after tour-cancelled)

Needs the App scope up with order-service, transport-service, tour-service, booking-service and hotel-service, and
VNPAY_TMN_CODE / VNPAY_HASH_SECRET set in the Test overlay; callbacks are signed with that secret and nothing goes to VNPay.
Run from the backend root after `./stack.ps1 -Test -Action Up -Scope App`:

    python -X utf8 docker/order-saga-smoke.py [--only seat-taken,duplicate-ipn]

The confirm-timeout scenario stops and restarts hotel-service on the test project only.
"""
import argparse
import base64
import hashlib
import hmac
import importlib.util
import json
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

_spec = importlib.util.spec_from_file_location('common', Path(__file__).with_name('travel-smoke-common.py'))
c = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(c)

VIETNAM = timezone(timedelta(hours=7))
SCENARIOS = ['seat-taken', 'hold-expired', 'confirm-timeout', 'tour-cancelled', 'duplicate-ipn', 'duplicate-event']
FINAL = {'EXPIRED', 'FAILED', 'CANCELLED', 'REFUNDED'}
CONTACT = {'fullName': 'Order smoke guest', 'email': 'order-smoke@example.invalid', 'phone': '0900000000'}
RABBIT = 'http://localhost:15672'


# Selected by the operator display names this script creates, so rows left by an interrupted earlier run are removed too.
TRANSPORT_SWEEP = """
    DELETE FROM event_outbox WHERE payload->>'providerRef' IN
        (SELECT h.id::text FROM seat_holds h JOIN departures d ON d.id = h.departure_id JOIN routes r ON r.id = d.route_id
         WHERE r.operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke coaches'));
    DELETE FROM seat_allocations WHERE departure_id IN
        (SELECT d.id FROM departures d JOIN routes r ON r.id = d.route_id
         WHERE r.operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke coaches'));
    DELETE FROM seat_holds WHERE departure_id IN
        (SELECT d.id FROM departures d JOIN routes r ON r.id = d.route_id
         WHERE r.operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke coaches'));
    DELETE FROM departures WHERE route_id IN
        (SELECT id FROM routes WHERE operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke coaches'));
    DELETE FROM vehicles WHERE operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke coaches');
    DELETE FROM routes WHERE operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke coaches');
    DELETE FROM operator_profiles WHERE display_name = 'Order smoke coaches'"""
TOUR_SWEEP = """
    DELETE FROM event_outbox WHERE payload->>'providerRef' IN
        (SELECT h.id::text FROM tour_holds h JOIN tour_departures d ON d.id = h.departure_id JOIN tours t ON t.id = d.tour_id
         WHERE t.operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke tours'));
    DELETE FROM tour_holds WHERE departure_id IN
        (SELECT d.id FROM tour_departures d JOIN tours t ON t.id = d.tour_id
         WHERE t.operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke tours'));
    DELETE FROM tour_departures WHERE tour_id IN
        (SELECT id FROM tours WHERE operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke tours'));
    DELETE FROM tours WHERE operator_id IN (SELECT operator_id FROM operator_profiles WHERE display_name = 'Order smoke tours');
    DELETE FROM operator_profiles WHERE display_name = 'Order smoke tours'"""



class Skip(Exception):
    pass


class Env:
    def __init__(self):
        for service in ['order-service', 'transport-service', 'tour-service', 'booking-service', 'hotel-service']:
            c.verify_running_clone(service)
        config = json.loads(c.run(c.COMPOSE + ['config', '--format', 'json']))
        if config.get('name') != 'checkinn-test':
            raise RuntimeError('Refusing to run outside the checkinn-test project')
        order_env = config['services']['order-service']['environment']
        self.key = config['services']['auth-service']['environment']['SECRET_KEY']
        if not self.key or len(self.key) < 32:
            raise RuntimeError('Test overlay SECRET_KEY is missing')
        self.tmn = order_env.get('ORDER_VNPAY_TMN_CODE') or order_env.get('VNPAY_TMN_CODE') or ''
        self.vnpay_secret = order_env.get('ORDER_VNPAY_HASH_SECRET') or order_env.get('VNPAY_HASH_SECRET') or ''
        self.check = c.Checks()
        self.admin = c.jwt(self.key, str(uuid.uuid4()), 'ADMIN')
        self.tour_operator_id = str(uuid.uuid4())
        self.bus_operator_id = str(uuid.uuid4())
        self.tour_operator = c.jwt(self.key, self.tour_operator_id, 'TOUR_OPERATOR')
        self.bus_operator = c.jwt(self.key, self.bus_operator_id, 'TRANSPORT_OPERATOR')
        self.today = datetime.now(VIETNAM).date()
        self.trip_start = self.today + timedelta(days=2)
        self.trip_end = self.today + timedelta(days=25)
        self.bus_departures = []
        self.tour_departures = []
        self.route = self.tour = self.room = self.hotel = None
        self.vehicle = None
        self.live_orders = []

    def user(self):
        user_id = str(uuid.uuid4())
        return c.jwt(self.key, user_id, 'CUSTOMER'), user_id

    def require_payments(self):
        if not self.tmn or not self.vnpay_secret:
            raise Skip('NEEDS_ENVIRONMENT: VNPAY_TMN_CODE / VNPAY_HASH_SECRET are not set in the Test overlay')


def call(method, path, token=None, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(c.GATEWAY + path, data=data, method=method)
    if token:
        request.add_header('Authorization', 'Bearer ' + token)
    if data is not None:
        request.add_header('Content-Type', 'application/json')
    for name, value in (headers or {}).items():
        request.add_header(name, value)
    try:
        with urllib.request.urlopen(request, timeout=40) as response:
            text = response.read().decode('utf-8')
            c.LAST_STATUS[0] = response.status
            return response.status, json.loads(text) if text else None
    except urllib.error.HTTPError as error:
        text = error.read().decode('utf-8', errors='replace')
        error.close()
        c.LAST_STATUS[0] = error.code
        try:
            return error.code, json.loads(text) if text else None
        except ValueError:
            return error.code, None


def error_code(body):
    return (body or {}).get('error')


def setup_fixtures(env):
    """Bus departures on six days, tour departures on six days and one single-room hotel room type."""
    check = env.check
    c.sql('checkinn_transport', TRANSPORT_SWEEP)
    c.sql('checkinn_tour', TOUR_SWEEP)
    origin, destination = c.city_pair()
    status, _ = c.http('PUT', '/api/transport/operator/profile', env.bus_operator, {'displayName': 'Order smoke coaches'})
    check(status == 200, 'fixture: bus operator profile saved')
    status, env.vehicle = c.http('POST', '/api/transport/operator/vehicles', env.bus_operator,
                                 {'plateLabel': 'OSMK-' + env.bus_operator_id[:6], 'layoutCode': 'SLEEPER_34_V1'})
    check(status == 201, 'fixture: vehicle created')
    status, route = c.http('POST', '/api/transport/operator/routes', env.bus_operator,
                           {'originCityId': origin, 'destinationCityId': destination})
    check(status == 201, 'fixture: route created')
    env.route = route['id']
    c.http('POST', f'/api/transport/operator/routes/{env.route}/submit', env.bus_operator)
    status, _ = c.http('POST', f'/api/transport/admin/routes/{env.route}/approve', env.admin)
    check(status == 200, 'fixture: route approved')
    for day in range(6):
        start = datetime.combine(env.trip_start + timedelta(days=day), datetime.min.time().replace(hour=8), VIETNAM)
        status, made = c.http('POST', '/api/transport/operator/departures', env.bus_operator, {
            'routeId': env.route, 'vehicleId': env.vehicle['id'], 'departureAt': start.isoformat(),
            'arrivalAt': (start + timedelta(hours=6)).isoformat(), 'seatPrice': 300000})
        check(status == 201, 'fixture: bus departure scheduled')
        env.bus_departures.append((made['id'], start.date()))

    status, _ = c.http('PUT', '/api/tours/operator/profile', env.tour_operator, {'displayName': 'Order smoke tours'})
    check(status == 200, 'fixture: tour operator profile saved')
    status, tour = c.http('POST', '/api/tours/operator/tours', env.tour_operator, {
        'title': 'Order smoke tour', 'destinationCityId': destination, 'durationDays': 1,
        'includedItems': ['Xe đưa đón'], 'policyCode': 'TOUR_FLEX'})
    check(status == 201, 'fixture: tour created')
    env.tour = tour['id']
    c.http('POST', f'/api/tours/operator/tours/{env.tour}/submit', env.tour_operator)
    status, _ = c.http('POST', f'/api/tours/admin/tours/{env.tour}/approve', env.admin)
    check(status == 200, 'fixture: tour approved')
    for day in range(6):
        start = env.today + timedelta(days=10 + day)
        status, made = c.http('POST', '/api/tours/operator/departures', env.tour_operator, {
            'tourId': env.tour, 'startDate': str(start), 'cutoffDate': str(start - timedelta(days=5)),
            'price': 1000000, 'capacity': 10, 'minGroupSize': 1})
        check(status == 201, 'fixture: tour departure opened')
        env.tour_departures.append((made['id'], start))

    env.room = str(uuid.uuid4())
    created = c.sql('checkinn_hotel', "WITH fixture AS (INSERT INTO room_types SELECT (jsonb_populate_record(NULL::room_types, "
                    "to_jsonb(r) || jsonb_build_object('id','" + env.room + "','name','order-saga-smoke-" + env.room +
                    "','base_price',1000000,'total_rooms',1,'is_active',true,'capacity',jsonb_build_object('adults',2,'children',0)))).* "
                    "FROM room_types r JOIN hotels hotel ON hotel.id=r.hotel_id "
                    "WHERE hotel.is_active=true AND hotel.approved_status='APPROVED' LIMIT 1 RETURNING hotel_id) SELECT hotel_id FROM fixture")
    if not created:
        raise RuntimeError('NEEDS_ENVIRONMENT: no active approved hotel to clone a room type from')
    env.hotel = str(uuid.UUID(created.splitlines()[0]))
    reviewer = str(uuid.uuid4())
    c.sql('checkinn_hotel', "WITH r AS (INSERT INTO room_inventory_review_requests(id,room_id,hotel_id,previous_quantity,proposed_quantity,"
          "source,requested_by,requested_at,status,reviewed_by,reviewed_at,review_reason) VALUES (gen_random_uuid(),'" + env.room + "','"
          + env.hotel + "',NULL,1,'smoke fixture','" + reviewer + "',now()-interval '1 minute','APPROVED','" + reviewer
          + "',now(),'smoke fixture') RETURNING id) INSERT INTO room_inventory_review_states(room_id,revision,latest_request_id,approved_request_id) "
          "SELECT '" + env.room + "',2,id,id FROM r")


def teardown_fixtures(env):
    for order_token, order_id in env.live_orders:
        try:
            order = get_order(order_token, order_id)
            if order and order['state'] in ('HOLDING', 'NEEDS_REPLACEMENT', 'AWAITING_PAYMENT'):
                call('POST', f'/api/orders/{order_id}/cancel', order_token, {})
        except Exception:
            pass
    if env.live_orders:
        c.wait_for(lambda: all((get_order(t, i) or {}).get('state') not in ('HOLDING', 'NEEDS_REPLACEMENT', 'AWAITING_PAYMENT')
                               and not any(leg['pendingAction'] for leg in (get_order(t, i) or {}).get('legs', []))
                               for t, i in env.live_orders), 60)
    statements = [('checkinn_transport', TRANSPORT_SWEEP), ('checkinn_tour', TOUR_SWEEP)]
    if env.room:
        statements.append(('checkinn_hotel', f"DELETE FROM room_holds WHERE room_type_id = '{env.room}'; "
                           f"DELETE FROM room_inventory_review_states WHERE room_id = '{env.room}'; "
                           f"DELETE FROM room_inventory_review_requests WHERE room_id = '{env.room}'; "
                           f"DELETE FROM room_availability WHERE room_type_id = '{env.room}'; "
                           f"DELETE FROM room_types WHERE id = '{env.room}'"))
    for database, statement in statements:
        try:
            c.sql(database, statement)
        except RuntimeError:
            print(json.dumps({'case': f'cleanup of {database} fixtures', 'result': 'INCOMPLETE'}), flush=True)


def get_order(token, order_id):
    status, body = call('GET', f'/api/orders/{order_id}', token)
    return body if status == 200 else None


def wait_order(token, order_id, predicate, seconds=90):
    found = [None]

    def probe():
        found[0] = get_order(token, order_id)
        return found[0] is not None and predicate(found[0])

    return found[0] if c.wait_for(probe, seconds, 1) else None


def leg_of(order, leg_type, replaced=False):
    legs = [leg for leg in order['legs'] if leg['type'] == leg_type]
    return legs[-1] if replaced else legs[0]


def checkout(env, token, items, label):
    """items: (item type, selection, service date, required flag or None). Returns (tripId, itemIds)."""
    status, trip = call('POST', '/api/trips', token, {
        'title': f'Order smoke {label}', 'destination': 'Smoke', 'startDate': str(env.trip_start), 'endDate': str(env.trip_end)})
    env.check(status == 201, f'{label}: trip created')
    days = {day['date']: day['id'] for day in trip['days']}
    item_ids = []
    for item_type, selection, date, required in items:
        body = {'type': item_type, 'selection': selection}
        if required is not None:
            body['required'] = required
        status, item = call('POST', f'/api/trips/{trip["id"]}/days/{days[str(date)]}/items', token, body)
        env.check(status == 201, f'{label}: {item_type} added to the trip')
        item_ids.append(item['id'])
    return trip['id'], item_ids


def place_order(env, token, trip, item_ids, label):
    status, order = call('POST', '/api/orders', token, {'tripId': trip, 'itemIds': item_ids, 'contact': CONTACT},
                         {'Idempotency-Key': 'smoke-' + uuid.uuid4().hex})
    env.check(status == 201 and order['state'] == 'HOLDING', f'{label}: checkout starts in HOLDING')
    env.live_orders.append((token, order['id']))
    return order['id']


def bus_item(env, index, seats):
    departure, date = env.bus_departures[index]
    return ('BUS_DEPARTURE', {'departureId': departure, 'seatCodes': seats}, date, None)


def tour_item(env, index, required=None):
    departure, date = env.tour_departures[index]
    return ('TOUR_DEPARTURE', {'departureId': departure, 'slots': 2}, date, required)


def hotel_item(env):
    check_in = env.today + timedelta(days=12)
    return ('HOTEL_STAY', {'hotelId': env.hotel, 'roomTypeId': env.room, 'checkInDate': str(check_in),
                           'checkOutDate': str(check_in + timedelta(days=1)), 'quantity': 1, 'adults': 2, 'children': 0},
            check_in, None)


def awaiting_payment(env, token, order_id, label):
    order = wait_order(token, order_id, lambda o: o['state'] == 'AWAITING_PAYMENT', 90)
    env.check(order is not None, f'{label}: every hold succeeds and the order awaits payment')
    return order


def signed_ipn_query(env, payment_url, amount, response_code='00'):
    query = urllib.parse.parse_qs(urllib.parse.urlparse(payment_url).query)
    params = {'vnp_Amount': str(amount * 100), 'vnp_BankCode': 'NCB', 'vnp_ResponseCode': response_code,
              'vnp_TmnCode': env.tmn, 'vnp_TransactionNo': str(uuid.uuid4().int % 10 ** 12 + 10 ** 12),
              'vnp_TransactionStatus': response_code, 'vnp_TxnRef': query['vnp_TxnRef'][0],
              'vnp_PayDate': datetime.now(VIETNAM).strftime('%Y%m%d%H%M%S')}
    text = '&'.join(f'{name}={urllib.parse.quote_plus(value)}' for name, value in sorted(params.items()))
    signature = hmac.new(env.vnpay_secret.encode(), text.encode(), hashlib.sha512).hexdigest()
    return text + '&vnp_SecureHash=' + signature


def start_payment(env, token, order_id, label):
    status, payment = call('POST', f'/api/orders/{order_id}/payments/vnpay', token)
    env.check(status == 201 and 'paymentUrl' in payment, f'{label}: payment attempt created')
    return payment


def pay(env, token, order_id, label):
    payment = start_payment(env, token, order_id, label)
    query = signed_ipn_query(env, payment['paymentUrl'], payment['amount'])
    status, answer = call('GET', '/api/orders/payments/vnpay/ipn?' + query)
    env.check(status == 200 and answer['RspCode'] == '00', f'{label}: signed success IPN is accepted')
    return payment, query


def allocation_sum(order):
    return sum(leg['allocation']['netAmount'] for leg in order['legs'] if leg['allocation'])


def complete_manual_refunds(env, order_id, label, token=None):
    """Plays the admin: marks every pending manual refund of the order as paid out."""
    decided = []

    def drain():
        status, page = call('GET', '/api/admin/orders/refunds?state=PENDING&size=50', env.admin)
        for item in (page or {}).get('items', []):
            if item['orderId'] == order_id and item['requestId'] not in decided:
                status, _ = call('POST', f'/api/admin/orders/refunds/{item["requestId"]}/succeed', env.admin,
                                 {'externalRef': 'smoke-' + uuid.uuid4().hex[:12]})
                env.check(status == 200, f'{label}: admin completes a manual refund')
                decided.append(item['requestId'])
        return bool(decided)

    env.check(c.wait_for(drain, 90, 2), f'{label}: manual refund requests are queued for the admin')
    if token is None:
        c.wait_for(drain, 10, 2)
        return None

    # compensation refunds are queued after the first one succeeds, so keep draining until the order settles
    def settled(order):
        drain()
        return order['state'] == 'REFUNDED'

    return wait_order(token, order_id, settled, 180)


def seat_taken(env):
    check, label = env.check, 'seat-taken'
    rival, _ = env.user()
    guest, _ = env.user()
    trip, items = checkout(env, rival, [bus_item(env, 0, ['A01'])], label + ' rival')
    rival_order = place_order(env, rival, trip, items, label + ' rival')
    awaiting_payment(env, rival, rival_order, label + ' rival')

    trip, items = checkout(env, guest, [bus_item(env, 0, ['A01']), tour_item(env, 0, False)], label)
    order_id = place_order(env, guest, trip, items, label)
    order = wait_order(guest, order_id, lambda o: o['state'] == 'NEEDS_REPLACEMENT', 90)
    check(order is not None, f'{label}: the order waits for a replacement')
    bus, tour = leg_of(order, 'BUS'), leg_of(order, 'TOUR')
    check(bus['state'] == 'HOLD_FAILED' and bus['failureCode'] == 'CONFLICT', f'{label}: the taken seat fails with CONFLICT')
    check(tour['state'] == 'HELD' and tour['holdExpiresAt'], f'{label}: the tour hold is kept')
    held_until = tour['holdExpiresAt']

    status, body = call('POST', f'/api/orders/{order_id}/legs/{bus["id"]}/drop', guest)
    check(status == 409 and error_code(body) == 'LEG_REQUIRED', f'{label}: a required leg cannot be dropped')
    status, order = call('POST', f'/api/orders/{order_id}/legs/{bus["id"]}/replace', guest,
                         {'selection': {'departureId': env.bus_departures[0][0], 'seatCodes': ['A02']}})
    check(status == 200 and order['replacementsUsed'] == 1, f'{label}: replacing the seat is accepted')
    order = wait_order(guest, order_id, lambda o: o['state'] == 'AWAITING_PAYMENT', 90)
    check(order is not None, f'{label}: the order awaits payment after the replacement')
    failed, fresh = leg_of(order, 'BUS'), leg_of(order, 'BUS', replaced=True)
    check(failed['state'] == 'HOLD_FAILED' and failed['replacedByLegId'] == fresh['id'] and fresh['replacesLegId'] == failed['id']
          and fresh['state'] == 'HELD', f'{label}: the failed leg is kept and linked to its replacement')
    check(leg_of(order, 'TOUR')['holdExpiresAt'] == held_until and leg_of(order, 'TOUR')['state'] == 'HELD',
          f'{label}: replacing does not extend or touch the other hold')
    check(allocation_sum(order) == order['netAmount'] and failed['allocation'] is None,
          f'{label}: allocations cover the order without the failed leg')


def hold_expired(env):
    env.require_payments()
    check, label = env.check, 'hold-expired'
    guest, _ = env.user()
    trip, items = checkout(env, guest, [bus_item(env, 1, ['A01']), tour_item(env, 1, False)], label)
    order_id = place_order(env, guest, trip, items, label)
    order = awaiting_payment(env, guest, order_id, label)
    net = order['netAmount']
    c.sql('checkinn_transport', "UPDATE seat_holds SET expires_at = now() - interval '1 minute' WHERE status = 'HELD' AND departure_id = '"
          + env.bus_departures[1][0] + "'; UPDATE seat_allocations SET expires_at = now() - interval '1 minute' "
          "WHERE state = 'HELD' AND departure_id = '" + env.bus_departures[1][0] + "'")
    # transport re-takes a still-free seat on confirm; HOLD_EXPIRED is only answered once another buyer owns it.
    rival, _ = env.user()
    trip, items = checkout(env, rival, [bus_item(env, 1, ['A01'])], label + ' rival')
    rival_order = place_order(env, rival, trip, items, label + ' rival')
    awaiting_payment(env, rival, rival_order, label + ' rival')
    pay(env, guest, order_id, label)
    order = wait_order(guest, order_id, lambda o: o['state'] in ('COMPENSATING', 'REFUNDED') and not any(
        leg['pendingAction'] for leg in o['legs']), 120)
    check(order is not None, f'{label}: a required leg failing after payment starts compensation')
    bus, tour = leg_of(order, 'BUS'), leg_of(order, 'TOUR')
    check(bus['state'] == 'CONFIRM_FAILED' and bus['failureCode'] == 'HOLD_EXPIRED', f'{label}: the expired hold ends CONFIRM_FAILED/HOLD_EXPIRED')
    check(tour['state'] in ('CANCELLED', 'RELEASED') and (tour['state'] == 'RELEASED' or tour['cancelInitiator'] == 'COMPENSATION'),
          f'{label}: the other leg is compensated, not kept')
    order = complete_manual_refunds(env, order_id, label, guest)
    check(order is not None, f'{label}: the order becomes REFUNDED')
    check(order['refundedAmount'] == net and sum(r['amount'] for r in order['refunds'] if r['state'] == 'SUCCEEDED') == net,
          f'{label}: the full paid amount is refunded')


def stop_service(service):
    c.run(c.COMPOSE + ['stop', service])


def start_service(service):
    c.run(c.COMPOSE + ['start', service])


def confirm_timeout(env):
    env.require_payments()
    check, label = env.check, 'confirm-timeout'
    guest, _ = env.user()
    trip, items = checkout(env, guest, [bus_item(env, 2, ['A01']), hotel_item(env)], label)
    order_id = place_order(env, guest, trip, items, label)
    order = awaiting_payment(env, guest, order_id, label)
    stopped = False
    try:
        stop_service('hotel-service')
        stopped = True
        pay(env, guest, order_id, label)
        order = wait_order(guest, order_id, lambda o: leg_of(o, 'BUS')['state'] == 'CONFIRMED', 90)
        check(order is not None, f'{label}: the bus leg confirms while the hotel confirm is unavailable')
        c.wait_for(lambda: False, 20, 5)
        order = get_order(guest, order_id)
        hotel = leg_of(order, 'HOTEL')
        check(order['state'] == 'CONFIRMING' and hotel['state'] == 'HELD' and hotel['pendingAction'] == 'CONFIRM',
              f'{label}: the order keeps retrying the hotel confirm instead of failing or releasing')
    finally:
        if stopped:
            start_service('hotel-service')
    order = wait_order(guest, order_id, lambda o: o['state'] == 'CONFIRMED', 300)
    check(order is not None, f'{label}: the order becomes CONFIRMED after the hotel is back')
    check(leg_of(order, 'HOTEL')['state'] == 'CONFIRMED' and leg_of(order, 'BUS')['state'] == 'CONFIRMED',
          f'{label}: both legs are CONFIRMED')
    check(c.sql('checkinn_booking', f"SELECT count(*) FROM bookings WHERE order_id = '{order_id}'") == '1',
          f'{label}: exactly one hotel booking exists for the order')


def tour_cancelled(env):
    env.require_payments()
    check, label = env.check, 'tour-cancelled'
    guest, _ = env.user()
    trip, items = checkout(env, guest, [bus_item(env, 3, ['A01']), tour_item(env, 3, False)], label)
    order_id = place_order(env, guest, trip, items, label)
    awaiting_payment(env, guest, order_id, label)
    pay(env, guest, order_id, label)
    order = wait_order(guest, order_id, lambda o: o['state'] == 'CONFIRMED', 120)
    check(order is not None, f'{label}: the order is CONFIRMED before the fault')
    tour = leg_of(order, 'TOUR')
    net = tour['allocation']['netAmount']
    status, _ = call('POST', f'/api/tours/operator/departures/{env.tour_departures[3][0]}/cancel', env.tour_operator,
                     {'reason': 'Order smoke provider cancellation'})
    check(status == 200, f'{label}: the operator cancels the departure')
    order = wait_order(guest, order_id, lambda o: leg_of(o, 'TOUR')['state'] == 'CANCELLED', 150)
    check(order is not None, f'{label}: the tour leg becomes CANCELLED')
    tour, bus = leg_of(order, 'TOUR'), leg_of(order, 'BUS')
    check(tour['cancelInitiator'] == 'PROVIDER' and tour['cancelReason'] == 'DEPARTURE_CANCELLED',
          f'{label}: the cancel is attributed to the provider')
    refunds = [r for r in order['refunds'] if r['legId'] == tour['id']]
    check(len(refunds) == 1 and refunds[0]['reason'] == 'PROVIDER_CANCELLED' and refunds[0]['amount'] == net,
          f'{label}: one PROVIDER_CANCELLED refund of the full tour allocation')
    check(bus['state'] == 'CONFIRMED' and order['state'] not in FINAL, f'{label}: the other legs and the order stay active')
    env.cancelled_order = (guest, order_id, tour['id'])


def duplicate_ipn(env):
    env.require_payments()
    check, label = env.check, 'duplicate-ipn'
    guest, _ = env.user()
    trip, items = checkout(env, guest, [bus_item(env, 4, ['A01'])], label)
    order_id = place_order(env, guest, trip, items, label)
    awaiting_payment(env, guest, order_id, label)
    payment, query = pay(env, guest, order_id, label)
    order = wait_order(guest, order_id, lambda o: o['state'] == 'CONFIRMED', 120)
    check(order is not None, f'{label}: the first IPN confirms the order')
    status, answer = call('GET', '/api/orders/payments/vnpay/ipn?' + query)
    check(status == 200 and answer['RspCode'] == '02', f'{label}: the replayed IPN answers 02 already processed')
    status, answer = call('GET', '/api/orders/payments/vnpay/return?' + query)
    check(status == 200 and answer['outcome'] == 'SUCCEEDED' and answer['paymentId'] == payment['paymentId'],
          f'{label}: the return replay shows the stored result')
    after = get_order(guest, order_id)
    paid = [t for t in after['transitions'] if t['entity'] == 'ORDER' and t['reason'] == 'PAYMENT_SUCCEEDED']
    check(after['state'] == 'CONFIRMED' and len(after['payments']) == 1 and after['payments'][0]['state'] == 'SUCCEEDED'
          and len(paid) == 1 and after['refunds'] == [], f'{label}: one payment, one PAID transition, no refund')


def rabbit_request(env, method, path, body=None):
    user = c.run(c.COMPOSE + ['exec', '-T', 'rabbitmq', 'printenv', 'RABBITMQ_DEFAULT_USER'])
    password = c.run(c.COMPOSE + ['exec', '-T', 'rabbitmq', 'printenv', 'RABBITMQ_DEFAULT_PASS'])
    request = urllib.request.Request(RABBIT + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                     headers={'Content-Type': 'application/json',
                                              'Authorization': 'Basic ' + base64.b64encode(f'{user}:{password}'.encode()).decode()})
    with urllib.request.urlopen(request, timeout=20) as response:
        return json.loads(response.read().decode() or 'null')


def duplicate_event(env):
    check, label = env.check, 'duplicate-event'
    if not getattr(env, 'cancelled_order', None):
        raise Skip('NEEDS_ORDER: the tour-cancelled scenario has to pass first')
    guest, order_id, leg_id = env.cancelled_order
    payload = c.sql('checkinn_tour', f"SELECT payload::text FROM event_outbox WHERE payload->>'orderLegId' = '{leg_id}' "
                    "AND payload->>'eventType' = 'LegCancelledByProvider' LIMIT 1")
    check(bool(payload), f'{label}: the provider outbox holds the original event')
    event = json.loads(payload)
    before = get_order(guest, order_id)
    processed = lambda: c.sql('checkinn_order', f"SELECT count(*) FROM processed_events WHERE event_id = '{event['eventId']}'")
    check(processed() == '1', f'{label}: the original event was recorded once')
    answer = rabbit_request(env, 'POST', '/api/exchanges/checkinn/leg.events/publish', {
        'properties': {'message_id': event['eventId'], 'content_type': 'application/json', 'delivery_mode': 2},
        'routing_key': 'leg.cancelled_by_provider', 'payload': payload, 'payload_encoding': 'string'})
    check(answer.get('routed') is True, f'{label}: the same event id is published again')

    def drained():
        queue = rabbit_request(env, 'GET', '/api/queues/checkinn/order.leg-cancellations')
        return queue['messages'] == 0 and queue.get('messages_unacknowledged', 0) == 0

    check(c.wait_for(drained, 60, 2), f'{label}: order-service consumes the duplicate')
    after = get_order(guest, order_id)
    tour_before, tour_after = leg_of(before, 'TOUR'), leg_of(after, 'TOUR')
    check(processed() == '1' and len(after['refunds']) == len(before['refunds']) and tour_after['state'] == tour_before['state']
          and after['refundedAmount'] == before['refundedAmount'] and len(after['transitions']) == len(before['transitions']),
          f'{label}: no second refund, transition or event record')


RUNNERS = {'seat-taken': seat_taken, 'hold-expired': hold_expired, 'confirm-timeout': confirm_timeout,
           'tour-cancelled': tour_cancelled, 'duplicate-ipn': duplicate_ipn, 'duplicate-event': duplicate_event}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--only', help='comma list of scenarios: ' + ', '.join(SCENARIOS))
    args = parser.parse_args()
    selected = SCENARIOS if not args.only else [s.strip() for s in args.only.split(',')]
    unknown = [s for s in selected if s not in RUNNERS]
    if unknown:
        parser.error('unknown scenario: ' + ', '.join(unknown))

    env = Env()
    env.cancelled_order = None
    results = {}
    try:
        setup_fixtures(env)
        for name in selected:
            try:
                RUNNERS[name](env)
                results[name] = 'PASS'
            except Skip as skipped:
                results[name] = 'NOT_RUN'
                print(json.dumps({'scenario': name, 'result': 'NOT_RUN', 'reason': str(skipped)}), flush=True)
            except AssertionError:
                results[name] = 'FAIL'
            except Exception as error:
                results[name] = 'ERROR'
                print(json.dumps({'scenario': name, 'result': 'ERROR', 'error': type(error).__name__}), flush=True)
            print(json.dumps({'scenario': name, 'result': results[name]}), flush=True)
    finally:
        teardown_fixtures(env)
    print(json.dumps({'summary': results, 'checksPassed': env.check.passed}), flush=True)
    sys.exit(0 if all(r == 'PASS' for r in results.values()) else 1)


if __name__ == '__main__':
    main()
