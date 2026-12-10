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

### Backend (`checkinn`, 5 commit)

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
| Smoke có đăng nhập (tạo hội thoại, câu regex, restart giữ hội thoại qua Redis) | Không có tài khoản smoke dùng chung; yêu cầu cấm tạo tài khoản mới; DB test lệch schema nên user/hotel-service không khởi động. Hành vi giữ hội thoại qua restart đã có test Redis của giai đoạn 5, nhưng chưa có bằng chứng trong Docker. |
| Chế độ Supabase thật (`-Environment Supabase`) | Lần đầu: theo yêu cầu không chạy. Lần sau review: bị chặn ở `Validate` (mục 8). |
| HYBRID với key thật trong Docker | Không chạy: phụ thuộc chế độ Supabase, bị chặn ở `Validate` (mục 8, 9). |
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
- DB test hiện có lệch schema với `origin/master` (mục 5). Stack Test đầy đủ không lên được cho tới khi người dùng xử
  lý theo quy trình migration có kiểm soát.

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

**Kết quả: bị chặn ở bước Validate, không có lượt `Up` nào.**

| Bước | Lệnh | Kết quả |
| --- | --- | --- |
| Sao lưu checkout chính | `git diff > .local/phase6a-user-worktree-backup.patch` | 8110 byte, `git apply --check -R` OK, file bị git ignore. |
| Chứng minh bản nháp đã nằm trong nhánh | so file làm việc với blob của nhánh, `-w --ignore-cr-at-eol` | Mọi dòng của người dùng có trong nhánh. Khác biệt duy nhất phía người dùng: 1 dòng comment của service agent được viết lại dài hơn (kèm chú thích `REDIS_HOST`, `AGENT_CONVERSATION_STORE`, đúng các chỗ "sửa" ở mục 1). Phần thêm khác là của `origin/master` mới hơn. |
| Chuyển checkout chính | bỏ thay đổi local của `Dockerfile`, `docker/docker-compose.yml`; `git switch --detach origin/feat/ai-agent-docker-runtime` | Không xung đột; `.idea/compiler.xml`, `.idea/encodings.xml`, `ai-agent-service/pom.xml` được mang theo. |
| Stack Test | `docker ps` | Không có container nào chạy, không cần `Down`. |
| Image `:local` | `docker images` | Đủ 17 image, có `checkinn/ai-agent-service:local`; không build lại. |
| `.\docker\stack.ps1 -Environment Supabase -Action Validate` | runner `prepare` | **exit 1**: `AssertionError: Remove the Gemini key/attestations from docker/.env and the private env; set them only in the shell` |

Nguyên nhân (chỉ kiểm tra tên và `bool`, không in giá trị): `docker/.env` riêng tư của người dùng có dòng
`GEMINI_API_KEY` với giá trị khác rỗng. Đây đúng là guard của nhánh này (mục 1, 3): key chỉ được lấy từ shell. Không
sửa `docker/.env`, không bỏ qua guard. Theo yêu cầu, dừng bước 2, bỏ qua lượt 1 (DETERMINISTIC), lượt 2 (HYBRID) và
mục 2c.

| Ca smoke | Kết quả |
| --- | --- |
| Agent healthy, không mở port, log `store=REDIS`, Gateway `AGENT_SERVICE_URI` | SKIPPED: không `Up` |
| Đăng nhập (fixture batch 6B), tạo hội thoại, câu regex, restart giữ hội thoại (Redis) | SKIPPED: không `Up` |

Chưa làm vì bị chặn: tùy chọn `--fixture` cho `docker/agent-smoke.py` và script `docker/agent-hybrid-smoke.py`
(viết cùng lúc chạy thật, để kiểm chứng trên stack). Không có dữ liệu nào được ghi lên Supabase.

**Trả checkout chính về:** `git switch feat/ai-agent-hybrid-live-eval`, `git apply` patch sao lưu chỉ cho `Dockerfile`
và `docker/docker-compose.yml`. `git status --short` và `git diff` giống hệt từng byte so với bản ghi lúc đầu. Patch
sao lưu vẫn ở `checkinn/.local/phase6a-user-worktree-backup.patch`.

**Để chạy tiếp:** người dùng tự bỏ dòng `GEMINI_API_KEY=` khỏi `checkinn/docker/.env` (key đã có trong môi trường
User), rồi chạy lại bước 2.

## 9. HYBRID với Gemini thật

Không chạy (bị chặn ở mục 8). **0 request Gemini.** Bộ đếm RPD không được đọc vì không có container. Chưa có kết luận
về luồng HYBRID end-to-end trong Docker.

## 10. Số test mới

- Backend Java: +14 (mục 5), không đổi sau review.
- Runner Python: `test_runtime_config` 2 → 5 (+2 ở 6A, +1 sau review: escape `SECRET_KEY`).
- Frontend: `agent-session.test.mjs` 20 → 27; Playwright agent 12 → 13.
