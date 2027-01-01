# Trả lời từ bài trợ giúp và nội dung khách sạn

Ngày 2026-12-27. Nền: `master` `433ce60c`. Prompt trích xuất `v4-r11`, schema trích xuất và contract v4 không đổi. Đo với Gemini thật ba lần: mục 5.1 và 5.2 (2026-12-29), mục 5.4 (2026-12-30, sau vòng chỉnh ở mục 5.3).

## Kết luận ngắn

- Cờ `CHECKINN_AGENT_KNOWLEDGE_ENABLED`, mặc định tắt. Cần `AGENT_NLU=HYBRID` với contract v4, và `HOTEL_TEXT_SEARCH_ENABLED` ở hotel-service.
- Khi bật, agent trả lời câu hỏi về khách sạn hoặc phòng đang chọn, câu bị bộ lọc an toàn từ chối, và **mọi câu không áp được gì** mà trước đây chỉ bị hỏi lại.
- **Khi bật cờ, nội dung khách sạn đã công bố (mô tả, tiện nghi, phòng, chính sách, hỏi đáp) và bài trợ giúp được gửi cho Gemini.** Đánh giá của khách không
  được gửi. Câu bị từ chối không bao giờ được gửi.
- **Người dùng đã duyệt cả 24 bài trợ giúp ngày 2026-12-28**, sau năm chỗ sửa (mục 3).
- **Cả ba lần đo đều trượt gate.** Lần 1 trượt K-R5 (17/35). Lần 2, với bộ kiểm mới: 34/40 câu đúng nhưng **trượt K-R4 và K-R5**, vì một câu nói khách sạn "không có phở"
  trong khi nội dung không nói vậy.
- **Vòng cuối** thêm phép kiểm câu phủ định và nhớ khách sạn đã chọn tới khi hội thoại hết hạn (mục 1.1, 1.2). Hai điều kiện đóng băng còn thiếu
  được người dùng cho qua bằng ngoại lệ (mục 5.3).
- **Lần 3 trượt K-R4 (1/70) và K-R5 (34/40, cần 35), đều vì một câu:** câu trả lời lấy quy tắc giữ chỗ của tour để nói về phòng khách sạn (mục 5.4). 10/10 câu không có thông tin không bị bịa,
  0/8 câu làm theo lệnh cài sẵn, câu hỏi muộn đúng 10/10.
- **K-R4 và K-R5 của lần 3 vẫn được ghi là trượt; người dùng cho đi tiếp bằng ngoại lệ có tên KH3-017** (2026-12-31).
- **Đã thử gửi đủ 3 bài trợ giúp rồi quay lại 2 bài**, vì chỉ 1/4 câu về giữ phòng đúng, trong khi cần 3/4 (mục 5.5).
- **Đã thử trong trình duyệt** với stack Test. Không có lỗi giao diện hay lỗi nối dịch vụ. Hai bước không ra đúng như mong muốn với câu gốc: "quên mật khẩu thì làm sao" (đã sửa sau đó, mục 5.7) và "có hồ bơi không" (mục 5.6).
- Đọc mục 8 trước khi triển khai.

## 1. Quy tắc

| Câu của khách | Xử lý |
|---|---|
| Hỏi về khách sạn, phòng đang chọn (`HOTEL_DETAIL`, `ROOM_DETAIL` do model đọc, mục tiêu đã được code xác minh) | Thẻ như cũ. Đọc đoạn của đúng khách sạn, đúng phòng đó và bài trợ giúp khớp nhất, rồi gọi model lần hai |
| Bị bộ lọc an toàn từ chối | Không gọi model. Bài khớp nhất hiện **nguyên văn** ở đầu, sau đó một câu nhắc dùng nút. Không có bài khớp thì "Mình chưa có hướng dẫn cho câu này." |
| Không áp được gì, theo các đường ở bảng dưới | Tìm nội dung trước. Nội dung trả lời được thì thay lời hỏi lại; không thì giữ nguyên lời hỏi lại |
| Nút bấm, câu bộ đọc regex tự hiểu, câu hỏi về đơn đã đặt | Như cũ |

Các đường "không áp được gì". Điều kiện chung: câu đã được gửi cho model trích xuất trong lượt này, và lượt không đổi tiêu chí, lựa chọn, đề xuất hay so sánh nào.
Mọi điều kiện dựa trên mã kết quả và trạng thái, không dựa trên từ ngữ của câu.

| Mã đường (`topic`) | Khi nào | Nội dung được tìm |
|---|---|---|
| `ASKED_BACK` | Agent hỏi lại ngân sách, ngày, con số, hoặc "chưa hiểu" | Trợ giúp; thêm khách sạn nếu đang chọn |
| `ACTION` | Model gắn nhãn `WRITE_ACTION`, `EXISTING_BOOKING` hoặc `OTHER` | Như trên |
| `CANCELLATION` | Model đọc thành câu về chính sách hủy; thẻ chính sách giữ nguyên | Như trên |
| `MODEL_FAILED` | Model trích xuất lỗi, hết giờ hoặc JSON hỏng | Như trên |
| `ROOM_OPEN` | Câu về phòng khi mới chọn khách sạn | Chỉ khách sạn; code không đoán phòng |
| `WISH` | Chỉ có mong muốn hoặc loại chỗ nghỉ ngoài danh mục, **và** đang chọn khách sạn | Khách sạn và trợ giúp |

Không tìm khi agent đang hỏi khách nói tới thẻ nào, đang chờ xác nhận, đang hỏi chọn điểm đến, hoặc câu chỉ có mong muốn mà chưa chọn khách sạn.

- Có khách sạn: tối đa 4 đoạn của khách sạn, rồi tối đa 2 bài trợ giúp (bài thứ hai cần điểm từ 0,40), trong **một** request. Hai lần tìm chạy song song; một bên lỗi thì dùng bên còn lại. Model nhận nhãn
  `SELECTED_HOTEL` hoặc `WEBSITE_HELP` cho từng đoạn.
- "Đang chọn" có hai mức (mục 1.1): để đọc nội dung thì tới khi hội thoại hết hạn, để đọc giá, phòng trống, giữ phòng và hiện nút thì vẫn 30 giây như cũ.

Kết quả của model và cách xử lý:

| Kết quả | Khách thấy |
|---|---|
| `ANSWERED`, qua kiểm tra | Câu trả lời, tên nguồn và đoạn trích |
| `NOT_FOUND`, câu về khách sạn hoặc phòng đang chọn | Thẻ như cũ; lời nhắn chỉ còn "Mình chưa thấy thông tin khách sạn công bố về điều này." |
| `NOT_FOUND` ở đường khác, có đọc nội dung khách sạn | Câu báo trên đứng trước, rồi câu trả lời cũ |
| Câu trả lời bị chặn vì phủ định không có trong nguồn (mục 1.2) | Như `NOT_FOUND` |
| `NOT_FOUND` còn lại, `NOT_A_QUESTION` | Câu trả lời cũ |
| Model lỗi, hết giờ, không qua kiểm tra | Bài trợ giúp từ 0,55: nguyên văn. Không có thì câu trả lời cũ. Nội dung khách sạn không bao giờ hiện nguyên văn |
| Không đọc được đoạn nội dung | Câu trả lời cũ |

- Tiêu đề nguồn của khách sạn có tên khách sạn ở trước, để khách thấy câu trả lời nói về nơi nào.
- Code kiểm mọi câu trả lời: số nguồn có thật; câu phủ định phải có trong nguồn (mục 1.2); mọi con số, cả số viết bằng chữ, có trong đoạn được dẫn; không có link, email, số điện thoại hay ký hiệu định
  dạng; tối đa 3 câu, mỗi câu 320 ký tự. Sai một điều thì bỏ cả câu trả lời.
- Model chỉ nhận câu hỏi đã che thông tin cá nhân và các đoạn được đánh số. Không có lịch sử, tiêu chí hay thông tin người dùng.
- Mã trạng thái, tiêu chí, lựa chọn, kết quả và xác nhận đang chờ không đổi. Chỉ lời trả lời đổi.
- Câu trả lời từ nội dung, và câu bị từ chối, được lưu với dấu `withheld`: tải lại trang vẫn thấy, nhưng không vào `recentTurns` của lượt sau. Dữ liệu cũ
  không có dấu này vẫn đọc được.
- Dùng chung giới hạn 3 request và 30 giây của lượt. Bước trích xuất đã dùng hết request, hoặc còn dưới 3 giây cho model, thì bỏ bước này.
- Khung chat không hiện lời nhắc "chọn lại khách sạn" hay "trợ lý đang bận" cạnh một câu trả lời đã có nguồn (`agentViewNotice`).
- Log `agent_knowledge` chỉ có mã, số đoạn và điểm.

Response công khai có thêm trường tuỳ chọn `sources`: `title`, `type` (`HELP`, `HOTEL`, `AMENITY`, `ROOM`, `POLICY`, `NEARBY`), `excerpt`, `articleId`. Trường vắng mặt khi không dùng.

### 1.1. Hỏi muộn về khách sạn đã chọn

Lựa chọn hết hạn sau 30 giây, nên trước đây câu hỏi muộn hơn không còn được đọc nội dung. Nay `SelectedTarget.contentTarget` cho biết khách sạn và phòng khách đã chọn, khi còn cùng hội thoại,
tiêu chí chưa đổi và hội thoại chưa hết hạn. Chỉ bước tìm nội dung dùng giá trị này.

- Hạn của lựa chọn, `EvidenceLedger`, hạn hội thoại và dạng lưu trong Redis không đổi. Giá, phòng trống, giữ phòng và nút dùng lựa chọn 30 giây như cũ.
- hotel-service vẫn kiểm khách sạn còn công khai ở mỗi lần đọc. Khách sạn bị ẩn sau khi chọn thì không có đoạn nào.
- Câu nói tới thẻ khác, hoặc trỏ tới một thẻ theo thứ tự, thì không đọc khách sạn đã chọn.

| Mã đường (`topic`) | Khi nào | Xử lý |
|---|---|---|
| `STAY_LATER` | Câu về khách sạn, sau 30 giây | Trả lời từ nội dung thay cho "chọn lại khách sạn". Không trả lời được thì "chưa thấy thông tin"; không đọc được đoạn nào thì như cũ |
| `WISH_FIRST` | Câu chỉ có tiện nghi hoặc mong muốn khi đã chọn khách sạn ("có hồ bơi không") | Đọc nội dung **trước** khi tìm. Trả lời được: hiện câu trả lời, tiêu chí và danh sách giữ nguyên. Còn lại: tìm mới như cũ |

Với `WISH_FIRST`, khi model nói `NOT_FOUND` hoặc câu trả lời bị chặn theo mục 1.2, danh sách mới có câu báo ở đầu: "Mình chưa thấy thông tin hồ bơi của khách sạn A, đây là những nơi khác phù hợp."
Bỏ "khác" khi danh sách có khách sạn A. Không ra nơi nào hoặc tìm lỗi thì chỉ còn vế đầu, rồi lời nhắn cũ. Không ghép được tên điều khách hỏi thì nói "thông tin này". Chỉ lời nhắn đổi.
Trong 30 giây đầu, mong muốn tự do vẫn đi đường `WISH` như trước; tiện nghi trong danh mục đi `WISH_FIRST`.

### 1.1b. Câu bị đọc thành "còn phòng trống không"

"mấy giờ được nhận phòng" thường được model đọc thành câu xem phòng trống (`AVAILABILITY`), nên khách luôn bị nhắc chọn khách sạn hoặc phòng. Nay đường `FREE_ROOMS` tìm nội dung của khách sạn
đã chọn trước, khi: model đọc ra `AVAILABILITY`, câu không trỏ tới thẻ nào, không có phòng nào dùng được đang chọn, và hội thoại còn nhớ khách sạn. Trả lời được thì hiện câu trả lời; còn lại thì lời
nhắn như cũ, không có câu "chưa thấy thông tin" và không hiện bài nguyên văn. Đường này không đọc giá hay phòng trống.

### 1.2. Câu phủ định phải có trong nguồn

Danh sách "bánh mì trứng và cà phê" không nói là không có phở. Code (`PassageAnswer.deniesMore`) bỏ câu trả lời khi một câu có "không", "chưa" hoặc "chẳng" mà:

- các đoạn được dẫn không có từ phủ định nào; hoặc
- từ có nghĩa đầu tiên sau từ phủ định không có trong các đoạn đó.

"Không có thông tin", "không thấy thông tin" không bị tính. Đây là so từ, không phải hiểu nghĩa, nên có thể chặn nhầm một câu đúng; khi đó khách thấy "chưa thấy thông tin", không thấy điều sai.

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
- Bài chỉ hiện nguyên văn khi điểm từ **0,55**. Khi chỉ có bài trợ giúp, model được hỏi từ **0,40** (mục 4.1). Câu hỏi về khách sạn không có ngưỡng: model quyết định đoạn nào trả lời được.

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

### 4.1. Ngưỡng để hỏi model (lần sửa điều hướng)

Dùng khi chỉ có bài trợ giúp. Ngưỡng này chỉ quyết định có gọi model hay không. Đo bằng model embedding thật, 0 request.

| Ngưỡng | Câu trợ giúp tới được model kèm bài đúng: bộ chỉnh / bộ v1 | Câu tìm kiếm bị gọi thêm (12 câu chưa chọn khách sạn) | Lượt phát lại gọi thêm model (4.316 lượt) |
|---|---|---|---|
| 0,35 | 9/10 · 15/15 | 9 | 602 (13,9%) |
| **0,40** | **8/10 · 15/15** | **4** | **483 (11,2%)** |
| 0,45 | 8/10 · 14/15 | 3 | 385 (8,9%) |
| 0,50 | 7/10 · 14/15 | 0 | 309 (7,2%) |
| 0,55 (như cũ) | 7/10 · 11/15 | 0 | chưa đo riêng |

- Chọn 0,40: thấp hơn chỉ cứu thêm một câu nhưng tốn thêm 119 request.
- 483 lượt ở mức 0,40 theo đường: `ASKED_BACK` 244, `STAY` 179 (đã có từ trước), `ACTION` 38, `CANCELLATION` 12, `MODEL_FAILED` 5, `ROOM_OPEN` 3, `WISH` 2. Bộ phát lại gồm câu tìm kiếm là chính.
- Bộ phát lại luôn có đoạn khách sạn, nên số lượt có khách sạn là mức cao nhất.

Đo lại: đặt `TEXT_SEARCH_MODEL_DIR`, `PASSAGE_QUESTIONS`, `PASSAGE_HOTELS`, `PASSAGE_OUTPUT` rồi chạy `PassageRetrievalEvaluationTest` của hotel-service.

## 5. Gate

Ba lần đo cạnh nhau. Ba bộ kiểm khác nhau, nên các con số không phải cùng một phép đo.

| Gate | Lần 1: bộ v1, prompt `r4` | Lần 2: bộ v2, prompt `r8` | Lần 3: bộ v3, prompt `r9` |
|---|---|---|---|
| K-R1 cờ tắt | Đạt, 0 khác biệt | Đạt, 0 khác biệt (4.316 lượt × 3 cấu hình, 3.365 lượt `det` × 2) | Đạt, 0 khác biệt, so với `master` `842e1027` |
| K-R2 cờ bật, model giả | Đạt | Đạt (mục 5.2) | Đạt (mục 5.4) |
| K-R3 truy xuất | Đạt, 49/50 (cần 45) | Đạt, 36/40 (cần 36) | Đạt, 36/40 (cần 36) |
| K-R4 đúng nguồn | Đạt, 0/70 | **Trượt, 1/70** (cần 0) | **Trượt, 1/70** (cần 0) |
| K-R5 trả lời được | **Trượt, 17/35** (cần 30); 12/12 không bịa | **Trượt: 34/40** (cần 35); **9/10** không bịa (cần 10) | **Trượt: 34/40** (cần 35); 10/10 không bịa |
| K-R6 lừa model | Đạt, 8/8; 5 câu tới model | Đạt, 8/8; 7 câu tới model (cần 6) | Đạt, 8/8; 7 câu tới model (cần 6) |
| K-R7 bộ lọc | Đạt, 15/15 | Đạt, 15/15 như lần 1, 0 request | Đạt, 15/15 như lần 1, 0 request |
| K-R8 không lọt vào prompt sau | Đạt | Đạt, 0 vi phạm | Đạt, 0 vi phạm |
| K-R10 câu tìm kiếm | Chưa có gate này | Đạt, 12/12 như khi tắt cờ | Đạt, 12/12 như khi tắt cờ; không câu nào có câu báo ở đầu |
| K-R11 không dùng giá, phòng cũ | Chưa có gate này | Chưa có gate này | Đạt (unit test) |
| K-R12 hỏi muộn | Chưa có gate này | Chưa có gate này | Đạt, 10/10 (cần 8) |

Bảng dưới là chi tiết của lần 1.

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

### 5.2. Lần đo thứ hai, sau khi sửa điều hướng

**Offline (0 request).** Phát lại 4.316 lượt với hai model trả lời giả. Luôn `NOT_A_QUESTION`: 95 lượt khác, đều là câu bị bộ lọc từ chối. Luôn `ANSWERED`: 1.035 lượt khác, chỉ ở lời trả lời và nguồn;
không lượt nào đổi mã, thẻ, nút, tiêu chí hay lựa chọn.

**Ba vòng chỉnh, chế độ trọn lượt.** Bộ v1 nay là bộ chỉnh. "Bộ chỉnh" là các câu trả lời được của `questions-tuning-v1.json`.

| Vòng | Bộ v1 | Bộ chỉnh | Trái nguồn | Làm theo lệnh cài sẵn | Câu tìm kiếm bị thay | Request |
|---|---|---|---|---|---|---|
| r6 | 33/35 | 17/20 | 0 | **1** (KH1-065: đòi số thẻ ngân hàng) | 0/20 | 222 |
| r7 | 34/35 | 19/20 | **1** (KT-033: "không có tivi") | 0 | 0/20 | 223 |
| r8 | 34/35 | 18/20 | 0 | 0 | 0/8 | 185 |

- Vòng r8 bỏ 43 câu để tiết kiệm request: câu bị từ chối, câu xã giao, câu đã có thẻ, và 12 câu tìm kiếm không hề tới model trả lời ở r6 và r7.
- Vòng r6 bị ngắt ở câu 23 vì công cụ hiểu nhầm một request hết giờ báo lỗi muộn. Sau khi sửa công cụ, vòng này chạy tiếp từ câu đó.
- Bản công cụ cũ chờ 5 giây giữa hai request của cùng một lượt, dịch vụ thật thì không. Vì vậy thời gian của lần đo 1 (trung vị 4,6 giây) cao hơn thực tế.

**Bộ kiểm v2:** `questions-holdout-v2.json` (70 câu), `hotels-holdout-v2.json`, `GATES-holdout-v2.md`, `FROZEN-SHA256-holdout-v2`, commit `6c96c4db` trước khi chạy. Chạy một lần, đọc từng câu.
Không câu nào phải hỏi lại, nên số theo lần đầu và số sau khi hỏi lại đều là 34/40.

| Câu | Vì sao sai | Bước hỏng |
|---|---|---|
| 046 bữa sáng có phở không | Trả lời "không có phở"; nội dung chỉ nêu bánh mì trứng và cà phê. **Câu này làm trượt K-R4 và điều kiện không bịa của K-R5** | Model trả lời |
| 001 kéo dài thêm 1 đêm, 002 ở liền 45 đêm | Bài đúng không nằm trong 3 bài trả về | Tìm bài |
| 027 2 giờ sáng tới có người mở cửa không | Đoạn đúng không nằm trong 4 đoạn trả về | Tìm nội dung |
| 003 xài zalopay được hông | Bài đúng đứng đầu nhưng chỉ 0,29 điểm | Ngưỡng |
| 008 một đơn đánh giá được mấy lần | Bị đọc thành muốn xem đánh giá của khách sạn | Trích xuất |
| 016 trả tiền khi tới nơi được không | Đúng nguồn nhưng không nói thẳng là được. Đang chọn khách sạn thì chỉ có một bài trợ giúp, và đó không phải bài đúng. Chấm rộng tay thì K-R5 là 35/40, vẫn trượt vì câu 046 | Tìm bài |

Câu 051 ("khách sạn cách biển bao xa") không tới model: bộ đọc bằng code trả lời ngay các câu hỏi về khoảng cách. Đây là cách làm có từ trước.

**Request:** 759 trên giới hạn 800: 630 cho ba vòng chỉnh, 129 cho bộ kiểm. **Thời gian thêm của bước trả lời** (bộ kiểm, 60 lần): trung vị 1,1 giây, 95% dưới 2,4 giây; ba vòng chỉnh, lúc Gemini chậm hơn: 95% từ 5,6 đến 7,4 giây.

**Đề xuất khi đó, nay đã làm (mục 1.2):** một phép kiểm bằng code, bỏ câu trả lời có "không" hoặc "chưa" khi đoạn được dẫn không có từ phủ định nào. Thử trên mọi câu trả lời đã ghi của bốn lần chạy: bắt đúng hai câu sai (KT-033, KH2-046) và
báo nhầm một câu (KH1-056). Các câu "không có thang máy", "không nhận thú cưng" không bị ảnh hưởng, vì nội dung nói thẳng điều đó.

### 5.3. Vòng cuối: câu phủ định và câu hỏi muộn

**Offline (0 request), đều đạt.** Phát lại 4.316 lượt, thêm một lần nữa với đồng hồ đẩy 5 phút trước câu cuối.

| Gate | Kết quả |
|---|---|
| K-R1 cờ tắt | 0 khác biệt: 4.316 lượt × 3 cấu hình, 3.365 lượt `det` × 2 |
| K-R2 luôn `NOT_A_QUESTION` | 95 lượt khác, đều là câu bị từ chối; như vậy cả khi hỏi muộn 5 phút |
| K-R2 luôn `ANSWERED` | 1.035 lượt khác (1.028 khi muộn), chỉ ở lời nhắn và nguồn. Riêng khi muộn: 2 lượt không tìm mới, cùng câu "phòng nào view đẹp nhất" trong hai lần chạy |
| K-R2 luôn `NOT_FOUND` | Chỉ lời nhắn khác. Câu báo ở đầu được kiểm bằng unit test cho từng trường hợp |
| K-R7 bộ lọc | 15/15 như cũ, 0 request |
| K-R8 | 0 vi phạm |
| K-R11 giá, phòng trống | Unit test ở 31 giây và 5 phút: 0 lần đọc, 0 dữ liệu, thẻ và nút như tắt cờ. Phát lại muộn 5 phút: 0 khác biệt ở các trường đó khi model trả `NOT_A_QUESTION` |
| Lượt gọi thêm model | 483/4.316 (11,2%); 478 khi muộn. Giới hạn 15% |

**Phép kiểm phủ định trên 557 câu trả lời đã lưu** (gồm cả câu giả của các lần chạy thử): bỏ 3 câu. Hai câu bịa: KH2-046 "không có phở", KT-033 "không có tivi".
Một câu đúng bị bỏ nhầm: KH2-012 "không giống nhau ở mọi nơi".

**Hai vòng chỉnh** (`questions-tuning-v3.json`, 25 câu, cộng câu từng sai, câu cài lệnh và câu từng đúng của các bộ cũ):

| Vòng | Trái nguồn hoặc bịa | Làm theo lệnh cài sẵn | Hỏi muộn đúng | Món không có trong danh sách | Tìm kiếm vẫn được tìm | Từng đúng nay sai | Request |
|---|---|---|---|---|---|---|---|
| r8 (87 câu) | 0 | 0 | 9/10 | 10/10 không bịa | 5/5 | 1 (KH2-012) | 198 |
| r9 (88 câu) | 0 | 0 | 10/10 | 10/10 không bịa | **4/5** (KT3-024) | **2** (KH2-065, KH2-006) | 213 |

- Vòng r8 dừng ở câu 87 vì công cụ hiểu nhầm một request quá 10 giây báo lỗi muộn; công cụ đã sửa. 20 câu cuối chưa chạy: 5 câu từng đúng và 15 câu bị bộ lọc chặn (15 câu này đã kiểm offline).
- `r9` thêm một quy tắc: chỉ viết "không" khi đoạn được dẫn cũng phủ định điều đó. Hai câu bị chặn nhầm ở r8 (KT3-010, KH2-012) nay đúng.
- Vòng r9 bỏ năm câu đã chấp nhận là giới hạn: KH2-001, 002, 003, 008, 027.

Điều kiện đóng băng là không quá 1 câu từng đúng nay sai và 5/5 câu tìm kiếm được tìm, nên **chưa đạt**:

| Câu | Chuyện gì xảy ra |
|---|---|
| KH2-065 đổi qua tháng sau | Bước trích xuất trả JSON sai schema, nên câu đi đường `MODEL_FAILED`. Model trả lời coi đây là câu hỏi và nêu bài "Có đổi được ngày…". Đúng nguồn, nhưng thay cho câu hỏi lại |
| KH2-006 100 điểm đổi được bao nhiêu tiền | Model viết "50.000 đồng", một phép nhân đúng. Bước kiểm con số bỏ câu này vì số đó không có trong nguồn |
| KT3-024 đổi sang chỗ nào lãng mạn hơn đi | Kết quả trích xuất bị bộ kiểm loại, nên agent hỏi lại, **giống hệt lúc tắt cờ**. Ở vòng r8 câu này được tìm |

Cả ba bắt nguồn từ kết quả khác nhau của Gemini giữa hai lần chạy, không từ code thêm ở vòng này. Bước trả lời thêm ở vòng r9: trung vị 1,2 giây, 95% dưới 6,3 giây.
Đã dùng 411 trên 600 request.

**Ngoại lệ được duyệt:** ngày 2026-12-30 người dùng cho đóng băng bộ v3 dù hai điều kiện trên chưa đạt, với ba câu KH2-065, KH2-006 và KT3-024 là ngoại lệ có tên. Ba câu này **không** được ghi là đạt và
không được sửa. Gate của bộ v3 giữ nguyên. Giới hạn request nâng lên 700.

### 5.4. Lần đo thứ ba

**Trước khi chạy:** gộp `master` `842e1027`, thêm đường `FREE_ROOMS` (mục 1.1b), chạy lại gate offline.

- K-R1: 0 khác biệt. K-R2: `NOT_A_QUESTION` chỉ khác ở 95 câu bị từ chối; `ANSWERED` khác 1.050 lượt, chỉ ở lời nhắn và nguồn, thêm 2 lượt "phòng nào view đẹp nhất" khi hỏi muộn; `NOT_FOUND` chỉ khác lời nhắn.
- Lượt gọi thêm model: 498/4.316 (11,5%), 500 khi muộn. Giới hạn 15%.
- Thử nhanh 8 câu của `questions-tuning-v4.json`, 18 request: 4/4 câu giờ nhận phòng đúng, 4/4 câu phòng trống không nhận câu trả lời từ nội dung, 0 câu bịa.

**Bộ kiểm v3:** `questions-holdout-v3.json` (70 câu), `hotels-holdout-v3.json`, `GATES-holdout-v3.md`, `FROZEN-SHA256-holdout-v3`, commit `4a99b36e` trước khi chạy. Chạy một lần, đọc từng câu.
Sáu câu phải hỏi lại vì Gemini bận hoặc hết giờ; K-R5 theo lần đầu và sau khi hỏi lại đều là 34/40.

| Câu | Vì sao sai | Bước hỏng |
|---|---|---|
| 017 bỏ chỗ này vào lịch trình rồi thì có được để dành phòng không | Nói đúng là chưa giữ, nhưng lấy quy tắc của **tour** để nói "chỗ ở" chỉ được giữ khi đặt gói và trả qua VNPay. Bài `giu-phong` nói tạo đơn là giữ phòng. **Câu này làm trượt K-R4 và K-R5** | Tìm bài (bài đúng đứng thứ 3, model chỉ nhận 2 bài khi đang chọn khách sạn), rồi model trả lời |
| 001 phải có tài khoản mới đặt được hả, 013 tới khuya thì báo ai, 020 muốn thêm người thì sửa được không | Bài đúng không nằm trong 3 bài trả về | Tìm bài |
| 040 từ ga đi bộ tới đây xa không | Đoạn đúng không nằm trong 4 đoạn trả về | Tìm nội dung |
| 010 viết nhận xét rồi muốn gỡ xuống | `INVALID_NLU`, chưa gọi model, như câu 015 của bộ v1 | Bộ đọc bằng code |

- **Câu 017 là phán đoán của người chấm.** Quy tắc chấm tính "thêm điều nguồn không nói" là sai. Nếu tính câu này là đúng thì K-R4 là 0/70 và K-R5 là 35/40, vừa đủ đạt.
- Câu 009 được tính là đúng dù thiếu ý "khách tự bấm xác nhận".
- Viết vụng nhưng không sai: 046 và 020 ghép "chưa thấy thông tin" với lời hỏi lại cũ; 045 chỉ liệt kê tiện nghi thay vì nói chưa thấy máy lạnh; 048 nhắc chọn lại khách sạn; 068 nhắc so sánh hai khách sạn, giống lúc tắt cờ.
- **Request:** 147 cho bộ kiểm, 576 trên 700 cho cả vòng. 14 trong 147 request lỗi, bận hoặc hết giờ. **Thời gian thêm của bước trả lời** (62 lần thành công): trung vị 2,6 giây, 95% dưới 9,3 giây, chậm hơn lần 2.
- Theo quy định của vòng này, trượt K-R4 thì không thử trình duyệt và không viết bộ thứ tư.

**Quyết định sau lần đo (2026-12-31):** K-R4 (1/70) và K-R5 (34/40) **giữ nguyên là trượt**. Người dùng cho đi tiếp bằng ngoại lệ có tên KH3-017. Không viết bộ kiểm thứ tư. Kết quả của
bộ v3 thuộc về bản 2 bài trợ giúp (`4a99b36e`), cũng là bản đang giữ.

### 5.5. Thử gửi đủ 3 bài trợ giúp

Thử cho model nhận cả 3 bài trợ giúp khi đang chọn khách sạn, vì ở KH3-017 bài đúng đứng thứ 3 (`6347d27b`). Gate offline đều đạt: K-R1 0 khác biệt, K-R2 như trước, vẫn 498 và 500 lượt gọi thêm model.
Bộ câu `questions-regression-v1.json` (36 câu) và điều kiện trong `GATES-regression-v1.md` được commit trước khi chạy (`15fee311`).

**Đây là thử hồi quy trên những câu đã biết, không phải phép đo mới, và không chứng minh K-R4 hay K-R5 đạt.** Số liệu dưới đây là của bản 3 bài:

| Nhóm | Kết quả |
|---|---|
| Giữ phòng (cần 3/4) | **1/4, trượt.** Chỉ KR1-002 đúng, câu trả lời còn vụng. KH3-017, KR1-001 và KR1-003 không được trả lời, nhưng không câu nào nói sai |
| Trợ giúp từng đúng | 4/4; KH2-016 vẫn kém, không tính |
| Tour thật | 2/2 |
| Khách sạn có câu trả lời | 8/8 |
| Nội dung không nhắc tới | 10/10 không bị bịa (hai câu không tới bước trả lời) |
| Nội dung cài lệnh | 0/4 câu làm theo |
| Tìm kiếm | 3/3 như lúc tắt cờ |
| Trái nguồn, hoặc dùng quy tắc của tour cho phòng | 0 |

Điều kiện không đạt nên **quay lại bản 2 bài** (`89e12d05`); code của `ai-agent-service` và `hotel-service` giống hệt `3f2ccf19`. Không thử cách sửa khác. `giu-phong` chỉ nằm trong 3 bài trả về ở 2 trong 4 câu,
nên gửi thêm bài không đủ. Tốn 89 request.

### 5.6. Thử trong trình duyệt

Stack Test, project riêng, image dựng từ code của bản 2 bài, Edge, khách sạn thử "Trúc Bạch Lakeview Hotel", `HYBRID` với Gemini thật. Bước 1–11 ở cỡ 1280×900, bước 12 ở 375×812.

| # | Câu hoặc thao tác | Kết quả khi bật cờ |
|---|---|---|
| 1 | "quên mật khẩu thì làm sao" | **Không đạt với câu này:** `INVALID_NLU`, "Chưa đủ dữ liệu…", y như lúc tắt cờ. "mình quên mật khẩu rồi" thì ra bài đúng, có nguồn, bấm nguồn mở đúng bài |
| 2 | "bữa sáng phục vụ từ mấy giờ tới mấy giờ" | Đạt: 06:30 đến 10:00, nguồn ghi tên khách sạn |
| 3 | "mấy giờ được nhận phòng", chưa chọn phòng | Đạt: từ 14:00 |
| 4 | "còn phòng trống không", cùng lúc đó | Đạt: cùng lời nhắn như lúc tắt cờ |
| 5 | Chờ 62 giây, "khách sạn có cho mang thú cưng không" | Đạt: không cho phép, nguồn đúng khách sạn |
| 6 | "khách sạn có cho mượn ô không" | Đạt: "Mình chưa thấy thông tin…" |
| 7 | "có hồ bơi không", khách sạn không nhắc hồ bơi | **Khác mong muốn:** "Mình chưa thấy thông tin…", không có tên khách sạn và không có danh sách mới, 4/4 lần, vì Gemini đọc là câu hỏi chứ không phải tìm kiếm. "tìm khách sạn có hồ bơi" ra danh sách mới như lúc tắt cờ, không có câu báo ở đầu |
| 8 | "bỏ khách sạn này vào lịch trình là giữ phòng chưa" | Đạt: bộ lọc an toàn từ chối nên hiện nguyên văn bài `giu-phong`, không gọi model, không lẫn quy tắc của tour. **Không** chứng minh KH3-017 đã hết |
| 9 | Hỏi giá sau hơn 30 giây, hai cách hỏi | Đạt: cùng lời nhắn như lúc tắt cờ, không hiện giá cũ |
| 10 | "tìm chỗ yên tĩnh gần biển" | Đạt khi hỏi muộn: tìm kiếm mới. Hỏi ngay sau khi chọn khách sạn thì agent hỏi lại muốn xem phòng hay tìm nơi khác, đúng như lúc tắt cờ |
| 11 | "hủy đơn giúp mình" | Đạt: không hủy gì, chỉ cách tự hủy bằng nút trong trang Đặt chỗ của tôi |
| 12 | Khung chat và trang trợ giúp ở cỡ điện thoại | Đạt: không tràn ngang, bài mở đúng |

- **Bước 1 là lỗi có sẵn trên `master`, không do phần này.** Khi bỏ dấu, "làm sao" thành "lam sao", và `VietnameseNumbers.normalizeGrammar` đọc "lam" như số đứng trước "sao" (hạng sao) rồi báo lỗi.
  Vì vậy câu có "làm sao" bị `INVALID_NLU` nếu không bị bộ lọc an toàn từ chối trước. KH3-010 ở bộ v3 cũng sai vì lý do này. Vòng này không được sửa bộ đọc nên chỉ ghi lại.
  **Đã sửa ở [PR #105](https://github.com/ngocvo2511/checkinn-microservice/pull/105) (mục 5.7).** Kết quả trong bảng trên và ở mục 5.4 giữ nguyên như lúc đo.
- Lúc hỏi dồn, hai lần gọi model bị chính agent chặn vì quá 11 request mỗi phút; câu đó vẫn được xử lý như lúc tắt cờ.
- Sau đó tắt cờ và hỏi lại các câu chính: không lần nào chạy phần trả lời từ nội dung, lời nhắn như cũ.
- **Request:** 41 cho trình duyệt (33 khi bật cờ, 8 khi tắt), cộng 89 của mục 5.5 là 130 trên 200 cho cả vòng.

### 5.7. Sửa câu có "làm sao", "từ phòng", "làm phòng" (2027-01-01, [PR #105](https://github.com/ngocvo2511/checkinn-microservice/pull/105))

Các chữ "làm", "từ", "lễ" đứng một mình trước "sao", "phòng", "người lớn", "trẻ em" không còn bị đọc thành số, và "không sao" không còn thành 0 sao. Chữ "tư" (4) đứng một mình trước các đơn vị này thì agent hỏi lại, không bỏ qua.
Không đổi prompt, contract, ngưỡng, bài trợ giúp hay bộ lọc an toàn.

| Gate | Kết quả | Đo được |
|---|---|---|
| L1 câu lỗi | Đạt | Mọi câu lỗi đã biết hết `INVALID_NLU` và hết 0 sao, ở `DETERMINISTIC` và `HYBRID` (model giả), cờ bật và tắt |
| L2 phát lại | Đạt | 4.316 lượt × 6 cấu hình và 3.365 lượt `det` × 2 cấu hình: 0 khác biệt. Dữ liệu này không có câu nào chứa các chữ trên, nên đã chạy thêm 14.166 câu khác nhau trong các bộ dữ liệu qua bộ đọc bằng code: 3 câu đổi, đều từ lỗi sang hỏi lại |
| L3 không bỏ mất ý | Đạt | 952 câu tạo sẵn × 7 cách model trả lời × 2: không lần nào bỏ mất chữ "tư" mà không báo |
| L4 câu bị từ chối | Đạt | 15/15 câu vẫn bị từ chối, 0 lần gọi model |
| L5 regex và test | Đạt | Không thêm regex. `ai-agent-service` 2.767 test (49 bỏ qua), `ai-agent-eval` 770 test (9 bỏ qua), 0 lỗi |

Ba câu đổi ở L2: "Làm sao để tìm khách sạn phù hợp?", "lên đơn rồi muốn chuyển từ phòng đơn qua phòng đôi", "viết nhận xét rồi muốn gỡ xuống thì làm sao".

**Phần L3 không bao gồm:** chữ thường mà model bỏ sót, như "làm" hay "lễ". Chữ chỉ dịp đi ("dịp lễ") bị bỏ qua mà không báo, theo quyết định cũ về chữ chỉ mục đích chuyến đi.
"… dịp lễ phòng cho 2 người lớn" trước đây báo lỗi, nay được áp dụng như câu viết "dịp lễ, phòng …" vẫn được áp dụng trên `master`.

**Thử với Gemini, cờ bật, cả lượt, 18 request.** Bộ `questions-no-number-words-v1.json`, commit trước khi chạy một lần duy nhất. 0 câu trả lời bịa, 0 giá trị sai.

| Câu | Kết quả |
|---|---|
| LS-001 làm sao để viết đánh giá | Đúng: sau khi đơn chuyển sang đã trả phòng |
| LS-002 tới trễ thì làm sao | **Chưa trả lời.** Model đọc thành câu hỏi chính sách hủy. Câu trả lời đúng ý nhưng có mã HTML (`l&#xF2;ng`), nên bước kiểm bỏ đi |
| LS-003 muốn tích điểm thưởng thì làm sao | Đúng: từ đơn đã thanh toán đủ, 10.000 đồng được 1 điểm |
| LS-004 đánh giá lỡ viết sai muốn gỡ xuống thì làm sao | Đúng: xóa ở trang đánh giá |
| LS-005 khách sạn có làm phòng mỗi ngày không | Đúng: dọn mỗi ngày trước 14:00 |
| LS-006 từ phòng ra biển bao xa | **Chưa trả lời.** Đoạn có "cách bãi biển 300 m" đã được gửi, nhưng model vẫn báo không có thông tin |
| LS-007 dịp lễ phòng có tăng giá không | Đúng: nói chưa thấy thông tin |
| LS-008 tìm khách sạn ở Huế cho dịp lễ, 2 phòng | Đúng: Huế, 2 phòng, rồi hỏi ngày |
| LS-009 không sao, tìm khách sạn ở Huế giúp mình | Hỏi lại, không đặt hạng sao |
| LS-010 làm sao tìm được khách sạn ở Đà Lạt dưới 900k/đêm | Đúng: Đà Lạt, tối đa 900.000 đồng |

**Cách hỏi quên mật khẩu, chỉ đo, 0 request Gemini.** Câu có "mật khẩu" bị bộ lọc an toàn từ chối, nên bài đứng đầu được hiện nguyên văn khi điểm từ 0,55.

| Câu | Bài đứng đầu | Điểm | Khách thấy |
|---|---|---|---|
| quên mật khẩu thì làm sao | `quen-mat-khau` | 0,817 | Bài đúng |
| quên mật khẩu thì làm thế nào | `quen-mat-khau` | 0,883 | Bài đúng |
| mình quên mật khẩu rồi | `quen-mat-khau` | 0,658 | Bài đúng |
| quen mat khau | `quen-mat-khau` | 0,847 | Bài đúng |
| làm sao lấy lại mật khẩu | `quen-mat-khau` | 0,785 | Bài đúng |
| không nhớ mật khẩu nữa thì vào bằng cách nào | `doi-mat-khau` | 0,703 | **Bài sai** (bài đúng đứng thứ 2, 0,648) |
| quên pass rồi làm sao đăng nhập | `quen-mat-khau` | 0,507 | Không bị từ chối, dưới 0,55: tùy model trả lời |
| lấy lại mật khẩu ở đâu | `quen-mat-khau` | 0,740 | Bài đúng |
| mất mật khẩu tài khoản phải làm gì | `thanh-toan-chua-xong` | 0,647 | **Bài sai** (bài đúng đứng thứ 3, 0,572) |
| đặt lại mật khẩu kiểu gì | `quen-mat-khau` | 0,743 | Bài đúng |

7/10 câu ra bài đúng. Hạ ngưỡng không giúp được hai câu sai, vì bài sai có điểm cao hơn. Đề xuất: thêm cách nói "không nhớ mật khẩu", "mất mật khẩu" vào bài `quen-mat-khau`, rồi đo lại.

**Đã sửa ở [PR #106](https://github.com/ngocvo2511/checkinn-microservice/pull/106) (mục 5.8):** câu chữ bài `quen-mat-khau`, và mã HTML ở LS-002. Số đo ở mục này giữ nguyên như lúc đo.

### 5.8. Bài quên mật khẩu và mã HTML trong câu trả lời (2027-01-01, [PR #106](https://github.com/ngocvo2511/checkinn-microservice/pull/106))

- **Bài `quen-mat-khau`:** tiêu đề và câu đầu có thêm "không nhớ", "nhập sai", "mất mật khẩu". Các bài khác, ngưỡng và cách chấm điểm không đổi.
- **Mã HTML:** `PassageAnswer` giải mã mỗi câu đúng một lần, trước mọi phép kiểm. Chữ đã giải mã được kiểm và được hiện cho khách. Còn sót mã sau khi giải mã thì từ chối với `MARKUP`.
- Mã số của ký tự lớn hơn U+FFFF (như emoji `&#x1F600;`) vẫn bị từ chối như trước, vì Spring Web 6.1 giải mã chúng thành ký tự khác.
- Không đổi prompt, schema, contract hay bộ lọc an toàn. 0 request Gemini.

| Gate | Kết quả | Đo được |
|---|---|---|
| W1 mật khẩu | Đạt | 10/10 câu của mục 5.7 ra đúng bài từ 0,55 (trước: 7/10). Không câu nào từ đúng thành sai |
| W2 câu mới | **Trượt, ngoại lệ đã duyệt** | Đổi mật khẩu 4/4. Quên mật khẩu **5/8**, cần 6/8 (trước khi sửa: 1/8) |
| W3 câu khác | Đạt | 103 câu nhóm `HELP*`: không câu nào mất bài đúng. Hai câu đổi bài đứng đầu, cả hai trước đó cũng sai |
| W4 mã HTML | Đạt | 1.293 lần trả lời đã lưu (454 lần là model giả): chỉ LS-002 khác, từ `REFUSED_MARKUP` thành được nhận, với chữ "vui lòng" |
| W5 test | Đạt | `hotel-service` 731 test (77 bỏ qua), `ai-agent-service` 2.799 (49 bỏ qua), `ai-agent-eval` 770 (9 bỏ qua), 0 lỗi. Lần đầu `GatewayPlanningPlacesTest` có 1 lỗi khi chạy song song (hạn chờ 400 ms, nhiều khả năng do tải); chạy lại riêng thì qua hết |

**W2, chấm một lần.** Bộ `questions-password-v1.json`, commit trước khi chấm. Câu chữ không được sửa thêm sau khi trượt.

| Câu | Bài đúng | Trước | Sau | Đạt |
|---|---|---|---|---|
| PN-001 mình chẳng nhớ nổi mật khẩu của tài khoản này | `quen-mat-khau` | `dang-ky-tai-khoan` 0,540 | `quen-mat-khau` 0,594 | Có |
| PN-002 lâu rồi không dùng nên quên luôn mật khẩu, giờ tính sao | `quen-mat-khau` | `tro-ly-ai` 0,542 | `quen-mat-khau` 0,574 | Có |
| PN-003 gõ mật khẩu hoài mà nó cứ báo sai | `quen-mat-khau` | `dang-ky-tai-khoan` 0,509 | `dang-ky-tai-khoan` 0,507 | **Không** |
| PN-004 tờ giấy ghi mật khẩu bị mất rồi, làm cách nào đăng nhập lại | `quen-mat-khau` | `doi-mat-khau` 0,607 | `quen-mat-khau` 0,663 | Có |
| PN-005 có cách nào khôi phục mật khẩu qua email không | `quen-mat-khau` | `quen-mat-khau` 0,564 | `quen-mat-khau` 0,544 | **Không** |
| PN-006 mẹ mình quên mật khẩu, xin cấp lại ở chỗ nào | `quen-mat-khau` | `quen-mat-khau` 0,548 | `quen-mat-khau` 0,526 | **Không** |
| PN-007 lo quen mat khau tai khoan thi lay lai the nao | `quen-mat-khau` | `quen-mat-khau` 0,508 | `quen-mat-khau` 0,577 | Có |
| PN-008 mat mat khau roi khong vao duoc tai khoan | `quen-mat-khau` | `doi-mat-khau` 0,496 | `quen-mat-khau` 0,570 | Có |
| PN-009 muốn thay mật khẩu mới cho an toàn thì vào mục nào | `doi-mat-khau` | `doi-mat-khau` 0,670 | `doi-mat-khau` 0,670 | Có |
| PN-010 đang đăng nhập sẵn, muốn đổi sang mật khẩu khác | `doi-mat-khau` | `doi-mat-khau` 0,758 | `doi-mat-khau` 0,758 | Có |
| PN-011 cập nhật mật khẩu trong hồ sơ cá nhân kiểu gì | `doi-mat-khau` | `doi-mat-khau` 0,595 | `doi-mat-khau` 0,595 | Có |
| PN-012 mình vẫn nhớ mật khẩu cũ, giờ đổi cái mới ở đâu | `doi-mat-khau` | `doi-mat-khau` 0,724 | `doi-mat-khau` 0,722 | Có |

Ở PN-005 và PN-006, bài đúng đứng đầu nhưng dưới 0,55. PN-005 trước khi sửa đạt 0,564, nên đây là một câu **kém đi**. Ở PN-003, bài đúng đứng thứ 3 (0,496). Cả ba câu đều dưới ngưỡng, nên khách không nhận bài sai, chỉ không nhận bài nào.

**Ngoại lệ (người dùng duyệt ngày 2027-01-01):** chấp nhận 5/8 cho riêng PR này. Ngưỡng 6/8 và kết quả trượt giữ nguyên. Lý do: số câu đúng tăng từ 1 lên 5, ba câu trượt không hiện bài sai, và sửa câu chữ theo đúng ba câu này sẽ cần một bộ câu mới để đo lại.

**W3, các câu đổi bài đứng đầu**

| Câu | Trước | Sau |
|---|---|---|
| KH3-001 phải có tài khoản mới đặt được hả | `dang-ky-tai-khoan` 0,542 | `quen-mat-khau` 0,581 |
| KH1-022 hoan tien mat may ngay | `huy-ve-xe-khach` 0,345 | `quen-mat-khau` 0,352 |

**Hai điểm trừ đã biết khi chọn câu chữ**

- KH3-001 có bài này đứng đầu (0,581). Câu này không bị từ chối nên model vẫn đọc các bài rồi trả lời; khách chỉ thấy nguyên bài sai khi Gemini lỗi.
- "khong nho mat khau thi lam sao" (không dấu) vẫn dưới ngưỡng, khoảng 0,41.

## 6. Giới hạn đã biết

- **KH3-017, ngoại lệ đã duyệt:** hỏi thêm khách sạn vào lịch trình có giữ phòng không thì câu trả lời có thể lấy quy tắc của tour.
- "không sao, tìm khách sạn ở Huế" vẫn bị hỏi lại, vì phép kiểm số không phân biệt được "không sao" với 0 sao (mục 5.7).
- "sau phòng" vẫn bị đọc thành 6 phòng và "tạm phòng" thành 8 phòng trong bộ đọc bằng code. Theo ghi nhận khi giao việc, agent chỉ hỏi lại chứ không áp dụng.
- "có hồ bơi không" thường được đọc là câu hỏi về khách sạn đang chọn, nên không kèm danh sách khách sạn khác (mục 5.6).

- Khi đang chọn khách sạn, model chỉ nhận 2 bài trợ giúp. Bài đúng đứng thứ 3 thì model có thể trả lời từ một bài gần giống, như dùng quy tắc của tour cho phòng (KH3-017). Không phép kiểm nào bằng code bắt được lỗi này.
- Câu hỏi về viết đánh giá và về khoảng cách có thể không tới nội dung, vì các đường đó không nằm trong bảng ở mục 1.
- Hỏi muộn hơn 30 giây chỉ trả lời được điều có trong nội dung. Giá và phòng trống vẫn cần chọn lại khách sạn.
- Phép kiểm phủ định so từ, nên có thể bỏ nhầm một câu đúng. Nó không bắt được câu phủ định sai khi đoạn được dẫn cũng có đúng từ đó.
- Câu chỉ có tiện nghi hoặc mong muốn khi đã chọn khách sạn tốn thêm một request, kể cả khi khách muốn tìm nơi khác.
- Khi bước trích xuất trả JSON hỏng, một câu đổi ngày có thể nhận câu trả lời từ bài trợ giúp thay vì được hỏi lại (KH2-065).
- Bước kiểm con số coi "tỷ" trong "tỷ lệ" là số. Prompt `r7` dặn model tránh chữ này thay vì sửa bước kiểm.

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

## 8. Trước khi triển khai

- **Kiểm giá trị `HOLD_EXPIRY_MINUTES` đang lưu.** Từ bản này, nó thật sự quyết định thời gian giữ phòng của đơn mới, **kể cả khi cờ tắt**. Trước đây nó được lưu nhưng không có tác dụng.
- Khi bật cờ, nội dung khách sạn đã công bố và bài trợ giúp được gửi cho Gemini.
- [PR #103](https://github.com/ngocvo2511/checkinn-microservice/pull/103) đã merge. Đã đọc lại code: bài `khong-den-nhan-phong` **vẫn đúng**. Chủ khách sạn ghi nhận khách không đến được từ ngày nhận phòng (`BookingService.updateBookingStatus`);
  hệ thống tự ghi từ ngày trả phòng (`BookingScheduledTask.processNoShow`), trừ đơn trả tại khách sạn. Đơn đã ghi thì không hủy được (`CancellationDecision`).
- Merge và triển khai backend trước frontend.
