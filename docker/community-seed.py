"""Seeds demo community posts, comments and likes written by the guests of hotel-seed.py.

Three kinds of posts: attractions (texts in seed-data/social-posts.json), travel questions and tips, and verified
stays that reuse the review the same guest left for the hotel. Stays need the bookings of booking-seed.py.

Attractions are real places, so each has its own text, and their posts carry no star rating and no complaint.
Accounts of real users are never used as authors, and nothing is written in the name of an administrator.

Dates are fixed around the reference date of booking-seed.py and row ids are derived from --seed, so a re-run inserts
nothing new. --purge removes the seeded posts with every comment, like and report on them.

    python -X utf8 docker/community-seed.py
    python -X utf8 docker/community-seed.py --purge
    python -X utf8 docker/community-seed.py --supabase    # hosted databases of docker/.env; also accepts --purge
"""
import argparse
from datetime import datetime, time, timedelta
import importlib.util
import json
from pathlib import Path
import random
import unicodedata

ROOT = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('booking_seed', ROOT / 'booking-seed.py')
booking_seed = importlib.util.module_from_spec(spec)
spec.loader.exec_module(booking_seed)
hotel_seed = booking_seed.hotel_seed
q, sid, psql, Rows, id_list = booking_seed.q, booking_seed.sid, booking_seed.psql, booking_seed.Rows, booking_seed.id_list

BOOKING_SEED = 'checkinn-demo-bookings-v1'
TEXTS = json.loads((ROOT / 'seed-data' / 'social-posts.json').read_text(encoding='utf-8'))
END = datetime.combine(booking_seed.REFERENCE_DATE, time(0), booking_seed.VIETNAM)
DAYS = 90
RECENT_DAYS = 24
STAY_POSTS = 40
STAY_OPENINGS = ['Vừa về sau {nights} đêm ở {hotel}. ', '{hotel}, {nights} đêm. ', 'Ghi lại chuyến vừa rồi ở {hotel}: ',
                 'Mình ở {hotel} {nights} đêm. ']
REPORT_NOTES = [('MISLEADING', 'Thông tin có thể đã cũ'), ('SPAM', 'Nội dung giống một bài khác'), ('OTHER', None)]


def load_places():
    """Attractions with a photo, best known first, so a shared name means the best known place."""
    rows = psql('checkinn_place', """
        SELECT json_build_object('id', id, 'name', name, 'cover', cover_image_url)
        FROM places WHERE cover_image_url LIKE 'https://%' AND NOT hidden
          AND category IN ('ATTRACTION', 'HISTORICAL', 'ENTERTAINMENT')
        ORDER BY priority DESC NULLS LAST, md5(id::text);""")
    return [json.loads(line) for line in rows.splitlines()]


def place_posts(places):
    found = {}
    for place in places:
        found.setdefault(unicodedata.normalize('NFC', place['name']), place)
    return [(('place', name), found[name], body) for name, body in TEXTS['places'].items() if name in found]


def stay_posts(rng):
    bookings = booking_seed.Planner(BOOKING_SEED, booking_seed.chosen_hotels()).plan()
    stays = []
    for booking in bookings:
        if booking['key'][0] != 'review' or booking['check_out'] < (END - timedelta(days=DAYS)).date():
            continue
        review = next(r for r in booking['hotel']['reviews'] if r['guest'] == booking['guest'])
        if review['rating'] >= 7:
            stays.append((booking, review))
    stored = set(psql('checkinn_booking', "SELECT id FROM bookings WHERE status = 'CHECKED_OUT' AND id IN "
                      f"({id_list(booking_seed.booking_id(BOOKING_SEED, b) for b, _ in stays)});").splitlines())
    stays = [s for s in stays if booking_seed.booking_id(BOOKING_SEED, s[0]) in stored]
    return rng.sample(stays, min(STAY_POSTS, len(stays)))


class Community:
    def __init__(self, seed):
        self.seed, self.rng, self.rows = seed, random.Random(seed), Rows()
        self.guests = [sid(booking_seed.HOTEL_SEED, 'guest', i) for i in range(len(hotel_seed.CATALOG['guests']))]
        self.published = []

    def moment(self, days=DAYS):
        day = END - timedelta(days=days) + timedelta(days=self.rng.uniform(0, days))
        day = day.replace(hour=self.rng.choice([7, 8, 11, 12, 17, 19, 20, 21, 22]), minute=self.rng.randint(0, 59))
        return min(day, END - timedelta(hours=3))

    def post(self, key, kind, author, body, created, photo=None, place=None, hotel=None, booking=None):
        rng, post_id, at = self.rng, sid(self.seed, 'post', *key), created.isoformat()
        self.published.append(post_id)
        self.rows.add('posts', id=post_id, author_id=author, body=body, place_id=place, rating=None, hotel_id=hotel,
                      stay_booking_id=booking, verified_stay=booking is not None, status='PUBLISHED', created_at=at,
                      updated_at=at, status_changed_at=at)
        if photo:
            self.rows.add('post_media', id=sid(post_id, 'media'), uploader_id=author, post_id=post_id, url=photo,
                          object_name=f'social/seed/{post_id}.jpg', mime_type='image/jpeg', size_bytes=250_000,
                          display_order=0, status='ATTACHED', created_at=at, pending_since=None)
        others = [guest for guest in self.guests if guest != author]
        for guest in rng.sample(others, min(len(others), int(rng.triangular(0, 34, 7)))):
            self.rows.add('post_likes', post_id=post_id, user_id=guest, created_at=self.later(created, 6000))
        count = rng.choices([0, 1, 2, 3, 4], weights=[25, 30, 25, 13, 7])[0]
        texts = rng.sample(TEXTS['comments'][kind], count)
        for order, (guest, text) in enumerate(zip(rng.sample(others, count), texts)):
            moment = self.later(created, 4000)
            self.rows.add('comments', id=sid(post_id, 'comment', order), post_id=post_id, author_id=guest, body=text,
                          status='PUBLISHED', created_at=moment, updated_at=moment, status_changed_at=moment)
        return post_id

    def later(self, created, minutes):
        return min(END, created + timedelta(minutes=self.rng.randint(4, minutes))).isoformat()

    def build(self, places, stays):
        rng = self.rng
        for key, place, body in places:
            self.post(key, 'place', rng.choice(self.guests), body, self.moment(), photo=place['cover'], place=place['id'])
        for order, body in enumerate(TEXTS['general']):
            self.post(('general', order), 'general', rng.choice(self.guests), body, self.moment())
        # These mention the current season.
        for order, body in enumerate(TEXTS['recent']):
            self.post(('recent', order), 'general', rng.choice(self.guests), body, self.moment(days=RECENT_DAYS))
        for booking, review in stays:
            hotel, ident = booking['hotel'], booking_seed.booking_id(BOOKING_SEED, booking)
            author, hotel_id = sid(booking_seed.HOTEL_SEED, 'guest', booking['guest']), sid(booking_seed.HOTEL_SEED, 'hotel', hotel['key'])
            invited = booking_seed.local(booking['check_out'], 21)
            created = min(END - timedelta(hours=2), invited + timedelta(hours=rng.randint(10, 60)))
            opening = rng.choice(STAY_OPENINGS).format(nights=booking['nights'], hotel=hotel['name'])
            post_id = self.post(('stay', ident), 'stay', author, opening + review['content'], created,
                                photo=hotel['photos'][0], hotel=hotel_id, booking=ident)
            self.rows.add('stay_invitations', booking_id=ident, user_id=author, hotel_id=hotel_id,
                          check_out_date=booking['check_out'].isoformat(), status='USED', post_id=post_id,
                          created_at=invited.isoformat(), expires_at=(invited + timedelta(days=30)).isoformat(),
                          status_changed_at=created.isoformat())
        # Open reports give the moderation page something to decide.
        for order, (reason, note) in enumerate(REPORT_NOTES):
            target = rng.choice(self.published)
            self.rows.add('reports', id=sid(self.seed, 'report', order), reporter_id=rng.choice(self.guests),
                          target_type='POST', target_id=target, reason=reason, note=note, status='OPEN',
                          created_at=(END - timedelta(hours=5 + order)).isoformat(), closed_at=None, closed_by=None)


def purge(posts):
    ids = id_list(posts)
    targets = f'SELECT id FROM posts WHERE id IN ({ids}) UNION SELECT id FROM comments WHERE post_id IN ({ids})'
    psql('checkinn_social', '\n'.join([
        f'DELETE FROM reports WHERE target_id IN ({targets});',
        f'DELETE FROM moderation_audit WHERE target_id IN ({targets});',
        f'DELETE FROM stay_invitations WHERE post_id IN ({ids});',
        *(f'DELETE FROM {table} WHERE post_id IN ({ids});' for table in ('comments', 'post_likes', 'post_media')),
        f'DELETE FROM posts WHERE id IN ({ids});']))
    print(f'Removed seeded posts: {len(posts)}')


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--seed', default='checkinn-demo-community-v1')
    parser.add_argument('--purge', action='store_true')
    parser.add_argument('--supabase', action='store_true', help='use the hosted databases of docker/.env')
    args = parser.parse_args()
    hotel_seed.HOSTED = args.supabase
    if not args.supabase:
        hotel_seed.verify_isolated()
    community = Community(args.seed)
    places, stays = place_posts(load_places()), stay_posts(community.rng)
    community.build(places, stays)
    if args.purge:
        purge(community.published)
        return
    if int(psql('checkinn_user', f'SELECT count(*) FROM users WHERE id IN ({id_list(community.guests)});')) != len(community.guests):
        raise RuntimeError('Run hotel-seed.py first: some of its guests are missing')
    psql('checkinn_social', '\n'.join(community.rows.sql()))
    ids = id_list(community.published)
    summary = psql('checkinn_social', f"SELECT (SELECT count(*) FROM posts WHERE id IN ({ids})), "
                   f"(SELECT count(*) FROM comments WHERE post_id IN ({ids})), (SELECT count(*) FROM post_likes WHERE post_id IN ({ids}));")
    posts, comments, likes = summary.split('|')
    print(f"Seeded posts: {posts} ({len(places)} places, {len(TEXTS['general']) + len(TEXTS['recent'])} general, {len(stays)} stays); "
          f'comments: {comments}; likes: {likes}')


if __name__ == '__main__':
    main()
