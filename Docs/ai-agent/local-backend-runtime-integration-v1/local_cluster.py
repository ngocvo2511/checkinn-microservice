"""Batch 10B.6A: create/start/stop/destroy ONLY a test-owned loopback PostgreSQL cluster.

Never touches the user's existing PostgreSQL service (5432) or any hosted database. Connection material is written
to .local/evidence/batch-10b6a/ (Git-ignored) and is never printed. Schema = each owner's canonical V1..Vn chain,
applied in version order by the owner role; the runtime role receives the DML grants of db/security/runtime-grants.sql (minus the
flyway_schema_history line: no Flyway history exists in this cluster and none is forged).
"""
import argparse, json, os, re, secrets, shutil, socket, subprocess, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
PRIVATE = ROOT / '.local/evidence/batch-10b6a'
DATA = PRIVATE / 'postgres-data'
MARKER = PRIVATE / 'cluster-owner.json'
BIN = Path(os.environ.get('CHECKINN_PG_BIN', 'C:/Program Files/PostgreSQL/18/bin'))
PORT = 55496
OWNERS = ('user', 'hotel', 'booking')
ADMIN = 'b10b6a_admin'


def canonical_chain(owner):
    folder = ROOT / f'{owner}-service/src/main/resources/db/canonical'
    files = {}
    for path in folder.iterdir():
        match = re.fullmatch(r'V([1-9][0-9]{0,3})__[A-Za-z0-9_]+\.sql', path.name)
        if not match or path.is_symlink() or not path.is_file():
            raise RuntimeError(f'Unexpected entry in {owner} canonical folder: {path.name}')
        version = int(match.group(1))
        if version in files:
            raise RuntimeError(f'{owner}: duplicate canonical version V{version}')
        files[version] = path
    if sorted(files) != list(range(1, len(files) + 1)) or files.get(1, Path()).name != 'V1__canonical_schema.sql':
        raise RuntimeError(f'{owner} canonical versions must be contiguous V1..Vn starting at V1__canonical_schema.sql')
    return [files[v] for v in sorted(files)]


def run(name, *args, env=None):
    with tempfile.TemporaryFile(mode='w+', encoding='utf-8') as out, tempfile.TemporaryFile(mode='w+', encoding='utf-8') as err:
        result = subprocess.run([str(BIN / (name + '.exe')), *map(str, args)], stdout=out, stderr=err, text=True, env=env)
        out.seek(0); err.seek(0)
        if result.returncode:
            raise RuntimeError(name + ' failed: ' + err.read()[-2000:])
        return out.read()


def port_free():
    with socket.socket() as s:
        s.bind(('127.0.0.1', PORT))


def owned():
    config = json.loads(MARKER.read_text())
    assert config['owner'] == 'Batch10B6A' and Path(config['data']).resolve() == DATA.resolve() and config['port'] == PORT
    return config


def init():
    if MARKER.exists():
        raise RuntimeError('cluster already exists; use start/stop/destroy')
    port_free()
    PRIVATE.mkdir(parents=True, exist_ok=True)
    assert not DATA.exists()
    admin_secret = secrets.token_urlsafe(32)
    pw = PRIVATE / 'admin-password.private'
    pw.write_text(admin_secret)
    run('initdb', '-D', DATA, '-U', ADMIN, '--pwfile', pw, '--auth-host=scram-sha-256', '--auth-local=scram-sha-256',
        '--encoding=UTF8', '--locale=C')
    with (DATA / 'postgresql.conf').open('a') as f:
        f.write(f"\nlisten_addresses='127.0.0.1'\nport={PORT}\ntimezone='UTC'\n")
    config = {'owner': 'Batch10B6A', 'data': str(DATA.resolve()), 'port': PORT, 'databases': []}
    MARKER.write_text(json.dumps(config, indent=2))
    start()
    env = os.environ.copy(); env['PGPASSWORD'] = admin_secret

    def psql(db, *a, user=ADMIN, password=admin_secret):
        e = os.environ.copy(); e['PGPASSWORD'] = password
        return run('psql', '-X', '-q', '-h', '127.0.0.1', '-p', PORT, '-U', user, '-d', db, '-v', 'ON_ERROR_STOP=1', *a, env=e)

    psql('postgres', '-c', 'REVOKE ALL ON DATABASE postgres FROM PUBLIC; REVOKE ALL ON DATABASE template1 FROM PUBLIC;')
    settings = {}
    for owner in OWNERS:
        db = 'b10b6a_' + owner; migrator = db + '_owner'; app = db + '_app'
        msecret = secrets.token_urlsafe(32); asecret = secrets.token_urlsafe(32)
        psql('postgres', '-c', f"CREATE ROLE {migrator} LOGIN PASSWORD '{msecret}'; CREATE ROLE {app} LOGIN PASSWORD '{asecret}';")
        psql('postgres', '-c', f'CREATE DATABASE {db} OWNER {migrator};')
        psql('postgres', '-c', f'REVOKE ALL ON DATABASE {db} FROM PUBLIC; GRANT CONNECT ON DATABASE {db} TO {app};')
        psql(db, '-c', f'ALTER SCHEMA public OWNER TO {migrator};')
        for migration in canonical_chain(owner):
            psql(db, '-1', '-f', migration, user=migrator, password=msecret)
        grants = [f'REVOKE ALL ON SCHEMA public FROM PUBLIC;', f'GRANT USAGE ON SCHEMA public TO {app};',
                  f'GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO {app};',
                  f'GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO {app};']
        if owner == 'hotel':
            grants.append(f'REVOKE INSERT, UPDATE, DELETE ON checkinn_feature_migrations FROM {app};')
        psql(db, '-c', ' '.join(grants), user=migrator, password=msecret)
        settings[owner] = {'url': f'jdbc:postgresql://127.0.0.1:{PORT}/{db}?currentSchema=public', 'owner': migrator,
                           'ownerPassword': msecret, 'app': app, 'appPassword': asecret}
        config['databases'].append(db)
    (PRIVATE / 'connections.private.json').write_text(json.dumps(settings, indent=2))
    MARKER.write_text(json.dumps(config, indent=2))
    print('provisioned', config['databases'], 'on 127.0.0.1:%d (connection material private)' % PORT)


def start():
    owned()
    print(run('pg_ctl', '-D', DATA, '-l', PRIVATE / 'postgres-server.log', '-w', 'start').strip().splitlines()[-1])


def stop():
    owned()
    print(run('pg_ctl', '-D', DATA, '-m', 'fast', '-w', 'stop').strip().splitlines()[-1])


def destroy():
    owned()
    try:
        stop()
    except RuntimeError:
        pass
    shutil.rmtree(DATA)
    for name in ('admin-password.private', 'connections.private.json', 'cluster-owner.json'):
        (PRIVATE / name).unlink(missing_ok=True)
    print('destroyed test-owned cluster data directory')


def apply(owner, path, as_app=False):
    """Run a test-owned SQL file/statement in one owner database of THIS cluster (owner role, or app role if asked)."""
    owned()
    c = json.loads((PRIVATE / 'connections.private.json').read_text())[owner]
    e = os.environ.copy(); e['PGPASSWORD'] = c['appPassword' if as_app else 'ownerPassword']
    target = ['-f', path] if Path(path).exists() else ['-c', path]
    print(run('psql', '-X', '-q', '-A', '-t', '-h', '127.0.0.1', '-p', PORT, '-U', c['app' if as_app else 'owner'],
              '-d', 'b10b6a_' + owner, '-v', 'ON_ERROR_STOP=1', *target, env=e).strip())


if __name__ == '__main__':
    p = argparse.ArgumentParser(); p.add_argument('action', choices=['init', 'start', 'stop', 'destroy', 'apply', 'query'])
    p.add_argument('owner', nargs='?'); p.add_argument('sql', nargs='?')
    a = p.parse_args()
    if a.action in ('apply', 'query'): apply(a.owner, a.sql, as_app=a.action == 'query')
    else: {'init': init, 'start': start, 'stop': stop, 'destroy': destroy}[a.action]()
