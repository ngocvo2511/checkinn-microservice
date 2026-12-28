"""Seeds demo bus routes, departures and tours into checkinn_transport and checkinn_tour on the isolated
test stack (postgres-test).

Cities come from the checkinn_hotel clone, tour texts from seed-data/tours.json and their places and photos from the
checkinn_place clone. Operators are demo
ids that cannot log in, unless --transport-email / --tour-email name an existing active account in the
checkinn_user clone; that account then owns the listings and can manage them in the operator portal once an
admin has given it the matching operator role. Operator names are fictional.

Row ids are derived from --seed, so a re-run inserts nothing new and --purge removes exactly what this
script created. Purge refuses to touch departures that already have holds or bookings.

Both schemas must already exist: start transport-service and tour-service once so Flyway runs. Never
prints ids, emails or passwords.

    python docker/travel-seed.py
    python docker/travel-seed.py --days 21 --transport-email someone@example.com
    python docker/travel-seed.py --purge          # same --seed/--days/--weeks as the seeding run
    python docker/travel-seed.py --supabase       # hosted databases of docker/.env; also accepts --purge
    python docker/travel-seed.py --supabase --start 2026-12-27 --days 52 --weeks 12    # extends the run of 27/12/2026
"""
import argparse
from datetime import date, datetime, time, timedelta, timezone
import json
from pathlib import Path
import subprocess
import sys
import unicodedata
import uuid

import supabase_db

ROOT = Path(__file__).resolve().parent
COMPOSE = ['docker', 'compose', '-p', 'checkinn-test', '--project-directory', str(ROOT),
           '--env-file', str(ROOT / '.env.test'),
           '-f', str(ROOT / 'docker-compose.yml'), '-f', str(ROOT / 'docker-compose.test.yml')]
NAMESPACE = uuid.UUID('0b8f5a7e-3c2d-4e1f-9a6b-7d4c3b2a1908')
FIELD_SEPARATOR = '\x1f'
VIETNAM = timezone(timedelta(hours=7))
HOSTED = False

# (origin, destination, hours, VND per seat, layout)
ROUTES = [
    ('Hà Nội', 'Sa Pa', 6, 350_000, 'SLEEPER_34_V1'),
    ('Hà Nội', 'Hạ Long', 3, 200_000, 'COACH_45_V1'),
    ('Đà Nẵng', 'Hội An', 1, 90_000, 'COACH_45_V1'),
    ('TP. Hồ Chí Minh', 'Đà Lạt', 7, 320_000, 'SLEEPER_34_V1'),
    ('TP. Hồ Chí Minh', 'Vũng Tàu', 2, 160_000, 'COACH_45_V1'),
    ('Hà Nội', 'Ninh Bình', 2, 150_000, 'COACH_45_V1'),
    ('Hà Nội', 'Hải Phòng', 2, 180_000, 'COACH_45_V1'),
    ('Hà Nội', 'Huế', 13, 480_000, 'SLEEPER_34_V1'),
    ('Đà Nẵng', 'Huế', 3, 170_000, 'COACH_45_V1'),
    ('Đà Nẵng', 'Nha Trang', 10, 380_000, 'SLEEPER_34_V1'),
    ('TP. Hồ Chí Minh', 'Nha Trang', 8, 350_000, 'SLEEPER_34_V1'),
    ('Nha Trang', 'Đà Lạt', 4, 220_000, 'COACH_45_V1'),
    ('TP. Hồ Chí Minh', 'Cần Thơ', 4, 200_000, 'COACH_45_V1'),
]
# Position in ROUTES and in tours.json is part of the row ids: append, never reorder.
DEPARTURE_TIMES = [time(7, 0), time(21, 30)]

TRANSPORT_OPERATORS = [('Xe khách Sơn Hà', '1900 0001'), ('Nhà xe Bình Minh', '1900 0002'),
                       ('Xe khách Trường Hải Vân', '1900 0003'), ('Nhà xe Sông Hậu', '1900 0004')]
TOUR_OPERATORS = [('Lữ hành Mây Trắng', '1900 0101'), ('Du lịch Đồng Xanh', '1900 0102'),
                  ('Lữ hành Nón Lá', '1900 0103'), ('Du lịch Bến Xưa', '1900 0104')]
FIRST_ROUTES, FIRST_TOURS = 5, 6
CONFLICT = ' on conflict do nothing;'
TOURS = json.loads((ROOT / 'seed-data' / 'tours.json').read_text(encoding='utf-8'))
EXCLUDED = ['Chi phí cá nhân', 'Đồ uống ngoài thực đơn']


def seeded_id(seed, kind, *parts):
    return uuid.uuid5(NAMESPACE, ':'.join([str(seed), kind, *map(str, parts)]))


def psql(database, query=None, script=None):
    options = ['-At', '-F', FIELD_SEPARATOR] + (['-c', query] if query else ['-1', '-f', '-'])
    if HOSTED:
        result = supabase_db.run_psql(database, options, script)
    else:
        args = COMPOSE + ['exec', '-T', 'postgres-test', 'psql', '-X', '-q', '-v', 'ON_ERROR_STOP=1',
                          '-U', 'checkinn_test', '-d', database]
        result = subprocess.run(args + options, input=script, capture_output=True, text=True, encoding='utf-8',
                                timeout=120)
    if result.returncode:
        sys.exit(f'psql on {database} failed: {result.stderr.strip().splitlines()[-1:]}')
    return [line.split(FIELD_SEPARATOR) for line in result.stdout.splitlines() if line]


def literal(value):
    if value is None:
        return 'NULL'
    if isinstance(value, bool):
        return 'TRUE' if value else 'FALSE'
    if isinstance(value, int):
        return str(value)
    if isinstance(value, (datetime, date)):
        return f"'{value.isoformat()}'"
    return "'" + str(value).replace("'", "''") + "'"


def row(values):
    return '(' + ', '.join(literal(v) for v in values) + ')'


def require_schema(database, table):
    if not psql(database, f"select 1 from information_schema.tables where table_name = {literal(table)}"):
        sys.exit(f'{database} has no {table} table: start the service once so Flyway builds the schema.')


def load_cities(names):
    rows = psql('checkinn_hotel', 'select id, name from cities where name = any (array[' +
                ', '.join(literal(n) for n in names) + '])')
    return {r[1]: uuid.UUID(r[0]) for r in rows}


def load_places(cities):
    """For each tour, its places near its city in the order given: (id, cover). The catalog mixes composed and
    decomposed accents, so names are compared in NFC."""
    names = {unicodedata.normalize('NFC', name) for tour in TOURS for name in tour['places']}
    ids = ', '.join(literal(str(cities[city])) for city in sorted({t['city'] for t in TOURS} & cities.keys()))
    centers = {city_id: (float(latitude), float(longitude)) for city_id, latitude, longitude in psql(
        'checkinn_hotel', f'select id, latitude, longitude from cities where id in ({ids}) '
                          'and latitude is not null and longitude is not null')}
    rows = psql('checkinn_place', f"""
        select normalize(name, NFC), id, cover_image_url, latitude, longitude from places
        where normalize(name, NFC) in ({', '.join(map(literal, sorted(names)))})
          and cover_image_url like 'https://%' and not hidden and latitude is not null and longitude is not null
        order by priority desc nulls last, id""")

    def nearest(tour):
        center = centers.get(str(cities.get(tour['city'])))
        found = {}
        for name, place_id, cover, latitude, longitude in rows if center else []:
            if abs(float(latitude) - center[0]) < 0.5 and abs(float(longitude) - center[1]) < 0.5:
                found.setdefault(name, (uuid.UUID(place_id), cover))
        return [found[name] for name in (unicodedata.normalize('NFC', n) for n in tour['places']) if name in found]
    return [nearest(tour) for tour in TOURS]


def find_user(email):
    if not email:
        return None
    rows = psql('checkinn_user', f"select id from users where lower(email) = lower({literal(email)}) and is_active")
    if len(rows) != 1:
        sys.exit('The operator email does not match exactly one active account in the checkinn_user clone.')
    return uuid.UUID(rows[0][0])


def operator_ids(args, kind, count, email):
    owner = find_user(email)
    return [owner if owner and i == 0 else seeded_id(args.seed, kind + '-operator', i) for i in range(count)]


def merged(statements, chunk=200):
    """Joins the single-row inserts of each table. One round trip per row takes many minutes on the hosted databases."""
    inserts, others = {}, []
    for statement in statements:
        head, separator, values = statement.partition(' values ')
        if separator and statement.startswith('insert into '):
            inserts.setdefault(head, []).append(values.removesuffix(CONFLICT))
        else:
            others.append(statement)
    joined = [f"{head} values {', '.join(rows[i:i + chunk])}{CONFLICT}"
              for head, rows in inserts.items() for i in range(0, len(rows), chunk)]
    return '\n'.join(joined + others)


def build_transport(args, cities, today):
    operators = operator_ids(args, 'transport', len(TRANSPORT_OPERATORS), args.transport_email)
    sql = [f"insert into operator_profiles (operator_id, display_name, hotline) values {row((op, name, hotline))} on conflict do nothing;"
           for op, (name, hotline) in zip(operators, TRANSPORT_OPERATORS)]
    created = 0
    for r, (origin, destination, hours, price, layout) in enumerate(ROUTES):
        if origin not in cities or destination not in cities:
            continue
        operator = operators[r % 2 if r < FIRST_ROUTES else r % len(operators)]
        capacity = 34 if layout == 'SLEEPER_34_V1' else 45
        for direction, (a, b) in enumerate(((origin, destination), (destination, origin))):
            route = seeded_id(args.seed, 'route', r, direction)
            sql.append('insert into routes (id, operator_id, origin_city_id, origin_city_name, destination_city_id, '
                       'destination_city_name, description, status, active) values ' +
                       row((route, operator, cities[a], a, cities[b], b, f'Tuyến {a} – {b}, xuất bến đúng giờ.', 'APPROVED', True)) +
                       ' on conflict do nothing;')
            for slot, at in enumerate(DEPARTURE_TIMES):
                # One vehicle per route direction and time slot, so no vehicle ever has two overlapping trips.
                vehicle = seeded_id(args.seed, 'vehicle', r, direction, slot)
                plate = f'DEMO-{r}{direction}{slot}'
                sql.append('insert into vehicles (id, operator_id, plate_label, layout_code) values ' +
                           row((vehicle, operator, plate, layout)) + ' on conflict do nothing;')
                for day in range(1, args.days + 1):
                    start = datetime.combine(today + timedelta(days=day), at, VIETNAM)
                    sql.append('insert into departures (id, route_id, vehicle_id, operator_id, layout_code, seat_capacity, '
                               'departure_at, arrival_at, seat_price, policy_code, policy_version, status) values ' +
                               row((seeded_id(args.seed, 'departure', r, direction, slot, day), route, vehicle, operator,
                                    layout, capacity, start, start + timedelta(hours=hours), price, 'BUS_STANDARD', 1,
                                    'SCHEDULED')) + ' on conflict do nothing;')
                    created += 1
    return sql, created


def build_tours(args, cities, today):
    operators = operator_ids(args, 'tour', len(TOUR_OPERATORS), args.tour_email)
    sql = [f"insert into operator_profiles (operator_id, display_name, hotline) values {row((op, name, hotline))} on conflict do nothing;"
           for op, (name, hotline) in zip(operators, TOUR_OPERATORS)]
    tour_places = load_places(cities)
    created = 0
    for t, listing in enumerate(TOURS):
        city, title, operator = listing['city'], listing['title'], operators[listing['operator']]
        if city not in cities:
            continue
        places = tour_places[t]
        place_ids, images = ','.join(str(p) for p, _ in places) or None, '\n'.join(c for _, c in places) or None
        included = '\n'.join(listing['included'])
        tour = seeded_id(args.seed, 'tour', t)
        sql.append('insert into tours (id, operator_id, title, description, destination_city_id, destination_city_name, '
                   'duration_days, included_items, excluded_items, place_ids, image_urls, policy_code, policy_version, '
                   'status, active) values ' +
                   row((tour, operator, title, listing['description'], cities[city], city, listing['days'], included,
                        '\n'.join(EXCLUDED), place_ids, images, listing['policy'], 1, 'APPROVED', True)) +
                   ' on conflict do nothing;')
        if t < FIRST_TOURS:
            # The first version of this script gave these tours one stock sentence and photos of other places.
            sql.append(f"update tours set description = {literal(listing['description'])}, included_items = {literal(included)}, "
                       f"place_ids = {literal(place_ids)}, image_urls = {literal(images)}, updated_at = now() "
                       f"where id = {literal(str(tour))} "
                       f"and description = {literal(title + '. Lịch trình nhẹ nhàng, phù hợp gia đình.')};")
        for week in range(1, args.weeks + 1):
            start = today + timedelta(days=7 * week)
            sql.append('insert into tour_departures (id, tour_id, operator_id, start_date, cutoff_date, price, capacity, '
                       'min_group_size, status) values ' +
                       row((seeded_id(args.seed, 'tour-departure', t, week), tour, operator, start,
                            start - timedelta(days=3), listing['price'], 20, 6, 'OPEN')) + ' on conflict do nothing;')
            created += 1
    return sql, created


def seeded_ids(args, today):
    transport = {'routes': [], 'vehicles': [], 'departures': []}
    for r in range(len(ROUTES)):
        for direction in range(2):
            transport['routes'].append(seeded_id(args.seed, 'route', r, direction))
            for slot in range(len(DEPARTURE_TIMES)):
                transport['vehicles'].append(seeded_id(args.seed, 'vehicle', r, direction, slot))
                transport['departures'] += [seeded_id(args.seed, 'departure', r, direction, slot, d) for d in range(1, args.days + 1)]
    tours = {'tours': [seeded_id(args.seed, 'tour', t) for t in range(len(TOURS))],
             'departures': [seeded_id(args.seed, 'tour-departure', t, w) for t in range(len(TOURS)) for w in range(1, args.weeks + 1)]}
    return transport, tours


def uuid_array(ids):
    return 'array[' + ', '.join(literal(str(i)) for i in ids) + ']::uuid[]'


def purge(args):
    transport, tours = seeded_ids(args, None)
    if psql('checkinn_transport', f"select 1 from seat_holds where departure_id = any ({uuid_array(transport['departures'])}) limit 1"):
        sys.exit('Some seeded bus departures already have holds or bookings; refusing to purge them.')
    if psql('checkinn_tour', f"select 1 from tour_holds where departure_id = any ({uuid_array(tours['departures'])}) limit 1"):
        sys.exit('Some seeded tour departures already have holds or bookings; refusing to purge them.')
    psql('checkinn_transport', script=f"""
        delete from departures where id = any ({uuid_array(transport['departures'])});
        delete from vehicles where id = any ({uuid_array(transport['vehicles'])});
        delete from routes where id = any ({uuid_array(transport['routes'])});
        delete from operator_profiles where operator_id = any ({uuid_array([seeded_id(args.seed, 'transport-operator', i) for i in range(len(TRANSPORT_OPERATORS))])});
        """)
    psql('checkinn_tour', script=f"""
        delete from tour_departures where id = any ({uuid_array(tours['departures'])});
        delete from tours where id = any ({uuid_array(tours['tours'])});
        delete from operator_profiles where operator_id = any ({uuid_array([seeded_id(args.seed, 'tour-operator', i) for i in range(len(TOUR_OPERATORS))])});
        """)
    print('Purged seeded bus and tour listings.')


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--seed', default='travel-demo-v1')
    parser.add_argument('--days', type=int, default=14, help='days of bus departures from tomorrow')
    parser.add_argument('--weeks', type=int, default=6, help='weekly tour departures')
    parser.add_argument('--start', type=date.fromisoformat,
                        help='day before the first departure (default today); repeat it to extend an earlier run')
    parser.add_argument('--transport-email', help='existing account that owns the first bus operator listings')
    parser.add_argument('--tour-email', help='existing account that owns the first tour operator listings')
    parser.add_argument('--purge', action='store_true', help='remove the rows created with the same --seed')
    parser.add_argument('--supabase', action='store_true', help='use the hosted databases of docker/.env')
    args = parser.parse_args()
    global HOSTED
    HOSTED = args.supabase
    if not 1 <= args.days <= 60 or not 1 <= args.weeks <= 26:
        sys.exit('--days must be 1..60 and --weeks 1..26.')
    require_schema('checkinn_transport', 'departures')
    require_schema('checkinn_tour', 'tour_departures')
    if args.purge:
        purge(args)
        return
    names = sorted({c for r in ROUTES for c in r[:2]} | {t['city'] for t in TOURS})
    cities = load_cities(names)
    missing = [n for n in names if n not in cities]
    if missing:
        print(f'Skipping listings for {len(missing)} cities that the hotel catalog does not have.')
    today = args.start or datetime.now(VIETNAM).date()
    transport_sql, departures = build_transport(args, cities, today)
    tour_sql, tour_departures = build_tours(args, cities, today)
    psql('checkinn_transport', script=merged(transport_sql))
    psql('checkinn_tour', script=merged(tour_sql))
    print(f'Seeded up to {departures} bus departures and {tour_departures} tour departures (existing rows kept).')


if __name__ == '__main__':
    main()
