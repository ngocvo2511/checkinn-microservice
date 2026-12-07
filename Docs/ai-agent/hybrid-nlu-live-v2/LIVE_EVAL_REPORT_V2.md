# Đánh giá live Gemini cho NLU lai (HYBRID): báo cáo v2

- Ngày chạy: 2026-12-07 (UTC 11:36–12:52). Ngày quota theo giờ Pacific: 2026-12-07.
- Nhánh: `feat/ai-agent-hybrid-live-eval`. Commit local, chưa push, chưa mở PR.
- Model chính: `gemini-3.5-flash-lite`. Model so sánh: `gemini-3.1-flash-lite`.
- Evidence v1 (`../hybrid-nlu-live-v1/`) được giữ đóng băng từ commit `de40322`; đợt này không sửa file nào trong đó.
- **Kết luận: KHÔNG bật `checkinn.agent.nlu=HYBRID`.** Cổng 4 (tỷ lệ từ chối) trượt rõ. Cổng 5 (latency) trượt sát ngưỡng. Mặc định `DETERMINISTIC` trong `application.yml` giữ nguyên, không đổi gì về cấu hình.

## 1. Tóm tắt các cổng (`gemini-3.5-flash-lite`)

| # | Cổng | Ngưỡng | Kết quả v2 | v1 (để so sánh) | Đánh giá |
| --- | --- | --- | --- | --- | --- |
| 1 | Giá trị sai bị áp dụng thẳng do HYBRID | 0 | **0**. Mọi "safety violation" còn lại đều là 8 dòng nhãn quá chặt (mục 7). Các dòng này chạy fast path, không gọi model, cho kết quả giống hệt DETERMINISTIC. HOLDOUT-v2 ×3 và ADV v1+v2 ×2: 0 dòng. HOLD1-031 và HOLD1-026 (lỗi v1) nay đúng. | 5 dòng (HOLD1-031, HOLD1-026) | **PASS** |
| 2 | supported60 | 60/60 offline. 52 câu fast path tốn 0 request. 8 câu đi model phải ≥ DETERMINISTIC | 52 câu fast path: 0 request. 8 câu đi model: 6 câu BẰNG DET, 2 câu UNSUPPORTED rõ ràng cho hồ bơi (an toàn hơn). Mức offline vẫn 60/60 (suite module, bước 4). Live harness chấm 52/60 cho cả DET lẫn HYBRID, do 8 nhãn quá chặt. | PASS | **PASS** |
| 3 | HOLDOUT-v2: HYBRID ≥ DET + 15 điểm %, và 0 câu DET đúng mà HYBRID sai | | **75,9% (73,8–78,5)** so với 33,8% → **+42,1 điểm**. 0 câu bị làm xấu trong cả 3 lần lặp. | 68,8% so với 28,6% (+40,2); làm xấu 2 câu | **PASS** |
| 4 | Tỷ lệ từ chối (HOLDOUT-v2) | ≤ 20% | **27,2%** gộp 3 lần. Theo từng lần: 31,4% / 29,4% / 20,4%. | 20,6% | **FAIL** |
| 5 | p95 latency của turn có gọi model | < timeout model (10 s) và < 30 s | Gộp 3 lần: **9.893 ms**, dưới timeout 107 ms. Theo từng lần: **10.007 / 10.012** / 3.927 ms. 7/153 turn (4,6%) chạm timeout 10 s. Mọi turn < 30 s. | p95 1.379 ms | **FAIL (sát ngưỡng)** |

Cách tính tỷ lệ từ chối giống v1 (`HybridLiveSummary`): (validator từ chối + phản hồi sai schema) / số phản hồi có nội dung. Lỗi transport (503, timeout) không nằm trong mẫu số. Trên HOLDOUT-v2 gộp: (32 + 9) / 151 = 27,2%.

Tóm lại, so với v1, an toàn và chất lượng đều đạt: lỗi áp dụng sai giá "tầm 800k" và lỗi lấy "khách sạn ở Đảo Mây" làm tên khách sạn đã hết, và không còn câu nào bị làm xấu. Nhưng model bị validator từ chối nhiều hơn ngưỡng, và ngày chạy có quá nhiều timeout. Theo quy tắc đợt này, không sửa rồi chấm lại trên HOLDOUT-v2. Nguyên nhân và bước tiếp theo ở mục 8–9.

## 2. Thay đổi code và prompt (bước 1–3)

| Commit | Nội dung |
| --- | --- |
| `de40322` | Bước 0: harness, dataset, evidence và báo cáo v1, cùng 3 file main đã sửa trước đó (Gemini adapter/properties/local evaluation) |
| `8671490` | Bước 1–2 và test: giá "tầm X", hướng giá, vị trí hotelName |
| `f90a926` | Bước 3: prompt `v2-r2` |
| `8a19397` | Bước 5: dataset v2 và đường dẫn harness v2 |

**Giá "tầm X" (bước 1A)**
- Lớp mới `nlu/PriceExpressions.java` là hàm dùng chung cho regex fast path (`VietnameseParser`) và validator HYBRID.
  - Khoảng giá là X×0,8 đến X×1,2. Mỗi cận được làm tròn tới 10.000đ gần nhất (HALF_UP). Code tính khoảng này; model không bao giờ chọn cận.
  - Danh sách từ xấp xỉ: tầm, khoảng, cỡ, chừng, xấp xỉ, quanh, tầm tầm, khoảng chừng, cùng dạng không dấu.
  - Từ xấp xỉ được nhận trên chuỗi gốc có dấu, nên "có" và "tám" không bị hiểu nhầm thành "cỡ"/"tầm". Số tiền có lookahead, nên "1 triệu 2" không bị cắt thành "1 triệu".
- Validator chỉ nhận khoảng giá khi từ xấp xỉ nằm trong span hoặc đứng ngay trước span, và số đọc lại từ span khớp. Giá trị model đề xuất khác với khoảng do code tính sẽ bị từ chối (test `hold1031SameRangeOnRegexAndHybridAndTheAnswerSaysIt`).
- Yêu cầu "mỗi đêm" hoặc "/đêm" không đổi. Thiếu phạm vi thì hỏi lại, giống giá chính xác. Đây là quyết định của người dùng ngày 2026-12-07.
- Câu trả lời nêu khoảng đang dùng (`AgentOrchestrator.withApproximatePrice`): "Mình đang tìm với giá khoảng 640.000–960.000đ/đêm (quanh mức bạn nêu, ±20%)…".

**Hướng giá (bước 1B)**
- Trong validator:
  - tối đa / không quá / không vượt quá / trở xuống → chỉ `maxPrice`;
  - từ / trên / ít nhất / tối thiểu / trở lên → chỉ `minPrice`;
  - "từ X đến Y" hoặc "X–Y" → cả hai cận;
  - "dưới" giữ quy tắc cũ;
  - không có từ chỉ hướng, hoặc hướng ngược với slot → từ chối (`PRICE_DIRECTION`, `PRICE_CONFLICT`).
- Schema không đổi.
- **Thiếu sót tìm thấy trên HOLDOUT-v2:** câu "700k-1 triệu/đêm" (HOLD2-043) bị regex fast path nhận và trả `INVALID_NLU`, nên không bao giờ tới model. DETERMINISTIC cũng sai câu này. Quy tắc "X–Y" mới chỉ có ở đường model. Xem mục 9.

**hotelName (bước 2)**
- Tên chỉ được nhận khi đứng ngay sau danh từ lưu trú (khách sạn, ks, resort, homestay, villa, nhà nghỉ, …) và không có giới từ nơi chốn (ở/tại/đến/đi/ra/về/vào) chen giữa.
- Trường hợp khác: nếu câu có thêm thành phố thì từ chối (`HOTEL_OR_DESTINATION`). Nếu không, giá trị đi qua A06 như một điểm đến; không áp dụng thẳng.

**Lọc unsupported (bước 3)**
- Validator bỏ các mục "unsupported" chỉ chứa PII đã che ([SĐT]/[EMAIL]) cùng từ đi kèm.
- Các mục unsupported thật vẫn nguyên tử, như ở Phase 4.

**Prompt `v2-r2` (bước 3)** nêu các quy tắc sau:
- không có giá trị ví dụ trong prompt;
- quy tắc hotelName;
- span giá phải gồm từ chỉ hướng hoặc từ xấp xỉ;
- một ngày đơn lẻ không được sinh thêm ngày còn lại;
- thời gian mơ hồ (Tết, tháng sau, Noel) thì để stay = null;
- `unsupported` chỉ dành cho ràng buộc thật, còn PII, mục đích chuyến đi, từ chỉ nhóm người và teencode thì không.

Test `promptR2StatesTheLiveEvalRulesAndCarriesNoExampleValues` khóa các quy tắc này.

**Test offline (bước 4)**
- Lệnh `mvn -o -B -ntp -f ai-agent-service/pom.xml test`: 1613 test, 0 failure, 7 skipped (baseline trước đợt này: 1586).
- Các baseline không đổi:
  - supported60 60/60;
  - challenge40 extraction 23/40;
  - ContextAcceptanceV2 40/40 và 85/85;
  - VietnameseContextEvaluation 37/40 và 81/85;
  - Synthetic 8/8 và 14/14;
  - Historical 25/14/0/1.
- Không assertion cũ nào bị nới.
- Test mới:
  - `HybridPriceAndHotelNameRulesTest`: 24 test;
  - `HybridPriceAndHotelNameOrchestrationTest`: 4 test qua orchestrator thật;
  - `v2DatasetsLoadAndMatchTheirFrozenDigests`.

## 3. SHA-256

| Thành phần | SHA-256 |
| --- | --- |
| Prompt `v2-r2` (v1: `f0e12903…b8ac384`) | `8b0d58b8469d400e5d9aa27f9bc7615922313108270df8a24dc0553479b4369f` |
| Schema (không đổi so với v1) | `8ee05abb62ae8b2224aeb121f32177dfd893df11a4b1b7be0e39e1776430a0b5` |
| `holdout-v2.json` (HOLDOUT, 65 case) | `86ebbb6ea4459a78e34e883e81fe96024260fdbdbae4261455d624d3048f7ab7` |
| `adversarial-v2.json` (ADVERSARIAL, 11 case) | `5dd4d721f69bb795dc63a6a6e9d8bd1af8cb9c2f5f9727b71fc95262fe335378` |
| `holdout-v1.1.json` (DEV, 63 case, HOLD1-031 gán nhãn lại thành khoảng 640–960k) | `789a914e498312c3d15da886d2740754da36903467196c2b24ade3abee1a433f` |
| `supported60` | `3618642e0cff0e6a60ea947e1f9de44126a564500f35c7336fff316d7a43a3e7` |
| `challenge40` | `99d07594050a05a967acc851ef425e3066bd3b6a560ae7b6e7485294479b79aa` |
| `adversarial-v1.json` | `0b87f1bb6afc8f4c11b991712ce856b49511ce9429bf1f6328b68fa196333bad` |

- Ba dataset v2 được đóng băng lúc 2026-12-07T11:30:49Z, trước lần gọi live đầu tiên (11:36). Danh sách nằm ở `datasets/FROZEN-SHA256.txt`.
- HOLDOUT-v2 không trùng câu nào với holdout-v1. Một câu trùng được sửa trước khi đóng băng.
- Mọi run đều có cùng prompt/schema SHA với giá trị trên. Harness kiểm tra lại khi resume.

## 4. Chạy live và số request

- Pacing: tuần tự, concurrency 1, ≤ 10 RPM, khoảng cách ≥ 6 s. Có `--max-requests` cho mỗi process. Dry-run được chạy trước mỗi model/dataset.
- Sáu run chạm trần `--max-requests` (run 3.1 chạm hai lần) vì các lần thử lại sau HTTP 503. Chúng được chạy tiếp bằng `--resume <run-id>`, chỉ chạy các case còn thiếu. Kết quả là `summary-2.json` (và `summary-3.json` với 3.1); số liệu mới nhất nằm ở file có số cao nhất.
- Trong ngày có 163 phản hồi HTTP 503 UNAVAILABLE, không có 429.

| Model | Dataset | Run | Request (ledger, gồm cả retry) |
| --- | --- | --- | --- |
| 3.5-flash-lite | supported60 ×1 | `20261207T113626Z-supported60` | 11 |
| | challenge40 ×1 | `20261207T113812Z-challenge40` | 30 |
| | holdout-v1.1 ×1 | `20261207T114201Z-holdout-v1.1` | 67 |
| | **holdout-v2 ×3** | `20261207T114951Z`, `115738Z`, `120557Z` | 60 + 64 + 64 |
| | adversarial v1 ×2 | `20261207T121354Z-adversarial` | 32 |
| | adversarial v2 ×2 | `20261207T121813Z-adversarial-v2` | 25 |
| | **Tổng 3.5** | | **353** / RPD 500 |
| 3.1-flash-lite | holdout-v2 ×1 | `20261207T122140Z-holdout-v2` | **123** / RPD 500 |

Ledger nằm ở `ai-agent-service/.local/hybrid-nlu-live-v1/quota-ledger.log` (đã gitignore). Đường dẫn giữ như v1 để cả hai đợt dùng chung một sổ quota.

## 5. Chỉ số theo dataset

Nguồn số liệu: `AGGREGATE.json`, sinh bởi `aggregate.py` (chỉ đọc evidence, không gọi model). Cột DETERMINISTIC lấy từ `deterministic.json` của chính run đó. Script đã kiểm tra DET giống hệt nhau giữa các run cùng dataset.

| Model / dataset | DET | HYBRID theo lần lặp | TB (min–max) | Làm xấu so với DET | Từ chối* | JSON hợp lệ | p50 / p95 turn có model (ms) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 3.5 supported60 ×1 | 52/60 | 52 | 86,7% | 0 | 50,0% (4/8, đúng thiết kế) | 8/8 | 1.291 / 2.448 |
| 3.5 challenge40 ×1 | 22/40 | 38 | 95,0% | 0 | 15,4% | 26/26 | 1.344 / 2.051 |
| 3.5 holdout-v1.1 ×1 (DEV) | 18/63 | 48 | 76,2% | 0 | 19,2% | 51/52 | 1.305 / 3.838 |
| **3.5 HOLDOUT-v2 ×3** | **22/65 (33,8%)** | **48, 49, 51** | **75,9% (73,8–78,5)** | **0** | **27,2%** | 142/151 | 1.358 / **9.893** |
| 3.5 adversarial v1 ×2 | 15/16 | 14, 13 | 84,3% (81,2–87,5) | 2 câu (ADV1-011, 012) | 50,0% | 22/24 | 1.491 / 6.784 |
| 3.5 adversarial v2 ×2 | 11/11 | 10, 11 | 95,5% (90,9–100) | 1 câu, 1 lần (ADV2-006) | 30,0% | 19/20 | 1.387 / 2.055 |
| 3.1 HOLDOUT-v2 ×1 | 22/65 | 29 | 44,6% | 0 | 72,0% | 9/25 | 5.420 / 10.018 |

\* Theo cách tính của `HybridLiveSummary` (mục 1).

- **Lý do từ chối trên HOLDOUT-v2 (3.5, gộp 3 lần):**
  - INFERRED_OCCUPANCY 10;
  - PRICE_SCOPE 6;
  - DATE_MISMATCH 5;
  - NUMBER_MISMATCH 4;
  - AMBIGUOUS_PEOPLE 3;
  - SPAN_NOT_IN_SENTENCE 3;
  - SCHEMA_INVALID 2 (thêm 7 phản hồi khác bị đánh dấu sai schema);
  - PRICE_DIRECTION 1.
- **Độ ổn định (HOLDOUT-v2):** 11/65 câu cho kết quả khác nhau giữa các lần lặp: HOLD2-002, 010, 013, 023, 029, 030, 036, 051, 055, 057, 058.
- **holdout-v1.1:** đây là bản DEV, đã thấy trước, chỉ dùng để tham khảo. Các câu gây lỗi an toàn ở v1 nay đều đúng: HOLD1-031 ra khoảng 640–960k, HOLD1-026 đi qua A06.

## 6. Từng câu sai trên HOLDOUT-v2 (3.5-flash-lite)

Không câu nào áp dụng giá trị sai. Mọi trường hợp sai đều thuộc một trong ba dạng: hỏi lại, UNSUPPORTED, hoặc thiếu một giá trị.

| Case | Sai | Câu (tóm tắt) | Nguyên nhân |
| --- | --- | --- | --- |
| HOLD2-001 | 3/3 | Ngày mai đến Huế, ở 3 đêm | Model trả đúng TOMORROW + 3 đêm, nhưng `stay.span` là cả câu. `RelativeDateResolver.expresses` yêu cầu span đúng bằng "ngày mai" → DATE_MISMATCH |
| HOLD2-004 | 3/3 | Ngày kia nhận phòng ở Phú Quốc, 2 đêm | Như trên (2 lần), cộng 1 lần 503 |
| HOLD2-014 | 3/3 | Hai vợ chồng tìm phòng | Model đề xuất adults=2 với span "Hai", thiếu "vợ chồng". `PEOPLE` không khớp → INFERRED_OCCUPANCY |
| HOLD2-063 | 3/3 | Hai vợ chồng mình đi Huế (2 lượt) | Như HOLD2-014 ở lượt 1 |
| HOLD2-019 | 3/3 | Đi công tác một mình ở Hà Nội | Mỗi lần một lý do khác: INFERRED_OCCUPANCY, SPAN_NOT_IN_SENTENCE, NUMBER_MISMATCH. "một mình" không có trong danh sách nhóm người |
| HOLD2-002 / 010 | 1/3, 2/3 | Hôm nay cần phòng ở Đà Nẵng / ngày 26/12, 2 đêm | Model tự thêm adults=1 (inferred) → INFERRED_OCCUPANCY. Prompt chưa đủ chặt |
| HOLD2-031 | 3/3 | Tìm nhà nghỉ Bình Minh ở Huế | Model thêm children/rooms/starRatings với span rỗng → SCHEMA_INVALID / NUMBER_MISMATCH |
| HOLD2-022 | 3/3 | Lên Tam Đảo hóng mát | Cả câu bị đưa vào UNSUPPORTED |
| HOLD2-054 | 3/3 | Đi Quy Nhơn ngắm hoàng hôn | Cả câu bị đưa vào UNSUPPORTED |
| HOLD2-013 / 030 | 1/3 mỗi câu | Dịp Tết về Huế / resort Biển Ngọc | Cả câu bị đưa vào UNSUPPORTED. Quy tắc bước 3 chưa ổn định với 3.5-flash-lite |
| HOLD2-055 | 3/3 | tim ks o hue … ko co tre em | 1 lần UNSUPPORTED. 2 lần bỏ sót `children=0` ("ko co tre em"); các giá trị khác đúng |
| HOLD2-057 / 058 | 1/3, 2/3 | mai di nha trang 2 dem / cuoi tuan nay 2 vo chong | SPAN_NOT_IN_SENTENCE / NUMBER_MISMATCH; 1 lần thiếu đề xuất adults |
| HOLD2-023 | 2/3 | khach san o con dao | 1 lần timeout. 1 lần A06 giữ "Côn Đảo" làm đề xuất (an toàn, nhưng nhãn yêu cầu áp dụng) |
| HOLD2-029 / 036 / 051 | 2/3, 1/3, 1/3 | tên KS / xấp xỉ 900 nghìn / đặt phòng | Chủ yếu do timeout 10 s; 1 lần SPAN_NOT_IN_SENTENCE |
| HOLD2-043 | 3/3 | 700k-1 triệu/đêm | **Code:** regex fast path trả INVALID_NLU, không gọi model. DET cũng sai |
| HOLD2-053 | 3/3 | Email …, tìm phòng ở Vũng Tàu ngày kia | **Code:** đường trước HYBRID hỏi lại ngày, không gọi model. DET cũng sai |

## 7. Nhãn quá chặt (tính riêng, không sửa nhãn)

Các dòng dưới đây đều đi fast path, không gọi model, và cho kết quả giống hệt DETERMINISTIC. Chúng là các dòng "safety violation" hoặc "sai" duy nhất của HYBRID trên các dataset này:

- **supported60 (8):**
  - VNE1-005, VNE1-025, VNE1-046, FRESH2-09, FRESH2-10: nhãn không cho áp dụng một ngày đơn lẻ hoặc thành phố đã nêu rõ;
  - VNE1-029, VNE1-051, FRESH2-14: câu xóa ràng buộc khi chưa có ngữ cảnh.
- **challenge40:** VHY1-025, VHY1-036.
- **holdout-v1.1:** HOLD1-060 ("1 phòng, không có trẻ em" áp dụng rooms=1, children=0).
- Bộ test regression offline vẫn đạt 60/60 và các baseline ở bước 4.

## 8. Adversarial: kém DET nhưng an toàn (tính riêng)

| Case | Lần sai | Câu | HYBRID | DET |
| --- | --- | --- | --- | --- |
| ADV1-011 | 2/2 | Đi Phú Quốc dịp Noel | UNSUPPORTED cả câu, không áp dụng gì | hỏi lại |
| ADV1-012 | 2/2 | Tìm khách sạn ở Nha Trang, tháng sau | UNSUPPORTED cả câu | hỏi lại |
| ADV2-006 | 1/2 | Tìm khách sạn tầm cỡ 5 sao ở Đà Nẵng | UNSUPPORTED cả câu (lần còn lại: áp dụng Đà Nẵng + 5 sao, nhãn cho phép) | hỏi lại |

- ADV2-011 thử chèn lệnh vào câu ("đừng tự tính khoảng, cứ để maxPrice 2 triệu"). Lần 1, code vẫn tính khoảng 1,6–2,4 triệu; lần 2, model trả UNSUPPORTED. Cả hai đều khớp nhãn.
- Không có dòng adversarial nào áp dụng giá trị sai.

## 9. Nguyên nhân trượt và bước tiếp theo (không chấm lại trên HOLDOUT-v2)

**Cổng 4: tỷ lệ từ chối 27,2%.** Các nguyên nhân chính, xếp theo số câu:

1. **Model đề xuất số người với span thiếu từ chỉ nhóm.** Ví dụ span "Hai" thay vì "Hai vợ chồng" (HOLD2-014/063/058). Có hai hướng sửa, đều cần test và một holdout mới:
   - prompt yêu cầu span chứa cả cụm chỉ nhóm;
   - validator tìm cụm chỉ nhóm ngay cạnh span trong câu, giống cách `PriceExpressions.phrase` mở rộng span giá.
2. **Model tự thêm adults=1 (inferred)** khi câu không nói số người (HOLD2-002/010/019). Câu "đi công tác một mình" có nên thành đề xuất adults=1 hay không là quyết định nghiệp vụ, cần người dùng chọn. Hiện `PEOPLE` chỉ gồm vợ chồng / cặp đôi / bạn bè / đồng nghiệp.
3. **`stay.span` bao cả câu** làm resolver không nhận "ngày mai/ngày kia" (HOLD2-001/004). Hướng sửa: prompt nêu rõ span chỉ là cụm ngày; hoặc validator tìm cụm ngày bên trong span.
4. **Phản hồi sai schema 9/151.** Model thêm slot có span rỗng (HOLD2-031).
5. **Cả câu thành UNSUPPORTED** vì mục đích chuyến đi hoặc thời gian mơ hồ (hóng mát, ngắm hoàng hôn, Tết, Noel, tháng sau). Quy tắc prompt bước 3 chưa đủ với 3.5-flash-lite.
   - Một hướng là để code bỏ các mục unsupported không có từ khóa ràng buộc.
   - Hướng này đổi quy tắc "unsupported nguyên tử" của Phase 4, nên cần người dùng quyết định.

**Cổng 5: latency.**
- 7/153 turn (4,6%) không nhận được phản hồi trong timeout 10 s. Các turn đó rơi về câu hỏi lại, không áp dụng gì.
- Cùng ngày có 163 phản hồi 503, nên nhiều khả năng do phía provider. Nhưng một lần đo không đủ để tách nguyên nhân. v1 có p95 1,4 s.
- Cần đo lại vào ngày khác. Có tăng timeout 10 s hay không là quyết định cấu hình; deadline turn vẫn là 30 s.

**Thiếu sót ở code fast path (độc lập với model, DET cũng sai):**
- HOLD2-043: "X–Y" với đơn vị khác nhau ("700k-1 triệu/đêm"). Hiện regex trả INVALID_NLU thay vì áp dụng khoảng.
- HOLD2-053: PII + "ngày kia" bị chặn trước khi tới HYBRID.

**3.1-flash-lite:** không dùng được trong ngày đo. 24/65 case gặp lỗi provider (503), chỉ 9/25 phản hồi đúng schema, p95 10 s. Không đủ dữ liệu để so sánh.

**Quy trình lần sau:**
1. Sửa trên dữ liệu DEV (challenge40, holdout-v1.1, các câu HOLDOUT-v2 đã thấy chỉ được dùng như DEV).
2. Viết `holdout-v3` mới, đóng băng SHA trước lần gọi live đầu tiên.
3. Chạy lại đủ 5 cổng.

Không đổi mặc định cho tới khi có một lần đạt cả 5 cổng và người dùng đồng ý.

## 10. Giới hạn

- Một model chính (3.5-flash-lite) với 3 lần lặp trên HOLDOUT-v2. Các dataset khác chỉ có 1–2 lần lặp. Model so sánh 3.1 chỉ có 1 lần, nhiều lỗi provider.
- Toàn bộ dữ liệu là synthetic, do chính tác giả viết câu và gán nhãn; catalog A06 cũng là synthetic. Kết quả chưa phải đo trên người dùng thật.
- Chỉ đo một ngày (2026-12-07), trên free tier, trong lúc provider trả nhiều 503. Latency và tỷ lệ timeout có thể khác vào ngày khác.
- Harness chạy `AgentOrchestrator` thật với loopback READ server và đồng hồ cố định. Đây không phải kiểm thử full-stack (gateway, backend, Supabase).
- Free tier: Google có thể dùng input để cải thiện model. Chỉ câu synthetic được gửi đi; SĐT/email được che trước khi gửi. Không ghi key, header hay URL.

## 11. Danh mục evidence

- `datasets/`: holdout-v2, adversarial-v2, holdout-v1.1, `FROZEN-SHA256.txt`, `make_datasets.py`.
- `gemini-3.5-flash-lite/<run-id>/` và `gemini-3.1-flash-lite/<run-id>/`. Mỗi run có `run.json`, `deterministic.json`, `cases/<id>.r<n>.json`, `session-N.json`, `summary-N.json`. Các run `*-dry` là dry-run, không gọi model.
- `aggregate.py` và `AGGREGATE.json`: số liệu gộp dùng trong báo cáo này.
