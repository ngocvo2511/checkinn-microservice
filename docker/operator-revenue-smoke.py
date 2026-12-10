"""Operator revenue reports against the isolated test stack (checkinn-test), synthetic data only.

Legs are created through the real LegProvider gRPC ports (hold, confirm, guest cancel) with an order-service token, so no
payment is needed. A bus departure 10 hours ahead gives a 50% guest refund under BUS_STANDARD_V1.

Scenarios: provider internal endpoints (service identity, raw facts), bus operator report (confirmed seat, guest-cancelled
seat with fee, commission, day and month series), tour operator report (confirmed slot, provider-cancelled departure counts no
revenue), access rules, admin per-operator report and the admin vertical summary.

Needs the App scope up with transport-service, tour-service, revenue-service, regulations-service and hotel-service.
Run from the backend root:

    python -X utf8 docker/operator-revenue-smoke.py
"""
import importlib.util
import json
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP
from pathlib import Path
import uuid

_spec = importlib.util.spec_from_file_location('common', Path(__file__).with_name('travel-smoke-common.py'))
c = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(c)

VIETNAM = timezone(timedelta(hours=7))
SEAT_PRICE = 300000
TOUR_PRICE = 1000000
BUS_REVENUE = SEAT_PRICE + (SEAT_PRICE - SEAT_PRICE // 2)
FORBIDDEN = ('userId', 'ownerUserId', 'orderLegId', 'orderId', 'holdId', 'holdRef', 'seat')


def commission(revenue, rate):
    return int((Decimal(revenue) * Decimal(str(rate))).quantize(Decimal(1), rounding=ROUND_HALF_UP))


def leg(rpc, order, owner, item):
    _, quoted = rpc('Quote', {'item': item}, order)
    leg_id = str(uuid.uuid4())
    _, held = rpc('Hold', {'commandId': str(uuid.uuid4()), 'orderLegId': leg_id, 'ownerUserId': owner,
                           'item': item, 'quote': quoted['quote']}, order)
    _, confirmed = rpc('Confirm', {'commandId': str(uuid.uuid4()), 'holdRef': held['holdRef']}, order)
    return confirmed['legRef'], confirmed['outcome'] == 'CONFIRM_OUTCOME_CONFIRMED'


def internal_get(service, port, path, token=None):
    args = c.COMPOSE + ['exec', '-T', service, 'curl', '-s', '-m', '20', '-w', '\n%{http_code}']
    if token:
        args += ['-H', 'Authorization: Bearer ' + token]
    out = c.run(args + [f'http://localhost:{port}{path}'])
    body, _, code = out.rpartition('\n')
    return int(code), json.loads(body) if body.strip().startswith('{') else None


def cleanup_transport(operator):
    c.sql('checkinn_transport', f"""
        DELETE FROM event_outbox WHERE payload->>'providerRef' IN (SELECT h.id::text FROM seat_holds h JOIN departures d ON d.id = h.departure_id JOIN routes r ON r.id = d.route_id WHERE r.operator_id = '{operator}');
        DELETE FROM seat_allocations WHERE departure_id IN (SELECT d.id FROM departures d JOIN routes r ON r.id = d.route_id WHERE r.operator_id = '{operator}');
        DELETE FROM seat_holds WHERE departure_id IN (SELECT d.id FROM departures d JOIN routes r ON r.id = d.route_id WHERE r.operator_id = '{operator}');
        DELETE FROM departures WHERE route_id IN (SELECT id FROM routes WHERE operator_id = '{operator}');
        DELETE FROM vehicles WHERE operator_id = '{operator}';
        DELETE FROM routes WHERE operator_id = '{operator}';
        DELETE FROM operator_profiles WHERE operator_id = '{operator}'""")


def cleanup_tour(operator):
    c.sql('checkinn_tour', f"""
        DELETE FROM event_outbox WHERE payload->>'providerRef' IN (SELECT h.id::text FROM tour_holds h JOIN tour_departures d ON d.id = h.departure_id JOIN tours t ON t.id = d.tour_id WHERE t.operator_id = '{operator}');
        DELETE FROM tour_holds WHERE departure_id IN (SELECT d.id FROM tour_departures d JOIN tours t ON t.id = d.tour_id WHERE t.operator_id = '{operator}');
        DELETE FROM tour_departures WHERE tour_id IN (SELECT id FROM tours WHERE operator_id = '{operator}');
        DELETE FROM tours WHERE operator_id = '{operator}';
        DELETE FROM operator_profiles WHERE operator_id = '{operator}'""")


def window():
    today = datetime.now(VIETNAM).date()
    return str(today - timedelta(days=1)), str(today + timedelta(days=60))


def check_report(check, report, label, revenue, rate, sold, guest, provider):
    check(report['totalRevenue'] == revenue, f'{label}: revenue follows the rule')
    check(report['totalCommission'] == commission(revenue, rate) and report['totalNetRevenue'] == revenue - commission(revenue, rate),
          f'{label}: commission is rounded half up and net is revenue minus commission')
    check((report['soldUnits'], report['guestCancellations'], report['providerCancellations']) == (sold, guest, provider),
          f'{label}: unit counters match')
    check(sum(point['amount'] for point in report['series']) == revenue, f'{label}: the series sums to the revenue')


def bus(check, key, network, admin, rate_holder):
    prefix = '/api/transport'
    operator, customer = str(uuid.uuid4()), str(uuid.uuid4())
    op = c.jwt(key, operator, 'TRANSPORT_OPERATOR')
    order = c.jwt(key, 'order-service', 'ORDER_SERVICE', audience='transport-service')
    rpc = c.grpc_caller(network, 'transport-service', 'transport-service:9100')
    origin, destination = c.city_pair()
    start_from, start_to = window()
    try:
        c.http('PUT', f'{prefix}/operator/profile', op, {'displayName': 'Operator revenue smoke coaches'})
        _, vehicle = c.http('POST', f'{prefix}/operator/vehicles', op, {'plateLabel': 'ORR-' + operator[:6], 'layoutCode': 'SLEEPER_34_V1'})
        _, made = c.http('POST', f'{prefix}/operator/routes', op, {'originCityId': origin, 'destinationCityId': destination})
        route = made['id']
        c.http('POST', f'{prefix}/operator/routes/{route}/submit', op)
        status, _ = c.http('POST', f'{prefix}/admin/routes/{route}/approve', admin)
        check(status == 200, 'bus: route approved')
        start = datetime.now(VIETNAM).replace(microsecond=0) + timedelta(hours=10)
        status, departure = c.http('POST', f'{prefix}/operator/departures', op, {
            'routeId': route, 'vehicleId': vehicle['id'], 'departureAt': start.isoformat(),
            'arrivalAt': (start + timedelta(hours=6)).isoformat(), 'seatPrice': SEAT_PRICE})
        check(status == 201, 'bus: departure scheduled')
        dep = departure['id']
        kept, ok = leg(rpc, order, customer, {'bus': {'departureId': dep, 'seatCodes': ['A01']}})
        check(ok, 'bus: seat A01 confirmed')
        gone, ok = leg(rpc, order, customer, {'bus': {'departureId': dep, 'seatCodes': ['A02']}})
        check(ok, 'bus: seat A02 confirmed')
        outcome, cancelled = rpc('Cancel', {'commandId': str(uuid.uuid4()), 'legRef': gone, 'initiator': 'CANCEL_INITIATOR_GUEST'}, order)
        check(outcome == 'OK' and cancelled['outcome'] == 'CANCEL_OUTCOME_CANCELLED' and int(cancelled['refundableAmount']) == SEAT_PRICE // 2,
              'bus: guest cancels A02 and gets half back')

        service = c.jwt(key, 'revenue-service', 'REVENUE_SERVICE')
        path = f'/internal/reports/operators/{operator}/sales?from={start_from}&to={start_to}'
        status, facts = internal_get('transport-service', 8093, path, service)
        row = facts['rows'][0] if status == 200 and facts['rows'] else {}
        check(status == 200 and len(facts['rows']) == 1 and row['listingId'] == route
              and (row['confirmedUnits'], row['confirmedAmount']) == (1, SEAT_PRICE)
              and (row['guestCancelledUnits'], row['guestCancelledAmount'], row['guestRefundedAmount']) == (1, SEAT_PRICE, SEAT_PRICE // 2)
              and (row['providerCancelledUnits'], row['providerCancelledAmount']) == (0, 0),
              'bus: provider facts are raw counts and amounts per listing and date')
        check(not any(name in json.dumps(facts) for name in FORBIDDEN) and customer not in json.dumps(facts),
              'bus: provider facts carry no guest, order, hold or seat identifiers')
        check(internal_get('transport-service', 8093, path)[0] == 401, 'bus: provider facts without a token are 401')
        check(internal_get('transport-service', 8093, path, c.jwt(key, 'order-service', 'ORDER_SERVICE'))[0] == 403,
              'bus: provider facts for another service identity are 403')
        check(internal_get('transport-service', 8093, path, op)[0] == 403, 'bus: provider facts for an operator token are 403')
        check(internal_get('transport-service', 8093, path.replace(f'from={start_from}', f'from={start_to}').replace(f'to={start_to}', f'to={start_from}'), service)[0] == 400,
              'bus: from after to is 400')
        status, _ = c.http('GET', f'/internal/reports/operators/{operator}/sales?from={start_from}&to={start_to}', service)
        check(status != 200, 'bus: internal reports are not routed through the gateway')

        status, report = c.http('GET', f'/api/reports/operator/revenue?from={start_from}&to={start_to}&groupBy=MONTH', op)
        check(status == 200 and report['vertical'] == 'BUS' and report['operatorId'] == operator, 'bus: operator report is scoped to the operator')
        rate = report['commissionRate']
        rate_holder.append(rate)
        check_report(check, report, 'bus', BUS_REVENUE, rate, 1, 1, 0)
        listing = report['listings'][0]
        check(len(report['listings']) == 1 and listing['listingId'] == route and listing['revenue'] == BUS_REVENUE
              and listing['soldUnits'] == 1 and listing['guestCancellations'] == 1, 'bus: the route listing has its own figures')
        check(len(report['series']) >= 2 and all(p['periodStart'][8:] == '01' for p in report['series']),
              'bus: MONTH series is zero-filled to month starts')
        status, daily = c.http('GET', f'/api/reports/operator/revenue?from={start_from}&to={start_to}&groupBy=DAY', op)
        check(status == 200 and len(daily['series']) == 62 and sum(p['amount'] for p in daily['series']) == BUS_REVENUE,
              'bus: DAY series has one point per day of the range')
        status, summary = c.http('GET', f'/api/reports/operator/summary?from={start_from}&to={start_to}', op)
        check(status == 200 and summary['totalRevenue'] == BUS_REVENUE and 'series' not in summary, 'bus: summary matches without a series')

        status, _ = c.http('GET', f'/api/reports/operator/revenue?from={start_from}&to={start_to}')
        check(status == 401, 'access: no token is 401')
        status, _ = c.http('GET', f'/api/reports/operator/revenue?from={start_from}&to={start_to}', c.jwt(key, customer, 'CUSTOMER'))
        check(status == 403, 'access: a customer is 403')
        status, _ = c.http('GET', f'/api/reports/operator/revenue?from={start_from}&to={start_to}&operatorId={uuid.uuid4()}', op)
        check(status == 403, 'access: another operator id is 403')
        status, _ = c.http('GET', f'/api/reports/operator/revenue?from={start_to}&to={start_from}', op)
        check(status == 400, 'access: from after to is 400')
        status, _ = c.http('GET', f'/api/reports/admin/operators/{operator}/revenue?vertical=BUS&from={start_from}&to={start_to}', op)
        check(status == 403, 'access: an operator cannot use the admin report')
        status, admin_report = c.http('GET', f'/api/reports/admin/operators/{operator}/revenue?vertical=BUS&from={start_from}&to={start_to}&groupBy=MONTH', admin)
        check(status == 200 and admin_report['totalRevenue'] == BUS_REVENUE and admin_report['vertical'] == 'BUS',
              'admin: the per-operator report returns the same figures')
        status, none = c.http('GET', f'/api/reports/admin/operators/{operator}/revenue?vertical=TOUR&from={start_from}&to={start_to}', admin)
        check(status == 200 and none['totalRevenue'] == 0, 'admin: the same operator id has no tour revenue')
        return operator
    except BaseException:
        cleanup_transport(operator)
        raise


def tour(check, key, network, admin, rate):
    prefix = '/api/tours'
    operator, customer = str(uuid.uuid4()), str(uuid.uuid4())
    op = c.jwt(key, operator, 'TOUR_OPERATOR')
    order = c.jwt(key, 'order-service', 'ORDER_SERVICE', audience='tour-service')
    rpc = c.grpc_caller(network, 'tour-service', 'tour-service:9101')
    city, _ = c.city_pair()
    today = datetime.now(VIETNAM).date()
    start_from, start_to = window()
    try:
        c.http('PUT', f'{prefix}/operator/profile', op, {'displayName': 'Operator revenue smoke tours'})
        _, made = c.http('POST', f'{prefix}/operator/tours', op, {
            'title': 'Operator revenue smoke tour', 'destinationCityId': city, 'durationDays': 1,
            'includedItems': ['Xe đưa đón'], 'policyCode': 'TOUR_FLEX'})
        tour_id = made['id']
        c.http('POST', f'{prefix}/operator/tours/{tour_id}/submit', op)
        status, _ = c.http('POST', f'{prefix}/admin/tours/{tour_id}/approve', admin)
        check(status == 200, 'tour: approved')
        deps = []
        for days in (20, 21):
            day = today + timedelta(days=days)
            status, made = c.http('POST', f'{prefix}/operator/departures', op, {
                'tourId': tour_id, 'startDate': str(day), 'cutoffDate': str(day - timedelta(days=5)),
                'price': TOUR_PRICE, 'capacity': 10, 'minGroupSize': 1})
            check(status == 201, 'tour: departure opened')
            deps.append(made['id'])
        _, ok = leg(rpc, order, customer, {'tour': {'departureId': deps[0], 'slots': 2}})
        check(ok, 'tour: two slots confirmed on the departure that gets cancelled')
        _, ok = leg(rpc, order, customer, {'tour': {'departureId': deps[1], 'slots': 1}})
        check(ok, 'tour: one slot confirmed on the departure that stays')
        status, _ = c.http('POST', f'{prefix}/operator/departures/{deps[0]}/cancel', op, {'reason': 'Operator revenue smoke cancellation'})
        check(status == 200, 'tour: the operator cancels the first departure')

        service = c.jwt(key, 'revenue-service', 'REVENUE_SERVICE')
        status, facts = internal_get('tour-service', 8094, f'/internal/reports/operators/{operator}/sales?from={start_from}&to={start_to}', service)
        totals = facts['rows'] if status == 200 else []
        confirmed = sum(r['confirmedUnits'] for r in totals)
        provider = sum(r['providerCancelledUnits'] for r in totals)
        check(status == 200 and len(facts['rows']) == 2 and confirmed == 1 and provider == 2
              and sum(r['providerCancelledAmount'] for r in totals) == 2 * TOUR_PRICE,
              'tour: provider facts count the cancelled departure as provider-cancelled')
        check(internal_get('tour-service', 8094, f'/internal/reports/operators/{operator}/sales?from={start_from}&to={start_to}', c.jwt(key, 'booking-service', 'BOOKING_SERVICE'))[0] == 403,
              'tour: provider facts for another service identity are 403')

        status, report = c.http('GET', f'/api/reports/operator/revenue?from={start_from}&to={start_to}&groupBy=YEAR', op)
        check(status == 200 and report['vertical'] == 'TOUR' and report['operatorId'] == operator, 'tour: operator report is scoped to the tour vertical')
        check_report(check, report, 'tour', TOUR_PRICE, report['commissionRate'], 1, 0, 2)
        check(report['commissionRate'] == rate, 'tour: the same commission rate applies to both verticals')
        status, bus_view = c.http('GET', f'/api/reports/operator/revenue?from={start_from}&to={start_to}', c.jwt(key, operator, 'TRANSPORT_OPERATOR'))
        check(status == 200 and bus_view['vertical'] == 'BUS' and bus_view['totalRevenue'] == 0, 'tour: a transport role never sees tour sales')
    except BaseException:
        cleanup_tour(operator)
        raise
    return operator


def main():
    for service in ['transport-service', 'tour-service', 'revenue-service']:
        c.verify_running_clone(service)
    key, network = c.secret()
    check = c.Checks()
    admin = c.jwt(key, str(uuid.uuid4()), 'ADMIN')
    start_from, start_to = window()
    bus_operator = tour_operator = None
    rates = []
    try:
        bus_operator = bus(check, key, network, admin, rates)
        tour_operator = tour(check, key, network, admin, rates[0])
        status, verticals = c.http('GET', f'/api/reports/admin/verticals?from={start_from}&to={start_to}', admin)
        lines = {v['vertical']: v for v in verticals['verticals']} if status == 200 else {}
        check(status == 200 and set(lines) == {'HOTEL', 'BUS', 'TOUR'} and verticals['commissionRate'] == rates[0],
              'admin: the vertical summary lists hotel, bus and tour')
        check(not lines['BUS']['unavailable'] and lines['BUS']['revenue'] >= BUS_REVENUE
              and lines['BUS']['commission'] + lines['BUS']['netRevenue'] == lines['BUS']['revenue'],
              'admin: the bus line includes the smoke seats and splits commission from net')
        check(not lines['TOUR']['unavailable'] and lines['TOUR']['revenue'] >= TOUR_PRICE, 'admin: the tour line includes the smoke slot')
        hotel_status, hotel = c.http('GET', f'/api/reports/admin/summary?from={start_from}&to={start_to}', admin)
        # The hotel admin summary refuses with 503 REPORT_RECONCILIATION_REQUIRED on clones holding historical cash rows; the
        # vertical line must then degrade to unavailable while bus and tour stay served.
        if hotel_status == 200:
            check(not lines['HOTEL']['unavailable'] and lines['HOTEL']['revenue'] == round(hotel['totalRevenue']),
                  'admin: the hotel line equals the existing hotel admin summary')
        else:
            check(lines['HOTEL']['unavailable'] and lines['HOTEL']['revenue'] is None,
                  'admin: a failing hotel summary degrades only the hotel line')
        status, _ = c.http('GET', f'/api/reports/admin/verticals?from={start_from}&to={start_to}', c.jwt(key, str(uuid.uuid4()), 'CUSTOMER'))
        check(status == 403, 'admin: the vertical summary is admin only')
    finally:
        if bus_operator:
            cleanup_transport(bus_operator)
        if tour_operator:
            cleanup_tour(tour_operator)
    print(f'PASSED {check.passed} operator revenue checks')


if __name__ == '__main__':
    main()
