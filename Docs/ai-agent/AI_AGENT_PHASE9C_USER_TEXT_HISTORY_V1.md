# Giai đoạn 9C: lịch sử hiện đúng câu người dùng đã gõ (bản đã che SĐT/e-mail)

Ngày: 15/12/2026. Nhánh backend `feat/agent-history-user-text` (từ `origin/master` sau khi merge #66). Frontend: không sửa,
không có PR (mục 5).

## 1. Quyết định và phạm vi

Người dùng quyết định (sau đợt 9B, mục 6 điểm 4 của `AI_AGENT_PHASE9_CONVERSATION_LIFECYCLE_V1.md`): sau F5 phải hiện lại
đúng câu đã gõ, ở dạng đã che bằng `PiiRedactor` (`[SĐT]`, `[EMAIL]`).

| Lượt | Dòng `USER` lưu trong state | Đường code |
| --- | --- | --- |
| Gõ tay: `POST /{id}/messages` | **Câu đã gõ, đã che** | `PublicAgentApplication.message` → `AgentOrchestrator.turnOwnedMessage` → `runTurn` → `buildNextState` |
| Nút tra cứu: `POST /{id}/reads` (loại công khai) | Nhãn `Yêu cầu READ: <INTENT>` (như cũ) | `readOwned` (mode `UI_READ`) → `buildNextState` |
| Nút chọn thẻ: `POST /{id}/selections` | Nhãn `Yêu cầu READ: <INTENT>` (như cũ) | `selectResultHotelOwned` (mode `UI_RESULT_HOTEL`) → `buildNextState` |
| Nút cá nhân: `/reads` `MY_BOOKINGS`, `BOOKING_DETAIL`, `CANCEL_PREVIEW`; `/confirmations` | Nhãn `Yêu cầu: …` (như cũ) | `PersonalBookingFlows.commit` |
| Đường nội bộ không có ingress công khai (`turn`, `turnVietnamese*`, `turnOwnedVietnameseWithContext`; dùng cho test/eval) | Nhãn (như cũ) | Không có route HTTP nào gọi |

Lượt gõ tay vào "luồng cá nhân": gõ "đơn của tôi", "hủy đơn" không bao giờ gọi `PersonalBookingFlows`. Câu gõ luôn đi
`turnOwnedMessage`; câu xin thao tác cá nhân bị từ chối (`UNSUPPORTED`) và gợi ý nút `MY_BOOKINGS`. Vì vậy mọi lời gọi
`PersonalBookingFlows.commit(…)` (7 chỗ: danh sách, chi tiết, xem trước hủy, xác nhận hủy, kể cả nhánh lỗi) đều là lượt
nút và giữ nhãn; lượt gõ xin thao tác cá nhân lưu câu đã che như mọi lượt gõ khác. File này không cần sửa.

Mọi lượt gõ tay có commit đi qua đúng một chỗ ghi dòng `USER`, `buildNextState`, nên cùng một quy tắc áp cho: trả lời có
dữ liệu, hỏi lại (clarification, `NEED_*`, `SELECTION_REQUIRED`), từ chối (`UNSUPPORTED`, `UNVERIFIED_CLAIM`), lỗi phụ
thuộc (`READ_UNAVAILABLE`, timeout), `contextReset`. Lượt không commit thì không lưu gì, như cũ:

- `EarlyAnswer` (NLU/tiêu chí không hợp lệ) trả về trước khi dựng state.
- 409 `STALE_REVISION`/`SESSION_BUSY`: không có lease, không commit.
- Superseded: `lease.commit(next, cancelled)` bị store từ chối dưới monitor commit (bộ nhớ và Lua Redis), câu đã che của
  lượt đó bị bỏ cùng `next`; không có câu "mồ côi".
- `TurnBudget.Stop`, `ProviderException`, `IllegalArgumentException`: không commit.

Giữ nguyên: 8 dòng, TTL 30 phút trượt, 10/1000 hội thoại, 4096 byte/tin, `MAX_STATE_BYTES`; `DELETE` và hết hạn xóa luôn
lịch sử; API không đổi (field `history` chỉ ở `GET`, cùng shape). Không đổi schema/DB, không thêm dependency, không sửa
`PiiRedactor`, không mở rộng regex trong `nlu/`.

## 2. Nơi che và nơi câu gốc tồn tại

- **Che ở điểm vào**: `turnOwnedMessage` tính `typed = PiiRedactor.redact(message)` trước khi bắt đầu lượt, rồi truyền
  `typed` qua `tracedTurn` → `runTurn` → `buildNextState`. State chỉ nhận `typed`. Vì vậy store bộ nhớ, Redis và mọi đường
  commit giữ cùng một bản đã che; không phụ thuộc `request.message()` (bị thay bằng nhãn nội bộ "Yêu cầu READ tiếng Việt"
  trong `contextNlu`/`uiSelection`/`uiRead`).
- **Lớp phòng thủ thứ hai giữ nguyên**: `RedisConversationStore.storable` che lại trước khi ghi Redis;
  `PublicAgentView.withHistory` che lại khi dựng `history`. Che là idempotent nên bản đã che không đổi.
- **Câu gốc chưa che** chỉ ở trong bộ nhớ của lượt: tham số `message` của request (đầu vào NLU như trước) và biến cục bộ.
  Không ghi Redis, log, metric, trace hay exception message: `Request.toString`, `ConversationState.toString`,
  `Message.toString`, `HistoryEntry.toString` không in text (không đổi); log của lượt chỉ có category; span `agent.turn`
  không gắn text.
- **Response**: câu đã che chỉ xuất hiện ở `history` của `GET /{id}` cho chủ hội thoại. `/messages`, `/reads`,
  `/selections`, `/confirmations`, `CREATED` không có field `history`, và không response nào có câu gốc.
- `PiiRedactor` chỉ che SĐT và e-mail. Chữ khác người dùng gõ được lưu nguyên (xem mục 8).

## 3. Đầu vào model/NLU không đổi

Bằng chứng từ code (không có kết quả eval HYBRID mới nào được coi là bằng chứng ở đợt này):

- `recentMessages` chỉ được đọc ở: `executeReads` (chép lịch sử cũ, thêm dòng tạm), `buildNextState` (ghi dòng `USER`,
  thêm câu trả lời), `PersonalBookingFlows.commit`, các chỗ chép nguyên state (`selectTarget`, `confirmCriteria`,
  `ConversationCommitRules`), codec/Redis store và `PublicAgentView.withHistory`. `ReadOutcome.history()` chỉ đi vào
  `buildNextState`.
- Package `model` không tham chiếu `ConversationState`. Trong `nlu`, chỉ `VietnameseContextResolver.resolve` nhận state và
  chỉ đọc `criteria()` và `pendingClarification()`.
- `HybridExtraction` gửi model đúng `utterance` (câu hiện tại, đã che) và giá trị tiêu chí hiện tại; `CatalogChoice` gửi
  cụm loại hình/tiện ích: không lịch sử, không danh tính (không đổi).
- Thay đổi chỉ thêm một tham số `typed` dùng ở `buildNextState`; `Request`, `resolveNlu`, `applyCriteria`, `executeReads`
  nhận đúng dữ liệu như trước.

## 4. Test đã sửa có chủ đích

| Test | Assert cũ | Assert mới |
| --- | --- | --- |
| `AgentApiConversationHistoryTest.afterTwoTurnsTheOwnerGetsFourLinesInOrderWithRoles` | Dòng `USER` bắt đầu bằng `Yêu cầu READ: `; response không chứa câu gõ | Dòng `USER` đúng câu đã gõ; response không có nhãn `Yêu cầu READ` |
| `…moreThanFourTurnsKeepOnlyTheLastEightLines` | Chỉ kiểm 8 dòng và thứ tự role | Thêm: 4 dòng `USER` là đúng câu lượt 2→5, theo thứ tự |
| `…phoneNumbersAndEmailAddressesComeBackMasked` → `aTypedSentenceComesBackMaskedAndTheRawNumberAndAddressAreNowhere` | Dòng `USER` là nhãn; số và e-mail không có vì câu không được lưu | Câu của prompt ("Tìm khách sạn Đà Lạt cho 2 người, gọi 0911111111 hoặc a@example.invalid") trở lại đúng `… gọi [SĐT] hoặc [EMAIL]`; số/e-mail gốc không có trong `/messages`, `GET`, state trong store, bản encode Redis của state, log; `ConversationState.toString` không in câu |
| `AgentApiPersonalBookingsTest` (mới) `aTypedPersonalRequestKeepsItsMaskedSentenceAndTheButtonKeepsItsLabel` | — | Gõ "Hủy đơn đặt phòng của tôi, số 0933333333" → `UNSUPPORTED`, dòng `USER` = câu đã che; bấm `MY_BOOKINGS` → `Yêu cầu: Đơn của tôi` |
| `AgentApiConversationHistoryTest` (mới) `aButtonTurnKeepsItsLabelNextToTheTypedSentence` | — | Câu gõ lưu câu; `/reads CANCELLATION_POLICY` và `/selections` lưu `Yêu cầu READ: …` |
| `AgentApiConversationHistoryTest` (mới) `aRejectedTurnAddsNoLine` | — | 409 `STALE_REVISION` với câu có số: lịch sử vẫn 2 dòng, không có câu/số/`[SĐT]` ở `GET` và state |
| `OrderedIngressTest` (2 ca superseded; chạy cho bộ nhớ, emulator Redis và Redis thật opt-in) | Kiểm revision/tiêu chí | Thêm: dòng `USER` duy nhất là câu của lượt thắng ("…Nha Trang"); không có câu "Đà Lạt" của lượt bị thay |
| `RedisConversationStoreOfflineTest.worstCase` (đo trần state) | Dòng `USER` là nhãn ngắn | Dòng `USER` là câu 4096 byte gồm ký tự JSON phải escape (trường hợp xấu nhất) |

Giữ nguyên vì đã đúng với quyết định mới: `ConversationStoreContract.theGetHistoryIsTheSameMaskedBoundedListInEveryStore`
(đã lưu một câu có SĐT/e-mail và kiểm `GET` trả bản che giống nhau ở bộ nhớ, emulator và Redis thật),
`RedisConversationStoreOfflineTest.phoneNumbersAndEmailsAreMaskedBeforeTheyReachRedis`, `ConversationStateFixtures`
(dữ liệu mẫu dùng nhãn, vẫn là dạng hợp lệ), `AgentApiPersonalBookingsTest.theGetHistoryOfPersonalCommandsIsTheirFixedLabels…`
và `OrchestrationTest.noRawUserProseIsPersistedAndMetricsContainOnlyBoundedTags` (đường nội bộ `turn`, không phải lượt gõ
công khai, vẫn lưu nhãn).

Bộ dữ liệu frozen (eval, public API v4/v5, supported60…): không sửa, không tạo phiên bản mới. Không bộ nào kiểm nhãn
trong state hay `history`: v5 chạy lại trong `clean verify` (`PublicAgentApiAcceptanceTest`) và vẫn qua.

## 5. Frontend: không sửa

`AgentSession.restore()`/`historyEntry` chỉ đổi đúng dạng `Yêu cầu READ: <INTENT>` thành nhãn tiếng Việt; dòng khác giữ
nguyên chữ. `AgentChat` hiện mỗi dòng trong `<p className="whitespace-pre-wrap break-words">{entry.text}</p>`: text thuần
(React escape, không render HTML), giữ xuống dòng, câu dài tự xuống dòng không vỡ khung. Test hiện có đã phủ:
`tests/agent-history-lazy-create.test.mjs` (dòng không phải nhãn đi qua nguyên văn, kể cả `<img …>`; `Yêu cầu READ: SEARCH thêm`
giữ nguyên; kiểm dạng payload), Playwright `tests/browser/agent-chat.spec.ts` (intercept) hiện lịch sử sau F5. `[SĐT]`/`[EMAIL]`
hiện nguyên chữ. Không làm phần hiện dấu che thành chữ nghiêng (mục 8). Lưu ý: chú thích của `historyEntry` ("The server never
stores the user's prose") nay đã cũ; chỉ là chú thích, không đổi hành vi.

## 6. Kiểm chứng

### 6.1 Unit / build (không có frontend vì không sửa)

| Lệnh | Mốc sau 9B (đo lại hôm nay) | Sau 9C |
| --- | --- | --- |
| `mvn -B -ntp -pl ai-agent-service,ai-agent-eval,api-gateway -am clean verify` | BUILD SUCCESS | BUILD SUCCESS |
| · api-gateway | 35 chạy, 0 lỗi, 0 bỏ qua | 35 chạy, 0 lỗi, 0 bỏ qua |
| · ai-agent-service | 1289 chạy, 0 lỗi, 49 bỏ qua | 1292 chạy, 0 lỗi, 49 bỏ qua (+3 test mới, 1 test đổi tên) |
| · ai-agent-eval | 646 chạy, 0 lỗi, 1 bỏ qua | 646 chạy, 0 lỗi, 1 bỏ qua |
| Redis thật opt-in (`RealRedisConversationStoreContractTest`, `OrderedIngressRealRedisTest`, `AgentRedisContractIntegrationTest`; container `redis:7-alpine` tạm, `127.0.0.1:16390`, đã dừng, 0 key sót) | 45/45 (9B) | 45/45 |
| Kích thước state lớn nhất (`theLargestStateWithinTheCurrentBoundsFitsBelowTheCeiling`) | 373 814 byte (dòng `USER` là nhãn) | 406 490 byte với 4 dòng `USER` 4096 byte toàn ký tự phải escape; trần 1 048 576 byte (khoảng 2,6 lần). Không cắt câu |

Bỏ qua 49 ở agent là các bộ opt-in (Redis thật, PostgreSQL, HYBRID live…) như mốc; 1 bỏ qua ở eval như mốc. Không chạy
eval HYBRID/Gemini (không cần: đầu vào model không đổi, mục 3).

### 6.2 Supabase thật (chế độ đơn giản, không intercept)

Chuẩn bị: bản sao `docker/.env` git-ignored trong worktree, junction `checkinn-worktrees\checkinn-frontend` →
`checkinn-worktrees\phase9-frontend` (tree trùng `origin/main` của frontend sau khi merge #44), WARP tắt (đã kiểm), chỉ
một stack (`docker/stack.ps1 -Environment Supabase`, Validate/Build/Up), `GEMINI_API_KEY` bị xóa khỏi tiến trình chạy
stack nên agent chạy DETERMINISTIC (container không có biến này). Trước khi chạy: Redis 2 key auth có từ trước, 0 key
agent; Mailpit 0. Hai tài khoản CUSTOMER tổng hợp `phase9c-…@example.invalid`, OTP qua Mailpit, mật khẩu ngẫu nhiên lưu
trong fixture riêng tư ngoài repo. Lần đăng ký đầu trả 503 (Gateway chưa có route tới auth qua Eureka), như 9B; chờ rồi
chạy lại.

| Ca | Kết quả |
| --- | --- |
| 1. Chuỗi lượt qua API (Gateway): gõ "Tìm khách sạn ở Đà Lạt cuối tuần này", gõ câu có `0911111111` và e-mail `@example.invalid`, bấm `MY_BOOKINGS` (`/reads`), rồi `GET` | `GET` trả 6 dòng đúng thứ tự: "Tìm khách sạn ở Đà Lạt cuối tuần này", câu trả lời 1, "Cho 2 người lớn, gọi mình qua [SĐT] hoặc [EMAIL] nhé", câu trả lời 2, "Yêu cầu: Đơn của tôi", câu trả lời 3; các dòng trợ lý khớp đúng câu đã trả. Response `/messages` và `GET` không có số/e-mail gốc. (Hai câu gõ trả `NLU_CLARIFICATION` vì chế độ DETERMINISTIC cần ngày cụ thể: đúng hành vi hiện có, không liên quan 9C) |
| 1b. Trình duyệt thật (frontend build từ `origin/main`), tài khoản 1: gõ "Tìm khách sạn ở Đà Lạt cuối tuần này", gõ câu có `0911111111` và e-mail `@example.invalid`, bấm nút "Đơn của tôi", rồi **F5** | Sau F5 (`navigation.type = reload`): chỉ một `GET /{id}` (kèm preflight `OPTIONS`), không `POST`. Mở widget hiện lại đúng: "Tìm khách sạn ở Đà Lạt cuối tuần này", câu trả lời 1, "Cho 2 người lớn, gọi mình qua [SĐT] hoặc [EMAIL] nhé", câu trả lời 2, "Yêu cầu: Đơn của tôi", "Tài khoản của bạn chưa có đơn đặt phòng khách sạn nào.", rồi dòng phân cách. `sessionStorage` chỉ có khóa `checkinn.agent.conversation`; `sessionStorage` + `localStorage` + cookie: 0 số/e-mail gốc, 0 `[SĐT]`, 0 câu chat; `sessionStorage` + cookie: 0 `Bearer `/`eyJ` |
| 2. Quét (sau ca 1 và sau ca 1b) | Redis (3 key `agent:conversation:*` mỗi lần): 0 số gốc, 0 e-mail gốc, 0 `Bearer `, 0 `eyJ`, 0 token; có `[SĐT]`. Log agent: 0 số, 0 e-mail, 0 token/`eyJ`/`Bearer `, 0 câu người dùng, 0 `[SĐT]` |
| 3. Tài khoản thứ hai `GET` hội thoại đó (của ca 1 và của ca 1b) | 404, body không có `history` hay chữ của hội thoại |
| 4. "Cuộc trò chuyện mới" (`DELETE`; ca 1 qua API, ca 1b bấm nút trên trình duyệt) | 204 (trình duyệt vẫn ghi nhãn `net::ERR_ABORTED` như giai đoạn 9); khung trống, `sessionStorage` trống; Redis 0 key agent sau đó |
| 5. `docker/agent-smoke.py --phase9 --fixture … --fixture2 …` | 22 PASS, 0 FAIL (ca mới `phase9c: the USER line is the typed sentence, phone and e-mail masked`); dọn 11 hội thoại, 0 sót |

## 7. Dữ liệu test và bằng chứng đã xóa

Trước khi chạy: Redis 2 key auth có từ trước (`auth:refresh`, `auth:refresh-family`), 0 key agent; Mailpit 0.

| Nơi | Đã tạo | Đã xóa / quét lại |
| --- | --- | --- |
| User DB | 2 tài khoản tổng hợp `phase9c-…@example.invalid` | Sao lưu riêng tư trước (đã hủy). Một transaction với role migrator, kiểm số dòng từng bảng trước khi commit: `user_profiles` 2, `otps` 2, `otp_issue_log` 2, `users` 2, 5 bảng còn lại (`loyalty_commands`, `loyalty_points`, `points_reservations`, `points_transactions`, `otp_failure_log`) 0 → quét lại 0 ở cả 9 bảng; không còn tài khoản `phase9c-%`. Lần đăng ký trả 503 không tạo gì |
| Redis agent | Hội thoại của smoke, ca 1 và ca 1b | Đóng bằng `DELETE` → 0 key |
| Redis auth | 15 key refresh/family của 2 tài khoản | Xóa đúng 15 key chứa ID của 2 tài khoản; 2 key có từ trước giữ nguyên; 1 key thu hồi token do đăng xuất trình duyệt để tự hết hạn (TTL khoảng 12 phút); 2 key giới hạn tốc độ đăng nhập theo IP tự hết hạn sau vài giây |
| Mailpit | Thư OTP của 2 lần đăng ký | Xóa hết → 0 (trước đợt là 0) |
| Trình duyệt | Phiên tài khoản 1 | Đã đăng xuất; `sessionStorage`, `localStorage`, cookie của trang trống |
| Tạm thời | `docker/.env` trong worktree, junction `checkinn-worktrees\checkinn-frontend`, fixture/sao lưu riêng tư ngoài repo | Đã xóa (không đụng thư mục đích của junction). Stack `Down` không xóa volume |
| Worktree cũ | — | `phase9-conversations`, `phase9-frontend`: `git status` sạch, nhánh đã merge (#66, #44) → `git worktree remove` (không force); nhánh local giữ nguyên |

## 8. Cần người dùng quyết định

1. **Chữ khác ngoài SĐT/e-mail được lưu nguyên.** `PiiRedactor` chỉ che SĐT và e-mail (không được sửa ở đợt này). Nếu người
   dùng gõ mật khẩu, mã OTP, số thẻ hay token vào ô chat, câu đó (kể cả khi bị từ chối `UNSUPPORTED`) nay nằm trong state
   Redis tối đa 30 phút và hiện lại cho chính chủ qua `GET`. Trước 9C, state chỉ có nhãn nên không có rủi ro này. Lựa chọn:
   giữ như hiện tại; hoặc lượt bị bộ lọc bảo mật từ chối (`VietnameseSecurityPreflight.refused`, ví dụ chứa "mật khẩu",
   "token") lưu nhãn thay vì câu; hoặc thêm mẫu che (cần sửa `PiiRedactor`, ngoài phạm vi đợt này).
2. **Hiện dấu che dễ đọc hơn ở frontend** (không làm): `[SĐT]`/`[EMAIL]` hiện nguyên chữ. Nếu muốn hiện "(số điện thoại
   đã ẩn)" / "(email đã ẩn)" in nghiêng, và sửa chú thích cũ của `historyEntry`, cần một PR frontend nhỏ.
3. Đường nội bộ `turnOwnedVietnameseWithContext` (không có route HTTP) vẫn lưu nhãn; nếu sau này mở route cho nó thì phải
   quyết lại.
