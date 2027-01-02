# AI agent: đặt phòng trong chat bằng thẻ xác nhận (v1)

Ngày: 01/01/2027. Nhánh `feat/agent-create-booking` ở cả `checkinn` và `checkinn-frontend`. 0 request Gemini.

Quyết định này thay câu "Agent không bao giờ gọi `POST /api/bookings`" của
[giai đoạn 8](AI_AGENT_PHASE8_BOOKING_WRITE_V1.md). Các ràng buộc còn lại của giai đoạn 8 giữ nguyên. API, schema và hành vi của
`booking-service` không đổi; `nlu/`, prompt, contract v4 và bộ lọc an toàn không đổi.

## 1. Luồng

1. Thẻ phòng trống có thêm nút "Đặt trong chat" khi server cấp `previewReference`. Nút "Đặt phòng này" giữ nguyên.
2. `POST …/reads` với `readType: BOOKING_PREVIEW`: đọc mới A04, A05, A10 và danh sách đơn (P01), rồi cấp thẻ `CREATE_BOOKING` sống
   10 phút. Điều kiện cấp thẻ dùng chung với đường dẫn "Đặt phòng này" (`BookingLinks.offer`).
3. Khách điền liên hệ, đồng ý chính sách hủy, bấm "Xác nhận đặt phòng". `POST …/confirmations` gồm đúng `expectedRevision`,
   `confirmationType`, `confirmationId`, `contact {name, email, phone}`, `acceptedCancellationPolicyVersion`.
4. Agent gọi `POST /api/bookings` một lần với token của chính request đó. Mọi thứ trừ liên hệ lấy từ thẻ đã lưu.
5. Kết quả `CREATED` có hạn giữ phòng và `paymentLink` `{path: "/booking/payment", params: {bookingId}}`. Đây là chỗ duy nhất ID đơn
   thật ra khỏi server.

Chữ gõ vào chat không tạo đơn. Model không có đường nào tới lệnh này. Agent không thanh toán.

| Kết quả xem trước | Khi nào |
| --- | --- |
| `NEED_CONFIRMATION` | có thẻ |
| `SELECTION_REQUIRED`, `NEED_DATES`, `NEED_OCCUPANCY` | thiếu phòng, ngày hoặc số khách |
| `ROOM_NOT_AVAILABLE` | hết phòng |
| `READ_UNAVAILABLE` | đọc lỗi phòng, giá hoặc chính sách |

## 2. Kết quả xác nhận

| `booking-service` trả | `outcome` | Thẻ sau đó |
| --- | --- | --- |
| 201, khớp thẻ (khách sạn, loại phòng, ngày, số khách, số phòng, giá, tổng tiền, trạng thái) | `CREATED` | hết |
| 201 sai dạng hoặc không khớp, 2xx khác, 404, 5xx, timeout, mất kết nối | `UNKNOWN` | cấp lại, **cùng khóa** |
| 400 | `NOT_CREATED_REJECTED` | hết |
| 401 / 403 | `NOT_CREATED_UNAUTHENTICATED` / `NOT_CREATED_FORBIDDEN` | hết |
| 409 `IDEMPOTENCY_KEY_RETIRED` | `NOT_CREATED_EXPIRED` | hết, thẻ mới có khóa mới |
| 409 khác | `NOT_CREATED_CONFLICT` | hết |
| 429, hoặc agent hết chỗ nên chưa gửi | `BUSY` | cấp lại, **cùng khóa** |

- Thẻ từng có kết quả `UNKNOWN` mà lần bấm sau nhận 429, 401 hoặc 403 thì vẫn báo `UNKNOWN` và cấp lại thẻ với cùng khóa.
  Các câu trả lời đó không nói gì về lần gửi trước: `booking-service` xét "bận" trước khi tra khóa chống trùng, nên đơn có thể đã có.
- Gửi lại cùng `confirmationId` trả biên nhận đã ghi, không gọi `POST` nữa.
- Đơn đã tạo mà state không lưu được: vẫn báo kết quả đã thấy. Thẻ cũ còn khóa cũ nên bấm lại trả đúng đơn đó.
- Đổi liên hệ sau `UNKNOWN` là nội dung khác dưới cùng khóa: `booking-service` trả 409, không có đơn thứ hai.

## 3. Cờ

`CHECKINN_AGENT_BOOKING_CREATE_ENABLED` (`checkinn.agent.write.booking-enabled`), mặc định `false`, chỉ có tác dụng khi
`CHECKINN_AGENT_WRITE_ENABLED` cũng bật. Stack Test mặc định `true`; `docker-compose.yml` và `run-hybrid-dev.ps1` để `false`.
Thứ tự triển khai: merge backend, merge frontend, rồi mới bật cờ.

## 4. Gate

| Gate | Kết quả | Bằng chứng |
| --- | --- | --- |
| B1 chỉ nút mới tạo đơn | Đạt | test cấu trúc; 7 câu gõ vào chat khi đang có thẻ: 0 `POST` |
| B2 không tạo trùng | Đạt | bấm đúp, 4 request cùng lúc, gửi lại sau `BUSY`/`UNKNOWN`, lưu state lỗi: mọi `POST` cùng khóa, cùng nội dung |
| B3 nói đúng kết quả | Đạt | từng dòng của mục 2, cả ở lớp HTTP; 7 kiểu 201 không khớp thẻ đều là `UNKNOWN`; sau `UNKNOWN` không câu nào nói chưa có đơn khi chưa chắc |
| B4 không lộ dữ liệu | Trượt một điểm theo câu chữ, **người dùng chấp nhận ngoại lệ ngày 02/01/2027** | xem dưới |
| B5 thẻ cũ | Đạt | hết hạn, sai revision, cuộc trò chuyện khác, sai phiên bản chính sách, sai loại: 0 `POST` |
| B6 cờ tắt | Đạt | test cũ qua, không sửa test cũ; bytes của thẻ hủy không đổi, state cũ đọc được |
| B7 test | Đạt | mục 6 |
| B8 trình duyệt thật | Đạt | mục 5, mười bước đúng |

**B4.** Tên, email, điện thoại, token không có trong state, log, phản hồi và tên/nhãn metric. Khóa chống trùng không có trong log,
phản hồi và metric, nhưng **có trong state chừng nào thẻ còn chờ** (kể cả thẻ cấp lại sau `BUSY`/`UNKNOWN`), và mất khi có kết quả cuối.
Gate ghi state không chứa khóa, trong khi yêu cầu lại cần lưu khóa ở server để dùng lại. Hai điều này không thể cùng đúng. Khóa đứng một mình
không dùng được nếu không có token của đúng người dùng, vì `booking-service` băm khóa cùng ID người dùng.

## 5. Trình duyệt thật (Edge, stack Test)

Chạy tự động bằng Playwright trên backend thật, `AGENT_NLU=DETERMINISTIC`. Stack là project Compose riêng
`checkinn-create-booking`, dùng cấu hình Test và một bản chép của cơ sở dữ liệu thử, nên không đổi dữ liệu hay image của stack khác. Frontend
là bản build production chạy trên máy, cổng 3000.

| Bước | Kết quả |
| --- | --- |
| 1 thẻ đúng giá | 1.680.000 (2 phòng × 2 đêm × 420.000), bằng trang `/booking`; chưa có đơn |
| 2 liên hệ sai, chưa đồng ý | 6 trường hợp đều bị chặn, 0 đơn |
| 3 xác nhận | một đơn `PENDING`, giữ 2 phòng, đúng tổng tiền, `STANDARD_24H_V1` |
| 4 thanh toán tại khách sạn | `CONFIRMED`, giống đơn đặt trên web để đối chiếu |
| 5 hủy bằng thẻ hủy | `CANCELLED`, phòng về 0 giữ, 0 đặt |
| 6 bấm ba lần liền | một request, một đơn |
| 7 cắt phản hồi sau 201 | báo chưa rõ; bấm lại vẫn một đơn, nút thanh toán trỏ đúng đơn đó |
| 8 phòng vừa hết | báo chưa đặt được, không có đơn |
| 9 F5 | tên và điện thoại không có trong storage, URL, lịch sử chat; thẻ vẫn dùng được |
| 10 tắt cờ | không có nút, "Đặt phòng này" vẫn mở trang |

- Email của tài khoản vốn có sẵn trong `localStorage` vì phiên đăng nhập của trang lưu nó; việc này không thêm gì vào đó.
- Redis và log của agent sau các bước: không có tên, điện thoại, email hay token thử.
- Khi tạo lại riêng container agent, gateway trả 503 cho tới khi khởi động lại, do nhớ địa chỉ cũ. Không phải do thay đổi này.
- Đã hủy mọi đơn thử, xóa tài khoản và đơn thử, tắt stack. Các volume `checkinn-create-booking_*` còn lại vì yêu cầu không xóa volume.
- Chưa thử: VNPay (theo yêu cầu), stack Supabase, trình đọc màn hình thật (chỉ kiểm nhãn, `aria-invalid`, `aria-describedby`, `role=alert`).

## 6. Test

- Backend: `ai-agent-service` 2869 (49 bỏ qua), `ai-agent-eval` 770 (9 bỏ qua), `booking-service` 534 (8 bỏ qua), 0 lỗi. Các test bỏ qua cần
  Redis, PostgreSQL hoặc Gemini và bị tắt sẵn.
- Frontend: lint 0 lỗi, typecheck, build, `test:regression` 529, Playwright mặc định (có trang đặt phòng) 260, agent 28; 0 lỗi.
- `FakePersonalBookings` (fixture) có thêm `create`; không đổi kỳ vọng nào của test cũ.

## 7. Câu chữ tự viết thêm (người dùng duyệt ngày 02/01/2027)

Server (`PersonalBookingFlows`):

- "Bạn kiểm tra thông tin trên thẻ, điền liên hệ rồi bấm "Xác nhận đặt phòng". Mình chưa tạo đơn nào."
- "Loại phòng này không còn đủ phòng trống cho những ngày bạn chọn, nên mình chưa tạo thẻ đặt phòng."
- "Mình chưa kiểm tra lại được phòng, giá và chính sách hủy, nên chưa tạo thẻ đặt phòng. Bạn thử lại sau."
- "Đã tạo đơn và giữ phòng cho bạn. Bạn chọn cách thanh toán trước khi hết hạn giữ phòng."
- "Chưa đặt được: giá, phòng hoặc thông tin đặt phòng không còn hợp lệ. Bạn kiểm tra phòng trống lại rồi đặt lại."
- "Phiên đăng nhập không còn hợp lệ nên chưa có đơn nào được tạo. Bạn đăng nhập lại rồi thử lại."
- "Tài khoản này không đặt phòng được, nên chưa có đơn nào được tạo."
- "Chưa đặt được: lần giữ phòng của thẻ này đã hết hiệu lực. Bạn kiểm tra phòng trống lại để nhận thẻ mới."
- "Loại phòng này đang có nhiều khách đặt cùng lúc nên chưa có đơn nào được tạo. Bạn chờ một chút rồi bấm xác nhận lại."
- Sau "Mình chưa biết đơn đã được tạo hay chưa.": "Bạn xem Đơn của tôi, hoặc bấm xác nhận lại với đúng thông tin liên hệ vừa gửi: nếu đơn đã có, hệ
  thống trả lại đơn đó chứ không tạo đơn thứ hai."

Giao diện:

- "Mình chưa kiểm tra được bạn đã có đơn nào ở khách sạn này trong những ngày đó hay chưa."
- "Cần dùng điểm, yêu cầu đặc biệt, đặt hộ người khác hoặc nhiều loại phòng? Bạn dùng nút "Đặt phòng này" ở thẻ phòng trống."
- "Họ tên (không dấu)", "Thẻ hết hạn lúc …", "Phòng được giữ đến …", "Thẻ đặt phòng đang chờ sẽ bị bỏ. Tiếp tục?"
- "Mình chưa biết đơn đã được tạo hay chưa. Bạn xem Đơn của tôi trước khi đặt lại; không có yêu cầu nào được tự gửi lại."
- "Chưa gửi yêu cầu đặt phòng: thông tin liên hệ chưa đúng dạng. Bạn kiểm tra lại họ tên, điện thoại và email."
- "Trợ lý hiện chưa đặt phòng trong chat được. Bạn dùng nút "Đặt phòng này" để đặt trên trang."
- "Thẻ phòng này đã quá 10 phút hoặc không còn đúng với yêu cầu hiện tại. Bạn kiểm tra phòng trống lại rồi đặt."

## 8. Giới hạn đã biết

- Tham chiếu trên nút "Đặt trong chat" sống 10 phút (thẻ và lựa chọn phòng vẫn 30 giây). Nó chỉ nêu loại phòng; giá, phòng trống và chính
  sách luôn được đọc lại. Đổi tiêu chí thì nó hết hiệu lực.
- Bấm "Đơn của tôi" sau `UNKNOWN` làm thẻ được cấp lại hết hiệu lực, theo quy tắc revision có sẵn. Khách đã xem được đơn nên có thể tự quyết.
- Nếu kết quả `UNKNOWN` mà state cũng không lưu được, server không nhớ thẻ từng chưa rõ kết quả; khóa vẫn giữ nên không có đơn thứ hai.
- Tắt cờ khi còn thẻ đang chờ: thẻ còn hiện tới khi hết hạn, nhưng xác nhận trả 403.
- Sau F5 kết quả `CREATED` chỉ còn câu chữ, không còn nút thanh toán; khách vào "Đặt chỗ của tôi".
