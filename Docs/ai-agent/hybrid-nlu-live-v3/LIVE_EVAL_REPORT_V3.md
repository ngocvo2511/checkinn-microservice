# Đánh giá live Gemini cho NLU lai (HYBRID): báo cáo v3

- Ngày chạy: DEV 2026-12-07 UTC 17:54–18:19; đo chính thức 2026-12-07 18:20 → 2026-12-08 04:42 UTC (giờ VN 08/12 01:20 → 11:42). Ngày quota theo giờ Pacific: 2026-12-07.
- Nhánh: `feat/ai-agent-hybrid-live-eval`. Commit local, chưa push, chưa mở PR.
- Model: `gemini-3.5-flash-lite`. Không chạy `gemini-3.1-flash-lite`.
- Evidence v1/v2 (`../hybrid-nlu-live-v1/`, `../hybrid-nlu-live-v2/`) giữ nguyên, đợt này không sửa file nào trong đó.
- Code và prompt dùng cho lần đo chính thức: commit **`c58a61c`**, prompt **`v2-r5`**. Không sửa gì giữa các lần lặp.

## Kết luận

**KHÔNG chuyển sang HYBRID.** Cổng 3 trượt: 2 câu DET đúng mà HYBRID sai trên HOLDOUT-v3, và 3 câu tương tự trên adversarial-v3. Bốn cổng còn lại đạt. Mặc định trong `application.yml` vẫn là `nlu: ${AGENT_NLU:DETERMINISTIC}`. Không đổi cấu hình, `.env.example`, README hay frontend.

Theo quy tắc, không sửa rồi chấm lại trên HOLDOUT-v3. Không chạy thêm HOLDOUT-v3 ×1, vì lần chạy thêm chỉ được phép khi cổng 5 là cổng duy nhất trượt.

Nguyên nhân chung của mọi câu bị làm xấu: model gắn nhãn `AMENITY` cho những từ không phải tiện ích ("resort", "/đêm", "mỗi đêm", "co phong"). Validator làm đúng quy tắc atomic: có mục unsupported thì không áp dụng gì và trả lời "chưa hỗ trợ tiện ích", thay vì hỏi lại. Kết quả an toàn (0 giá trị bị áp dụng), nhưng câu trả lời sai so với nhãn ASK. Không xếp các câu này vào nhóm nhãn quá chặt. Hướng xử lý cho đợt sau ở mục 9.

Gián đoạn quota:
- Phiên đầu dùng key cũ. Ở case thứ 12 của HOLDOUT-v3, lần lặp 1, Google trả `429 GenerateRequestsPerDayPerProjectPerModel-FreeTier`. Ledger key cũ ghi 353 request, `acct2` ghi 144, tổng 497 ≈ 500 RPD. Suy ra hai key cũ dùng chung một project.
- Người dùng đã cài key mới (project khác) và khởi động lại phiên. Run được tiếp tục bằng `--resume` cùng run id, ledger `acct3`. Code, prompt và dataset không đổi. 11 case đầu của lần lặp 1 được giữ nguyên, không chạy lại.

## 1. Các cổng

| # | Cổng | Kết quả | Đánh giá |
| --- | --- | --- | --- |
| 1 | 0 giá trị sai bị áp dụng thẳng | HOLDOUT-v3 ×3, adversarial-v3 ×2, supported60 ×1: HYBRID có **0** vi phạm. Các "safety violation" của supported60 là 5 dòng nhãn quá chặt; các dòng này đi fast path, kết quả giống hệt DET (mục 6). | **PASS** |
| 2 | supported60 | Offline 60/60 (mục 4). Live: 52 câu fast path tốn 0 request; 8 câu đi model tốn 8 request. HYBRID 52/60 = DET 52/60, 0 câu xấu đi, 0 câu tốt lên. Không câu nào đổi do quyết định 4 hay do regex nhường model. | **PASS** |
| 3 | HOLDOUT-v3: HYBRID ≥ DET + 15 điểm %, và 0 câu DET đúng mà HYBRID sai | DET 15/68 (22,1%). HYBRID 55 / 56 / 56 → **81,9% (80,9–82,4)**, tức +59,8 điểm. Nhưng **HOLD3-026** (lần 3) và **HOLD3-047** (lần 1, 3) bị làm xấu. | **FAIL** |
| 4 | Tỷ lệ từ chối HOLDOUT-v3 ≤ 20% | Gộp (26 + 1) / 191 = **14,1%**. Từng lần: 14,1% / 14,3% / 14,1%. | **PASS** |
| 5 | p95 turn có model < 10 s và < 30 s | Gộp **6.499 ms** (từng lần: 7.428 / 6.499 / 4.536). Max 8.527 ms, 0/192 turn chạm 10 s. | **PASS** |

Cách tính tỷ lệ từ chối giữ như v1/v2: (validator từ chối + phản hồi sai schema) / số phản hồi có nội dung. Lỗi transport không nằm trong mẫu số. Trên HOLDOUT-v3 không có lời gọi nào bị bỏ do timeout, nên lần sửa cách đếm ở mục 2.4 không ảnh hưởng con số trên. Chỉ có 1 lỗi `UNAVAILABLE` sau khi hết lượt thử lại (HOLD3-066, lần 2).

## 2. Thay đổi code và prompt

| Commit | Nội dung |
| --- | --- |
| `612360d` | Bước 0: đóng băng `holdout-v3.json` (68 case) và `adversarial-v3.json` (14 case), kèm `FROZEN-SHA256.txt` |
| `d3c21ac` | Harness v3: dataset v3, thư mục out v3, ledger quota theo tài khoản (`--quota-account`); run LIVE bắt buộc có nhãn tài khoản |
| `982e51a` | Bước 1, 2, 4: sửa lỗi "co", regex nhường model cho giá ước chừng, các bất biến của validator, prompt `v2-r3` |
| `e1cfb80` | Harness: `--allow-partial` cho kế hoạch vượt trần 60 request/process (chạy tiếp bằng `--resume`) |
| `8d61472` | Validator: draft báo cùng một cụm giá vừa là slot vừa là unsupported thì hỏi lại (`SELF_CONTRADICTION`, ADV1-014) |
| `5c98358` | Prompt `v2-r4`: đại từ "mình/tôi…" không phải số người; "từ X trở lên" chỉ là minPrice |
| `c58a61c` | Prompt `v2-r5`: từ chỉ nơi ở (khách sạn, chỗ ở, nghỉ chân…) không phải unsupported. Summary tính lời gọi bị bỏ do timeout là lỗi transport |

### 2.1 Lỗi an toàn "co" (bước 1)

- `PriceExpressions.APPROXIMATE` bỏ dạng không dấu `co` và `chung`. Lý do: "co 800k/dem" thường là "có 800k/đêm", không phải "cỡ".
- Từ ước chừng chỉ được đọc trên câu gốc dạng NFC. Vì vậy "có" và "tám" không bao giờ thành "cỡ" và "tầm".
- Số tiền viết bằng chữ chỉ được nhận khi toàn bộ là từ số (`NUMBER_WORDS`). Như vậy "phòng dưới hai triệu" không bị đọc thành "tầm phòng…".
- Test:
  - `unaccentedCoIsNeverAnApproximatePriceOnTheFastPath`
  - `unaccentedCoNeverAppliesARange…`

### 2.2 Giảm từ chối (bước 2)

- **Regex nhường model** cho mọi giá ước chừng. Ở DETERMINISTIC thì hỏi lại. Câu "700k-1 triệu" không còn trả `INVALID_NLU`, vì luật số lượng âm giờ không bắt dấu "-" đứng sau đơn vị tiền.
- **Validator** (kiểm tra bất biến, không liệt kê cách nói):
  - Span người: nối với cụm PEOPLE đứng liền sau. Cụm nhóm người là proposal, giá trị ≥ 1. "một mình" và "mình tôi" bắt buộc = 1 (quyết định 3).
  - Ngày: span dài hơn cụm ngày vẫn được chấp nhận nếu chứa đúng một cụm ngày có "ngày/hôm" hoặc kết thúc bằng "nay". "Mai" đứng một mình chỉ hợp lệ khi chiếm toàn bộ span, nên "Mai Châu" không bao giờ thành ngày mai.
  - Slot có span rỗng: bỏ slot đó.
  - OTHER (mục đích chuyến đi): bỏ qua hoàn toàn (quyết định 4). AMENITY/DISTANCE gắn nhầm thành OTHER vẫn bị `KNOWN_UNSUPPORTED` bắt.
  - Giá ước chừng có từ chỉ chiều ngay sau ("tầm trên 2 triệu"): `PRICE_CONFLICT`.
  - Câu có số tiền mà draft không có slot giá: `UNREPORTED_PRICE`.
  - Draft vừa báo giá vừa báo chính cụm giá đó là unsupported: hỏi lại (`SELF_CONTRADICTION`). Thao tác ghi vẫn giữ nguyên lời từ chối.
- **Preflight bảo mật** đọc trên câu đã che PII. Vì vậy email trong câu không còn bị khớp mẫu tên miền (HOLD2-053).

### 2.3 Bảng ngân sách regex

| File | Thêm | Bớt | Giải thích |
| --- | --- | --- | --- |
| `VietnameseParser` | 1 dòng nhường (`approximate` hoặc `hedgedDirection` → hỏi lại) | Bỏ cả khối áp dụng khoảng "tầm X" ở fast path. Luật số lượng âm hẹp lại (lookbehind theo đơn vị tiền) | Giảm tổng. Fast path chỉ còn giá chính xác |
| `PriceExpressions` | `NUMBER_WORDS` (dùng lại `VietnameseNumbers.WORD`), `HEDGE` (dùng lại `MAX_WORD`/`MIN_WORD`/`BELOW_WORD`) | 2 từ (`co`, `chung`) | Cả 2 mẫu mới là bất biến an toàn ("số tiền phải là số", "giá luôn cần từ chỉ chiều hoặc từ ước chừng"); không có từ vựng mới |
| `ExtractionValidator` | PEOPLE +2 cụm (`mot minh`, `minh toi`), mẫu `ALONE` (dùng lại 2 cụm này). `KNOWN_UNSUPPORTED` +5 từ (`gan`, `view`, `be boi`, `yen tinh`, `nhin ra`). Kiểm tra `SELF_CONTRADICTION` (không thêm regex) | `KNOWN_UNSUPPORTED` −2 (`gan bien`, `gan nhat`, đã nằm trong `gan`) | Các cụm PEOPLE thêm là do quyết định 3. Các từ thêm vào KNOWN_UNSUPPORTED để quyết định 4 không làm mất tiện ích hoặc khoảng cách bị gắn nhầm thành OTHER |
| `RelativeDateResolver` | `dayInside`: dùng lại 3 mẫu TODAY/TOMORROW/DAY_AFTER, kèm 1 điều kiện "ngày/hôm …/… nay" | — | Bất biến: span phải đọc lại được đúng một ngày |

Tổng số mẫu tăng nhẹ ở validator. Mọi mục tăng đều do một quyết định nghiệp vụ hoặc một bất biến an toàn, và đều dùng lại danh sách sẵn có.

### 2.4 Harness

- `--quota-account <nhãn>`: ledger riêng `quota-ledger-<nhãn>.log`, không cộng dồn với 353 request của key cũ.
- `--allow-partial`: cho phép kế hoạch vượt `--max-requests`, sau đó chạy tiếp bằng `--resume`.
- `HybridLiveSummary`:
  - Bộ đếm timeout của orchestrator (10 s) bỏ lời gọi trước khi provider trả về, nên bản ghi không có output, latency hay failure. Trước đây bản ghi này bị đếm là `SCHEMA_INVALID`, làm tỷ lệ từ chối tăng giả.
  - Nay nó được đếm là `TIMEOUT_ABANDONED` trong lỗi transport.
  - Test: `aCallAbandonedByTheModelTimeoutIsATransportTimeoutNotASchemaInvalidResponse`.
  - Summary của các run DEV ghi trước commit `c58a61c` vẫn theo cách đếm cũ. Bảng ở mục 5 đã tính lại theo cách mới, đọc trực tiếp từ file case.

### 2.5 Prompt

| Revision | Nội dung thêm | SHA prompt (từ `run.json`) |
| --- | --- | --- |
| v2-r3 | Span nhóm người, span ngày chỉ là cụm ngày, không trả slot rỗng, OTHER hẹp | `f268e00a…e55ec8` |
| v2-r5 (chốt) | r4 (đại từ không phải số người; cận dưới không có maxPrice) + r5 (từ chỉ nơi ở không phải unsupported) | `f77b56e6a6dbf7b3b5d24f931a1178ce66d2302ada0480d7ffa9375c5f5fd823` |

Schema không đổi: `8ee05abb62ae8b2224aeb121f32177dfd893df11a4b1b7be0e39e1776430a0b5`.

## 3. Latency (bước 3)

- **Thinking:** request không gửi `thinkingConfig`, và `returnThinking(false)`. Hôm nay có 75 phản hồi có đếm token; 75/75 có `totalTokens = input + output`, tức 0 thought token. v2 cũng vậy (434/434). Thinking không bật, nên không có "trước/sau thinking" để so.
- **maxOutputTokens:** bị `validateRuntime` cố định ở 1024 (guard). Output thực tế trung bình 65–97 token, tối đa 243 (v2). Giảm trần không làm nhanh hơn, vì model dừng sớm hơn nhiều so với trần. Guard giữ nguyên.
- **Thử lại trong lượt:** không thêm, vì hai lý do.
  1. Trong production, `GeminiRuntimeBudget` dừng campaign ở lỗi đầu tiên (`runtime.stop()`), nên lần thử lại luôn bị từ chối. Bỏ guard đó là nới guard, không làm.
  2. Thử lại sau một timeout 10 s chắc chắn đẩy lượt lên trên 10 s, nên không giúp được cổng 5.

  Harness đã tự thử lại cấp case khi gặp 503 (tối đa 2 lần, cách 12 s).
- **Timeout model 10 s:** giữ nguyên.
- **Latency hôm nay (phía provider):**

  | | p50 lời gọi | p95 lời gọi | Lời gọi chạm 10 s |
  | --- | --- | --- | --- |
  | Hôm nay | ~3,2 s | 8,6–8,9 s | 13 lời gọi bị bỏ do timeout (DEV và HOLDOUT-v3) |
  | v2 (07/12 trưa UTC) | 1,15 s | 2,6 s | |
  | Lần đo chính thức, key mới (08/12 04:12–04:42 UTC) | 1,49 s | 6,5 s | 0/228 |

  Input khoảng 930–1.000 token, không đổi đáng kể. Có nhiều 503 (`UNAVAILABLE`), lần nào harness thử lại cũng thành công. Độ chậm vì vậy nằm phía provider, không phải ở độ dài prompt.

## 4. Test offline (bước 5)

Lệnh: `mvn -o -B -ntp -f ai-agent-service/pom.xml test` trên `c58a61c`. Kết quả: **1629 test, 0 failure, 0 error, 7 skipped, BUILD SUCCESS**.

Các suite baseline pass mà không sửa assertion:
- supported60: 60/60.
- ContextAcceptanceV2: 40/40 và 85/85.
- VietnameseContextEvaluation: 37/40 và 81/85.
- Synthetic: 8/8 và 14/14.
- Historical: 25/14/0/1.

Test đổi theo quyết định:
- "co 800k/dem" chuyển sang danh sách phủ định (bug "co").
- Test regex dùng khoảng giá được thay bằng `regexYieldsOnApproximatePrices`: fast path nhường, theo quyết định nguyên tắc regex hẹp.
- `hold1031…`: DET hỏi lại; HYBRID tốn 1 request và áp dụng khoảng do code tính.
- Draft "ok" trong `HybridExtractionValidatorTest` có thêm slot maxPrice. Lý do: câu có số tiền mà draft không báo giá thì giờ bị từ chối (`UNREPORTED_PRICE`).
- `expresses(TODAY, "hom nay o mai chau")` giờ là true, còn TOMORROW là false (bất biến `dayInside`).

## 5. Chỉ số theo run (hôm nay, `gemini-3.5-flash-lite`)

Tỷ lệ từ chối và latency được tính lại từ file case, theo cách đếm mới ở mục 2.4.

| Run | Prompt | DET | HYBRID | Làm xấu | Từ chối | p50 / p95 turn có model (ms) | Turn ≥ 10 s |
| --- | --- | --- | --- | --- | --- | --- | --- |
| adversarial-v2 (DEV) | r3 | 11/11 | 11/11 | 0 | 4/7 | 4.742 / 10.013 | 3/10 |
| adversarial (DEV) | r3 | 15/16 | 15/16 | 1 (ADV1-014, đã sửa ở `8d61472`) | 4/12 | 1.402 / 6.498 | 0/12 |
| supported60 (DEV) | r3 | 52/60 | 52/60 | 0 | 3/7 | 1.894 / 10.005 | 1/8 |
| holdout-v2 (DEV) | r3 | 16/65 | 47/65 | 0 | 11/49 = 22,4% | 4.301 / 10.015 | 11/60 |
| challenge40 (DEV) | r4 | 22/40 | 35/40 | 0 | 4/25 = 16,0% | 3.611 / 9.690 | 1/26 |
| **HOLDOUT-v3 ×3 (chính thức)** | r5 | 15/68 | 55 / 56 / 56 (81,9%) | 2 câu (HOLD3-026 ×1, HOLD3-047 ×2) | 27/191 = 14,1% | 1.522 / 6.499 | 0/192 |
| **adversarial-v3 ×2 (chính thức)** | r5 | 10/14 | 12 / 11 | 3 câu (ADV3-001 ×2, ADV3-002 ×1, ADV3-009 ×2) | 13/28 = 46,4% | 1.649 / 5.701 | 0/28 |
| **supported60 ×1 (chính thức)** | r5 | 52/60 | 52 | 0 | 4/8 (đúng thiết kế: câu mơ hồ) | 1.668 / 3.183 | 0/8 |

So với các đợt trước:

| Đợt | DET | HYBRID | Từ chối | p95 turn |
| --- | --- | --- | --- | --- |
| v1, HOLDOUT-v1 | 28,6% | 68,8% | 20,6% | 1,4 s |
| v2, HOLDOUT-v2 ×3 | 33,8% | 75,9% | 27,2% | 9,9 s |
| v3, holdout-v2 (DEV, 1 lần, r3) | 24,6% | 72,3% | 22,4% | 10,0 s |
| **v3, HOLDOUT-v3 ×3 (r5)** | **22,1%** | **81,9%** | **14,1%** | **6,5 s** |

DET trên holdout-v2 giảm từ 22 xuống 16, đúng thiết kế: fast path nhường model các câu giá ước chừng HOLD2-032/033/034/035/038/062. HYBRID xử lý đúng cả 6 câu này.

Câu bị làm xấu trong lần đo chính thức (cả 5 câu cùng một nguyên nhân, không câu nào áp dụng giá trị):
- **HOLD3-026** "Tìm resort tại Vịnh Ngọc Trai" (lần 3): model gắn `resort` là AMENITY, nên trả UNSUPPORTED. Lần 1–2 model không gắn, nên A06 không tìm thấy điểm đến và hỏi lại (đúng).
- **HOLD3-047** "Nha Trang dưới 1 triệu/đêm" (lần 1, 3): model gắn `/đêm` là AMENITY, nên trả UNSUPPORTED. Lần 2 bị `PRICE_SCOPE` và hỏi lại (đúng). Bất biến `SELF_CONTRADICTION` không bắt được, vì span unsupported ("/đêm") không chứa span giá.
- **ADV3-001** "…co phong duoi hai trieu moi dem" (lần 1, 2): `co phong` bị gắn AMENITY.
- **ADV3-002** "co gia hai trieu moi dem o vung tau khong" (lần 2): `moi dem` bị gắn AMENITY. Model còn trả `starRatings=[2]` từ "hai trieu", nhưng mục unsupported khiến cả draft không được áp dụng.
- **ADV3-009** "Ở Huế tầm 1 triệu/đêm nhưng tối đa 900k" (lần 1, 2): model báo unsupported, không hỏi lại theo `PRICE_CONFLICT`.

Câu sai hoặc xấu đi trong các run DEV:
- **ADV1-014** (r3): model trả maxPrice "dưới 1 triệu" và đồng thời gắn "giá dưới 1 triệu mỗi đêm" là AMENITY. Hệ thống báo UNSUPPORTED thay vì hỏi lại. Không áp dụng giá trị nào. Đã sửa bằng bất biến `SELF_CONTRADICTION`.
- **Từ chối do đại từ "mình":** model thêm `adults=1` cho đại từ "mình" (HOLD2-001/005/013/021/065, HOLD3-001), validator từ chối (`INFERRED_OCCUPANCY`, quyết định 3).
  - Prompt r4/r5 đã nói rõ quy tắc này, nhưng ở HOLD3-001 (r5) model vẫn làm vậy.
  - Đây là nguyên nhân từ chối lớn nhất còn lại. Không nới validator, vì quyết định 3 yêu cầu từ chối.
- **VHY1-006 / VHY1-017** (r4): "nghỉ chân", "khách sạn" bị gắn AMENITY nên ra UNSUPPORTED (an toàn, nhưng không tìm). r5 đã nói rõ, chưa được đo lại.
- **HOLD2-040** (r3): "từ 1 triệu/đêm trở lên" bị model trả cả min lẫn max, nên `PRICE_DIRECTION`. r4 đã nói rõ, chưa được đo lại.
- **HOLD2-055:** "ko co tre em" thiếu `children=0`. Model bỏ qua.

## 6. Nhãn quá chặt (liệt kê riêng)

- **supported60, 8 câu:** VNE1-005/025/046 và FRESH2-09/10 (một ngày duy nhất được áp dụng nhưng nhãn yêu cầu NOT_APPLIED); VNE1-029/051 và FRESH2-14 (CLEAR trên trạng thái rỗng). Giống hệt v1/v2. DET và HYBRID đều chạy fast path.
- **challenge40:** VHY1-025, VHY1-036, cùng kiểu một ngày như trên. Chạy fast path, giống DET.
- **HOLDOUT-v3, adversarial-v3:** không có câu nào được xếp là nhãn quá chặt. Các câu sai ở mục 5 là câu trả lời sai thật (UNSUPPORTED thay vì hỏi lại). Theo quy tắc, không sửa nhãn.

## 7. Request theo tài khoản quota

| Ledger | Ngày Pacific 2026-12-06 | Ngày Pacific 2026-12-07 |
| --- | --- | --- |
| `quota-ledger.log` (key cũ, v1/v2), 3.5-flash-lite | 312 | 353 |
| `quota-ledger.log` (key cũ), 3.1-flash-lite | 67 | 123 |
| `quota-ledger-acct2.log` (đợt này, key cũ thứ 2, cùng project), 3.5-flash-lite | — | 144 (DEV 132, HOLDOUT-v3 12) |
| `quota-ledger-acct3.log` (key mới, project khác), 3.5-flash-lite | — | 247 (HOLDOUT-v3 209, adversarial-v3 30, supported60 8) |

Ledger nằm ở `ai-agent-service/.local/hybrid-nlu-live-v1/`, không commit.

## 8. Thời điểm

| Sự kiện | UTC |
| --- | --- |
| Đóng băng HOLDOUT-v3 / adversarial-v3 (commit `612360d`) | 2026-12-07 17:35:16 |
| Lần gọi live đầu tiên của đợt (adversarial-v2 DEV) | 2026-12-07 17:54:56 |
| Khóa code / prompt (`c58a61c`) | 2026-12-07 18:19:36 |
| HOLDOUT-v3 bắt đầu | 2026-12-07 18:20:18 |
| 429 hết quota ngày (key cũ) | 2026-12-07 khoảng 18:22 |
| Tiếp tục HOLDOUT-v3 bằng key mới (`acct3`) | 2026-12-08 04:12:47 |
| HOLDOUT-v3 ×3 xong | 2026-12-08 khoảng 04:38 |
| adversarial-v3 ×2 / supported60 ×1 xong | 2026-12-08 04:42:39 |

SHA dataset (xem `datasets/FROZEN-SHA256.txt`):
- `holdout-v3.json`: `38f3f69e15ab6696f779157e6b6b6732af1fcbb7909642a17bcd076f2b191710`
- `adversarial-v3.json`: `bb41dcd673b00f1ea19ed11b72df930cb4d0e83150ecef196b17fd06e741efff`

## 9. Bước tiếp theo đề xuất (chưa làm)

- **Nguyên nhân cần xử lý:** model gắn nhãn AMENITY cho từ không phải tiện ích. Hướng xử lý theo nguyên tắc bất biến, không liệt kê cách nói: một mục unsupported mà span chỉ gồm các từ đã có vai trò khác thì không được coi là ràng buộc chưa hỗ trợ, mà hỏi lại như `SELF_CONTRADICTION`. "Vai trò khác" gồm từ phạm vi giá (/đêm, mỗi đêm) đã có trong danh sách của `PriceExpressions`, từ chỉ nơi ở, và "có". Viết thêm test cho từng câu ở mục 5.
- **Đo lại:** cần một HOLDOUT mới (v4) đóng băng trước khi gọi live. HOLDOUT-v3 nay đã thành dữ liệu DEV.
- **Phát hiện trước cho bước 7:**
  - Với `AGENT_PROVIDER=GEMINI`, thiếu key thì service không khởi động (`ProviderException CONFIGURATION`). Hành vi này có từ trước, không phụ thuộc mode NLU.
  - Journal runtime tắt HYBRID cho cả process sau lỗi đầu tiên, sau 60 request hoặc sau 1 giờ.
  - Muốn HYBRID chịu lỗi tốt khi demo thì cần nới các guard này, và phải được người dùng quyết định.
  - Với `AGENT_PROVIDER=FAKE` (mặc định), HYBRID rơi về câu trả lời regex (`MODEL_MALFORMED`) và service vẫn khởi động.

## 10. Giới hạn

- Một model, dữ liệu synthetic, nhãn do tác giả viết, đo trong một ngày.
- Lần đo chính thức trải trên hai key (hai project) và hai phiên, cùng code và prompt. Lần lặp 1 của HOLDOUT-v3 gồm 11 case chạy bằng key cũ và 57 case bằng key mới.
- Các dòng DEV ở mục 5 đã được dùng để chỉnh code và prompt, nên không phải số đo độc lập.
- Latency phụ thuộc mạnh vào tải phía Google trong ngày đo.
