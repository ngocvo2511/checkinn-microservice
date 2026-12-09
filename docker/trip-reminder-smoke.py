"""Trip reminder checks against the isolated test stack (checkinn-test), synthetic data only.

Each scenario confirms an order with one bus leg through the real saga, then edits the order-service test clone only
(order_transitions.occurred_at and order_legs.service_starts_at/state) to put the leg inside the 24 h window:

  reminded           confirmation moved back 2 days, start 23 h ahead: exactly one "Nhắc lịch" email in Mailpit
  late-confirmation  confirmation left at "now", start 23 h ahead: no email, reminder_skip_reason = LATE_CONFIRMATION
  cancelled-leg      leg CANCELLED, start 23 h ahead: no email, the leg is never claimed
  job-twice          after more job cycles the reminded leg still has one email and one outbox entry

The Test overlay runs the job every 5 s (ORDER_REMINDERS_FIXED_DELAY=PT5S). Needs the App scope up and VNPAY_TMN_CODE /
VNPAY_HASH_SECRET in the Test overlay, like order-saga-smoke.py. Run from the backend root:

    python -X utf8 docker/trip-reminder-smoke.py
"""
import importlib.util
import json
import sys
import time
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

_spec = importlib.util.spec_from_file_location('saga', Path(__file__).with_name('order-saga-smoke.py'))
s = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(s)
c = s.c

MAILPIT = 'http://localhost:8025'
REMINDER_SUBJECT = 'Nhắc lịch'
CONFIRMED = "'CONFIRMED','PARTIALLY_CONFIRMED'"


def mails(address):
    url = MAILPIT + '/api/v1/search?query=' + urllib.parse.quote('to:' + address)
    with urllib.request.urlopen(url, timeout=10) as response:
        return json.load(response).get('messages', [])


def reminders(address):
    return [m for m in mails(address) if m['Subject'].startswith(REMINDER_SUBJECT)]


def delete_mails(address):
    ids = [m['ID'] for m in mails(address)]
    if ids:
        request = urllib.request.Request(MAILPIT + '/api/v1/messages', method='DELETE', data=json.dumps({'IDs': ids}).encode(),
                                         headers={'Content-Type': 'application/json'})
        urllib.request.urlopen(request, timeout=10).close()


def confirmed_order(env, seat, label, address):
    s.CONTACT = dict(s.CONTACT, email=address)
    guest, _ = env.user()
    trip, items = s.checkout(env, guest, [s.bus_item(env, 5, [seat])], label)
    order_id = s.place_order(env, guest, trip, items, label)
    s.awaiting_payment(env, guest, order_id, label)
    s.pay(env, guest, order_id, label)
    order = s.wait_order(guest, order_id, lambda o: o['state'] == 'CONFIRMED', 120)
    env.check(order is not None, f'{label}: the order is CONFIRMED')
    leg = s.leg_of(order, 'BUS')
    env.check(wait_for_mail(address, lambda m: m['Subject'].startswith('Đơn đặt chỗ đã được xác nhận')),
              f'{label}: the confirmation email still arrives')
    return order_id, leg['id']


def wait_for_mail(address, predicate, seconds=45):
    return c.wait_for(lambda: any(predicate(m) for m in mails(address)), seconds, 1)


def order_sql(statement):
    return c.sql('checkinn_order', statement)


def start_in_window(leg_id, extra=''):
    order_sql(f"UPDATE order_legs SET service_starts_at = now() + interval '23 hours'{extra} WHERE id = '{leg_id}'")


def leg_row(leg_id):
    return order_sql("SELECT coalesce(reminder_queued_at IS NOT NULL, false), coalesce(reminder_skip_reason, '') "
                     f"FROM order_legs WHERE id = '{leg_id}'")


def wait_marked(leg_id, seconds=60):
    return c.wait_for(lambda: leg_row(leg_id).startswith('t'), seconds, 2)


def outbox_count(leg_id):
    return int(order_sql("SELECT count(*) FROM order_event_outbox WHERE routing_key = 'order.leg.reminder' "
                         f"AND payload #>> '{{leg,legId}}' = '{leg_id}'") or 0)


def reminded(env, state):
    check, label = env.check, 'reminded'
    address = f'reminder-{uuid.uuid4().hex[:8]}@example.invalid'
    state['address'] = address
    order_id, leg_id = confirmed_order(env, 'A01', label, address)
    order_sql(f"UPDATE order_transitions SET occurred_at = now() - interval '2 days' WHERE order_id = '{order_id}' "
              f"AND entity = 'ORDER' AND to_state IN ({CONFIRMED})")
    start_in_window(leg_id)
    check(wait_marked(leg_id), f'{label}: the job marks the leg')
    check(leg_row(leg_id) == 't|', f'{label}: queued without a skip reason')
    check(wait_for_mail(address, lambda m: m['Subject'].startswith(REMINDER_SUBJECT)), f'{label}: the reminder email arrives')
    state['leg'] = leg_id
    check(len(reminders(address)) == 1, f'{label}: exactly one reminder email')


def late_confirmation(env, state):
    check, label = env.check, 'late-confirmation'
    address = f'reminder-{uuid.uuid4().hex[:8]}@example.invalid'
    _, leg_id = confirmed_order(env, 'A02', label, address)
    start_in_window(leg_id)
    check(wait_marked(leg_id), f'{label}: the job marks the leg')
    check(leg_row(leg_id) == 't|LATE_CONFIRMATION', f'{label}: skipped as LATE_CONFIRMATION')
    time.sleep(8)
    check(reminders(address) == [] and outbox_count(leg_id) == 0, f'{label}: no reminder email and no outbox entry')


def cancelled_leg(env, state):
    check, label = env.check, 'cancelled-leg'
    address = f'reminder-{uuid.uuid4().hex[:8]}@example.invalid'
    order_id, leg_id = confirmed_order(env, 'A03', label, address)
    order_sql(f"UPDATE order_transitions SET occurred_at = now() - interval '2 days' WHERE order_id = '{order_id}' "
              f"AND entity = 'ORDER' AND to_state IN ({CONFIRMED})")
    start_in_window(leg_id, ", state = 'CANCELLED'")
    time.sleep(15)
    check(leg_row(leg_id) == 'f|', f'{label}: the cancelled leg is never claimed')
    check(reminders(address) == [] and outbox_count(leg_id) == 0, f'{label}: no reminder email')


def job_twice(env, state):
    check, label = env.check, 'job-twice'
    check('leg' in state, f'{label}: needs the reminded scenario')
    time.sleep(16)
    check(len(reminders(state['address'])) == 1 and outbox_count(state['leg']) == 1,
          f'{label}: still one reminder email and one outbox entry after further job runs')


def main():
    env = s.Env()
    env.require_payments()
    state, results = {}, {}
    scenarios = [('reminded', reminded), ('late-confirmation', late_confirmation),
                 ('cancelled-leg', cancelled_leg), ('job-twice', job_twice)]
    try:
        s.setup_fixtures(env)
        for name, runner in scenarios:
            try:
                runner(env, state)
                results[name] = 'PASS'
            except AssertionError:
                results[name] = 'FAIL'
            except Exception as error:
                results[name] = 'ERROR'
                print(json.dumps({'scenario': name, 'result': 'ERROR', 'error': type(error).__name__}), flush=True)
            print(json.dumps({'scenario': name, 'result': results[name]}), flush=True)
    finally:
        s.teardown_fixtures(env)
    print(json.dumps({'summary': results, 'checksPassed': env.check.passed}), flush=True)
    sys.exit(0 if all(r == 'PASS' for r in results.values()) else 1)


if __name__ == '__main__':
    main()
