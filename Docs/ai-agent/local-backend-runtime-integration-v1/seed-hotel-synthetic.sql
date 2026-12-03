-- Batch 10B.6A SYNTHETIC test-owned fixture for the disposable cluster b10b6a_hotel (127.0.0.1:55496) ONLY.
-- Not business data and not a reviewed approval. Hotel names carry the "B10B6A" marker; every actor is a synthetic
-- UUID (owner ...00a1, admin ...00a2, guests ...00b1-00b4). City names are plain geography so Vietnamese NLU can
-- resolve them. Inventory approval rows exist only so room types satisfy hotel-service's existing effective-approval
-- predicate (RoomTypeRepository.hasEffectiveInventoryApproval) inside this throwaway database. Booked counters on
-- room_availability are synthetic occupancy (no booking rows): they model "sold out" without any Agent WRITE.
BEGIN;
INSERT INTO provinces(id,name,latitude,longitude,hotel_count,created_at) VALUES
 ('b6a00000-0000-4000-8000-000000000101','Quảng Nam',NULL,NULL,1,now());
INSERT INTO cities(id,name,latitude,longitude,parent_id,hotel_count,created_at) VALUES
 ('b6a00000-0000-4000-8000-000000000201','Đà Nẵng',16.05,108.2,NULL,2,now()),
 ('b6a00000-0000-4000-8000-000000000202','Hội An',15.88,108.33,'b6a00000-0000-4000-8000-000000000101',1,now()),
 ('b6a00000-0000-4000-8000-000000000203','Huế',16.46,107.59,NULL,0,now());

INSERT INTO hotels(id,owner_id,city_id,name,description,accommodation_type,star_rating,address,business_license_number,
                   is_active,approved_status,created_at,updated_at) VALUES
 ('b6a00000-0000-4000-8000-000000001001','b6a00000-0000-4000-8000-0000000000a1','b6a00000-0000-4000-8000-000000000201',
  'B10B6A Sông Hàn Hotel','Synthetic fixture hotel near the river.','HOTEL',4,
  '{"street":"1 Synthetic Street","city":"Đà Nẵng","country":"Việt Nam"}','B10B6A-LIC-1',true,'APPROVED',now(),now()),
 ('b6a00000-0000-4000-8000-000000001002','b6a00000-0000-4000-8000-0000000000a1','b6a00000-0000-4000-8000-000000000201',
  'B10B6A Mỹ Khê Villa','Synthetic fixture villa.','VILLA',3,
  '{"street":"2 Synthetic Street","city":"Đà Nẵng","country":"Việt Nam"}','B10B6A-LIC-2',true,'APPROVED',now(),now()),
 ('b6a00000-0000-4000-8000-000000001003','b6a00000-0000-4000-8000-0000000000a1','b6a00000-0000-4000-8000-000000000202',
  'B10B6A Phố Cổ Guest House','Synthetic fixture guest house.','GUEST_HOUSE',2,
  '{"street":"3 Synthetic Street","city":"Hội An","country":"Việt Nam"}','B10B6A-LIC-3',true,'APPROVED',now(),now()),
 ('b6a00000-0000-4000-8000-000000001004','b6a00000-0000-4000-8000-0000000000a1','b6a00000-0000-4000-8000-000000000201',
  'B10B6A Draft Hotel','Synthetic unpublished draft.','HOTEL',5,
  '{"street":"4 Synthetic Street","city":"Đà Nẵng","country":"Việt Nam"}','B10B6A-LIC-4',false,'DRAFT',now(),now());

INSERT INTO room_types(id,hotel_id,name,description,base_price,capacity,amenities,is_active,total_rooms,created_at,updated_at) VALUES
 ('b6a00000-0000-4000-8000-000000002011','b6a00000-0000-4000-8000-000000001001','B10B6A Deluxe Double','Synthetic room.',1200000.00,'{"adults":2,"children":1}','["Wifi","Điều hòa"]',true,3,now(),now()),
 ('b6a00000-0000-4000-8000-000000002012','b6a00000-0000-4000-8000-000000001001','B10B6A Family Suite','Synthetic room.',2000000.00,'{"adults":4,"children":2}','["Wifi"]',true,2,now(),now()),
 ('b6a00000-0000-4000-8000-000000002013','b6a00000-0000-4000-8000-000000001001','B10B6A Unapproved Room','Synthetic room without approval.',900000.00,'{"adults":2,"children":0}','[]',true,4,now(),now()),
 ('b6a00000-0000-4000-8000-000000002021','b6a00000-0000-4000-8000-000000001002','B10B6A Garden Villa','Synthetic room.',800000.00,'{"adults":2,"children":1}','["Hồ bơi"]',true,2,now(),now()),
 ('b6a00000-0000-4000-8000-000000002031','b6a00000-0000-4000-8000-000000001003','B10B6A Standard Room','Synthetic room.',450000.00,'{"adults":2,"children":0}','[]',true,5,now(),now()),
 ('b6a00000-0000-4000-8000-000000002041','b6a00000-0000-4000-8000-000000001004','B10B6A Draft Room','Synthetic room of a draft hotel.',500000.00,'{"adults":2,"children":0}','[]',true,2,now(),now());

-- Effective inventory approval (synthetic provenance) for every room except ...2013.
INSERT INTO room_inventory_review_requests(id,room_id,hotel_id,previous_quantity,proposed_quantity,source,requested_by,requested_at,status,reviewed_by,reviewed_at,review_reason)
SELECT ('b6a00000-0000-4000-8000-00000000' || lpad((3000 + row_number() OVER (ORDER BY r.id))::text,4,'0'))::uuid,
       r.id,r.hotel_id,NULL,r.total_rooms,'B10B6A synthetic fixture','b6a00000-0000-4000-8000-0000000000a1',
       now() - interval '2 hours','APPROVED','b6a00000-0000-4000-8000-0000000000a2',now() - interval '1 hour','B10B6A synthetic fixture approval'
FROM room_types r WHERE r.id <> 'b6a00000-0000-4000-8000-000000002013';
INSERT INTO room_inventory_review_states(room_id,revision,latest_request_id,approved_request_id)
SELECT room_id,2,id,id FROM room_inventory_review_requests;

-- Synthetic occupancy: Deluxe Double sold out for nights 05/12 and 06/12; Garden Villa 1 of 2 left on 01/12.
INSERT INTO room_availability(id,room_type_id,date,held,booked,created_at,updated_at) VALUES
 ('b6a00000-0000-4000-8000-000000004001','b6a00000-0000-4000-8000-000000002011','2026-12-05',0,3,now(),now()),
 ('b6a00000-0000-4000-8000-000000004002','b6a00000-0000-4000-8000-000000002011','2026-12-06',0,3,now(),now()),
 ('b6a00000-0000-4000-8000-000000004003','b6a00000-0000-4000-8000-000000002021','2026-12-01',0,1,now(),now());

INSERT INTO hotel_reviews(id,hotel_id,guest_id,booking_id,rating,title,content,helpful_count,unhelpful_count,status,created_at,updated_at) VALUES
 ('b6a00000-0000-4000-8000-000000005001','b6a00000-0000-4000-8000-000000001001','b6a00000-0000-4000-8000-0000000000b1',NULL,9.00,'B10B6A','Synthetic review.',0,0,'PUBLISHED',now(),now()),
 ('b6a00000-0000-4000-8000-000000005002','b6a00000-0000-4000-8000-000000001001','b6a00000-0000-4000-8000-0000000000b2',NULL,8.00,'B10B6A','Synthetic review.',0,0,'PUBLISHED',now(),now()),
 ('b6a00000-0000-4000-8000-000000005003','b6a00000-0000-4000-8000-000000001001','b6a00000-0000-4000-8000-0000000000b3',NULL,2.00,'B10B6A','Synthetic pending review.',0,0,'PENDING',now(),now()),
 ('b6a00000-0000-4000-8000-000000005004','b6a00000-0000-4000-8000-000000001002','b6a00000-0000-4000-8000-0000000000b4',NULL,7.00,'B10B6A','Synthetic review.',0,0,'PUBLISHED',now(),now());

INSERT INTO amenity_catalog(code,label,description,active,created_by,updated_by) VALUES
 ('WIFI','Wi-Fi','B10B6A synthetic',true,'b6a00000-0000-4000-8000-0000000000a2','b6a00000-0000-4000-8000-0000000000a2'),
 ('POOL','Hồ bơi','B10B6A synthetic',true,'b6a00000-0000-4000-8000-0000000000a2','b6a00000-0000-4000-8000-0000000000a2'),
 ('SAUNA','Xông hơi','B10B6A synthetic inactive',false,'b6a00000-0000-4000-8000-0000000000a2','b6a00000-0000-4000-8000-0000000000a2');

INSERT INTO policy_category_types(id,name) VALUES ('b6a00000-0000-4000-8000-000000006001','B10B6A Nhận phòng');
INSERT INTO hotel_policies(id,hotel_id,category_id,content,is_active,created_at,updated_at) VALUES
 ('b6a00000-0000-4000-8000-000000006101','b6a00000-0000-4000-8000-000000001001','b6a00000-0000-4000-8000-000000006001','Synthetic policy text.',true,now(),now());
INSERT INTO hotel_questions(id,hotel_id,question,answer,is_active,created_at,updated_at) VALUES
 ('b6a00000-0000-4000-8000-000000006201','b6a00000-0000-4000-8000-000000001001','B10B6A synthetic question?','Synthetic answer.',true,now(),now());
COMMIT;
