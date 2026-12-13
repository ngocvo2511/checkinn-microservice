"""Read-only authorization checks against the isolated checkinn-test stack only.

Uses existing cloned booking fixtures; never prints IDs, tokens or response bodies.
JWTs are short-lived test credentials signed in memory with the test stack key.
Run after rebuilding booking-service. --baseline records pre-fix status codes.
--vnpay adds the VNPay payment-integrity checks. They create and remove their own synthetic hotel, room and
bookings in the clones and sign SIMULATED callbacks locally; no provider is contacted. Without the test stack's
VNPAY_HASH_SECRET/VNPAY_TMN_CODE they report NEEDS_ENVIRONMENT and exit 2.
--stay adds the stay-lifecycle checks on a synthetic hotel, room and confirmed booking (created and removed in the
clones): the hotel owner cannot record NO_SHOW or check in before arrival (400 BEFORE_ARRIVAL) or cancel the
guest's booking (403). If the synthetic booking cannot be created they report NEEDS_ENVIRONMENT and exit 2.
"""
import argparse
import base64
import hashlib
import hmac
import json
import re
import secrets
from pathlib import Path
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parent
COMPOSE = ['docker', 'compose', '-p', 'checkinn-test', '--project-directory', str(ROOT),
           '--env-file', str(ROOT / '.env.test'),
           '-f', str(ROOT / 'docker-compose.yml'), '-f', str(ROOT / 'docker-compose.test.yml'),
           '--profile', 'app']


def run(args, data=None):
    result = subprocess.run(args, input=data, capture_output=True, text=True, encoding='utf-8', timeout=45)
    if result.returncode:
        raise RuntimeError('Test stack command failed; inspect local diagnostics privately')
    return result.stdout.strip()


def sql(database, query):
    return run(COMPOSE + ['exec', '-T', 'postgres-test', 'psql', '-X', '-U', 'checkinn_test',
                         '-d', database, '-Atc', query])


def approve_room_inventory(hotel, room, reviewer, quantity):
    sql('checkinn_hotel', "WITH r AS (INSERT INTO room_inventory_review_requests(id,room_id,hotel_id,previous_quantity,proposed_quantity,"
        "source,requested_by,requested_at,status,reviewed_by,reviewed_at,review_reason) VALUES (gen_random_uuid(),'" + room + "','" + hotel
        + "',NULL," + str(quantity) + ",'smoke fixture','" + reviewer + "',now()-interval '1 minute','APPROVED','" + reviewer
        + "',now(),'smoke fixture') RETURNING id) INSERT INTO room_inventory_review_states(room_id,revision,latest_request_id,approved_request_id) "
        "SELECT '" + room + "',2,id,id FROM r")


def verify_running_clone(service):
    container = run(COMPOSE + ['ps', '-q', service]).strip()
    environment = json.loads(run(['docker', 'inspect', '--format', '{{json .Config.Env}}', container]))
    database = service.removesuffix('-service')
    if 'SPRING_DATASOURCE_URL=jdbc:postgresql://postgres-test:5432/checkinn_' + database not in environment:
        raise RuntimeError('Running service is not using the isolated clone')


def encode(value):
    return base64.urlsafe_b64encode(value).rstrip(b'=')


def token(key, user, role):
    payload = {'sub': user, 'role': role, 'iat': int(time.time()), 'exp': int(time.time()) + 300}
    data = encode(b'{"alg":"HS256","typ":"JWT"}') + b'.' + encode(json.dumps(payload).encode())
    return (data + b'.' + encode(hmac.new(key.encode(), data, hashlib.sha256).digest())).decode()


def status(path, credential, direct):
    if direct:
        headers = 'Authorization: Bearer ' + credential + '\n' if credential else ''
        return int(run(COMPOSE + ['exec', '-T', 'booking-service', 'curl', '-sS', '--max-time', '20',
                                 '-o', '/dev/null', '-w', '%{http_code}', '-H', '@-',
                                 'http://localhost:8084' + path], headers))
    request = urllib.request.Request('http://localhost:8080' + path)
    if credential:
        request.add_header('Authorization', 'Bearer ' + credential)
    try:
        with urllib.request.urlopen(request, timeout=25) as response:
            return response.status
    except urllib.error.HTTPError as error:
        error.close()
        return error.code


# java.util.UUID.nameUUIDFromBytes("SYSTEM_PAYMENT_RECONCILIATION"): the requested_by of system refund requests.
SYSTEM_REFUND_ACTOR = str(uuid.UUID(bytes=hashlib.md5(b'SYSTEM_PAYMENT_RECONCILIATION').digest(), version=3))


def vnpay_checks(config, key):
    settings = config['services']['booking-service']['environment']
    if not settings.get('VNPAY_HASH_SECRET') or not settings.get('VNPAY_TMN_CODE'):
        print(json.dumps({'surface': 'vnpay', 'case': 'payment integrity', 'result': 'NEEDS_ENVIRONMENT'}), flush=True)
        return None
    hotel, room, owner, guest = [str(uuid.uuid4()) for _ in range(4)]
    arrival = time.strftime('%Y-%m-%d', time.gmtime(time.time() + 30 * 86400))
    departure = time.strftime('%Y-%m-%d', time.gmtime(time.time() + 31 * 86400))
    failures = 0

    def check(ok, name):
        nonlocal failures
        failures += not ok
        print(json.dumps({'surface': 'vnpay', 'case': name, 'result': 'PASS' if ok else 'FAIL'}), flush=True)

    def api(method, path, body=None, actor=guest, role='CUSTOMER'):
        headers = 'Authorization: Bearer ' + token(key, actor, role) + '\n' if actor else ''
        command = COMPOSE + ['exec', '-T', 'booking-service', 'curl', '-sS', '--max-time', '20', '-H', '@-',
                             '-H', 'Content-Type: application/json', '-X', method, '-w', '\n%{http_code}']
        if body is not None:
            command += ['--data', json.dumps(body)]
        text, _, code = run(command + ['http://localhost:8084' + path], headers).rpartition('\n')
        try:
            value = json.loads(text)
        except ValueError:
            value = None
        return int(code), value

    def gateway(path):
        try:
            with urllib.request.urlopen('http://localhost:8080' + path, timeout=25) as response:
                return response.status, json.loads(response.read())
        except urllib.error.HTTPError as error:
            error.close()
            return error.code, None

    def create():
        body = {'idempotencyKey': str(uuid.uuid4()), 'hotelId': hotel, 'checkInDate': arrival, 'checkOutDate': departure,
                'adults': 2, 'children': 0, 'contactName': 'Synthetic VNPay integrity',
                'contactEmail': 'vnpay-integrity@example.invalid', 'contactPhone': '0000000000',
                'acceptedCancellationPolicyVersion': 'STANDARD_24H_V1',
                'items': [{'roomTypeId': room, 'quantity': 1, 'unitPrice': 1000000,
                           'checkInDate': arrival, 'checkOutDate': departure}]}
        code, booking = api('POST', '/api/bookings', body)
        if code != 201:
            raise RuntimeError('NEEDS_ENVIRONMENT: synthetic booking could not be created')
        return str(uuid.UUID(booking['id']))

    def init(booking):
        code, payment = api('POST', '/api/payments/vnpay/create?bookingId=' + booking)
        return code, payment, str(uuid.UUID(payment['orderId'])) if code == 200 else None

    def ipn_query(order, valid=True):
        params = {'vnp_TxnRef': order, 'vnp_TmnCode': settings['VNPAY_TMN_CODE'], 'vnp_Amount': '100000000',
                  'vnp_ResponseCode': '00', 'vnp_TransactionStatus': '00',
                  'vnp_TransactionNo': str(100000000000000 + secrets.randbelow(899999999999999))}
        query = urllib.parse.urlencode(sorted(params.items()))
        signature = hmac.new(settings['VNPAY_HASH_SECRET'].encode(), query.encode(), hashlib.sha512).hexdigest()
        return '/api/payments/vnpay/ipn?' + query + '&vnp_SecureHash=' + (signature if valid else '0' * 128)

    def rsp(path):
        code, body = api('GET', path, actor=None)
        return body.get('RspCode') if code == 200 and body else 'HTTP_' + str(code)

    def paid_state(booking):
        deadline = time.monotonic() + 100
        while time.monotonic() < deadline:
            value = sql('checkinn_booking', "SELECT paid_reservation_status FROM bookings WHERE id='" + booking + "'")
            if value not in ('', 'V1_PENDING'):
                return value
            time.sleep(1)
        return 'TIMEOUT'

    try:
        sql('checkinn_hotel', "INSERT INTO hotels SELECT (jsonb_populate_record(NULL::hotels,to_jsonb(h)||jsonb_build_object("
            "'id','" + hotel + "','owner_id','" + owner + "','name','vnpay-integrity-fixture-" + hotel + "',"
            "'approved_status','APPROVED','is_active',true))).* FROM hotels h LIMIT 1")
        sql('checkinn_hotel', "INSERT INTO room_types SELECT (jsonb_populate_record(NULL::room_types,to_jsonb(r)||jsonb_build_object("
            "'id','" + room + "','hotel_id','" + hotel + "','name','vnpay-integrity-room','is_active',true,'base_price',1000000,"
            "'total_rooms',20,'capacity',jsonb_build_object('adults',2,'children',0)))).* FROM room_types r LIMIT 1")
        approve_room_inventory(hotel, room, owner, 20)
        deadline = time.monotonic() + 120
        while api('GET', '/api/bookings/hotel/' + hotel, actor=owner, role='OWNER')[0] == 503:
            if time.monotonic() > deadline:
                raise RuntimeError('NEEDS_ENVIRONMENT: internal catalog discovery not ready')
            time.sleep(2)

        # The hold is about 15 minutes; moving it 13 minutes earlier leaves under the 3-minute minimum in any time zone.
        short = create()
        sql('checkinn_booking', "UPDATE bookings SET hold_expires_at=hold_expires_at-interval '13 minutes' WHERE id='" + short + "'")
        code, body, _ = init(short)
        check(code == 409 and body and body.get('code') == 'HOLD_TOO_SHORT', 'init with little hold left is HOLD_TOO_SHORT')
        check(sql('checkinn_booking', "SELECT count(*) FROM payments WHERE booking_id='" + short + "'") == '0',
              'HOLD_TOO_SHORT creates no payment')

        paid = create()
        _, _, order = init(paid)
        check(rsp(ipn_query(order, valid=False)) == '97', 'IPN with a bad signature is 97')
        code, body = gateway(ipn_query(order, valid=False))
        check(code == 200 and body and body.get('RspCode') == '97', 'IPN is public through the gateway')
        signed = ipn_query(order)
        check(rsp(signed) == '00', 'signed IPN without a return is accepted')
        check(paid_state(paid) == 'V1_CONFIRMED', 'signed IPN alone confirms the booking')
        check(rsp(signed) == '02', 'IPN replay is 02')
        check(sql('checkinn_booking', "SELECT paid_amount FROM bookings WHERE id='" + paid + "'") in ('1000000', '1000000.00'),
              'IPN replay counts the amount once')

        # Abandoned attempt A is replaced by B; B is paid first, then the guest completes A's old tab.
        dup = create()
        _, _, first_order = init(dup)
        _, _, second_order = init(dup)
        check(sql('checkinn_booking', "SELECT status||'|'||replaced_by FROM payments WHERE id='" + first_order + "'")
              == 'CANCELLED|' + second_order, 'a new attempt replaces the abandoned pending attempt')
        check(rsp(ipn_query(second_order)) == '00', 'the replacing attempt is paid')
        check(paid_state(dup) == 'V1_CONFIRMED', 'the replacing attempt confirms the booking')
        check(rsp(ipn_query(first_order)) == '00', 'the replaced attempt paid later is recorded')
        check(sql('checkinn_booking', "SELECT p.status||'|'||p.unapplied||'|'||r.status||'|'||r.requested_by FROM payments p "
                  "JOIN refund_requests r ON r.payment_id=p.id WHERE p.id='" + first_order + "'")
              == 'COMPLETED|true|REQUESTED|' + SYSTEM_REFUND_ACTOR, 'the replaced attempt is unapplied with a system refund request')
        admin = str(uuid.uuid4())
        code, _ = api('POST', '/api/payments/' + first_order + '/refund-request/approve', actor=admin, role='ADMIN')
        check(code == 200, 'admin approves the duplicate refund while the booking stays confirmed')
        check(sql('checkinn_booking', "SELECT b.status||'|'||b.paid_amount::numeric(38,0)||'|'||r.status FROM bookings b "
                  "JOIN refund_requests r ON r.booking_id=b.id WHERE r.payment_id='" + first_order + "'")
              == 'CONFIRMED|1000000|APPROVED_PENDING_EXECUTION', 'duplicate approval leaves the booking and paid amount unchanged')

        # Same effect as the expiry job: booking and its latest pending attempt cancelled while VNPay still captures.
        late = create()
        _, _, late_order = init(late)
        sql('checkinn_booking', "UPDATE bookings SET status='CANCELLED' WHERE id='" + late + "'; "
            "UPDATE payments SET status='CANCELLED' WHERE id='" + late_order + "'")
        check(rsp(ipn_query(late_order)) == '00', 'signed success for an expired booking is recorded')
        check(sql('checkinn_booking', "SELECT status FROM payments WHERE id='" + late_order + "'") == 'COMPLETED',
              'late payment is COMPLETED')
        check(sql('checkinn_booking', "SELECT count(*)||'|'||min(requested_by::text) FROM refund_requests WHERE payment_id='"
                  + late_order + "'") == '1|' + SYSTEM_REFUND_ACTOR, 'late payment has one system refund request')
        check(sql('checkinn_booking', "SELECT paid_reservation_status FROM bookings WHERE id='" + late + "'") == 'V1_REFUND_PENDING',
              'expired booking shows refund pending')
    finally:
        found = sql('checkinn_booking', "SELECT id FROM bookings WHERE user_id='" + guest + "' AND hotel_id='" + hotel + "'")
        ids = [str(uuid.UUID(x)) for x in found.splitlines()]
        if ids:
            values = "','".join(ids)
            time.sleep(2)
            sql('checkinn_booking', "DELETE FROM refund_requests WHERE booking_id IN ('" + values + "'); "
                "DELETE FROM payments WHERE booking_id IN ('" + values + "'); "
                "DELETE FROM booking_items WHERE booking_id IN ('" + values + "'); DELETE FROM bookings WHERE id IN ('" + values + "')")
            sql('checkinn_user', "DELETE FROM points_reservations WHERE user_id='" + guest + "'; "
                "DELETE FROM loyalty_commands WHERE user_id='" + guest + "'; DELETE FROM points_transactions WHERE user_id='" + guest + "'; "
                "DELETE FROM loyalty_points WHERE user_id='" + guest + "'")
            sql('checkinn_revenue', "DELETE FROM payment_records WHERE booking_id IN ('" + values + "'); "
                "DELETE FROM booking_status_records WHERE booking_id IN ('" + values + "')")
        sql('checkinn_hotel', "DELETE FROM room_holds WHERE room_type_id='" + room + "'; DELETE FROM room_inventory_review_states WHERE room_id='"
            + room + "'; DELETE FROM room_inventory_review_requests WHERE room_id='" + room + "'; DELETE FROM room_availability WHERE room_type_id='"
            + room + "'; DELETE FROM room_types WHERE id='" + room + "' AND hotel_id='" + hotel + "'; "
            "DELETE FROM hotels WHERE id='" + hotel + "' AND owner_id='" + owner + "'")
    return failures


def stay_checks(key):
    hotel, room, owner, guest = [str(uuid.uuid4()) for _ in range(4)]
    arrival = time.strftime('%Y-%m-%d', time.gmtime(time.time() + 30 * 86400))
    departure = time.strftime('%Y-%m-%d', time.gmtime(time.time() + 31 * 86400))
    failures = 0

    def check(ok, name):
        nonlocal failures
        failures += not ok
        print(json.dumps({'surface': 'stay', 'case': name, 'result': 'PASS' if ok else 'FAIL'}), flush=True)

    def api(method, path, body=None, actor=guest, role='CUSTOMER'):
        headers = 'Authorization: Bearer ' + token(key, actor, role) + '\n'
        command = COMPOSE + ['exec', '-T', 'booking-service', 'curl', '-sS', '--max-time', '20', '-H', '@-',
                             '-H', 'Content-Type: application/json', '-X', method, '-w', '\n%{http_code}']
        if body is not None:
            command += ['--data', json.dumps(body)]
        text, _, code = run(command + ['http://localhost:8084' + path], headers).rpartition('\n')
        try:
            value = json.loads(text)
        except ValueError:
            value = None
        return int(code), value

    def booking_status(booking):
        return sql('checkinn_booking', "SELECT status FROM bookings WHERE id='" + booking + "'")

    try:
        sql('checkinn_hotel', "INSERT INTO hotels SELECT (jsonb_populate_record(NULL::hotels,to_jsonb(h)||jsonb_build_object("
            "'id','" + hotel + "','owner_id','" + owner + "','name','stay-lifecycle-fixture-" + hotel + "',"
            "'approved_status','APPROVED','is_active',true))).* FROM hotels h LIMIT 1")
        sql('checkinn_hotel', "INSERT INTO room_types SELECT (jsonb_populate_record(NULL::room_types,to_jsonb(r)||jsonb_build_object("
            "'id','" + room + "','hotel_id','" + hotel + "','name','stay-lifecycle-room','is_active',true,'base_price',1000000,"
            "'total_rooms',20,'capacity',jsonb_build_object('adults',2,'children',0)))).* FROM room_types r LIMIT 1")
        approve_room_inventory(hotel, room, owner, 20)
        deadline = time.monotonic() + 120
        while api('GET', '/api/bookings/hotel/' + hotel, actor=owner, role='OWNER')[0] == 503:
            if time.monotonic() > deadline:
                raise RuntimeError('NEEDS_ENVIRONMENT: internal catalog discovery not ready')
            time.sleep(2)
        code, created = api('POST', '/api/bookings', {
            'idempotencyKey': str(uuid.uuid4()), 'hotelId': hotel, 'checkInDate': arrival, 'checkOutDate': departure,
            'adults': 2, 'children': 0, 'contactName': 'Synthetic stay lifecycle',
            'contactEmail': 'stay-lifecycle@example.invalid', 'contactPhone': '0000000000',
            'acceptedCancellationPolicyVersion': 'STANDARD_24H_V1',
            'items': [{'roomTypeId': room, 'quantity': 1, 'unitPrice': 1000000,
                       'checkInDate': arrival, 'checkOutDate': departure}]})
        if code != 201:
            raise RuntimeError('NEEDS_ENVIRONMENT: synthetic booking could not be created')
        booking = str(uuid.UUID(created['id']))
        # Only the date rule is under test, so the synthetic booking is confirmed directly in the clone.
        sql('checkinn_booking', "UPDATE bookings SET status='CONFIRMED' WHERE id='" + booking + "'")

        code, body = api('PUT', '/api/bookings/' + booking + '/status?status=NO_SHOW', actor=owner, role='OWNER')
        check(code == 400 and body and body.get('code') == 'BEFORE_ARRIVAL', 'owner NO_SHOW before arrival is BEFORE_ARRIVAL')
        check(booking_status(booking) == 'CONFIRMED', 'refused NO_SHOW leaves the booking CONFIRMED')
        code, body = api('PUT', '/api/bookings/' + booking + '/status?status=CHECKED_IN', actor=owner, role='OWNER')
        check(code == 400 and body and body.get('code') == 'BEFORE_ARRIVAL', 'owner check-in before arrival is BEFORE_ARRIVAL')
        code, _ = api('DELETE', '/api/bookings/' + booking, actor=owner, role='OWNER')
        check(code == 403, 'hotel owner cannot cancel the guest booking')
        check(booking_status(booking) == 'CONFIRMED', 'owner cancel attempt leaves the booking CONFIRMED')
    except RuntimeError as error:
        if not str(error).startswith('NEEDS_ENVIRONMENT'):
            raise
        print(json.dumps({'surface': 'stay', 'case': 'stay lifecycle', 'result': 'NEEDS_ENVIRONMENT'}), flush=True)
        return None
    finally:
        found = sql('checkinn_booking', "SELECT id FROM bookings WHERE user_id='" + guest + "' AND hotel_id='" + hotel + "'")
        ids = [str(uuid.UUID(x)) for x in found.splitlines()]
        if ids:
            values = "','".join(ids)
            time.sleep(2)
            sql('checkinn_booking', "DELETE FROM refund_requests WHERE booking_id IN ('" + values + "'); "
                "DELETE FROM payments WHERE booking_id IN ('" + values + "'); "
                "DELETE FROM booking_items WHERE booking_id IN ('" + values + "'); DELETE FROM bookings WHERE id IN ('" + values + "')")
            sql('checkinn_revenue', "DELETE FROM payment_records WHERE booking_id IN ('" + values + "'); "
                "DELETE FROM booking_status_records WHERE booking_id IN ('" + values + "')")
        sql('checkinn_hotel', "DELETE FROM room_holds WHERE room_type_id='" + room + "'; DELETE FROM room_inventory_review_states WHERE room_id='"
            + room + "'; DELETE FROM room_inventory_review_requests WHERE room_id='" + room + "'; DELETE FROM room_availability WHERE room_type_id='"
            + room + "'; DELETE FROM room_types WHERE id='" + room + "' AND hotel_id='" + hotel + "'; "
            "DELETE FROM hotels WHERE id='" + hotel + "' AND owner_id='" + owner + "'")
    return failures


def main():
    baseline = argparse.ArgumentParser()
    baseline.add_argument('--baseline', action='store_true')
    baseline.add_argument('--vnpay', action='store_true')
    baseline.add_argument('--stay', action='store_true')
    args = baseline.parse_args()
    config = json.loads(run(COMPOSE + ['config', '--format', 'json']))
    services = config['services']
    for service in ['booking-service', 'hotel-service']:
        if services[service]['environment']['SPRING_DATASOURCE_URL'].split('/')[2] != 'postgres-test:5432':
            raise RuntimeError('Refusing to run outside isolated cloned databases')
        verify_running_clone(service)
    key = services['booking-service']['environment']['SECRET_KEY']
    rows = sql('checkinn_booking', 'SELECT id, user_id, hotel_id FROM bookings ORDER BY created_at LIMIT 1')
    if not rows:
        raise RuntimeError('NEEDS_ENVIRONMENT: no cloned booking fixture')
    booking, customer, hotel = rows.split('|')
    # Validate before interpolating UUID fixtures into a read-only query.
    for value in [booking, customer, hotel]:
        uuid.UUID(value)
    owner = sql('checkinn_hotel', "SELECT owner_id FROM hotels WHERE id = '" + hotel + "'")
    other = str(uuid.uuid4())
    cases = [
        ('anonymous booking', '/api/bookings/' + booking, None, 401),
        ('customer own booking', '/api/bookings/' + booking, token(key, customer, 'CUSTOMER'), 200),
        ('customer cross booking', '/api/bookings/' + booking, token(key, other, 'CUSTOMER'), 403),
        ('customer cross user list', '/api/bookings/user/' + customer, token(key, other, 'CUSTOMER'), 403),
        ('customer hotel list', '/api/bookings/hotel/' + hotel, token(key, other, 'CUSTOMER'), 403),
        ('unrelated owner hotel list', '/api/bookings/hotel/' + hotel, token(key, other, 'OWNER'), 403),
        ('administrator booking', '/api/bookings/' + booking, token(key, other, 'ADMIN'), 200),
        ('anonymous counts', '/api/bookings/count/total', None, 401),
    ]
    if owner:
        uuid.UUID(owner)
        cases.append(('hotel owner booking', '/api/bookings/' + booking, token(key, owner, 'OWNER'), 200))
    failures = 0
    for direct in [True, False]:
        for name, path, credential, expected in cases:
            actual = status(path, credential, direct)
            passed = actual == expected
            failures += not passed
            print(json.dumps({'surface': 'service' if direct else 'gateway', 'case': name,
                              'expected': expected, 'actual': actual,
                              'result': 'PASS' if passed else 'FAIL'}), flush=True)
    proto = ROOT.parent / 'booking-service/src/main/proto'
    network = config['networks']['checkinn']['name']
    for forged in [False, True]:
        command = ['docker', 'run', '--rm', '--network', network, '--mount',
                   'type=bind,source=' + str(proto) + ',target=/protos,readonly',
                   'fullstorydev/grpcurl:v1.9.3', '-plaintext', '-max-time', '20',
                   '-import-path', '/protos', '-proto', 'booking.proto']
        if forged:
            command += ['-H', 'x-user-id: ' + customer]
        result = subprocess.run(command + ['-d', json.dumps({'id': booking}),
                                'booking-service:9093', 'booking.BookingGrpcService/GetBooking'],
                                capture_output=True, text=True, timeout=45)
        match = re.search(r'Code:\s*(\w+)', result.stderr)
        code = match.group(1) if match else 'OK' if result.returncode == 0 else 'TRANSPORT_ERROR'
        passed = code == 'Unauthenticated'
        failures += not passed
        print(json.dumps({'surface': 'grpc', 'case': 'forged user header' if forged else 'anonymous booking',
                          'expected': 'Unauthenticated', 'actual': code,
                          'result': 'PASS' if passed else 'FAIL'}), flush=True)
    needs_environment = False
    if args.stay:
        stay_failures = stay_checks(key)
        needs_environment |= stay_failures is None
        failures += stay_failures or 0
    if args.vnpay:
        vnpay_failures = vnpay_checks(config, key)
        needs_environment |= vnpay_failures is None
        failures += vnpay_failures or 0
    if needs_environment:
        return 2 if not failures else 1
    return 0 if args.baseline or not failures else 1


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except Exception as error:
        # Never print subprocess output, configuration or HTTP response bodies.
        print(json.dumps({'result': 'ERROR', 'type': type(error).__name__}))
        raise SystemExit(1)
