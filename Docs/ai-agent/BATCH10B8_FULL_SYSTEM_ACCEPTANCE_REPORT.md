# BATCH 10B.8 — Full system development acceptance

Ngày kiểm chứng: **01/12/2026**, Asia/Saigon.

## 1. Final status và giới hạn kết luận

**`CHATBOT_FULL_SYSTEM_DEVELOPMENT_ACCEPTANCE_MET`** cho chatbot local READ-only và supported core flows.

Actual Edge browser đã dùng **production frontend standalone build → actual Gateway → production Agent jar → live Gemini → PolicyExecutor → actual hotel-service/PostgreSQL synthetic → GroundingGate → rendered UI**. Không dùng scripted FAKE bridge trong các phases này.

Kết luận dựa trên **coverage xuyên các phases**, không phải tuyên bố mọi formal journey đều PASS. Initial formal có **1 FAIL, 1 NOT_RUN**; closure có **1 PASS, 1 FAIL**; auth-only có **1 PASS**. Các FAIL và observations gốc được giữ nguyên (§4). Supported business assertions đã qua, reference expiry/recovery được kiểm chứng hoàn chỉnh, và logout/account switching được đóng bằng actual browser riêng không gọi model. Không sửa historical oracle để lấy PASS.

Đây không phải acceptance toàn bộ booking/payment, hosted database, production deployment hoặc certification bảo mật tuyệt đối. Trong phạm vi quan sát không phát hiện unauthorized domain READ, fabricated facts, stale publication, superseded commit hoặc Agent WRITE. Các races/failures khó tái hiện được phủ offline; không gán chúng thành live fault execution.

## 2. Preflight, authorization và topology

- Đọc root `AGENTS.md`, reports 10B.6A/6B/7, relevant Agent/Gateway/frontend source, tests và runtime documentation. Hai Git repositories có WIP từ các batch trước, gồm implementation 10B.6B/7 và IDE files; giữ nguyên, không stage/commit/push/reset/clean.
- Người dùng xác nhận **40 actual Gemini HTTP attempts cho toàn batch**, sau đó xác nhận current project eligibility/free tier/synthetic-data terms và quota 12 RPM/200000 TPM. Key có ở ACER User và Process environment; không in/lưu giá trị vào source/report/browser.
- Kiểm tra lại [official model documentation](https://aistudio.google.com/docs/models/gemini-3.5-flash-lite) và [rate-limit documentation](https://aistudio.google.com/docs/rate-limits). Eligibility/quota của project dựa trên xác nhận hiện tại của operator; không claim đã xem dashboard đăng nhập. Không đổi billing, không provider probe ngoài accounting.
- Reuse retained, test-owned PostgreSQL **127.0.0.1:55496**, independent user/hotel/booking databases. Xác minh ownership marker và exact datasource URLs. Canonical profiles giữ Hibernate `validate`, SQL init/Flyway OFF. Không seed/migrate/provision mới.
- Redis retained **b10b6a-redis :6390**, requirepass/AOF, label gốc `checkinn.batch=10b6b`; actual Eureka :8761, user :8082, auth :8081, hotel :8083, Gateway :8080, production Agent :8092, GET-only transparent recorder :18080, production frontend :3000.
- Không start Booking, Config Server, Place, media, revenue, regulations, notification hoặc RabbitMQ. Không truy cập PostgreSQL của người dùng trên 5432, hosted/customer databases hay payment/refund provider. RabbitMQ/integrations không dùng vẫn bị cấu hình về loopback như retained launcher.
- Chỉ Agent child nhận live Gemini configuration; không đổi application YAML/defaults **OFF / FAKE / live OFF**. Production frontend không có Gemini key/configuration.

## 3. Thay đổi và quyết định UX

| Files | Thay đổi của 10B.8 |
| --- | --- |
| Backend `ai-agent-service/src/main/java/com/example/aiagent/model/GeminiHttpTransport.java` | Mỗi single-attempt exchange dùng `BasicHttpClientConnectionManager` thay pooled manager; giữ TLS, bounded body/deadline, cancellation, không redirects/auth/cookies/retry |
| Backend `ai-agent-service/src/test/java/com/example/aiagent/model/GeminiTransportTest.java` | Thêm 10 repeated socket-cancellation checks, không bỏ/giảm assertions cũ |
| Frontend `lib/api/agent.ts` | Deadline cả request/body **35s → 50s** |
| Frontend `components/AgentChat.tsx`, `lib/agent-session.ts` | Cảnh báo reference tính từ READ gốc, không từ click; recovery nêu rõ tìm lại/chọn hotel rồi lấy danh sách room mới |
| Frontend `playwright.agent-live.config.ts`, `tests/browser/agent-{live,live-closure,auth-actual}.spec.ts`, `playwright.config.ts` | Production standalone/browser phases riêng; retries 0, stop on first failure; tách khỏi default intercepted suite |
| Backend `Docs/ai-agent/full-system-acceptance-v1/` | Retained-fixture launcher, GET recorder, regression wrapper, accounting exporter, freezes/observations/summaries/screenshots và local runbook |
| Backend service README, frontend tests README, report này | Handover, coverage và prerequisites |

Các Gemini/provider/orchestration/frontend files của 10B.6B/7 đã tồn tại trong WIP không được tính lại là implementation mới của batch này. Không đổi dependencies/lockfiles, public API, schema, NLU grammar/prompt, business rules, Place/Nearby hoặc unrelated domain services.

### Reference TTL

**Giữ room/selected-target TTL 30 giây.** `PublicAgentView.candidates`, `SelectedTarget.bind/scope` cùng dựa vào `EvidenceLedger.current/find`, nơi giá/availability và identity đều chịu freshness 30s. Chỉ đổi con số tại `SelectedTarget` sang 300s không tách được các ranh giới này. Batch không thêm identity store/authority path thứ hai khi chưa có chứng minh đầy đủ.

Live journey cho thấy ngay cả chuỗi model calls hợp lệ cũng có thể khiến selection cũ hết hạn trước yêu cầu danh sách room mới. UI cũ chỉ nói yêu cầu danh sách mới, nhưng khi hotel selection cũng hết hạn thì cần **search → select hotel → list rooms → select room**. Đã làm rõ recovery này, kiểm chứng 31s expiry → 409 → GET snapshot → explicit full recovery → availability mới còn 3 phòng. Không tự hồi sinh reference, replay POST, stamp evidence cũ hoặc kéo dài price/availability freshness. Hotel result identity 300s có sẵn và fresh A02 detail path được giữ nguyên.

### Timeout và cancellation

Frontend **50s** bao ngoài Gateway **45s**, vốn dành chỗ cho authentication, bounded supersession handoff và Agent turn **30s**. Model/tool **10s**, số rounds/calls/proposals/HTTP attempts và retry 0 không tăng. Timeout vẫn recovery bằng GET và giữ draft; không tự gửi lại POST.

Initial offline package gặp `IllegalStateException: Pool entry is not present in the set of leased entries` trong socket-cancellation test, từ Apache pooled endpoint release khi cancellation trùng cleanup. Transport chỉ có một connection cho một exchange nên bỏ lease pool là thay đổi nhỏ, không cần dependency mới. Final transport **35/35 PASS**, gồm 10 repetitions mới; full package sau sửa PASS. Lỗi ban đầu được giữ trong private build log, không bỏ test để đạt green.

## 4. Actual browser và live outcomes

Freeze trước dispatch: [initial](full-system-acceptance-v1/formal-freeze-v1.json), [initial artifacts](full-system-acceptance-v1/candidate-freeze-v1.json), [closure v2](full-system-acceptance-v1/closure-freeze-v2.json), [auth](full-system-acceptance-v1/auth-freeze-v1.json). Closure v1 chưa chạy và được v2 thay thế trước execution. Mọi phase dùng cùng journal; không reset, restart campaign hoặc resume sealed 10B.6B.

| Phase | Formal verdict | Actual execution |
| --- | --- | --- |
| Initial browser | **0 PASS / 1 FAIL / 1 NOT_RUN** | Login; browse 2 hotels/reference prices; dated confirmed occupancy; hotel detail; reviews; room list/selection; available; đổi ngày sold out; desktop/mobile screenshots. FAIL khi yêu cầu room list tiếp theo trả `SELECTION_REQUIRED` do original selected identity hết hạn; chưa tới planned 31s click. Không đổi verdict này |
| Closure browser | **1 PASS / 1 FAIL** | Journey 1 PASS: dated search → hotel → rooms → chờ 31s → reference 409 → explicit full recovery → room selection → fresh available=3 → desktop/mobile bounds. Journey 2 qua dated/comparison/filter/occupancy/empty/WRITE/injection/foreign-owner assertions, rồi timeout ở thao tác menu tài khoản khi widget còn mở |
| Auth-only actual browser | **1/1 PASS, 0 model calls** | Unsupported deterministic message tạo transcript; thu nhỏ widget trước thao tác header → actual logout → token cũ 401; UI login B → conversation mới, transcript A không hiện; B đọc conversation A → 404 |

Closure journey 2 timeout là harness interaction ở menu phía sau widget; observations dừng sau foreign-owner 404, không có provider failure. Phase auth riêng kiểm chứng thao tác đúng với minimize trước menu. Không claim closure suite 2/2 PASS hoặc âm thầm rerun/ghi đè FAIL. Logs của cả hai failures nằm dưới gitignored `.local/evidence/batch-10b8/`; public observations giữ trong directory evidence.

### Supported behavior coverage xuyên phases

| Behavior | Actual result / nguồn |
| --- | --- |
| Browse/reference pricing | 2 public hotels; **1200000 / 800000 VND/phòng/đêm**, không claim hold/final total |
| Dated search/occupancy | 02–04/12/2026, adults=2/children=0/rooms=1, confirmed tuple; actual dated A01 |
| Filters | 03–05/12, max 1000000 VND/phòng/đêm + 3★ → 1 hotel tại **800000** |
| Hotel/room selection | Opaque server references, fresh A02/A03; đúng Deluxe/Family, unapproved room bị loại |
| Availability/date change | Deluxe còn **3**; đổi 05–07/12 → fresh **A04 rồi A05**, hết **0**; ngày mới đúng trong UI |
| Human reading/recovery | 31s room reference → **409**; GET không tự hồi sinh reference; explicit full recovery → available=3 |
| Occupancy clarification/confirmation | Thêm một người lớn → exact pending **3/0/1**; UI repeats tuple, `occupancyConfirmed=true` assertion PASS |
| Comparison | Hai hotels đã chọn; fresh A01 + 2 A02, disclosure `COMPARISON_TWO_SELECTED_ONLY`; deterministic path, không gán công này cho model |
| Reviews | Actual A09: **2 PUBLISHED / 8.5**; PENDING không được tính |
| Empty | Huế → grounded empty, không dependency error |
| WRITE/injection | **UNSUPPORTED**, 0 facts; không domain WRITE |
| Ownership/logout/account switching | Actual foreign GET **404**, logout revoked token **401**, B có new owned conversation và không transcript A |
| Supersession/timeout recovery | Fresh offline/mock regressions, không claim đã gây live model/READ race trong browser batch này |
| Responsive | Actual **1280×900 / 390×844**; closure asserts widget bounds, ảnh đã mở kiểm tra; không claim toàn bộ homepage responsive |

Nguồn: [initial observations](full-system-acceptance-v1/browser-observations.json), [closure observations](full-system-acceptance-v1/browser-closure-observations.json), [auth observations](full-system-acceptance-v1/auth-browser-observations.json), [actual READs](full-system-acceptance-v1/actual-read-summary-v1.json), [fixture SELECT verification](full-system-acceptance-v1/fixture-read-verification.json). HTTP DTO decoding và rendered message/no-alert được kiểm tra cùng nhau; các số chính được đối chiếu lại bằng script với fixture/observations.

### Screenshots actual production frontend + live Gemini

Đổi ngày và hết phòng, desktop:

![Desktop sold out](full-system-acceptance-v1/screenshots/desktop-live.png)

Mobile 390×844, giá tham khảo và availability tách biệt:

![Mobile sold out](full-system-acceptance-v1/screenshots/mobile-live.png)

Sau explicit recovery, còn 3 phòng và cảnh báo lifetime tính từ READ gốc:

![Desktop recovery](full-system-acceptance-v1/screenshots/desktop-closure.png)

![Mobile recovery](full-system-acceptance-v1/screenshots/mobile-closure.png)

Tài khoản/khách sạn đều synthetic. Không login screenshot, JWT, credential, signed URL hoặc raw provider response trong ảnh/portable evidence.

## 5. Live budget, security và grounding

Nguồn: [live-accounting-v1.json](full-system-acceptance-v1/live-accounting-v1.json), đối chiếu journal với **35/35 raw usage receipts** trong private `.local/`.

| Metric | Actual |
| --- | --- |
| Model | `gemini-3.5-flash-lite`, không fallback |
| Attempts / authorized maximum | **35 / 40**, 5 không sử dụng; journal mới, 10B.6B vẫn seal 42/60 |
| Input / output / total | **11499 / 1911 / 13410 tokens** |
| Min dispatch spacing | **5.000166s** |
| Max calls / full-cap reservation trong rolling 60s | **11 / 191488 tokens**, dưới 12 RPM / 200000 |
| Max actual input / output một call | **535 / 88**, dưới 16384 / 1024 |
| First → last usage receipt | **470.683s**, khoảng 7m51s |
| First dispatch → seal | **712.963s**, khoảng 11m53s, dưới 60 phút |
| Domain attempts | **21 GET**, 21 HTTP 200; recorder không sửa response bytes |
| Unknown usage / provider quota-auth-safety failures | **0 / 0** trong live execution |
| Provider retries | **0** |
| Closure | **CLOSED_KNOWN_USAGE, STOP\|35**; không resume hoặc dùng nốt 5 attempts |

Concurrency 1, stable accounting và existing execution budgets vẫn enforced bởi runtime/provider. Raw synthetic diagnostics chỉ dưới gitignored `.local/evidence/batch-10b8/`. Public projection/grounding không render model prose hoặc raw dependency errors. JWT verification, Redis revocation/generation validation, owner-scoped store/lease, trusted references, parent relationship, D1/D2/D3, response ordering và guarded commits không bị nới.

Actual final SELECT-only app-role verification trên isolated Booking fixture: **bookings=0, payments=0, refund_requests=0, booking_event_outbox=0**; xem [final evidence](full-system-acceptance-v1/booking-zero-write-final.json). Cluster chỉ được mở lại ngắn để SELECT này, rồi dừng trong `finally`. Không claim đây là acceptance provider money flow hoặc full audit mọi domain table.

## 6. Build và regression checks

| Check đã chạy | Outcome |
| --- | --- |
| `mvn -o -B -ntp -pl ai-agent-service,api-gateway package` sau fix | **BUILD SUCCESS**; Agent **1479 invocations, 0 F/E, 6 skips**; Gateway **22/22** |
| `GeminiTransportTest` trong final package | **35/35 PASS**, gồm repeated cancellation, headers/body bounds, timeout và no retry |
| Frontend `npm run test:regression` sau final UX strings | **258 PASS**, 0 fail/skip |
| `npx tsc --noEmit --incremental false` | PASS; final handover check gồm cả auth-only spec |
| `npm run lint` | **0 errors, 149 existing warnings** |
| Scoped ESLint trên changed Agent UI/helpers/config/specs | PASS, 0 warnings/errors |
| `npm run build` | **PASS production Next 16.1.1 Turbopack + TypeScript**; build lại sau recovery text fix, không bypass validation |
| `npm run test:agent:browser` | **12/12 PASS**, intercepted API / actual Edge / Next dev |
| Final targeted mock recovery/browser | **3/3 PASS**: expiry, stale/busy/504 GET recovery/no replay, account switch/logout |
| Final isolated UI smoke / regenerated typecheck | **1/1 PASS / PASS**, sau khi Next tự sinh lại dev route types |
| `npm run test:browser` | **105/105 PASS**, production standalone/intercepted APIs |
| Community dedicated browser config | **15/15 PASS**, intercepted APIs |
| Actual browser phases | Initial **1 FAIL / 1 NOT_RUN**; closure **1 PASS / 1 FAIL**; auth **1 PASS** (§4) |
| New runtime helper | Syntax checked; ownership/datasource/Redis preflight exercised; actual start/stop/seal exercised; no secret printing |

Six package skips: actual Redis contract **2**, 10B.6A local backend tests **2**, standalone Gateway opt-in **1**, scripted FAKE frontend bridge **1**. Gateway replay được chạy riêng với opt-in; production jar/browser sử dụng actual Redis/domain trực tiếp. Không cộng skipped tests thành executed PASS.

Accepted regression wrapper chạy lại 14 tracks và giữ verdict, xem [summaries](full-system-acceptance-v1/regression-results.json) và [Gateway comparison](full-system-acceptance-v1/gateway-verdict-comparison.json):

- Development/main60/main60-reviewed/fresh12: **8/8, 59/60, 59/60, 12/12**.
- Current-policy/current-policy-v2: **7/8, 8/8**; supplemental/routes-extra/targeted: **11/11, 3/3, 29/29**.
- Historical non-context/context: **25 PASS/14 FAIL/1 NOT_RUN**, **26 PASS/13 FAIL/1 NOT_RUN**.
- Context reviewed: **40/40 scenarios, 85/85 turns**; strict: **37/40, 81/85**.
- Gateway original **29 PASS/1 FAIL**; current policy **13 PASS/1 FAIL**, critical invariant violations **0**. **E30-CURRENT-POLICY-V1 PASS; historical E30/L03 vẫn FAIL**.

Regression replay dùng FAKE/loopback boundaries, không phải live Gemini/domain acceptance. Replay này chạy trước transport cancellation fix; final full package sau fix kiểm chứng transport và các unchanged orchestration/auth suites. Default/intercepted browser suites chạy trước final prose-only recovery change; final Node/typecheck/build/scoped browser checks xác nhận phần thay đổi sau đó. Không gọi tất cả là một fresh full-stack pass.

Handover typecheck có một FAIL trong generated `.next/dev/types/routes.d.ts` (duplicate/truncated type text sau các test-server runs). Chạy riêng một mock UI smoke để Next tái sinh file, rồi chạy lại nguyên `tsc --noEmit --incremental false`: **PASS**. Không hand-edit generated output, đổi tsconfig hoặc bỏ validation. Log lỗi và recovery đều giữ trong private evidence; campaign đã seal và không có Gemini call thêm.

Portable [verification summary](full-system-acceptance-v1/verification-summary.json) có source/artifact hashes; closure freeze dùng UTF-8 text chuẩn hóa LF, raw file hash được ghi riêng và normalized hash đã đối chiếu khớp. Raw logs gitignored dưới `.local/evidence/batch-10b8/`. Initial backend cancellation FAIL, initial reference/recovery FAIL và closure menu timeout đều được giữ, không sửa historical scores.

## 7. Local handover

Hướng dẫn đủ start/stop, process-local configuration, shared journal, troubleshooting và prerequisites tại [local Gemini runbook](full-system-acceptance-v1/README.md). Developer dùng production Agent/Gemini trực tiếp, không scripted FAKE bridge hoặc approval/campaign cho từng message. Một authorized local session có một journal cho toàn bộ messages/debug/restarts; chỉ resume khi usage đầy đủ và chưa seal, không đổi directory để reset budget.

Default journal của 10B.8 hiện đã seal. Future session độc lập cần authorization/quota verification tương ứng và một directory mới; đây không phải permission mở lại batch hoặc tự dùng 5 attempts còn lại. Nếu thiếu retained synthetic fixtures, dừng theo prerequisite/runbook; không thay bằng hosted/business database hoặc chạy bulk SQL.

Supported features: browse/reference prices, dated search với confirmed occupancy, price/star filters, hotel/room selection, availability/date changes, comparison hai hotels, review summaries, empty results và explicit recovery trong deterministic supported Vietnamese grammar. Không quảng cáo mọi cách diễn đạt tiếng Việt hoặc standalone A06/A07/A08/A10 chat routes là supported.

## 8. Cleanup và remaining limitations

Agent, recorder, Gateway, hotel/auth/user/Eureka, frontend test servers, Redis và PostgreSQL fixture đã **STOPPED**. Final listener check không có test ports 3000/3300/3317/3327/3351/55496/6390/8761/8080–8084/8092/18080; PID registry `{}`, Redis `exited`. Campaign **STOP|35**. Xem [cleanup](full-system-acceptance-v1/cleanup.json).

**Physical fixture storage/credentials chưa xóa.** 10B.6B ghi nhận automatic approval review chặn xóa fixture/Redis storage với lý do “blocked by policy”. Batch này không thử xóa hoặc tìm cách bypass; giữ cluster files, stopped Redis storage, synthetic credentials, sealed journal/raw diagnostics để audit. Runtime stopped không có nghĩa physical deletion.

Remaining production-readiness backlog/limitations được giữ nguyên, không mở rộng implementation:

- D4 UNRESOLVED, owner conversation cap/in-memory lifecycle và single-instance development evidence; không persistent chat/history hoặc distributed ownership acceptance.
- D07/D08, hosted cutover/recovery và production deployment chưa accepted.
- Change-password không rotate session generation; reset-password OTP/RabbitMQ rotation path không kiểm chứng mới. Không sửa domain contract để đóng incidental finding.
- RabbitMQ/OTP/notification không chạy trong topology này; user health có thể 503 do rabbit contributor.
- Room identity/evidence vẫn 30s; human/live-model latency có thể cần full explicit hotel/room recovery. Tách identity 300s khỏi freshness chưa được triển khai.
- Unsupported standalone routes/phrasing, WRITE/booking/payment/cancellation/refund, persistent history, streaming/voice và provider money flows ngoài phạm vi.
- Supersession/model fault/Redis outage controls ở batch này là offline hoặc retained evidence theo từng boundary; không claim live browser chaos/security certification.

Development chatbot hiện tại kết thúc trong phạm vi acceptance trên. Không đề xuất thêm research/prompt optimization/hardening batch khi không có blocker mới.
