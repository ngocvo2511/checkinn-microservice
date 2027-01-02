"""Fixtures and helpers shared by load-test.py and booking-hold-burst.py. Test overlay (checkinn-test) only.

Bookings are written only to synthetic hotels, which are deleted afterwards with everything attached to them.
"""
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import uuid

ROOT = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location('h', ROOT / 'booking-security-smoke.py')
h = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(h)

K6_IMAGE = 'grafana/k6:latest'
GATEWAY = 'http://127.0.0.1:8080'
HTTP_COUNT = re.compile(r'^http_server_requests_seconds_count(\{.*\}) ([0-9.eE+]+)$', re.M)
ADMISSION = re.compile(r'^booking_hold_admission_total\{[^}]*result="(\w+)"[^}]*\} ([0-9.eE+]+)$', re.M)
HIKARI = re.compile(r'^hikaricp_connections_(active|pending)\{[^}]*\} ([0-9.]+)$', re.M)
INACTIVE = "('CANCELLED','NO_SHOW')"


def require_test_stack(*services):
    """Refuses to send load anywhere but the test gateway: the Supabase stack publishes the same port 8080."""
    on_port = h.run(['docker', 'ps', '-q', '--filter', 'publish=8080']).split()
    own = h.run(['docker', 'ps', '-q', '--filter', 'publish=8080', '--filter',
                 'label=com.docker.compose.project=checkinn-test']).split()
    if not own or on_port != own:
        raise SystemExit('NEEDS_ENVIRONMENT: port 8080 is not served by the checkinn-test gateway; nothing was sent')
    for service in services:
        url = 'jdbc:postgresql://postgres-test:5432/checkinn_' + service.removesuffix('-service')
        if service_environment(service).get('SPRING_DATASOURCE_URL') != url:
            raise SystemExit('NEEDS_ENVIRONMENT: ' + service + ' is not using the isolated clone; nothing was sent')


def containers(service):
    """Every running instance of a service."""
    found = h.run(h.COMPOSE + ['ps', '-q', service]).split()
    if not found:
        raise SystemExit('NEEDS_ENVIRONMENT: ' + service + ' is not running')
    return sorted(found)


def inspect(container, field):
    return json.loads(h.run(['docker', 'inspect', '--format', '{{json .' + field + '}}', container]))


def same_for_all(service, read):
    """Instances that differ would make one measurement describe two configurations."""
    values = [read(container) for container in containers(service)]
    if any(value != values[0] for value in values):
        raise SystemExit('NEEDS_ENVIRONMENT: the instances of ' + service + ' do not run with the same settings')
    return values[0]


def service_environment(service):
    return same_for_all(service, lambda container: dict(entry.split('=', 1) for entry in inspect(container, 'Config.Env')))


def running_settings(service):
    """What the containers really run with; the commit alone does not identify an image or a shell override."""
    cpus, memory = same_for_all(service, lambda container: (inspect(container, 'HostConfig.NanoCpus'), inspect(container, 'HostConfig.Memory')))
    environment = service_environment(service)
    return {'instances': len(containers(service)),
            'image': same_for_all(service, lambda container: inspect(container, 'Image')).removeprefix('sha256:')[:12],
            'cpus': cpus / 1e9 or None, 'memory_mb': memory // 2 ** 20 or None,
            'pool': environment.get('SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE'),
            'java_options': environment.get('JAVA_TOOL_OPTIONS')}


def wait_healthy(service, timeout=240):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if all(inspect(container, 'State').get('Health', {}).get('Status') == 'healthy' for container in containers(service)):
            return
        time.sleep(2)
    raise RuntimeError('NEEDS_ENVIRONMENT: ' + service + ' not healthy')


def prometheus(container, port):
    """The metrics of one instance, or '' while it cannot answer."""
    try:
        return h.run(['docker', 'exec', container, 'curl', '-sS', '--max-time', '5',
                      'http://localhost:' + str(port) + '/actuator/prometheus'])
    except (RuntimeError, subprocess.TimeoutExpired):
        return ''


def hikari(service, port):
    """(active, pending) connections of all instances together, or None while one of them cannot answer."""
    active = pending = 0.0
    for container in containers(service):
        values = {name: float(value) for name, value in HIKARI.findall(prometheus(container, port))}
        if not values:
            return None
        active += values.get('active', 0.0)
        pending += values.get('pending', 0.0)
    return active, pending


def usage(service, port):
    """Per instance: HTTP requests answered so far (without the actuator) and CPU seconds used so far."""
    result = {}
    for container in containers(service):
        cpu = h.run(['docker', 'exec', container, 'cat', '/sys/fs/cgroup/cpu.stat'])
        metrics = prometheus(container, port)
        requests = sum(float(value) for labels, value in HTTP_COUNT.findall(metrics) if '/actuator' not in labels) if metrics else None
        result[container] = (requests, int(re.search(r'usage_usec (\d+)', cpu)[1]) / 1e6)
    return result


def usage_since(service, port, before):
    after = usage(service, port)
    if after.keys() != before.keys():
        raise RuntimeError('An instance of ' + service + ' was replaced during the measurement')
    return [{'http_requests': None if None in (after[key][0], before[key][0]) else round(after[key][0] - before[key][0]),
             'cpu_s': round(after[key][1] - before[key][1], 2)} for key in sorted(after)]


class SleepGuard:
    """The monotonic clock stops while the machine sleeps, the wall clock does not."""

    def __init__(self):
        self.offset = time.time() - time.monotonic()

    def check(self):
        slept = time.time() - time.monotonic() - self.offset
        if slept > 5:
            raise RuntimeError('The machine slept for ' + str(round(slept)) + ' s during the measurement; the run is not recorded')


def admission():
    """How booking creations passed the room-type lock, added up over the instances. fail_open means they ran without it."""
    total = {}
    for container in containers('booking-service'):
        for result, value in ADMISSION.findall(prometheus(container, 8084) or ''):
            total[result] = total.get(result, 0) + int(float(value))
    return total


def script(database, statements):
    """Runs SQL from stdin: a long id list does not fit in a command-line argument."""
    return h.run(h.COMPOSE + ['exec', '-T', 'postgres-test', 'psql', '-X', '-q', '-U', 'checkinn_test', '-d', database,
                              '-v', 'ON_ERROR_STOP=1', '-At', '-f', '-'], statements)


def uuids(text):
    return [str(uuid.UUID(value)) for value in text.split()]


def quoted(ids):
    return "('" + "','".join(ids) + "')"


def require_row(inserted, identifier):
    if identifier not in inserted.split():
        raise RuntimeError('NEEDS_ENVIRONMENT: the test database has no hotel or room to copy; run docker/hotel-seed.py')


def add_hotel(owner):
    hotel = str(uuid.uuid4())
    inserted = h.sql('checkinn_hotel', "INSERT INTO hotels SELECT (jsonb_populate_record(NULL::hotels,to_jsonb(h)||jsonb_build_object("
                     "'id','" + hotel + "','owner_id','" + owner + "','name','load-fixture-" + hotel + "','approved_status','APPROVED',"
                     "'is_active',true))).* FROM hotels h LIMIT 1 RETURNING id")
    require_row(inserted, hotel)
    return hotel


def add_room(hotel, owner, quantity):
    room = str(uuid.uuid4())
    inserted = h.sql('checkinn_hotel', "INSERT INTO room_types SELECT (jsonb_populate_record(NULL::room_types,to_jsonb(r)||jsonb_build_object("
                     "'id','" + room + "','hotel_id','" + hotel + "','name','load-room','is_active',true,'base_price',1000000,'total_rooms',"
                     + str(quantity) + ",'capacity',jsonb_build_object('adults',2,'children',0)))).* FROM room_types r LIMIT 1 RETURNING id")
    require_row(inserted, room)
    # Bookable rooms need an approved inventory review matching total_rooms.
    h.approve_room_inventory(hotel, room, owner, quantity)
    return room


def reconcile(rooms):
    """Compares active bookings with room capacity and with hotel-service's counters, per room type and night."""
    booked = {}
    for line in script('checkinn_booking', "SELECT i.room_type_id||'|'||night::date||'|'||sum(i.quantity) FROM booking_items i "
                       "JOIN bookings b ON b.id=i.booking_id CROSS JOIN LATERAL generate_series(i.check_in_date::timestamp,"
                       "i.check_out_date::timestamp-interval '1 day',interval '1 day') night WHERE i.room_type_id IN " + quoted(rooms)
                       + " AND b.status NOT IN " + INACTIVE + " GROUP BY i.room_type_id,night;").splitlines():
        room, night, quantity = line.split('|')
        booked[room, night] = int(quantity)
    capacity = {}
    for line in script('checkinn_hotel', "SELECT id||'|'||total_rooms FROM room_types WHERE id IN " + quoted(rooms) + ';').splitlines():
        room, total = line.split('|')
        capacity[room] = int(total)
    counters = {}
    for line in script('checkinn_hotel', "SELECT room_type_id||'|'||date||'|'||(held+booked) FROM room_availability WHERE room_type_id IN "
                       + quoted(rooms) + ';').splitlines():
        room, night, quantity = line.split('|')
        counters[room, night] = int(quantity)
    nights = booked.keys() | counters.keys()
    excess = lambda used: sum(max(0, used.get(key, 0) - capacity[key[0]]) for key in nights)
    return {
        'booking_rows': int(script('checkinn_booking', "SELECT count(DISTINCT booking_id) FROM booking_items WHERE room_type_id IN "
                                   + quoted(rooms) + ';')),
        'active_room_nights': sum(booked.values()),
        'overbooked_room_nights': max(excess(booked), excess(counters)),
        # A booking the counters do not know about could be sold again; a hold without a booking only expires later.
        'bookings_without_inventory': sum(max(0, booked.get(key, 0) - counters.get(key, 0)) for key in nights),
        'inventory_without_booking': sum(max(0, counters.get(key, 0) - booked.get(key, 0)) for key in nights),
    }


def settle(hotels, timeout=120):
    """Waits until the fixture bookings have no background work left, so that cleanup does not race it."""
    query = ("SELECT (SELECT count(*) FROM bookings WHERE hotel_id IN {0} AND status='PENDING_PAYMENT')+(SELECT count(*) FROM "
             "booking_event_outbox o JOIN bookings b ON b.id=o.booking_id WHERE b.hotel_id IN {0} AND o.state='PENDING');").format(quoted(hotels))
    deadline = time.monotonic() + timeout
    while script('checkinn_booking', query) != '0':
        if time.monotonic() > deadline:
            return False
        time.sleep(1)
    time.sleep(2)
    return True


def remove_fixtures(hotels, owner):
    if not hotels:
        return True
    settle(hotels)
    owned = quoted(hotels)
    ids = uuids(script('checkinn_booking', 'SELECT id FROM bookings WHERE hotel_id IN ' + owned + ';'))
    guests = uuids(script('checkinn_booking', 'SELECT DISTINCT user_id FROM bookings WHERE hotel_id IN ' + owned + ';'))
    if ids:
        tables = lambda names, column, values: ''.join(
            'DELETE FROM ' + name + ' WHERE ' + column + ' IN ' + quoted(values) + ';\n' for name in names)
        script('checkinn_booking', 'BEGIN;\n' + tables(['booking_event_outbox', 'refund_requests', 'payments', 'booking_items'],
                                                       'booking_id', ids) + tables(['bookings'], 'id', ids) + 'COMMIT;\n')
        script('checkinn_revenue', 'BEGIN;\n' + tables(['revenue_cashflow_gaps', 'revenue_cash_transactions', 'revenue_event_receipts',
                                                        'payment_records', 'booking_status_records'], 'booking_id', ids) + 'COMMIT;\n')
        script('checkinn_user', 'BEGIN;\n' + tables(['points_reservations', 'loyalty_commands', 'points_transactions', 'loyalty_points'],
                                                    'user_id', guests) + 'COMMIT;\n')
    rooms = '(SELECT id FROM room_types WHERE hotel_id IN ' + owned + ')'
    script('checkinn_hotel', 'BEGIN;\nDELETE FROM room_holds WHERE room_type_id IN ' + rooms + ';\n'
           'DELETE FROM room_availability WHERE room_type_id IN ' + rooms + ';\n'
           'DELETE FROM room_inventory_review_states WHERE room_id IN ' + rooms + ';\n'
           'DELETE FROM room_inventory_review_requests WHERE room_id IN ' + rooms + ';\n'
           'DELETE FROM room_types WHERE hotel_id IN ' + owned + ';\n'
           'DELETE FROM hotels WHERE id IN ' + owned + " AND owner_id='" + owner + "';\nCOMMIT;\n")
    return (script('checkinn_booking', 'SELECT count(*) FROM bookings WHERE hotel_id IN ' + owned + ';') == '0'
            and script('checkinn_hotel', 'SELECT count(*) FROM hotels WHERE id IN ' + owned + ';') == '0')


def run_k6(name, settings, tokens, timeout):
    """Runs a performance/ script in the k6 image; returns (exit code, summary metrics, last log lines)."""
    container = 'checkinn-load-' + uuid.uuid4().hex[:12]
    command = ['docker', 'run', '--rm', '--name', container, '--network', 'host',
               '-v', str(ROOT.parent / 'performance') + ':/scripts:ro']
    with tempfile.TemporaryDirectory() as out:
        os.chmod(out, 0o777)
        command += ['-v', out + ':/out', '-e', 'AUTH_TOKENS', '-e', 'BASE_URL=' + GATEWAY]
        for key, value in settings.items():
            command += ['-e', key + '=' + str(value)]
        command += [K6_IMAGE, 'run', '--quiet', '--summary-export=/out/summary.json', '/scripts/' + name]
        try:
            result = subprocess.run(command, env=dict(os.environ, AUTH_TOKENS=','.join(tokens)), capture_output=True, text=True,
                                    timeout=timeout)
        except subprocess.TimeoutExpired:
            subprocess.run(['docker', 'rm', '-f', container], capture_output=True)
            raise RuntimeError('k6 did not finish in time') from None
        summary = Path(out, 'summary.json')
        if not summary.exists():
            raise RuntimeError('k6 failed: ' + result.stderr[-1500:])
        return result.returncode, json.loads(summary.read_text())['metrics'], result.stderr.splitlines()
