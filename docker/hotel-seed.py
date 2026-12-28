"""Seeds demo hotel owners, published hotels and guest reviews into the isolated test stack (postgres-test).

Creates 15 OWNER accounts and 60 guests in checkinn_user, and 155 APPROVED hotels in checkinn_hotel with photos,
room types, reviewed room inventory, reviewed amenity mappings, policies, FAQs and reviews. The hotels appear in
public search and can be booked. 10 hotels are described in this file; the other 145, the guests and all reviews
come from seed-data/hotels.json. Row ids are derived from --seed, so a re-run inserts nothing new and --purge
removes the seeded accounts and hotels, with everything attached to those hotels. Shared reference rows (amenity
catalog codes, amenity/policy category types) are inserted only when missing and kept on purge.

This is sample data. Hotel names and house numbers are invented; streets are real. The reviews are written for the
demo and carry no booking id, so they change neither revenue nor loyalty points. Guests cannot log in (their
password is not a bcrypt hash).

Photos are public Unsplash and Pexels URLs. All seeded hotels share four illustrated verification documents marked
"MẪU"; --documents uploads them once to the private bucket of the hosted project.

New owners get the password of an already seeded owner. On an empty database the password comes from
SEED_OWNER_PASSWORD (or an interactive prompt) and is never printed. Hashing uses the local httpd:2.4-alpine
image's htpasswd, which reads the password from stdin.

    python -X utf8 docker/hotel-seed.py
    python -X utf8 docker/hotel-seed.py --purge
    python -X utf8 docker/hotel-seed.py --supabase    # hosted databases of docker/.env; also accepts --purge
    python -X utf8 docker/hotel-seed.py --supabase --documents    # only uploads the four sample documents
"""
import argparse
from datetime import datetime, timedelta, timezone
import getpass
import json
import os
from pathlib import Path
import subprocess
import sys
import uuid

import supabase_db

ROOT = Path(__file__).resolve().parent
COMPOSE = ['docker', 'compose', '-p', 'checkinn-test', '--project-directory', str(ROOT),
           '--env-file', str(ROOT / '.env.test'),
           '-f', str(ROOT / 'docker-compose.yml'), '-f', str(ROOT / 'docker-compose.test.yml')]
NAMESPACE = uuid.UUID('3b8e6c1a-52d4-4f0e-9d7a-8c2f4a6b1e90')
OWNER_USERNAME_PREFIX = 'seed.owner.'
CATALOG = json.loads((ROOT / 'seed-data' / 'hotels.json').read_text(encoding='utf-8'))
DOCUMENTS = ROOT / 'seed-data' / 'documents'
DOCUMENT_PREFIX = 'seed/hotel-documents/sample'
GUEST_USERNAME_PREFIX = 'seed.guest.'
SEED_SOURCE = 'hotel-seed.py demo inventory'
HOSTED = False
UNSPLASH = 'https://images.unsplash.com/photo-{}?auto=format&fit=crop&w=1600&q=80'

HOTEL_PHOTOS = [
    '1566073771259-6a8506099945', '1551882547-ff40c63fe5fa', '1520250497591-112f2f40a3f4',
    '1542314831-068cd1dbfeeb', '1571896349842-33c89424de2d', '1564501049412-61c2a3083791',
    '1445019980597-93fa8acb246c', '1517840901100-8179e982acb7', '1561501900-3701fa6a0864',
    '1540541338287-41700207dee6', '1573052905904-34ad8c27f0cc', '1602002418082-a4443e081dd1',
    '1584132967334-10e028bd69f7', '1584132915807-fd1f5fbc078f', '1455587734955-081b22074882',
    '1563911302283-d2bc129e7570', '1559599238-308793637427', '1625244724120-1fd1d34d00f6',
    '1568084680786-a84f91d1153c', '1587874522487-fe10e954d035',
]
ROOM_PHOTOS = [
    '1582719478250-c89cae4dc85b', '1590490360182-c33d57733427', '1611892440504-42a792e24d32',
    '1618773928121-c32242e63f39', '1631049307264-da0ec9d70304', '1596394516093-501ba68a0ba6',
    '1578683010236-d716f9a3f461', '1586611292717-f828b167408c', '1505693416388-ac5ce068fe85',
    '1522771739844-6a9f6d5f14af', '1595576508898-0ad5c879a061', '1560448204-e02f11c3d0e2',
    '1502672260266-1c1ef2d93688', '1615460549969-36fa19521a4f', '1606402179428-a57976d71fa4',
]

OWNERS = [
    dict(key='1', name='Nguyễn Hoàng Minh', gender='MALE', birth='1985-04-12', phone='0905123401',
         address='45 Bạch Đằng, Hải Châu, Đà Nẵng'),
    dict(key='2', name='Trần Thị Thanh Hương', gender='FEMALE', birth='1990-09-23', phone='0912345602',
         address='12 Trần Phú, Lộc Thọ, Nha Trang'),
    dict(key='3', name='Lê Quốc Thắng', gender='MALE', birth='1982-01-30', phone='0938765403',
         address='88 Nguyễn Huệ, Bến Nghé, TP. Hồ Chí Minh'),
    *(dict(key=str(number), name=name, gender=gender, birth=birth, phone=None, address=city)
      for number, (name, gender, birth, city) in enumerate([
          ('Phạm Thu Trang', 'FEMALE', '1988-02-17', 'Hà Nội'), ('Đỗ Văn Hải', 'MALE', '1979-11-05', 'Hà Nội'),
          ('Hoàng Bích Ngọc', 'FEMALE', '1992-06-21', 'Đà Nẵng'), ('Võ Thành Công', 'MALE', '1984-08-14', 'Đà Nẵng'),
          ('Tôn Nữ Diệu Hiền', 'FEMALE', '1976-03-09', 'Huế'), ('Nguyễn Phước Lộc', 'MALE', '1981-12-28', 'Huế'),
          ('Lâm Mỹ Duyên', 'FEMALE', '1990-10-02', 'TP. Hồ Chí Minh'), ('Trương Minh Khang', 'MALE', '1986-07-19', 'TP. Hồ Chí Minh'),
          ('Đinh Hoài An', 'FEMALE', '1993-01-25', 'Đà Lạt'), ('Bùi Quang Huy', 'MALE', '1983-05-30', 'Đà Lạt'),
          ('Ngô Thanh Mai', 'FEMALE', '1987-09-11', 'Hà Nội'), ('Lý Gia Bảo', 'MALE', '1980-04-07', 'TP. Hồ Chí Minh'),
      ], start=4)),
]

AMENITY_CATALOG = [
    ('WIFI', 'Wi-Fi miễn phí'), ('POOL', 'Hồ bơi'), ('PARKING', 'Chỗ đỗ xe'),
    ('RESTAURANT', 'Nhà hàng'), ('BAR', 'Quầy bar'), ('GYM', 'Phòng gym'), ('SPA', 'Spa'),
    ('AIRPORT_SHUTTLE', 'Đưa đón sân bay'), ('FRONT_DESK_24H', 'Lễ tân 24 giờ'),
    ('AIR_CONDITIONING', 'Điều hòa'), ('ELEVATOR', 'Thang máy'), ('LAUNDRY', 'Giặt ủi'),
    ('BEACH_ACCESS', 'Gần biển'), ('KIDS_CLUB', 'Khu vui chơi trẻ em'), ('PET_FRIENDLY', 'Cho phép thú cưng'),
]

AMENITY_GROUPS = {
    'Tiện nghi chung': [('Wi-Fi miễn phí toàn khu', ['WIFI']), ('Điều hòa nhiệt độ', ['AIR_CONDITIONING']),
                        ('Thang máy', ['ELEVATOR']), ('Bãi đỗ xe miễn phí', ['PARKING']),
                        ('Trạm sạc xe điện', []), ('Sân vườn', []), ('Sân thượng', []), ('Lò sưởi ở khu chung', []),
                        ('Góc đọc sách', [])],
    'Dịch vụ khách sạn': [('Lễ tân 24 giờ', ['FRONT_DESK_24H']), ('Dịch vụ giặt ủi', ['LAUNDRY']),
                          ('Đưa đón sân bay', ['AIRPORT_SHUTTLE']), ('Cho mang theo thú cưng', ['PET_FRIENDLY']),
                          ('Cho mượn xe đạp', []), ('Cho thuê xe máy', []), ('Phòng họp', [])],
    'Ẩm thực': [('Nhà hàng', ['RESTAURANT']), ('Quầy bar', ['BAR']), ('Bếp chung cho khách', []), ('Quán cà phê', []),
                ('Khu nướng BBQ', [])],
    'Thư giãn & Giải trí': [('Hồ bơi ngoài trời', ['POOL']), ('Hồ bơi trong nhà nước ấm', ['POOL']),
                            ('Spa & massage', ['SPA']), ('Phòng gym', ['GYM']), ('Bãi biển riêng', ['BEACH_ACCESS']),
                            ('Đi bộ ra bãi biển', ['BEACH_ACCESS']), ('Khu vui chơi trẻ em', ['KIDS_CLUB'])],
}

POLICY_CATEGORIES = ['Thời gian nhận phòng/trả phòng', 'Giấy Tờ Bắt Buộc', 'Bữa sáng', 'Hút thuốc', 'Thú cưng',
                     'Chính sách về độ tuổi tối thiểu']

# (owner, name, type, stars, city, street, lat, lng, amenity titles, description, room plan)
HOTELS = [
    ('1', 'Sông Hàn Riverside Hotel', 'HOTEL', 4, 'Đà Nẵng', '120 Bạch Đằng, Hải Châu 1, Hải Châu',
     16.0717, 108.2245, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Thang máy', 'Lễ tân 24 giờ', 'Nhà hàng',
                         'Quầy bar', 'Hồ bơi ngoài trời', 'Dịch vụ giặt ủi'],
     'Khách sạn 4 sao bên bờ sông Hàn, nhìn thẳng ra cầu Rồng. Chỉ vài phút đi bộ tới chợ Hàn và phố đi bộ Bạch Đằng.',
     'city'),
    ('1', 'Mỹ Khê Ocean Resort', 'HOTEL', 5, 'Đà Nẵng', '256 Võ Nguyên Giáp, Phước Mỹ, Sơn Trà',
     16.0612, 108.2468, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Thang máy', 'Lễ tân 24 giờ', 'Nhà hàng',
                         'Quầy bar', 'Hồ bơi ngoài trời', 'Spa & massage', 'Phòng gym', 'Bãi biển riêng',
                         'Đưa đón sân bay'],
     'Khu nghỉ dưỡng 5 sao ngay bãi biển Mỹ Khê với hồ bơi vô cực, spa và nhà hàng hải sản hướng biển.',
     'beach'),
    ('1', 'Hội An Ancient Garden Villa', 'VILLA', 4, 'Hội An', '35 Trần Hưng Đạo, Minh An',
     15.8794, 108.3301, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Bãi đỗ xe miễn phí', 'Hồ bơi ngoài trời',
                         'Dịch vụ giặt ủi', 'Đưa đón sân bay', 'Spa & massage', 'Cho mang theo thú cưng'],
     'Biệt thự sân vườn kiến trúc phố cổ, cách Chùa Cầu 7 phút đi bộ. Có hồ bơi riêng và xe đạp miễn phí.',
     'villa'),
    ('1', 'Sơn Trà Homestay', 'GUEST_HOUSE', 3, 'Đà Nẵng', '18 Lê Văn Lương, Thọ Quang, Sơn Trà',
     16.1012, 108.2511, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Bãi đỗ xe miễn phí', 'Dịch vụ giặt ủi'],
     'Nhà nghỉ ấm cúng dưới chân bán đảo Sơn Trà, gần chùa Linh Ứng và các quán hải sản địa phương.',
     'budget'),
    ('2', 'Nha Trang Bay Hotel', 'HOTEL', 4, 'Nha Trang', '68 Trần Phú, Lộc Thọ',
     12.2388, 109.1967, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Thang máy', 'Lễ tân 24 giờ', 'Nhà hàng',
                         'Quầy bar', 'Hồ bơi ngoài trời', 'Phòng gym'],
     'Khách sạn hướng vịnh Nha Trang, hồ bơi tầng thượng với tầm nhìn toàn cảnh biển và thành phố.',
     'beach'),
    ('2', 'Đà Lạt Pine Hill Villa', 'VILLA', 4, 'Đà Lạt', '9 Trần Hưng Đạo, Phường 10',
     11.9367, 108.4469, ['Wi-Fi miễn phí toàn khu', 'Bãi đỗ xe miễn phí', 'Nhà hàng', 'Dịch vụ giặt ủi',
                         'Khu vui chơi trẻ em', 'Cho mang theo thú cưng'],
     'Biệt thự giữa đồi thông, có lò sưởi và vườn hoa. Cách hồ Xuân Hương 5 phút lái xe.',
     'villa'),
    ('2', 'Phú Quốc Sunset Beach Resort', 'HOTEL', 5, 'Phú Quốc', '100 Trần Hưng Đạo, Dương Tơ',
     10.1868, 103.9664, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Lễ tân 24 giờ', 'Nhà hàng', 'Quầy bar',
                         'Hồ bơi ngoài trời', 'Spa & massage', 'Bãi biển riêng', 'Đưa đón sân bay',
                         'Khu vui chơi trẻ em'],
     'Resort 5 sao bên bãi Trường, nổi tiếng với hoàng hôn trên biển và các villa có hồ bơi riêng.',
     'beach'),
    ('3', 'Saigon Central Apartment', 'APARTMENT', 4, 'TP. Hồ Chí Minh', '22 Lê Thánh Tôn, Bến Nghé, Quận 1',
     10.7792, 106.7035, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Thang máy', 'Lễ tân 24 giờ', 'Phòng gym',
                         'Dịch vụ giặt ủi', 'Hồ bơi ngoài trời'],
     'Căn hộ dịch vụ cao cấp ở trung tâm Quận 1, có bếp riêng, gần phố đi bộ Nguyễn Huệ và chợ Bến Thành.',
     'apartment'),
    ('3', 'Hanoi Old Quarter Boutique', 'HOTEL', 3, 'Hà Nội', '15 Hàng Bạc, Hoàn Kiếm',
     21.0341, 105.8526, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Thang máy', 'Lễ tân 24 giờ', 'Nhà hàng',
                         'Dịch vụ giặt ủi', 'Đưa đón sân bay'],
     'Khách sạn boutique giữa phố cổ Hà Nội, đi bộ 5 phút ra hồ Hoàn Kiếm. Bữa sáng phở truyền thống.',
     'city'),
    ('3', 'Hạ Long Pearl Bay Hotel', 'HOTEL', 4, 'Hạ Long', '8 Hạ Long, Bãi Cháy',
     20.9545, 107.0467, ['Wi-Fi miễn phí toàn khu', 'Điều hòa nhiệt độ', 'Thang máy', 'Lễ tân 24 giờ', 'Nhà hàng',
                         'Quầy bar', 'Hồ bơi ngoài trời', 'Spa & massage', 'Bãi đỗ xe miễn phí'],
     'Khách sạn nhìn ra vịnh Hạ Long, gần bến tàu du lịch và Sun World. Nhận đặt tour du thuyền tại quầy.',
     'beach'),
]

ROOM_PLANS = {
    'city': [('Phòng Superior Giường Đôi', 1_150_000, 2, 0, '1 giường đôi', 22, False, 0, 12),
             ('Phòng Deluxe Hướng Phố', 1_550_000, 2, 1, '1 giường King', 28, True, 2, 10),
             ('Phòng Gia Đình', 2_250_000, 4, 2, '2 giường đôi', 40, True, 4, 6)],
    'beach': [('Phòng Deluxe Hướng Biển', 2_400_000, 2, 1, '1 giường King', 35, True, 2, 15),
              ('Phòng Premier Ban Công', 3_200_000, 2, 2, '1 giường King', 42, True, 2, 10),
              ('Suite Gia Đình Hướng Biển', 5_400_000, 4, 2, '2 giường Queen', 70, True, 4, 4)],
    'villa': [('Phòng Garden View', 1_650_000, 2, 1, '1 giường Queen', 30, True, 2, 6),
              ('Bungalow Hồ Bơi', 2_900_000, 2, 2, '1 giường King', 45, True, 2, 4),
              ('Biệt Thự 3 Phòng Ngủ', 7_500_000, 6, 3, '3 giường đôi', 160, True, 6, 2)],
    'budget': [('Phòng Tiêu Chuẩn', 450_000, 2, 0, '1 giường đôi', 18, False, 0, 8),
               ('Phòng Ba Người', 650_000, 3, 1, '1 giường đôi và 1 giường đơn', 24, False, 0, 4)],
    'apartment': [('Studio Có Bếp', 1_350_000, 2, 0, '1 giường Queen', 32, False, 0, 10),
                  ('Căn Hộ 1 Phòng Ngủ', 1_950_000, 2, 1, '1 giường King', 50, True, 2, 8),
                  ('Căn Hộ 2 Phòng Ngủ', 3_100_000, 4, 2, '2 giường Queen', 85, True, 4, 4)],
}

ROOM_AMENITIES = ['Wi-Fi miễn phí', 'Điều hòa', 'TV màn hình phẳng', 'Minibar', 'Két an toàn',
                  'Máy sấy tóc', 'Ấm đun nước', 'Bồn tắm', 'Ban công', 'Bếp nhỏ', 'Máy giặt']

# Amenities the room or hotel description promises, or rules out, on top of the first entries of ROOM_AMENITIES.
ROOM_CORRECTIONS = {
    'Đà Lạt Pine Hill Villa': dict(remove=['Điều hòa'], add={}),
    'Saigon Central Apartment': dict(remove=[], add={0: ['Bếp nhỏ'], 1: ['Bếp nhỏ']}),
    **{name: dict(remove=[], add={1: ['Ban công']}) for name in (
        'Mỹ Khê Ocean Resort', 'Nha Trang Bay Hotel', 'Phú Quốc Sunset Beach Resort', 'Hạ Long Pearl Bay Hotel')},
}

POLICY_TEXT = {
    'Thời gian nhận phòng/trả phòng': 'Nhận phòng từ 14:00, trả phòng trước 12:00. Nhận phòng sớm hoặc trả phòng muộn tùy tình trạng phòng.',
    'Giấy Tờ Bắt Buộc': 'Khách cần xuất trình CCCD/hộ chiếu còn hiệu lực khi nhận phòng.',
    'Bữa sáng': 'Bữa sáng buffet phục vụ từ 06:30 đến 10:00 cho các hạng phòng có bao gồm bữa sáng.',
    'Hút thuốc': 'Không hút thuốc trong phòng. Khu vực hút thuốc riêng được bố trí ngoài trời.',
    'Thú cưng': 'Không cho phép mang theo thú cưng.',
    'Chính sách về độ tuổi tối thiểu': 'Khách nhận phòng phải từ 18 tuổi trở lên. Trẻ em dưới 6 tuổi ở miễn phí khi dùng giường có sẵn.',
}

QUESTIONS = [
    ('Khách sạn có chỗ đỗ xe không?', 'Có, khách lưu trú được đỗ xe máy miễn phí; ô tô vui lòng liên hệ lễ tân để được sắp xếp.'),
    ('Tôi có thể hủy đặt phòng không?', 'Bạn có thể hủy theo chính sách của đơn đặt phòng hiển thị khi thanh toán.'),
    ('Khách sạn có nhận thanh toán bằng thẻ không?', 'Có, khách sạn nhận thẻ Visa, Mastercard, JCB và chuyển khoản qua VNPay.'),
]


PARKING_QUESTION = QUESTIONS[0][0]
NO_PARKING_ANSWER = 'Không có chỗ đỗ xe riêng. Khách có thể gửi xe ở bãi gần đó và tự trả phí.'


def run(args, data=None):
    result = subprocess.run(args, input=data, capture_output=True, text=True, encoding='utf-8', timeout=120)
    if result.returncode:
        sys.stderr.write(result.stderr[-2000:])
        raise RuntimeError('Test stack command failed')
    return result.stdout.strip()


def psql(database, script):
    if HOSTED:
        result = supabase_db.run_psql(database, ['-1', '-At', '-f', '-'], script)
        if result.returncode:
            sys.stderr.write(result.stderr[-2000:])
            raise RuntimeError(f'psql on the hosted {database} database failed')
        return result.stdout.strip()
    return run(COMPOSE + ['exec', '-T', 'postgres-test', 'psql', '-X', '-q', '-v', 'ON_ERROR_STOP=1', '-1',
                          '-U', 'checkinn_test', '-d', database, '-At'], script)


def verify_isolated():
    config = json.loads(run(COMPOSE + ['--profile', 'app', 'config', '--format', 'json']))
    for service in ['user-service', 'hotel-service']:
        url = config['services'][service]['environment']['SPRING_DATASOURCE_URL']
        if not url.startswith('jdbc:postgresql://postgres-test:5432/'):
            raise RuntimeError('Refusing to seed outside the isolated postgres-test container')


def sid(*parts):
    return str(uuid.uuid5(NAMESPACE, '/'.join(str(p) for p in parts)))


def q(value):
    if value is None:
        return 'NULL'
    if isinstance(value, bool):
        return 'true' if value else 'false'
    if isinstance(value, (int, float)):
        return str(value)
    return "'" + str(value).replace("'", "''") + "'"


def qj(value):
    return q(json.dumps(value, ensure_ascii=False)) + '::jsonb'


def bcrypt_hash(password):
    out = run(['docker', 'run', '--rm', '-i', 'httpd:2.4-alpine', 'htpasswd', '-niBC', '10', 'seed'], password + '\n')
    hashed = out.split(':', 1)[1].strip()
    # htpasswd emits $2y$; Spring's BCrypt verifies the identical $2a$ form on every version.
    return '$2a$' + hashed[4:]


class Rows:
    """Collects rows per table and writes them as multi-row inserts, which keeps the hosted run short."""
    CHUNK = 200

    def __init__(self):
        self.tables = {}

    def add(self, table, **values):
        columns, rows = self.tables.setdefault(table, (tuple(values), []))
        rows.append('(' + ','.join(v if isinstance(v, Raw) else q(v) for v in (values[c] for c in columns)) + ')')

    def sql(self):
        for table, (columns, rows) in self.tables.items():
            for start in range(0, len(rows), self.CHUNK):
                yield (f"INSERT INTO {table}({','.join(columns)}) VALUES\n" + ',\n'.join(rows[start:start + self.CHUNK])
                       + '\nON CONFLICT DO NOTHING;')


class Raw(str):
    """SQL that is already quoted."""


def jsonb(value):
    return Raw(qj(value))


def lookup(database, query):
    return dict(line.split('|', 1) for line in psql(database, query).splitlines() if line)


def account_rows(seed, password):
    owners_since = datetime(2025, 9, 1)
    rows = Rows()
    for owner in OWNERS:
        user_id = sid(seed, 'owner', owner['key'])
        rows.add('users', id=user_id, username=OWNER_USERNAME_PREFIX + owner['key'],
                 email=f"seed.owner{owner['key']}@checkinn.test", password=password, role='OWNER',
                 is_email_verified=True, is_active=True, created_at=owners_since.isoformat())
        rows.add('user_profiles', id=sid(seed, 'owner-profile', owner['key']), full_name=owner['name'],
                 gender=owner['gender'], birth_date=owner['birth'], phone=owner['phone'], address=owner['address'],
                 country='Việt Nam', user_id=user_id)
    for index, name in enumerate(CATALOG['guests']):
        user_id, username = sid(seed, 'guest', index), f'{GUEST_USERNAME_PREFIX}{index + 1:02d}'
        rows.add('users', id=user_id, username=username, email=f'{username}@example.invalid', password='!seed-no-login',
                 role='CUSTOMER', is_email_verified=True, is_active=True, created_at=owners_since.isoformat())
        rows.add('user_profiles', id=sid(seed, 'guest-profile', index), full_name=name, gender=None, birth_date=None,
                 phone=None, address=None, country='Việt Nam', user_id=user_id)
    return list(rows.sql())


def reference_rows(seed, admin_id):
    rows = Rows()
    for code, label in AMENITY_CATALOG:
        rows.add('amenity_catalog', code=code, label=label, active=True, created_by=admin_id, updated_by=admin_id)
    for name in AMENITY_GROUPS:
        rows.add('amenity_category_types', id=sid(seed, 'amenity-type', name), name=name)
    for name in POLICY_CATEGORIES:
        rows.add('policy_category_types', id=sid(seed, 'policy-type', name), name=name)
    return list(rows.sql())


def room_amenities(hotel_name, room_index):
    fix = ROOM_CORRECTIONS.get(hotel_name, dict(remove=[], add={}))
    names = [name for name in ROOM_AMENITIES[:6 + room_index * 2] if name not in fix['remove']]
    return names + [name for name in fix['add'].get(room_index, []) if name not in names]


def core_hotels(base_time):
    """The ten hotels of this file, in the shape of seed-data/hotels.json. Their key is their position."""
    reviews = {entry['name']: entry for entry in CATALOG['existing']}
    hotel_photo, room_photo = 0, 0
    for index, (owner, name, kind, stars, city, street, lat, lng, titles, description, plan) in enumerate(HOTELS):
        photos = [HOTEL_PHOTOS[(hotel_photo + n) % len(HOTEL_PHOTOS)] for n in range(5)]
        hotel_photo += 5
        policies = dict(POLICY_TEXT)
        if kind == 'VILLA':
            policies['Thú cưng'] = 'Cho phép thú cưng nhỏ dưới 10 kg, phụ thu 200.000đ/đêm.'
        rooms = []
        for room_index, (room, price, adults, children, bed, size, breakfast, breakfasts, total) in enumerate(ROOM_PLANS[plan]):
            rooms.append(dict(
                name=room, basePrice=price, adults=adults, children=children, bedType=bed, roomSize=size,
                breakfastQuantity=breakfasts if breakfast else 0, totalRooms=total,
                amenities=room_amenities(name, room_index),
                description=(f'{room} rộng {size} m², {bed}, tối đa {adults} người lớn'
                             + (f' và {children} trẻ em' if children else '') + '.'
                             + (' Đã bao gồm bữa sáng.' if breakfast else ' Không bao gồm bữa sáng.')),
                photos=[UNSPLASH.format(ROOM_PHOTOS[(room_photo + n) % len(ROOM_PHOTOS)]) for n in range(2)]))
            room_photo += 2
        faqs = [dict(question=question, answer=NO_PARKING_ANSWER
                     if question == PARKING_QUESTION and 'Bãi đỗ xe miễn phí' not in titles else answer)
                for question, answer in QUESTIONS]
        yield dict(
            key=index, number=index + 1, owner=owner, name=name, type=kind, stars=stars, city=city, street=street,
            latitude=lat, longitude=lng, phone=f'02363{index:06d}', description=description,
            createdAt=(base_time + timedelta(hours=index)).isoformat(),
            amenities={group: [title for title, _ in items if title in titles] for group, items in AMENITY_GROUPS.items()},
            photos=[reviews[name]['cover'], *(UNSPLASH.format(photo) for photo in photos[1:])],
            originalCover=UNSPLASH.format(photos[0]), policies=policies, faqs=faqs, rooms=rooms,
            reviews=reviews[name]['reviews'])


def all_hotels():
    core = list(core_hotels(datetime(2026, 11, 1, 8, 0, tzinfo=timezone.utc)))
    return core + [dict(hotel, number=len(core) + position, owner=str(hotel['owner']))
                   for position, hotel in enumerate(CATALOG['hotels'], start=1)]


def documents():
    return dict(business_license_file_path=f'{DOCUMENT_PREFIX}/business-license.jpg',
                operation_license_file_path=f'{DOCUMENT_PREFIX}/operation-license.jpg',
                owner_identity_front_path=f'{DOCUMENT_PREFIX}/identity-front.jpg',
                owner_identity_back_path=f'{DOCUMENT_PREFIX}/identity-back.jpg')


def photo_rows(rows, target_id, target_type, id_parts, urls, created):
    for order, url in enumerate(urls):
        rows.add('media_assets', id=sid(*id_parts, order), target_id=target_id, target_type=target_type, url=url,
                 is_thumbnail=order == 0, sort_order=order, created_at=created, updated_at=created)


def hotel_rows(seed, admin_id, hotels, city_ids, policy_ids):
    rows = Rows()
    codes = {title: found for items in AMENITY_GROUPS.values() for title, found in items}
    for hotel in hotels:
        key, number = hotel['key'], hotel['number']
        hotel_id, owner_id = sid(seed, 'hotel', key), sid(seed, 'owner', hotel['owner'])
        start = datetime.fromisoformat(hotel['createdAt'])
        created = start.isoformat()
        requested, reviewed = (start + timedelta(minutes=20)).isoformat(), (start + timedelta(hours=2)).isoformat()
        rows.add('hotels', id=hotel_id, owner_id=owner_id, city_id=city_ids[hotel['city']], name=hotel['name'],
                 description=hotel['description'], accommodation_type=hotel['type'], revision=0, star_rating=hotel['stars'],
                 address=jsonb({'street': hotel['street'], 'city': hotel['city'], 'country': 'Việt Nam',
                                'latitude': hotel['latitude'], 'longitude': hotel['longitude'],
                                'coordinateSource': 'OWNER_PROVIDED'}),
                 contact_email=f'booking{number}@seed-hotels.checkinn.test', contact_phone=hotel['phone'],
                 business_license_number=f'SEED-BL-{number:04d}', tax_id=f'03{number:08d}',
                 operation_license_number=f'SEED-OL-{number:04d}',
                 owner_identity_number=f"000{int(hotel['owner']):02d}{number:07d}", **documents(),
                 is_active=True, approved_status='APPROVED', created_at=created, updated_at=reviewed)
        photo_rows(rows, hotel_id, 'HOTEL', (seed, 'hotel-photo', key), hotel['photos'], created)

        for group, titles in hotel['amenities'].items():
            if not titles:
                continue
            category_id = sid(seed, 'amenity-category', key, group)
            rows.add('hotel_amenity_categories', id=category_id, hotel_id=hotel_id, title=group, is_active=True,
                     created_at=created, updated_at=created)
            for title in titles:
                amenity_id, request_id = sid(seed, 'amenity', key, title), sid(seed, 'amenity-request', key, title)
                rows.add('hotel_amenities', id=amenity_id, category_id=category_id, title=title, is_active=True,
                         created_at=created)
                if not codes[title]:
                    continue
                rows.add('amenity_mapping_requests', id=request_id, hotel_id=hotel_id, amenity_id=amenity_id,
                         title_snapshot=title, requested_by=owner_id, requested_at=requested,
                         note='Tiện nghi có sẵn tại khách sạn', status='APPROVED', reviewed_by=admin_id,
                         reviewed_at=reviewed, review_reason='Đã xác minh khi duyệt hồ sơ khách sạn')
                for code in codes[title]:
                    rows.add('amenity_mapping_request_codes', request_id=request_id, code=code)
                # Revision 2 mirrors one proposal plus one review through the API.
                rows.add('amenity_mapping_states', amenity_id=amenity_id, hotel_id=hotel_id, revision=2,
                         latest_request_id=request_id, approved_request_id=request_id)

        for category, content in hotel['policies'].items():
            rows.add('hotel_policies', id=sid(seed, 'policy', key, category), hotel_id=hotel_id,
                     category_id=policy_ids[category], content=content, is_active=True, created_at=created, updated_at=created)
        for order, faq in enumerate(hotel['faqs']):
            rows.add('hotel_questions', id=sid(seed, 'question', key, order), hotel_id=hotel_id, question=faq['question'],
                     answer=faq['answer'], is_active=True, created_at=created, updated_at=created)

        for order, room in enumerate(hotel['rooms']):
            room_id, request_id = sid(seed, 'room', key, order), sid(seed, 'inventory-request', key, order)
            rows.add('room_types', id=room_id, hotel_id=hotel_id, name=room['name'], description=room['description'],
                     base_price=room['basePrice'],
                     capacity=jsonb({'adults': room['adults'], 'children': room['children'], 'bedType': room['bedType'],
                                     'roomSize': room['roomSize'], 'breakfastIncluded': room['breakfastQuantity'] > 0,
                                     'breakfastQuantity': room['breakfastQuantity']}),
                     amenities=jsonb(room['amenities']), is_active=True, total_rooms=room['totalRooms'],
                     created_at=created, updated_at=created)
            rows.add('room_inventory_review_requests', id=request_id, room_id=room_id, hotel_id=hotel_id,
                     previous_quantity=None, proposed_quantity=room['totalRooms'], source=SEED_SOURCE, requested_by=owner_id,
                     requested_at=requested, status='APPROVED', reviewed_by=admin_id, reviewed_at=reviewed,
                     review_reason='Số phòng khớp hồ sơ đăng ký')
            # hasEffectiveInventoryApproval requires revision >= 2 (one proposal plus one review).
            rows.add('room_inventory_review_states', room_id=room_id, revision=2, latest_request_id=request_id,
                     approved_request_id=request_id)
            photo_rows(rows, room_id, 'ROOM_TYPE', (seed, 'room-photo', key, order), room['photos'], created)

        for review in hotel['reviews']:
            # A guest reviews a hotel once, so the pair identifies the review.
            review_id = sid(seed, 'review', key, review['guest'])
            rows.add('hotel_reviews', id=review_id, hotel_id=hotel_id, guest_id=sid(seed, 'guest', review['guest']),
                     booking_id=None, rating=review['rating'], staff_rating=review['staff'],
                     amenities_rating=review['amenities'], cleanliness_rating=review['cleanliness'],
                     comfort_rating=review['comfort'], value_for_money_rating=review['valueForMoney'],
                     location_rating=review['location'], title=review['title'], content=review['content'],
                     helpful_count=0, unhelpful_count=0, status='PUBLISHED', created_at=review['createdAt'],
                     updated_at=review['createdAt'])
            if 'reply' in review:
                rows.add('review_responses', id=sid(seed, 'review-reply', key, review['guest']), review_id=review_id,
                         owner_id=owner_id, content=review['reply']['content'], created_at=review['reply']['createdAt'],
                         updated_at=review['reply']['createdAt'])
    return list(rows.sql())


def correction_rows(seed, hotels):
    """Brings hotels seeded by the first version of this script in line; text edited since then is left alone."""
    rows = []
    for hotel in (h for h in hotels if 'originalCover' in h):
        key, hotel_id = hotel['key'], sid(seed, 'hotel', hotel['key'])
        rows.append(f"UPDATE media_assets SET url={q(hotel['photos'][0])} WHERE id={q(sid(seed, 'hotel-photo', key, 0))} "
                    f"AND url={q(hotel['originalCover'])};")
        rows.append(f"UPDATE hotel_questions SET answer={q(hotel['faqs'][0]['answer'])} "
                    f"WHERE id={q(sid(seed, 'question', key, 0))} AND answer={q(QUESTIONS[0][1])};")
        assignments = ','.join(f'{column}={q(path)}' for column, path in documents().items())
        rows.append(f"UPDATE hotels SET {assignments} WHERE id={q(hotel_id)} "
                    f"AND business_license_file_path={q(f'seed/hotel-documents/{hotel_id}/business-license.pdf')};")
        for order, room in enumerate(hotel['rooms']):
            original = ROOM_AMENITIES[:6 + order * 2]
            if room['amenities'] != original:
                rows.append(f"UPDATE room_types SET amenities={qj(room['amenities'])} "
                            f"WHERE id={q(sid(seed, 'room', key, order))} AND amenities={qj(original)};")
    return rows


def refresh_counts(cities):
    """No service maintains hotel_count, so it is set from the public hotels instead of being incremented."""
    names = ','.join(map(q, sorted(cities)))
    return [f"UPDATE cities c SET hotel_count=(SELECT count(*) FROM hotels h WHERE h.city_id=c.id AND h.is_active "
            f"AND h.approved_status='APPROVED') WHERE c.name IN ({names});",
            f"UPDATE provinces p SET hotel_count=(SELECT coalesce(sum(c.hotel_count),0) FROM cities c WHERE c.parent_id=p.id) "
            f"WHERE p.id IN (SELECT parent_id FROM cities WHERE name IN ({names}));"]


def id_list(ids):
    return ','.join(map(q, ids))


def purge(seed, hotels):
    hotel_ids = id_list(sid(seed, 'hotel', hotel['key']) for hotel in hotels)
    removed = psql('checkinn_hotel', f'SELECT count(*) FROM hotels WHERE id IN ({hotel_ids});')
    rooms = f"SELECT id FROM room_types WHERE hotel_id IN ({hotel_ids})"
    amenities = (f"SELECT a.id FROM hotel_amenities a JOIN hotel_amenity_categories c ON c.id=a.category_id "
                 f"WHERE c.hotel_id IN ({hotel_ids})")
    psql('checkinn_hotel', '\n'.join([
        f"DELETE FROM hotel_reviews WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM room_inventory_review_states WHERE room_id IN ({rooms});",
        f"DELETE FROM room_inventory_review_requests WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM room_availability WHERE room_type_id IN ({rooms});",
        f"DELETE FROM media_assets WHERE target_id IN ({rooms}) OR target_id IN ({hotel_ids});",
        f"DELETE FROM room_types WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM amenity_mapping_states WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM amenity_mapping_request_codes WHERE request_id IN (SELECT id FROM amenity_mapping_requests WHERE hotel_id IN ({hotel_ids}));",
        f"DELETE FROM amenity_mapping_requests WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM hotel_amenities WHERE id IN ({amenities});",
        f"DELETE FROM hotel_amenity_categories WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM hotel_policies WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM hotel_questions WHERE hotel_id IN ({hotel_ids});",
        f"DELETE FROM hotels WHERE id IN ({hotel_ids});",
        *refresh_counts({hotel['city'] for hotel in hotels}),
    ]))
    user_ids = id_list([*(sid(seed, 'owner', owner['key']) for owner in OWNERS),
                        *(sid(seed, 'guest', index) for index in range(len(CATALOG['guests'])))])
    psql('checkinn_user', f"DELETE FROM user_profiles WHERE user_id IN ({user_ids});\n"
                          f"DELETE FROM users WHERE id IN ({user_ids}) AND (username LIKE '{OWNER_USERNAME_PREFIX}%' "
                          f"OR username LIKE '{GUEST_USERNAME_PREFIX}%');")
    print(f"Removed seeded hotels: {removed}; owners: {len(OWNERS)}; guests: {len(CATALOG['guests'])}")


def upload_documents():
    # The storage key stays inside the media-service container: it is read there and passed to curl on a descriptor.
    script = ('curl -sS -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: image/jpeg" -H "x-upsert: true" '
              '-H @/dev/fd/3 --data-binary @- "${SUPABASE_URL%/}/storage/v1/object/$SUPABASE_PRIVATE_BUCKET/$1" 3<<KEY\n'
              'Authorization: Bearer $SUPABASE_SERVICE_ROLE_KEY\nKEY\n')
    for path in documents().values():
        result = subprocess.run(['docker', 'exec', '-i', 'checkinn-media-service-1', 'sh', '-c', script, 'sh', path],
                                input=(DOCUMENTS / Path(path).name).read_bytes(), capture_output=True, timeout=60)
        if result.returncode or result.stdout.strip() != b'200':
            raise RuntimeError(f'Upload of {Path(path).name} failed (HTTP {result.stdout.decode()[:3]})')
    print(f'Uploaded sample documents: {len(documents())}')


def seeded_password(seed):
    """The stored hash of an owner seeded earlier, or a new hash when there is none."""
    stored = psql('checkinn_user', f"SELECT password FROM users WHERE id={q(sid(seed, 'owner', OWNERS[0]['key']))};")
    if stored:
        return stored
    password = os.environ.get('SEED_OWNER_PASSWORD') or getpass.getpass('Password for seeded owner accounts: ')
    if len(password) < 8:
        raise RuntimeError('Use an owner password of at least 8 characters')
    return bcrypt_hash(password)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--seed', default='checkinn-demo-hotels-v1')
    parser.add_argument('--purge', action='store_true')
    parser.add_argument('--supabase', action='store_true', help='use the hosted databases of docker/.env')
    parser.add_argument('--documents', action='store_true', help='only upload the sample documents (with --supabase)')
    args = parser.parse_args()
    global HOSTED
    HOSTED = args.supabase
    if args.documents:
        if not HOSTED or args.purge:
            parser.error('--documents needs --supabase and no --purge: the test stack has no document storage')
        upload_documents()
        return
    if not HOSTED:
        verify_isolated()
    hotels = all_hotels()
    if args.purge:
        purge(args.seed, hotels)
        return

    admin_id = psql('checkinn_user', "SELECT id FROM users WHERE role='ADMIN' AND is_active ORDER BY created_at LIMIT 1;")
    if not admin_id:
        raise RuntimeError('An active ADMIN user is required as the reviewer of seeded approvals')
    uuid.UUID(admin_id)
    city_ids = lookup('checkinn_hotel', 'SELECT name, id FROM cities;')
    missing = sorted({hotel['city'] for hotel in hotels} - city_ids.keys())
    if missing:
        raise RuntimeError('Cities missing from checkinn_hotel; run init-test-canonical.py first: ' + ', '.join(missing))

    psql('checkinn_user', '\n'.join(account_rows(args.seed, seeded_password(args.seed))))
    psql('checkinn_hotel', '\n'.join(reference_rows(args.seed, admin_id)))
    policy_ids = lookup('checkinn_hotel', 'SELECT name, id FROM policy_category_types;')
    hotel_ids = {sid(args.seed, 'hotel', hotel['key']): hotel for hotel in hotels}
    present = set(psql('checkinn_hotel', f'SELECT id FROM hotels WHERE id IN ({id_list(hotel_ids)});').splitlines())
    psql('checkinn_hotel', '\n'.join(hotel_rows(args.seed, admin_id, hotels, city_ids, policy_ids)
                                     + correction_rows(args.seed, hotels) + refresh_counts({hotel['city'] for hotel in hotels})))

    ids = id_list(hotel_ids)
    summary = psql('checkinn_hotel',
                   f"SELECT (SELECT count(*) FROM hotels WHERE id IN ({ids})),"
                   f"(SELECT count(*) FROM room_types WHERE hotel_id IN ({ids})),"
                   f"(SELECT count(*) FROM media_assets WHERE target_id IN ({ids}) OR target_id IN "
                   f"(SELECT id FROM room_types WHERE hotel_id IN ({ids}))),"
                   f"(SELECT count(*) FROM hotel_reviews WHERE hotel_id IN ({ids}));")
    total, rooms, photos, reviews = summary.split('|')
    print(f"Seeded owners: {len(OWNERS)}; guests: {len(CATALOG['guests'])}; hotels: {total} ({len(hotels) - len(present)} new); "
          f'room types: {rooms}; photos: {photos}; reviews: {reviews}')


if __name__ == '__main__':
    main()
