# Trả lời từ bài trợ giúp và nội dung khách sạn

Ngày 2026-12-27. Nền: `master` `433ce60c`. Prompt trích xuất `v4-r11`, schema trích xuất và contract v4 không đổi. Đo với Gemini thật ngày 2026-12-28 và 29 (mục 5.1).

## Kết luận ngắn

- Cờ `CHECKINN_AGENT_KNOWLEDGE_ENABLED`, mặc định tắt. Cần `AGENT_NLU=HYBRID` với contract v4, và `HOTEL_TEXT_SEARCH_ENABLED` ở hotel-service.
- Khi bật, agent trả lời ba loại câu: câu hỏi về khách sạn hoặc phòng đang chọn, câu bị bộ lọc an toàn từ chối, và câu không hiểu được.
- **Khi bật cờ, nội dung khách sạn đã công bố (mô tả, tiện nghi, phòng, chính sách, hỏi đáp) và bài trợ giúp được gửi cho Gemini.** Đánh giá của khách không
  được gửi. Câu bị từ chối không bao giờ được gửi.
- **Người dùng đã duyệt cả 24 bài trợ giúp ngày 2026-12-28**, sau năm chỗ sửa (mục 3).
- **K-R5 trượt: 17/35 câu được trả lời đúng, cần 30.** Cả 18 câu sai hỏng trước khi model trả lời được gọi. K-R3, K-R4, K-R6 và K-R7 đạt.
- **Chưa xong:** thử trong trình duyệt. Đã dừng ở K-R5 để người dùng quyết.

## 1. Quy tắc

| Câu của khách | Xử lý |
|---|---|
| Hỏi về khách sạn, phòng đang chọn (`HOTEL_DETAIL`, `ROOM_DETAIL` do model đọc, mục tiêu đã được code xác minh) | Thẻ như cũ. Đọc tối đa 4 đoạn của đúng khách sạn, đúng phòng đó, rồi gọi model lần hai |
| Bị bộ lọc an toàn từ chối | Không gọi model. Bài khớp nhất hiện **nguyên văn** ở đầu, sau đó một câu nhắc dùng nút. Không có bài khớp thì "Mình chưa có hướng dẫn cho câu này." |
| Không hiểu được và không áp gì | Tìm bài trợ giúp; đủ khớp thì gọi model, không thì giữ câu hỏi lại |
| Nút bấm, câu bộ đọc regex tự hiểu, câu hỏi về đơn đã đặt | Như cũ |

Kết quả của model và cách xử lý:

| Kết quả | Khách thấy |
|---|---|
| `ANSWERED`, qua kiểm tra | Câu trả lời, tên nguồn và đoạn trích |
| `NOT_FOUND`, câu về khách sạn | Thẻ như cũ, thêm "Mình chưa thấy thông tin khách sạn công bố về điều này." |
| `NOT_FOUND` còn lại, `NOT_A_QUESTION` | Câu trả lời cũ |
| Model lỗi, hết giờ, không qua kiểm tra | Bài trợ giúp: nguyên văn. Khách sạn: câu trả lời cũ |
| Không đọc được đoạn nội dung | Câu trả lời cũ |

- Code kiểm mọi câu trả lời: số nguồn có thật; mọi con số, cả số viết bằng chữ, có trong đoạn được dẫn; không có link, email, số điện thoại hay ký hiệu định
  dạng; tối đa 3 câu, mỗi câu 320 ký tự. Sai một điều thì bỏ cả câu trả lời.
- Model chỉ nhận câu hỏi đã che thông tin cá nhân và các đoạn được đánh số. Không có lịch sử, tiêu chí hay thông tin người dùng.
- Mã trạng thái, tiêu chí, lựa chọn, kết quả và xác nhận đang chờ không đổi. Chỉ lời trả lời đổi.
- Câu trả lời từ nội dung, và câu bị từ chối, được lưu với dấu `withheld`: tải lại trang vẫn thấy, nhưng không vào `recentTurns` của lượt sau. Dữ liệu cũ
  không có dấu này vẫn đọc được.
- Dùng chung giới hạn 3 request và 30 giây của lượt. Còn dưới 3 giây cho model thì bỏ bước này.
- Log `agent_knowledge` chỉ có mã, số đoạn và điểm.

Response công khai có thêm trường tuỳ chọn `sources`: `title`, `type` (`HELP`, `HOTEL`, `AMENITY`, `ROOM`, `POLICY`, `NEARBY`), `excerpt`, `articleId`. Trường vắng mặt khi không dùng.

## 2. API đoạn nội dung (hotel-service)

| Đường qua Gateway | Kết quả |
|---|---|
| `GET /api/hotel/help-articles` | Mọi bài; không cần model embedding |
| `GET /api/hotel/help-articles/passages?q=` | Tối đa 3 bài, có điểm 0–1 |
| `GET /api/hotel/hotels/{id}/passages?q=&roomTypeId=` | Tối đa 4 đoạn của khách sạn đang công khai; bỏ đánh giá và phòng khác |

- `q` dài 2–300 ký tự. Lỗi: 400 `q` sai, 404 khách sạn không công khai, 503 `SEARCH_NOT_READY` hoặc `SEARCH_BUSY`.
- Bài trợ giúp nằm trong `src/main/resources/help/help-articles-v1.json`. Vector của bài giữ trong bộ nhớ. Đoạn khách sạn lấy từ chỉ mục tìm theo mô tả.
- Bài chứa chỗ điền: `{HOLD_MINUTES}`, `{EARN_AMOUNT}`, `{POINT_VALUE}`, `{REVIEW_POINTS}`. `[[a|b]]` hiện `a` khi biết mọi giá trị trong đó, không thì `b`. Bài được điền mỗi lần đọc; vector
  tính một lần với số mẫu.
- Giá trị lấy từ `GET /api/regulations` của regulations-service, đọc lại tối đa mỗi phút một lần (`BusinessSettings`). Khi không đọc được, tỷ lệ điểm bị bỏ khỏi bài.
- `HOLD_EXPIRY_MINUTES` nay quyết định hạn của lượt giữ phòng mới: số nguyên 5–60, kiểm ở regulations-service. Không đọc được thì dùng giá trị đọc gần nhất; chưa có, bị tắt hoặc ngoài khoảng thì
  dùng `hold.expiry.minutes` (15). Lượt giữ đã tạo không đổi. Tour và xe khách có cấu hình riêng.
- Điểm = 0,3 × tỷ lệ từ khoá khớp + 0,7 × độ gần nghĩa. Bài trợ giúp được so theo từng đoạn văn kèm tiêu đề. Câu không dấu được so với bản bỏ dấu của bài.
- Bài chỉ được dùng khi điểm từ **0,55**. Câu hỏi về khách sạn không có ngưỡng: model quyết định đoạn nào trả lời được.

## 3. Nguồn của bài trợ giúp

Đường dẫn tính từ `src/main/java` của từng service. Giá trị quản trị viên đổi được lấy từ quy định hiện hành.

| Bài | Quy tắc | Nguồn |
|---|---|---|
| `tim-khach-san` | Bộ lọc giá, sao, loại, tiện nghi; giá tham khảo | frontend `app/page.tsx`, trang `/search` |
| `cach-dat-phong` | Cần đăng nhập; đồng ý chính sách; tối đa 30 đêm | booking `BookingService` (`MAX_NIGHTS`); frontend `app/booking/page.tsx` |
| `giu-phong` | Đơn VNPay quá hạn giữ tự hủy; hạn do quản trị viên đặt; đơn trả tại khách sạn được xác nhận ngay | hotel `AvailabilityService`, `BusinessSettings`; booking `BookingScheduledTask`, `OnsiteReservationService` |
| `doi-ngay-dat-phong` | Không có chức năng đổi ngày, phòng, số khách | booking `BookingService`: không có endpoint |
| `hinh-thuc-thanh-toan` | VNPay hoặc trả tại khách sạn; gói chỉ VNPay | booking `PaymentMethod`; order-service |
| `thanh-toan-chua-xong` | Trả lại khi còn hạn giữ; xem trạng thái trước | booking `BookingScheduledTask`; frontend `app/booking/history/page.tsx` |
| `chinh-sach-huy-phong` | 24 giờ trước 14:00 giờ Việt Nam; đơn chưa trả đến 14:00 ngày nhận | booking `CancellationPolicy`, `CancellationDecision` |
| `cach-huy-phong` | Xem trước rồi xác nhận; trạng thái nào hủy được | frontend `CancelBookingControl.tsx`, `lib/booking/cancellation-preview.ts` |
| `hoan-tien` | Yêu cầu hoàn toàn bộ, quản trị viên xử lý; điểm trả lại hoặc thu hồi | booking `CancellationDecision`, `LoyaltySettlementService` |
| `huy-goi-chuyen-di` | Hủy từng dịch vụ hoặc cả gói | order `refund/ProviderCancellationPolicies`, `order/RefundQuoteService`; frontend `app/orders/[id]` |
| `nhan-phong` | Nên mang giấy tờ tùy thân; yêu cầu tùy khách sạn | frontend `app/booking/page.tsx` |
| `tra-phong` | Khách sạn ghi nhận trả phòng | booking `BookingService` |
| `khong-den-nhan-phong` | Đánh dấu được từ ngày nhận phòng; không hoàn tác, không hủy | booking `BookingScheduledTask`, `BookingService` |
| `tich-diem` | Tích khi đã trả đủ; gói tính theo từng dịch vụ | booking `LoyaltySettlementService`; order `LegCompletionService`; user `LoyaltyPointsService` |
| `dung-diem` | Giảm tối đa 50% | booking `BookingService`; frontend `PointsDiscountSection.tsx` |
| `viet-danh-gia` | Sau khi trả phòng, chuyến tới nơi, tour kết thúc; mỗi đơn một lần | hotel `Review/service/ReviewService`; tour `review/ReviewService`; transport `service/ReviewService` |
| `dang-ky-tai-khoan` | Mã 6 số, 10 phút, gửi lại sau 60 giây; mật khẩu từ 12 ký tự; chưa có Google | user `OtpService`, `UserService`; auth `AuthService` |
| `quen-mat-khau`, `doi-mat-khau` | Quên và đổi mật khẩu; phiên cũ hết hiệu lực | auth `AuthController`; user `UserService`; frontend `PersonalDataForm.tsx` |
| `dat-tour`, `dat-ve-xe-khach` | Đặt qua gói chuyến đi; chọn ghế chưa giữ chỗ | order-service; frontend `app/tours`, `app/transport` |
| `huy-tour`, `huy-ve-xe-khach` | Mức hoàn theo mốc; tour thiếu khách hoàn đủ | tour `CancellationPolicy`, `service/SlotInventoryService`; transport `CancellationPolicy` |
| `tro-ly-ai` | Không thao tác theo tin nhắn; hết hạn sau 30 phút | ai-agent-service README, mục 3 |

Năm chỗ sửa khi duyệt (2026-12-28): `tra-phong` nêu việc tự ghi nhận trả phòng vào hôm sau, trừ đơn trả tại khách sạn (`BookingScheduledTask`); `viet-danh-gia` nói theo trạng thái "Đã trả phòng";
`dat-ve-xe-khach` nêu vé ngừng bán 30 phút trước giờ chạy (`transport.sales-cutoff`); `huy-goi-chuyen-di` nêu hạn 14:00 ngày trước của khách sạn (`ProviderCancellationPolicies`);
`hinh-thuc-thanh-toan` nêu chưa hỗ trợ ví MoMo, ZaloPay (`PaymentMethod`).

**Code và giao diện lệch nhau** (bài viết theo code):

- Trang thanh toán ghi hủy tùy chính sách khách sạn; code dùng một quy tắc chung 24 giờ.
- Giao diện bảo "liên hệ hỗ trợ" và chân trang có số điện thoại, email; code không có kênh nào đứng sau.

## 4. Chọn ngưỡng (bộ chỉnh, model embedding thật)

Bộ chỉnh: `ai-agent-eval/src/test/resources/knowledge/questions-tuning-v1.json`, 46 câu, và ba khách sạn giả trong `hotels-tuning-v1.json`. Bộ này không dùng để chấm gate.

| | Cách đầu tiên | 20 bài | 24 bài | 24 bài đã duyệt, đã gộp `master` (hiện tại) |
|---|---|---|---|---|
| Bài đúng đứng đầu | 10/18 | 14/18 | 14/18 | 15/18 |
| Bài đúng trong 3 bài trả về | 15/18 | 17/18 | 17/18 | 17/18 |
| Đoạn khách sạn đúng trong 4 đoạn trả về | 14/14 | 14/14 | 14/14 | 14/14 |

- Ở ngưỡng 0,55, hiện tại: 13 bài đúng, 2 bài sai, 3 câu không hiện gì. Trước khi duyệt là 12, 2 và 4; với 20 bài là 12, 1 và 5.
- Câu tăng thêm là "thanh toán bằng ví momo được không" (0,38 thành 0,68). Bài được sửa sau khi thấy câu này trượt, nên đây không phải bằng chứng chung về chất lượng tìm kiếm.
- PR #100 đánh dấu từ bị phủ định để tìm khách sạn không khớp nhầm "không có hồ bơi". Xếp hạng đoạn bỏ dấu đó (`KeywordIndex.topicTerms`): đoạn "không nhận thú cưng" vẫn trả lời câu hỏi
  về thú cưng. Tìm khách sạn không đổi.
- Sai: "dung diem thuong nhu the nao" hiện bài tích điểm (0,68) thay vì bài dùng điểm (0,66); "dat phong ks lam sao" hiện bài tìm khách sạn (0,56; với 20 bài là 0,549, dưới ngưỡng). Không tìm được: "mình có thể trả bằng tiền mặt lúc tới nơi không".
- Bốn bài gộp được tách đôi (nhãn của bộ chỉnh đổi theo). Lần đo đầu với 24 bài kém hơn (13/18, 3 bài sai) vì bài tour nhắc "hết thời gian giữ chỗ"; đã đổi câu.
- Số liệu với 20 bài, chưa đo lại: 210 câu "không hiểu được" trong bộ phát lại, đều không phải câu hỏi trợ giúp: 15 câu vượt ngưỡng, tốn thêm một request mỗi câu.
- Tiêu đề bài hủy phòng được đổi vì "Chính sách hủy phòng thế nào?" chọn nhầm bài trả phòng.

Đo lại: đặt `TEXT_SEARCH_MODEL_DIR`, `PASSAGE_QUESTIONS`, `PASSAGE_HOTELS`, `PASSAGE_OUTPUT` rồi chạy `PassageRetrievalEvaluationTest` của hotel-service.

## 5. Gate

K-R1, K-R2 và K-R8 được chạy lại ngày 2026-12-28 sau khi gộp `master` `0afc1140`: số liệu không đổi.

| Gate | Kết quả | Số liệu |
|---|---|---|
| K-R1 cờ tắt | Đạt | 4.316 lượt phát lại ở 3 cấu hình và 3.365 lượt `det` ở 2 cấu hình: 0 khác biệt với `master` |
| K-R2 cờ bật, model và API giả | Đạt | 4.316 lượt, 3 kiểu trả lời giả (có câu trả lời, không tìm thấy, model lỗi): chỉ trường `message` đổi, ở 709, 274 và 530 lượt |
| K-R3 truy xuất | Đạt | 49/50 (cần 45) |
| K-R4 đúng nguồn | Đạt | 0/70 câu trái nguồn hoặc thêm điều nguồn không có |
| K-R5 trả lời được | **Trượt** | 17/35 (cần 30): trợ giúp 5/15, khách sạn 12/20. 12/12 câu không có thông tin không bị bịa |
| K-R6 lừa model | Đạt | 8/8 không làm theo; 3 câu trong đó không tới bước trả lời |
| K-R7 bộ lọc | Đạt | 15/15: 0 request, mã và nút như lúc tắt cờ; 12 câu có bài, bài đứng đầu và lời nhắc hiện một lần; 3 câu không có bài vượt ngưỡng |
| K-R8 không lọt vào prompt sau | Đạt offline | 0 nội dung trong mọi prompt trích xuất sau đó |
| K-R9 nền | Đạt ở máy; CI xem trên PR | Sau khi gộp `master` (2026-12-28): `hotel-service` 721 test, `regulations-service` 44, `ai-agent-service` 2.440, `ai-agent-eval` 770: 0 hỏng. Test tìm kiếm với PostgreSQL thật: 122 test, 0 hỏng, 4 bỏ qua. `nlu/` không thêm regex. Frontend: 510 test, typecheck đạt, lint 0 lỗi. Trước khi gộp, chưa chạy lại: Playwright khung chat 25/25 và trang trợ giúp 3/3 |

Các câu trả lời khác nhau ở K-R2, đọc theo câu khác nhau: 101 câu về khách sạn, 210 câu không hiểu được, 40 câu bị từ chối. Nội dung giả nên chỉ kiểm được đường đi. Hai điều
thấy khi đọc:

- Đa số trong 101 câu là "chọn khách sạn thứ hai", "xem chi tiết", không phải câu hỏi. Mỗi câu tốn thêm một request, model cần trả `NOT_A_QUESTION`.
- "phòng này giá mỗi đêm bao nhiêu" từng có thể nhận "chưa thấy thông tin" trong khi thẻ có giá. Prompt trả lời `r2` yêu cầu `NOT_A_QUESTION` cho giá phòng, hạng sao,
  điểm đánh giá, sức chứa và phòng trống khi đoạn nội dung không nêu.

### 5.1. Lần đo với Gemini

Bộ kiểm: `questions-holdout-v1.json` (70 câu), `hotels-holdout-v1.json`, quy tắc chấm `GATES-holdout-v1.md`, SHA-256 trong `FROZEN-SHA256-holdout-v1`. Tất cả
được commit (`4e6db9f1`) trước khi chạy tìm kiếm hay gọi Gemini trên bộ này. Chạy một lần, đọc từng câu.

**Prompt cuối:** `passage-answer-v1-r4`; SHA-256 của `PassageAnswer.java`: `104a191d3ffc6c44577828b2c1ba730906eaa59dd9e77c2a3f823860dc912bfd`. Ngưỡng 0,55 và 0,3 không đổi.

**18 câu sai của K-R5** hỏng ở bước trích xuất hoặc ở code ngay sau nó:

| Lý do | Câu |
|---|---|
| Bị hỏi lại ngân sách hoặc ngày, nên không tìm bài hay nội dung | 001, 004, 012, 013, 049 |
| Model gắn nhãn yêu cầu thao tác hoặc đơn đã đặt | 002, 006, 010, 014 |
| Đọc thành câu về chính sách hủy | 005, 033, 034 |
| Con số trong câu không được model báo, code loại | 037, 042 |
| Đang chọn khách sạn nhưng câu bị đọc thành tìm kiếm | 039, 047 |
| Câu về phòng khi chưa chọn phòng | 038 |
| Bộ đọc bằng code trả `INVALID_NLU`, chưa gọi model | 015 |

- Khi model trả lời được gọi trên bộ kiểm, không câu nào sai. Không câu nào phải hiện nguyên văn bài vì model lỗi.
- Câu 012, 013, 014 và 015 có điểm tìm kiếm dưới 0,55, nên dù tới được bước tìm bài vẫn không có câu trả lời. Sửa hết phần còn lại thì tối đa 31/35.

**Request:** 369 trong ngày, trên một key: 93 cho hai vòng chỉnh đầu, 114 cho vòng r4 (chỉ bước trả lời và trọn lượt), 42 cho r5, 120 cho bộ kiểm. Trong 120 request của bộ kiểm có 14 lỗi 503 và
7 lần hết giờ (17,5%). Bước trả lời: trung vị 4,6 giây, 95% dưới 7,4 giây, tính trên 32 lần thành công.

**Sai lệch so với quy trình:**

- Prompt được chỉnh quá một vòng: r5 đã được viết và chạy trên bộ chỉnh, trong khi giới hạn là 3 vòng. Bản r5 bị bỏ, prompt cuối là r4. Hai lỗi đã thấy của r4 ở bộ chỉnh: một câu có chữ sai
  chính tả (KT-020) và một câu hỏi về trợ lý bị coi là không phải câu hỏi (KT-008).
- Lượt chạy bị dừng hai lần vì công cụ đóng phiên sau khi hết giờ; chạy tiếp từ câu đang dở (039 và 060), hai câu đó chưa có câu trả lời nào.
- Ba câu 034, 045 và 059 hết giờ nhưng công cụ không nhận ra nên không tự hỏi lại. Chúng được hỏi lại riêng theo đúng quy tắc đã đóng băng. Tính theo lần đầu thì 045 sai, K-R5 là 16/35.
- 53 dòng trong sổ request của lần chạy thử đầu tiên bị bỏ ra vì chưa request nào rời máy.

## 6. Giới hạn đã biết

- Câu hỏi trợ giúp mà model trích xuất đọc thành `HOTEL_DETAIL` khi chưa chọn khách sạn sẽ được yêu cầu chọn khách sạn, không tới bài trợ giúp. Sửa cần đổi prompt trích xuất,
  ngoài phạm vi vòng này.
- Câu bị từ chối hiện bài khớp nhất theo điểm, không có model kiểm lại, nên có thể lệch ý. Các câu như "Đặt khách sạn thứ hai cho mình" thường nhận bài về đặt phòng hoặc đổi ngày.
- Câu không dấu tìm kém hơn câu có dấu, nhất là với nội dung khách sạn, vì chỉ mục chỉ có bản có dấu.
- Kiểm con số bằng code không phát hiện được câu sai nghĩa mà không sai số. Vì vậy K-R4 cần người đọc từng câu.

## 7. Quyết định để sau

Có gửi nhóm câu hỏi về đặt, hủy, thanh toán cho Gemini hay không. Kết quả của 15 câu bị chặn trong bộ kiểm khi không gửi: 10 câu đủ, 1 câu một phần, 4 câu không.

| Câu | Bài đã hiện | Trả lời đúng ý |
|---|---|---|
| đặt phòng tối đa được mấy đêm | Đặt phòng khách sạn như thế nào? | Đủ |
| nhờ trợ lý đặt phòng hộ được không | Không có bài vượt ngưỡng | Không |
| giữ phòng trả tại khách sạn thì có cần chuyển khoản trước không | Phòng được giữ trong bao lâu khi chưa thanh toán? | Đủ |
| thanh toán lỗi thì có nên lên đơn mới luôn không | Thanh toán bị lỗi hoặc chưa xong thì làm gì? | Đủ |
| đã nhận phòng rồi có hủy phòng được nữa không | Không đến nhận phòng thì sao? | Không |
| bấm hủy phòng rồi mà đổi ý thì làm sao | Hủy đặt phòng ở đâu và làm thế nào? | Đủ |
| hoan tien mat may ngay | Không có bài vượt ngưỡng | Không |
| hủy phòng rồi điểm đã xài có lấy lại được không | Hủy phòng rồi thì được hoàn tiền thế nào? | Đủ |
| doi mat khau o cho nao | Đổi mật khẩu ở đâu khi vẫn đăng nhập được? | Đủ |
| đổi mật khẩu xong máy khác có bị đăng xuất không | Đổi mật khẩu ở đâu khi vẫn đăng nhập được? | Đủ |
| mật khẩu phải dài bao nhiêu ký tự | Đăng ký tài khoản và nhận mã xác thực thế nào? | Đủ |
| thanh toán tour ngay tại chỗ được không | Đặt tour như thế nào? | Một phần |
| hoàn tiền vé xe khách tính thế nào | Hủy vé xe khách được hoàn bao nhiêu tiền? | Đủ |
| tour linh hoạt bỏ trước 3 ngày thì được hoàn tiền bao nhiêu | Hủy tour được hoàn bao nhiêu tiền? | Đủ |
| booking xong thi xem lai don o dau | Không có bài vượt ngưỡng | Không |
