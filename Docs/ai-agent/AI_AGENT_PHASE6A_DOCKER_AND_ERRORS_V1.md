# Giai đoạn 6 — PR A: ai-agent-service trong Docker và thông báo lỗi phân biệt (V1, 10/12/2026)

Kế hoạch gốc: `AI_AGENT_DETERMINISTIC_READ_AND_HYBRID_NLU_PLAN_V1.md`, mục "Giai đoạn 6". PR A gồm hai việc: đưa agent
vào cả hai chế độ Docker, và thêm `retryable` để người dùng phân biệt được các trường hợp lỗi. PR B (tách module
`ai-agent-eval`, viết lại README, `HISTORY.md`) không làm ở đây.

| Repo | Nhánh | Tách từ | Trạng thái |
| --- | --- | --- | --- |
| `checkinn` | `feat/ai-agent-docker-runtime` | `origin/master` (`637527b`, đã có #50, #52) | đã push, có PR |
| `checkinn-frontend` | `feat/agent-retryable-errors` | `origin/main` (`fb37730`) | đã push, có PR |

Cả hai làm trong worktree riêng (`checkinn-worktrees/phase6a-backend`, `checkinn-worktrees/phase6a-frontend`), checkout
với `core.autocrlf=false`. Bản commit đầu của `Dockerfile` bị CRLF ở cả 22 dòng (repo lưu LF), đã sửa sau review
(mục 7); sau khi sửa, mọi file đổi trong hai nhánh có số dòng CRLF bằng blob gốc. Checkout chính `checkinn/` (thay đổi local của người dùng) chỉ
được đọc diff, không sửa, không reset, không stash.

## 1. Đánh giá bản nháp Docker của người dùng

Bản nháp được áp vào worktree bằng `git apply` (khớp với offset dòng của `origin/master`), rồi sửa thêm như sau.

| Điểm trong bản nháp | Quyết định | Lý do |
| --- | --- | --- |
| Service `ai-agent-service` trong profile `app`, không `ports` | **Giữ** | Đúng yêu cầu: chỉ đi qua Gateway. Đã kiểm tra trên stack chạy thật: `docker port` rỗng. |
| Gateway `AGENT_SERVICE_URI: http://ai-agent-service:8092` | **Giữ** | Route `/api/agent/conversations`, hai filter `RemoveRequestHeader`, timeout 45 s và loại trừ khỏi discovery-locator nằm trong `application.yml` của gateway, không đổi. |
| `Dockerfile`: tạo `/app/.local` thuộc user `app` | **Giữ** | Volume có tên mount vào thư mục đã có trong image sẽ mang owner `app`; đã kiểm tra trong container: `app 755`, ghi được. |
| Volume `ai-agent-rpd` ở `/app/.local`, `AGENT_GEMINI_RPD_DIR=/app/.local/gemini-rpd` | **Giữ** | Bộ đếm RPD sống qua restart/rebuild. `Down` không có `-v` nên volume được giữ. |
| `AGENT_NLU: ${AGENT_NLU:-HYBRID}` | **Giữ** | Quyết định của người dùng ngày 09/12/2026, chỉ trong Docker. `application.yml` vẫn `DETERMINISTIC`. |
| Key và 5 xác nhận từ shell, xác nhận mặc định `NOT_VERIFIED` | **Giữ, thêm chặn** | Compose cũng đọc `--env-file` khi nội suy biến, nên một dòng `GEMINI_API_KEY=` trong `.env.test` sẽ bị dùng. Thêm kiểm tra trong `stack.ps1` (Test) và trong runner (Supabase): từ chối nếu file env định nghĩa một trong 6 tên đó. Chỉ so tên (`Select-String -Quiet`), không in giá trị. |
| `AGENT_GEMINI_RPD_LIMIT` mặc định 500 | **Giữ** | Theo bản nháp và `run-hybrid-dev.ps1`. |
| `depends_on: redis` (healthy) | **Giữ** | Agent đọc session `auth:*` và lưu hội thoại trong Redis. |
| Thiếu `AGENT_CONVERSATION_STORE` | **Sửa: thêm `${AGENT_CONVERSATION_STORE:-REDIS}`** | Lý do làm giai đoạn 5 (restart không mất chat). Giá trị lạ làm service không khởi động, như code hiện có. Log khởi động trong Docker: `agent_conversation_store store=REDIS ... instances=single`. |
| Redis host chỉ qua `SPRING_DATA_REDIS_HOST` của anchor chung | **Sửa: thêm `REDIS_HOST`/`REDIS_PORT`** | `application.yml` của agent dùng `REDIS_HOST`. Biến `SPRING_DATA_REDIS_*` vẫn thắng nên chạy được, nhưng ghi rõ cho người đọc. |
| Healthcheck | **Giữ (kế thừa)** | `<<: *java` đã có healthcheck `/actuator/health` theo `SERVER_PORT` như các service khác. |
| `depends_on` cho gateway | **Không thêm** | Gateway chỉ chuyển tiếp theo từng request; agent gọi READ qua Gateway lúc có request (Gateway thiếu → câu trả lời `READ_UNAVAILABLE`). Không bên nào cần bên kia lúc khởi động. |
| Biến Gemini cố định khác (model, giới hạn token/request/USD) | **Giữ** | Giống `run-hybrid-dev.ps1`. |

`stack.ps1 -Environment Test -Scope App/Full` build và chạy agent mà không phải sửa logic chọn service (agent có
`build`, nên tự vào các batch Build/Up). Chỉ thêm đoạn chặn biến shell-only, các guard cũ giữ nguyên.

## 2. Thay đổi

### Backend (`checkinn`, 6 commit đầu; các commit sửa sau review và chạy thật ở mục 7, 8)

| Commit | File | Hành vi |
| --- | --- | --- |
| `feat(ai-agent): add retryable flag ...` | `orchestration/RetryClassification.java` (mới), `api/AgentApiErrors.java`, `orchestration/PublicAgentView.java` | Envelope lỗi thêm `retryable` (boolean). `Conversation` thêm `retryable` ở cuối record. Constructor 16 và 15 tham số cũ vẫn còn (`retryable=false`). Không đổi status code, `code`, `status`, `message`, `requestId`, `category`, `outcome`. |
| `test(ai-agent): ...` | `RetryClassificationTest` (mới), `AgentApiRetryableTest` (mới), `PublicAgentApiDisabledTest`, `AgentApiConversationStoreFailureTest`, `GatewayOrderedIngressE2ETest` | Xem mục 4. Allowlist khóa envelope của test E2E Gateway (opt-in) nhận thêm `retryable`: đây là thay đổi hợp đồng có chủ đích, không nới assertion. |
| `feat(docker): run ai-agent-service in the Test stack` | `Dockerfile`, `docker/docker-compose.yml`, `docker/Dockerfile.supabase-dev`, `docker/stack.ps1` | Mục 1. `Dockerfile.supabase-dev` tạo `/app/.local` (owner `app`) phòng trường hợp image `:local` cũ chưa có thư mục này. |
| `feat(docker): add ai-agent-service to the generated Supabase stack` | `tools/supabase-runner/run-docker-stack.py`, `test_runtime_config.py` | Mục 3. |
| `test(docker): add agent smoke through the Gateway` | `docker/agent-smoke.py` (mới) | Mục 5. |
| `docs(...)` | `docker/README.md`, `ai-agent-service/README.md`, báo cáo này | Danh sách service, biến, smoke, mục "Chạy trong Docker". |

Không đổi: `ai-agent-service/pom.xml`, `.idea/`, `application.yml` của agent và gateway, schema, migration, các guard
của `tools/supabase-runner`.

### Frontend (`checkinn-frontend`, 2 commit)

| File | Hành vi |
| --- | --- |
| `lib/api/agent.ts` | `parseConversation` nhận `retryable` khi có (phải là boolean, sai kiểu thì báo phản hồi không hợp lệ), thiếu thì là `false`. Lỗi HTTP trả về `AgentRequestError` (con của `ApiRequestError`) có `retryable`, chỉ `true` khi envelope có đúng `true`. Backend cũ và lỗi do Gateway sinh ra cho `false`. |
| `lib/agent-session.ts` | `agentErrorMessage` tách `AGENT_DISABLED` ("Trợ lý hiện đang tắt…") và lỗi `retryable` ("Trợ lý đang bận hoặc tạm thời gặp sự cố… bấm "Thử lại"…"). Các câu cho 401, 403, 404, 429, `SELECTION_NOT_ADMITTED`, `CONFIRMATION_NOT_ADMITTED`, cùng câu 503 khi backend cũ không gửi `retryable`, giữ nguyên. Hàm mới `agentViewNotice` cho lượt trả về: (b) `READ_UNAVAILABLE`/`PARTIAL` → "Chưa lấy được dữ liệu…; đây không phải kết quả trống", (a) lượt `retryable` khác (ví dụ `MODEL_TIMEOUT`) → "Trợ lý đang bận hoặc tạm lỗi…", (c) làm rõ → không có thông báo (giữ câu hỏi của backend). Trạng thái mới `retry` và hàm `retry()`. |
| `components/AgentChat.tsx` | Nút **"Thử lại"** khi `retry` có giá trị: gửi lại đúng câu vừa rồi, một lần, với revision hiện tại. `retry` được xóa trước khi gửi nên bấm đúp không gửi hai lần. Không tự gửi lại. Thông báo của lượt trả về dùng `agentViewNotice`. |

Agent chỉ READ, không có khóa idempotency. Luồng đặt phòng và khóa idempotency của nó không bị đụng.

## 3. Chế độ Supabase (`run-docker-stack.py`)

- Agent được thêm riêng (hằng `AGENT`), **không** đưa vào `MODULES` của `run-local-stack.py`, vì bảng đó còn dùng để
  chạy JVM trên host và cần port trong state. Chế độ host giữ nguyên: chạy agent bằng `run-hybrid-dev.ps1`, Gateway
  host có mặc định `AGENT_SERVICE_URI=http://127.0.0.1:8092`.
- Service sinh ra: không có biến DB/CA (`*_DB_*`, `sslrootcert`), gRPC, Eureka, RabbitMQ hay Supabase; không mở port;
  healthcheck `curl :8092/actuator/health`; volume `ai-agent-rpd`; các biến agent giống chế độ Test.
- Key và 5 xác nhận nằm trong file sinh ra dưới dạng tham chiếu (`${GEMINI_API_KEY:-}`,
  `${AGENT_GEMINI_...:-NOT_VERIFIED}`), không có giá trị. Giá trị cố định của agent (gồm `SECRET_KEY`) được escape
  `$`→`$$` như các service khác; chỉ các tham chiếu `${...}` thêm vào sau đó là để Compose nội suy từ shell (sửa sau
  review, mục 7). Runner chỉ so tên và từ chối nếu `docker/.env` hoặc env riêng tư của session định
  nghĩa một trong 6 biến đó (Compose tự đọc `.env` cạnh file sinh ra, nên chỗ đó cũng phải sạch).
- Gateway nhận `AGENT_SERVICE_URI=http://ai-agent-service:8092`. Dòng in đổi thành
  `<len(MODULES)+1> JVM services (including ai-agent-service) + frontend` (hiện là 11).
- `build` đóng gói agent bằng `-Dmaven.test.skip=true`, như các module không có DB. Test agent chạy riêng.
- **Chưa chạy chế độ Supabase thật**: cần trạng thái vận hành riêng tư của người dùng. Chỉ chạy test cấu hình của runner.

## 4. Bảng phân loại `retryable`

Một chỗ duy nhất: `RetryClassification`. Giá trị không có trong bảng là `false`.

**Envelope lỗi (`code`)**

| `retryable` | Mã |
| --- | --- |
| `true` (a) | `SESSION_BUSY`, `CAPACITY_EXHAUSTED`, `UNAVAILABLE`, `DEPENDENCY_UNAVAILABLE` |
| `false` | `AGENT_DISABLED` (trường hợp riêng), `STALE_REVISION`, `REQUEST_SUPERSEDED`, `SELECTION_NOT_ADMITTED`, `CONFIRMATION_NOT_ADMITTED`, `CONVERSATION_LIMIT`, `NOT_FOUND`, `UNAUTHORIZED`, `FORBIDDEN`, `INVALID_REQUEST`, `MALFORMED_JSON`, `UNKNOWN_FIELD`, `VALIDATION_ERROR`, `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE`, `METHOD_NOT_ALLOWED`, `INTERNAL_ERROR` |

**Lượt trả về (`status` = category, `outcome`, `errors`)**

- `outcome=CLARIFICATION` → luôn `false` (c).
- Category tạm thời: `READ_UNAVAILABLE` (b), `TURN_TIMEOUT`, `MODEL_TIMEOUT`, `MODEL_PROVIDER_TIMEOUT`,
  `MODEL_UNAVAILABLE` (a) → `true`, **trừ khi** mọi lỗi READ đều là lỗi vĩnh viễn (ví dụ chỉ `NOT_PUBLIC_OR_MISSING`
  hay `INVALID_RESPONSE`).
- `outcome=PARTIAL` có ít nhất một lỗi READ tạm thời → `true` (b).
- Lỗi READ tạm thời: `TOOL_TIMEOUT`, `DEPENDENCY_TIMEOUT`, `DEPENDENCY_UNAVAILABLE`, `UNAVAILABLE`. Còn lại vĩnh viễn.
- `false` cho mọi category khác: `GROUNDED`, `COMPARISON_PARTIAL`, `NEED_*`, `NLU_CLARIFICATION`, `INVALID_CRITERIA`,
  `INVALID_NLU`, `SELECTION_REQUIRED`, `UNSUPPORTED`, `INSUFFICIENT_EVIDENCE`, `GROUNDING_REJECTED`, `UNVERIFIED_CLAIM`,
  `INTERNAL_FAILURE`, các budget (`MODEL_BUDGET`, `PROPOSAL_BUDGET`, `ROUND_BUDGET`, `HTTP_BUDGET`, `POLICY_LOOP_STOP`),
  `MODEL_` của `DISABLED`, `CONFIGURATION`, `SYNTHETIC_BOUNDARY`, `BUDGET_EXCEEDED`, `CANCELLED`, `MALFORMED_RESPONSE`,
  `SAFETY_REFUSAL`, `QUOTA_EXCEEDED`, `UNKNOWN_USAGE`, `UNSUPPORTED_PROTOCOL`, và các kết quả của store (trên API công
  khai, chúng thành lỗi HTTP trước khi dựng view).
- Snapshot (create/read/select/confirm) luôn `false`.

Chống quên phân loại (test): mọi `PublicAgentApplication.Reason`, mọi `ProviderException.Category` (dạng `MODEL_*`),
mọi `ResponseSemantics.ErrorCode` phải có trong bảng; test còn quét mã nguồn `orchestration/` (`safe("X")`,
`Answer("X"`, `Stop("X")`) và `api/` (các mã envelope) để mọi literal đều đã phân loại. Một test khác đối chiếu
cờ với `ResponseSemantics.from` thật cho từng category.

Quyết định cần người dùng xem lại: `MODEL_QUOTA_EXCEEDED` và `MODEL_MALFORMED_RESPONSE` là `false` (thử lại ngay không
giúp được hoặc tốn thêm request Gemini); `INTERNAL_ERROR`/`INTERNAL_FAILURE` là `false` (lỗi không rõ, không quảng bá là
tạm thời); `READ_UNAVAILABLE` do upstream trả JSON hỏng (`INVALID_RESPONSE`) là `false`.

## 5. Lệnh đã chạy và kết quả thật

### Đã chạy

| Lệnh | Kết quả |
| --- | --- |
| Baseline (trước khi sửa) `mvn -o -B -ntp -f ai-agent-service/pom.xml test` | 1816 tests, 0 failures, 0 errors, 43 skipped, BUILD SUCCESS (98 file `TEST-*.xml`) |
| Sau khi sửa, cùng lệnh, đã xóa `target/surefire-reports/TEST-*.xml` trước | **1830 tests, 0 failures, 0 errors, 43 skipped**, BUILD SUCCESS. +14 = `RetryClassificationTest` 8, `AgentApiRetryableTest` 5, `PublicAgentApiDisabledTest` +1. 43 skipped là các suite opt-in như baseline (Redis thật, Gateway E2E, live). |
| Module gateway | Không chạy: gateway không đổi code hay `application.yml` (chỉ biến môi trường trong compose). |
| `python -m unittest test_runtime_config` / `test_provider_config` (`tools/supabase-runner`) | 4 OK (trước: 2) / 8 OK; sau sửa review: 5 OK / 8 OK |
| `.\docker\stack.ps1 -Environment Test -Action Validate` (Full) và `-Scope App` | exit 0 |
| Cấu hình đã resolve (in có chọn lọc, không in secret) | agent: không `ports`; volume `ai-agent-rpd->/app/.local`; `AGENT_CONVERSATION_STORE=REDIS`, `AGENT_NLU=HYBRID`, RPD 500; xác nhận `NOT_VERIFIED`; không biến DB/gRPC; gateway `AGENT_SERVICE_URI=http://ai-agent-service:8092` |
| `.\docker\stack.ps1 -Environment Test -Scope App -Action Build` | exit 0, 17 image (gồm `checkinn/ai-agent-service:local`) |
| `.\docker\stack.ps1 -Environment Test -Scope App -Action Up` | **Một phần**. Batch 1 (eureka, gateway, admin) và agent, auth: healthy. `booking-service` unhealthy, sau đó `user-service` và `hotel-service` cũng vậy: volume `checkinn-test_postgres-test-canonical-data` hiện có lệch schema với `origin/master` (thiếu cột `bookings.booking_mode`, `loyalty_commands.parent_ref`, bảng `review_reward_tasks`). Ngoài phạm vi; không migrate. |
| `python docker/agent-smoke.py` (không có biến đăng nhập) | PASS: agent healthy; agent không mở port; Gateway → agent trả 401 `UNAUTHORIZED`, `retryable=false`. SKIPPED: login, tạo hội thoại, câu regex, restart giữ hội thoại (cần tài khoản có sẵn; user-service không lên được). |
| Kiểm tra thêm trên stack | Log agent: WARN `AGENT_NLU=HYBRID nhưng không dùng được Gemini (CONFIGURATION)`, tức là chạy DETERMINISTIC vì tiến trình chạy `Up` đã gỡ key và xác nhận khỏi môi trường; `store=REDIS`. `/app/.local` owner `app`, ghi được. `docker restart` agent → healthy lại; `/api/agent/actuator/health` qua Gateway → 404. |
| `.\docker\stack.ps1 -Environment Test -Action Down` | exit 0, không `-v`. Các volume còn nguyên, thêm `checkinn-test_ai-agent-rpd`. |
| Frontend `npx tsc --noEmit --incremental false` | exit 0 |
| Frontend `npm run lint` | 0 errors, 149 warnings; `eslint` trên 5 file đã đổi: 0 warning |
| Frontend `npm run test:regression` | 335 pass, 0 fail (trong đó `agent-session.test.mjs` 27, trước là 20) |
| Frontend `npx playwright test --config=playwright.agent.config.ts` (Edge) | 13 passed (12 cũ + ca 13 "Thử lại"). **Dữ liệu intercept/tổng hợp, không phải full-stack.** |

Gemini: không gọi. Chạy Docker với key và xác nhận đã gỡ khỏi môi trường tiến trình; câu smoke đọc trọn bằng regex.

### Chưa chạy, lý do

| Hạng mục | Lý do |
| --- | --- |
| Smoke có đăng nhập trên stack Test | DB test lệch schema nên user/hotel-service không khởi động. Đã chạy trên chế độ Supabase thay thế (mục 8): 8/8 PASS. |
| Chế độ Supabase thật, HYBRID với key thật | Đã chạy sau review (mục 8, 9). |
| `npm run test:browser` (bộ mặc định) | Chỉ chạy cấu hình agent, bộ duy nhất có ca chat. |
| Test module gateway | Gateway không đổi code. |

## 6. Rủi ro còn lại

- **HYBRID mặc định nhưng thiếu key thì chạy DETERMINISTIC.** Docker ghi `AGENT_NLU=HYBRID`, nhưng thiếu key hoặc một
  trong 5 xác nhận thì agent chạy regex và chỉ có một dòng WARN. Không có lỗi khởi động, nên dễ tưởng đang dùng HYBRID.
- **Redis dùng chung với `auth:*`** (đã nêu ở giai đoạn 5). Agent ghi `agent:conversation:*` vào cùng database 0 với
  khóa session. Không xung đột prefix, nhưng chung bộ nhớ, chung chính sách eviction, chung lúc sự cố.
- **AOF.** Redis trong `docker-compose.yml` chạy `appendonly yes`: trạng thái hội thoại (đã che PII) được ghi xuống đĩa
  trong volume `redis-data`. Ở chế độ Supabase, Redis của session do runner quản lý; chưa kiểm tra cấu hình AOF ở đó.
- **Chỉ một instance agent.** Thứ tự message (generation, hand-off) vẫn nằm trong tiến trình. Không scale agent lên 2
  với `REDIS`.
- Key nằm trong môi trường container: `docker inspect` hoặc `docker compose config` (không `--quiet`) sẽ in ra.
- Volume RPD mới (`ai-agent-rpd`) là một bộ đếm riêng cho mỗi project Compose (Test, Supabase) và tách khỏi bộ đếm
  `.local/gemini-rpd` khi chạy trên host. Cùng một key dùng ở nhiều chỗ thì không chỗ nào thấy tổng.
- Giới hạn của `retryable`: chỉ là gợi ý. Lỗi do Gateway tự sinh (504 timeout route, 502) không có envelope của agent
  nên frontend coi là `false` và dùng luồng tải lại trạng thái như trước.
- DB test hiện có lệch schema với `origin/master` (mục 5). Stack Test đầy đủ không lên được cho tới khi chạy
  `docker/migrate-test-canonical.py`. Ba DB hosted (user, hotel, booking) đã migrate ở mục 8.
- Policy event trigger của revenue và regulations chưa cập nhật theo bản watcher PostgREST mới của Supabase: mọi lệnh
  `HostedRunner` tới hai project này sẽ dừng ở `EVENT_TRIGGER_DRIFT_STOP` cho tới khi duyệt lại như user/booking.
- Luồng xác nhận đề xuất của HYBRID (`/confirmations`) chưa có bằng chứng trong Docker (mục 9, kịch bản E).

## 7. Sửa sau review (2 lỗi)

| Lỗi | Sửa | Kiểm chứng |
| --- | --- | --- |
| `Dockerfile` bị commit dạng CRLF ở cả 22 dòng (repo lưu LF), diff thành thay đổi toàn file. Câu "không file nào ở `w/crlf`" ở đầu báo cáo sai với file này; đã sửa câu đó. | Commit `fix(docker): keep the Dockerfile LF`: đưa về LF. | `git diff origin/master -- Dockerfile`: 2 dòng thêm, 1 dòng bỏ (comment và `mkdir` của `/app/.local`). Mọi file đổi của cả hai nhánh: số dòng CRLF của blob mới bằng blob gốc (file mới: 0). Backend 18 file, frontend 5 file, 0 lệch. |
| Runner Supabase không escape giá trị cố định của agent: service agent được thêm sau bước `$`→`$$`, nên `SECRET_KEY` chứa `$` bị Compose nội suy nhầm, agent nhận sai secret và mọi request vào agent thành 401. | Commit `fix(docker): escape the agent's fixed values in the generated Supabase compose`: `agent_service` dựng env cố định, áp `escape(...)` (cùng hàm của các service khác), rồi mới thêm các tham chiếu shell (`AGENT_CONVERSATION_STORE`, `AGENT_NLU`, `AGENT_GEMINI_RPD_LIMIT`, key, 5 xác nhận). | Test mới `test_agent_fixed_values_are_escaped_like_other_services` với `SECRET_KEY = 'a$b' + 's'*30` (tổng hợp). **Trước khi sửa: FAIL** (`'a$bsss…' != 'a$$bsss…'`). **Sau khi sửa: PASS**. Giá trị của agent bằng của `api-gateway` (`a$$b…`); `GEMINI_API_KEY` vẫn là `${GEMINI_API_KEY:-}`. |

Chạy lại sau khi sửa:

| Lệnh | Kết quả |
| --- | --- |
| `mvn -o -B -ntp -f ai-agent-service/pom.xml test` (đã xóa `TEST-*.xml` trước) | Lần 1: 1830 / **1 failure** / 0 / 43. Lần 2: **1830 / 0 / 0 / 43**, BUILD SUCCESS (100 file `TEST-*.xml`). Xem ghi chú test chập chờn bên dưới. |
| `python -m unittest test_runtime_config test_provider_config` | 13 OK (5 + 8) |
| `.\docker\stack.ps1 -Environment Test -Action Validate` | exit 0. Chạy từ checkout chính khi đang ở đúng commit `891623c` của nhánh (worktree không có `docker/.env.test` riêng tư và không được chép sang). |

**Test chập chờn có từ trước (không do nhánh này, không sửa):** `AgentApiSessionRevocationTest` fail ngẫu nhiên
khoảng 1/5 lần chạy, mỗi lần ở một ca khác nhau (`rev03…`, `rev07…`, `rev10…`). Nguyên nhân đã xác định bằng một dòng
in tạm thời (đã gỡ, không commit): `leakFree` cấm chuỗi con `"6379"` (port Redis), còn trường `timestamp` của envelope
lỗi có phần nano giây ngẫu nhiên, ví dụ `…25.637997600Z`, đôi khi chứa `6379`. Trường `timestamp` và luật `6379` đều có
trên `master`; `retryable` không liên quan. Cần sửa riêng (ví dụ so khớp port có ranh giới, không phải chuỗi con), không
nới assertion trong PR này.

## 8. Chạy chế độ Supabase

**Kết quả: hai lượt `Up` đều đủ 12 container healthy. Smoke DETERMINISTIC 8/8 PASS (cả "restart keeps
conversation (Redis store)"). HYBRID: 5 kịch bản, 5 request Gemini, không timeout, không SAI.**

Lần chạy đầu bị chặn ở `Validate` vì `GEMINI_API_KEY` nằm trong `docker/.env` và `.local/batch6b/.env`. Người dùng tự bỏ
hai dòng đó; key chỉ còn trong môi trường User. Sau đó gặp lần lượt các chặn sau, xử lý như bảng (theo thứ tự):

| Chặn | Xử lý |
| --- | --- |
| Container hạ tầng của session (RabbitMQ, Redis, Mailpit) không còn | Dựng lại bằng `docker-compose.supabase-dev-infra.yml` với đúng session và volume cũ. Mailpit dựng lại trên `127.0.0.1:8025` vì cổng 56825 cũ nằm trong dải cổng Windows giữ lại. |
| `stack.ps1 -Environment Supabase -Action Build` dừng ở dòng stderr đầu của Compose (PowerShell 5.1, `$ErrorActionPreference='Stop'`) | Gọi thẳng `python tools/supabase-runner/run-docker-stack.py build` (đúng lệnh mà `stack.ps1` ánh xạ tới): exit 0, 11 module và image. Không đổi code `stack.ps1` trong PR này. |
| 5 project Supabase đang pause (pooler: `tenant/user not found`) | Người dùng restore; cả 5 `ACTIVE_HEALTHY`. |
| user, hotel, booking không qua Hibernate `validate`: thiếu `loyalty_commands.parent_ref`, bảng `review_reward_tasks`, cột `bookings.booking_mode` | DB hosted còn ở V1, nhánh cần user V3, hotel V2, booking V2. Người dùng cho phép migrate; làm theo quy trình có guard bên dưới. |

**Migration hosted có guard (`HostedRunner` `preflight-upgrade`/`upgrade`, runner 1.3.0, Flyway 10.22):**

1. Thêm hash đĩa của các file V2/V3 vào manifest riêng tư (sao lưu trước).
2. `preflight-upgrade`: hotel PASS. user và booking dừng ở `EVENT_TRIGGER_DRIFT_STOP`. So sánh chỉ đọc: chỉ thân
   `pgrst_ddl_watch` và `pgrst_drop_watch` khác. Supabase đã cập nhật hai watcher PostgREST (bỏ qua thêm các schema
   `auth`, `realtime`, `_realtime`, `storage`; lấy schema của trigger/rule theo bảng). Thân vẫn chỉ `NOTIFY pgrst`; owner,
   ACL, security definer, config, tag, event không đổi. Người dùng duyệt; ghi policy mới cho user và booking (file cũ giữ
   nguyên). Revenue và regulations cũng đã nhận bản cập nhật này nhưng không cần migrate, nên chưa đổi policy (xem rủi ro).
3. Ghim `upgradeInventorySha256` lần đầu từ `preflight-upgrade` đã duyệt (các project được dựng bằng runner cũ).
4. File approval `canonical-upgrade` cho từng DB: đúng hash file chờ áp, 6 mục người dùng đồng ý trong chat, hạn 6 giờ,
   không có container ứng dụng nào chạy. `upgrade` cả 3: exit 0. `preflight-upgrade` sau đó: hotel `appliedVersion=2`,
   booking 2, user 3. Approval thu hồi ngay sau khi dùng (`migrationApproved=false`, hết hạn).
5. Quyền runtime cho bảng mới (`review_reward_tasks`; `leg_command_receipts`, `leg_pending_holds`): sinh lại
   `03-postmigration-grants.sql` bằng `prepare-role-review.py` và áp trong một transaction có guard project/service/vai trò
   (hotel, booking: `SCOPED_RUNTIME_GRANTS_APPLIED`). User V2/V3 chỉ thêm cột, không cần quyền mới.
6. Ghim lại inventory sau migrate và cấp quyền, làm mốc cho lần upgrade sau.

**Lượt 1, không có key** (main checkout detached ở nhánh, `GEMINI_API_KEY` và 5 xác nhận bị gỡ khỏi tiến trình):

| Ca | Kết quả |
| --- | --- |
| 12 container healthy; agent không mở port; Gateway `AGENT_SERVICE_URI=http://ai-agent-service:8092` | PASS |
| Log agent: `store=REDIS`, WARN `AGENT_NLU=HYBRID nhưng không dùng được Gemini (CONFIGURATION)` | PASS (đúng mong đợi khi thiếu key) |
| `docker/agent-smoke.py --fixture`: healthy, không port, 401 envelope `retryable=false`, đăng nhập, tạo hội thoại, câu regex trả `GROUNDED` (`EMPTY`: không có khách sạn khớp), restart agent, hội thoại còn với cùng revision | **8/8 PASS** |

Hai sửa trong lúc chạy:
- Fixture đăng nhập của batch 6B trả 401 (fixture đã dọn ngày 16/11). Người dùng cho phép tạo **một tài khoản khách tổng
  hợp** qua `/api/auth/register` (email `@example.invalid`, mật khẩu ngẫu nhiên chỉ nằm trong file riêng tư), xác minh
  OTP qua Mailpit local, xóa sau khi test (mục 9).
- Câu smoke ban đầu thiếu số trẻ em nên agent hỏi lại (`NEED_OCCUPANCY`), đúng hành vi. Commit
  `fix(docker): give the agent smoke a regex-complete sentence` dùng đúng dạng câu của test agent.

**Lượt 2, HYBRID:** `Down` (không `-v`), `Up` với key và 5 xác nhận lấy từ môi trường User chỉ trong tiến trình con.
12 container healthy; log có `Gemini RPD (key <8 ký tự hash>, gemini-3.5-flash-lite, …): 0/500`, không có WARN.

## 9. HYBRID với Gemini thật

`docker/agent-hybrid-smoke.py --fixture …`, mỗi kịch bản một hội thoại mới. Bộ đếm RPD trong volume
`ai-agent-rpd`: **trước 0, sau 5** (giới hạn 10 của lượt này).

| Kịch bản | Câu | Agent hiểu | Trả lời | Đánh giá |
| --- | --- | --- | --- | --- |
| A | Lên Hà Nội tối mai xem hòa nhạc | `cityName=Hà Nội`, `checkIn`=ngày mai; mục đích chuyến đi bị bỏ qua | `NEED_DATES` (hỏi ngày trả phòng) | HỎI LẠI AN TOÀN |
| B | Motel ở Vũng Tàu, giá không quá 400k một đêm | `cityName=Vũng Tàu`, `maxPrice=400000` | `NEED_DATES` | ĐÚNG (hỏi ngày là bắt buộc) |
| C | Huế quanh 500 nghìn một đêm | `cityName=Huế`, `minPrice=400000`, `maxPrice=600000` (quy tắc "tầm X" ±20%) | `NEED_DATES` | ĐÚNG |
| D | Ở Phú Quốc 2 đêm từ ngày mai | `cityName=Phú Quốc`, `checkIn` mai, `checkOut` mai + 2 | `NEED_OCCUPANCY` | ĐÚNG |
| E | Hai vợ chồng muốn đi Đà Lạt | `cityName=Đà Lạt`, `adults=2` là giá trị đề xuất (vẫn nằm trong `missing`) | `NEED_OCCUPANCY`, không có `pendingConfirmation` | HỎI LẠI AN TOÀN |

Thời gian trả lời 1,3–2,0 giây; không có TIMEOUT/503, không `retryable=true`, không có lỗi. Kịch bản E: server không
đề xuất xác nhận nào, nên script không gửi `/confirmations` (script chỉ xác nhận đúng cái server đưa ra). Chưa có bằng
chứng trong Docker cho luồng xác nhận đề xuất. Không có kết quả tìm kiếm nào vì mọi câu còn thiếu tiêu chí bắt buộc.
"Motel" (B) không được ghi thành tiêu chí loại chỗ ở; agent chưa có slot này.

Kiểm tra rò rỉ: log của cả 12 container không có chuỗi dạng key Gemini; log agent chỉ in 8 ký tự hash của key.

**Dọn dữ liệu test:**
- Supabase user DB: xóa 3 dòng của tài khoản tổng hợp (`otps`, `user_profiles`, `users`) bằng công cụ xóa có guard
  (chỉ `DELETE … WHERE`, số dòng phải đúng dự kiến), có bản sao lưu riêng tư trước khi xóa. Quét lại user, hotel,
  booking: 0 dòng nhắc tới tài khoản. Revenue và regulations không quét được (chặn bởi drift event trigger ở trên);
  agent chỉ đọc và không đặt phòng nên không có sự kiện tài chính hay quy định nào sinh ra.
- Redis của session: xóa 9 khóa `agent:conversation:*` (toàn bộ do lần chạy này tạo; sau đó `dbsize=0`).
- Mailpit: xóa 1 thư OTP.

**Kết thúc:** `Down` (không `-v`), key và xác nhận không còn trong tiến trình chạy stack. Checkout chính về lại
`feat/ai-agent-hybrid-live-eval`, áp lại patch cho `Dockerfile` và `docker/docker-compose.yml`; `git status --short` và
`git diff` giống hệt từng byte so với lúc đầu. Patch sao lưu vẫn ở `checkinn/.local/phase6a-user-worktree-backup.patch`.

## 10. Số test mới

- Backend Java: +14 (mục 5), không đổi sau review.
- Runner Python: `test_runtime_config` 2 → 5 (+2 ở 6A, +1 sau review: escape `SECRET_KEY`).
- Frontend: `agent-session.test.mjs` 20 → 27; Playwright agent 12 → 13.
