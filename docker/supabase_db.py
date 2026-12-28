"""psql access to the hosted databases of docker/.env for the seed scripts (--supabase).

Credentials reach psql through the environment, never the command line, and connection details are masked in errors.
"""
import os
from pathlib import Path
import re
import subprocess
from urllib.parse import parse_qs

ROOT = Path(__file__).resolve().parent
ENV_FILE = ROOT / '.env'
IMAGE = 'checkinn/postgres-test:18-pgvector'
ALLOWED_HOST = re.compile(r'[a-z0-9.-]+\.supabase\.(com|co)')
# (URL prefix, role prefix). The canonical owners split roles: only the migrator owns the tables.
OWNERS = {
    'checkinn_user': ('USER_DB', 'USER_DB_MIGRATION'),
    'checkinn_hotel': ('HOTEL_DB', 'HOTEL_DB_MIGRATION'),
    'checkinn_booking': ('BOOKING_DB', 'BOOKING_DB_MIGRATION'),
    'checkinn_revenue': ('REVENUE_DB', 'REVENUE_DB_MIGRATION'),
    'checkinn_place': ('PLACE_DB', 'PLACE_DB'),
    'checkinn_social': ('SOCIAL_DB', 'SOCIAL_DB'),
    'checkinn_transport': ('TRANSPORT_DB', 'TRANSPORT_DB'),
    'checkinn_tour': ('TOUR_DB', 'TOUR_DB'),
}


def settings():
    values = {}
    for line in ENV_FILE.read_text(encoding='utf-8').splitlines():
        key, separator, value = line.partition('=')
        if separator and not key.lstrip().startswith('#'):
            values[key.strip()] = value.strip().strip('\'"')
    return values


def connection(database):
    values = settings()
    url_prefix, role_prefix = OWNERS[database]
    url_key, user_key, password_key = f'{url_prefix}_URL', f'{role_prefix}_USERNAME', f'{role_prefix}_PASSWORD'
    missing = [name for name in (url_key, user_key, password_key) if not values.get(name)]
    if missing:
        raise RuntimeError('Missing in docker/.env: ' + ', '.join(missing))
    match = re.fullmatch(r'jdbc:postgresql://([^:/?]+):(\d+)/([^?]+)(?:\?(.*))?', values[url_key])
    if not match or not ALLOWED_HOST.fullmatch(match[1]):
        raise RuntimeError(f'{url_key} is not a Supabase database URL')
    options = parse_qs(match[4] or '')
    env = {'PGHOST': match[1], 'PGPORT': match[2], 'PGDATABASE': match[3], 'PGCONNECT_TIMEOUT': '15',
           'PGSSLMODE': options.get('sslmode', ['require'])[0],
           'PGUSER': values[user_key], 'PGPASSWORD': values[password_key]}
    if 'sslrootcert' in options:
        env['PGSSLROOTCERT'] = options['sslrootcert'][0]
    return env


def run_psql(database, options, script=None):
    env = connection(database)
    command = ['docker', 'run', '--rm', '-i', '-v', f'{ROOT / "certs"}:/etc/checkinn/db-ca:ro']
    for name in env:
        command += ['-e', name]
    command += ['--entrypoint', 'psql', IMAGE, '-X', '-q', '-v', 'ON_ERROR_STOP=1', *options]
    result = subprocess.run(command, input=script or '', capture_output=True, text=True, encoding='utf-8',
                            timeout=600, env={**os.environ, **env})
    for secret in (env['PGPASSWORD'], env['PGUSER'], env['PGUSER'].rpartition('.')[2], env['PGHOST']):
        result.stderr = result.stderr.replace(secret, '***')
    return result
