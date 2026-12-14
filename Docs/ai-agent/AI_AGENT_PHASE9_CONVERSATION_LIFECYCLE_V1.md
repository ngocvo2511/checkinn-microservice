# Agent giai đoạn 9: vòng đời hội thoại (giữ qua F5, "Cuộc trò chuyện mới", báo giới hạn rõ)

Ngày: 14/12/2026. Backend nhánh `feat/agent-conversation-lifecycle` (từ `origin/master` `2efbf8b`), frontend nhánh
`feat/agent-conversation-lifecycle` (từ `origin/main` `c996e42`).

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

1. **Nội dung tin nhắn sau F5.** `GET /{id}` hiện chỉ trả trạng thái (tiêu chí, lựa chọn, thẻ còn hiệu lực), không trả tin
   nhắn cũ, thẻ kết quả tìm kiếm hay câu trả lời trước. Vì không được đổi hợp đồng route cũ và không được lưu nội dung chat
   ở trình duyệt, sau F5 khung chat chỉ hiện dòng "Đã mở lại cuộc trò chuyện đang dở…" và trạng thái; câu trả lời trước
   **không** hiện lại (ca Supabase 1 ghi đúng như vậy). Nếu muốn hiện lại: thêm trường tùy chọn (ví dụ `recentMessages`,
   tối đa 8 câu đã che SĐT/e-mail mà state đang giữ) vào `GET` — là đổi hợp đồng (thêm trường) nên cần anh/chị đồng ý.
2. **Tạo hội thoại khi mở widget.** Vẫn giữ như cũ: mở widget lần đầu (chưa có hội thoại) là `POST` tạo luôn. Có thể đổi
   thành chỉ tạo khi gửi câu đầu tiên để ít chiếm slot hơn; chưa đổi vì là thay đổi hành vi ngoài phạm vi.
3. **Nhân bản tab** dùng chung hội thoại (mục 5) — giữ như vậy hay tách hội thoại khi phát hiện tab nhân bản.
