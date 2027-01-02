# AI agent giai đoạn 8 — đơn của tôi, hủy có xác nhận, chuyển sang trang đặt phòng (v1)

Ngày: 14/12/2026. Nhánh backend `feat/ai-agent-booking-write`, frontend `feat/agent-booking-write`.

Từ 01/01/2027 agent đặt được phòng sau khi khách xác nhận trên thẻ: xem [AI_AGENT_CREATE_BOOKING_V1.md](AI_AGENT_CREATE_BOOKING_V1.md).

Phạm vi: chỉ đơn đặt phòng standalone (`/api/bookings`). Agent **không tự đặt phòng, không giữ phòng, không thanh toán, không
hoàn tiền**. Ghi duy nhất agent làm được là hủy một đơn của chính người dùng, và chỉ khi người dùng bấm "Xác nhận hủy" trên thẻ
xác nhận do server cấp. "Đặt phòng này" chỉ mở trang `/booking` có sẵn; người dùng tự đặt và thanh toán trên web như trước.
Đơn thuộc chuyến đi (orders/trips) ngoài phạm vi.

## 1. API mới

### 1.1 booking-service: xem trước hủy đơn

`GET /api/bookings/{id}/cancellation-preview` (qua gateway, cùng tiền tố `/api/bookings/**`).

- Quyền: đúng `@bookingAccess.canCancel` của `DELETE /api/bookings/{id}` (chủ đơn hoặc ADMIN); 401/403/404 như `DELETE`.
- Chỉ đọc, `Cache-Control: no-store`. Không đổi schema/migration.
- Thân trả về (`CancellationPreview`): `bookingId`, `outcome`, `reasonCode`, `refundAmount`, `currency`, `freeCancellationUntil`,
  `checkInAt`, `policyVersion`, `pointsReversal`, `evaluatedAt`.

| `outcome` | Ý nghĩa | `refundAmount` |
| --- | --- | --- |
| `CANCELLABLE_NO_CHARGE` | Đơn chưa thanh toán, trước giờ nhận phòng: hủy không mất phí, không có tiền hoàn | `null` |
| `CANCELLABLE_FULL_REFUND_REQUEST` | Đã thanh toán, còn trong hạn miễn phí 24h: hủy tạo **yêu cầu hoàn** toàn bộ, chờ ADMIN | số tiền payment, `VND` |
| `REVIEW_REQUIRED` | Quá hạn 24h / thiếu snapshot chính sách / tới giờ nhận phòng: cần duyệt, không tự hủy | `null` |
| `NOT_CANCELLABLE` | Đã nhận/trả phòng, no-show… | `null` |
| `ALREADY_CANCELLED` | Đã hủy | `null` |
| `RECONCILIATION_REQUIRED` | `reasonCode` `PAYMENT_NEEDS_RECONCILIATION` hoặc `MISSING_INVENTORY_RESERVATION` | `null` |
| `ORDER_BACKED` | Đơn thuộc order/chuyến đi, ngoài phạm vi | `null` |

### 1.2 ai-agent-service: lệnh cá nhân

| Lệnh | Đường | Ghi chú |
| --- | --- | --- |
| `MY_BOOKINGS` | `POST /api/agent/conversations/{id}/reads` | thẻ đơn standalone của người gọi, mỗi thẻ có `reference` `ref_…` |
| `BOOKING_DETAIL` | `/reads` + `reference` | một thẻ đơn |
| `CANCEL_PREVIEW` | `/reads` + `reference` | gọi preview; `CANCELLABLE_*` thì có `pendingWrite` (thẻ xác nhận, `confirmationId` `cf_…`) |
| `CANCEL_BOOKING` | `POST …/confirmations` `{"expectedRevision","confirmationType":"CANCEL_BOOKING","confirmationId"}` | xem trước lại rồi mới `DELETE`; trả `writeResult` |

Thẻ phòng trống (A05) có thêm `bookingLink` `{path:"/booking", params:{hotelId, hotelName, roomId, roomName, roomPrice, checkIn,
checkOut, adults, children, rooms, quantity}}` khi đủ điều kiện (mục 5).

Cờ `CHECKINN_AGENT_WRITE_ENABLED` (mặc định `false`; `true` trong `docker/docker-compose.yml` dev và `run-hybrid-dev.ps1`). Tắt cờ:
`MY_BOOKINGS`/`BOOKING_DETAIL` vẫn đọc được nhưng thẻ không có hành động hủy, `CANCEL_PREVIEW` và `CANCEL_BOOKING` trả 403
`WRITE_DISABLED`, không có `bookingLink`.

Lỗi mới: `WRITE_DISABLED` (403), `UNAUTHENTICATED` (401, JWT hết hạn/thu hồi ở booking-service — không trả danh sách rỗng giả),
`CONFIRMATION_NOT_ADMITTED` (409), `SELECTION_NOT_ADMITTED` (409, `reference` không thuộc hội thoại/hết hạn). Lỗi phụ thuộc
(timeout/5xx của booking-service) trả câu "chưa xem được…", không bao giờ "đã hủy" hay "hoàn 0đ".

## 2. Thay đổi booking-service và bằng chứng `DELETE` không đổi

- Tách phần quyết định hủy thuần (không ghi, không gọi dịch vụ khác) từ `cancelBookingInternal` thành `CancellationDecision`
  (`CancellationPolicy.decide`). `DELETE` và preview cùng gọi một hàm, nên preview luôn nói đúng điều `DELETE` sẽ làm tại thời điểm đó.
- `DELETE` giữ nguyên mọi nhánh, mã trạng thái và câu thông báo (409/400/503).
- Bằng chứng (unit, `CancellationPreviewTest`, 26 ca):
  - `previewAgreesWithWhatDeleteDoes` (tham số hóa): với từng tình huống, outcome của preview khớp kết quả thực của `DELETE`
    trên cùng dữ liệu.
  - `deleteKeepsItsExactConflictMessages`: các câu 409 của `DELETE` giữ nguyên văn.
  - `previewNeverWritesOrCallsAnotherService`: preview không `save`, không gọi hotel/user/outbox.
  - Biên thời gian: thanh toán đúng hạn chót → `CANCELLABLE_FULL_REFUND_REQUEST`; trễ 1 giây → `REVIEW_REQUIRED`; chưa thanh toán
    lúc tới giờ nhận phòng → `REVIEW_REQUIRED`; `refundAmount` lấy từ biên nhận đã áp dụng, không lấy bản trùng chưa áp dụng.
- `AgentWriteContractTest` (MockMvc): preview đọc được bởi chủ đơn và ADMIN, 404 envelope cho đơn không có, không bao giờ gọi
  `cancelBooking`.
- Kiểm thật trên Supabase (mục 7): hủy qua agent cho kết quả giống hủy qua web cùng loại đơn (đơn A qua agent và đơn C qua web,
  cả hai chưa thanh toán: CANCELLED, hold `V1_RELEASED`).

## 3. JWT theo request — không lưu token

- `UserBearer` lấy `Authorization: Bearer …` của **request HTTP hiện tại** ở controller và truyền tham số xuống
  `GatewayPersonalBookings` cho đúng một lần gọi (list, detail, preview, cancel). Không có trường, cache, ThreadLocal hay
  thuộc tính trace chứa token. `toString()` của `UserBearer` che giá trị.
- Công cụ READ công khai A01–A10 vẫn gọi ẩn danh (không gắn token). Agent không gửi header user/role tự đặt.
- `ConversationState`/`PersonalState` chỉ lưu `bookingId` nội bộ, revision, hạn và receipt; codec không có chỗ cho credential.
- Bằng chứng:
  - `AgentApiPersonalBookingsTest.assertNoCredentialStored`: sau từng luồng, state đã mã hóa, toàn bộ log bắt được
    (`CapturedOutput`) không chứa token đã cấp, không có `Bearer`, không có `eyJ`.
  - `PersonalStateTest.personalStateRoundTripsThroughTheCodecWithoutACredential`.
  - Supabase thật: sau các lượt MY_BOOKINGS/DETAIL/CANCEL_PREVIEW/CANCEL_BOOKING, quét 17 khóa `agent:conversation:*` trong Redis
    và log container agent: 0 lần xuất hiện token, `Bearer ` hoặc `eyJ`.

## 4. Thẻ xác nhận và idempotency

- `reference` (`ref_` + 32 ký tự) gắn với hội thoại, hết hạn 10 phút; mã đơn thật không ra khỏi server. Reference của hội thoại khác
  hoặc hết hạn → 409 `SELECTION_NOT_ADMITTED`.
- `pendingWrite` chỉ có với `CANCELLABLE_*`; `confirmationId` (`cf_` + 22 ký tự) dùng một lần, hết hạn 5 phút, chỉ đúng ở revision
  đã cấp. Lượt mới hơn (gửi chat, đọc khác) làm thẻ cũ hết hiệu lực → 409 `CONFIRMATION_NOT_ADMITTED`; xem trước lại thì có thẻ mới.
- Khi bấm "Xác nhận hủy": agent xem trước lại; nếu outcome/số tiền đổi so với thẻ thì **không hủy**, cấp thẻ mới với số mới.
- `DELETE` timeout/503: không gửi lại; agent đọc lại đơn (P02) và báo "đã hủy" hoặc "chưa rõ, kiểm tra lại".
- Bấm lại cùng `confirmationId`: trả kết quả đã ghi (`replayed=true`), không gọi `DELETE` lần hai (receipt giới hạn 16).
- Chỉ `PersonalBookingFlows` gọi `bookings.cancel(`; gói `nlu`/`model` không nhắc tới ký hiệu cá nhân/ghi (test cấu trúc
  `nluAndModelCodeCannotReachPersonalCommands`); mọi `Intent` câu hỏi đều map sang `ReadType` không cá nhân. Preflight không đổi
  (không mở rộng regex trong `nlu/`) và vẫn chặn "đặt/hủy phòng/thanh toán"; câu bị chặn chỉ gợi ý nút `MY_BOOKINGS`.
- Frontend: nút xác nhận bị khóa khi đang gửi; không tự gửi lại lệnh ghi; kết quả không rõ → tải lại hội thoại bằng `GET` và hiện
  câu "chưa rõ", không gửi lại.

## 5. Link "Đặt phòng này" và kiểm giá phía server

**Kết luận: booking-service có kiểm giá và tính lại tổng phía server**, nên link được dựng:

- `BookingService.validateCatalogOffer`: đọc phòng/khách sạn từ hotel-service; từ chối nếu phòng không thuộc khách sạn, không
  active/approved, thiếu giá, không đủ số phòng/sức chứa, hoặc `unitPrice` khác `basePrice` của catalog ("Room price has changed;
  refresh the offer before booking").
- Dòng đơn và tổng tiền tính từ `catalogRoom.basePrice()` × số phòng × số đêm, không dùng số client gửi.

Server chỉ dựng `bookingLink` khi: câu trả lời GROUNDED có fact A05 `available=true` ở revision tiêu chí hiện hành; ngày nhận/trả
phòng đã được người dùng xác nhận và trùng A05; người lớn/trẻ em/số phòng đã xác nhận và số phòng = `quantity` của A05; tên phòng,
khách sạn và giá cơ sở lấy từ evidence A04 của phòng **hoặc mục của phòng trong A03** (cùng một projection catalog công khai) ở cùng
revision; tên khách sạn từ A02 hoặc result set. `roomPrice` là giá cơ sở đúng như đọc (không làm tròn/đổi đơn vị). Thiếu một điều
kiện → không có link, UI không hiện nút. Agent không bao giờ gọi `POST /api/bookings`.

Lần chạy Supabase phát hiện: người dùng đi theo đường "Xem phòng → Chọn phòng → Kiểm tra còn phòng" (không mở "Chi tiết phòng")
không có link vì bản đầu chỉ nhận A04. Đã sửa để nhận cả mục A03 (commit `b82e344`, test
`roomChosenFromTheListGetsTheBookingLinkWithoutRoomDetail` thất bại trước khi sửa và qua sau khi sửa).

## 6. Frontend

- `lib/api/agent.ts`: kiểu thẻ đơn, `pendingWrite`, `writeResult`, `bookingLink`, body `CANCEL_BOOKING`; kiểm hình dạng chặt
  (`ref_…`, `cf_…`, ngày, số tiền chỉ khi `CANCELLABLE_FULL_REFUND_REQUEST` + `VND`, link chỉ `/booking` với đúng 11 tham số).
- `lib/agent-session.ts`: nút "Đơn của tôi", "Chi tiết đơn", "Hủy đơn này", "Xác nhận hủy"; `WRITE_DISABLED` không phải lỗi
  kết thúc; 401 → luồng refresh hiện có, refresh thất bại → đăng xuất, chat đóng.
- `components/AgentChat.tsx`: thẻ đơn, thẻ xác nhận (số tiền hoàn, hạn hủy miễn phí, "Hoàn tiền do quản trị viên xử lý sau khi
  hủy"), "Đặt phòng này" (`next/link`, cùng tab), người chưa đăng nhập có link đăng nhập `/?login=1`.
- Web: hộp "Hủy đặt phòng?" ở lịch sử/chi tiết đơn gọi preview khi mở; đang tải hoặc outcome không hủy được thì khóa nút; preview
  lỗi thì vẫn cho hủy kèm ghi chú "Chưa xem trước được số tiền hoàn…".

## 7. Bảng kiểm chứng

### 7.1 Unit / MockMvc (backend)

| Lệnh | Mốc bước 0 | Sau thay đổi |
| --- | --- | --- |
| `mvn -pl booking-service,ai-agent-service,ai-agent-eval -am clean verify` | booking 506 (0 lỗi, 8 bỏ qua); agent 1234 (0/42); eval 646 (0/1) | booking 533 (0/8); agent 1254 (0/42) trước hai sửa lỗi, 1256 (0/42) sau sửa; eval 646 (0/1) |
| `mvn -pl api-gateway -Dtest=AgentRouteContractTest test` | — | 6/6 |

Các ca bắt buộc nằm trong `AgentApiPersonalBookingsTest` (15), `AgentApiPersonalWriteDisabledTest` (1), `PersonalStateTest` (6):
token không ở state/log; ghi khi cờ tắt; confirmation hết hạn/sai revision/dùng lại/của hội thoại khác; preview đổi giữa thẻ và
xác nhận; `DELETE` timeout không gửi lại và đối soát bằng P02; reference vẫn dùng được sau một lượt chat; chữ chat không bao giờ tới
lệnh cá nhân/ghi; preflight chặn câu chữ; model không tạo được `CANCEL_BOOKING`. Ca quá hạn/cần duyệt/cần đối soát chỉ test unit.

### 7.2 Frontend (Node + Playwright intercept)

| Lệnh | Mốc bước 0 | Sau thay đổi |
| --- | --- | --- |
| `npm run lint` | 0 lỗi, 147 cảnh báo | 0 lỗi, 147 cảnh báo |
| `npx tsc --noEmit --incremental false` | sạch | sạch |
| `npm run test:regression` | 405/405 | 416/416 (thêm `agent-booking-write` 8, `cancellation-preview` 3) |
| `npm run build` | — | thành công |
| `npx playwright test --config=playwright.agent.config.ts` (**intercept**) | — | 18/18 |
| `npm run test:browser` (**intercept**, gồm `stay-lifecycle.spec.ts` có ca hộp hủy mới) | — | 165 qua, 1 lỗi `auth-session.spec.ts:88` (race làm mới token, không liên quan); chạy lại `auth-session.spec.ts` 14/14 qua |

Các ca Playwright ở đây chặn mọi lời gọi backend bằng dữ liệu tổng hợp: không phải bằng chứng full-stack.

### 7.3 Supabase thật (chế độ đơn giản, 14/12/2026)

Chạy từ worktree backend, `stack.ps1 -Environment Supabase` `Validate` → `Build` → `Up` (profile `web` có trong phạm vi Full; image
frontend build qua junction tới worktree frontend). Cloudflare WARP tắt; chỉ một stack chạy. Dữ liệu tổng hợp qua API: OWNER,
CUSTOMER và CUSTOMER2 `@example.invalid` (OTP qua Mailpit), ADMIN dev để duyệt; 1 khách sạn tổng hợp ở Đà Lạt + 1 loại phòng
(giá cơ sở 800.000 VND, 3 phòng, tồn kho được duyệt). Agent chạy `AGENT_PROVIDER=GEMINI` như compose; mọi câu đều đủ regex hoặc bị
preflight chặn.

| Ca | Kết quả |
| --- | --- |
| **Đơn A** (trả tại khách sạn, nhận phòng 28/12/2026): `MY_BOOKINGS` có thẻ với DETAIL + CANCEL, `BOOKING_DETAIL` | PASS |
| A: `CANCEL_PREVIEW` → `CANCELLABLE_NO_CHARGE`, có thẻ xác nhận | PASS |
| A: tài khoản khác đọc hội thoại / xác nhận trong hội thoại → 404; dùng `reference`/`confirmationId` trong hội thoại của mình → 409 `SELECTION_NOT_ADMITTED` / `CONFIRMATION_NOT_ADMITTED` | PASS |
| A: câu chữ "Hủy đơn đặt phòng của tôi" → `UNSUPPORTED`, gợi ý `MY_BOOKINGS`, không hủy | PASS |
| A: thẻ cũ sau lượt mới → 409; xem trước lại → thẻ mới | PASS (lần đầu FAIL, xem 7.5) |
| A: "Xác nhận hủy" → `CANCELLED`, `refundRequested=false`; bấm lại → `replayed=true`, không `DELETE` lần 2; thẻ đơn CANCELLED không còn CANCEL | PASS |
| A: trạng thái đơn qua API | `CANCELLED`, hold `V1_RELEASED`, `paidAmount` 0 |
| **Đơn B** — trình duyệt thật (Edge headless, **không intercept**): chat "Tìm khách sạn ở Đà Lạt từ 31/12/2026 đến 2/1/2027, 2 người lớn, 0 trẻ em, 1 phòng" → chọn khách sạn → "Xem phòng" → chọn phòng → "Kiểm tra còn phòng" → nút "Đặt phòng này" | PASS (lần đầu không có nút, xem 7.5) |
| B: link mở `/booking` đúng tham số (ngày, 2 người lớn, 0 trẻ em, 1 phòng, `roomPrice=800000`, tên phòng); trang hiện 800.000 VND/đêm, tổng 1.600.000 VND | PASS |
| B: đặt trên web, chọn VNPay, `VNPAY_PAY_URL` là host `sandbox.vnpayment.vn` (đã kiểm trước), cổng hiện "Chọn phương thức thanh toán (Test)" | PASS |
| B: thanh toán bằng thẻ demo NCB của VNPay sandbox → VNPay chuyển về `/booking/payment/return`, mã phản hồi `00`, trang "Thanh toán VNPay thành công. Đơn đặt phòng đã được xác nhận." | PASS |
| B: kiểm qua API | đơn `CONFIRMED`, `paidAmount` 1.600.000, payment VNPAY `COMPLETED` 1.600.000, `paidReservationStatus` `V1_CONFIRMED` |
| B: `CANCEL_PREVIEW` → `CANCELLABLE_FULL_REFUND_REQUEST`, `refundAmount` 1.600.000 = số tiền payment, thẻ xác nhận đúng số tiền | PASS |
| B: các ca cách ly/preflight/thẻ cũ/bấm lại như đơn A | PASS |
| B: "Xác nhận hủy" → `CANCELLED`, `refundRequested=true` | PASS |
| B: yêu cầu hoàn | `REQUESTED`, 1.600.000, lý do `BOOKING_CANCELLED_STANDARD_24H`, **không** duyệt/thực hiện; agent không gọi API refund/ADMIN/VNPay |
| B: loyalty | điểm khách 0 trước và sau; preview `pointsReversal=false` (điểm chỉ cộng ở bước sau của vòng đời lưu trú) nên không có gì để đảo; hold `V1_RELEASED` |
| **Đơn C** (trả tại khách sạn) hủy trên web (trang chi tiết đơn, trình duyệt thật): hộp "Hủy đặt phòng?" hiện "Đơn chưa thanh toán: hủy không mất phí và không phát sinh hoàn tiền." và "Hạn hủy miễn phí: trước 14:00 04/01/2027.", nút xác nhận bật | PASS |
| C: sau khi hủy | `CANCELLED`, hold `V1_RELEASED` (giống đơn A hủy qua agent) |
| Quét token: 17 khóa `agent:conversation:*` + log agent sau các lượt cá nhân | 0 token, 0 `Bearer `, 0 `eyJ` |

Ghi chú: hộp hủy trên web với đơn **đã thanh toán** chỉ được kiểm bằng Playwright intercept (`stay-lifecycle.spec.ts`); đơn B được
hủy qua agent nên không hủy lần nữa trên web, theo gợi ý dùng đơn C để khỏi thanh toán lần hai.

Số request Gemini: 0 (bộ đếm RPD của agent không tạo tệp đếm nào trong lần chạy).

### 7.4 Chạy lại sau hai sửa lỗi

- `mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify`: BUILD SUCCESS — agent 1256 (0 lỗi, 42 bỏ qua; +2 test mới),
  eval 646 (0 lỗi, 1 bỏ qua). booking-service không đổi sau lần chạy ở 7.1.
- `npx playwright test --config=playwright.agent.config.ts` (**intercept**): 18/18 trong một lần chạy.
- Ca Supabase sau sửa: xem 7.3 (đơn A chạy lại toàn bộ smoke với image đã sửa; đơn B dùng image đã sửa từ đầu).

### 7.5 Lỗi tìm thấy khi chạy Supabase và đã sửa (commit `b82e344`)

1. Sau khi xem trước hủy, `reference` của đơn được cấp lại ở revision mới, nên reference client đang giữ không dùng được sau một
   lượt chat (smoke FAIL "a fresh preview issues a new card", 409 `SELECTION_NOT_ADMITTED`). Sửa: reference còn hạn được giữ
   nguyên. Test mới `bookingReferencesSurviveALaterChatTurn` (tái hiện lỗi trước khi sửa).
2. Thiếu link "Đặt phòng này" khi phòng được chọn từ danh sách (mục 5).

## 8. `docker/agent-smoke.py --phase8`

Thêm `--phase8 --fixture2 --booking-check-in --expect-outcome --expect-refund` (giữ nguyên các ca cũ). Ca: tạo hội thoại,
`MY_BOOKINGS` với reference mờ, DETAIL, preview đúng outcome/số tiền, cách ly tài khoản khác, preflight chặn câu chữ, thẻ cũ bị từ
chối, xem trước lại, xác nhận một lần, bấm lại được replay, quét Redis/log agent tìm token. Lưu ý: script **hủy thật** đơn có
ngày nhận phòng đã cho. Trong lần chạy này hai bước quét cuối bị lỗi giải mã UTF-8 của output `docker` trên Windows sau khi mọi ca
nghiệp vụ đã PASS; đã sửa (`encoding='utf-8'`) và quét lại riêng như mục 7.3.

## 9. Dữ liệu test đã tạo và bằng chứng đã xóa

Đã chờ hàng đợi RabbitMQ có consumer rỗng trước khi quét. Xóa media bằng API chủ khách sạn (1), 3 giấy tờ placeholder bằng
Storage API (kiểm lại: không còn). Dòng DB: sao lưu riêng tư, `DELETE … WHERE` trong transaction theo thứ tự khóa ngoại, số dòng
đúng dự kiến, rồi quét lại:

| DB | Bảng (số dòng đã xóa) | Quét lại |
| --- | --- | --- |
| user | `users` 3, `user_profiles` 3, `otps` 3, `otp_issue_log` 3, `loyalty_points` 1, `loyalty_commands` 1 | 0 |
| hotel | `hotels` 1, `room_types` 1, `room_availability` 6, `room_holds` 3, `room_inventory_review_requests` 1, `room_inventory_review_states` 1 | 0 |
| booking | `bookings` 3, `booking_items` 3, `payments` 6 (gồm các lần mở cổng VNPay), `refund_requests` 1, `booking_event_outbox` 16 | 0 |
| revenue | `booking_status_records` 3, `payment_records` 1, `revenue_cash_transactions` 1, `revenue_event_receipts` 16 | 0 |
| regulations | không có dòng nào của lần chạy | 0 |

- Redis: xóa 17 khóa `agent:conversation:*` (không có khóa agent nào trước lần chạy), 34 họ refresh token + 34 refresh token của
  lần chạy (33 của tài khoản tổng hợp, 1 của lần đăng nhập ADMIN dev do fixture); còn lại đúng 2 khóa có từ trước.
- Mailpit: 4 thư của lần chạy, đã xóa (trước lần chạy 0).
- `social.booking.queue` (không có consumer trong stack này, không ghi vào 5 DB) còn 15 message, gồm cả message có từ trước; không
  purge để không đụng message ngoài lần chạy.
- Giao dịch trong cổng VNPay sandbox không xóa được: mã giao dịch `1576****`.
- `Down` không xóa volume. Đã xóa bản chép `docker/.env` trong worktree, thư mục trạng thái/sao lưu/hồ sơ trình duyệt riêng tư,
  ảnh chụp tạm và junction `checkinn-worktrees\checkinn-frontend` (không xóa thư mục đích).

## 10. Rủi ro và việc còn lại

- **Orders/trips**: agent chỉ thấy và hủy đơn standalone; đơn thuộc chuyến đi trả `ORDER_BACKED`, không có nút.
- **Đa instance**: `pendingWrite` và receipt nằm trong `ConversationState` (Redis, khóa lease theo revision), nên đúng khi chạy
  nhiều instance có chung Redis; với store bộ nhớ thì chỉ đúng một instance. Chưa chạy thử nhiều instance thật.
- `DELETE` không nhận khóa idempotency: nếu `DELETE` thành công ở booking-service nhưng agent timeout, agent không gửi lại và đối
  soát bằng P02; lần đọc đó cũng có thể lỗi, khi đó người dùng thấy "chưa rõ".
- Hộp hủy trên web với đơn đã thanh toán chỉ có bằng chứng intercept.
- `social.booking.queue` không có consumer trong stack Supabase đơn giản: message tích lũy (ngoài phạm vi).
- Giới hạn số hội thoại mỗi người dùng (429 `CONVERSATION_LIMIT`) gặp khi chạy nhiều lượt smoke với cùng tài khoản; không có API
  xóa/liệt kê hội thoại (ngoài phạm vi).
