# Phase 10 — Giá và số lượng viết bằng chữ: "1 triệu tư", "800 nghìn một phòng", "1 triệu 200 ngàn"

Ngày 2026-12-24. Nhánh `fix/agent-nlu-spoken-price-words`, tạo từ `origin/master` `81334ed3` (gọi là "master"). Làm offline, 0 request
Gemini. Prompt `v4-r11`, schema, contract v4, định tuyến và danh sách từ không đổi. "Hôm nay" trong các phép đo là 2026-11-20.

## Kết luận ngắn

- **Đã sửa ba lỗi.** H: đường nhanh áp "1 triệu tư" thành 1.000.000. I: số bằng chữ làm cả câu trả `INVALID_NLU`. J: "triệu … ngàn" và
  "triệu … k" luôn bị hỏi lại.
- **Gate:** H1, H2, H3, H4, H6 đạt. H5: không có lỗi nào do bản sửa, nhưng bộ test chạy song song trên máy này còn 2 ca
  `ItineraryApiTest` lỗi, giống hệt master (mục 3).
- **0 câu đang đúng chuyển sang sai hoặc hỏi lại.** Dataset và replay lịch sử không đổi dòng nào.
- **Regex:** 251 vị trí, nhóm C 24, như master. Năm vị trí được sửa tại chỗ.
- **Cần quyết:** ở validator, số lượng viết bằng chữ mà model bỏ sót vẫn bị bỏ lặng lẽ trong các câu vốn đã đọc được trên master, ví dụ
  "hai phòng, tối đa 2 triệu" (mục 5, dòng 1). Lỗi có sẵn, chưa sửa.

## 1. Trước và sau

"Nhanh" là `VietnameseParser`; "validator" là giá trị `ExtractionValidator` nhận khi model báo đúng.

| Lỗi | Khách viết | Master | Nay |
|---|---|---|---|
| H | tối đa 1 triệu tư/đêm; tối đa một triệu tư/đêm; toi da 1 trieu tu/dem | nhanh **áp 1.000.000** | nhanh hỏi lại; validator 1.400.000 |
| H | từ 1 triệu tư/đêm | nhanh **áp tối thiểu 1.000.000** | nhanh hỏi lại; validator 1.400.000 |
| H | từ 1 triệu tư đến 2 triệu tư/đêm | nhanh **áp 1.000.000–2.000.000** | nhanh hỏi lại; validator 1.400.000–2.400.000 |
| H | tối đa 800 nghìn tư/đêm | nhanh **áp 800.000** | cả hai đường hỏi lại |
| H | một triệu hai; một triệu năm; một triệu 5 | validator từ chối | validator 1.200.000; 1.500.000; 1.500.000 |
| I | 800 nghìn (ngàn) một phòng một đêm; hai trăm nghìn một phòng một đêm; 800 nghìn hai phòng mỗi đêm | `INVALID_NLU` | như khi viết bằng chữ số |
| I | từ một triệu; từ hai triệu; từ năm trăm nghìn; từ một triệu đến hai triệu | `INVALID_NLU` | như khi viết bằng chữ số |
| I | từ hai phòng; dịp lễ hai phòng; nghỉ lễ hai người lớn | `INVALID_NLU` | như khi viết "2" |
| I | tầm hai triệu/đêm | validator ném lỗi | validator 1.600.000–2.400.000 |
| J | 1 triệu 200 ngàn; một triệu hai trăm ngàn; 1 triệu 50 ngàn | cả hai đường hỏi lại | cả hai đường 1.200.000; 1.200.000; 1.050.000 |
| J | tối đa 1 triệu 200k; tầm 1 triệu 200k; 1tr200k | cả hai đường hỏi lại | validator 1.200.000; 960.000–1.440.000; 1.200.000 |

"1,05 triệu 500 ngàn", "hai ba triệu", "một triệu mốt", "một triệu hai trăm" và "800 nghìn tư" vẫn không áp giá trị nào.

## 2. Cách sửa

- **J**, `VietnameseNumbers.normalizeGrammar`: phép ghép "triệu … nghìn" nhận thêm "ngàn" và "k", kể cả "1tr200k". `PriceExpressions` đọc
  cả hai phần thành một số tiền, bằng chữ số hoặc bằng chữ.
- **I**, `VietnameseNumbers`:
  - "từ", "nghìn", "ngàn", "lẻ/lễ", "linh", "lăm/làm" không mở đầu một số. Chúng được **giữ lại trong câu**, nên bước kiểm phần thừa và
    `UNREPORTED_NUMBER` vẫn thấy.
  - Trước "phòng", "người lớn", "trẻ em", "sao", "nghìn" là đơn vị của số tiền đứng trước.
  - Không bỏ bớt từ nào khác. "hai ba triệu" vẫn không đọc được, không thành 3 triệu.
  - "tầm" được phân biệt với "tám" khi câu còn dấu, và chỉ trong phần đọc số.
  - `integer` không đổi, nên ngày bằng chữ và code lịch trình giữ nguyên.
- **I, chống bỏ sót:** câu trước đây ném lỗi nay tới được validator. Nếu model bỏ sót "hai phòng" trong câu đó, validator từ chối. Kiểm tra
  này chỉ áp cho câu mà master từ chối cả câu, để không đổi câu khác (mục 5, dòng 1).
- **H, đường nhanh:** "tư" hoặc "mốt" ngay sau một số tiền, và "X triệu" + một từ chỉ số ở cuối giá, thì hỏi ngân sách. "tu" không dấu cũng
  vậy, trừ khi sau nó là ngày hoặc số tiền khác ("1 trieu tu 5/12/2026").
- **H, validator:** `SHORT_MILLION` đọc thêm "X triệu" + một từ trong {hai, ba, bốn, tư, năm, sáu, bảy, tám, chín}; X bằng chữ số hoặc bằng
  chữ. Giá kết thúc ở đâu vẫn do câu gốc quyết định (`PriceText`, `endsPrice`). Trong câu có dấu, từ chỉ số phải có đúng dấu của nó, nên
  "từ" không bao giờ là bốn. Đổi giá tương đối ("tăng thêm 1 triệu tư") dùng chung quy tắc.

"từ một triệu hai trăm nghìn" được validator đọc, nhưng đường nhanh hỏi lại. Test cũ `theStatedAmountIsAppliedInEveryDirectionOnBothPaths`
đang khoá là đường nhanh không áp giá này, và đề bài không cho sửa test đó.

## 3. Gate

| Gate | Kết quả |
|---|---|
| H1 | **Đạt.** Mọi dòng bảng H, I, J và mọi bẫy đúng, kiểm giá trị cuối trong tiêu chí |
| H2 | **Đạt.** 0 giá trị sai, 0 giá trị bị bỏ lặng lẽ trong ba phép đối chiếu dưới đây |
| H3 | **Đạt.** Mọi khác biệt thuộc H, I hoặc J, kèm hai thay đổi phụ ở mục 4; 0 câu đang đúng chuyển sang sai hoặc hỏi lại |
| H4 | **Đạt.** Dataset và replay lịch sử: 0 khác biệt |
| H5 | `ai-agent-service` 2.154 test (master 2.039, thêm 115), 49 bỏ qua, **2 lỗi như master**; `ai-agent-eval` 758 test, 8 bỏ qua, 0 lỗi, như master |
| H6 | **Đạt.** 251 → 251 vị trí, nhóm C 24 → 24; năm vị trí sửa tại chỗ |

**Hai lỗi ở H5** là hai ca của `ItineraryApiTest` (PR #81), nhận 503. Lớp này dùng chung kho phiên giả `PublicApiHarness.SESSIONS` nhưng không
đặt lại. `AgentApiSessionRevocationDisabledTest` để kho ở trạng thái mất kết nối, nên lớp nào chạy ngay sau nó mà không đặt lại thì lỗi. Chạy
riêng: đạt 2/2. Chạy hai lớp theo thứ tự đó: lỗi 2/2. Kết quả vì vậy phụ thuộc thứ tự lớp trong từng tiến trình; phép đo ở đây dùng bốn tiến
trình song song, còn CI của master chạy một tiến trình và xanh. Chưa sửa, vì nằm ngoài phạm vi.

Năm vị trí ở H6: hai phép thay trong `normalizeGrammar` ("triệu … nghìn/ngàn/k" và "số + đơn vị"), giá xấp xỉ, số tiền bằng chữ trong
`PriceExpressions`, và `SHORT_MILLION`.

Mẫu đo của H2:

| Phép đo | Số dòng | Kết quả |
|---|---:|---|
| H, draft đúng: X 1–30, Y 2–9, sáu kiểu giá, bốn kiểu kết thúc | 49.680 | nhận đúng cả 49.680 |
| H, draft chỉ có phần triệu, kể cả khi đoạn bị cắt ngắn | 70.200 | từ chối cả 70.200 |
| H, đường nhanh | 49.680 | hỏi lại cả 49.680; master áp sai 2.160 |
| J, draft đúng: X 1–30; Y đủ 1–999 với X = 1 và 12, bước 50 với X khác | 37.950 | nhận đúng cả 37.950 |
| J, draft chỉ có phần triệu với đoạn đủ | 37.950 | từ chối cả 37.950; master nhận 1.044 |
| J, đường nhanh | 37.950 | 22.770 đúng, 15.180 hỏi lại, 0 sai |
| I, câu ngẫu nhiên viết bằng chữ và bằng chữ số | 24.638 cặp | 0 giá trị khác, 0 giá trị bị bỏ, ở cả hai đường |

Tổ hợp "tầm" + X bằng chữ + không dấu không nằm trong mẫu H, vì "tam" không dấu là "tầm" hay "tám" thì không phân biệt được.

**Câu của I còn ném lỗi**, đều không áp gì:

- "tam" không dấu trước một số khác ("tam hai trieu");
- hai số không thể ghép ("hai ba triệu");
- số phòng nêu hai lần, giống hệt bản chữ số;
- "miền **nam** hai phòng", "đi máy **bay** hai người lớn", "tuần **sau** hai người lớn". Đây là nhóm nhập nhằng đề bài không bắt buộc sửa;
- "tầm hai phòng" ở đường nhanh.

## 4. Khác biệt với master

| Phép so | Số dòng | Khác |
|---|---:|---|
| `det`, `dry` trên mọi dataset | 3.239 mỗi mode | 0 |
| `replay` câu trả lời thô của model | 3.778 | 0 |
| `direct` (validator, hai trạng thái) | 4.864 | 0 |
| Bộ câu sinh tự động của 3e | 34.314 | 0 |
| `ValidatorDraftSweep`, seed 11 và 20261224 | 200.000 | 44; 0 draft mới được nhận |
| Bộ câu giá và ngày của PR #83 | 156.808 | 5.765, đều hỏi lại → đúng |
| Bộ câu E, F, G của PR #83 | 44.235 | 216, câu ném lỗi → đọc được |

44 dòng của `ValidatorDraftSweep` là câu ném lỗi nay bị từ chối hoặc hỏi lại, hoặc vẫn bị từ chối nhưng đổi câu hỏi hay lý do.

Bộ câu ngẫu nhiên của I, bản viết bằng chữ, master → nay:

| | Validator | Đường nhanh |
|---|---:|---:|
| hỏi lại hoặc ném lỗi → đúng | 9.638 | 1.314 |
| sai → hỏi lại | 85 | 93 |
| ném lỗi → hỏi lại | 3.229 | không đếm riêng |
| đúng → khác | 0 | 0 |

Hai thay đổi phụ cần biết:

- **40 draft viết bằng chữ số** chuyển từ hỏi lại sang đúng, ví dụ "từ 7 triệu 5 nghìn tới 8 triệu 9". Chúng không chứa từ chỉ số nào; lý do là
  bản sửa H đọc từng đầu của khoảng giá riêng.
- **"1tr50 nghìn" và "1tr50 k"** ở validator trước đây là 1.500.000, nay là 1.050.000. Tôi tính vào lỗi J.

## 5. Phát hiện thêm, chưa sửa

Tất cả có sẵn trên master.

| # | Lỗi | Hậu quả |
|---|---|---|
| 1 | Validator: model bỏ sót số lượng viết bằng chữ, ví dụ "hai phòng, tối đa 2 triệu" chỉ báo giá | Giá được áp, **số phòng bị bỏ, không hỏi lại**. Viết "2 phòng" thì bị từ chối đúng. PR này chỉ chặn ở câu mà master không đọc được |
| 2 | Validator: model cắt đoạn thành "tối đa một triệu" từ "một triệu hai trăm nghìn", hoặc "tối đa 1 triệu" từ "1 triệu rưỡi" | 1.000.000 được nhận. Chỉ khi câu tới model; đường nhanh đọc đúng cả hai |
| 3 | Validator: "tối đa hai, ba triệu" khi model báo 3.000.000 | 3.000.000 được nhận |
| 4 | "hai triệu năm trăm một phòng" | Phần số đọc thành 501 phòng. Cả hai đường hỏi lại, trừ khi model cũng báo 501 |
| 5 | Các câu còn ném lỗi ở mục 3 | `INVALID_NLU`, không áp gì |
| 6 | Test `ItineraryApiTest` phụ thuộc thứ tự chạy (mục 3) | Lỗi giả khi chạy nhiều tiến trình |

"800 nghìn một phòng một đêm" ở đường nhanh cũng ghi `rooms = 1`, đúng như "800 nghìn 1 phòng 1 đêm" hiện nay.

Để lại theo đề bài: "24/12 đến hết 26/12" (trả phòng 26/12) và "2,5 phòng" ở validator khi model báo 5.

## 6. Test và công cụ

- `SpokenPriceWordsTest` mới: 115 ca. Khi viết xong bản đầu, 52 trên 102 ca đỏ trên code master; các ca còn lại là ca "giữ nguyên".
  Bản trong repo dùng ít giá trị X hơn; bản đủ X 1–30 chạy bằng công cụ cục bộ.
- **Test cũ được đổi:** ba dòng "một triệu năm", "một triệu tư", "một triệu 5" của `anUnreadTailIsRefused` chuyển sang
  `aTailAfterMillionsInWordsIsReadOrRefused` (draft đúng được nhận, draft khác bị từ chối). Không đổi test Java cũ nào khác.
- `test_regex_spoken_price.py` mới, so với `81334ed3`. `test_regex_price_date.py` được ghim vào `eb5175dc`, giữ nguyên các con số.
  `test_regex_3b.py` đã trượt sẵn trên master, không sửa.
- Validator luôn từ chối "tầm 1 triệu … 1 đêm" ("1" viết bằng chữ số), như trên master; nên test không đòi dạng này được nhận.
- Bộ sinh câu, driver và kết quả thô nằm trong `ai-agent-eval/.local/sp`, không commit.
