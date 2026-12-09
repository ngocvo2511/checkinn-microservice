"""Review loyalty rewards against the checkinn-test overlay only; synthetic users, bookings and reviews.

Needs the App scope up (gateway, regulations, user, hotel, booking services) with the review-reward
migrations applied (docker/migrate-test-canonical.py). Sets REVIEW_REWARD_POINTS to --reward for the run
and restores the previous value at the end. Never prints tokens, identifiers or response bodies.
"""
import argparse
import importlib.util
import json
from pathlib import Path
import time
import urllib.error
import urllib.request
import uuid

spec = importlib.util.spec_from_file_location('booking_security', Path(__file__).with_name('booking-security-smoke.py'))
h = importlib.util.module_from_spec(spec)
spec.loader.exec_module(h)

GATEWAY = 'http://localhost:8080'
REGULATION = 'REVIEW_REWARD_POINTS'


class Env:
    def __init__(self, args):
        self.args = args
        for service in ['hotel-service', 'user-service', 'regulations-service', 'booking-service']:
            h.verify_running_clone(service)
        config = json.loads(h.run(h.COMPOSE + ['config', '--format', 'json']))
        if config.get('name') != 'checkinn-test':
            raise RuntimeError('Refusing to run outside the checkinn-test project')
        for service in ['hotel-service', 'user-service']:
            if config['services'][service]['environment']['SPRING_DATASOURCE_URL'].split('/')[2] != 'postgres-test:5432':
                raise RuntimeError('Refusing to run outside the test database')
        self.key = config['services']['hotel-service']['environment']['SECRET_KEY']
        self.hotel = str(uuid.UUID(h.sql('checkinn_hotel', 'SELECT id FROM hotels LIMIT 1')))
        self.admin = str(uuid.uuid4())
        self.failures = 0

    def check(self, scenario, name, actual, expected=True):
        passed = actual == expected
        self.failures += not passed
        print(json.dumps({'scenario': scenario, 'case': name, 'expected': expected, 'actual': actual,
                          'result': 'PASS' if passed else 'FAIL'}), flush=True)

    def gateway(self, method, path, role, subject, body=None):
        request = urllib.request.Request(GATEWAY + path, method=method,
                                         data=None if body is None else json.dumps(body).encode(),
                                         headers={'Authorization': 'Bearer ' + h.token(self.key, subject, role),
                                                  'Content-Type': 'application/json'})
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                text = response.read().decode()
                return response.status, json.loads(text) if text else None
        except urllib.error.HTTPError as error:
            error.close()
            return error.code, None

    def points(self, user):
        row = h.sql('checkinn_user', "SELECT total_points, used_points, available_points FROM loyalty_points WHERE user_id='" + user + "'")
        return tuple(int(value) for value in row.split('|')) if row else (0, 0, 0)

    def spend(self, user, booking, points):
        credential = h.token(self.key, 'booking-service', 'BOOKING_SERVICE')
        raw = h.run(h.COMPOSE + ['exec', '-T', 'user-service', 'curl', '-sS', '--max-time', '20', '-X', 'POST',
                                 '-H', '@-', '-H', 'Content-Type: application/json', '-o', '/dev/null', '-w', '%{http_code}',
                                 '--data', json.dumps({'userId': user, 'bookingId': booking, 'pointsToUse': points}),
                                 'http://localhost:8082/api/loyalty-points/use'], 'Authorization: Bearer ' + credential + '\n')
        return int(raw)

    def regulation(self):
        status, body = self.gateway('GET', '/api/regulations/' + REGULATION, 'ADMIN', self.admin)
        return body if status == 200 else None

    def set_regulation(self, value, previous):
        current = self.regulation()
        body = {'regulationKey': REGULATION, 'name': (previous or {}).get('name', 'Review Reward Points'),
                'value': str(value), 'description': (previous or {}).get('description', 'Loyalty points granted for a published review; 0 means off.'),
                'active': True, 'version': current['version'] if current else 1}
        status, _ = self.gateway('PUT', '/api/regulations/' + REGULATION, 'ADMIN', self.admin, body)
        if status != 200:
            raise RuntimeError('Regulation update failed with HTTP ' + str(status))

    def reward_value(self):
        raw = h.run(h.COMPOSE + ['exec', '-T', 'user-service', 'curl', '-fsS', '--max-time', '10',
                                 'http://regulations-service:8091/api/regulations/typed/review-reward'])
        return int(json.loads(raw)['points'])

    def wait(self, condition, seconds):
        deadline = time.time() + seconds
        while time.time() < deadline:
            if condition():
                return True
            time.sleep(2)
        return condition()


class Guest:
    def __init__(self, env):
        self.env = env
        self.user = str(uuid.uuid4())
        self.booking = str(uuid.uuid4())
        self.review = None
        self.reviews = []
        if h.sql('checkinn_booking', "SELECT count(*) FROM bookings WHERE id='" + self.booking + "'") != '0':
            raise RuntimeError('Refusing existing fixture')
        h.sql('checkinn_booking', "INSERT INTO bookings(id,user_id,hotel_id,hotel_name,check_in_date,check_out_date,adults,children,status,total_amount,paid_amount,contact_name,contact_email,contact_phone,created_at,updated_at) VALUES ('"
              + self.booking + "','" + self.user + "','" + env.hotel + "','Synthetic review reward hotel',current_date-2,current_date-1,1,0,'CHECKED_OUT',1000000,1000000,'Synthetic guest','review-reward@example.invalid','0000000000',now(),now())")

    def write_review(self):
        body = {'hotelId': self.env.hotel, 'rating': 8, 'title': 'Synthetic review', 'content': 'Synthetic review reward regression',
                'bookingId': self.booking}
        status, data = self.env.gateway('POST', '/api/v1/reviews', 'CUSTOMER', self.user, body)
        if status != 201:
            raise RuntimeError('Review creation failed with HTTP ' + str(status))
        self.review = str(uuid.UUID(data['id']))
        self.reviews.append(self.review)
        return self.review

    def delete_review(self):
        status, _ = self.env.gateway('DELETE', '/api/v1/reviews/' + self.review, 'CUSTOMER', self.user)
        return status

    def task(self, kind, review=None):
        row = h.sql('checkinn_hotel', "SELECT status, coalesce(outcome,''), attempts FROM review_reward_tasks WHERE review_id='"
                    + (review or self.review) + "' AND kind='" + kind + "'")
        if not row:
            return None
        status, outcome, attempts = row.split('|')
        return status, outcome, int(attempts)

    def wait_task(self, kind, seconds, review=None):
        self.env.wait(lambda: (self.task(kind, review) or ('',))[0] == 'DONE', seconds)
        return self.task(kind, review)

    def receipts(self, command_type):
        return int(h.sql('checkinn_user', "SELECT count(*) FROM loyalty_commands WHERE booking_id='" + self.booking
                         + "' AND command_type='" + command_type + "' AND user_id='" + self.user + "'"))

    def cleanup(self):
        h.sql('checkinn_hotel', "DELETE FROM review_reward_tasks WHERE guest_id='" + self.user
              + "'; DELETE FROM hotel_reviews WHERE guest_id='" + self.user + "'")
        h.sql('checkinn_booking', "DELETE FROM bookings WHERE id='" + self.booking + "' AND user_id='" + self.user + "'")
        h.sql('checkinn_user', "DELETE FROM loyalty_commands WHERE user_id='" + self.user
              + "'; DELETE FROM points_transactions WHERE user_id='" + self.user
              + "'; DELETE FROM loyalty_points WHERE user_id='" + self.user + "'")


def scenario(env, name, body):
    guest = Guest(env)
    try:
        body(guest)
    finally:
        guest.cleanup()
    env.check(name, 'fixture cleanup', int(h.sql('checkinn_user', "SELECT count(*) FROM loyalty_points WHERE user_id='" + guest.user + "'")), 0)


def grant_on_review(env, reward):
    def run(guest):
        name = 'a grant'
        guest.write_review()
        task = guest.wait_task('GRANT', env.args.timeout)
        env.check(name, 'grant task done with GRANTED', task and task[:2], ('DONE', 'GRANTED'))
        env.check(name, 'points increase by the reward', env.points(guest.user), (reward, 0, reward))
        env.check(name, 'one REVIEW receipt', guest.receipts('REVIEW'), 1)
    return run


def replay(env, reward):
    def run(guest):
        name = 'b replay'
        guest.write_review()
        guest.wait_task('GRANT', env.args.timeout)
        h.sql('checkinn_hotel', "UPDATE review_reward_tasks SET status='PENDING', outcome=NULL, next_attempt_at=now() WHERE review_id='"
              + guest.review + "' AND kind='GRANT'")
        task = guest.wait_task('GRANT', env.args.timeout)
        env.check(name, 'replayed task finishes with ALREADY_GRANTED', task and task[:2], ('DONE', 'ALREADY_GRANTED'))
        env.check(name, 'points not granted twice', env.points(guest.user), (reward, 0, reward))
        env.check(name, 'still one REVIEW receipt', guest.receipts('REVIEW'), 1)
        env.check(name, 'one REVIEW_REWARD ledger row', int(h.sql('checkinn_user', "SELECT count(*) FROM points_transactions WHERE user_id='"
                  + guest.user + "' AND transaction_type='REVIEW_REWARD'")), 1)
    return run


def delete_revokes(env, reward):
    def run(guest):
        name = 'c delete'
        guest.write_review()
        guest.wait_task('GRANT', env.args.timeout)
        env.check(name, 'review deleted', guest.delete_review(), 204)
        task = guest.wait_task('REVOKE', env.args.timeout)
        env.check(name, 'revoke task done with REVOKED', task and task[:2], ('DONE', 'REVOKED'))
        env.check(name, 'points revoked', env.points(guest.user), (0, 0, 0))
        env.check(name, 'one REVIEW_REVOKE receipt', guest.receipts('REVIEW_REVOKE'), 1)
    return run


def spend_then_delete(env, reward):
    spent = max(1, reward - 5)

    def run(guest):
        name = 'd debt'
        guest.write_review()
        guest.wait_task('GRANT', env.args.timeout)
        env.check(name, 'points spent on another booking', env.spend(guest.user, str(uuid.uuid4()), spent), 200)
        env.check(name, 'balance before delete', env.points(guest.user), (reward, spent, reward - spent))
        guest.delete_review()
        guest.wait_task('REVOKE', env.args.timeout)
        env.check(name, 'available balance is negative', env.points(guest.user), (0, spent, -spent))
    return run


def rewrite_blocked(env, reward):
    def run(guest):
        name = 'e rewrite'
        guest.write_review()
        guest.wait_task('GRANT', env.args.timeout)
        guest.delete_review()
        guest.wait_task('REVOKE', env.args.timeout)
        second = guest.write_review()
        task = guest.wait_task('GRANT', env.args.timeout, second)
        env.check(name, 'rewrite grant ends BLOCKED_BY_REVOCATION', task and task[:2], ('DONE', 'BLOCKED_BY_REVOCATION'))
        env.check(name, 'no new points', env.points(guest.user), (0, 0, 0))
        env.check(name, 'no second REVIEW receipt', guest.receipts('REVIEW'), 1)
    return run


def user_service_outage(env, reward):
    def run(guest):
        name = 'f outage'
        started = False
        try:
            h.run(h.COMPOSE + ['stop', 'user-service'])
            guest.write_review()
            env.wait(lambda: (guest.task('GRANT') or ('', '', 0))[2] >= 1, 60)
            task = guest.task('GRANT')
            env.check(name, 'review published and grant stays PENDING while user-service is down', task and task[0], 'PENDING')
            h.run(h.COMPOSE + ['start', 'user-service'])
            started = True
            task = guest.wait_task('GRANT', env.args.outage_timeout)
            env.check(name, 'grant done after restart', task and task[:2], ('DONE', 'GRANTED'))
            env.check(name, 'points granted after restart', env.points(guest.user), (reward, 0, reward))
        finally:
            if not started:
                h.run(h.COMPOSE + ['start', 'user-service'])
    return run


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--reward', type=int, default=20, help='REVIEW_REWARD_POINTS during the run')
    parser.add_argument('--timeout', type=int, default=90, help='seconds to wait for a task in a healthy stack')
    parser.add_argument('--outage-timeout', type=int, default=300, help='seconds to wait for the grant after user-service restarts (retry backoff)')
    parser.add_argument('--skip-outage', action='store_true', help='skip the scenario that stops and starts user-service')
    args = parser.parse_args()
    if args.reward < 6:
        raise RuntimeError('--reward must be at least 6')
    env = Env(args)
    previous = env.regulation()
    try:
        env.set_regulation(args.reward, previous)
        env.check('setup', 'regulation read back', env.wait(lambda: env.reward_value() == args.reward, 20), True)
        scenarios = [grant_on_review, replay, delete_revokes, spend_then_delete, rewrite_blocked]
        if not args.skip_outage:
            scenarios.append(user_service_outage)
        for build in scenarios:
            try:
                scenario(env, build.__name__, build(env, args.reward))
            except Exception as error:
                env.failures += 1
                print(json.dumps({'scenario': build.__name__, 'result': 'ERROR', 'type': type(error).__name__}), flush=True)
    finally:
        if previous is not None:
            env.set_regulation(previous['value'], previous)
            if not previous.get('active', True):
                current = env.regulation()
                env.gateway('PUT', '/api/regulations/' + REGULATION, 'ADMIN', env.admin,
                            {'regulationKey': REGULATION, 'name': current['name'], 'value': current['value'],
                             'description': current.get('description'), 'active': False, 'version': current['version']})
        else:
            env.set_regulation(0, None)
    return 1 if env.failures else 0


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except Exception as error:
        print(json.dumps({'result': 'ERROR', 'type': type(error).__name__}))
        raise SystemExit(1)
