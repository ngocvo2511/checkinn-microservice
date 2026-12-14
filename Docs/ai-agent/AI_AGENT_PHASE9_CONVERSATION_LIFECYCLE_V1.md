# Agent giai đoạn 9: vòng đời hội thoại (giữ qua F5, "Cuộc trò chuyện mới", báo giới hạn rõ)

Ngày: 14/12/2026. Backend nhánh `feat/agent-conversation-lifecycle` (từ `origin/master` `2efbf8b`), frontend nhánh
`feat/agent-conversation-lifecycle` (từ `origin/main` `c996e42`).

Đợt 9B (cùng ngày, cùng hai nhánh): `GET /{id}` trả thêm `history` và frontend chỉ tạo hội thoại khi gửi câu đầu; xem mục 7.
Mục 1–5 mô tả giai đoạn 9 như đã giao; chỗ nào đợt 9B thay đổi hành vi thì mục 7 là bản đúng.

Phạm vi theo quyết định của người dùng: **vừa đủ**. Không thêm database, schema, migration, dependency hay module; không
làm thanh lịch sử hội thoại. State vẫn chỉ ở Redis, hạn 30 phút trượt. Giới hạn giữ nguyên: 10 hội thoại còn sống mỗi
người (`OWNER_CAPACITY`), 1000 toàn hệ thống (`MAX_CAPACITY`), TTL 30 phút (`MAX_TTL`), hạn reference/selection/thẻ xác
nhận như cũ. Không đụng NLU/regex, không gọi Gemini.

## 1. API mới: `DELETE /api/agent/conversations/{conversationId}`

| Trường hợp | Kết quả |
| --- | --- |
| Chủ hội thoại, hội thoại còn sống, không có lượt đang chạy | **204**, không body, `Cache-Control: no-store` |
| Không tồn tại / của người khác / đã hết hạn / id sai dạng / đã xóa trước đó | **404 `NOT_FOUND`**, cùng envelope và câu như `GET` (không lộ sự tồn tại) |
| Đang có lượt chạy (lease) hoặc một tin nhắn đang chờ lease | **409 `SESSION_BUSY`**, không xóa |
| Redis lỗi/timeout | **503 `DEPENDENCY_UNAVAILABLE`** (fail closed), không bao giờ 204 giả |
| Thiếu/sai token, token thu hồi, phiên cũ / role không phải người dùng | 401 / 403 như mọi route (cùng filter chain) |
| Agent tắt | 503 `AGENT_DISABLED` như `GET` |

- `AgentApiController.delete` → `PublicAgentApplication.delete(owner, id)` → `ConversationStore.deleteOwned(id, owner)`.
  Owner là `sub` của JWT đã kiểm (không đọc identity từ body/header). Log chỉ ghi `agent_conversation_deleted`, không ID,
  không owner.
- Thẻ hủy đơn đang chờ (`pendingWrite`) và receipt nằm trong state nên mất theo; route không gọi booking-service.
- Các route cũ (`POST /`, `GET /{id}`, `/messages`, `/selections`, `/confirmations`, `/reads`) không đổi.

### Store

- **Redis** (`RedisConversationStore`): một Lua script mới `DELETE`, cùng kiểu `CREATE`/`ACQUIRE`/`COMMIT`, chỉ dùng
  `KEYS[1..4]` (state, lease, index toàn cục, tập của chủ). Thứ tự kiểm như `ACQUIRE`: không có state / owner hash khác /
  hết hạn → `NOT_FOUND`; có lease → `SESSION_BUSY`; còn lại `DEL` state + `ZREM` hai index trong cùng một script. Envelope
  hỏng → `NOT_FOUND` và **không** xóa (để TTL dọn, như mọi thao tác khác). Trước khi gọi Redis, store kiểm phối hợp trong
  tiến trình: đang giữ lease hoặc có tin nhắn chờ → 409 (sau khi kiểm chủ, nên người khác vẫn thấy 404).
- **Bộ nhớ** (`InMemoryConversationStore`): cùng hành vi dưới monitor của store; thêm chặn phòng thủ: commit của hội
  thoại có chủ mà state đã mất → từ chối (không tạo lại).
- **Không hồi sinh**: lượt đang chạy giữ lease nên `DELETE` bị 409. Trường hợp duy nhất xóa được khi một lượt chưa xong là
  tiến trình đó treo quá hạn lease (60 s); lúc commit, script `COMMIT` hiện có từ chối vì lease đã mất (`LEASE_LOST`) và state
  không còn (`NOT_FOUND`) → `REVISION_CONFLICT`, không ghi gì. Test `aStalledTurnNeverResurrectsADeletedConversation`
  chứng minh trên emulator (luôn chạy) và Redis thật (opt-in).

### Gateway / CORS

Route `ai-agent-service` đã khớp `/api/agent/conversations/**`; `globalcors.allowedMethods` là `"*"` nên `DELETE` đã được
phép, không sửa cấu hình. Thêm test `AgentRouteContractTest.deleteIsForwardedAndAllowedByCorsPreflight`: `DELETE` được
chuyển nguyên (204, không body, bỏ header identity giả), preflight `OPTIONS` từ `http://localhost:3000` với
`Access-Control-Request-Method: DELETE` trả 200 và `Access-Control-Allow-Methods` có `DELETE`, không chuyển xuống agent.

### Dataset public API v5

Bộ dữ liệu đóng băng v4 (PAPI-VAL-001 bước 17) kỳ vọng `DELETE /{id}` trả 405 vì trước đây không có route này. Không sửa
v4; thêm `Docs/ai-agent/deterministic-read-v1/public-api-dataset-v5.json` (derivedFrom v4 kèm SHA-256): bước 17 dùng `PUT`
(vẫn là method không hỗ trợ → 405, không gọi model, không READ, không đổi state), mọi kỳ vọng khác giữ nguyên, 38 kịch bản
còn lại giống hệt. `PublicAgentApiAcceptanceTest` mặc định v5; v1..v4 vẫn chạy lại được bằng `-Dpapi.dataset`.

## 2. Frontend

- **Lưu gì**: một khóa `sessionStorage` `checkinn.agent.conversation`, giá trị đúng hai trường
  `{"account": <32 hex>, "conversationId": <22 ký tự>}`. `account` = 16 byte đầu SHA-256 của `checkinn-agent:<sub>`
  (`accountKey`), không phải email/token/sub thô. Không token, không nội dung chat, không tiêu chí, không mã đơn. Không dùng
  `localStorage`/cookie cho việc này. Lỗi storage (chế độ riêng tư, quota) bị bỏ qua: widget vẫn chạy, chỉ không giữ qua F5.
- **Khi lưu**: sau khi tạo hội thoại thành công và sau khi khôi phục.
- **F5**: khi widget mount (đã đăng nhập, role CUSTOMER như trước), `AgentSession.restore()` đọc id; id hợp lệ của đúng tài
  khoản → **chỉ `GET /{id}`**, không gửi lại lệnh nào. `start()` (mở widget) chờ restore xong nên không tạo hội thoại thứ hai.
  - 200 → hiện trạng thái server trả (tiêu chí, lựa chọn, thẻ đề xuất/xác nhận còn hiệu lực, thẻ hủy còn sống) và một dòng
    "Đã mở lại cuộc trò chuyện đang dở. Tin nhắn trước không hiển thị lại, …" (xem mục 6).
  - 404 → xóa id, **im lặng** về trạng thái chưa có hội thoại; lần mở/gửi tiếp tạo mới.
  - 401/403 → như các lệnh khác (báo đăng nhập lại / không có quyền).
  - Lỗi khác (mạng, timeout, 5xx) → **giữ id**, báo "Chưa tải lại được cuộc trò chuyện đang mở…" và nút
    "Tải lại cuộc trò chuyện (không gửi lại)"; trong lúc đó không tạo hội thoại mới (để không mất slot mà không biết).
- **Đổi tài khoản / đăng xuất**: id của tài khoản khác (hoặc giá trị sai dạng, thừa trường) bị bỏ và xóa. Khi không còn người
  dùng CUSTOMER (đăng xuất, kể cả refresh thất bại dẫn tới đăng xuất, hoặc đăng xuất ở tab khác) `AgentChat` xóa khóa.
- **Hai tab**: `sessionStorage` riêng mỗi tab nên hội thoại riêng; không đồng bộ chéo tab.
- **"Cuộc trò chuyện mới"** (nút ở đầu khung chat, chỉ khi đã có hội thoại, khóa khi đang gửi): gọi
  `deleteAgentConversation` (`lib/api/agent.ts`, deadline 15 s, Bearer, không body, không tự thử lại).
  - 204 hoặc 404 → coi là đã đóng: xóa id lưu, xóa history hiển thị, khung trống; lần gửi tiếp theo tạo hội thoại mới.
  - 409 `SESSION_BUSY` → giữ hội thoại, báo "Trợ lý đang xử lý yêu cầu trước, hãy thử lại sau giây lát."
  - Mạng/timeout/5xx/khác → giữ hội thoại **và id lưu**, báo chưa đóng được.
  - Có thẻ hủy đơn đang chờ (`pendingWrite.confirmable`) → hỏi "Thẻ hủy đơn đang chờ sẽ bị bỏ. Tiếp tục?" trước khi gọi.
- **429 `CONVERSATION_LIMIT`**: `agentErrorMessage` kiểm `code` trước nhánh `status === 429` chung → "Bạn đang có quá
  nhiều cuộc trò chuyện mở. Hãy dùng "Cuộc trò chuyện mới" ở cuộc trò chuyện đang mở, hoặc chờ khoảng 30 phút để các cuộc
  cũ tự đóng." Các 429 khác giữ câu cũ.
- Chống phản hồi cũ đè trạng thái mới giữ nguyên (`sequence`, `generation`, `accept` kiểm revision); phản hồi `DELETE` của
  mount đã hủy không đổi gì.

## 3. Kiểm chứng

### 3.1 Kiểm tra tự động (baseline → sau thay đổi)

Baseline chạy trên `2efbf8b` / `c996e42` (worktree tạm tách riêng, đã gỡ), sau thay đổi chạy trên các nhánh này.

| Lệnh | Baseline | Sau thay đổi |
| --- | --- | --- |
| `mvn -B -ntp -pl ai-agent-service,ai-agent-eval,api-gateway -am clean verify` | BUILD SUCCESS | BUILD SUCCESS |
| · api-gateway | 34 chạy, 0 lỗi, 0 bỏ qua | 35 chạy, 0 lỗi, 0 bỏ qua |
| · ai-agent-service | 1256 chạy, 0 lỗi, 42 bỏ qua | 1279 chạy, 0 lỗi, 48 bỏ qua (+6 là ca Redis thật opt-in mới) |
| · ai-agent-eval | 646 chạy, 0 lỗi, 1 bỏ qua | 646 chạy, 0 lỗi, 1 bỏ qua |
| Redis thật opt-in (container `redis:7-alpine` riêng, cổng loopback, đã dừng): `RealRedisConversationStoreContractTest`, `OrderedIngressRealRedisTest`, `AgentRedisContractIntegrationTest` | — | 44/44 qua |
| `npm ci` | OK | OK |
| `npm run lint` | 0 lỗi, 147 cảnh báo | 0 lỗi, 147 cảnh báo (không thêm cảnh báo) |
| `npx tsc --noEmit --incremental false` | OK | OK |
| `npm run test:regression` | 416/416 | 436/436 |
| `npm run build` | — | OK |
| `npx playwright test --config=playwright.agent.config.ts` (Edge, **chặn mọi request backend bằng dữ liệu giả**) | — | 22/22 qua |
| `git ls-files --eol` trên resources agent và `Docs/ai-agent` | — | 0 file `w/crlf` |

Dòng log "Application run failed" trong build backend có ở cả baseline lẫn sau thay đổi (test cố ý khởi động lỗi).
Các ca Playwright là intercept, **không** phải bằng chứng full-stack; bằng chứng full-stack ở 3.2.

### 3.2 Chạy thật trên Supabase chế độ đơn giản (không intercept)

Stack `docker/stack.ps1 -Environment Supabase` (Validate/Build/Up rồi Down, không xóa volume), Cloudflare WARP tắt, chỉ một
stack, `GEMINI_API_KEY` không truyền vào stack (không gọi Gemini). Hai tài khoản CUSTOMER tổng hợp `@example.invalid`
(OTP qua Mailpit). Frontend là bản build từ nhánh frontend này.

| Ca | Cách chạy | Kết quả |
| --- | --- | --- |
| Smoke `docker/agent-smoke.py --phase9` | API qua Gateway | 17 PASS, 0 FAIL, 0 SKIPPED; cuối chạy đóng 11 hội thoại bằng `DELETE`, 0 không đóng được, Redis 0 key agent |
| 1. Chat thật + F5 | Trình duyệt, đăng nhập bằng form | Gửi câu tìm khách sạn Đà Lạt → có trả lời (stack không có khách sạn nên kết quả rỗng). `sessionStorage` chỉ có `checkinn.agent.conversation` = `{account, conversationId}`. Sau reload (navigation type `reload`): chỉ một `GET` cùng id, **không** `POST` tạo mới, hiện dòng "Đã mở lại…"; gửi tiếp câu Huế trên cùng hội thoại → `POST /messages` 200. Câu trả lời trước không hiện lại (đúng như mục 6.1) |
| 2. "Cuộc trò chuyện mới" | Trình duyệt | `DELETE` → 204; khung chỉ còn lời chào; `sessionStorage` trống. Redis: key state của hội thoại cũ không còn, owner set 1 → 0 (bị xóa vì rỗng), index toàn cục 1 → 0 |
| 3. Giới hạn 10 | API + trình duyệt | API: 10 lần 201, lần 11 → 429 `CONVERSATION_LIMIT`; `DELETE` một → tạo lại 201 (smoke). UI: với 10 hội thoại mở sẵn, gửi câu ở widget → `POST` 429 và hiện đúng câu "Bạn đang có quá nhiều cuộc trò chuyện mở. Hãy dùng "Cuộc trò chuyện mới"…". Sau đó đóng cả 10 (10 × 204) |
| 4. Tài khoản khác | API (smoke) | `DELETE` bằng token tài khoản B → 404 `NOT_FOUND`; chủ `GET` lại vẫn 200 |
| 5. Quét bí mật | Trình duyệt, Redis, log agent | `sessionStorage`: chỉ khóa trên. 12 key `agent:conversation:*` (10 state + 2 index) quét giá trị: 0 lần `Bearer ` / `eyJ`. Log container agent: 0 lần `Bearer ` / `eyJ`, 0 e-mail; 12 dòng xóa đều chỉ có thông điệp `agent_conversation_deleted` |

Ghi chú: trong danh sách network của trình duyệt, `DELETE` ở ca 2 hiện "204 No Content" kèm nhãn `net::ERR_ABORTED`
(phản hồi 204 đã nhận đủ; widget xử lý như đóng thành công). Không ảnh hưởng hành vi, ghi lại để đối chiếu.

### 3.3 Không chạy / bỏ qua

- HYBRID smoke với Gemini: không chạy (không cần cho giai đoạn này, không gọi model).
- CI của hai PR: xem trang PR.

## 4. Dữ liệu test đã tạo và bằng chứng đã xóa

Trạng thái trước khi chạy: Redis 2 key (`auth:refresh-family:*`, `auth:refresh:*` có từ trước), 0 key agent; Mailpit 0 thư.

| Nơi | Đã tạo | Đã xóa / kết quả quét lại |
| --- | --- | --- |
| User DB (Supabase) | 2 tài khoản CUSTOMER tổng hợp `phase9-<run>-a/b@example.invalid` | Sao lưu riêng tư trước (ngoài repo, đã hủy sau khi kiểm). Một transaction `DELETE … WHERE` theo e-mail/ID/hash e-mail tổng hợp, mỗi bảng kiểm đúng số dòng dự kiến (sai là rollback): `user_profiles` 2, `otps` 2, `otp_issue_log` 2, `users` 2; `loyalty_points`, `loyalty_commands`, `points_reservations`, `points_transactions`, `otp_failure_log` 0. Quét lại: 0 ở cả 9 bảng |
| Redis `agent:conversation:*` | Hội thoại của smoke và trình duyệt | Đóng bằng `DELETE` (smoke 11, UI 1, ca 3 10) → 0 key |
| Redis `auth:refresh*` | 13 key refresh/family của 2 tài khoản | Xóa đúng 13 key có `userId` khớp 2 tài khoản (đối chiếu bằng hash ID với bản sao lưu); 2 key có từ trước giữ nguyên |
| Redis `auth:revoked-token:*` | 1 key do đăng xuất tài khoản A | Giữ để tự hết hạn (TTL ~6 phút lúc kiểm); xóa nó là bỏ thu hồi token nên không xóa tay |
| Mailpit | 2 thư OTP | Xóa 2 → còn 0 |
| Trình duyệt | Phiên đăng nhập tài khoản A | Đã đăng xuất; cookie/`sessionStorage`/`localStorage` của trang trống |
| Tạm thời khác | Bản sao `docker/.env` trong worktree, junction `checkinn-worktrees\checkinn-frontend` | Đã xóa bản sao (git-ignored, chưa từng stage) và junction (không đụng thư mục đích) |

Role app của User DB đang chạm giới hạn kết nối của pooler ngay sau khi dừng stack, nên bước sao lưu/xóa dùng role
migrator của chính User DB (cùng project, không đụng DB khác). Không có e-mail/ID/mật khẩu thật nào trong báo cáo hay commit.

## 5. Rủi ro còn lại

- Store Redis vẫn **một instance** agent (như giai đoạn 5): kiểm busy trong tiến trình + lease trong Redis.
- `DELETE` qua một tab trong khi tab khác đang mở cùng hội thoại (không xảy ra với `sessionStorage`, trừ khi người dùng
  nhân bản tab): tab kia nhận 404 ở lệnh tiếp theo và về trạng thái hết hạn như hiện nay.
- Nhân bản tab (Duplicate tab) sao chép `sessionStorage`: hai tab dùng chung một hội thoại; xung đột revision được xử lý
  như trước (409 → tải lại trạng thái, không gửi lại).

## 6. Cần người dùng quyết định

Trạng thái sau đợt 9B (14/12/2026):

1. **Nội dung tin nhắn sau F5: đã làm** (mục 7). `GET /{id}` trả thêm `history` (tùy chọn, chỉ ở `GET`), frontend hiện lại.
2. **Tạo hội thoại khi mở widget: đã đổi** (mục 7). Mở widget không gọi API; câu đầu tiên mới tạo hội thoại.
3. **Nhân bản tab dùng chung hội thoại: đã quyết định giữ nguyên**, không sửa.
4. **Mới: dòng của người dùng trong lịch sử là nhãn, không phải câu đã gõ.** Từ bản READ đầu tiên, state chỉ lưu nhãn ý định
   (`Yêu cầu READ: SEARCH`, …) cho lượt của người dùng, không lưu câu gốc (chú thích trong `AgentOrchestrator`: không lưu lời
   người dùng hay thông tin đăng nhập). Đợt này không được lưu thêm gì vào state, nên sau F5 dòng người dùng hiện thành
   "Yêu cầu: Tìm khách sạn", "Yêu cầu: Xem đánh giá", "Yêu cầu: Đơn của tôi"…; câu trả lời của trợ lý hiện đúng chữ đã gửi.
   Hệ quả: số điện thoại người dùng gõ không bao giờ hiện lại (kể cả dạng đã che), vì nó không được lưu. Nếu muốn hiện lại
   đúng câu đã gõ (bản đã che SĐT/e-mail), phải đổi cách lưu state (lưu câu đã che thay cho nhãn): đó là thay đổi dữ liệu
   lưu trữ và quyền riêng tư, cần anh/chị quyết định.

## 7. Đợt 9B: hiện lại tin nhắn sau F5 và chỉ tạo hội thoại khi gửi câu đầu

Làm tiếp trên hai nhánh/PR cũ. Không DB, không schema, không dependency, không mở rộng regex NLU, không nới giới hạn, không
lưu thêm gì vào state, `MAX_RECENT_MESSAGES` vẫn 8. Hai nhánh đã chứa base mới nhất khi bắt đầu (không cần merge).

### 7.1 Field `history` của `GET /{id}`

- Chỉ ở response `GET /api/agent/conversations/{id}` (status `SNAPSHOT`): `history: [{"role": "USER" | "ASSISTANT",
  "text": "…"}]`, tối đa 8 phần tử, cũ → mới, đúng `recentMessages` state đang giữ. `CREATED`, `/messages`, `/selections`,
  `/confirmations`, `/reads` không có field này (field ẩn khi null, test kiểm). Không đổi field/status nào khác.
- Text là bản đã lưu. Store Redis lưu bản đã che (`PiiRedactor`, `[SĐT]`/`[EMAIL]`); store bộ nhớ lưu nguyên, nên view áp cùng
  `PiiRedactor` khi dựng `history` (che là idempotent) để hai store trả giống hệt. Không bỏ che, không lấy lại câu gốc.
- Dòng `USER` là nhãn cố định: lượt tra cứu lưu `Yêu cầu READ: <INTENT>` (từ trước tới nay, state không lưu lời người dùng),
  lệnh cá nhân lưu `Yêu cầu: Đơn của tôi` / `Chi tiết đơn` / `Xem trước hủy đơn` / `Xác nhận hủy đơn`. Dòng `ASSISTANT` là
  câu trả lời đã gửi. Xem mục 6 điểm 4.
- Chỉ chủ nhận được, qua đúng `owned(owner, id)` của `GET`; người khác, hết hạn, đã xóa vẫn 404 như cũ, body không có lịch sử.
  `HistoryEntry.toString` không in text; không log text lịch sử.
- Code: `PublicAgentView.withHistory` + `HistoryEntry`, `PublicAgentApplication.read`. Thêm component vào record
  `Conversation` kèm constructor cũ (21 tham số) để mọi chỗ dựng response khác giữ nguyên.

**Dataset v5 không sửa.** Chạy lại `PublicAgentApiAcceptanceTest` với v5 sau khi thêm field: qua. Không bước `GET` nào của v5
kiểm một tập field cố định (bộ chạy kiểm từng kỳ vọng và quét rò rỉ, không so tập key), nên không cần chỉnh v5; v4 và các bộ cũ
không đụng tới.

### 7.2 Frontend

- `lib/api/agent.ts`: `history` tùy chọn; hợp lệ khi là mảng ≤ 8, mỗi phần tử đúng hai key, `role` USER/ASSISTANT, `text` chuỗi
  ≤ 16000 ký tự. Sai dạng → bỏ lịch sử (không có `history`), snapshot vẫn dùng được; vắng → như cũ.
- `AgentSession.restore()`: có lịch sử → dựng lại các dòng bằng text thuần (React escape, không render HTML), nhãn
  `Yêu cầu READ: SEARCH` hiện thành "Yêu cầu: Tìm khách sạn" (bảng nhãn tiếng Việt, ý định lạ → "Yêu cầu: tra cứu"), rồi một
  dòng nhỏ phân cách "Đã mở lại cuộc trò chuyện đang dở. Thẻ kết quả cũ không hiển thị lại." Không có lịch sử → câu cũ
  "Đã mở lại cuộc trò chuyện đang dở. Tin nhắn trước không hiển thị lại…". Thẻ kết quả/xác nhận/hủy không dựng lại từ lịch sử;
  thẻ còn hiệu lực vẫn đến từ snapshot như trước. Lịch sử chỉ trong bộ nhớ component, không vào `sessionStorage`,
  `localStorage` hay cookie. Chống phản hồi cũ, chỉ `GET`, 404 im lặng, nút "Tải lại cuộc trò chuyện (không gửi lại)": giữ nguyên.
- **Tạo hội thoại lười**: nút mở widget chỉ mở khung (bỏ `session.start()`); không có id lưu thì không gọi API nào. Khung trống
  có lời chào, gợi ý, nút "Đơn của tôi" và ô nhập dùng được. `send()` tạo hội thoại rồi gửi đúng một lần cho tin nhắn và cho
  READ không cần thẻ (`MY_BOOKINGS`, `CANCELLATION_POLICY`); lệnh cần thẻ không thể có khi chưa có hội thoại. Tạo lỗi (429
  `CONVERSATION_LIMIT`, 503, mạng) → không gửi gì, hiện đúng câu lỗi hiện có, câu đã gõ ở lại ô nhập, không tự gửi lại. Gửi đôi
  khi đang tạo → lần thứ hai bị từ chối (test phát hiện lỗi này: bản đầu gửi `/messages` hai lần; đã sửa bằng cờ `creating`).
- Nút "Thử tạo phiên lại" bỏ; khi có lỗi mà không có hội thoại, nút "Đóng thông báo" (hoặc "Bắt đầu phiên mới" sau khi hết hạn)
  chỉ xóa lỗi về khung trống, không gọi API. "Cuộc trò chuyện mới" sau 204 về khung trống, không tạo hội thoại cho tới câu sau.

### 7.3 Kiểm chứng

| Lệnh | Giai đoạn 9 | Sau 9B |
| --- | --- | --- |
| `mvn -B -ntp -pl ai-agent-service,ai-agent-eval,api-gateway -am clean verify` | BUILD SUCCESS | BUILD SUCCESS |
| · api-gateway | 35 chạy, 0 lỗi, 0 bỏ qua | 35 chạy, 0 lỗi, 0 bỏ qua |
| · ai-agent-service | 1279 chạy, 0 lỗi, 48 bỏ qua | 1289 chạy, 0 lỗi, 49 bỏ qua (+1 bỏ qua là ca Redis thật opt-in mới) |
| · ai-agent-eval | 646 chạy, 0 lỗi, 1 bỏ qua | 646 chạy, 0 lỗi, 1 bỏ qua |
| Redis thật opt-in (container `redis:7-alpine` tạm, loopback, đã dừng; 3 lớp test) | 44/44 | 45/45 |
| `npm run lint` | 0 lỗi, 147 cảnh báo | 0 lỗi, 147 cảnh báo |
| `npx tsc --noEmit --incremental false` | OK | OK |
| `npm run test:regression` | 436/436 | 451/451 |
| `npm run build` | OK | OK |
| `npx playwright test --config=playwright.agent.config.ts` (**intercept**, không phải full-stack) | 22/22 | 24/24 |

Test mới backend: `AgentApiConversationHistoryTest` (6: thứ tự/role sau 2 lượt, cắt còn 8 sau 5 lượt, không lộ SĐT/e-mail và
không log, hội thoại mới `history` rỗng và `CREATED`/`/messages` không có field, người khác 404 không lịch sử, hết hạn/đã xóa
404), `AgentApiPersonalBookingsTest` (+1: nhãn cố định, không reference/id đơn), store contract (+1, chạy cho bộ nhớ, emulator
Redis và Redis thật: lịch sử đã che, ≤ 8, giống nhau). Frontend: `tests/agent-history-lazy-create.test.mjs` (15) và Playwright
23–24; ca 08, 20, 22 sửa theo hành vi mới (mở widget không `POST`).

**Supabase chế độ đơn giản (không intercept)**: cùng cách chuẩn bị như giai đoạn 9 (bản sao `.env` git-ignored, junction
frontend, WARP tắt, một stack, `GEMINI_API_KEY` không vào stack, `Down` giữ volume). Hai tài khoản CUSTOMER tổng hợp
`@example.invalid` (OTP qua Mailpit). Lần đăng ký đầu trả 503 vì dịch vụ chưa đăng ký xong với Eureka; đã chờ và chạy lại,
quét DB sau đó chỉ có đúng 2 tài khoản `phase9-…`, Mailpit chỉ 2 thư (lần 503 không tạo gì).

| Ca | Kết quả |
| --- | --- |
| 1. Mở widget | Không request `/api/agent/` nào (network và resource timing đều 0); Redis 0 key `agent:conversation:*`; ô nhập dùng được |
| 2. Gửi câu tìm Đà Lạt, rồi câu Huế có số giả `0911111111`, rồi F5 | Gửi đầu: đúng `POST /` rồi `POST /messages`. Sau F5 (`navigation.type = reload`): chỉ một `GET /{id}`, không `POST`. Hiện lại 4 dòng đúng thứ tự: "Yêu cầu: Tìm khách sạn", câu trả lời 1, "Yêu cầu: Tìm khách sạn", câu trả lời 2, rồi dòng phân cách. Số điện thoại **không** hiện lại ở dạng nào, vì state chỉ lưu nhãn (mục 6 điểm 4), không phải dạng đã che như prompt dự kiến. Gửi tiếp câu Đà Nẵng trên cùng hội thoại: `POST /messages` 200 |
| 3. "Cuộc trò chuyện mới" | `DELETE` 204; khung trống; `sessionStorage` trống; Redis 3 → 0 key; không có `POST` nào sau đó |
| 4. Tài khoản 1 đủ 10 hội thoại (API: 10 × 201, lần 11 → 429) | F5 + mở widget: 0 request, không lỗi. Gửi câu → `POST /` 429, hiện đúng câu `CONVERSATION_LIMIT`, câu đã gõ còn nguyên trong ô nhập, chỉ còn nút "Đóng thông báo"; sau đó đóng cả 10 (10 × 204) |
| 5. Tài khoản 2 `GET` hội thoại của tài khoản 1 | 404, body không có `history` (smoke) |
| 6. Quét bảo mật | `sessionStorage` chỉ `{account, conversationId}`; `sessionStorage` + cookie: 0 token/`Bearer `/`eyJ`, 0 nội dung chat; `localStorage` (khóa đăng nhập sẵn có của ứng dụng) 0 nội dung chat. Redis 12 key agent: 0 `Bearer `/`eyJ`, 0 số điện thoại gốc. Log agent: 0 token, 0 e-mail, 0 số điện thoại, 0 câu người dùng, 0 nhãn lịch sử |
| 7. `docker/agent-smoke.py --phase9` | 21 PASS, 0 FAIL (thêm 4 ca 9B: hội thoại mới `history` rỗng và `CREATED` không có field; `/messages` không có field; `GET` có USER/ASSISTANT, dòng trợ lý khớp câu trả lời, không có số điện thoại gốc; tài khoản khác 404 không lịch sử); dọn 11 hội thoại, 0 sót |

Ghi chú: `DELETE` vẫn hiện "204 No Content" kèm nhãn `net::ERR_ABORTED` trong danh sách network như giai đoạn 9.

**Dữ liệu test và bằng chứng đã xóa (đợt 9B)**: trước khi chạy Redis có 2 key auth có từ trước, 0 key agent, Mailpit 0.

| Nơi | Đã tạo | Đã xóa / quét lại |
| --- | --- | --- |
| User DB | 2 tài khoản tổng hợp | Sao lưu riêng tư trước (đã hủy). Một transaction kiểm số dòng từng bảng: `user_profiles` 2, `otps` 2, `otp_issue_log` 2, `users` 2, 5 bảng còn lại 0 → quét lại 0 ở cả 9 bảng. Dùng role migrator của User DB như giai đoạn 9 |
| Redis agent | Hội thoại của smoke, trình duyệt, ca 4 | Đóng bằng `DELETE` → 0 key |
| Redis auth | 13 key refresh/family của 2 tài khoản | Xóa đúng 13 key có `userId` khớp hash ID trong bản sao lưu; 2 key có từ trước giữ nguyên; 1 key thu hồi token do đăng xuất để tự hết hạn (TTL ~11 phút) |
| Mailpit | 2 thư OTP | Xóa 2 → 0 |
| Trình duyệt | Phiên tài khoản 1 | Đã đăng xuất; `sessionStorage`, `localStorage`, cookie của trang trống |
| Tạm thời | `docker/.env` trong worktree, junction frontend, fixture riêng | Đã xóa (không đụng thư mục đích của junction) |
