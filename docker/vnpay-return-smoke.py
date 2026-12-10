"""Hotel booking paid through a SIGNED SIMULATED VNPay return on the Test overlay (checkinn-test), synthetic accounts only.

A customer and an owner are registered through the product API. The customer books a night, starts a VNPay payment (the
redirect URL is only parsed, sandbox.vnpayment.vn is never contacted) and the script plays VNPay's browser return with
HMAC-SHA512 signatures made from the overlay secret:
  - a tampered signature is rejected and the booking stays unpaid, with no PAYMENT receipt;
  - a correct signature (vnp_Amount = server total x 100, vnp_PayDate in GMT+7, codes 00) confirms the booking, records a
    PAYMENT receipt as APPLIED with the cash transaction at the payment instant, shows up in the owner revenue reports and
    sends the confirmation email to Mailpit.

The fixture hotel and room are created once and then kept (named vnpay-smoke-fixture-hotel): deleting a hotel that revenue
rows still reference makes the admin and owner reports answer 503. Only the synthetic users are purged.
Needs the App scope up with VNPAY_TMN_CODE / VNPAY_HASH_SECRET set as throwaway shell exports when booking-service was started,
and the same exports in this shell (the script reads them from the resolved compose config).
Run from the backend root:  python -X utf8 docker/vnpay-return-smoke.py
Branch: smoke/all-four (covers paid-reservation / booking VNPay on top of fix/revenue-review-receipts).
"""
import datetime
import hashlib
import hmac
import importlib.util
import json
import secrets
import time
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

_spec = importlib.util.spec_from_file_location('common', Path(__file__).with_name('travel-smoke-common.py'))
c = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(c)

FIXTURE_NAME = 'vnpay-smoke-fixture-hotel'
PRICE = 1000000
VIETNAM = datetime.timezone(datetime.timedelta(hours=7))


def fixture(owner):
    hotel = c.sql('checkinn_hotel', f"SELECT id FROM hotels WHERE name='{FIXTURE_NAME}' LIMIT 1")
    if hotel:
        c.sql('checkinn_hotel', f"UPDATE hotels SET owner_id='{owner}' WHERE id='{hotel}'")
        room = c.sql('checkinn_hotel', f"SELECT id FROM room_types WHERE hotel_id='{hotel}' LIMIT 1")
        return hotel, room
    hotel, room = str(uuid.uuid4()), str(uuid.uuid4())
    created = c.sql('checkinn_hotel', "WITH added AS (INSERT INTO hotels SELECT (jsonb_populate_record(NULL::hotels,to_jsonb(h)||"
                    f"jsonb_build_object('id','{hotel}','owner_id','{owner}','name','{FIXTURE_NAME}','approved_status','APPROVED','is_active',true))).* "
                    "FROM hotels h WHERE h.approved_status='APPROVED' AND h.is_active LIMIT 1 RETURNING id) SELECT count(*) FROM added")
    if created != '1':
        raise RuntimeError('NEEDS_ENVIRONMENT: no approved hotel to copy as fixture')
    c.sql('checkinn_hotel', "INSERT INTO room_types SELECT (jsonb_populate_record(NULL::room_types,to_jsonb(r)||"
          f"jsonb_build_object('id','{room}','hotel_id','{hotel}','name','vnpay-smoke-room','is_active',true,'base_price',{PRICE},"
          "'total_rooms',20,'capacity',jsonb_build_object('adults',2,'children',0)))).* FROM room_types r LIMIT 1")
    c.sql('checkinn_hotel', "WITH r AS (INSERT INTO room_inventory_review_requests(id,room_id,hotel_id,previous_quantity,proposed_quantity,source,"
          "requested_by,requested_at,status,reviewed_by,reviewed_at,review_reason) VALUES (gen_random_uuid(),"
          f"'{room}','{hotel}',NULL,20,'smoke fixture','{owner}',now()-interval '1 minute','APPROVED','{owner}',now(),'smoke fixture') RETURNING id) "
          f"INSERT INTO room_inventory_review_states(room_id,revision,latest_request_id,approved_request_id) SELECT '{room}',2,id,id FROM r")
    return hotel, room


def signed_return(tmn, secret, txn_ref, amount, tamper=False):
    now = datetime.datetime.now(VIETNAM)
    params = {'vnp_Amount': str(amount), 'vnp_ResponseCode': '00', 'vnp_TransactionStatus': '00',
              'vnp_TransactionNo': str(100000000000000 + secrets.randbelow(899999999999999)), 'vnp_TmnCode': tmn,
              'vnp_TxnRef': txn_ref, 'vnp_PayDate': now.strftime('%Y%m%d%H%M%S')}
    query = urllib.parse.urlencode(sorted(params.items()))
    signature = hmac.new(secret.encode(), query.encode(), hashlib.sha512).hexdigest()
    if tamper:
        signature = signature[:-1] + ('1' if signature.endswith('0') else '0')
    return query + '&vnp_SecureHash=' + signature, now


def mailpit_subjects():
    with urllib.request.urlopen('http://localhost:8025/api/v1/messages?limit=50', timeout=20) as response:
        return [m['Subject'] for m in json.load(response)['messages']]


def main():
    check = c.Checks()
    settings = json.loads(c.run(c.COMPOSE + ['config', '--format', 'json']))['services']['booking-service']['environment']
    tmn, secret = settings.get('VNPAY_TMN_CODE'), settings.get('VNPAY_HASH_SECRET')
    if not tmn or not secret:
        raise RuntimeError('NEEDS_ENVIRONMENT: VNPAY_TMN_CODE / VNPAY_HASH_SECRET exports missing')
    prefix = 'vnpret' + uuid.uuid4().hex[:8]
    password = secrets.token_urlsafe(18)
    users = {}
    try:
        for label, path in (('customer', '/api/auth/register'), ('owner', '/api/auth/register-owner')):
            username = prefix + label
            code, body = c.http('POST', path, body={'username': username, 'email': username + '@example.invalid',
                                                   'password': password, 'fullName': 'Synthetic ' + label})
            check(code == 200, f'register {label}')
            users[label] = {'email': username + '@example.invalid', 'id': str(uuid.UUID(body['userId']))}
        c.sql('checkinn_user', f"UPDATE users SET is_email_verified=true WHERE username LIKE '{prefix}%'")
        tokens = {}
        for label in users:
            code, body = c.http('POST', '/api/auth/login', body={'usernameOrEmail': users[label]['email'], 'password': password})
            check(code == 200, f'login {label}')
            tokens[label] = body['token']
        hotel, room = fixture(users['owner']['id'])
        check(bool(hotel and room), 'fixture hotel and room ready')
        today = datetime.date.today()

        def book(offset):
            arrival = today + datetime.timedelta(days=offset)
            code, booking = c.http('POST', '/api/bookings', tokens['customer'], {
                'idempotencyKey': str(uuid.uuid4()), 'hotelId': hotel, 'checkInDate': str(arrival),
                'checkOutDate': str(arrival + datetime.timedelta(days=1)), 'adults': 2, 'children': 0,
                'contactName': 'Synthetic Guest', 'contactEmail': users['customer']['email'], 'contactPhone': '0900000000',
                'acceptedCancellationPolicyVersion': 'STANDARD_24H_V1',
                'items': [{'roomTypeId': room, 'quantity': 1, 'unitPrice': PRICE, 'checkInDate': str(arrival),
                           'checkOutDate': str(arrival + datetime.timedelta(days=1))}]})
            check(code == 201, 'booking created')
            code, payment = c.http('POST', f"/api/payments/vnpay/create?bookingId={booking['id']}", tokens['customer'])
            check(code == 200, 'VNPay payment created without contacting VNPay')
            redirect = urllib.parse.urlparse(payment['redirectUrl'])
            check(redirect.hostname == 'sandbox.vnpayment.vn', 'redirect targets the sandbox host (not visited)')
            ref = urllib.parse.parse_qs(redirect.query)['vnp_TxnRef'][0]
            return booking, ref

        def state(booking):
            return c.http('GET', '/api/bookings/' + booking['id'], tokens['customer'])[1]

        bad, bad_ref = book(60)
        total = int(state(bad)['totalAmount'])
        check(total == PRICE, 'server total equals the room price for one night')
        query, _ = signed_return(tmn, secret, bad_ref, total * 100, tamper=True)
        code, _ = c.http('GET', '/api/payments/vnpay/return?' + query)
        time.sleep(2)
        check(code >= 400 or state(bad)['status'] != 'CONFIRMED', 'tampered signature is not accepted')
        check(state(bad)['status'] == 'PENDING_PAYMENT' and state(bad)['paidAmount'] == 0, 'tampered return leaves the booking unpaid')
        check(c.sql('checkinn_revenue', f"SELECT count(*) FROM revenue_event_receipts WHERE booking_id='{bad['id']}' AND kind='PAYMENT'") == '0',
              'tampered return records no payment receipt')

        good, good_ref = book(61)
        query, paid_at = signed_return(tmn, secret, good_ref, total * 100)
        code, payment = c.http('GET', '/api/payments/vnpay/return?' + query, tokens['customer'])
        check(code == 200 and payment['status'] == 'COMPLETED', 'signed return completes the payment')
        check(c.wait_for(lambda: state(good)['status'] == 'CONFIRMED', 60), 'booking becomes CONFIRMED')
        confirmed = state(good)
        check(confirmed['paidAmount'] == total and confirmed['paidReservationStatus'] == 'V1_CONFIRMED', 'booking is paid in full')
        check(c.wait_for(lambda: c.sql('checkinn_revenue', f"SELECT disposition FROM revenue_event_receipts WHERE booking_id='{good['id']}' "
                                       "AND kind='PAYMENT'") == 'APPLIED', 60), 'PAYMENT receipt is APPLIED')
        occurred = c.sql('checkinn_revenue', f"SELECT extract(epoch FROM occurred_at)::bigint FROM revenue_cash_transactions WHERE booking_id='{good['id']}'")
        check(occurred != '' and abs(int(occurred) - int(paid_at.timestamp())) <= 1, 'cash transaction time equals the GMT+7 vnp_PayDate instant')
        window = f'from={today}&to={today}'
        code, summary = c.http('GET', f'/api/reports/summary?hotelId={hotel}&{window}', tokens['owner'])
        check(code == 200 and summary['totalRevenue'] >= total, 'hotel revenue summary includes the paid amount')
        code, owner_summary = c.http('GET', f"/api/reports/owner/summary?ownerId={users['owner']['id']}&{window}", tokens['owner'])
        check(code == 200 and owner_summary['totalRevenue'] >= total, 'owner revenue summary includes the paid amount')
        token = good['id'][:23]
        check(c.wait_for(lambda: any(token in s for s in mailpit_subjects()), 60), 'confirmation email reaches Mailpit')
    finally:
        ids = f"SELECT id FROM users WHERE username LIKE '{prefix}%'"
        c.sql('checkinn_user', f"DELETE FROM otps WHERE email LIKE '{prefix}%@example.invalid'; "
              f"DELETE FROM user_profiles WHERE user_id IN ({ids}); DELETE FROM users WHERE username LIKE '{prefix}%'")
    print(json.dumps({'passed': check.passed}))


if __name__ == '__main__':
    main()
