"""Seeds a year of demo bookings, payments and revenue records for hotels created by hotel-seed.py.

Bookings belong to the seeded guests and to two hotels of each seeded owner. Most completed stays end shortly
before a review the same guest already left for that hotel; the reviews themselves are not changed. Upcoming stays
also take rooms out of the hotel inventory. Run hotel-seed.py first.

This is sample data. It is written straight to the booking, revenue and hotel databases, so no event, email or
loyalty point is produced. VNPay transaction numbers start with SEED and exist at no payment provider.

Dates are fixed around REFERENCE_DATE and row ids are derived from --seed, so a re-run inserts nothing new and
--purge removes what this script created and gives the rooms back.

    python -X utf8 docker/booking-seed.py
    python -X utf8 docker/booking-seed.py --purge
    python -X utf8 docker/booking-seed.py --supabase    # hosted databases of docker/.env; also accepts --purge
"""
import argparse
from collections import Counter, defaultdict
from datetime import date, datetime, time, timedelta, timezone
import importlib.util
from pathlib import Path
import random

ROOT = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('hotel_seed', ROOT / 'hotel-seed.py')
hotel_seed = importlib.util.module_from_spec(spec)
spec.loader.exec_module(hotel_seed)
q, sid, psql, Rows, id_list = (hotel_seed.q, hotel_seed.sid, hotel_seed.psql, hotel_seed.Rows, hotel_seed.id_list)

HOTEL_SEED = 'checkinn-demo-hotels-v1'
REFERENCE_DATE = date(2026, 12, 28)
LAST_CHECK_IN = date(2027, 2, 20)
# The nightly job turns paid stays without a check-in into NO_SHOW; on-site ones are left alone by it.
FIRST_PREPAID_CHECK_IN = date(2027, 2, 8)
VIETNAM = timezone(timedelta(hours=7))
HOTELS_PER_OWNER = 2
EXTRA_COMPLETED, CANCELLED, NO_SHOW, UPCOMING = 110, 44, 8, 60
POLICY_VERSION = 'STANDARD_24H_V1'
POLICY = (f'{POLICY_VERSION}: Hủy miễn phí trước giờ nhận phòng ít nhất 24 giờ; hoàn tiền cần ADMIN duyệt. '
          'Trong 24 giờ hoặc đã nhận phòng: liên hệ hỗ trợ.')
REQUESTS = ['Cho mình phòng tầng cao nếu được.', 'Mình đến muộn, khoảng 21 giờ.', 'Cần thêm một chiếc gối.',
            'Đi cùng người lớn tuổi, xin phòng gần thang máy.', 'Xin phòng yên tĩnh, xa đường.']


def local(day, hour, minute=0):
    return datetime.combine(day, time(hour, minute), VIETNAM)


def naive_utc(moment):
    return moment.astimezone(timezone.utc).replace(tzinfo=None).isoformat()


def naive_local(moment):
    return moment.astimezone(VIETNAM).replace(tzinfo=None).isoformat()


class Planner:
    """Chooses stays so that no guest is in two hotels at once and no room type is oversold."""

    def __init__(self, seed, hotels):
        self.seed, self.rng = seed, random.Random(seed)
        self.hotels = hotels
        self.guest_stays, self.room_nights, self.bookings = defaultdict(list), Counter(), []

    def opened(self, hotel):
        return datetime.fromisoformat(hotel['createdAt']).astimezone(VIETNAM).date() + timedelta(days=1)

    def guest_free(self, guest, check_in, check_out):
        gap = timedelta(days=1)
        return all(check_out + gap <= start or check_in >= end + gap for start, end in self.guest_stays[guest])

    def add(self, kind, hotel, guest, check_in, check_out, lead_days, review_guest=None):
        rng = self.rng
        created_day = max(check_in - timedelta(days=lead_days), self.opened(hotel))
        if check_in < self.opened(hotel) + timedelta(days=1) or created_day >= check_in:
            return False
        if not self.guest_free(guest, check_in, check_out):
            return False
        order = rng.choices(range(len(hotel['rooms'])), weights=[5, 4, 2, 1][:len(hotel['rooms'])])[0]
        room = hotel['rooms'][order]
        quantity = 2 if room['totalRooms'] >= 6 and rng.random() < 0.08 else 1
        nights = [check_in + timedelta(days=n) for n in range((check_out - check_in).days)]
        takes_room = kind in ('CHECKED_OUT', 'NO_SHOW', 'UPCOMING')
        # Half of each room type stays free, so seeded stays never make a demo search come back empty.
        limit = max(1, room['totalRooms'] // 2)
        if takes_room and any(self.room_nights[(hotel['key'], order, night)] + quantity > limit for night in nights):
            return False
        if takes_room:
            for night in nights:
                self.room_nights[(hotel['key'], order, night)] += quantity
        self.guest_stays[guest].append((check_in, check_out))
        prepaid = {'NO_SHOW': True, 'CANCELLED': False,
                   'UPCOMING': check_in >= FIRST_PREPAID_CHECK_IN and rng.random() < 0.6}.get(kind)
        if prepaid is None:
            prepaid = rng.random() < 0.6
        self.bookings.append(dict(
            key=('review', hotel['key'], review_guest) if review_guest is not None else (kind, len(self.bookings)),
            kind=kind, hotel=hotel, guest=guest, check_in=check_in, check_out=check_out, room=room, order=order,
            quantity=quantity, nights=len(nights), prepaid=prepaid,
            created=local(created_day, rng.randint(8, 22), rng.randint(0, 59)),
            adults=rng.randint(1, room['adults']) * quantity,
            children=rng.randint(0, room['children']) * quantity if rng.random() < 0.4 else 0,
            request=rng.choice(REQUESTS) if rng.random() < 0.15 else '', arrival=rng.randint(0, 299)))
        return True

    def fill(self, kind, count, first, last):
        rng, added = self.rng, 0
        for _ in range(count * 60):
            if added == count:
                return
            check_in = first + timedelta(days=rng.randint(0, (last - first).days))
            nights = rng.choices([1, 2, 3, 4], weights=[3, 5, 3, 1])[0]
            lead = (check_in - REFERENCE_DATE).days + rng.randint(1, 20) if kind == 'UPCOMING' else rng.randint(2, 35)
            added += self.add(kind, rng.choice(self.hotels), rng.randrange(len(hotel_seed.CATALOG['guests'])),
                              check_in, check_in + timedelta(days=nights), lead)
        raise RuntimeError(f'Could not place {count} {kind} bookings')

    def plan(self):
        rng = self.rng
        reviewed = [(review['createdAt'], hotel, review['guest']) for hotel in self.hotels for review in hotel['reviews']]
        for created_at, hotel, guest in sorted(reviewed, key=lambda item: (item[0], item[1]['name'])):
            check_out = datetime.fromisoformat(created_at).astimezone(VIETNAM).date() - timedelta(days=rng.randint(1, 3))
            nights = rng.choices([1, 2, 3, 4], weights=[3, 5, 3, 1])[0]
            if check_out < REFERENCE_DATE:
                self.add('CHECKED_OUT', hotel, guest, check_out - timedelta(days=nights), check_out, rng.randint(2, 35),
                         review_guest=guest)
        year_start, yesterday = date(2026, 1, 5), REFERENCE_DATE - timedelta(days=6)
        self.fill('CHECKED_OUT', EXTRA_COMPLETED, year_start, yesterday)
        self.fill('CANCELLED', CANCELLED, year_start, yesterday)
        self.fill('NO_SHOW', NO_SHOW, year_start, yesterday)
        self.fill('UPCOMING', UPCOMING, REFERENCE_DATE + timedelta(days=2), LAST_CHECK_IN)
        return self.bookings


def chosen_hotels():
    by_owner = defaultdict(list)
    for hotel in hotel_seed.all_hotels():
        by_owner[hotel['owner']].append(hotel)
    return [hotel for hotels in by_owner.values() for hotel in hotels[:HOTELS_PER_OWNER]]


def booking_id(seed, booking):
    return sid(seed, 'booking', *booking['key'])


def build(seed, bookings):
    holds, booked, money = Rows(), Rows(), Rows()
    for number, b in enumerate(bookings, start=1):
        ident = booking_id(seed, b)
        hotel, room = b['hotel'], b['room']
        hotel_id, room_id = sid(HOTEL_SEED, 'hotel', hotel['key']), sid(HOTEL_SEED, 'room', hotel['key'], b['order'])
        guest_id, payment_id, hold_id = sid(HOTEL_SEED, 'guest', b['guest']), sid(ident, 'payment'), sid(ident, 'hold')
        cancelled, upcoming = b['kind'] == 'CANCELLED', b['kind'] == 'UPCOMING'
        status = 'CONFIRMED' if upcoming else b['kind']
        total = room['basePrice'] * b['quantity'] * b['nights']
        arrival, departure = local(b['check_in'], 14), local(b['check_out'], 11)
        if b['prepaid']:
            paid_at = b['created'] + timedelta(minutes=3 + number % 7)
        else:
            paid_at = None if cancelled or upcoming else arrival + timedelta(minutes=b['arrival'])
        # A cancellation falls between the booking and the end of the free-cancellation window.
        changed = {'CANCELLED': b['created'] + (arrival - timedelta(days=1) - b['created']) * 0.4,
                   'NO_SHOW': local(b['check_in'] + timedelta(days=1), 2),
                   'CHECKED_OUT': departure}.get(b['kind'], paid_at or b['created'] + timedelta(minutes=1))
        name, username = hotel_seed.CATALOG['guests'][b['guest']], f"{hotel_seed.GUEST_USERNAME_PREFIX}{b['guest'] + 1:02d}"
        created, updated = naive_utc(b['created']), naive_utc(changed)
        reservation = 'V1_RELEASED' if cancelled else 'V1_CONFIRMED'

        holds.add('seed_holds', id=hold_id, room_type_id=room_id, hotel_id=hotel_id, check_in_date=b['check_in'].isoformat(),
                  check_out_date=b['check_out'].isoformat(), quantity=b['quantity'],
                  status='RELEASED' if cancelled else 'CONFIRMED', created_at=b['created'].isoformat(),
                  updated_at=changed.isoformat())
        booked.add('bookings', id=ident, user_id=guest_id, hotel_id=hotel_id, hotel_name=hotel['name'],
                   check_in_date=b['check_in'].isoformat(), check_out_date=b['check_out'].isoformat(), adults=b['adults'],
                   children=b['children'], status=status, total_amount=total, paid_amount=total if paid_at else 0,
                   voucher_discount=0, points_discount_amount=0, contact_name=name,
                   contact_email=f'{username}@example.invalid', contact_phone='0000000000', special_requests=b['request'],
                   hold_id=hold_id, cancellation_policy_version=POLICY_VERSION, check_in_at=arrival.isoformat(),
                   free_cancellation_until=(arrival - timedelta(days=1)).isoformat(),
                   onsite_reservation_status=None if b['prepaid'] else reservation,
                   onsite_attempts=None if b['prepaid'] else 1,
                   paid_reservation_status=reservation if b['prepaid'] else None,
                   paid_reservation_payment_id=payment_id if b['prepaid'] else None,
                   paid_reservation_attempts=1 if b['prepaid'] else None,
                   created_at=created, updated_at=updated)
        booked.add('booking_items', id=sid(ident, 'item'), booking_id=ident, room_type_id=room_id,
                   room_type_name=room['name'], rate_plan_id=room_id, check_in_date=b['check_in'].isoformat(),
                   check_out_date=b['check_out'].isoformat(), quantity=b['quantity'], unit_price=room['basePrice'],
                   nights=b['nights'], subtotal=total, tax_fee=0, cancellation_policy=POLICY, guest_name=name)
        transaction_no = f'SEED-{payment_id[:18]}' if b['prepaid'] else None
        booked.add('payments', id=payment_id, booking_id=ident, amount=total, method='VNPAY' if b['prepaid'] else 'HOTEL',
                   status='CANCELLED' if cancelled else 'COMPLETED' if paid_at else 'ONSITE_PENDING',
                   transaction_id=sid(ident, 'transaction'), vnpay_order_id=payment_id if b['prepaid'] else None,
                   vnpay_create_date=b['created'].strftime('%Y%m%d%H%M%S') if b['prepaid'] else None,
                   vnpay_response_code='00' if b['prepaid'] else None, vnpay_transaction_no=transaction_no,
                   paid_at=naive_utc(paid_at) if paid_at else None,
                   transaction_occurred_at=paid_at.isoformat() if paid_at else None, created_at=created,
                   updated_at=naive_utc(paid_at) if paid_at else updated, unapplied=False)

        stay = dict(hotel_id=hotel_id, room_type_id=room_id, check_in_date=b['check_in'].isoformat(),
                    check_out_date=b['check_out'].isoformat(), nights=b['nights'], rooms=b['quantity'])
        # Version 1 is older than any event the outbox can still send, so a later real change wins.
        money.add('booking_status_records', id=sid(ident, 'status-record'), booking_id=ident, **stay, booking_status=status,
                  event_at=naive_local(changed), created_at=created, event_version=1, last_event_id=sid(ident, 'status-event'))
        if paid_at:
            method, event_id = 'VNPAY' if b['prepaid'] else 'HOTEL', sid(ident, 'payment-event')
            money.add('payment_records', id=sid(ident, 'payment-record'), booking_id=ident, customer_id=guest_id, **stay,
                      amount=total, payment_status='COMPLETED', payment_method=method, paid_at=naive_utc(paid_at),
                      event_at=naive_local(paid_at), created_at=naive_utc(paid_at), event_version=1, last_event_id=event_id)
            money.add('revenue_cash_transactions', id=sid(ident, 'cash'), source_event_id=event_id, source_version=1,
                      payment_id=payment_id, kind='CREDIT', transaction_id=transaction_no or payment_id,
                      occurred_at=paid_at.isoformat(), booking_id=ident, customer_id=guest_id, **stay, amount=total,
                      payment_method=method, recorded_at=paid_at.isoformat())
    return holds, booked, money


# Only holds inserted by this run count, so a re-run cannot take the same rooms twice.
TAKE_ROOMS = """
CREATE TEMP TABLE seed_holds(id uuid, room_type_id uuid, hotel_id uuid, check_in_date date, check_out_date date,
    quantity int, status text, created_at timestamptz, updated_at timestamptz) ON COMMIT DROP;
{rows}
WITH fresh AS (
    INSERT INTO room_holds(id, room_type_id, hotel_id, check_in_date, check_out_date, quantity, status, created_at, updated_at)
    SELECT * FROM seed_holds ON CONFLICT DO NOTHING
    RETURNING room_type_id, check_in_date, check_out_date, quantity, status)
INSERT INTO room_availability(id, room_type_id, date, held, booked, created_at, updated_at)
SELECT gen_random_uuid(), room_type_id, night::date, 0, sum(quantity), now(), now()
FROM fresh, generate_series(check_in_date, check_out_date - 1, interval '1 day') night
WHERE status = 'CONFIRMED' GROUP BY room_type_id, night
ON CONFLICT (room_type_id, date) DO UPDATE SET booked = room_availability.booked + excluded.booked, updated_at = now();
DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM room_availability a JOIN room_types r ON r.id = a.room_type_id
               WHERE a.held + a.booked > r.total_rooms AND r.id IN (SELECT room_type_id FROM seed_holds)) THEN
        RAISE EXCEPTION 'Seeded stays would oversell a room type';
    END IF;
END $$;
"""

GIVE_ROOMS_BACK = """
WITH gone AS (DELETE FROM room_holds WHERE id IN ({ids}) RETURNING room_type_id, check_in_date, check_out_date, quantity, status),
     nights AS (SELECT room_type_id, night::date AS date, sum(quantity) AS rooms
                FROM gone, generate_series(check_in_date, check_out_date - 1, interval '1 day') night
                WHERE status = 'CONFIRMED' GROUP BY room_type_id, night)
UPDATE room_availability a SET booked = greatest(0, a.booked - n.rooms), updated_at = now()
FROM nights n WHERE a.room_type_id = n.room_type_id AND a.date = n.date;
"""


def purge(ids):
    bookings = id_list(ids)
    psql('checkinn_revenue', '\n'.join(f'DELETE FROM {table} WHERE booking_id IN ({bookings});' for table in
                                       ('revenue_cash_transactions', 'payment_records', 'booking_status_records')))
    psql('checkinn_booking', '\n'.join(f'DELETE FROM {table} WHERE {column} IN ({bookings});' for table, column in
                                       (('payments', 'booking_id'), ('booking_items', 'booking_id'), ('bookings', 'id'))))
    psql('checkinn_hotel', GIVE_ROOMS_BACK.format(ids=id_list(sid(ident, 'hold') for ident in ids)))
    print(f'Removed seeded bookings: {len(ids)}')


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--seed', default='checkinn-demo-bookings-v1')
    parser.add_argument('--purge', action='store_true')
    parser.add_argument('--supabase', action='store_true', help='use the hosted databases of docker/.env')
    args = parser.parse_args()
    hotel_seed.HOSTED = args.supabase
    if not args.supabase:
        hotel_seed.verify_isolated()
    hotels = chosen_hotels()
    bookings = Planner(args.seed, hotels).plan()
    ids = [booking_id(args.seed, booking) for booking in bookings]
    if args.purge:
        purge(ids)
        return
    hotel_ids = id_list(sid(HOTEL_SEED, 'hotel', hotel['key']) for hotel in hotels)
    if int(psql('checkinn_hotel', f'SELECT count(*) FROM hotels WHERE id IN ({hotel_ids});')) != len(hotels):
        raise RuntimeError('Run hotel-seed.py first: some of its hotels are missing')
    holds, booked, money = build(args.seed, bookings)
    # Rooms first: an interrupted run then never leaves a confirmed booking without its room.
    psql('checkinn_hotel', TAKE_ROOMS.format(rows='\n'.join(holds.sql())))
    psql('checkinn_booking', '\n'.join(booked.sql()))
    psql('checkinn_revenue', '\n'.join(money.sql()))
    stored = psql('checkinn_booking', f"SELECT status || ' ' || count(*) FROM bookings WHERE id IN ({id_list(ids)}) "
                                      'GROUP BY status ORDER BY status;')
    print(f"Seeded bookings: {len(ids)} in {len(hotels)} hotels ({', '.join(stored.splitlines())})")


if __name__ == '__main__':
    main()
