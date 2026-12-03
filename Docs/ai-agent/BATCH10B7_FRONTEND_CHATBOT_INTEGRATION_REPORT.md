# Batch 10B.7 — Frontend chatbot integration

Ngày kiểm chứng: **01/12/2026**, Asia/Saigon.

## 1. Trạng thái và phạm vi

**`FRONTEND_CHATBOT_INTEGRATION_DEVELOPMENT_TARGET_MET`** — cho local development
và supported READ flows; không phải full-system hoặc production acceptance.

Đã triển khai widget CUSTOMER trong frontend CheckInn, dùng public Agent API qua
Gateway và JWT flow hiện có. Không đổi backend production, API contract, schema,
domain services, Place/Nearby, model hoặc business rules. Backend chỉ thêm một
test bridge opt-in để tái sử dụng scripted FAKE planner của 10B.6A trong browser.
Không có live Gemini request mới; campaign 10B.6B vẫn seal **42/60**, không dùng
18 requests còn lại. Defaults Agent OFF / FAKE / live OFF giữ nguyên.

Frontend ban đầu sạch. Backend đã có các edits/untracked files của 10B.6B và hai
IDE files; giữ nguyên, không stage/commit/push/reset/clean. Báo cáo này phân biệt
actual execution, mock tests, retained evidence và NOT_RUN; không phải production
acceptance hoặc chứng nhận money movement.

## 2. Changed files và UI

| Repository / files | Thay đổi |
| --- | --- |
| Frontend `components/AgentChat.tsx` | Launcher, mở/thu nhỏ/đóng, welcome/suggestions, history trong bộ nhớ, input/draft, loading/error/reload, cards và disclosures, occupancy/clarification, responsive/keyboard |
| Frontend `lib/api/agent.ts` | Typed public projection, successful payload validation, Bearer requests với bounded body deadline, exact request DTOs |
| Frontend `lib/agent-session.ts` | Conversation/revision/pending state, local request sequence, server ingress ordering, stale-response rejection và GET recovery, account lifetime |
| Frontend `app/providers.tsx` | Mount widget dưới SessionProvider, chỉ cho CUSTOMER; đổi user/token sẽ remount và bỏ state cũ |
| Frontend `tests/agent-session.test.mjs` | DTO/transport/lifecycle regressions |
| Frontend `tests/browser/{agent-chat,agent-actual}.spec.ts` | 12 mock scenarios và 2 actual-backend journeys |
| Frontend `playwright.agent*.config.ts`, `playwright.config.ts` | Dedicated mock/actual runners; tách khỏi default standalone suite |
| Frontend `package.json`, `tests/README.md` | Scripts và prerequisites; không đổi dependencies/lockfile |
| Backend `ai-agent-service/src/test/java/com/example/aiagent/orchestration/FrontendBrowserRuntimeTest.java` | Test-only Agent HTTP bridge, reuse nguyên 10B.6A Planner, opt-in, loopback, tối đa 20 phút, stop marker |
| Backend `Docs/ai-agent/frontend-chatbot-integration-v1/browser_runtime.py` | Process-local isolated runner; không seed/migrate/call model |
| Backend report này và `frontend-chatbot-integration-v1/screenshots/` | Evidence và hướng dẫn chạy |

Widget dùng màu xanh `#0057FF`, rounded cards, Lucide và `useAuth` có sẵn; không
thêm UI library. Enter gửi, Shift+Enter xuống dòng, IME không bị gửi nhầm, Escape
thu nhỏ và trả focus về launcher. Đây là dialog không modal nên người dùng vẫn
có thể tương tác với trang. Close/minimize giữ history trong phiên; reload trang,
logout hoặc đổi account/token bỏ history, references và pending actions.

### Screenshots — actual backend, không phải mockup

Desktop **1280×900**, sau đổi ngày: room detail tham khảo và availability hết phòng
được hiển thị riêng; không diễn giải thành reservation hold.

![Actual Gateway desktop](frontend-chatbot-integration-v1/screenshots/desktop-actual.png)

Mobile **390×844**, vùng chat cuộn độc lập, input và header nằm trong viewport.

![Actual Gateway mobile](frontend-chatbot-integration-v1/screenshots/mobile-actual.png)

Ảnh đã được mở và kiểm tra trực tiếp. Tên tài khoản/khách sạn đều là synthetic
fixture của 10B.6A/6B; không có credential, JWT hoặc dữ liệu khách hàng thật.
`desktop-mock.png` / `mobile-mock.png` là ảnh browser với intercepted API, lưu
riêng để không nhầm với hai ảnh actual ở trên.

## 3. API integration và lifecycle

Đối chiếu source `AgentApiController`, `AgentApiRequests`, `PublicAgentApplication`,
`PublicAgentView`, `AgentApiErrors`, `ResponseSemantics`, Gateway routing/CORS,
frontend session/auth/transport và tests hiện có trước khi triển khai.

| Endpoint | Request frontend |
| --- | --- |
| `POST /api/agent/conversations` | `{}`; server cấp ID/owner |
| `GET /api/agent/conversations/{id}` | Bearer, no-store, không body |
| `POST .../{id}/messages` | `{expectedRevision, message}`; giới hạn 4096 UTF-8 bytes |
| `POST .../{id}/selections` | `{expectedRevision, reference}`; chỉ reference opaque hiện hành do backend cấp |
| `POST .../{id}/confirmations` | `{expectedRevision, confirmationType:"OCCUPANCY", occupancy:{adults,children,rooms}}`; lặp chính xác pending tuple |

Tái sử dụng `bookingFetch`, `responseError`, `ApiRequestError` và existing auth
infrastructure. Deadline 35 giây áp dụng cả response body; không có automatic
POST retry hoặc fallback endpoint. Error prose từ dependency không render.
Frontend không gửi `ingressGeneration`, owner/role/provenance hoặc hotel/room ID
thay reference. Không có Gemini API key trong code/UI/request.

Local request sequence bỏ response của request cũ; server `ingressGeneration`
chỉ được đọc, revision thấp hơn không được publish. `REQUEST_SUPERSEDED` được
bỏ qua. Selection/confirmation phải thuộc projection hiện hành; cards lịch sử
không còn thao tác được sau turn mới hoặc GET recovery. GET snapshot chỉ đồng bộ
criteria/selection/pending/revision, không giả vờ khôi phục transcript hoặc
references đã hết hạn.

Sau stale revision, busy, HTTP 504, transport timeout/network và rejected action,
frontend GET snapshot, giữ draft/error để người dùng quyết định gửi tiếp. Nếu GET
thất bại hoặc thấp revision, chặn thao tác cho tới explicit GET reload thành công.
Không tự replay message/selection/confirmation. 401/403 xóa transcript/actions và
khóa phiên widget; 404 xóa transcript/actions và cho tạo conversation mới.
429/503 có feedback và retry có chủ đích; backend OFF được hiển thị là unavailable.
Unmount/account switch loại bỏ listener và invalidate requests đang chờ; kết quả
cũ không đi vào widget của account mới. Không lưu chat vào localStorage.

Chỉ render fields có trong public grounded projection. Giá cơ sở tham khảo khác
giá cơ sở theo ngày lưu trú; không tự tính tổng stay, thuế, occupancy hoặc capacity.
Availability `NOT_CHECKED` khác snapshot có count/available và khác hold. Review
count/rating nullable không trở thành zero. Comparison lấy cards/message/disclosure
của server, không tự tính khách sạn rẻ nhất. `outcome=EMPTY` có nhãn trống riêng;
UNAVAILABLE/PARTIAL/errors không bị biến thành empty results.

## 4. Executed scenarios

### Mock API — actual Edge/Next UI, deterministic, không có native backend

| ID | Nội dung | Kết quả |
| --- | --- | --- |
| M01 | CUSTOMER create, welcome, suggestion, Escape/minimize/reopen giữ history | PASS |
| M02 | Browse/reference price, dated/filter response, EMPTY và dependency failure khác nhau | PASS |
| M03 | Chọn hotel/room bằng opaque reference, exact request keys | PASS |
| M04 | Pending occupancy tuple và clarification, exact confirmation DTO | PASS |
| M05 | Available → đổi ngày → sold out, no-hold disclosure | PASS |
| M06 | Comparison và review count/rating từ structured response | PASS |
| M07 | Đọc 31 giây rồi click reference; 409, GET, chọn lại, không replay | PASS |
| M08 | Conversation 404, clear transcript/actions, explicit new conversation | PASS |
| M09 | Out-of-order response với local sequence/server ingress; old response không publish | PASS |
| M10 | STALE_REVISION / SESSION_BUSY / 504: GET recovery, POST count không tăng thêm | PASS |
| M11 | 401/403/429/503 feedback, không lộ raw provider prose, OWNER không có widget | PASS |
| M12 | Account switching/logout clear widget; desktop/mobile screenshots và widget viewport bounds | PASS |

REQUEST_SUPERSEDED, lower revision, failed GET recovery, unmount/in-flight discard,
payload validation và body timeout có thêm Node tests trực tiếp. M09 mô phỏng
out-of-order HTTP; không claim fault injection native cho toàn bộ races ở batch này.

### Actual execution — Gateway/Agent/Auth/User/Hotel/Redis/PostgreSQL thật

Hai Edge browser journeys chạy trên Next Webpack dev :3000, đăng nhập bằng UI với
retained synthetic credentials; actual Gateway :8080 chuyển Bearer tới Agent HTTP
:8092. Agent dùng Spring production application/security/orchestrator/store,
**scripted FAKE planner** từ 10B.6A, actual Hotel domain/database; không Gemini.

1. Login → create → undated browse 2 public hotels → dated search với full tuple →
   select H1 → actual A09 review summary (2 reviews) render → actual A03 room list →
   select Deluxe Double → A05 available=true → đổi 05–07/12, fresh room/availability
   facts cho available=false → desktop/mobile screenshots → request fresh room list
   → **chờ 31 giây thực** → selection 409 và hướng dẫn yêu cầu danh sách mới/chọn lại.
2. Login → dated search có availability → so sánh hai khách sạn đầu tiên → price
   1000000 VND/phòng/đêm + 3 sao còn đúng 1 card → “Thêm một người lớn” → pending
   (3,0,1) → click confirmation exact tuple → `occupancyConfirmed=true` → Huế empty.

Final **2/2 PASS**, cả HTTP DTO validation và rendered message/no-error UI được
assert. Actual reference TTL không được kéo dài hoặc reset bằng frontend. Quan sát
31 giây cho thấy thao tác đọc rồi chọn có thể hết hạn; UI hướng dẫn chọn lại, GET
không tự hồi sinh reference. TTL là hạn từ evidence server, không phải 30 giây mới
kể từ click. Không có countdown giả hoặc client claim reference vẫn hợp lệ.

### Observations FAIL trong quá trình phát triển (không tính là PASS ban đầu)

- Fixture token không phải JWT và fixture `[]` cho unrelated booking loyalty làm
  route `/booking` báo lỗi; sửa test fixture và chạy widget ở homepage. Không sửa
  booking/Place code. Next route announcer làm selector alert không duy nhất; tests
  được scope vào dialog. Global homepage overflow không được coi là widget overflow;
  M12 kiểm tra bounding box và scrollWidth của widget, không claim toàn trang responsive.
- Actual test ban đầu chỉ assert body HTTP đã bỏ sót UI decoder failure. Kiểm tra
  screenshot phát hiện lỗi: `PublicAgentView.Card` có `NON_NULL`, reference null bị
  **omit**, không phải luôn có key null. Sửa frontend decoder theo source annotation,
  thêm regression và bắt buộc actual tests assert cả DTO, rendered message và no-alert.
- Input gộp “Kiểm tra phòng trống từ ... [full occupancy]” nhận NLU clarification
  thay A05. Giữ limitation, không sửa NLU/oracle; flow cuối dùng dated search và câu
  đã hỗ trợ trong 10B.6A “Kiểm tra phòng đã chọn cho lịch của tôi”.
- Một build attempt thất bại vì log redirect nằm trong `.next` và Next xóa thư mục
  output (EBUSY). Chuyển log sang ignored private evidence ngoài `.next`; không bypass
  type/build validation. Build tiêu chuẩn sau đó PASS.

## 5. Build/tests — fresh execution

| Check | Kết quả |
| --- | --- |
| `npm run test:regression` | **258 PASS**, 0 fail/skip; bao gồm 18 agent Node tests |
| `npx tsc --noEmit --incremental false` | PASS |
| `npm run lint` | PASS exit 0; **0 errors, 149 warnings** ở existing code |
| Scoped ESLint trên files agent/config/tests mới | PASS, không warnings |
| `npm run build` | PASS tiêu chuẩn Next 16.1.1 Turbopack + TypeScript, không bypass |
| `npm run test:agent:browser` | **12/12 PASS**; mock API, Next dev/Edge |
| `CHECKINN_AGENT_ACTUAL_BROWSER=true` + `npx playwright test --config=playwright.agent-actual.config.ts` | **2/2 PASS**; actual runtime với scripted FAKE |
| `npm run test:browser` | **105/105 PASS**, production standalone artifact, synthetic/intercepted APIs |
| `npx playwright test --config=playwright.community.config.ts` | **15/15 PASS**, dedicated Next dev, intercepted APIs |
| Opt-in `FrontendBrowserRuntimeTest` | Compiled/served actual Agent; stopped marker → Maven BUILD SUCCESS, 1 invocation, 0 F/E/S; infra bridge, không cộng thành business scenario |

Portable check summary: [verification-summary.json](frontend-chatbot-integration-v1/verification-summary.json).
Logs runtime/commands ở ignored `.local/evidence/batch-10b7/`. Build warning về
deprecated middleware convention vẫn giữ; không đổi unrelated code để làm sạch
báo cáo. Các tests intercepted không được coi là database/provider acceptance.

## 6. Runtime, cleanup và retained blockers

Reuse retained test-owned PostgreSQL **127.0.0.1:55496**, user/hotel/booking DBs với
canonical V1, profile canonical/Hibernate validate/init+Flyway OFF; không migration
hoặc seed mới. Redis container **b10b6a-redis :6390** requirepass/AOF. Eureka :8761,
user :8082, auth :8081, hotel :8083, Gateway :8080; Agent test :8092. Không start
Booking, Config Server, Place, media, revenue, regulations, notification hoặc RabbitMQ.
Không đọc hosted/business data hoặc thay managed infrastructure.

Sau actual browser: SELECT-only trên booking fixture trả
`bookings=0, payments=0, refund_requests=0, booking_event_outbox=0`.
Agent test bridge, Gateway/hotel/auth/user/Eureka, Redis và PostgreSQL test đã
**STOPPED**; loopback listener check xác nhận các ports trên đều đóng. Không xóa
volumes, cluster data, credential files, sealed journal hoặc storage.

Retained từ [10B.6B](BATCH10B6B_CONTROLLED_GEMINI_RUNTIME_INTEGRATION_REPORT.md):

- Core supported live coverage 12/12 và 42/60 Gemini attempts là **retained evidence**,
  không phải live execution của 10B.7. Không sử dụng 18 attempts còn lại.
- D4 UNRESOLVED; D07/D08 và production/full-system acceptance chưa đóng. Historical
  E30/L03 FAIL giữ nguyên; không nâng toàn bộ tracks thành PASS.
- A06/A07/A08/A10 standalone Vietnamese chat routes không được quảng cáo là supported.
- **Physical fixture cleanup chưa hoàn tất.** 10B.6B ghi automatic approval review
  chặn xóa fixture directory/Redis storage với lý do “blocked by policy”. Batch này
  không thử cách khác để xóa hoặc bypass restriction; stopped fixture và private
  credentials/storage vẫn còn. Runtime stopped không đồng nghĩa physical deletion.
- Default production FAKE adapter là placeholder, không tự đề xuất READ tools.
  Local business demo cần scripted FAKE test bridge ở trên; không bật Gemini để
  biến FAKE placeholder thành successful grounding.
  Scripted planner giữ target fixture H1/R11 như 10B.6A; đây không phải một model
  tổng quát mới. UI không hardcode các IDs/kết quả fixture đó.

NOT_RUN trong batch này: live Gemini/browser model smoke, hosted/production, booking,
payment, cancellation/refund, persistent chat history, streaming/voice/WebSocket,
broader native fault/security/full-system acceptance và mọi batch 10B.8 work.

## 7. Chạy local

Từ workspace đã có retained **synthetic test-owned** 10B.6A fixtures và compatible
runtime jars; xác minh loopback ports trống trước khi start. Nếu thiếu fixtures,
dừng để theo provisioning/runbook 10B.6A, không dùng hosted DB hoặc bulk SQL thay thế.
Không chạy Main/Supabase mode cho smoke này.

Terminal backend (`checkinn`):

```powershell
python Docs/ai-agent/local-backend-runtime-integration-v1/local_cluster.py start
docker start b10b6a-redis
python Docs/ai-agent/local-backend-runtime-integration-v1/runtime.py start eureka user auth hotel gateway
# Terminal backend thứ hai; tự dừng sau 20 phút hoặc stop marker:
python Docs/ai-agent/frontend-chatbot-integration-v1/browser_runtime.py
```

Frontend (`checkinn-frontend`), terminal thứ ba:

```powershell
$env:CHECKINN_AGENT_ACTUAL_BROWSER='true'
npx playwright test --config=playwright.agent-actual.config.ts
```

Runner mở frontend loopback :3000 cho Gateway CORS và dùng private retained fixture
credentials chỉ trong process; không cần copy key/JWT vào source. Để thao tác thủ
công thay test, chạy `npm run dev -- --webpack --hostname 127.0.0.1 --port 3000`,
đăng nhập synthetic CUSTOMER rồi mở “Trợ lý CheckInn”. Frontend dùng existing
`NEXT_PUBLIC_API_BASE_URL` (default localhost:8080); không có frontend Gemini config.

Dừng từ backend:

```powershell
New-Item -ItemType File -Force .local/evidence/batch-10b7/browser.stop
python Docs/ai-agent/local-backend-runtime-integration-v1/runtime.py stop gateway hotel auth user eureka
docker stop b10b6a-redis
python Docs/ai-agent/local-backend-runtime-integration-v1/local_cluster.py stop
```

Không chạy `destroy`, xóa volume/storage hoặc reuse sealed Gemini campaign.
Offline UI chỉ cần `npm run test:agent:browser`; native runtime không cần cho bộ mock.

## 8. Bước tiếp theo

Đề xuất **BATCH 10B.8 — FULL SYSTEM ACCEPTANCE**, không
bắt đầu batch đó trong scope hiện tại. Nếu cần live Gemini browser smoke, phải có
authorization và ngân sách mới riêng; 10B.6B không được resume.
