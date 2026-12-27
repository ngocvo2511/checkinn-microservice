"""Seeds demo hotel owners and published hotels into the isolated test stack (postgres-test).

Creates 3 OWNER accounts in checkinn_user and 10 APPROVED hotels in checkinn_hotel with photos,
room types, reviewed room inventory, reviewed amenity mappings, policies and FAQs, so the hotels
appear in public search and can be booked. Row ids are derived from --seed, so a re-run inserts
nothing new and --purge removes exactly what this script created. Shared reference rows (amenity
catalog codes, amenity/policy category types) are inserted only when missing and kept on purge.

Photos are public Unsplash URLs; nothing is uploaded to Storage. Verification document paths are
placeholders, so the admin document viewer cannot open them for these hotels.

The owner password comes from SEED_OWNER_PASSWORD (or an interactive prompt) and is never printed.
Hashing uses the local httpd:2.4-alpine image's htpasswd, which reads the password from stdin.

    python -X utf8 docker/hotel-seed.py
    python -X utf8 docker/hotel-seed.py --purge
    python -X utf8 docker/hotel-seed.py --supabase    # hosted databases of docker/.env; also accepts --purge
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
                        ('Thang máy', ['ELEVATOR']), ('Bãi đỗ xe miễn phí', ['PARKING'])],
    'Dịch vụ khách sạn': [('Lễ tân 24 giờ', ['FRONT_DESK_24H']), ('Dịch vụ giặt ủi', ['LAUNDRY']),
                          ('Đưa đón sân bay', ['AIRPORT_SHUTTLE'])],
    'Ẩm thực': [('Nhà hàng', ['RESTAURANT']), ('Quầy bar', ['BAR'])],
    'Thư giãn & Giải trí': [('Hồ bơi ngoài trời', ['POOL']), ('Spa & massage', ['SPA']), ('Phòng gym', ['GYM']),
                            ('Bãi biển riêng', ['BEACH_ACCESS']), ('Khu vui chơi trẻ em', ['KIDS_CLUB'])],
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
                         'Dịch vụ giặt ủi', 'Đưa đón sân bay', 'Spa & massage'],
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
                         'Khu vui chơi trẻ em'],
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


def owner_rows(seed, password_hash):
    rows = []
    for owner in OWNERS:
        user_id = sid(seed, 'owner', owner['key'])
        rows.append(
            f"INSERT INTO users(id,username,email,password,role,is_email_verified,is_active,created_at) VALUES "
            f"({q(user_id)},{q(OWNER_USERNAME_PREFIX + owner['key'])},{q('seed.owner' + owner['key'] + '@checkinn.test')},"
            f"{q(password_hash)},'OWNER',true,true,now()) ON CONFLICT (id) DO NOTHING;")
        rows.append(
            f"INSERT INTO user_profiles(id,full_name,gender,birth_date,phone,address,country,user_id) VALUES "
            f"({q(sid(seed, 'owner-profile', owner['key']))},{q(owner['name'])},{q(owner['gender'])},{q(owner['birth'])},"
            f"{q(owner['phone'])},{q(owner['address'])},'Việt Nam',{q(user_id)}) ON CONFLICT (id) DO NOTHING;")
    return rows


def reference_rows(seed, admin_id):
    rows = []
    for code, label in AMENITY_CATALOG:
        rows.append(
            f"INSERT INTO amenity_catalog(code,label,description,active,created_by,updated_by) VALUES "
            f"({q(code)},{q(label)},NULL,true,{q(admin_id)},{q(admin_id)}) ON CONFLICT (code) DO NOTHING;")
    for name in AMENITY_GROUPS:
        rows.append(f"INSERT INTO amenity_category_types(id,name) SELECT {q(sid(seed, 'amenity-type', name))},{q(name)} "
                    f"WHERE NOT EXISTS (SELECT 1 FROM amenity_category_types WHERE name={q(name)});")
    for name in POLICY_CATEGORIES:
        rows.append(f"INSERT INTO policy_category_types(id,name) SELECT {q(sid(seed, 'policy-type', name))},{q(name)} "
                    f"WHERE NOT EXISTS (SELECT 1 FROM policy_category_types WHERE name={q(name)});")
    return rows


def hotel_rows(seed, admin_id, base_time):
    rows, photo_cursor, room_photo_cursor = [], 0, 0
    city_counts = {}
    for index, (owner_key, name, kind, stars, city, street, lat, lng, amenities, description, plan) in enumerate(HOTELS):
        hotel_id = sid(seed, 'hotel', index)
        owner_id = sid(seed, 'owner', owner_key)
        created = base_time + timedelta(hours=index)
        requested = created + timedelta(minutes=20)
        reviewed = created + timedelta(hours=2)
        city_counts[city] = city_counts.get(city, 0) + 1
        address = {'street': street, 'city': city, 'country': 'Việt Nam', 'latitude': lat, 'longitude': lng,
                   'coordinateSource': 'OWNER_PROVIDED'}
        docs = f'seed/hotel-documents/{hotel_id}'
        rows.append(
            "INSERT INTO hotels(id,owner_id,city_id,name,description,accommodation_type,revision,star_rating,address,"
            "contact_email,contact_phone,business_license_number,tax_id,operation_license_number,owner_identity_number,"
            "business_license_file_path,operation_license_file_path,owner_identity_front_path,owner_identity_back_path,"
            "is_active,approved_status,created_at,updated_at) "
            f"SELECT {q(hotel_id)},{q(owner_id)},c.id,{q(name)},{q(description)},{q(kind)},0,{stars},{qj(address)},"
            f"{q(f'booking{index + 1}@seed-hotels.checkinn.test')},{q(f'02363{index:06d}')},{q(f'SEED-BL-{index + 1:04d}')},"
            f"{q(f'03{index + 1:08d}')},{q(f'SEED-OL-{index + 1:04d}')},{q(f'0790{owner_key}{index:07d}')},"
            f"{q(docs + '/business-license.pdf')},{q(docs + '/operation-license.pdf')},{q(docs + '/identity-front.jpg')},"
            f"{q(docs + '/identity-back.jpg')},true,'APPROVED',{q(created.isoformat())},{q(reviewed.isoformat())} "
            f"FROM cities c WHERE c.name={q(city)} ON CONFLICT (id) DO NOTHING;")

        for order in range(5):
            photo = HOTEL_PHOTOS[photo_cursor % len(HOTEL_PHOTOS)]
            photo_cursor += 1
            rows.append(
                "INSERT INTO media_assets(id,target_id,target_type,url,is_thumbnail,sort_order,created_at,updated_at) VALUES "
                f"({q(sid(seed, 'hotel-photo', index, order))},{q(hotel_id)},'HOTEL',{q(UNSPLASH.format(photo))},"
                f"{q(order == 0)},{order},{q(created.isoformat())},{q(created.isoformat())}) ON CONFLICT (id) DO NOTHING;")

        for group, items in AMENITY_GROUPS.items():
            chosen = [(title, codes) for title, codes in items if title in amenities]
            if not chosen:
                continue
            category_id = sid(seed, 'amenity-category', index, group)
            rows.append(
                "INSERT INTO hotel_amenity_categories(id,hotel_id,title,is_active,created_at,updated_at) VALUES "
                f"({q(category_id)},{q(hotel_id)},{q(group)},true,{q(created.isoformat())},{q(created.isoformat())}) "
                "ON CONFLICT (id) DO NOTHING;")
            for title, codes in chosen:
                amenity_id = sid(seed, 'amenity', index, title)
                request_id = sid(seed, 'amenity-request', index, title)
                rows.append(
                    "INSERT INTO hotel_amenities(id,category_id,title,is_active,created_at) VALUES "
                    f"({q(amenity_id)},{q(category_id)},{q(title)},true,{q(created.isoformat())}) ON CONFLICT (id) DO NOTHING;")
                rows.append(
                    "INSERT INTO amenity_mapping_requests(id,hotel_id,amenity_id,title_snapshot,requested_by,requested_at,note,"
                    "status,reviewed_by,reviewed_at,review_reason) VALUES "
                    f"({q(request_id)},{q(hotel_id)},{q(amenity_id)},{q(title)},{q(owner_id)},{q(requested.isoformat())},"
                    f"{q('Tiện nghi có sẵn tại khách sạn')},'APPROVED',{q(admin_id)},{q(reviewed.isoformat())},"
                    f"{q('Đã xác minh khi duyệt hồ sơ khách sạn')}) ON CONFLICT (id) DO NOTHING;")
                for code in codes:
                    rows.append(f"INSERT INTO amenity_mapping_request_codes(request_id,code) SELECT {q(request_id)},{q(code)} "
                                f"WHERE NOT EXISTS (SELECT 1 FROM amenity_mapping_request_codes WHERE request_id={q(request_id)} AND code={q(code)});")
                # Revision 2 mirrors one proposal plus one review through the API.
                rows.append(
                    "INSERT INTO amenity_mapping_states(amenity_id,hotel_id,revision,latest_request_id,approved_request_id) VALUES "
                    f"({q(amenity_id)},{q(hotel_id)},2,{q(request_id)},{q(request_id)}) ON CONFLICT DO NOTHING;")

        for order, category in enumerate(POLICY_CATEGORIES):
            text = POLICY_TEXT[category]
            if category == 'Thú cưng' and 'VILLA' == kind:
                text = 'Cho phép thú cưng nhỏ dưới 10 kg, phụ thu 200.000đ/đêm.'
            rows.append(
                "INSERT INTO hotel_policies(id,hotel_id,category_id,content,is_active,created_at,updated_at) "
                f"SELECT {q(sid(seed, 'policy', index, category))},{q(hotel_id)},p.id,{q(text)},true,"
                f"{q(created.isoformat())},{q(created.isoformat())} FROM policy_category_types p WHERE p.name={q(category)} "
                "ORDER BY p.id LIMIT 1 ON CONFLICT (id) DO NOTHING;")

        for order, (question, answer) in enumerate(QUESTIONS):
            rows.append(
                "INSERT INTO hotel_questions(id,hotel_id,question,answer,is_active,created_at,updated_at) VALUES "
                f"({q(sid(seed, 'question', index, order))},{q(hotel_id)},{q(question)},{q(answer)},true,"
                f"{q(created.isoformat())},{q(created.isoformat())}) ON CONFLICT (id) DO NOTHING;")

        for room_index, (room_name, price, adults, children, bed, size, breakfast, breakfast_qty, total) in enumerate(ROOM_PLANS[plan]):
            room_id = sid(seed, 'room', index, room_index)
            request_id = sid(seed, 'inventory-request', index, room_index)
            capacity = {'adults': adults, 'children': children, 'bedType': bed, 'roomSize': size,
                        'breakfastIncluded': breakfast, 'breakfastQuantity': breakfast_qty}
            room_amenities = ROOM_AMENITIES[:6 + room_index * 2]
            room_description = (f'{room_name} rộng {size} m², {bed}, tối đa {adults} người lớn'
                                + (f' và {children} trẻ em' if children else '') + '.'
                                + (' Đã bao gồm bữa sáng.' if breakfast else ' Không bao gồm bữa sáng.'))
            rows.append(
                "INSERT INTO room_types(id,hotel_id,name,description,base_price,capacity,amenities,is_active,total_rooms,"
                "created_at,updated_at) VALUES "
                f"({q(room_id)},{q(hotel_id)},{q(room_name)},{q(room_description)},{price},{qj(capacity)},"
                f"{qj(room_amenities)},true,{total},{q(created.isoformat())},{q(created.isoformat())}) ON CONFLICT (id) DO NOTHING;")
            rows.append(
                "INSERT INTO room_inventory_review_requests(id,room_id,hotel_id,previous_quantity,proposed_quantity,source,"
                "requested_by,requested_at,status,reviewed_by,reviewed_at,review_reason) VALUES "
                f"({q(request_id)},{q(room_id)},{q(hotel_id)},NULL,{total},{q(SEED_SOURCE)},{q(owner_id)},"
                f"{q(requested.isoformat())},'APPROVED',{q(admin_id)},{q(reviewed.isoformat())},"
                f"{q('Số phòng khớp hồ sơ đăng ký')}) ON CONFLICT (id) DO NOTHING;")
            # hasEffectiveInventoryApproval requires revision >= 2 (one proposal plus one review).
            rows.append(
                "INSERT INTO room_inventory_review_states(room_id,revision,latest_request_id,approved_request_id) VALUES "
                f"({q(room_id)},2,{q(request_id)},{q(request_id)}) ON CONFLICT (room_id) DO NOTHING;")
            for order in range(2):
                photo = ROOM_PHOTOS[room_photo_cursor % len(ROOM_PHOTOS)]
                room_photo_cursor += 1
                rows.append(
                    "INSERT INTO media_assets(id,target_id,target_type,url,is_thumbnail,sort_order,created_at,updated_at) VALUES "
                    f"({q(sid(seed, 'room-photo', index, room_index, order))},{q(room_id)},'ROOM_TYPE',"
                    f"{q(UNSPLASH.format(photo))},{q(order == 0)},{order},{q(created.isoformat())},{q(created.isoformat())}) "
                    "ON CONFLICT (id) DO NOTHING;")
    return rows, city_counts


def adjust_counts(city_counts, sign):
    rows = []
    for city, count in city_counts.items():
        rows.append(f"UPDATE cities SET hotel_count=GREATEST(hotel_count{sign}{count},0) WHERE name={q(city)};")
        rows.append(f"UPDATE provinces SET hotel_count=GREATEST(hotel_count{sign}{count},0) "
                    f"WHERE id=(SELECT parent_id FROM cities WHERE name={q(city)});")
    return rows


def purge(seed):
    hotel_ids = ','.join(q(sid(seed, 'hotel', i)) for i in range(len(HOTELS)))
    existing = psql('checkinn_hotel', f"SELECT c.name, count(*) FROM hotels h JOIN cities c ON c.id=h.city_id "
                                      f"WHERE h.id IN ({hotel_ids}) GROUP BY c.name;")
    counts = {line.split('|')[0]: int(line.split('|')[1]) for line in existing.splitlines() if line}
    rooms = f"SELECT id FROM room_types WHERE hotel_id IN ({hotel_ids})"
    amenities = (f"SELECT a.id FROM hotel_amenities a JOIN hotel_amenity_categories c ON c.id=a.category_id "
                 f"WHERE c.hotel_id IN ({hotel_ids})")
    psql('checkinn_hotel', '\n'.join([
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
        *adjust_counts(counts, '-'),
    ]))
    owner_ids = ','.join(q(sid(seed, 'owner', o['key'])) for o in OWNERS)
    psql('checkinn_user', f"DELETE FROM user_profiles WHERE user_id IN ({owner_ids});\n"
                          f"DELETE FROM users WHERE id IN ({owner_ids}) AND username LIKE '{OWNER_USERNAME_PREFIX}%';")
    print(f'Removed seeded hotels: {sum(counts.values())}; owners: {len(OWNERS)}')


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--seed', default='checkinn-demo-hotels-v1')
    parser.add_argument('--purge', action='store_true')
    parser.add_argument('--supabase', action='store_true', help='use the hosted databases of docker/.env')
    args = parser.parse_args()
    global HOSTED
    HOSTED = args.supabase
    if not HOSTED:
        verify_isolated()
    if args.purge:
        purge(args.seed)
        return

    admin_id = psql('checkinn_user', "SELECT id FROM users WHERE role='ADMIN' AND is_active ORDER BY created_at LIMIT 1;")
    if not admin_id:
        raise RuntimeError('An active ADMIN user is required as the reviewer of seeded approvals')
    uuid.UUID(admin_id)
    missing = psql('checkinn_hotel', 'SELECT string_agg(n, \', \') FROM (VALUES '
                   + ','.join(f'({q(h[4])})' for h in HOTELS) + ') v(n) WHERE NOT EXISTS (SELECT 1 FROM cities WHERE name=n);')
    if missing:
        raise RuntimeError('Cities missing from checkinn_hotel; run init-test-canonical.py first: ' + missing)

    already = psql('checkinn_hotel', f"SELECT count(*) FROM hotels WHERE id={q(sid(args.seed, 'hotel', 0))};") == '1'
    password = os.environ.get('SEED_OWNER_PASSWORD') or getpass.getpass('Password for seeded owner accounts: ')
    if len(password) < 8:
        raise RuntimeError('Use an owner password of at least 8 characters')
    psql('checkinn_user', '\n'.join(owner_rows(args.seed, bcrypt_hash(password))))

    base_time = datetime(2026, 11, 1, 8, 0, tzinfo=timezone.utc)
    rows, city_counts = hotel_rows(args.seed, admin_id, base_time)
    psql('checkinn_hotel', '\n'.join(reference_rows(args.seed, admin_id) + rows
                                     + ([] if already else adjust_counts(city_counts, '+'))))

    hotel_ids = ','.join(q(sid(args.seed, 'hotel', i)) for i in range(len(HOTELS)))
    summary = psql('checkinn_hotel',
                   f"SELECT (SELECT count(*) FROM hotels WHERE id IN ({hotel_ids})),"
                   f"(SELECT count(*) FROM room_types WHERE hotel_id IN ({hotel_ids})),"
                   f"(SELECT count(*) FROM media_assets WHERE target_id IN ({hotel_ids}) OR target_id IN "
                   f"(SELECT id FROM room_types WHERE hotel_id IN ({hotel_ids})));")
    hotels, rooms, photos = summary.split('|')
    print(f'Seeded owners: {len(OWNERS)} ({OWNER_USERNAME_PREFIX}1..{len(OWNERS)}); hotels: {hotels}; '
          f'room types: {rooms}; photos: {photos}')


if __name__ == '__main__':
    main()
