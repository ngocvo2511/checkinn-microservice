"""Mixed guest load through the -Test gateway with 50, 100 and 200 virtual users (performance/mixed-load.k6.js).

Each run creates synthetic hotels, gives every virtual user its own account, sends search, hotel detail, reviews,
availability, booking and pay-at-hotel requests, then compares the databases with what k6 was told. Tokens are minted
in memory, because the gateway accepts about 10 logins a minute per address. The catalog that is searched is the one
of hotel-seed.py. 409 and 429 answers to a booking are refusals, not technical errors.

    python -X utf8 docker/load-test.py                          # 50, 100, 200 users, 3 minutes each
    python -X utf8 docker/load-test.py --users 100 --repeat 3
    python -X utf8 docker/load-test.py --users 5 --warmup 5 --duration 20   # checks the setup only

All instances of hotel-service and booking-service are measured together; performance/README.md tells how to start several.

Each invocation writes one file in performance/results/. Exit code 1 means over-booked or lost inventory, or an acknowledged
booking missing from the database. A missed target is reported, not treated as a failure. Needs the test-stack lease and
the grafana/k6 image.
"""
import argparse
import datetime
import json
import os
import subprocess
import threading
import time
import urllib.parse
import urllib.request
import uuid

import load_test_common as common

h = common.h
RESULTS = common.ROOT.parent / 'performance' / 'results'
ENDPOINTS = ['search', 'detail', 'reviews', 'availability', 'booking', 'payment']
SAMPLED = {'booking-service': 8084, 'hotel-service': 8083}
CONTAINERS = ['api-gateway', 'hotel-service', 'booking-service', 'user-service', 'postgres-test']
HOTELS, ROOMS_PER_HOTEL, ROOMS_PER_TYPE = 8, 5, 1000
MIN_CATALOG = 100
# Targets of the thesis outline; 50 and 200 users are only recorded.
TARGET_USERS = 100
TARGETS = {'requests_per_s': (50, 'min'), 'p95_ms': (1000, 'max'), 'p99_ms': (2000, 'max'), 'technical_error_pct': (1, 'max')}


def account_token(key, seconds):
    now = int(time.time())
    payload = {'sub': str(uuid.uuid4()), 'role': 'CUSTOMER', 'iat': now, 'exp': now + seconds}
    data = h.encode(b'{"alg":"HS256","typ":"JWT"}') + b'.' + h.encode(json.dumps(payload).encode())
    return (data + b'.' + h.encode(h.hmac.new(key.encode(), data, h.hashlib.sha256).digest())).decode()


class ResourceSampler(threading.Thread):
    """Peak CPU and memory of the services on the request path, and peak use of the connection pools.

    CPU and connections are added up over the instances of a service; memory is that of the fullest instance.
    """

    def __init__(self):
        super().__init__(daemon=True)
        self.stop = threading.Event()
        self.names = {container[:12]: service for service in CONTAINERS for container in common.containers(service)}
        self.peaks = {}

    def peak(self, service, name, value):
        entry = self.peaks.setdefault(service, {})
        entry[name] = max(entry.get(name, 0), value)

    def run(self):
        while not self.stop.is_set():
            for service, port in SAMPLED.items():
                sample = common.hikari(service, port)
                if sample:
                    self.peak(service, 'pool_active', sample[0])
                    self.peak(service, 'pool_pending', sample[1])
            try:
                lines = h.run(['docker', 'stats', '--no-stream', '--format', '{{.ID}}|{{.CPUPerc}}|{{.MemPerc}}', *self.names])
            except (RuntimeError, subprocess.TimeoutExpired):
                continue
            cpu_by_service = {}
            for line in lines.splitlines():
                container, cpu, memory = line.split('|')
                service = self.names[container[:12]]
                cpu_by_service[service] = cpu_by_service.get(service, 0) + float(cpu.rstrip('%'))
                self.peak(service, 'memory_pct', float(memory.rstrip('%')))
            for service, cpu in cpu_by_service.items():
                self.peak(service, 'cpu_pct', round(cpu, 2))
            self.stop.wait(2)


def catalog():
    approved = "approved_status='APPROVED' AND is_active AND name NOT LIKE 'load-fixture-%'"
    hotels = int(h.sql('checkinn_hotel', 'SELECT count(*) FROM hotels WHERE ' + approved))
    cities = common.uuids(h.sql('checkinn_hotel', 'SELECT city_id FROM hotels WHERE ' + approved
                                + ' GROUP BY city_id HAVING count(*)>=10 ORDER BY count(*) DESC,city_id LIMIT 5'))
    if hotels < MIN_CATALOG or not cities:
        raise SystemExit('NEEDS_ENVIRONMENT: only ' + str(hotels) + ' public hotels; run docker/hotel-seed.py first')
    return {'public_hotels': hotels, 'reviews': int(h.sql('checkinn_hotel', 'SELECT count(*) FROM hotel_reviews'))}, cities


def describe_environment(args, data):
    services = {service: common.running_settings(service) for service in CONTAINERS}
    booking = common.service_environment('booking-service')
    commit = subprocess.run(['git', '-C', str(common.ROOT), 'rev-parse', '--short', 'HEAD'], capture_output=True, text=True)
    return {'started_at': datetime.datetime.now().astimezone().isoformat(timespec='seconds'), 'commit': commit.stdout.strip(),
            'host_cpus': os.cpu_count(), 'host_memory_gb': round(os.sysconf('SC_PAGE_SIZE') * os.sysconf('SC_PHYS_PAGES') / 2 ** 30, 1)
            if hasattr(os, 'sysconf') else None, 'services': services, 'catalog': data,
            'hold_admission': {name: booking.get('HOLD_ADMISSION_' + name) for name in ('ENABLED', 'WAIT')},
            'warmup_s': args.warmup, 'duration_s': args.duration, 'think_s': [args.think_min, args.think_max]}


def remove_mail():
    request = urllib.request.Request('http://127.0.0.1:8025/api/v1/search?query=' + urllib.parse.quote('to:loadtest.invalid'), method='DELETE')
    try:
        with urllib.request.urlopen(request, timeout=30):
            pass
    except OSError:
        print(json.dumps({'case': 'Mailpit cleanup', 'result': 'SKIPPED'}), flush=True)


def measure(args, users, key, cities):
    owner = str(uuid.uuid4())
    hotels, rooms = [], []
    today = datetime.date.today()
    seconds = args.warmup + args.duration
    try:
        for _ in range(HOTELS):
            hotels.append(common.add_hotel(owner))
            rooms += [(hotels[-1], common.add_room(hotels[-1], owner, ROOMS_PER_TYPE)) for _ in range(ROOMS_PER_HOTEL)]
        sampler = ResourceSampler()
        guard = common.SleepGuard()
        before = {service: common.usage(service, port) for service, port in SAMPLED.items()}
        sampler.start()
        try:
            code, metrics, log = common.run_k6('mixed-load.k6.js', {
                'VUS': users, 'WARMUP_SECONDS': args.warmup, 'STEADY_SECONDS': args.duration,
                'THINK_MIN_SECONDS': args.think_min, 'THINK_MAX_SECONDS': args.think_max, 'CITY_IDS': ','.join(cities),
                'ROOMS': ','.join(hotel + ':' + room for hotel, room in rooms),
                'ARRIVALS': ','.join((today + datetime.timedelta(days=day)).isoformat() for day in range(30, 40))},
                [account_token(key, seconds + 300) for _ in range(users)], timeout=seconds + 120)
        finally:
            sampler.stop.set()
            sampler.join(30)
        guard.check()
        instances = {service: common.usage_since(service, port, before[service]) for service, port in SAMPLED.items()}
        settled = common.settle(hotels)
        stock = common.reconcile([room for _, room in rooms])
    finally:
        cleaned = common.remove_fixtures(hotels, owner)
        remove_mail()

    count = lambda name: int(metrics.get(name, {}).get('count', 0))
    requests, errors = count('steady_requests'), count('technical_errors')
    if code or not requests:
        raise RuntimeError('k6 measured nothing: ' + ' '.join(log[-5:])[-1500:])
    timing = lambda name: {label: round(metrics[name][stat]) for label, stat in
                           (('p50_ms', 'med'), ('p95_ms', 'p(95)'), ('p99_ms', 'p(99)'), ('max_ms', 'max'))}
    row = {'users': users, 'requests': requests, 'requests_per_s': round(requests / args.duration, 1), **timing('latency_all'),
           'technical_errors': errors, 'technical_error_pct': round(100 * errors / requests, 3),
           'errors': {name: count('errors_' + name) for name in ('timeout', '5xx', '4xx')},
           'refused': {'409': count('conflicts_409'), '429': count('busy_429')},
           'endpoints': {name: {'requests': count('latency_' + name), **timing('latency_' + name)}
                         for name in ENDPOINTS if count('latency_' + name)},
           'bookings_acknowledged': count('bookings_acknowledged'), **stock, 'settled': settled, 'cleanup': cleaned,
           'peaks': sampler.peaks, 'instances': instances}
    # More rows than answers is normal after a timeout: the booking was committed but k6 never heard.
    row['correct'] = (not stock['overbooked_room_nights'] and not stock['bookings_without_inventory']
                      and stock['booking_rows'] >= row['bookings_acknowledged'])
    if users == TARGET_USERS:
        row['targets'] = {name: 'MET' if (row[name] >= limit if kind == 'min' else row[name] <= limit) else 'MISSED'
                          for name, (limit, kind) in TARGETS.items()}
    return row


def print_table(rows):
    print('\n| Users | Requests/s | p50 | p95 | p99 | Technical errors | 409 / 429 | Bookings | Over-booked | Targets |\n'
          '| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |')
    for row in rows:
        missed = [name for name, result in row.get('targets', {}).items() if result == 'MISSED']
        targets = '-' if 'targets' not in row else 'missed: ' + ', '.join(missed) if missed else 'met'
        print(f"| {row['users']} | {row['requests_per_s']} | {row['p50_ms']} ms | {row['p95_ms']} ms | {row['p99_ms']} ms "
              f"| {row['technical_errors']} ({row['technical_error_pct']}%) | {row['refused']['409']} / {row['refused']['429']} "
              f"| {row['booking_rows']} | {row['overbooked_room_nights']} | {targets} |")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--users', type=int, nargs='+', default=[50, 100, 200])
    parser.add_argument('--repeat', type=int, default=1)
    parser.add_argument('--warmup', type=int, default=30, help='seconds that are not measured')
    parser.add_argument('--duration', type=int, default=180, help='measured seconds')
    parser.add_argument('--cooldown', type=int, default=30, help='seconds between runs')
    parser.add_argument('--think-min', type=float, default=0.5)
    parser.add_argument('--think-max', type=float, default=1.5)
    args = parser.parse_args()
    if min(args.users) < 1 or max(args.users) > 300 or args.repeat < 1 or args.warmup < 0 or args.duration < 1:
        parser.error('use 1-300 users, at least 1 repeat and a positive duration')
    if not 0 <= args.think_min <= args.think_max:
        parser.error('--think-min must not exceed --think-max')
    if args.warmup + args.duration > 600:
        parser.error('warm-up plus duration must stay under 10 minutes: holds expire after 15 and the final check needs them')
    common.require_test_stack('booking-service', 'hotel-service', 'revenue-service', 'user-service')
    if common.service_environment('notification-service').get('SPRING_MAIL_HOST') != 'mailpit':
        raise SystemExit('NEEDS_ENVIRONMENT: notification-service does not send to Mailpit')
    key = common.service_environment('booking-service')['SECRET_KEY']
    data, cities = catalog()
    report = {'environment': describe_environment(args, data), 'runs': []}
    RESULTS.mkdir(exist_ok=True)
    path = RESULTS / ('load-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S') + '.json')
    plan = [users for users in args.users for _ in range(args.repeat)]
    for index, users in enumerate(plan):
        if index:
            time.sleep(args.cooldown)
        row = measure(args, users, key, cities)
        report['runs'].append(row)
        path.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
        print(json.dumps(row), flush=True)
    print_table(report['runs'])
    print('\nSaved to ' + str(path))
    if not all(row['correct'] and row['cleanup'] for row in report['runs']):
        raise SystemExit('Inventory check or cleanup failed')


if __name__ == '__main__':
    main()
