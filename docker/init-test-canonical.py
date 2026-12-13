"""Initialize the local Test overlay's PostgreSQL volume with the canonical schema.

Run from the backend root:  python -X utf8 docker/init-test-canonical.py [--place-dump FILE | --fixtures-only]

- Touches only project checkinn-test and refuses unless postgres-test mounts the canonical volume.
- user/hotel/booking/revenue/regulations: canonical V1 through Flyway 10.22 (same settings as
  CanonicalSmokeMigrate.java). An owner database that already has V1 history is left unchanged;
  any other non-empty owner database is refused.
- hotel: inserts the reviewed Vietnam province/destination catalog (insert-only, idempotent).
- hotel fixture: one synthetic APPROVED hotel with an approved room type, which the booking and
  order-saga smoke scripts clone. Idempotent (fixed uuid5 ids); --fixtures-only runs just this step.
- place: creates the empty database; place-service builds its own tables. --place-dump restores a
  pg_dump -Fc archive only while the database has no tables.
- checkinn_social is created by the social-db-init container; its Flyway runs inside the service.
Never reads docker/.env. Passwords stay in the process environment, never in arguments or output.
"""
import argparse
import json
import os
import subprocess
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCKER = ROOT / 'docker'
ENV_FILE = DOCKER / '.env.test'
PROJECT = 'checkinn-test'
VOLUME = PROJECT + '_postgres-test-canonical-data'
NETWORK = PROJECT + '_checkinn'
FLYWAY_IMAGE = 'flyway/flyway:10.22.0'
OWNERS = ('user', 'hotel', 'booking', 'revenue', 'regulations')
CATALOG = ROOT / 'config' / 'reference-data' / 'vietnam-destinations-2026.json'
COMPOSE = ['docker', 'compose', '--project-directory', str(DOCKER), '--env-file', str(ENV_FILE), '-p', PROJECT,
           '-f', str(DOCKER / 'docker-compose.yml'), '-f', str(DOCKER / 'docker-compose.test.yml')]
# Git Bash would otherwise rewrite container paths such as /flyway/sql into Windows paths.
os.environ['MSYS_NO_PATHCONV'] = '1'


def run(args, stdin=None, env=None):
    p = subprocess.run(args, input=stdin, capture_output=True, text=True, encoding='utf-8', errors='replace', env=env)
    if p.returncode:
        raise SystemExit(f'{" ".join(args[:3])} failed ({p.returncode}): {p.stderr.strip()[-1500:]}')
    return p.stdout.strip()


def password():
    for line in ENV_FILE.read_text(encoding='utf-8-sig').splitlines():
        if line.startswith('TEST_POSTGRES_PASSWORD='):
            value = line.split('=', 1)[1].strip()
            if value:
                return value
    raise SystemExit('Configure TEST_POSTGRES_PASSWORD in docker/.env.test first.')


def container():
    name = run(COMPOSE + ['ps', '-q', 'postgres-test'])
    if not name:
        raise SystemExit('postgres-test is not running.')
    mounts = json.loads(run(['docker', 'inspect', '--format', '{{json .Mounts}}', name]))
    if not any(m.get('Name') == VOLUME and m.get('Destination') == '/var/lib/postgresql' for m in mounts):
        raise SystemExit(f'postgres-test does not mount {VOLUME}; refusing to initialize another volume.')
    return name


def psql(name, db, sql):
    return run(['docker', 'exec', '-i', name, 'psql', '-X', '-q', '-At', '-v', 'ON_ERROR_STOP=1',
                '-U', 'checkinn_test', '-d', db], stdin=sql)


def ensure_database(name, db):
    if psql(name, 'postgres', f"SELECT 1 FROM pg_database WHERE datname='{db}'") != '1':
        psql(name, 'postgres', f'CREATE DATABASE {db}')
        print('created', db)


def table_count(name, db):
    return int(psql(name, db, "SELECT count(*) FROM information_schema.tables WHERE table_schema='public'"))


def has_v1(name, db):
    return psql(name, db, "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL") == 't' and \
        psql(name, db, "SELECT count(*) FROM flyway_schema_history WHERE version='1' AND success") == '1'


def flyway(owner, command, secret):
    location = (ROOT / f'{owner}-service' / 'src' / 'main' / 'resources' / 'db' / 'canonical').resolve()
    if not (location / 'V1__canonical_schema.sql').is_file():
        raise SystemExit(f'Canonical V1 missing for {owner}')
    env = dict(os.environ, FLYWAY_PASSWORD=secret)
    return run(['docker', 'run', '--rm', '--network', NETWORK, '-e', 'FLYWAY_PASSWORD',
                '-v', str(location).replace('\\', '/') + ':/flyway/sql:ro', FLYWAY_IMAGE,
                f'-url=jdbc:postgresql://postgres-test:5432/checkinn_{owner}?currentSchema=public',
                '-user=checkinn_test', '-locations=filesystem:/flyway/sql', '-defaultSchema=public', '-schemas=public',
                '-baselineOnMigrate=false', '-cleanDisabled=true', '-outOfOrder=false', '-validateOnMigrate=true',
                command], env=env)


def migrate_owner(name, owner, secret):
    db = 'checkinn_' + owner
    ensure_database(name, db)
    if has_v1(name, db):
        flyway(owner, 'validate', secret)
        print(f'{owner}: canonical V1 already applied, validated')
        return
    if table_count(name, db):
        raise SystemExit(f'{db} has tables but no canonical V1 history; refusing to migrate it.')
    flyway(owner, 'migrate', secret)
    flyway(owner, 'validate', secret)
    print(f'{owner}: canonical V1 applied ({table_count(name, db)} tables incl. history)')


def seed_reference(name):
    catalog = json.loads(CATALOG.read_text(encoding='utf-8'))
    q = lambda value: "'" + value.replace("'", "''") + "'"
    # Same deterministic identifiers as the rows seeded on the hosted Hotel database (config/reference-data/README.md).
    rows = [f"INSERT INTO provinces (id,name,latitude,longitude,hotel_count,created_at) VALUES "
            f"({q(str(uuid.uuid5(uuid.NAMESPACE_URL, 'checkinn/reference/vn34/province/' + p)))},{q(p)},NULL,NULL,0,now()) "
            f"ON CONFLICT (name) DO NOTHING;" for p in catalog['provinces']]
    rows += [f"INSERT INTO cities (id,name,latitude,longitude,parent_id,hotel_count,created_at) VALUES "
             f"({q(str(uuid.uuid5(uuid.NAMESPACE_URL, 'checkinn/reference/vn34/destination/' + c)))},{q(c)},NULL,NULL,"
             f"(SELECT id FROM provinces WHERE name={q(parent)}),0,now()) ON CONFLICT (name) DO NOTHING;"
             for c, parent in catalog['cities']]
    psql(name, 'checkinn_hotel', 'BEGIN;\n' + '\n'.join(rows) + '\nCOMMIT;\n')
    counts = psql(name, 'checkinn_hotel', 'SELECT (SELECT count(*) FROM provinces) || \'/\' || (SELECT count(*) FROM cities)')
    print('hotel: reference catalog provinces/cities =', counts)


def seed_fixtures(name):
    # The hotel owner needs no user row: smoke scripts mint owner JWTs from the shared secret.
    ns = 'checkinn/test-fixture/'
    ids = {k: str(uuid.uuid5(uuid.NAMESPACE_URL, ns + k)) for k in ('owner', 'hotel', 'room', 'review')}
    if psql(name, 'checkinn_hotel', "SELECT count(*) FROM cities") == '0':
        raise SystemExit('hotel reference catalog is empty; run without --fixtures-only first.')
    sql = f"""BEGIN;
INSERT INTO hotels(id,owner_id,city_id,name,address,approved_status,is_active,business_license_number,accommodation_type,revision,created_at,updated_at)
SELECT '{ids['hotel']}','{ids['owner']}',(SELECT id FROM cities ORDER BY name LIMIT 1),'Test fixture hotel',
 '{{"street":"Synthetic","city":"Synthetic","country":"VN"}}'::jsonb,'APPROVED',true,'TEST-FIXTURE','HOTEL',0,now(),now()
ON CONFLICT (id) DO NOTHING;
INSERT INTO room_types(id,hotel_id,name,base_price,capacity,amenities,is_active,total_rooms,created_at,updated_at)
VALUES ('{ids['room']}','{ids['hotel']}','Test fixture room',1000000,'{{"adults":2,"children":1}}'::jsonb,'[]'::jsonb,true,10,now(),now())
ON CONFLICT (id) DO NOTHING;
INSERT INTO room_inventory_review_requests(id,room_id,hotel_id,previous_quantity,proposed_quantity,source,requested_by,requested_at,status,reviewed_by,reviewed_at,review_reason)
VALUES ('{ids['review']}','{ids['room']}','{ids['hotel']}',NULL,10,'test fixture','{ids['owner']}',now()-interval '1 minute','APPROVED','{ids['owner']}',now(),'test fixture')
ON CONFLICT (id) DO NOTHING;
INSERT INTO room_inventory_review_states(room_id,revision,latest_request_id,approved_request_id)
VALUES ('{ids['room']}',2,'{ids['review']}','{ids['review']}') ON CONFLICT (room_id) DO NOTHING;
COMMIT;
"""
    psql(name, 'checkinn_hotel', sql)
    print('hotel: fixture hotels/room_types/review_states =', psql(
        name, 'checkinn_hotel', "SELECT (SELECT count(*) FROM hotels) || '/' || (SELECT count(*) FROM room_types) || '/' || "
        "(SELECT count(*) FROM room_inventory_review_states)"))


def prepare_place(name, dump):
    ensure_database(name, 'checkinn_place')
    if dump is None:
        return
    if table_count(name, 'checkinn_place'):
        print('place: database already has tables; dump not restored')
        return
    target = '/tmp/checkinn-place-restore.dump'
    run(['docker', 'cp', str(Path(dump).resolve()), f'{name}:{target}'])
    try:
        run(['docker', 'exec', name, 'pg_restore', '-U', 'checkinn_test', '-d', 'checkinn_place',
             '--no-owner', '--no-privileges', '--exit-on-error', target])
    finally:
        run(['docker', 'exec', name, 'rm', '-f', target])
    print('place: restored', psql(name, 'checkinn_place', 'SELECT count(*) FROM places'), 'places')


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--place-dump', help='pg_dump -Fc archive of checkinn_place to restore into an empty database')
    parser.add_argument('--fixtures-only', action='store_true',
                        help='only seed the synthetic approved hotel fixture (databases must already be initialized)')
    args = parser.parse_args()
    secret = password()
    run(COMPOSE + ['up', '-d', '--wait', '--wait-timeout', '120', 'postgres-test'])
    name = container()
    if args.fixtures_only:
        seed_fixtures(name)
        return
    for owner in OWNERS:
        migrate_owner(name, owner, secret)
    seed_reference(name)
    seed_fixtures(name)
    prepare_place(name, args.place_dump)
    print('Test databases ready. Start the stack: ./stack.ps1 -Test -Action Up -Scope App')


if __name__ == '__main__':
    main()
