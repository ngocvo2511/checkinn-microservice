# Phase 10 — Sửa đọc sai giá và khoảng ngày "5 đến 8/12/2026"

Ngày 2026-12-24. Nhánh `fix/agent-nlu-price-and-day-range`, tạo từ `origin/master` `160d3ccc` (gọi là "master"). Làm offline, 0 request
Gemini. Prompt `v4-r11`, schema, contract v4, định tuyến và danh sách từ không đổi. "Hôm nay" trong các phép đo là 2026-11-20.

## Kết luận ngắn

- **Đã sửa bốn lỗi áp sai giá trị mà không hỏi lại:** A mất số 0 trong giá, B "1.500 nghìn" thành 1.500 đồng, C mất ngày đầu của
  "5 đến 8/12/2026" ở validator, và D "900.000 đồng" thành 900 đồng ở đường nhanh.
- **D là phần mở rộng.** Phép đối chiếu giá của gate F2 phát hiện lỗi này; người dùng duyệt sửa trong PR này ngày 2026-12-24.
- **Gate F1–F6 đều đạt.** Không có khác biệt nào với master ngoài A, B, C, D.
- **Regex giữ nguyên số lượng:** 205 vị trí, nhóm C 24. Hai regex định dạng được sửa tại chỗ.
- **Cần quyết:** còn sáu lỗi khác phát hiện thêm, chưa sửa (mục 5).

## 1. Trước và sau

"Nhanh" là `VietnameseParser`; "validator" là giá trị duy nhất `ExtractionValidator` chấp nhận từ model.

| Lỗi | Khách viết | Master | Nay | Đường bị sai |
|---|---|---:|---:|---|
| A | 1,05 triệu | 1.500.000 | 1.050.000 | cả hai |
| A | 1 triệu 50 nghìn; một triệu năm mươi nghìn | 1.500.000 | 1.050.000 | cả hai |
| A | 1 triệu 05 nghìn; 1,005 triệu | 1.500.000 | 1.005.000 | cả hai |
| A | 10,05 triệu | 10.500.000 | 10.050.000 | cả hai |
| A | 0,09 triệu | 900.000 | 90.000 | cả hai |
| A | 1tr05 | 1.500.000 | 1.050.000 | validator (đường nhanh hỏi lại) |
| B | 1.500 nghìn; 1.500 ngàn; 1,500 nghìn | 1.500 | 1.500.000 | cả hai |
| B | 1.050 nghìn | 1.500 | 1.050.000 | cả hai |
| B | 1.500k | 1.500 | 1.500.000 | validator (đường nhanh hỏi lại) |
| D | 900.000 đồng; 900,000 vnđ | 900 | 900.000 | nhanh (validator vốn đúng) |
| D | 900.5 đồng; 1.50 đồng | 900,5; 1,5 | hỏi lại | nhanh |

| Lỗi C, đoạn ngày | Master | Nay |
|---|---|---|
| 5 đến 8/12/2026; ngày 5 đến ngày 8/12/2026; ngày 5 đến ngày 8 tháng 12 năm 2026 | nhận 08/12, không có ngày trả | 05/12 → 08/12 |
| 5 đến 8/12 | nhận 08/12, cần xác nhận | 05/12 → 08/12, cần xác nhận |

**Lỗi C nguy hiểm hơn việc hỏi lại thừa.** Khi model chỉ báo ngày nhận 08/12, master chấp nhận và áp ngay, không bước kiểm nào chặn, vì
đoạn được báo đã phủ hết chữ số trong câu. Nay draft đó bị từ chối. Test `aLostFirstDayNeverReachesTheCriteria` đỏ trên master.

## 2. Cách sửa

- **A**, `VietnameseNumbers.normalizeGrammar`, chỉ phép thay cuối: thêm `(?<![0-9][.,](?=[0-9]))`. Hai phép "triệu rưỡi" và
  "triệu … nghìn" cố ý không thêm, để "1,2 triệu rưỡi" và "1,05 triệu 500 nghìn" tiếp tục bị hỏi lại.
- **B**, hàm mới `PriceExpressions.scaled`, kiểm chuỗi bằng code thường và dùng chung cho hai đường.
- **C**, `RelativeDateResolver.SHORT_RANGE`: chấp nhận " đến " và " đến ngày " bên cạnh dấu "-".
- **D**, `VietnameseParser`: với đồng/vnđ gọi thẳng `PriceExpressions.money`, tức đúng quy tắc của `amounts`; không đọc được thì hỏi lại.

### Các dạng "đồng" theo điều kiện duyệt

| Khách viết (…/đêm) | Đường nhanh | Validator |
|---|---|---|
| tối đa / dưới / từ 900.000 đồng, 900,000 vnđ | đọc đúng | đọc đúng |
| tối thiểu 900.000 đồng | hỏi lại (như master) | đọc đúng |
| từ 500.000 đồng đến 900.000 đồng | đọc đúng | đọc đúng |
| từ 500.000 đến 900.000 đồng (một đơn vị) | hỏi lại (như master) | từ chối, hỏi lại (như master) |
| 1.050.000 đồng, 1.200.000 vnđ | hỏi lại (như master), không đọc một phần của số | đọc đúng |
| 900.5 đồng, 1.50 đồng | hỏi lại | từ chối, hỏi lại |

## 3. Gate

| Gate | Kết quả |
|---|---|
| F1 | **Đạt.** Mọi dòng bảng A, B, C (và D) đúng ở đường áp dụng được, kiểm giá trị cuối trong tiêu chí |
| F2 | **Đạt.** 148.291 cách viết của các giá 10.000–20.000.000: 0 giá sai ở cả hai đường. Mọi cặp ngày của 13 tháng, "-" và bốn cách viết "đến", có và không năm: 0 khác nhau |
| F3 | **Đạt**, tính thêm nhóm D. 0 khác biệt không giải thích được; một nhóm 57 dòng cần đọc kỹ, xem mục 4 |
| F4 | **Đạt.** Dataset và replay lịch sử: 0 khác biệt. `PROBE3E-014` được nhận 05/10/2028 → 08/10/2028 |
| F5 | **Đạt.** `ai-agent-service` 1.741 test (1.634 + 107 mới), 49 bỏ qua; `ai-agent-eval` 749 test, 6 bỏ qua; 0 lỗi |
| F6 | **Đạt.** 205 → 205 vị trí, nhóm C 24 → 24; đúng hai vị trí nhóm A đổi nội dung |

Bản test đối chiếu giá trong repo dùng ít mốc giá hơn (chạy khoảng 5 giây thay vì 25 giây); bản đầy đủ đã chạy một lần với code cuối.

Bẫy ở mục 4 của đề bài đều có test. Trạng thái thật của khoảng ngược: "28-2/1/2027" và "từ 28 đến 2/1/2027" ở đường nhanh, cùng "vào
ngày 28 đến 2/1/2027" qua model với draft 28/01 → 02/01, đều trả `INVALID_CRITERIA` "Thời gian lưu trú phải từ 1 đến 30 đêm. Bạn xác nhận
lại…"; không áp gì. Draft đoán 28/12 hoặc chỉ báo 02/01 thì hỏi lại (`NLU_CLARIFICATION`).

## 4. Khác biệt với master

| Phép so | Số dòng | Khác |
|---|---:|---:|
| `det`, `dry` trên mọi dataset | 3.239 mỗi mode | 0 |
| `replay` câu trả lời thô của model (C2, 3c, 3e) | 3.778 | 1: `PROBE3E-014` |
| `direct` (validator, hai trạng thái) | 4.864 | 2: `PROBE3E-014` |
| Bộ câu sinh tự động của 3e | 34.314 | 0 |
| `ValidatorDraftSweep`, seed 11 và 20261224 | 200.000 | 0 |
| Bộ mới: câu giá/ngày/số lẻ có đáp án | 66.384 câu, 156.808 draft | xem dưới |

Các bộ cũ gần như không chứa bốn dạng lỗi nên 0 khác biệt chỉ cho thấy không hỏng chỗ khác. Bộ mới mới đo được phần sửa:

| Đường nhanh | Câu |
|---|---:|
| Sai → đúng nhờ A / B / cả hai | 1.081 / 6.130 / 1.245 |
| Sai → đúng nhờ D (42 câu có cả A hoặc B) | 1.084 |
| Đúng → khác, hoặc hỏi lại → sai | 0 |

| Validator | Draft |
|---|---:|
| Draft đúng: từ chối → nhận | 20.489 |
| Draft sai: nhận → từ chối | 11.107 |
| Vẫn từ chối, chỉ đổi lý do | 381 |
| Vẫn nhận, chỉ đổi cách ghi số ("1000000.0" → "1000000.000") | 4 |
| Từ chối → nhận với ngày trả khác đáp án | 57 |

**57 draft cuối** đều là "d/M đến hết d/M" ghép với "từ 1,05 đến 2 triệu", ví dụ "19/5 đến hết 27/5". Master từ chối cả câu chỉ vì lỗi A ở
phần giá. Phần ngày thì master vốn đã đọc là trả phòng 27/5 khi câu không có giá đó (mục 5, dòng 3). PR này không đổi cách đọc ngày ấy.

## 5. Phát hiện thêm, chưa sửa

Tất cả có sẵn trên master.

| # | Lỗi | Hậu quả |
|---|---|---|
| 1 | Đường nhanh bỏ số đếm đứng ngay sau dấu phẩy không có khoảng trắng: "tối đa 2 triệu/đêm,2 phòng,3 người lớn" | **Áp giá, lặng lẽ bỏ phòng và người.** Có khoảng trắng thì đúng |
| 2 | Validator: "từ 5 **tới** 8/12/2026" và "24 **đến hết** 26/12/2026" khi model chỉ báo ngày cuối | Ngày nhận 08/12 (hoặc 26/12) được áp, giống lỗi C. Draft đủ hai ngày của "tới" bị từ chối |
| 3 | "24/12 đến hết 26/12" (ngày đầu có tháng) | Trả phòng 26/12, còn "24 đến hết 26/12" là 27/12 |
| 4 | Validator: "2,5 phòng", "3,5 sao", "1,05 người lớn" khi model báo phần sau dấu phẩy (5) | Giá trị 5 được nhận. Draft báo phần nguyên hoặc làm tròn vẫn bị từ chối; đường nhanh không áp. "3,05 sao" nay bị từ chối nhờ A |
| 5 | "từ một triệu", "từ hai triệu": "từ" trùng với số "tư" | Cả câu trả `INVALID_NLU`, không tới model. Không áp gì |
| 6 | "1 triệu 50 **ngàn**", "1 triệu 50k" | Hỏi lại ở cả hai đường; chỉ "nghìn" được ghép với triệu |

Bẫy 2 của đề bài yêu cầu không áp giá trị nào cho số lẻ ở cả hai đường. Yêu cầu này **đạt ở đường nhanh, còn ngoại lệ ở dòng 4 với
validator**. Sửa dòng 4 sẽ tạo khác biệt ngoài A–D, nên để lại theo F3.

## 6. Test và công cụ

- `PriceAndDayRangeFormatTest` (96 ca) và `VietnameseNumbersTest` (11 ca). Trước khi sửa, các ca A/B/C/D đỏ; các ca "giữ nguyên" xanh.
- `test_regex_price_date.py` mới; `test_regex_3e.py` được ghim vào commit merge `160d3ccc`, giữ nguyên các con số. `test_regex_3b.py` đã
  trượt sẵn trên master, không sửa.
- Bộ sinh câu, driver và kết quả thô nằm trong `ai-agent-eval/.local/price-date`, không commit.
