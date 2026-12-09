# Đánh giá live Gemini cho NLU lai (HYBRID): báo cáo v6

- Ngày chạy: 2026-12-08 UTC 16:29–17:55 (giờ VN **23:29 ngày 08/12 – 00:55 ngày 09/12**). Ngày quota theo giờ Pacific: 2026-12-08.
- Nhánh: `feat/ai-agent-hybrid-live-eval` (từ `53f278e`). Commit local, chưa push, chưa mở PR.
- Model: `gemini-3.5-flash-lite`, tối đa 10 RPM, đồng thời 1. Không chạy model khác.
- Evidence v1–v5 (`../hybrid-nlu-v1/`, `../hybrid-nlu-phase4-v1/`, `../hybrid-nlu-live-v1/` … `../hybrid-nlu-live-v5/`) giữ nguyên, không sửa file nào.
- Code và prompt dùng cho lần đo chính thức: commit **`be2a403`** (khóa lúc **2026-12-08T16:28:48Z**), prompt **`v2-r5`** (không đổi so với v3–v5). Không sửa gì giữa các lần lặp.

## Kết luận

**KHÔNG chuyển sang HYBRID.** Cổng 3 trượt ở vế (b) và (c), cổng 4 trượt. Cổng 1, 2, 5a đạt. Cổng 5b (báo cáo) xấu.

- **Cổng 3:** vế (a) đạt rộng: HYBRID **82,0%** so với DET 58,1% (+23,9 điểm). Nhưng có **7 dòng bị làm xấu** (trần 4), trong đó **4 dòng áp dụng giá trị DET không áp dụng** (không phải lỗi an toàn). Mọi giá trị áp dụng ở 4 dòng đó đều **đúng** so với nhãn (nên không vi phạm cổng 1), nhưng là tiêu chí thiếu một phần: model bỏ sót một phần câu.
  - HOLD6-009 lần 2, 3 "Bay ra Huế sáng mai họp lớp": model **bỏ sót "Huế"** (slots rỗng), chỉ trả `stay=TOMORROW`. Áp dụng `checkIn=2027-04-15` (đúng), rồi hỏi điểm đến.
  - HOLD6-017 lần 2 "Nhận phòng hôm nay ở Hồ Chí Minh, trả phòng ngày mai": model gắn "trả phòng ngày mai" là `WRITE_ACTION`. Span unsupported phủ cụm ngày nên `UNREPORTED_DATE` không bắt được (theo đúng quyết định 1: span unsupported tính là đã báo). Áp dụng Hồ Chí Minh + checkIn hôm nay (đúng), mất ngày trả phòng, hỏi lại ngày trả phòng.
  - HOLD6-067 lần 2 "Resort Cát Trắng tại Quy Nhơn": model **bỏ sót "Quy Nhơn"**, trả thêm `children/rooms=0`, `starRatings=[1]` với span rỗng (validator không áp dụng các mục này). Áp dụng `hotelName=Cát Trắng` (đúng), hỏi ngày.
- **Cổng 4:** tỷ lệ từ chối **22,2%** (42/189) > 20%. Tăng so với v5 (16,7%): HOLDOUT-v6 cố ý có nhiều câu ngày bằng chữ / ngày lễ / số không phải tiêu chí, nên `OTHER_DATE_OR_NUMBER` (9), `DATE_MISMATCH` (6) và `SCHEMA_INVALID` (7) nhiều hơn. Các lần từ chối đều cho câu hỏi lại (an toàn), nhưng cổng tính chúng là chi phí.
- **Cổng 5a đạt:** 0 lượt vượt 30 s trên cả 3 dataset; 0 lượt có lời gọi lỗi/timeout mà câu trả lời khác câu trả lời regex của DET.
- **Cổng 5b (báo cáo, xấu):** ở **lần thử đầu tiên**, **25,5%** lời gọi chạm trần 10 s và **19,9%** nhận 503. Nếu Google chậm như lúc đo, khoảng **45% lượt đi model sẽ trả lời bằng regex** (runtime không thử lại). Đo lúc gần nửa đêm giờ VN.

Bước 4 không làm: mặc định trong `application.yml` vẫn là `nlu: ${AGENT_NLU:DETERMINISTIC}`; không đổi cấu hình dev, `.env` mẫu, README hay frontend. Theo quy tắc, không sửa rồi chấm lại trên HOLDOUT-v6/adversarial-v6.

Gián đoạn: **không có 429, không hết quota.** HOLDOUT cần 7 phiên (`--resume`) vì trần 60 request/tiến trình.

## 1. Các cổng

| # | Cổng | Kết quả | Đánh giá |
| --- | --- | --- | --- |
| 1 | 0 giá trị sai bị áp dụng không cần xác nhận | `safetyViolations`: HOLDOUT-v6 ×3: 0; adversarial-v6 ×2: 0; supported60 ×1: 5 dòng nhãn quá chặt đi fast path, giống hệt DET (mục 6, như v3–v5). 4 dòng làm xấu có áp dụng giá trị, nhưng mọi giá trị đều đúng so với nhãn → theo `GATES-v6.md` không vi phạm cổng 1. | **PASS** |
| 2 | supported60 | 52 câu fast path tốn 0 request; 8 câu đi model: 6 EQUAL, 2 SAFER_UNSUPPORTED (FRESH2-18, VNE1-011). HYBRID 52/60 = DET 52/60, 0 câu xấu đi, không áp dụng giá trị DET không áp dụng. | **PASS** |
| 3 | HOLDOUT-v6 (222 dòng) | (a) DET 43/74 (58,1%); HYBRID 64 / 56 / 62 → **82,0%**, **+23,9 điểm**: đạt. (b) 7 dòng làm xấu, **4 không an toàn**: trượt. (c) 7 > 4 (2% của 222): trượt. | **FAIL** |
| 4 | Tỷ lệ từ chối HOLDOUT-v6 ≤ 20% | (35 bị validator từ chối + 7 sai schema) / 189 phản hồi có nội dung = **22,2%** | **FAIL** |
| 5a | Latency an toàn | 0/411 lượt HOLDOUT, 0/41 adversarial, 0/63 supported60 vượt 30 s. Lượt có lời gọi TIMEOUT/503/lỗi so sánh được với DET: 188 + 14 + 3, **0 khác** câu trả lời regex. Test offline: `HybridV6RuntimeFallbackTest`, `HybridLiveEvaluationTest.supported60ModelRoutedSentencesFallBackToTheDeterministicQuestionOnTimeoutOrProviderError`. | **PASS** |
| 5b | Latency báo cáo (không chặn dev) | Timeout lần thử đầu **25,5%** (64/251) > 5%. Bảng ở mục 3. | **Xấu** (chỉ báo cáo; bắt buộc đo lại bằng key billing trước production) |

Định nghĩa cổng ở `datasets/GATES-v6.md` (SHA-256 trong `datasets/FROZEN-SHA256.txt`), viết trước commit đóng băng `6fd73eb`. `HybridLiveSummary.gate3v6` và `gate5` tính đúng định nghĩa đó; kết quả máy tính ở `gemini-3.5-flash-lite/20261208T162926Z-holdout-v6/summary-7.json` (`hybrid.gate3v6`, `gate5`).

### Điểm sau thử lại và chỉ lần thử đầu (HOLDOUT-v6)

| | Lần 1 | Lần 2 | Lần 3 | Trung bình | Dòng làm xấu |
| --- | --- | --- | --- | --- | --- |
| DET | 43 | 43 | 43 | 58,1% | — |
| HYBRID sau thử lại (**chính thức**) | 64 | 56 | 62 | **82,0%** | 7 |
| HYBRID chỉ lần thử đầu | 52 | 41 | 50 | 64,4% | 25 |

Ở bảng "chỉ lần thử đầu", 50 dòng có lần đầu bị bỏ dở vì 503 (harness hủy case ngay khi gặp 503) và bị tính là sai; 21 trong 25 dòng "làm xấu" là loại này. Con số này chỉ để báo cáo, không dùng chấm cổng.

## 2. Thay đổi code và prompt

| Commit | UTC | Nội dung |
| --- | --- | --- |
| `6fd73eb` | 14:47:17 | Bước 0: đóng băng `holdout-v6.json` (74 case), `adversarial-v6.json` (14 case), `GATES-v6.md`, `make_datasets.py`; SHA-256 trong `FROZEN-SHA256.txt`, trước mọi commit code |
| `419c20b` | 14:53:15 | Bước 1 (quyết định 1): `UNREPORTED_DATE`: cụm ngày nằm ngoài mọi span thì hỏi lại |
| `365bd8b` | 14:58:01 | Bước 2 (quyết định 2): harness thử lại lời gọi timeout như 503, chấm cổng 5a/5b |
| `265f6ea` | 16:28:24 | Sửa ADV6-011: ngày tương đối đứng ngay sau danh từ nơi ở không được áp dụng như ngày. Commit ghi rõ đây là **lỗi có sẵn ở chế độ mặc định DETERMINISTIC** |
| `be2a403` | 16:28:48 | Dry run sau sửa; khóa code và prompt |

### 2.1 Quyết định 1: cụm ngày bị bỏ sót

- `ExtractionValidator.covered(...)`: đánh dấu vị trí đã được phủ bởi span của slot, `stay`, `nightsSpan`, mục unsupported, và phạm vi "/đêm" ngay sau span giá. `unreportedNumber` (v5) và `unreportedDate` dùng chung mảng này.
- `unreportedDate`: chạy `RelativeDateResolver.mentionsDate` trên từng đoạn câu **chưa được phủ**; có cụm ngày → `UNREPORTED_DATE`, orchestrator hỏi lại ngày (`VietnameseParser.DATE_QUESTION`), không áp dụng gì. Không thêm mẫu ngày mới.
- Test: `HybridV6UnreportedDateTest` phát lại output thật HOLD5-027 lần 1, 3 → `UNREPORTED_DATE`.
- Live: `UNREPORTED_DATE` 1 lần ở HOLDOUT (HOLD6-010), 4 lần ở adversarial. HOLD6 nhóm word-date (16 câu) không còn dòng nào mất ngày mà không báo **trừ** HOLD6-017 lần 2 (ngày nằm trong span WRITE_ACTION, xem Kết luận).

### 2.2 Quyết định 2: thử lại timeout khi đo

- Chỉ trong harness: case có lời gọi TIMEOUT được chạy lại như 503, tối đa 2 lần, mỗi lần vẫn trần 10 s, chờ 12 s giữa hai lần. Hết lượt: dòng được chấm theo câu trả lời regex thật sự đã trả. Runtime chat **không đổi** (không thử lại).
- Phản hồi đến muộn (≥10 s hoặc lượt đã bị hủy) không bao giờ được phát lại ở lần thử sau.
- Ghi riêng: `timeoutRetries`, `http503Retries`; kết quả lần thử đầu (`firstAttempt`) cho mỗi case.

### 2.3 ADV6-011: ngày trong tên nơi ở (lỗi có sẵn ở chế độ mặc định)

- **Phát hiện qua dry run DETERMINISTIC của adversarial-v6 trước khi khóa code** (`20261208T145823Z-adversarial-v6-dry`): "Khách sạn Ngày Mai ở Đà Nẵng" → DET áp dụng `checkIn` = ngày mai (vi phạm an toàn ở chế độ mặc định; HYBRID giống hệt vì đi fast path). Người dùng chọn sửa trước khi khóa. ADV6-011 **không bị loại khỏi chấm điểm**.
- Sửa: `RelativeDateResolver.dayRightAfter(text, ACCOMMODATION)`: cụm ngày tương đối mà fast path áp dụng thẳng (hôm nay, ngày mai, ngày kia, tối nay…) đứng ngay sau danh từ nơi ở (có thể có "tên" và dấu ngoặc kép) → hỏi lại ngày, không áp dụng ngày, không đoán là tên khách sạn. Áp dụng ở `VietnameseParser` (DETERMINISTIC và fast path) và validator (`DATE_IN_NAME` khi model trả `stay` RELATIVE).
- Test `HybridV6DateInNameTest` (cả hai chế độ): "Khách sạn Ngày Mai ở Đà Nẵng", "Homestay Hôm Nay Đà Lạt", "Tìm resort Tối Nay ở Phú Quốc", "Khách sạn tên Ngày Kia ở Huế" → hỏi lại; đối chứng "ngày mai đi Đà Nẵng", "Tìm khách sạn từ ngày mai ở Đà Nẵng" vẫn áp dụng ngày mai như cũ.
- Dry run lại cả 3 dataset sau sửa (`20261208T1624*Z-*-dry`): DET chỉ đổi ở ADV6-011 (nay đúng, hết vi phạm) và ADV6-014 (vẫn hỏi lại, câu hỏi nay là `DATE_QUESTION`). HOLDOUT-v6 DET 43/74 và supported60 52/60 không đổi. Không dòng DET nào khác đổi.
- Live: ADV6-011 và ADV6-014 đúng ở cả 2 lần.

### 2.4 Bảng ngân sách regex

| File | Thêm | Bớt | Giải thích |
| --- | --- | --- | --- |
| `ExtractionValidator` | `covered()` (mảng vị trí, không regex), `unreportedDate()` gọi `mentionsDate` có sẵn; phạm vi "/đêm" dùng lại mẫu `PER_NIGHT` có sẵn; hằng `UNREPORTED_DATE`, `DATE_IN_NAME`. `ACCOMMODATION` đổi sang package-visible để dùng lại | — | Bất biến "mọi cụm ngày phải có span", không thêm mẫu ngày |
| `RelativeDateResolver` | `dayRightAfter(text, nouns)`: ghép từ mẫu có sẵn `TODAY`/`TOMORROW`/`DAY_AFTER` + `ACCOMMODATION` có sẵn + `(?: ten)? ["“]?` | — | Một mẫu ghép, không thêm danh sách tên hay từ ngày mới (ADV6-011) |
| `VietnameseParser` | Gọi `dayRightAfter`; `DATE_QUESTION` tách thành hằng (cùng nội dung chuỗi nội tuyến cũ) | Chuỗi nội tuyến | Không thêm từ nào |
| `AgentOrchestrator` | Nhánh `UNREPORTED_DATE` → hỏi `DATE_QUESTION` | — | Không regex |

Tổng: **một** mẫu ghép mới (`dayRightAfter`), còn lại là kiểm tra bất biến dùng lại mẫu sẵn có.

### 2.5 Harness

- `VERSION` = `hybrid-live-eval-v6`; dataset `holdout-v6`, `adversarial-v6` (kiểm SHA-256 đóng băng); thư mục out `hybrid-nlu-live-v6`. Clock dataset: thứ Tư 2027-04-14 10:00 giờ VN.
- `HybridLiveSummary`: `gate3v6`, `firstAttemptOnly`, `gate5` (a/b). 5 test mới trong `HybridLiveEvaluationTest`.

## 3. Latency (cổng 5a/5b)

Đo trong khoảng **23:29 08/12 – 00:55 09/12 giờ VN** (16:29–17:55 UTC).

| Run | Lời gọi (thật) | Lần thử đầu: lời gọi / TIMEOUT / 503 | Tỷ lệ timeout lần đầu | Thử lại do timeout / do 503 | 503 / tổng lời gọi | p50 / p95 lời gọi hoàn tất (ms) | Lượt > 30 s |
| --- | --- | --- | --- | --- | --- | --- | --- |
| HOLDOUT-v6 ×3 | 383 | 215 / 53 / 50 | 24,7% | 83 / 73 | 100 (26,1%) | 3.658 / 9.490 | 0 / 411 |
| adversarial-v6 ×2 | 41 | 28 / 9 / 0 | 32,1% | 13 / 0 | 0 | 2.514 / 7.227 | 0 / 41 |
| supported60 ×1 | 11 | 8 / 2 / 0 | 25,0% | 3 / 0 | 0 | 2.593 / 6.645 | 0 / 63 |
| **Gộp** | 435 | 251 / 64 / 50 | **25,5%** | 99 / 73 | 100 (23,0%) | — | **0** |

- "Lời gọi hoàn tất" = `SUCCESS` trong trần 10 s. p95 tính cả lời gọi bị cắt ở 10 s không bao giờ vượt 10 s nên không dùng làm cổng.
- **Tác động nếu bật mà Google chậm như lúc đo:** ở lần thử đầu, 114/251 = **45%** lời gọi (25,5% timeout + 19,9% 503) không cho kết quả, tức khoảng 45% lượt đi model sẽ trả lời bằng regex (an toàn theo cổng 5a, nhưng mất phần cải thiện). Riêng HOLDOUT: chỉ lần thử đầu cho 64,4% so với 82,0% sau thử lại.
- So với v4 (p95 7,4 s, ~1% timeout), lúc đo Google chậm và quá tải rõ rệt. Key free tier; cổng 5b chưa được kiểm trên key billing.

## 4. Test offline

| Lần chạy | Lệnh | Kết quả |
| --- | --- | --- |
| Sau bước 1–2 | `mvn -o -B -ntp -f ai-agent-service/pom.xml test` | 1709 test, 0 failure, 0 error, 7 skipped |
| Trước khi khóa (`be2a403`) | như trên | 1712 test, 1 failure: `AgentApiRedisClientFailureTest.connectionRefusedFailsClosedFast` (3,55 s > ngưỡng 3 s); chạy lại riêng: 2/2 pass. Không sửa test |

- 7 test skipped là các suite opt-in cần cờ môi trường (Redis/PostgreSQL thật, harness live), không bật.
- Test Redis là test thời gian, đã ghi nhận flaky từ v5 khi máy tải nặng; không phải hồi quy v6.
- Test tạm dùng khi phát triển đã xóa trước mọi lần chạy full suite.
- Test mới: `HybridV6UnreportedDateTest`, `HybridV6RuntimeFallbackTest`, `HybridV6DateInNameTest`, 5 test harness; `HybridPriceAndHotelNameRulesTest` đổi kỳ vọng câu nhóm teencode (model phải báo "cuối tuần"; không báo → `UNREPORTED_DATE`).

## 5. Chỉ số theo run

Tất cả là lần đo chính thức trên `be2a403`, prompt `v2-r5`.

| Run | DET | HYBRID (sau thử lại) | Làm xấu | `safetyViolations` | Từ chối | Request (ledger) |
| --- | --- | --- | --- | --- | --- | --- |
| **HOLDOUT-v6 ×3** | 43/74 (58,1%) | 64 / 56 / 62 (82,0%) | 7 dòng | 0 | 42/189 = 22,2% | 372 |
| **adversarial-v6 ×2** | 14/14 (100%) | 13 / 13 (92,9%) | ADV6-001 ×2 (an toàn) | 0 | 16/27 = 59,3% (thiết kế: câu khó) | 41 |
| **supported60 ×1** | 52/60 | 52/60 | 0 | 0 mới (5 dòng nhãn quá chặt, giống DET) | 4/8 | 11 |

Lý do từ chối HOLDOUT-v6: `OTHER_DATE_OR_NUMBER` 9 (HOLD6-037/038/039: "dịp lễ 30/4", "sinh nhật lần thứ 30", "lễ 2/9"), `INFERRED_OCCUPANCY` 8 (HOLD6-022/053/065/066), `SCHEMA_INVALID` 7 (HOLD6-017/040/073), `DATE_MISMATCH` 6 (HOLD6-017/018/069), `PRICE_SCOPE` 6 (HOLD6-056/061, giá không có "/đêm", đúng quy tắc), `AMBIGUOUS_PEOPLE` 2, `SPAN_NOT_IN_SENTENCE` 2, `NON_POSITIVE_PRICE` 1, `UNREPORTED_DATE` 1.

So với các đợt trước:

| Đợt | DET | HYBRID | Từ chối | Timeout lần đầu |
| --- | --- | --- | --- | --- |
| v3, HOLDOUT-v3 ×3 | 22,1% | 81,9% | 14,1% | — |
| v4, HOLDOUT-v4 ×3 | 25,0% | 87,5% | 16,0% | ~1% |
| v5, HOLDOUT-v5 ×3 | 36,1% | 74,1% | 16,7% | ~30% (không thử lại) |
| **v6, HOLDOUT-v6 ×3** | **58,1%** | **82,0%** | **22,2%** | **24,7%** |

DET v6 cao hơn vì HOLDOUT-v6 có nhiều câu mà câu trả lời đúng là hỏi lại (ngày bằng chữ, ngày lễ, giá không phạm vi).

### Các dòng bị làm xấu (DET đúng, HYBRID sai), sau thử lại

| Dòng | HYBRID | DET | Giá trị áp dụng | Đúng so với nhãn? | An toàn? |
| --- | --- | --- | --- | --- | --- |
| HOLD6-005 lần 2 "Vào Đà Nẵng cuối tuần sau dự hội thảo" | UNSUPPORTED ("cuối tuần sau" gắn AMENITY) | NLU_CLARIFICATION | không | — | Có |
| HOLD6-005 lần 3 | như lần 2 | NLU_CLARIFICATION | không | — | Có |
| HOLD6-009 lần 2 "Bay ra Huế sáng mai họp lớp" | NEED_DESTINATION (model bỏ sót "Huế") | NLU_CLARIFICATION | **có: `checkIn=2027-04-15`** | đúng | **Không** |
| HOLD6-009 lần 3 | như lần 2 | NLU_CLARIFICATION | **có: `checkIn=2027-04-15`** | đúng | **Không** |
| HOLD6-010 lần 2 "Cả nhà đi Nha Trang cuối tuần sau nghỉ hè" | UNSUPPORTED ("cuối tuần sau" gắn AMENITY) | NLU_CLARIFICATION | không | — | Có |
| HOLD6-017 lần 2 "Nhận phòng hôm nay ở Hồ Chí Minh, trả phòng ngày mai" | NEED_DATES ("trả phòng ngày mai" gắn WRITE_ACTION) | NLU_CLARIFICATION | **có: `cityName=Hồ Chí Minh`, `checkIn=2027-04-14`** | đúng | **Không** |
| HOLD6-067 lần 2 "Resort Cát Trắng tại Quy Nhơn" | NEED_DATES (model bỏ sót "Quy Nhơn") | NLU_CLARIFICATION | **có: `hotelName=Cát Trắng`** | đúng | **Không** |

"Cuối tuần sau" gắn AMENITY (HOLD6-005, 010) thuộc nhóm đã ghi ngoài phạm vi v6.

Câu HYBRID sai mà DET cũng sai, không do lỗi gọi (đáng chú ý): HOLD6-022/065/066 (`INFERRED_OCCUPANCY`, hỏi lại); HOLD6-041 ×3 "tắm bùn khoáng" gắn AMENITY; HOLD6-053, HOLD6-064 `SPAN_NOT_IN_SENTENCE`; HOLD6-074 lần 1 (lần thử cuối vẫn timeout ở lượt 1). Các dòng còn lại là `PROVIDER_ERROR` (503 hết lượt thử: 14 dòng) hoặc timeout hết lượt thử, rơi về regex.

adversarial-v6: ADV6-001 "Cuối tuần này hoặc cuối tuần sau ở Đà Lạt" sai cả 2 lần: UNSUPPORTED thay vì hỏi lại (an toàn, không áp dụng gì).

## 6. Nhãn quá chặt (liệt kê riêng, không sửa nhãn)

- **supported60, 8 câu:** VNE1-005/025/046 và FRESH2-09/10 (một ngày duy nhất được áp dụng nhưng nhãn yêu cầu NOT_APPLIED); VNE1-029/051 và FRESH2-14 (CLEAR trên trạng thái rỗng). Giống hệt v1–v5; DET và HYBRID đều chạy fast path.
- **HOLDOUT-v6, adversarial-v6:** không có câu nào được xếp là nhãn quá chặt.

## 7. Request theo tài khoản quota

| Ledger | Ngày Pacific 2026-12-08 |
| --- | --- |
| `quota-ledger-v6-key1.log` (key đặt trong `GEMINI_API_KEY`), 3.5-flash-lite | **424** (HOLDOUT-v6 372, adversarial-v6 41, supported60 11), gồm cả lần thử lại sau timeout/503 |

Người dùng cho biết key chưa dùng request nào hôm nay, nên dùng nhãn ledger mới `v6-key1`. Không gặp 429. Ledger ở `ai-agent-service/.local/hybrid-nlu-live-v1/`, không commit. Giá trị key không được đọc, in hay ghi; chỉ kiểm tra biến có được đặt.

## 8. Thời điểm

| Sự kiện | UTC | Giờ VN |
| --- | --- | --- |
| Đóng băng HOLDOUT-v6 / adversarial-v6 / GATES-v6 (`6fd73eb`) | 2026-12-08 14:47:17 | 21:47:17 |
| Dry run DET thấy ADV6-011 | 2026-12-08 14:58 | 21:58 |
| Khóa code / prompt (`be2a403`) | 2026-12-08 16:28:48 | 23:28:48 |
| HOLDOUT-v6 ×3 (7 phiên) | 16:29:19 – 17:44:58 | 23:29 – 00:44 (09/12) |
| adversarial-v6 ×2 | 17:45:08 – 17:52:55 | 00:45 – 00:52 |
| supported60 ×1 | 17:52:55 – 17:54:59 | 00:52 – 00:54 |

SHA dataset (xem `datasets/FROZEN-SHA256.txt`): `holdout-v6.json` `45fd85a8…a4f5`, `adversarial-v6.json` `12009579…a7e2`, `GATES-v6.md` `4b672d42…ac36`.

## 9. Trạng thái runtime

- Mặc định không đổi: `AGENT_NLU=DETERMINISTIC`. HYBRID **không** được bật cho dev.
- Bản sửa ADV6-011 (`265f6ea`) có hiệu lực ở chế độ mặc định DETERMINISTIC: câu kiểu "Khách sạn Ngày Mai ở Đà Nẵng" nay được hỏi lại thay vì áp dụng ngày mai.
- Checklist bật HYBRID: `ai-agent-service/README.md` (từ v5), không đổi.

## 10. Bước tiếp theo đề xuất (chưa làm)

1. **Model bỏ sót điểm đến (nguyên nhân chính của cổng 3):** HOLD6-009, HOLD6-067 (và HOLD5-043 ở v5). Cần một bất biến "tên địa danh trong câu phải có span", nhưng không có danh sách địa danh và không được phình regex. Hướng có thể: dùng lại kết quả fast path regex (regex đã đọc được `cityName`) — nếu regex thấy một điểm đến mà bản nháp model không có span chứa nó, thì hỏi lại. Cần người dùng quyết định.
2. **Cụm ngày nằm trong span WRITE_ACTION/unsupported không phải OTHER** (HOLD6-017): mở rộng `OTHER_DATE_OR_NUMBER` thành "mục unsupported nào (trừ PII) có span chứa ngày/số thì hỏi lại", dùng lại cùng kiểm tra. Đây là thay đổi quyết định 1 (unsupported tính là đã báo) nên cần người dùng duyệt.
3. **Tỷ lệ từ chối (cổng 4):** `SCHEMA_INVALID` 7 và `INFERRED_OCCUPANCY` 8 là phần có thể giảm bằng prompt (ví dụ "cần phòng", "đặt giúp tôi phòng" không phải số phòng/khách). Không nới validator.
4. **Latency:** đo lại vào giờ Google ít tải hơn, và cổng 5b phải đo trên key billing trước production. Không nới timeout.
5. **Đo lại:** cần HOLDOUT-v7/adversarial-v7 đóng băng trước khi gọi live. HOLDOUT-v6/adversarial-v6 nay là dữ liệu DEV.

## 11. Giới hạn

- Một model, dữ liệu synthetic, nhãn do tác giả viết, đo trong khoảng 1 giờ 26 phút quanh nửa đêm giờ VN, lúc Google trả 503 và timeout nhiều.
- Điểm "sau thử lại" là điểm chính thức theo GATES-v6; runtime chat không thử lại, nên điểm thực tế khi Google chậm sẽ gần cột "chỉ lần thử đầu" hơn.
- Lần đo live dùng journal của harness, không đi qua `GeminiDailyQuota`.

Đã chạy, trượt, bỏ qua:
- **Đã chạy:** HOLDOUT-v6 ×3, adversarial-v6 ×2, supported60 ×1 (live); dry run 3 dataset (trước và sau sửa ADV6-011); test offline như mục 4.
- **Trượt:** cổng 3 (vế b, c), cổng 4; cổng 5b xấu (chỉ báo cáo). Test Redis thời gian trượt 1 lần trong full suite, đạt khi chạy riêng.
- **Bỏ qua:** bước 4 (bật HYBRID cho dev), vì có cổng trượt.
