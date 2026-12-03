# Batch 10B.6A — Local backend runtime integration và kiểm chứng READ với domain thực tế

## 1. Trạng thái cuối

**`LOCAL_BACKEND_RUNTIME_INTEGRATION_DEVELOPMENT_TARGET_MET`**

| Tiêu chí | Kết quả |
| --- | --- |
| Actual local runtime qua Gateway (Eureka `lb://`) | EXECUTED_PASS — 7 process + PostgreSQL + Redis, chỉ loopback |
| Actual Redis authentication parity | EXECUTED_PASS 13/13 (+1 NOT_RUN: reset-password OTP thật) |
| A01–A10 với actual domain contracts | **20/20 case EXECUTED_PASS** (formal + replay giống hệt) |
| Business flows qua Gateway + Agent HTTP API | **13/13 flow EXECUTED_PASS** (74 check), replay giống hệt |
| Grounding giá / availability / identity | Khớp dữ liệu DB synthetic ở mọi flow |
| Unauthorized READ / stale publication / superseded commit | 0 / 0 / 0 |
| Domain failure (timeout thật, outage thật) | `READ_UNAVAILABLE`, không dữ liệu bịa |
| Integration gap cần sửa trong Agent | **0** — không có thay đổi production code |
| Regression track đã chấp nhận | 0 thay đổi verdict ngoài ý muốn (§9) |
| Maven Agent / Gateway | BUILD SUCCESS: Agent 1447 (0 F/E, 5 opt-in skipped), Gateway 22/22 |
| Live Gemini / Agent WRITE / hosted-production | 0 / 0 / 0 |

E30 lịch sử vẫn **EXECUTED_FAIL** (oracle gốc, không đổi); `E30-CURRENT-POLICY-V1` vẫn PASS (§8). D4 UNRESOLVED; frontend,
D07/D08 và production acceptance vẫn chưa được chấp nhận.

## 2. Preflight

| Mục | Giá trị |
| --- | --- |
| Repo / branch / HEAD | `checkinn/`, `feat/ai-agent-gemini-evaluation`, `9ae4f7d2c25082918585033af583200eb64eb47f` |
| Working tree | 119 mục WIP của các batch trước, giữ nguyên (`preflight-git-status.txt`); không thao tác git nào |
| JDK / Maven | OpenJDK 21.0.9, Maven 3.9.9 offline (`-o`) |
| Baseline | Agent 1445 invocations (1442 PASS, 3 opt-in skipped), Gateway 22/22, recheck 13/13, E30-CURRENT PASS — retained từ 10B.5C-R |
| Hạ tầng có sẵn | Docker 29.9.3 chỉ có image `redis:7-alpine`; **không có image PostgreSQL/RabbitMQ**; PostgreSQL 18 native (service của người dùng trên 5432, không có credential → **không đụng tới**) |
| Domain jars | jar cũ (22/11) trễ hơn commit `de53ea5` (24/11). Đã build lại từ HEAD, offline, `-DskipTests`, không sửa source (`domain-jar-rebuild.log`, BUILD SUCCESS) |

Không cần tải dependency hay image mới.

## 3. Runtime topology thực tế

```
pass-through ghi nhận (test-owned, chỉ GET, không sửa byte)
        ▲  READ của Agent
client ─► api-gateway :8080 ─► ai-agent-service :8092 (jar production cho auth parity; Spring context test cho flows)
             │ lb:// qua eureka-server :8761
             ├─► auth-service :8081/gRPC 9091 ─► user-service :8082/gRPC 9097
             ├─► hotel-service :8083/gRPC 9092 ─┐
             └─► booking-service :8084/gRPC 9093┤
PostgreSQL 18 cluster test-owned 127.0.0.1:55496 (b10b6a_user/hotel/booking, profile canonical, Hibernate validate)
Redis 7 container test-owned b10b6a-redis 127.0.0.1:6390 (requirepass, AOF always để WAITAOF của rotation chạy được)
```

* **Không khởi chạy:** Config Server, Spring Boot Admin, RabbitMQ (không có), media, regulations, revenue, notification,
  place, travel-social, frontend.
* **Cấu hình hiệu lực được xác minh trước khi chạy:**
  * Default profile của hotel/booking dùng `ddl-auto: update` trên `localhost:5432`. Vì vậy mọi owner service chạy profile
    `canonical` (Flyway tắt, SQL init tắt, `validate`) với URL của cluster riêng.
  * Config import bị thay bằng file không tồn tại (`optional:`), `spring.cloud.config.enabled=false`, Admin client tắt.
  * Mọi service bind `127.0.0.1` (HTTP và gRPC) và đăng ký `127.0.0.1` vào Eureka.
  * RabbitMQ trỏ tới port loopback đóng (5679); `VNPAY_PAY_URL` trỏ tới `127.0.0.1:9`.
  * Đã quét `application*.yml` và Java source của user/auth/hotel/booking: không có host ngoài nào khác.
* **Hệ quả của việc thiếu RabbitMQ:** user/booking khởi động bình thường, nhưng health trả 503 (chỉ contributor `rabbit`).
  Listener retry và outbox relay báo lỗi kết nối, chỉ cục bộ. Các READ path A01–A10 không phụ thuộc RabbitMQ.
* **Cách ly mạng** (`network-loopback-check-v1.txt`): 12 listener đều `127.0.0.1`; 58/58 kết nối ESTABLISHED của các
  process test đều tới `127.0.0.1`.
* Mọi override là biến môi trường của process con (`runtime.py`). Không sửa `application.yml` nào; Agent mặc định vẫn OFF.

## 4. Dữ liệu synthetic

* `seed-hotel-synthetic.sql`, áp dụng bằng role owner vào DB hotel của cluster riêng:
  * Hotel có marker "B10B6A". Tên thành phố là địa danh thật để NLU nhận diện được.
  * Dữ liệu:
    * 3 khách sạn APPROVED: H1 4★ HOTEL, H2 3★ VILLA, H3 2★ GUEST_HOUSE ở Hội An (thuộc tỉnh Quảng Nam);
    * 1 khách sạn DRAFT/inactive;
    * 6 room type, trong đó R13 không có inventory approval;
    * counters `booked` synthetic: R11 hết phòng đêm 05 và 06/12, R21 còn 1/2 đêm 01/12;
    * 4 review: 3 PUBLISHED, 1 PENDING (2.00);
    * amenity catalog: 2 active, 1 inactive; policy và FAQ.
  * Inventory approval synthetic (request APPROVED + state revision 2) chỉ có để room type thỏa predicate
    `RoomTypeRepository.hasEffectiveInventoryApproval` hiện có. Không phải approval nghiệp vụ đã review.
* User DB: 3 khách hàng synthetic A/B/C, BCrypt hash của mật khẩu ngẫu nhiên tạo trong batch. Credential chỉ nằm trong
  `.local/evidence/batch-10b6a/` (Git-ignored).
* Không có booking, payment hay refund nào được tạo.

## 5. Authentication / security (actual Redis, actual Agent jar)

Token do **auth-service local thật** phát hành (`/api/auth/login` qua Gateway). Agent jar chạy với wiring production
(`AGENT_ENABLED=true` cục bộ cho process, FAKE, live Gemini OFF). Evidence: `auth-parity-v1.json`.

| ID | Kiểm tra | Kết quả |
| --- | --- | --- |
| AP01/02 | Thiếu token / token sai dạng → 401 | PASS |
| AP03/04 | Token CUSTOMER thật → tạo và đọc conversation | PASS |
| AP05/06 | User B đọc hoặc gửi message vào conversation của A → 404, 0 READ | PASS |
| AP07/08 | Logout thật (auth-service ghi `auth:revoked-token:<sha256>`) → 401; login mới → 200 | PASS |
| AP09a | `change-password` thật → **Agent và user-service cùng 200** (parity) | PASS — xem phát hiện S1 |
| AP09b | Generation mới ghi theo đúng key contract của user-service → Agent 401 **và** user-service 401 | PASS |
| AP09c | Rotation qua reset-password OTP thật | NOT_RUN (cần OTP qua notification/RabbitMQ) |
| AP10/11 | Token generation mới → 200; token của B không bị ảnh hưởng, vẫn 404 trên conversation của A | PASS |
| AP12 | Redis thật bị pause → **503 DEPENDENCY_UNAVAILABLE** (fail closed, khoảng 2.0 s) | PASS |
| AP13 | Redis khôi phục → 200 | PASS |
| AP14 | Characterization: message với adapter FAKE production → `GROUNDING_REJECTED` | Ghi nhận (§9 D2) |

Trong flow F14 (Agent context test, Redis thật): token bị logout giữa chừng → 401, state không đổi. Reference của A bị từ
chối trong conversation của B (409 `SELECTION_NOT_ADMITTED`).

## 6. A01–A10 — compatibility matrix

Đường thực thi: `AgentOrchestrator.turn` (scope + criteria `USER_CONFIRMED`) → `PolicyExecutor` → strict
`ToolArguments`/`ToolRegistry`/`ToolProjection` production → pass-through → actual Gateway → actual service/DB. Cùng URL
được GET lại để ghi raw status và shape. Không có mock response nào được tính. Evidence: `read-contract-formal-v1.json`,
`compatibility-matrix-v1.json`.

| Tool | Case (actual) | Endpoint thực | Adapter/projection | Orchestration | Chat tiếng Việt công khai |
| --- | --- | --- | --- | --- | --- |
| A01 search_hotels | browse, dated, price+star, empty | 200 | PASS | PASS | EXECUTED_PASS (F01–F04, F11) |
| A02 get_hotel | public; DRAFT → 404 → `NOT_PUBLIC_OR_MISSING` | 200/404 | PASS | PASS | EXECUTED_PASS (UI selection, comparison) |
| A03 list_public_rooms | R11, R12; R13 chưa approve bị loại | 200 | PASS | PASS | EXECUTED_PASS (F05) |
| A04 get_public_room | R11; R13 → 409 → `APPROVAL_REQUIRED` | 200/409 | PASS | PASS | EXECUTED_PASS (recheck F08/F15) |
| A05 check_availability | còn 3; hết (0); quantity 2 > 1 → false | 200 | PASS | PASS | EXECUTED_PASS (F05–F09, F15) |
| A06 resolve_locations | CITY, PROVINCE, rỗng | 200 | PASS | PASS | NOT_SUPPORTED (không có route; A01 tự resolve `cityName`) |
| A07 list_accommodation_types | VILLA → A07 rồi A01 → chỉ H2 | 200 | PASS | PASS | NOT_RUN qua chat |
| A08 list_amenity_catalog | WIFI → A08 (SAUNA inactive bị loại) rồi A01 → rỗng | 200 | PASS | PASS | NOT_RUN qua chat |
| A09 get_review_summaries | H1: 2 / 8.50 (PENDING bị loại); H3: 0 / null | 200 | PASS | PASS | EXECUTED_PASS (F12) |
| A10 get_cancellation_policy | STANDARD_24H_V1, 14:00, Asia/Ho_Chi_Minh, 24 h, `GENERAL_ONLY` | 200 | PASS | PASS | NOT_SUPPORTED (chat → UNSUPPORTED, 0 dispatch) |

**Đối chiếu ngữ nghĩa với source:**

* Method/path/query khớp `ToolId` và gateway rewrite (`/api/hotel/**` bỏ prefix; `/api/v1/**` và `/api/bookings/**` giữ
  nguyên).
* Giá: `basePrice`/`unitPrice` là VND/phòng/đêm, `totalPerNight = unitPrice × quantity`.
  * `lowestPrice` của A02 = 1 200 000. R13 (900 000, chưa approve) không được tính.
  * Projection chuẩn hoá BigDecimal (`1.2E+6` trong evidence nội bộ). Card công khai vẫn là `1200000.0`, nên đúng giá trị.
* Availability:
  * Dated offer có `availableRooms = total − held − booked` nhỏ nhất qua các đêm, cùng `checkedAt` UTC.
  * A05 kiểm tra `available == (availableRooms ≥ quantity)` và luôn kèm `reservationHold:false`.
  * Undated browse có `availableRooms/checkIn/checkedAt = null`, `occupancyBasis = BACKEND_DEFAULT_BROWSE`.
* Identity: A03/A04 trả `hotelId` cha khớp scope. A02 chỉ công khai `isActive && APPROVED`.
* Review: chỉ tính PUBLISHED. `averageRating = null` khi 0 review, không phải 0.
* Lỗi 404/409 được map đúng `UpstreamErrors` → `READ_UNAVAILABLE` với mã an toàn. Không lộ body thô.
* A08 + A01 rỗng là đúng ngữ nghĩa: có code trong catalog không chứng minh khách sạn có tiện nghi đó (không có amenity
  mapping được duyệt).

## 7. Business flows thực tế

Client → actual Gateway → actual Agent HTTP (JWT thật + Redis thật, ordered ingress, store production) → FAKE planner
scripted → actual domain. Evidence: `business-flow-formal-v1.json`, replay `business-flow-replay-2.json`.

| ID | Kịch bản | Kết quả |
| --- | --- | --- |
| F01 | Browse không ngày: 2 khách sạn công khai (DRAFT bị loại), giá tham khảo 1 200 000 / 800 000, không claim availability | PASS |
| F02 | Tìm có ngày + tuple đầy đủ (D3 xác nhận): query mang stay/occupancy, H1 còn 3, H2 còn 1 | PASS |
| F03 | Giá tối đa 1 triệu + 3 sao → chỉ H2 | PASS |
| F04 | Huế (không có khách sạn) → 0 card, không phải lỗi READ | PASS |
| F05–F07 | Chọn khách sạn từ reference (A02 mới) → loại phòng (R13 bị loại, capacity từ DB) → chọn R11 → A05 còn 3, "không giữ chỗ" | PASS |
| F08–F09 | Đổi ngày 5–7/12 → A04+A05 mới → **hết phòng (0)**; đổi 08–10/12 → còn 3; không còn ngày cũ trong response | PASS |
| F10 | Browse không occupancy → chọn phòng → đổi ngày → `NEED_OCCUPANCY`, 0 A05 (D3) | PASS |
| F11 | So sánh giá hai khách sạn đầu → A01 mới + 2×A02, giá DB, nêu đúng lựa chọn rẻ hơn | PASS |
| F12 | "Xem đánh giá khách sạn đã chọn" → 1 A09 mới, 2 review / 8.50. Câu hỏi chính sách hủy → `UNSUPPORTED`, không bịa điều khoản | PASS |
| F13a | hotel-service bị **suspend thật** (NtSuspendProcess) → tool timeout 10 s → `READ_UNAVAILABLE` (10 030 ms) | PASS |
| F13b | hotel-service bị **dừng thật** → Gateway 503 → `READ_UNAVAILABLE`, 0 card; restart → GROUNDED | PASS |
| F14 | User B: đọc/gửi → 404, dùng reference của A → 409, 0 READ; token A logout → 401, state không đổi | PASS |
| F15 | Supersession thật: A05 cũ (01–03) bị treo trong hotel-service bị suspend; lệnh đổi ngày mới supersede → cũ `409 REQUEST_SUPERSEDED` (khoảng 2.07 s) → resume → mới GROUNDED (08–10 còn phòng); snapshot không có availability 01–03; A05 cũ thật sự đã được gửi | PASS |

Fault coverage của F13a/F13b/F15 là **fault thật trên process test-owned** (suspend/stop/restart), không phải response
giả. Không có fault injection malformed-response trong batch này. Malformed response đã được phủ bởi suite synthetic trước
đó (RETAINED_EVIDENCE).

## 8. Integration gaps, nguyên nhân và quyết định

Không phát hiện mismatch nào giữa Agent adapter/projection/orchestration và actual domain contracts. Vì vậy không có sửa
đổi production. Các phát hiện:

| # | Phát hiện | Nguyên nhân (source) | Quyết định |
| --- | --- | --- | --- |
| S1 | Đổi mật khẩu **không** vô hiệu session cũ | `UserService.changePassword` không gọi `rotateUserSessions`; chỉ `resetPassword` (OTP) gọi | Agent nhất quán với user-service (AP09a). Đây là hành vi domain, nằm ngoài phạm vi. **Đề xuất** cho user-service: xoay generation khi đổi mật khẩu. Chưa thực hiện vì là thay đổi domain/security contract |
| O1 | `maxPrice` gửi dạng `1E+6` | Agent encode BigDecimal bằng `asText()` | hotel-service bind BigDecimal chính xác, kết quả lọc đúng (F03). Không sửa (YAGNI). Ghi nhận rủi ro nếu sau này domain validate dạng chuỗi |
| O2 | Health của user/booking trả 503 khi không có RabbitMQ | Contributor `rabbit` | Chỉ ảnh hưởng probe; READ không phụ thuộc |
| D1 | Adapter FAKE production không bao giờ đề xuất tool → message `GROUNDING_REJECTED` (AP14) | Thiết kế: FAKE là placeholder không có model | Flow dùng planner FAKE scripted test-owned, giống các batch trước. Hành vi model thật thuộc 10B.6B |
| D2 | Selected room TTL 30 s | — | Trong runtime thật, setup (tìm → chọn → phòng → chọn) mất khoảng 0.3–0.6 s. Timeout 10 s cộng supersession vẫn dưới TTL. Không có bằng chứng ảnh hưởng → **không kéo dài TTL** |
| D3 | `NEED_DESTINATION` khi đã chọn phòng | Planner đề xuất sai tool | Không tái hiện với planner đúng policy trong runtime thật (mọi recheck đều có A04→A05). Giữ nguyên |
| D4 | Owner chỉ có tối đa 10 conversation sống (429 `CONVERSATION_LIMIT`) | Product rule `OWNER_CAPACITY` | Harness dùng user C thay vì nới limit |

Trong quá trình dev (trước freeze) có 3 lần chạy chỉ sửa harness:

* card type `AVAILABILITY`/`REVIEW_SUMMARY`;
* so sánh số theo giá trị;
* conversation cap → dùng user C;
* tách danh sách failure.

Không có expected outcome nào bị đổi để lấy PASS.

## 9. Regression và Maven

`run_regression.sh` (bản sao không đổi của script 10B.5C-R, chỉ đổi thư mục output; observation vào `target/`, evidence
cũ không bị ghi đè). Log: `regression-replay-v1.log`.

| Track | Accepted | Sau batch |
| --- | --- | --- |
| Public API v2 | PASS | 2/2 test PASS |
| Synthetic development / main60 / main60-reviewed / fresh12 | 8/8, 59/60, 59/60, 12/12 | giống hệt |
| Current-policy v1 / v2 | 7/8 / 8/8 | giống hệt |
| Supplemental / routes-extra / targeted closure | 11/11, 3/3, 29/29 | giống hệt |
| Context reviewed / strict | 40/40, 85/85 / 37/40, 81/85 | giống hệt |
| Historical non-context / context | 25/14/0/1, 26/13/0/1 | giống hệt |
| Auth controls | 25 PASS, 2 opt-in skipped | 27 run, 0 F/E, 2 skipped |
| Ordered ingress + credential evaluator | 15/15 | 15/15 |
| Gateway dataset 10B.5C v1 (actual Gateway) | 29 PASS / 1 FAIL (E30) | 29 / 1, critical 0 |
| Gateway dataset 10B.5C-R (2 replay) | 13/13 + L03 FAIL | 13 PASS + L03 FAIL ×2; **E30-CURRENT-POLICY-V1 PASS ×2** |

Unintended regressions: 0. Oracle E30 gốc và E30-CURRENT không bị sửa.

| Maven | Kết quả |
| --- | --- |
| `-pl ai-agent-service package` | **1447 tests, 0 failures, 0 errors, 5 skipped, BUILD SUCCESS** (2:28). +2 = `LocalBackendRuntimeIntegrationTest` (opt-in, skipped khi thiếu flag); 3 skipped cũ không đổi |
| `-pl api-gateway package` (chạy sau khi dừng stack vì jar đang bị dùng) | **22 tests, 0 F/E/S, BUILD SUCCESS** |
| Formal `LocalBackendRuntimeIntegrationTest` (flag bật) | 2 tests, 0 F/E, BUILD SUCCESS (`formal-run-v1.log`); replay `replay-run-2.log` giống hệt |
| Rebuild domain jars `-DskipTests` | BUILD SUCCESS (không phải bằng chứng test suite domain) |

Lưu ý: jar Gateway trong `target/` đã được build lại sau formal run (source không đổi). Hash trong `candidate-freeze-v1.json`
là của jar đã dùng khi chạy formal.

## 10. File thay đổi

| Loại | File |
| --- | --- |
| Production | **Không có** |
| Test mới (opt-in) | `ai-agent-service/src/test/java/com/example/aiagent/orchestration/LocalBackendRuntimeIntegrationTest.java` |
| Tài liệu | `ai-agent-service/README.md` (mục 10B.6A), báo cáo này |
| Evidence/scripts | `Docs/ai-agent/local-backend-runtime-integration-v1/` |
| Build output | Các jar `target/` của user/auth/hotel/booking/eureka được build lại từ HEAD (không sửa source) |

Không sửa Gateway, domain service, place-service, frontend hay cấu hình mặc định.

## 11. Blocker còn lại và giới hạn

* NOT_RUN:
  * reset-password OTP thật (cần RabbitMQ/notification);
  * chat route cho A06/A07/A08/A10 (không mở rộng NLU, theo yêu cầu);
  * malformed response từ domain thật (không thể tạo nếu không thêm hook vào domain);
  * live Gemini; frontend; production acceptance.
* Một Agent instance, state in-memory. Inventory là counters synthetic, không có booking flow thật.
* Hosted Supabase và dữ liệu production không được chạm tới. Kết quả là local development evidence, không phải bằng chứng
  production readiness.

## 12. Đề xuất batch tiếp theo

Development target đã đạt. Đề xuất: **BATCH 10B.6B — CONTROLLED GEMINI RUNTIME INTEGRATION** trên đúng topology local
này (`runtime.py`), thay planner FAKE scripted bằng model thật dưới các gate hiện có. Batch này **chưa bắt đầu**, không gọi
Gemini.

## 13. Evidence

`Docs/ai-agent/local-backend-runtime-integration-v1/`

| Nội dung | File | Loại |
| --- | --- | --- |
| Preflight, rebuild jar | `preflight-git-status.txt`, `domain-jar-rebuild.log` | EXECUTED |
| Runtime / cluster / seed | `runtime.py`, `local_cluster.py`, `seed-hotel-synthetic.sql`, `network-loopback-check-v1.txt` | EXECUTED |
| Auth parity | `auth_parity.py`, `auth-parity-v1.json` | EXECUTED |
| Freeze | `candidate-freeze-v1.json` (test, seed, scripts, 6 runtime jar) | EXECUTED |
| Formal / replay | `run_flows.py`, `formal-run-v1.log`, `read-contract-formal-v1.json`, `business-flow-formal-v1.json`, `replay-run-2.log`, `*-replay-2.json` | EXECUTED |
| Dev runs (trước freeze) | `flows-dev-run-{1,2,3}.log` | EXECUTED (không tính) |
| Matrix / invariants | `summarize.py`, `compatibility-matrix-v1.json` (11/11 invariant PASS) | dẫn xuất từ formal |
| Regression | `run_regression.sh`, `regression-replay-v1.log`, `gateway-10b5c-dataset-replay.json`, `recheck-dataset-replay-{2,3}.json` | EXECUTED |
| Maven | `final-agent-package.log`, `final-gateway-package.log` | EXECUTED |
| Cleanup | `cleanup-v1.txt` | EXECUTED |
| Redis actual 13/13 (10B.5B-R), E30 gốc | `../jwt-revocation-parity-v1/`, `../contextual-availability-recheck-v1/` | RETAINED_EVIDENCE |

Không có JWT, mật khẩu, mật khẩu DB/Redis hay dữ liệu khách hàng thật trong evidence. Credential private nằm ở
`.local/evidence/batch-10b6a/`, đã bị xóa khi cleanup.
