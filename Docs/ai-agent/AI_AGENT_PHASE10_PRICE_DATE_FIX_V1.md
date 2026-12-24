# Phase 10 — Sửa đọc sai giá và khoảng ngày "5 đến 8/12/2026"

Ngày 2026-12-24. Nhánh `fix/agent-nlu-price-and-day-range`, tạo từ `origin/master` `160d3ccc` (gọi là "master"). Làm offline, 0 request
Gemini. Prompt `v4-r11`, schema, contract v4, định tuyến và danh sách từ không đổi. "Hôm nay" trong các phép đo là 2026-11-20.

## Kết luận ngắn

- **Phần 1 sửa bốn lỗi áp sai giá trị mà không hỏi lại:** A mất số 0 trong giá, B "1.500 nghìn" thành 1.500 đồng, C mất ngày đầu của
  "5 đến 8/12/2026" ở validator, D "900.000 đồng" thành 900 đồng ở đường nhanh.
- **Phần 2 sửa thêm ba lỗi:** E "1 triệu 5" thành 1.000.000 ở validator, F số phòng và số khách ngay sau dấu câu bị bỏ ở đường nhanh,
  G mất ngày đầu của "5 tới 8/12" và "24 đến hết 26/12" ở validator.
- **D, E, F, G là phần mở rộng người dùng đã duyệt** ngày 2026-12-24. Mốc so của A–D là master, của E–G là `b237b584`.
- **Gate F1–F11 đều đạt.** Không có khác biệt nào ngoài A–G.
- **Regex giữ nguyên số lượng:** 205 vị trí, nhóm C 24. Sáu vị trí được sửa tại chỗ.
- **Cần quyết:** đường nhanh đọc "1 triệu tư/đêm" thành 1.000.000 (mục 5, dòng 1). Lỗi này mới phát hiện, chưa sửa.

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

### Phần 2: E, F, G (so với `b237b584`)

| Lỗi E, câu | Model báo | Trước | Nay |
|---|---:|---|---|
| tối đa 1 triệu 5/đêm | 1.000.000 | nhận 1.000.000 | từ chối |
| tối đa 1 triệu 5/đêm | 1.500.000 | từ chối | nhận 1.500.000 |
| từ 1 triệu 5 đến 2 triệu 5/đêm | 1.500.000 và 2.500.000 | từ chối | nhận |
| tối đa 1 triệu 50/đêm; tối đa 1 triệu 200/đêm | 1.000.000 | nhận 1.000.000 | từ chối |

| Lỗi F, sau "Tìm khách sạn ở Huế" (đường nhanh) | Trước | Nay |
|---|---|---|
| tối đa 2 triệu/đêm,2 phòng,3 người lớn | chỉ giá | giá, 2 phòng, 3 người lớn |
| tối đa 2 triệu/đêm,hai phòng; tối đa 2 triệu/đêm.2 phòng | chỉ giá | giá, 2 phòng |
| 4 sao,2 phòng | chỉ sao | 4 sao, 2 phòng |
| 2 phòng,3 người lớn | chỉ phòng | cả hai |
| 1 trẻ em,2 phòng | chỉ trẻ em | cả hai |
| 5/12/2026,2 phòng | từ chối | từ chối, không áp gì |

| Lỗi G, đoạn ngày | Model báo | Trước | Nay |
|---|---|---|---|
| từ 5 tới 8/12/2026 | chỉ nhận 08/12 | nhận 08/12 | từ chối |
| từ 5 tới 8/12/2026 | 05/12 → 08/12 | từ chối | nhận 05/12 → 08/12 |
| từ 24 đến hết 26/12/2026 | chỉ nhận 26/12 | nhận 26/12 | từ chối |
| từ 24 đến hết 26/12/2026 | 24/12 → 26/12 | nhận, trả phòng 27/12 | giữ nguyên |

## 2. Cách sửa

- **A**, `VietnameseNumbers.normalizeGrammar`, chỉ phép thay cuối: thêm `(?<![0-9][.,](?=[0-9]))`. Hai phép "triệu rưỡi" và
  "triệu … nghìn" cố ý không thêm, để "1,2 triệu rưỡi" và "1,05 triệu 500 nghìn" tiếp tục bị hỏi lại.
- **B**, hàm mới `PriceExpressions.scaled`, kiểm chuỗi bằng code thường và dùng chung cho hai đường.
- **C**, `RelativeDateResolver.SHORT_RANGE`: chấp nhận " đến " và " đến ngày " bên cạnh dấu "-".
- **D**, `VietnameseParser`: với đồng/vnđ gọi thẳng `PriceExpressions.money`, tức đúng quy tắc của `amounts`; không đọc được thì hỏi lại.

- **E**, `ExtractionValidator`:
  - `SHORT_MILLION` đọc thêm "X triệu Y" với một chữ số 1–9, chỉ khi giá kết thúc ngay sau số đó **trong câu gốc**: hết câu, dấu câu,
    "/đêm", "mỗi đêm", "một đêm", "trở xuống", hoặc "đến/tới/-" kèm một số tiền khác. Sau đó là "người", "phòng", "sao", "đêm" hay ngày thì
    số ấy không thuộc giá.
  - Đoạn model báo được đọc theo câu gốc, nên "tối đa 1 triệu 2" cắt từ "tối đa 1 triệu 2 người lớn" vẫn là 1 triệu.
  - Số còn thừa trong đoạn giá thì từ chối, kể cả số viết bằng chữ ("một triệu năm"). Ngoại lệ là đơn vị giá ("1 phòng", "1 đêm") và số mà
    model đã báo ở một mục khác, ví dụ đoạn giá rộng chứa cả "2 phòng" đã báo riêng. Nếu từ chối cả trường hợp này thì câu đang đọc đúng
    sẽ thành hỏi lại, trái F9.
  - Phần đổi giá tương đối ("tăng thêm 1 triệu 5") dùng chung quy tắc.
- **E, đường nhanh:** không đọc thêm gì. Riêng "từ 1 triệu 5 đến 8/12/2026" (bẫy 4) trước đây có thể áp 1.000.000 kèm ngày 5–8/12; nay
  `literalUtterance` không viết lại khoảng ngày ngay sau "từ X triệu", nên cả câu bị hỏi lại.
- **F**, `VietnameseParser`: bước đọc số đếm và bước xoá phần đã đọc dùng chung một biểu thức `COUNTED`. Số được đứng sau dấu câu, nhưng không
  được đứng sau "chữ số + dấu phẩy/chấm", nên "2,5 phòng" vẫn không được áp. Số nào không đọc thì còn lại và câu bị hỏi lại.
- **G**, `RelativeDateResolver.SHORT_RANGE`: thêm " tới "; có "hết" ngay sau số ngày thì `absolute` trả về rỗng, chỉ `untilEndOfDay` đọc
  được. "5 tối 8/12" được phân biệt bằng dấu trước khi bỏ dấu, nên giữ cách đọc cũ.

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

| F7 | **Đạt.** Mọi dòng bảng E, F, G đúng, kiểm giá trị cuối trong tiêu chí |
| F8 | **Đạt.** E, F: 0 giá trị sai, 0 giá trị bị bỏ (E thử cả bốn loại giá, F thử sáu kiểu nối). G: mọi cặp ngày của 13 tháng, "tới" cho cùng kết quả với "đến"; draft chỉ có ngày cuối luôn bị từ chối |
| F9 | **Đạt.** Mọi khác biệt với `b237b584` thuộc E, F hoặc G; 0 câu đang đúng chuyển sang sai hoặc hỏi lại (mục 4) |
| F10 | **Đạt.** Dataset: 0 khác biệt. Replay: chỉ `HOLD3-036` đổi, do lỗi E |
| F11 | **Đạt.** 205 vị trí, nhóm C 24. `ai-agent-service` 1.813 test (1.741 + 72 mới), 49 bỏ qua; `ai-agent-eval` 749 test, 6 bỏ qua; 0 lỗi |

F1–F6 được chạy lại trên code cuối và vẫn đạt, trừ bản đầy đủ 148.291 cách viết của F2: lần này chỉ chạy bản rút gọn trong repo và 156.808
draft của phần 1. Số ở các dòng F5, F6 là của phần 1; số mới ở dòng F11.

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

### Phần 2, so với `b237b584`

| Phép so | Số dòng | Khác |
|---|---:|---:|
| `det`, `dry` trên mọi dataset | 3.239 mỗi mode | 0 |
| `replay` | 3.778 | 4: `HOLD3-036` ở bốn lần chạy |
| `direct` | 4.864 | 8: `HOLD3-036` |
| Bộ câu sinh tự động của 3e | 34.314 | 0 |
| `ValidatorDraftSweep`, seed 11 và 20261224 | 200.000 | 35, xem dưới |
| Bộ câu giá/ngày của phần 1 | 156.808 draft | 2.188, đều là "tới" hoặc "đến hết" |
| Bộ mới cho E, F, G | 16.407 câu, 37.215 draft | xem dưới |

`HOLD3-036` là "Tìm phòng ở Hà Nội quanh 1 triệu 2 một đêm". Trước đây câu này bị hỏi lại dù model báo đúng 1.200.000; nay được áp
960.000–1.440.000.

35 draft của `ValidatorDraftSweep` đều là từ chối trước đó: 24 draft nay được nhận với 960.000–1.440.000 (biến thể của `HOLD3-036`), 11
draft vẫn bị từ chối, chỉ đổi lý do. Phép so này cũng bắt được một lỗi trong bản sửa đầu tiên của E: "1-2 triệu một /đêm" đang đúng bị chuyển
sang hỏi lại. Lỗi đó đã sửa và có test.

| Bộ mới | Trước → nay | Số lượng |
|---|---|---:|
| E, validator | hỏi lại → đúng / sai → từ chối | 2.450 / 1.636 |
| F, đường nhanh | bỏ số đếm → đúng / hỏi lại → đúng | 2.112 / 28 |
| G, validator | hỏi lại → đúng / sai → từ chối | 2.214 / 2.833 |
| Câu số đếm hoặc ngày đứng cạnh giá, model bỏ sót | nhận thiếu → từ chối | 1.240 |
| Tất cả | đúng → sai, hoặc đúng → hỏi lại | 0 |

Theo quy tắc 3 của E, "1 phòng" là đơn vị giá. Vì vậy với "tối đa 1 triệu 1 phòng", nếu model chỉ báo giá thì giá vẫn được nhận và số
phòng không được ghi, như trước.

## 5. Phát hiện thêm, chưa sửa

Tất cả có sẵn trên master. Dòng 1 và dòng 6 mới phát hiện ở phần 2; các dòng còn lại là bốn lỗi đã thống nhất để lại.

| # | Lỗi | Hậu quả |
|---|---|---|
| 1 | Đường nhanh: "tối đa 1 triệu **tư**/đêm", "một triệu tư" ("tư" bỏ dấu trùng với "từ") | **Áp 1.000.000 thay vì 1.400.000, không hỏi lại.** Không tới validator |
| 2 | "24/12 đến hết 26/12" (ngày đầu có tháng) | Trả phòng 26/12, còn "24 đến hết 26/12" là 27/12 |
| 3 | Validator: "2,5 phòng", "3,5 sao", "1,05 người lớn" khi model báo phần sau dấu phẩy (5) | Giá trị 5 được nhận. Đường nhanh không áp |
| 4 | "từ một triệu", "từ hai triệu": "từ" trùng với số "tư" | Cả câu trả `INVALID_NLU`, không tới model. Không áp gì |
| 5 | "1 triệu 50 **ngàn**", "1 triệu 50k" | Hỏi lại ở cả hai đường; chỉ "nghìn" được ghép với triệu |
| 6 | "900 nghìn một phòng một đêm" ("nghìn một" bị ghép thành số) | Cả câu trả `INVALID_NLU`. Không áp gì |

Giới hạn cố ý của E, đều hỏi lại chứ không áp sai: phần lẻ viết bằng chữ ("một triệu năm"), "một triệu 5", và "1 triệu 5" có từ lạ ngay sau
("1 triệu 5 nha"). Hợp đồng v2 và v3 cũ dùng hàm giá khác, không sửa. Khi khách viết "tầm 1 triệu 5", câu trả lời không kèm ghi chú khoảng
giá ±20%, giống "tầm 1tr5" hiện nay.

## 6. Test và công cụ

- `PriceAndDayRangeFormatTest` (96 ca) và `VietnameseNumbersTest` (11 ca). Trước khi sửa, các ca A/B/C/D đỏ; các ca "giữ nguyên" xanh.
- `SpokenMillionCountAndDayTest` (72 ca) cho E, F, G; 53 ca đỏ trên `b237b584`, 19 ca còn lại là các ca "giữ nguyên".
- `regex_inventory.py`: cập nhật chuỗi nhận diện của hai vị trí F để giữ đúng nhóm A và C; không đổi cách đếm.
- `test_regex_price_date.py` mới; `test_regex_3e.py` được ghim vào commit merge `160d3ccc`, giữ nguyên các con số. `test_regex_3b.py` đã
  trượt sẵn trên master, không sửa.
- Bộ sinh câu, driver và kết quả thô nằm trong `ai-agent-eval/.local/price-date`, không commit.
