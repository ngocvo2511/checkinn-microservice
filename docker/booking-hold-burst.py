"""Hot-room-type k6 burst through the -Test gateway: many guests book the same room type in the same instant.

Every burst gets a fresh synthetic room type with --free-rooms rooms and one account per request. After it, the
bookings are compared with the room capacity and with hotel-service's counters. Hikari connections of
booking-service are sampled from /actuator/prometheus meanwhile. Tokens are passed to k6 through the environment
and never printed. Needs the test-stack lease and the grafana/k6 image.

    python -X utf8 docker/booking-hold-burst.py --attempts 100 --free-rooms 1 --lock on --repeat 3

--lock off and --lock both recreate booking-service with HOLD_ADMISSION_ENABLED=false and restore the defaults
afterwards; --lock on leaves the running container alone. Exit code 1 means a wrong number of rooms was sold, a
server error, or lost inventory. A missed p95 target is reported, not treated as a failure.
"""
import argparse
import datetime
import json
import os
import subprocess
import threading
import time
import uuid

import load_test_common as common

h = common.h
P95_TARGET_MS = 2000


def recreate_booking(lock_enabled):
    environment = dict(os.environ, HOLD_ADMISSION_ENABLED='true' if lock_enabled else 'false',
                       TEST_BOOKING_INSTANCES=str(len(common.containers('booking-service'))))
    subprocess.run(h.COMPOSE + ['up', '-d', '--no-deps', '--force-recreate', 'booking-service'], env=environment,
                   check=True, capture_output=True, timeout=300)
    common.wait_healthy('booking-service')
    common.require_test_stack('booking-service')


class HikariSampler(threading.Thread):
    def __init__(self):
        super().__init__(daemon=True)
        self.stop = threading.Event()
        self.active, self.pending = [], []

    def run(self):
        while not self.stop.is_set():
            sample = common.hikari('booking-service', 8084)
            if sample:
                self.active.append(sample[0])
                self.pending.append(sample[1])
            # Each sample costs CPU inside the container being measured.
            self.stop.wait(1)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--attempts', type=int, default=50)
    parser.add_argument('--free-rooms', type=int, default=3)
    parser.add_argument('--lock', choices=['on', 'off', 'both'], default='both')
    parser.add_argument('--repeat', type=int, default=1, help='measured bursts per lock setting')
    parser.add_argument('--no-warmup', action='store_true', help='skip the unmeasured burst that warms the JVMs')
    args = parser.parse_args()
    if not 1 <= args.attempts <= 300 or args.free_rooms < 1 or args.repeat < 1:
        parser.error('use 1-300 attempts, at least 1 free room and at least 1 repeat')
    common.require_test_stack('booking-service', 'hotel-service', 'revenue-service', 'user-service')
    settings = common.service_environment('booking-service')
    key = settings['SECRET_KEY']
    if args.lock != 'off' and settings.get('HOLD_ADMISSION_ENABLED', 'true') != 'true':
        raise SystemExit('NEEDS_ENVIRONMENT: booking-service runs with HOLD_ADMISSION_ENABLED=false')
    print(json.dumps({'hold_admission_wait': settings.get('HOLD_ADMISSION_WAIT', '2s'),
                      'services': {service: common.running_settings(service)
                                   for service in ('booking-service', 'hotel-service')}}), flush=True)
    owner = str(uuid.uuid4())
    hotels, results = [], []
    expected = min(args.attempts, args.free_rooms)
    arrival = datetime.date.today() + datetime.timedelta(days=40)
    departure = arrival + datetime.timedelta(days=1)

    def burst(lock_enabled, measured=True):
        room = common.add_room(hotels[0], owner, args.free_rooms)
        tokens = [h.token(key, str(uuid.uuid4()), 'CUSTOMER') for _ in range(args.attempts)]
        sampler = HikariSampler()
        guard = common.SleepGuard()
        before = common.usage('booking-service', 8084)
        admitted = common.admission()
        sampler.start()
        try:
            _, metrics, _ = common.run_k6('booking-hold-concurrency.k6.js', {
                'BURST': 'true', 'ATTEMPTS': args.attempts, 'EXPECTED_SUCCESSES': args.free_rooms, 'HOTEL_ID': hotels[0],
                'ROOM_TYPE_ID': room, 'CHECK_IN_DATE': arrival.isoformat(), 'CHECK_OUT_DATE': departure.isoformat()}, tokens, timeout=180)
            time.sleep(0.5)
        finally:
            sampler.stop.set()
            sampler.join(10)
        guard.check()
        instances = common.usage_since('booking-service', 8084, before)
        admission = {result: value - admitted.get(result, 0) for result, value in common.admission().items()}
        count = lambda name: int(metrics.get(name, {}).get('count', 0))
        duration = metrics['http_req_duration']
        stock = common.reconcile([room])
        created, conflicts, busy = count('successful_bookings'), count('inventory_conflicts'), count('inventory_busy')
        row = {'lock': 'on' if lock_enabled else 'off', 'measured': measured, 'attempts': args.attempts, 'free_rooms': args.free_rooms,
               'created': created, 'conflict_409': conflicts, 'busy_429': busy, 'server_errors': count('server_errors'),
               'other_errors': args.attempts - created - conflicts - busy - count('server_errors'),
               'p50_ms': round(duration['med']), 'p95_ms': round(duration['p(95)']), 'p99_ms': round(duration['p(99)']),
               'max_ms': round(duration['max']), 'requests_per_s': round(metrics['http_reqs']['rate'], 1),
               'p95_target': 'MET' if duration['p(95)'] <= P95_TARGET_MS else 'MISSED',
               'hikari_active_max': max(sampler.active, default=None), 'hikari_pending_max': max(sampler.pending, default=None),
               'booking_instances': instances, 'admission': admission, **stock}
        row['correct'] = (created == stock['booking_rows'] == stock['active_room_nights'] == expected and not row['server_errors']
                          and not row['other_errors'] and not stock['overbooked_room_nights'] and not stock['bookings_without_inventory'])
        print(json.dumps(row), flush=True)
        results.append(row)

    def series(lock_enabled):
        if not args.no_warmup:
            burst(lock_enabled, measured=False)
        for _ in range(args.repeat):
            burst(lock_enabled)

    recreated = False
    try:
        hotels.append(common.add_hotel(owner))
        if args.lock != 'off':
            series(True)
        if args.lock != 'on':
            recreated = True
            recreate_booking(lock_enabled=False)
            time.sleep(35)  # the gateway's discovery cache must pick up the recreated instance
            series(False)
    finally:
        if recreated:
            recreate_booking(lock_enabled=True)
        cleaned = common.remove_fixtures(hotels, owner)
        print(json.dumps({'case': 'synthetic burst fixture cleanup', 'result': 'PASS' if cleaned else 'FAIL'}))
    if not all(row['correct'] for row in results):
        raise SystemExit('Burst expectations not met')


if __name__ == '__main__':
    main()
