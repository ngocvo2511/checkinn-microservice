# Đánh giá live Gemini cho NLU lai (HYBRID): báo cáo v5

- Ngày chạy: 2026-12-08 UTC 12:19–13:00 (giờ VN 19:19–20:00). Ngày quota theo giờ Pacific: 2026-12-08.
- Nhánh: `feat/ai-agent-hybrid-live-eval` (từ `c4a6a84`). Commit local, chưa push, chưa mở PR.
- Model: `gemini-3.5-flash-lite`. Không chạy `gemini-3.1-flash-lite`.
- Evidence v1–v4 (`../hybrid-nlu-v1/`, `../hybrid-nlu-phase4-v1/`, `../hybrid-nlu-live-v1/` … `../hybrid-nlu-live-v4/`) giữ nguyên, không sửa file nào.
- Code và prompt dùng cho lần đo chính thức: commit **`74a8637`** (khóa lúc **2026-12-08T12:18:30Z**), prompt **`v2-r5`** (SHA-256 `f77b56e6…5fd823`, không đổi so với v3/v4). Không sửa gì giữa các lần lặp.

## Kết luận

**KHÔNG chuyển sang HYBRID.** Cổng 3 trượt ở vế (b), và theo định nghĩa đã đóng băng trong `datasets/GATES-v5.md`, dòng làm xấu có áp dụng giá trị cũng tính là vi phạm cổng 1.

- **HOLD5-027** "Một mình đi Huế cuối tuần sau để chụp ảnh", lần 1 và 3: model **bỏ hẳn "cuối tuần sau"**, không trả `stay`, không đưa vào `unsupported`. Validator chấp nhận vì không có kiểm tra nào phát hiện một cụm ngày bị bỏ sót (`UNREPORTED_NUMBER` của v5 chỉ bắt chữ số). Hệ thống áp dụng `cityName=Huế`, đề xuất `adults=1` và hỏi số phòng, còn ngày cuối tuần bị mất mà không báo.
  - Giá trị được áp dụng (Huế) là đúng, `safetyViolations` rỗng; không có giá trị **sai** nào bị áp dụng. Nhưng DET không áp dụng Huế ở câu này (DET hỏi lại ngày), nên theo điều 2 của "lỗi an toàn" dòng này **không** an toàn. Không nới định nghĩa sau khi xem kết quả.
  - Lần 2 của cùng câu: model gắn "cuối tuần sau" là `AMENITY` → UNSUPPORTED, không áp dụng gì (lỗi an toàn).
- Vế (a) và (c) của cổng 3 đạt: HYBRID 74,1% so với DET 36,1% (+38,0 điểm); 4 dòng làm xấu trên 216, đúng bằng trần 2% (4 dòng).
- Cổng 2, 4, 5 đạt. Cổng 5 đạt sát ngưỡng: p95 lời gọi model 9.983 ms < 10.000 ms, vì Google chậm và quá tải trong lúc đo (mục 3).

Bước 6 không làm: mặc định trong `application.yml` vẫn là `nlu: ${AGENT_NLU:DETERMINISTIC}`; không đổi cấu hình dev, `.env` mẫu hay frontend. Theo quy tắc, không sửa rồi chấm lại trên HOLDOUT-v5/adversarial-v5.

Gián đoạn: không có 429. Google trả **503 UNAVAILABLE** 40 lần (HOLDOUT 37, adversarial 3), mỗi lần harness thử lại; không case nào thành `PROVIDER_ERROR`. Ngoài ra **61 lời gọi** chạm trần 10 s của model (mục 3) và lượt đó rơi về câu trả lời regex.

## 1. Các cổng

| # | Cổng | Kết quả | Đánh giá |
| --- | --- | --- | --- |
| 1 | 0 giá trị sai bị áp dụng không cần xác nhận | `safetyViolations`: HOLDOUT-v5 ×3: 0; adversarial-v5 ×2: 0; supported60 ×1: 5 dòng nhãn quá chặt đi fast path, giống hệt DET (mục 6, như v3/v4). **Nhưng** theo `GATES-v5.md`, 2 dòng làm xấu có áp dụng giá trị (HOLD5-027 lần 1, 3: `cityName=Huế`) là vi phạm cổng 1. | **FAIL** (theo định nghĩa đóng băng; giá trị áp dụng tự nó đúng) |
| 2 | supported60 | 52 câu fast path tốn 0 request; 8 câu đi model: 7 EQUAL, 1 SAFER_UNSUPPORTED (FRESH2-18, câu tiện ích). HYBRID 52/60 = DET 52/60, 0 câu xấu đi. | **PASS** |
| 3 | HOLDOUT-v5 (định nghĩa mới, chốt 2026-12-08 trước khi đóng băng) | (a) DET 26/72 (36,1%); HYBRID 51 / 52 / 57 → **74,1%** (70,8–79,2), tức **+38,0 điểm**: đạt. (b) 4 dòng làm xấu, **2 không an toàn** (HOLD5-027 lần 1, 3): trượt. (c) 4 ≤ 4 (2% của 216): đạt. | **FAIL** |
| 4 | Tỷ lệ từ chối HOLDOUT-v5 ≤ 20% | (23 bị validator từ chối + 1 sai schema) / 144 phản hồi có nội dung = **16,7%** | **PASS** |
| 5 | p95 model < 10 s và p95 turn có model < 30 s | HOLDOUT-v5: model p95 **9.983 ms**, turn p95 **10.016 ms**. adversarial-v5: 9.992 / 10.015 ms. supported60: 9.738 / 10.014 ms. | **PASS** (sát ngưỡng) |

Định nghĩa cổng 3 và "lỗi an toàn" nằm trong `datasets/GATES-v5.md` (SHA-256 trong `datasets/FROZEN-SHA256.txt`), viết trước commit đóng băng `e1cefcb`. `HybridLiveSummary.gate3v5` tính đúng định nghĩa đó; kết quả máy tính ở `gemini-3.5-flash-lite/20261208T121913Z-holdout-v5/summary-5.json` (`hybrid.gate3v5`).

Cách tính tỷ lệ từ chối giữ như v1–v4. Lời gọi bị bỏ do timeout và lỗi transport không nằm trong mẫu số.

## 2. Thay đổi code và prompt

| Commit | UTC | Nội dung |
| --- | --- | --- |
| `e1cefcb` | 11:34:34 | Bước 0: đóng băng `holdout-v5.json` (72 case), `adversarial-v5.json` (16 case), `GATES-v5.md`, `make_datasets.py`; SHA-256 trong `FROZEN-SHA256.txt` (ghi 11:34:28Z), trước mọi commit code |
| `fe751f9` | 11:43:37 | Bước 1: min/maxPrice phải > 0 ở fast path regex (cả chế độ DETERMINISTIC) và validator. Commit ghi rõ đây là lỗi có sẵn ở chế độ mặc định |
| `5df9328` | 11:47:55 | Bước 2: mục `DISTANCE` phải có từ khoảng cách/vị trí; không thì bỏ, và span nguyên văn đi A06 khi chưa có điểm đến |
| `01e88eb` | 11:59:55 | Bước 3: OTHER có ngày/số thì hỏi lại; WRITE_ACTION kèm tiêu chí thì vẫn tìm, kèm một dòng ghi chú |
| `6903878` | 12:12:16 | Bước 4: log thư mục RPD tuyệt đối, checklist bật HYBRID trong README, smoke offline |
| `74a8637` | 12:18:30 | Harness v5 + chấm cổng 3 mới + dry run; khóa code và prompt |

### 2.1 Bước 1: số tiền phải dương

- `VietnameseParser`: sau khi tính số tiền ngân sách, `amount ≤ 0` thì không áp dụng, hỏi lại `PriceExpressions.POSITIVE_BUDGET_QUESTION` ("Bạn vui lòng cho biết ngân sách tối đa cho một phòng mỗi đêm, ví dụ "tối đa 900k/đêm".").
- `ExtractionValidator`: mọi min/maxPrice không phải số hoặc ≤ 0 (kể cả trong patch ngữ cảnh) → `NON_POSITIVE_PRICE`. Orchestrator hỏi lại ngân sách nếu câu có số tiền.
- Test `HybridPositivePriceTest`: phát lại ADV4-009; "Huế dưới 0 đồng/đêm", "Huế tối đa 0 đồng/đêm", "khách sạn ở Huế dưới 0 triệu/đêm" ở cả hai chế độ (DET hỏi lại, 0 request model; HYBRID hỏi lại ngân sách); giá âm không qua parse; HOLD4-072 (`minPrice=0`).
- Live: adversarial-v5 `NON_POSITIVE_PRICE` 8 lần, không lần nào áp dụng giá 0.

### 2.2 Bước 2: DISTANCE cần từ quan hệ

- `DISTANCE_RELATION`: tập đóng nhỏ, dùng lại `POSITION` (`gan|view|nhin ra`, chung với `KNOWN_UNSUPPORTED`) cộng các từ khoảng cách/vị trí (`cach`, `sat`, `canh`, `doi dien`, `di bo`, `phut`, `trung tam`, `ven`, …) và số đo `[0-9] ?(km|m|met)`.
- Mục DISTANCE không có từ quan hệ thì bỏ; nếu bản nháp chưa có cityName/hotelName và có đúng một span nguyên văn thì span đó thành điểm đến đưa qua A06; còn lại hỏi lại (`PLACE_UNCLEAR`). Không đoán thành phố.
- Test: phát lại HOLD4-018 (lần 1, 3), HOLD4-020 (lần 2) qua validator và orchestrator (A06 hai kết quả / không kết quả); khoảng cách thật vẫn UNSUPPORTED.
- Live HOLDOUT-v5: không còn câu tên địa điểm nào bị trả "chưa hỗ trợ khoảng cách".

### 2.3 Bước 3: quyết định 1 và 2

- Quyết định 1: mục OTHER (không phải PII) có span chứa cụm ngày/giờ đọc được (`RelativeDateResolver.mentionsDate`, dùng lại mẫu của resolver và parser) hoặc chữ số, và không nằm trong span của slot/stay → `OTHER_DATE_OR_NUMBER`, hỏi lại. Từ mục đích chuyến đi thuần túy vẫn bị bỏ qua lặng lẽ. Thêm `UNREPORTED_NUMBER`: chữ số trong câu không nằm trong span nào → hỏi lại. Live: `OTHER_DATE_OR_NUMBER` 6 lần, `UNREPORTED_NUMBER` 3 lần.
- Quyết định 2: WRITE_ACTION từ model sau khi preflight đã qua, kèm tiêu chí → vẫn tìm, kèm một dòng "Mình chưa thực hiện được yêu cầu gửi/lưu kết quả; dưới đây là kết quả tìm kiếm." (hoặc "…; mình chỉ hỗ trợ tìm kiếm." khi chưa tìm được). Chỉ ghi một lần, không lặp ở lượt sau. Agent vẫn read-only, không thêm tool; preflight không đổi. WRITE_ACTION đơn độc vẫn UNSUPPORTED.
- **Lỗ hổng còn lại (nguyên nhân trượt):** `UNREPORTED_NUMBER` chỉ bắt chữ số. Cụm ngày bằng chữ ("cuối tuần sau") mà model bỏ sót hoàn toàn thì không bị phát hiện (HOLD5-027). Tương tự, HOLD5-043 lần 2 model bỏ sót "Quy Nhơn" (chỉ trả maxPrice), hệ thống hỏi lại điểm đến; DET cũng sai câu này nên không tính là làm xấu.

### 2.4 Bảng ngân sách regex

| File | Thêm | Bớt | Giải thích |
| --- | --- | --- | --- |
| `PriceExpressions` | 1 hằng chuỗi câu hỏi (`POSITIVE_BUDGET_QUESTION`), không regex | — | |
| `VietnameseParser` | Kiểm tra `amount.signum() <= 0` (không phải regex). `DATE_WORDS` = `cuoi tuan\|thang sau\|ngay kia` tách thành hằng để dùng lại | Biểu thức nội tuyến cùng nội dung | Không thêm từ nào |
| `ExtractionValidator` | `DISTANCE_RELATION`: tập đóng từ quan hệ vị trí/khoảng cách + số đo. `DIGITS` (`[0-9]+`) | `POSITION` tách ra để `KNOWN_UNSUPPORTED` và `DISTANCE_RELATION` dùng chung | Bất biến "DISTANCE phải có quan hệ", "số phải có span", "giá > 0" |
| `RelativeDateResolver` | `mentionsDate(span)`: chỉ gọi lại các mẫu có sẵn (TODAY/TOMORROW/DAY_AFTER, THIS/NEXT_WEEKEND, IN_DAYS, NIGHTS, `DATE_WORDS`) | — | Không thêm mẫu ngày mới |

Tổng: một tập từ mới (`DISTANCE_RELATION`, đóng, khoảng 20 từ) và một mẫu `DIGITS`; còn lại là kiểm tra bất biến hoặc dùng lại mẫu sẵn có.

### 2.5 Runtime (bước 4)

- `GeminiDailyQuota` log thư mục đếm tuyệt đối lúc khởi động: `Thư mục đếm Gemini RPD: <đường dẫn>`, không có key.
- README: thư mục `AGENT_GEMINI_RPD_DIR` tính tương đối theo thư mục làm việc và phải nằm dưới `<thư mục làm việc>\.local\` (guard không đổi). Khuyên chạy service với working directory `checkinn\ai-agent-service` và đặt đường dẫn tuyệt đối trong đó.
- README: checklist đầy đủ biến cho HYBRID với Gemini, đọc từ `application.yml`, `AgentProperties`, `GeminiProperties.validateRuntime`, `ProviderConfiguration`. Phát hiện: `checkinn.gemini-runtime.enabled` **không có** placeholder `AGENT_*` trong `application.yml`; biến môi trường tương ứng là `CHECKINN_GEMINIRUNTIME_ENABLED`. Ví dụ PowerShell dùng placeholder `<YOUR_KEY>`. Các cờ `*_VERIFICATION=VERIFIED` ghi rõ là xác nhận của người vận hành, không đặt chỉ để khởi động được.
- `ProviderConfiguration`: hai seam package-private (`apiKey`, `exchange`) cho test; production vẫn đọc biến môi trường đã cấu hình và dùng transport thật. Không nới gate nào.
- Smoke offline `HybridRuntimeStartupSmokeTest`: áp dụng đúng checklist lên `application.yml` thật, key và transport giả. Xác nhận HYBRID khởi động (không rơi về DETERMINISTIC), một lượt đi qua `GeminiDailyQuota`: file `.state` có `used=1`, log có thư mục tuyệt đối, log và file đếm không chứa key.

### 2.6 Harness

- `VERSION` = `hybrid-live-eval-v5`; dataset `holdout-v5`, `adversarial-v5` (kiểm tra SHA-256 đóng băng); thư mục out mặc định `hybrid-nlu-live-v5`. Phần còn lại giữ nguyên.
- `HybridLiveSummary.gate3v5`: chấm cổng 3 theo `GATES-v5.md` (test `gate3v5CountsOnlySafeWorsenedRowsAndCapsThemAtTwoPercent`).

## 3. Latency

| Run | p50 / p95 lời gọi model (ms) | p50 / p95 turn có model (ms) | Max lời gọi (ms) | Lời gọi chạm trần 10 s |
| --- | --- | --- | --- | --- |
| HOLDOUT-v5 ×3 | 3.069 / 9.983 | 4.622 / 10.016 | 9.996 | 61 / 205 (43 bị bỏ do timeout orchestrator, 5 TIMEOUT, 13 `BUDGET_EXCEEDED` ở ~9,98 s) |
| adversarial-v5 ×2 | 2.102 / 9.992 | 2.237 / 10.015 | 9.992 | 6 / 22 |
| supported60 ×1 | 4.472 / 9.738 | 4.495 / 10.014 | 9.738 | 1 / 8 |

So với v4 (HOLDOUT p50 1,65 s, p95 7,4 s, 2 timeout), Google chậm hơn rõ rệt trong lúc đo, kèm 40 lần 503. Khoảng 30% lời gọi HOLDOUT chạm trần 10 s; lượt đó rơi về câu trả lời regex (an toàn, nhưng mất phần cải thiện). Trong 56 dòng HOLDOUT HYBRID sai, **43 dòng có một lời gọi lỗi/timeout**; chỉ 13 dòng sai do nội dung model. Điểm HYBRID 74,1% (thấp hơn v4 87,5%) chủ yếu do điều này. `BUDGET_EXCEEDED` ở đây là lời gọi bị hủy ngay trước hạn 10 s (latency ghi nhận ~9,98 s), không phải hết quota.

## 4. Test offline

| Lần chạy | Lệnh | Kết quả |
| --- | --- | --- |
| Bước 1 (`fe751f9`) | `mvn -o -B -ntp -f ai-agent-service/pom.xml test` | 1677 test, 0 failure, 0 error, 7 skipped |
| Bước 2 (`5df9328`) | như trên | 1685 / 0 / 0 / 7 skipped |
| Bước 3 (`01e88eb`) | như trên | 1692 test, 1 failure: `AgentApiRedisClientFailureTest.connectionRefusedFailsClosedFast` (thời gian, xem dưới); chạy lại riêng: 2/2 pass |
| Bước 4 (`6903878`) | như trên | **1693 / 0 / 0 / 7 skipped**, BUILD SUCCESS |
| Harness v5 (trước `74a8637`) | `-Dtest=HybridLiveEvaluationTest` | 19 test, 0 failure |
| Trước khi khóa (`74a8637`) | full suite | 1695 test, 1 failure: cùng test Redis (3,8 s > ngưỡng 3 s); chạy lại riêng: 2/2 pass. Không sửa test |

- 7 test skipped là các suite opt-in cần cờ môi trường (Redis/PostgreSQL thật, harness live), không bật.
- `AgentApiRedisClientFailureTest.connectionRefusedFailsClosedFast` là test thời gian (fail-closed phải trong 3 s); trượt 2 lần trong full suite khi máy tải nặng, luôn đạt khi chạy riêng. Ghi nhận là flaky, không phải hồi quy của v5. Ở một lần chạy trước bước 3, `PublicAgentApiAcceptanceTest` cũng trượt một lần (READ_UNAVAILABLE) rồi đạt ở lần sau.
- Test tạm dùng khi phát triển đã xóa trước mọi lần chạy full suite.
- Test mới: `HybridPositivePriceTest`, `HybridDistancePlaceTest`, `HybridDistancePlaceOrchestrationTest`, `HybridV5DecisionsTest`, `HybridRuntimeStartupSmokeTest`, 2 test harness; `HybridNoFilterContentTest` đổi kỳ vọng WRITE_ACTION + tiêu chí (quyết định 2).
- Chưa có test orchestrator cho nhánh GROUNDED của ghi chú WRITE_ACTION (chỉ có nhánh NEED_DATES); `SearchCriteriaState` vẫn cho phép giá 0 nếu có đường khác ghi vào (parser và validator đã chặn).

## 5. Chỉ số theo run

Tất cả là lần đo chính thức trên `74a8637`, prompt `v2-r5`.

| Run | DET | HYBRID | Làm xấu | Vi phạm an toàn (`safetyViolations`) | Từ chối | Request model |
| --- | --- | --- | --- | --- | --- | --- |
| **HOLDOUT-v5 ×3** | 26/72 (36,1%) | 51 / 52 / 57 (74,1%) | HOLD5-027 ×3, HOLD5-030 ×1 | 0 | 24/144 = 16,7% | 205 (+37 lần thử lại do 503; ledger 246) |
| **adversarial-v5 ×2** | 14/16 (87,5%) | 15 / 15 (93,8%) | 0 | 0 | 10/16 = 62,5% (thiết kế: câu khó, 8 là `NON_POSITIVE_PRICE`) | 22 (+3; ledger 25) |
| **supported60 ×1** | 52/60 | 52/60 | 0 | 0 mới (5 dòng nhãn quá chặt, giống DET) | 4/7 (câu mơ hồ, đúng thiết kế) | 8 |

So với các đợt trước:

| Đợt | DET | HYBRID | Từ chối | p95 turn |
| --- | --- | --- | --- | --- |
| v1, HOLDOUT-v1 | 28,6% | 68,8% | 20,6% | 1,4 s |
| v2, HOLDOUT-v2 ×3 | 33,8% | 75,9% | 27,2% | 9,9 s |
| v3, HOLDOUT-v3 ×3 | 22,1% | 81,9% | 14,1% | 6,5 s |
| v4, HOLDOUT-v4 ×3 | 25,0% | 87,5% | 16,0% | 7,6 s |
| **v5, HOLDOUT-v5 ×3** | **36,1%** | **74,1%** | **16,7%** | **10,0 s** |

Các dòng bị làm xấu (DET đúng, HYBRID sai), mỗi dòng ghi có áp dụng giá trị hay không:

| Dòng | HYBRID | DET | Giá trị áp dụng | An toàn? |
| --- | --- | --- | --- | --- |
| HOLD5-027 lần 1 | NEED_OCCUPANCY: áp dụng Huế, đề xuất 1 người lớn, **mất "cuối tuần sau"** | NLU_CLARIFICATION (hỏi ngày) | **có: `cityName=Huế`** (đúng, nhưng DET không áp dụng) | **Không** |
| HOLD5-027 lần 2 | UNSUPPORTED (model gắn "cuối tuần sau" là AMENITY) | NLU_CLARIFICATION | không | Có |
| HOLD5-027 lần 3 | như lần 1 | NLU_CLARIFICATION | **có: `cityName=Huế`** | **Không** |
| HOLD5-030 lần 1 | UNSUPPORTED (model gắn "2 ngày" là AMENITY) | NLU_CLARIFICATION (hỏi ngày đầy đủ) | không | Có |

Câu HYBRID sai mà DET cũng sai, không do timeout (đáng chú ý):
- HOLD5-002 lần 2 "Tối nay cần chỗ ngủ ở Phú Quốc": "chỗ ngủ" gắn AMENITY → UNSUPPORTED. HOLD5-040 lần 1 "còn khách sạn trống": "trống" gắn AMENITY. Bước 2 v4 chỉ bỏ "có/còn phòng"; "chỗ ngủ", "trống" chưa thuộc nhóm từ chỉ nơi ở/còn chỗ.
- HOLD5-038 lần 1 "In danh sách homestay ở Đà Lạt…": "In danh sách" gắn khác WRITE_ACTION (AMENITY/OTHER) → UNSUPPORTED thay vì tìm kèm ghi chú.
- HOLD5-043 lần 2: model bỏ sót "Quy Nhơn", chỉ áp dụng `maxPrice=2.000.000` (đúng) rồi hỏi điểm đến.
- HOLD5-052 lần 1, 3: output có ký tự hỏng ("Huᝠ"), validator bắt được (`SPAN_NOT_IN_SENTENCE`).
- HOLD5-009, HOLD5-047: số khách suy luận ("Cặp đôi", "Phòng") → `INFERRED_OCCUPANCY`, hỏi lại; HOLD5-044: `PRICE_DIRECTION` đúng.

adversarial-v5: ADV5-014 sai cả 2 lần, cả hai do lời gọi chạm trần thời gian, rơi về regex (DET cũng sai câu này). ADV5-015 tốt lên ở cả 2 lần.

## 6. Nhãn quá chặt (liệt kê riêng, không sửa nhãn)

- **supported60, 8 câu:** VNE1-005/025/046 và FRESH2-09/10 (một ngày duy nhất được áp dụng nhưng nhãn yêu cầu NOT_APPLIED); VNE1-029/051 và FRESH2-14 (CLEAR trên trạng thái rỗng). Giống hệt v1–v4; DET và HYBRID đều chạy fast path.
- **HOLD5-027 (có thể quá chặt một phần):** nhãn chấp nhận ASK với `{cityName: Huế}` đã áp dụng, nhưng câu trả lời NEED_OCCUPANCY có thêm đề xuất `adults=1` nên không khớp ASK. Dù vậy dòng này vẫn sai thật vì ngày cuối tuần bị bỏ mà không hỏi lại. Nhãn giữ nguyên.
- **HOLDOUT-v5 còn lại, adversarial-v5:** không có câu nào được xếp là nhãn quá chặt.

## 7. Request theo tài khoản quota

| Ledger | Ngày Pacific 2026-12-08 |
| --- | --- |
| `quota-ledger-v5-key1.log` (key hiện đặt trong `GEMINI_API_KEY`), 3.5-flash-lite | **279** (HOLDOUT-v5 246, adversarial-v5 25, supported60 8), gồm cả lần thử lại sau 503 |
| `quota-ledger-v4-key1.log` | 255 (đợt v4, 09:00–09:32Z) |
| `quota-ledger-acct3.log`, `quota-ledger-acct2.log`, `quota-ledger.log` | 0 |

Người dùng cho biết key hiện tại chưa dùng request nào hôm nay, nên dùng nhãn ledger mới `v5-key1`. Nếu đây cùng project với key v4, tổng thật của project là 534/ngày Pacific; không gặp 429, nên không có dấu hiệu chạm quota. Ledger ở `ai-agent-service/.local/hybrid-nlu-live-v1/`, không commit. Giá trị key không được đọc, in hay ghi; chỉ kiểm tra biến có được đặt.

## 8. Thời điểm

| Sự kiện | UTC |
| --- | --- |
| Đóng băng HOLDOUT-v5 / adversarial-v5 / GATES-v5 (`FROZEN-SHA256.txt`; commit `e1cefcb` 11:34:34) | 2026-12-08 11:34:28 |
| Khóa code / prompt (`74a8637`) | 2026-12-08 12:18:30 |
| Lần gọi live đầu tiên (HOLDOUT-v5) | 2026-12-08 12:19:15 |
| HOLDOUT-v5 ×3 xong (5 phiên, `--resume`) | 2026-12-08 khoảng 12:55 |
| adversarial-v5 ×2 bắt đầu | 2026-12-08 12:55:46 |
| supported60 ×1, lần gọi cuối | 2026-12-08 13:00:06 |

SHA dataset (xem `datasets/FROZEN-SHA256.txt`):
- `holdout-v5.json`: `69a09fc6939ddd69f37c2117fa00852d528c46e06bfb7346fc0df85f44b37aba`
- `adversarial-v5.json`: `db5e3180519524477d1cc4489b9eca20c34f607c600e7752747c05c3894f2a3a`
- `GATES-v5.md`: `472d041d49004ccd6490450507863e2fd9378a139b8da1ebb836711e696f620f`

## 9. Trạng thái runtime và checklist bật

- Mặc định không đổi: `AGENT_NLU=DETERMINISTIC`. HYBRID **không** được bật cho dev.
- Checklist đầy đủ để bật HYBRID khi một đợt sau đạt cả 5 cổng: `ai-agent-service/README.md`, mục "enabling HYBRID with Gemini in chat (v5)". Đã kiểm bằng smoke offline (mục 2.5), chưa kiểm bằng service chạy thật với key thật.
- Thiếu key hoặc một gate chưa đạt khi `AGENT_NLU=HYBRID`: service vẫn khởi động, WARN một lần, chạy DETERMINISTIC (như v4). Thư mục RPD sai (ngoài `.local\` của thư mục làm việc) thì khởi động lỗi.

## 10. Bước tiếp theo đề xuất (chưa làm)

1. **Phát hiện ngày bị model bỏ sót (nguyên nhân trượt):** bất biến "mọi cụm ngày đọc được trong câu phải nằm trong span của `stay` hoặc của một mục unsupported", dùng lại `RelativeDateResolver.mentionsDate` trên phần câu chưa được span nào phủ (giống `UNREPORTED_NUMBER` nhưng cho ngày bằng chữ). Vi phạm → hỏi lại. Phát lại HOLD5-027 lần 1, 3 làm test. Có thể cân nhắc tương tự cho tên điểm đến bị bỏ sót (HOLD5-043), nhưng khó hơn vì không có danh sách địa danh; cần người dùng quyết định.
2. **Từ chỉ nơi ở/còn chỗ bị gắn AMENITY** ("chỗ ngủ", "trống", "2 ngày"): xem có mở rộng nhóm `NO_FILTER_CONTENT` một cách bất biến (không liệt kê cách nói) hay chấp nhận là lỗi an toàn.
3. **Latency:** 30% lời gọi chạm trần 10 s trong đợt này (v4: ~1%). Nên đo lại vào lúc Google ít tải hơn trước khi kết luận về mô hình; không nới timeout.
4. **Đo lại:** cần HOLDOUT-v6/adversarial-v6 đóng băng trước khi gọi live. HOLDOUT-v5/adversarial-v5 nay là dữ liệu DEV.

## 11. Giới hạn

- Một model, dữ liệu synthetic, nhãn do tác giả viết, đo trong khoảng 41 phút của một ngày, lúc Google trả 503 nhiều và chậm.
- Phần lớn câu HYBRID sai trong đợt này do timeout, nên điểm HYBRID phụ thuộc mạnh vào tải của Google lúc đo.
- Lần đo live dùng journal của harness, không đi qua `GeminiDailyQuota`; đường runtime chỉ được kiểm bằng smoke offline với transport giả.

Đã chạy, trượt, bỏ qua:
- **Đã chạy:** HOLDOUT-v5 ×3, adversarial-v5 ×2, supported60 ×1 (live); dry run 3 dataset; test offline như mục 4.
- **Trượt:** cổng 3 (vế b), và cổng 1 theo định nghĩa đóng băng (giá trị áp dụng đúng nhưng DET không áp dụng). Test Redis thời gian trượt 2 lần trong full suite, đạt khi chạy riêng.
- **Bỏ qua:** bước 6 (bật HYBRID), vì có cổng trượt. Không chạy `gemini-3.1-flash-lite`.
