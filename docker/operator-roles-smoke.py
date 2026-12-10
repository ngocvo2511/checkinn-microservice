"""Operator roles on the Test overlay (checkinn-test), synthetic accounts only.

Registers a customer per operator type, promotes them through the admin role-change API (not SQL), and checks that the
canonical users_role_check accepts TRANSPORT_OPERATOR and TOUR_OPERATOR, that the issued tokens carry the role and that
the operator endpoints, the revenue operator report and the cross-vertical denial behave. Also checks the admin
vertical summary and the admin hotel summary answer 200.

The ADMIN fixture and email verification are prepared in SQL because registration cannot create admins.
Needs docker/migrate-test-canonical.py applied (canonical V5) and the App scope up.
Run from the backend root:  python -X utf8 docker/operator-roles-smoke.py [--keep STATE.json]
--keep leaves the accounts in place and writes their credentials to STATE.json (mode 600) for browser journeys.
"""
import base64
import importlib.util
import json
import os
import secrets
import sys
import uuid
from datetime import date, timedelta
from pathlib import Path

_spec = importlib.util.spec_from_file_location('common', Path(__file__).with_name('travel-smoke-common.py'))
c = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(c)


def claims(token):
    part = token.split('.')[1]
    return json.loads(base64.urlsafe_b64decode(part + '=' * (-len(part) % 4)))


def main():
    keep = sys.argv[sys.argv.index('--keep') + 1] if '--keep' in sys.argv else None
    check = c.Checks()
    prefix = 'oprole' + uuid.uuid4().hex[:10]
    password = secrets.token_urlsafe(18)
    users = {}
    try:
        for label in ('admin', 'transport', 'tour', 'customer'):
            username = f'{prefix}{label}'
            code, body = c.http('POST', '/api/auth/register', body={
                'username': username, 'email': username + '@example.invalid', 'password': password,
                'fullName': 'Synthetic operator fixture'})
            check(code == 200 and isinstance(body.get('userId'), str), f'register {label}')
            users[label] = {'username': username, 'email': username + '@example.invalid', 'id': str(uuid.UUID(body['userId']))}
        c.sql('checkinn_user', f"UPDATE users SET is_email_verified=true WHERE username LIKE '{prefix}%'")
        c.sql('checkinn_user', f"UPDATE users SET role='ADMIN' WHERE id='{users['admin']['id']}'")

        def login(label):
            code, body = c.http('POST', '/api/auth/login', body={'usernameOrEmail': users[label]['email'], 'password': password})
            check(code == 200, f'login {label}')
            return body

        admin = login('admin')['token']
        for label, role in (('transport', 'TRANSPORT_OPERATOR'), ('tour', 'TOUR_OPERATOR')):
            code, _ = c.http('PUT', f"/api/user/admin/users/{users[label]['id']}/role", admin, {'role': role})
            check(code == 200, f'admin role change to {role} accepted by the role check')
            check(c.sql('checkinn_user', f"SELECT role FROM users WHERE id='{users[label]['id']}'") == role, f'{role} persisted')
        code, _ = c.http('PUT', f"/api/user/admin/users/{users['customer']['id']}/role", admin, {'role': 'ADMIN'})
        check(code == 400, 'ADMIN is not assignable through the role-change API')
        code, _ = c.http('PUT', f"/api/user/admin/users/{users['transport']['id']}/role",
                         login('customer')['token'], {'role': 'TOUR_OPERATOR'})
        check(code == 403, 'a customer cannot change roles')

        transport = login('transport')['token']
        tour = login('tour')['token']
        check(claims(transport)['role'] == 'TRANSPORT_OPERATOR' and claims(tour)['role'] == 'TOUR_OPERATOR', 'tokens carry operator roles')
        check(c.http('GET', '/api/transport/operator/profile', transport)[0] in (200, 404), 'transport operator reaches transport operator API')
        check(c.http('GET', '/api/tours/operator/profile', tour)[0] in (200, 404), 'tour operator reaches tour operator API')
        check(c.http('GET', '/api/tours/operator/profile', transport)[0] == 403, 'transport operator denied tour operator API')
        check(c.http('GET', '/api/transport/operator/profile', tour)[0] == 403, 'tour operator denied transport operator API')

        today = date.today()
        window = f'from={today - timedelta(days=30)}&to={today}'
        check(c.http('GET', f'/api/reports/operator/revenue?{window}', transport)[0] == 200, 'transport operator revenue report 200')
        check(c.http('GET', f'/api/reports/operator/revenue?{window}', tour)[0] == 200, 'tour operator revenue report 200')
        check(c.http('GET', f"/api/reports/operator/revenue?{window}&operatorId={users['tour']['id']}", transport)[0] == 403,
              'operator cannot read another operator revenue')
        check(c.http('GET', f'/api/reports/admin/verticals?{window}', transport)[0] == 403, 'operator denied admin verticals')
        code, body = c.http('GET', f'/api/reports/admin/verticals?{window}', admin)
        check(code == 200, 'admin verticals 200')
        check('HOTEL' in json.dumps(body), 'admin verticals lists HOTEL')
        check(c.http('GET', f'/api/reports/admin/summary?{window}', admin)[0] == 200, 'admin hotel summary 200')

        if keep:
            fd = os.open(keep, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, 'w') as handle:
                json.dump({'password': password, 'prefix': prefix, 'users': users}, handle)
            print(json.dumps({'kept': keep}))
            prefix = None
    finally:
        if prefix:
            ids = f"SELECT id FROM users WHERE username LIKE '{prefix}%'"
            c.sql('checkinn_user', f"DELETE FROM otps WHERE email LIKE '{prefix}%@example.invalid'; "
                  f"DELETE FROM user_profiles WHERE user_id IN ({ids}); DELETE FROM users WHERE username LIKE '{prefix}%'")
    print(json.dumps({'passed': check.passed}))


if __name__ == '__main__':
    main()
