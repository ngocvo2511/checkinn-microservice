"""Apply pending canonical follow-up migrations (V2..Vn) to the local Test overlay's owner databases.

Run from the backend root:  python -X utf8 docker/migrate-test-canonical.py [--dry-run]

- Touches only project checkinn-test and refuses unless postgres-test mounts the canonical volume.
- Refuses an owner database without a successful canonical V1 history; it never bootstraps
  (use docker/init-test-canonical.py on a fresh volume, then run this script).
- This is the step for databases that already have V1: it runs migrate before validate, whereas a
  validate-only check fails while follow-up files are pending.
- Refuses a history that is not exactly a successful V1..Vk prefix of the owner's canonical folder.
- For owners with pending files: Flyway 10.22 migrate then validate, with the same settings as
  CanonicalSmokeMigrate.java. Owners without pending files are only validated.
- Test services connect as the owning role checkinn_test, so no grants follow here; databases with a
  separate runtime role (hosted, canonical smoke) must re-run db/security/runtime-grants.sql after new tables.
Never reads docker/.env. Passwords stay in the process environment, never in arguments or output.
"""
import argparse
import json
import os
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCKER = ROOT / 'docker'
ENV_FILE = DOCKER / '.env.test'
PROJECT = 'checkinn-test'
VOLUME = PROJECT + '_postgres-test-canonical-data'
NETWORK = PROJECT + '_checkinn'
FLYWAY_IMAGE = 'flyway/flyway:10.22.0'
OWNERS = ('user', 'hotel', 'booking', 'revenue', 'regulations')
CANONICAL_FILE = re.compile(r'V([1-9][0-9]{0,3})__[A-Za-z0-9_]+\.sql')
COMPOSE = ['docker', 'compose', '--project-directory', str(DOCKER), '--env-file', str(ENV_FILE), '-p', PROJECT,
           '-f', str(DOCKER / 'docker-compose.yml'), '-f', str(DOCKER / 'docker-compose.test.yml')]
# Git Bash would otherwise rewrite container paths such as /flyway/sql into Windows paths.
os.environ['MSYS_NO_PATHCONV'] = '1'


ERROR_LINE = re.compile(r'^\s*(?:ERROR|FATAL|PANIC|SQL State|Error Code|Message|Migration|Location|Line)\b', re.I)
DETAIL = re.compile(r'\s*\b(?:DETAIL|Detail|Where|WHERE|HINT|Hint):.*$')


def error_summary(output):
    # DETAIL/WHERE text and failing statements can echo row values, so only error and SQLSTATE lines are shown.
    lines = [DETAIL.sub('', line).rstrip() for line in output.splitlines() if ERROR_LINE.match(line)]
    return '\n'.join(line for line in lines if line.strip())[-1500:] or '(no error line reported)'


def run(args, stdin=None, env=None):
    p = subprocess.run(args, input=stdin, capture_output=True, text=True, encoding='utf-8', errors='replace', env=env)
    if p.returncode:
        raise SystemExit(f'{" ".join(args[:3])} failed ({p.returncode}):\n{error_summary(p.stderr + chr(10) + p.stdout)}')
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
        raise SystemExit('postgres-test is not running; start it with init-test-canonical.py or stack.ps1 -Test.')
    mounts = json.loads(run(['docker', 'inspect', '--format', '{{json .Mounts}}', name]))
    if not any(m.get('Name') == VOLUME and m.get('Destination') == '/var/lib/postgresql' for m in mounts):
        raise SystemExit(f'postgres-test does not mount {VOLUME}; refusing to migrate another volume.')
    return name


def psql(name, db, sql):
    return run(['docker', 'exec', '-i', name, 'psql', '-X', '-q', '-At', '-F', '|', '-v', 'ON_ERROR_STOP=1',
                '-U', 'checkinn_test', '-d', db], stdin=sql)


def location(owner):
    return (ROOT / f'{owner}-service' / 'src' / 'main' / 'resources' / 'db' / 'canonical').resolve()


def canonical_chain(owner):
    files = {}
    for path in location(owner).iterdir():
        match = CANONICAL_FILE.fullmatch(path.name)
        if not match or path.is_symlink() or not path.is_file():
            raise SystemExit(f'{owner}: unexpected entry {path.name} in the canonical folder')
        version = int(match.group(1))
        if version in files:
            raise SystemExit(f'{owner}: duplicate canonical version V{version}')
        files[version] = path.name
    if sorted(files) != list(range(1, len(files) + 1)) or files.get(1) != 'V1__canonical_schema.sql':
        raise SystemExit(f'{owner}: canonical versions must be contiguous V1..Vn starting at V1__canonical_schema.sql')
    return [files[v] for v in sorted(files)]


def applied_history(name, owner, chain):
    db = 'checkinn_' + owner
    if psql(name, 'postgres', f"SELECT 1 FROM pg_database WHERE datname='{db}'") != '1':
        raise SystemExit(f'{db} does not exist; initialize the volume with docker/init-test-canonical.py first.')
    if psql(name, db, "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL") != 't':
        raise SystemExit(f'{db} has no canonical V1 history; refusing to migrate it.')
    rows = [line.split('|') for line in
            psql(name, db, 'SELECT version, script, type, success FROM flyway_schema_history ORDER BY installed_rank').splitlines()]
    expected = [[str(i + 1), script, 'SQL', 't'] for i, script in enumerate(chain)]
    if not rows or rows[0] != expected[0]:
        raise SystemExit(f'{db} has no successful canonical V1 history; refusing to migrate it.')
    if len(rows) > len(chain) or rows != expected[:len(rows)]:
        raise SystemExit(f'{db} history is not a successful V1..Vk prefix of the canonical folder; refusing.')
    return len(rows)


def flyway(owner, command, secret):
    env = dict(os.environ, FLYWAY_PASSWORD=secret)
    return run(['docker', 'run', '--rm', '--network', NETWORK, '-e', 'FLYWAY_PASSWORD',
                '-v', str(location(owner)).replace('\\', '/') + ':/flyway/sql:ro', FLYWAY_IMAGE,
                f'-url=jdbc:postgresql://postgres-test:5432/checkinn_{owner}?currentSchema=public',
                '-user=checkinn_test', '-locations=filesystem:/flyway/sql', '-defaultSchema=public', '-schemas=public',
                '-baselineOnMigrate=false', '-cleanDisabled=true', '-outOfOrder=false', '-validateOnMigrate=true',
                command], env=env)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--dry-run', action='store_true', help='report pending files per owner without applying them')
    args = parser.parse_args()
    secret = password()
    name = container()
    plans = {owner: (chain, applied_history(name, owner, chain)) for owner, chain in
             ((owner, canonical_chain(owner)) for owner in OWNERS)}
    applied_any = False
    for owner, (chain, applied) in plans.items():
        pending = chain[applied:]
        if not pending:
            flyway(owner, 'validate', secret)
            print(f'{owner}: up to date at V{applied}, validated')
            continue
        if args.dry_run:
            print(f'{owner}: at V{applied}, pending: {", ".join(pending)}')
            continue
        flyway(owner, 'migrate', secret)
        flyway(owner, 'validate', secret)
        now = applied_history(name, owner, chain)
        if now != len(chain):
            raise SystemExit(f'{owner}: expected history V1..V{len(chain)} after migrate, found V1..V{now}')
        applied_any = True
        print(f'{owner}: applied {", ".join(pending)} (now V{now}), validated')
    if applied_any:
        print('Rebuild/restart the migrated owner services: ./stack.ps1 -Test -Action Up -Scope App')


if __name__ == '__main__':
    main()
