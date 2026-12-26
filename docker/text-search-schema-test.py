"""Tests hotel text search (schema, indexing, ranking) on two throwaway PostgreSQL servers.

Run from the backend root:  python -X utf8 docker/text-search-schema-test.py

- One server uses the test-stack image (with pgvector), the other the plain image (without it).
- Both keep data in memory, publish a random loopback port and are removed afterwards.
- Never touches the checkinn-test project or its volumes.
"""
import os
import shutil
import subprocess
import sys
import time
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VECTOR_IMAGE = 'checkinn/postgres-test:18-pgvector'
PLAIN_IMAGE = 'postgres:18-alpine'
PROBE = """
CREATE SCHEMA extensions; CREATE EXTENSION vector WITH SCHEMA extensions; SET search_path = public, extensions;
CREATE TABLE probe AS SELECT g AS id, (SELECT array_agg(random() + (g + i) * 0) FROM generate_series(1, 384) i)::real[]::vector(384) AS v
FROM generate_series(1, 5000) g;
SELECT count(*) FROM (SELECT id FROM probe ORDER BY v <=> (SELECT v FROM probe WHERE id = 42) LIMIT 30) nearest;
SELECT id FROM probe ORDER BY v <=> (SELECT v FROM probe WHERE id = 42) LIMIT 1;
"""


def run(*args, stdin=None):
    done = subprocess.run(args, input=stdin, capture_output=True, text=True, encoding='utf-8')
    if done.returncode:
        raise SystemExit(f'{" ".join(args[:3])} failed: {done.stderr.strip()[-1500:]}')
    return done.stdout.strip()


def start(image, started):
    name = 'checkinn-text-search-it-' + uuid.uuid4().hex[:12]
    run('docker', 'run', '-d', '--rm', '--name', name, '--memory', '300m', '--tmpfs', '/var/lib/postgresql',
        '-p', '127.0.0.1::5432', '-e', 'POSTGRES_HOST_AUTH_METHOD=trust', image)
    started.append(name)
    deadline = time.monotonic() + 60
    # Over TCP: the temporary server of the image's first start listens on the socket only.
    while subprocess.run(['docker', 'exec', name, 'pg_isready', '-q', '-h', '127.0.0.1']).returncode:
        if time.monotonic() > deadline:
            raise SystemExit(f'{image} did not start')
        time.sleep(0.5)
    return name, 'jdbc:postgresql://127.0.0.1:' + run('docker', 'port', name, '5432/tcp').rsplit(':', 1)[1]


def main():
    started = []
    try:
        vector_name, vector_server = start(VECTOR_IMAGE, started)
        _, plain_server = start(PLAIN_IMAGE, started)
        psql = ('docker', 'exec', '-i', vector_name, 'psql', '-X', '-q', '-At', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres')
        nearest = run(*psql, '-d', 'postgres', stdin=PROBE).split()
        if nearest != ['30', '42']:
            raise SystemExit(f'Unexpected nearest rows: {nearest}')
        print('5,000 vectors: nearest-row search works', flush=True)
        run(*psql, '-d', 'postgres', stdin='CREATE ROLE text_search_owner LOGIN; CREATE ROLE checkinn_hotel_app LOGIN;')
        env = dict(os.environ, TEXT_SEARCH_SCHEMA_TEST='true', TEXT_SEARCH_VECTOR_SERVER=vector_server,
                   TEXT_SEARCH_PLAIN_SERVER=plain_server)
        return subprocess.run([shutil.which('mvn') or 'mvn', '-B', '-ntp', '-f', 'hotel-service/pom.xml',
                               '-Dtest=com.example.hotelservice.search.*Test', 'test'], cwd=ROOT, env=env).returncode
    finally:
        for name in started:
            subprocess.run(['docker', 'rm', '-f', '-v', name], capture_output=True)


if __name__ == '__main__':
    sys.exit(main())
