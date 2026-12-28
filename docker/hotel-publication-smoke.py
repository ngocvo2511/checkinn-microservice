"""Public hotel REST visibility and authorized preview on generated clone fixtures only."""
import importlib.util
import json
from pathlib import Path
import subprocess
import time
import uuid

spec = importlib.util.spec_from_file_location('security', Path(__file__).with_name('booking-security-smoke.py'))
h = importlib.util.module_from_spec(spec)
spec.loader.exec_module(h)


def main():
    h.verify_running_clone('hotel-service')
    config = json.loads(h.run(h.COMPOSE + ['config', '--format', 'json']))
    if config['services']['notification-service']['environment']['SPRING_MAIL_HOST'] != 'mailpit':
        raise RuntimeError('Mailpit required')
    key = config['services']['hotel-service']['environment']['SECRET_KEY']
    owner, other, admin = [str(uuid.uuid4()) for _ in range(3)]
    marker = 'Synthetic-publication-' + uuid.uuid4().hex
    states = [('APPROVED', True), ('APPROVED', False), ('DRAFT', True), ('PENDING', True), ('REJECTED', True)]
    fixtures = [(str(uuid.uuid4()), status, active) for status, active in states]
    review_pending, review_approved = str(uuid.uuid4()), str(uuid.uuid4())
    integrity_fixtures = [(review_pending, 'PENDING', False), (review_approved, 'APPROVED', True)]
    ids = {row[0] for row in fixtures}
    all_ids = ids | {review_pending, review_approved}
    manifest = Path(__file__).parent / 'logs/hotel-publication-last-fixture.json'
    manifest.parent.mkdir(parents=True, exist_ok=True)
    manifest.write_text(json.dumps({'hotels': sorted(all_ids), 'owner': owner, 'marker': marker}), encoding='utf-8')

    def check(ok, case):
        print(json.dumps({'case': case, 'result': 'PASS' if ok else 'FAIL'}), flush=True)
        if not ok: raise AssertionError('Hotel publication regression')

    def api(path, actor=None, role='OWNER', direct=True, extra='', method='GET', json_body=None, form=None):
        base = 'http://localhost:8083' if direct else 'http://api-gateway:8080/api/hotel'
        auth = 'Authorization: Bearer ' + h.token(key, actor, role) + '\n' if actor else ''
        payload = ['-X', method]
        if json_body is not None:
            extra += 'Content-Type: application/json\n'
            payload += ['--data-raw', json.dumps(json_body)]
        for name, value in (form or {}).items():
            payload += ['--form-string', name + '=' + value]
        result = subprocess.run(h.COMPOSE + ['exec', '-T', 'hotel-service', 'curl', '-sS', '--max-time', '20', '-H', '@-']
                                + payload + ['-w', '\n%{http_code}', base + path], input=auth + extra, capture_output=True, text=True,
                                encoding='utf-8', timeout=30)
        if result.returncode: raise RuntimeError('Hotel test HTTP transport failed')
        body, status = result.stdout.rsplit('\n', 1)
        try: return int(status), json.loads(body) if body else None
        except ValueError: return int(status), body

    for attempt in range(40):
        if api('/cities', direct=False)[0] == 200: break
        time.sleep(1)
    else: raise RuntimeError('Gateway discovery unavailable')
    city = str(uuid.UUID(h.sql('checkinn_hotel', 'SELECT city_id FROM hotels LIMIT 1')))
    try:
        for hotel, status, active in fixtures + integrity_fixtures:
            created = h.sql('checkinn_hotel', "INSERT INTO hotels SELECT (jsonb_populate_record(NULL::hotels,to_jsonb(h)||jsonb_build_object('id','"
                            + hotel + "','owner_id','" + owner + "','name','" + marker + "','is_active'," + str(active).lower()
                            + ",'approved_status','" + status + "','created_at',now(),'updated_at',now(),'tax_id','SYNTHETIC-TAX-OLD'"
                            + ",'business_license_file_path',NULL,'operation_license_file_path',NULL,'owner_identity_front_path',NULL"
                            + ",'owner_identity_back_path',NULL))).* FROM hotels h LIMIT 1 RETURNING id")
            if created.splitlines()[0] != hotel: raise RuntimeError('Synthetic hotel creation failed')
        for direct in [True, False]:
            surface = 'direct' if direct else 'gateway'
            for hotel, status, active in fixtures:
                label = surface + ' ' + status + (' active' if active else ' inactive')
                expected = 200 if active and status == 'APPROVED' else 404
                check(api('/hotels/' + hotel, direct=direct)[0] == expected, label + ' public detail')
                check(api('/hotels/' + hotel, owner, direct=direct)[0] == expected, label + ' public detail stays public for owner')
                check(api('/hotels/' + hotel + '/preview', direct=direct)[0] == 401, label + ' anonymous preview denied')
                code, body = api('/hotels/' + hotel + '/preview', owner, direct=direct)
                check(code == 200 and body['id'] == hotel and body['approvedStatus'] == status and body['isActive'] == active,
                      label + ' owner preview preserves state')
                check(api('/hotels/' + hotel + '/preview', admin, 'ADMIN', direct=direct)[0] == 200, label + ' admin preview')
                check(api('/hotels/' + hotel + '/preview', other, direct=direct, extra='X-User-Id: ' + owner + '\nX-Is-Admin: true\n')[0] == 403,
                      label + ' forged identity cannot preview')
                check(api('/hotels/' + hotel + '/preview', other, 'CUSTOMER', direct=direct)[0] == 403, label + ' unrelated customer denied')
            for path in ['/hotels', '/hotels/search?name=' + marker, '/hotels/city/' + city]:
                code, rows = api(path, direct=direct)
                visible = {row['id'] for row in rows} & ids if isinstance(rows, list) else set()
                check(code == 200 and visible == {fixtures[0][0]}, surface + ' public list applies active and approval: ' + path.split('?')[0].split('/')[2 if path.startswith('/hotels/city') else 1])
            for path in ['/hotels/owner', '/hotels/owner/' + city]:
                code, rows = api(path, owner, direct=direct)
                check(code == 200 and {row['id'] for row in rows} == all_ids, surface + ' own list retains unpublished hotels')
            check(api('/hotels/' + str(uuid.uuid4()) + '/preview', owner, direct=direct)[0] == 404, surface + ' missing preview returns 404')
        approval_integrity(api, check, owner, admin, review_pending, review_approved)
    finally:
        listed = "('" + "','".join(sorted(all_ids)) + "')"
        h.sql('checkinn_hotel', "DELETE FROM hotel_legal_change_requests WHERE hotel_id IN " + listed + " AND owner_id='" + owner + "'")
        h.sql('checkinn_hotel', "DELETE FROM hotel_policies WHERE hotel_id IN " + listed)
        h.sql('checkinn_hotel', "DELETE FROM hotels WHERE id IN " + listed + " AND owner_id='" + owner + "' AND name='" + marker + "'")
    check(h.sql('checkinn_hotel', "SELECT count(*) FROM hotels WHERE id IN ('" + "','".join(sorted(all_ids)) + "')") == '0', 'synthetic hotel cleanup')


def approval_integrity(api, check, owner, admin, pending_hotel, approved_hotel):
    def revision(hotel):
        code, rows = api('/hotels/pending', admin, 'ADMIN')
        match = [row for row in rows if row['id'] == hotel] if code == 200 else []
        if len(match) != 1: raise RuntimeError('Pending hotel not listed')
        return match[0]['revision']

    category = h.sql('checkinn_hotel', 'SELECT name FROM policy_category_types ORDER BY name LIMIT 1').splitlines()[0]
    loaded = revision(pending_hotel)
    code, _ = api('/hotels/' + pending_hotel + '/policies', owner, method='POST',
                  json_body={'category': category, 'content': 'Synthetic cancellation policy'})
    check(code == 200, 'owner policy edit on PENDING hotel')
    check(revision(pending_hotel) > loaded, 'policy edit bumps the approval revision')
    check(api('/hotels/' + pending_hotel + '/approve?revision=' + str(loaded), admin, 'ADMIN', method='PUT')[0] == 409,
          'stale approve after policy edit refused')
    check(api('/hotels/' + pending_hotel + '/reject?revision=' + str(loaded), admin, 'ADMIN', method='POST',
              json_body={'approve': False, 'note': 'Synthetic note'})[0] == 409, 'stale reject after policy edit refused')
    check(api('/hotels/' + pending_hotel + '/reject?revision=' + str(revision(pending_hotel)), admin, 'ADMIN', method='POST',
              json_body={'approve': False, 'note': ''})[0] == 400, 'reject without a reason refused')
    check(revision(pending_hotel) > loaded, 'hotel stays PENDING after refused reject')
    check(api('/hotels/' + pending_hotel + '/approve?revision=' + str(revision(pending_hotel)), admin, 'ADMIN', method='PUT')[0] == 200,
          'approve with reloaded revision')

    current = int(h.sql('checkinn_hotel', "SELECT revision FROM hotels WHERE id='" + approved_hotel + "'").splitlines()[0])
    check(api('/hotels/' + approved_hotel + '/reject?revision=' + str(current), admin, 'ADMIN', method='POST',
              json_body={'approve': False, 'note': 'Synthetic note'})[0] == 409, 'reject of APPROVED hotel refused')
    check(api('/hotels/' + approved_hotel)[0] == 200, 'hotel stays public after refused reject')

    code, body = api('/hotels/' + approved_hotel, owner, method='PUT', json_body={'name': 'Synthetic renamed', 'taxId': 'SYNTHETIC-TAX-NEW'})
    check(code == 409 and body['code'] == 'LEGAL_CHANGE_REVIEW_REQUIRED', 'direct legal edit of APPROVED hotel refused')
    code, request = api('/hotels/' + approved_hotel + '/legal-changes', owner, method='POST', form={'taxId': 'SYNTHETIC-TAX-NEW'})
    check(code == 200 and request['status'] == 'PENDING', 'owner submits legal change request')
    check(api('/hotels/' + approved_hotel + '/legal-changes', str(uuid.uuid4()))[0] == 403, 'non-owner cannot read legal changes')
    check(api('/hotels/' + approved_hotel)[0] == 200, 'hotel stays public while legal change is open')
    check(api('/hotels/' + approved_hotel + '/documents', owner)[1]['taxId'] == 'SYNTHETIC-TAX-OLD', 'approved tax id stays live')
    code, queue = api('/hotels/legal-changes/pending', admin, 'ADMIN')
    check(code == 200 and any(item['id'] == request['id'] for item in queue), 'admin queue lists the request')
    check(api('/hotels/legal-changes/pending', owner)[0] == 403, 'owner cannot read the admin queue')
    check(api('/hotels/legal-changes/' + request['id'] + '/approve', owner, method='POST')[0] == 403, 'owner cannot approve')
    check(api('/hotels/legal-changes/' + request['id'] + '/approve', admin, 'ADMIN', method='POST')[0] == 200, 'admin approves legal change')
    check(api('/hotels/' + approved_hotel + '/documents', owner)[1]['taxId'] == 'SYNTHETIC-TAX-NEW', 'approved legal change shows the new value')
    check(api('/hotels/' + approved_hotel)[0] == 200, 'hotel stays public after legal change approval')


if __name__ == '__main__':
    try: main()
    except Exception as error:
        print(json.dumps({'result': 'ERROR', 'type': type(error).__name__}), flush=True)
        raise SystemExit(1)
