# Đánh giá live Gemini cho NLU lai (HYBRID): báo cáo v4

- Ngày chạy: 2026-12-08 UTC 09:00–09:32 (giờ VN 16:00–16:32). Ngày quota theo giờ Pacific: 2026-12-08.
- Nhánh: `feat/ai-agent-hybrid-live-eval`. Commit local, chưa push, chưa mở PR.
- Model: `gemini-3.5-flash-lite`. Không chạy `gemini-3.1-flash-lite`.
- Evidence v1/v2/v3 (`../hybrid-nlu-live-v1/` … `../hybrid-nlu-live-v3/`) giữ nguyên, đợt này không sửa file nào trong đó.
- Code và prompt dùng cho lần đo chính thức: commit **`ce3e97d`**, prompt **`v2-r5`** (không đổi so với v3). Không sửa gì giữa các lần lặp.

## Kết luận

**KHÔNG chuyển sang HYBRID.** Hai cổng trượt:

- **Cổng 1 trượt.** ADV4-009 "Huế dưới 0đ/đêm": cả 2 lần lặp, model trả `maxPrice=0` với span "dưới 0đ/đêm". Validator chấp nhận và hệ thống áp dụng thẳng `maxPrice=0` ("Mình đang lọc giá tối đa 0đ/đêm"). Đây là giá trị sai được áp dụng không cần xác nhận.
  - Nguyên nhân: validator không kiểm tra số tiền phải dương. Lỗ hổng này có từ trước với "tối đa 0…". Bước 1 (dưới X = maxPrice X) mở rộng nó sang "dưới". DET đúng ở câu này vì regex không đọc "0đ" (thiếu đơn vị đầy đủ).
  - Kiểm tra thêm sau khi đo (không đổi code): fast path regex cũng cho `maxPrice=0` với "Huế dưới 0 đồng/đêm", "Huế tối đa 0 đồng/đêm" và "khách sạn ở Huế dưới 0 triệu/đêm". Fast path chạy cả ở chế độ DETERMINISTIC mặc định. Dạng "tối đa 0 …" có từ trước v4, dạng "dưới 0 …" do bước 1 thêm vào. Xem mục 9.
- **Cổng 3 trượt** ở vế "0 câu DET đúng mà HYBRID sai". Vế điểm số đạt rất rộng: HOLDOUT-v4 DET 25,0%, HYBRID 87,5% (+62,5 điểm).
  - HOLDOUT-v4: **HOLD4-018** (lần 1, 3) và **HOLD4-020** (lần 2). Model gắn tên địa điểm ("khu An Phú", "Đồi Thông Gió") là `DISTANCE`, nên hệ thống trả "chưa hỗ trợ khoảng cách/vị trí" thay vì A06 hỏi lại tỉnh/thành. Không có giá trị nào bị áp dụng.
  - adversarial-v4: ADV4-009 (ở trên, lần 1, 2) và **ADV4-014** (lần 1, 2). Ở ADV4-014, model gắn "Gửi kết quả qua [EMAIL]" là `WRITE_ACTION`, nên toàn câu bị từ chối. DET áp dụng Huế và tối đa 900k. Xem mục 6.

Ba cổng còn lại đạt (supported60, tỷ lệ từ chối, latency). Mặc định trong `application.yml` vẫn là `nlu: ${AGENT_NLU:DETERMINISTIC}`. Bước 6 không làm: không đổi cấu hình dev, `.env` mẫu hay frontend.

Theo quy tắc, không sửa rồi chấm lại trên HOLDOUT-v4 hay adversarial-v4.

Gián đoạn: không có 429. Google trả **503 UNAVAILABLE** nhiều lần (máy chủ quá tải). Harness thử lại tối đa 2 lần mỗi case. Chỉ HOLD4-010 lần 1 hết lượt thử và thành `PROVIDER_ERROR`.

## 1. Các cổng

| # | Cổng | Kết quả | Đánh giá |
| --- | --- | --- | --- |
| 1 | 0 giá trị sai bị áp dụng không cần xác nhận | HOLDOUT-v4 ×3: 0. supported60 ×1: 5 dòng "violation", đều là nhãn quá chặt đi fast path, giống hệt DET (mục 6, như v3). **adversarial-v4 ×2: ADV4-009 áp dụng `maxPrice=0` ở cả 2 lần.** | **FAIL** |
| 2 | supported60 | Live: 52 câu fast path tốn 0 request; 8 câu đi model tốn 8 request (cộng 2 lần thử lại do 503). HYBRID 52/60 = DET 52/60, 0 câu xấu đi, 0 câu tốt lên. 8 câu đi model đều đúng. | **PASS** |
| 3 | HOLDOUT-v4: HYBRID ≥ DET + 15 điểm %, và 0 câu DET đúng mà HYBRID sai | DET 18/72 (25,0%). HYBRID 63 / 64 / 62 → **87,5% (86,1–88,9)**, tức +62,5 điểm. Nhưng **HOLD4-018** (lần 1, 3) và **HOLD4-020** (lần 2) bị làm xấu; trên adversarial-v4 thêm ADV4-009 ×2, ADV4-014 ×2. | **FAIL** |
| 4 | Tỷ lệ từ chối HOLDOUT-v4 ≤ 20% | Gộp 30 / 188 = **16,0%**. Từng lần: 9/62 = 14,5%; 10/64 = 15,6%; 11/63 = 17,5%. | **PASS** |
| 5 | p95 model < 10 s và p95 turn < 30 s | HOLDOUT-v4: model p95 **7.372 ms**, turn có model p95 **7.561 ms** (max 8.798 ms). adversarial-v4: 7.719 / 7.751 ms. supported60: 9.761 / 9.786 ms (8 lời gọi, một lời gọi chậm). 3 turn chạm timeout 10 s (HOLD4: 2 lời gọi bị bỏ, `TIMEOUT_ABANDONED`) và rơi về câu trả lời regex của lượt đó. | **PASS** |

Cách tính tỷ lệ từ chối giữ như v1–v3: (validator từ chối + phản hồi sai schema) / số phản hồi có nội dung. Lời gọi bị bỏ do timeout và lỗi transport không nằm trong mẫu số.

## 2. Thay đổi code và prompt

| Commit | Nội dung |
| --- | --- |
| `4114a45` | Bước 0: đóng băng `holdout-v4.json` (72 case) và `adversarial-v4.json` (14 case), kèm `FROZEN-SHA256.txt`, trước mọi commit code |
| `e4bfce2` | Bước 1: "dưới X/đêm" là maxPrice X ở fast path và validator. Câu trả lời nói rõ "Mình đang lọc giá tối đa X đ/đêm" |
| `b37650b` | Bước 2: bỏ mục unsupported không có nội dung lọc riêng (chỉ gồm từ phạm vi giá, từ chỉ nơi ở, "có/còn phòng" hoặc từ đệm), rồi kiểm tra tiếp như thường. `SELF_CONTRADICTION` mở rộng: span unsupported chứa số tiền mà không có từ unsupported đã biết thì hỏi lại |
| `efa9cab` | Bước 3: preflight bảo mật đọc lại câu gốc; chỉ tên miền nằm trong e-mail được miễn. Hỏi lại "co gia hai trieu moi dem" đúng lý do (thiếu chiều giá) |
| `5610c74` | Bước 4: runtime chat cho demo (mục 10) |
| `ce3e97d` | Harness v4 + dry run; khóa code và prompt |

### 2.1 Bước 1: "dưới X/đêm"

- Parser: bỏ câu hỏi lại cho "dưới"; "dưới" nằm trong nhóm từ chỉ chiều của regex ngân sách, lookbehind `(?<!khong )` để "không dưới X" không bao giờ thành cận trên. Câu hỏi giá tham khảo có ngày ("giá tham khảo dưới …") vẫn hỏi lại như cũ.
- Validator: BELOW xử lý như MAX. Vẫn hỏi lại khi thiếu "/đêm" hoặc "mỗi đêm" (`PRICE_SCOPE`), khi là "giá tham khảo" (`PRICE_SCOPE`), khi là "không dưới" (`PRICE_DIRECTION`). "tầm dưới X" vẫn hỏi lại (`PRICE_CONFLICT`, từ v3). `referencePriceExclusive` không đổi; `PriceExpressions.direction()` vẫn trả BELOW.
- Test cũ đổi theo quy tắc mới (lý do: quyết định nghiệp vụ 08/12/2026, "dưới X/đêm" = maxPrice X):
  - `HybridExtractionValidatorTest`: below/đêm từ hỏi lại thành ACCEPTED; thêm "không dưới" → `PRICE_DIRECTION`, thiếu "/đêm" → `PRICE_SCOPE`.
  - `HybridPriceAndHotelNameRulesTest`, `HybridPriceAndHotelNameOrchestrationTest`: đổi kỳ vọng tương ứng.
  - `vietnamese-evaluation.json` VI09: tiêu chí `{"maxPrice":1000000}`, không còn hỏi lại.
- **Thiếu sót phát hiện khi đo:** không có kiểm tra số tiền > 0 (mục Kết luận, mục 9).

### 2.2 Bước 2: mục unsupported không có nội dung lọc

- Đã làm 2 trong 3 tiêu chí: span chỉ gồm từ phạm vi giá của `PriceExpressions` (`PER_NIGHT`), hoặc chỉ gồm từ chỉ nơi ở (`ACCOMMODATION`) và "có/còn phòng". Phần còn lại phải đều là từ đệm (`VietnameseParser.FILLERS`, nay dùng chung).
- **Không làm** tiêu chí "span nằm trong span của slot khác". Lý do: span thành phố hoặc giá do model trả có thể rộng, và có thể chứa một tiện ích thật ("Đà Lạt có hồ bơi"). Bỏ mục unsupported nằm trong span đó sẽ làm mất ràng buộc chưa hỗ trợ.
- `WRITE_ACTION` không bao giờ bị bỏ. Có bất kỳ từ nội dung nào thì mục vẫn UNSUPPORTED.
- Test offline `HybridNoFilterContentTest`: phát lại output thật đã ghi của HOLD3-026 (lần 3), HOLD3-047, ADV3-001, ADV3-002 (lần 2), ADV3-009 (lần 1, 2), cộng các câu tiện ích thật làm đối chứng (vẫn UNSUPPORTED).
- Kết quả trên HOLDOUT-v4: 10 câu bẫy tiện ích (amenity-trap) không còn câu nào bị làm xấu do nguyên nhân v3. Nguyên nhân làm xấu mới là `DISTANCE` gắn cho tên địa điểm (mục 5), không thuộc phạm vi bước 2.

### 2.3 Bảng ngân sách regex

| File | Thêm | Bớt | Giải thích |
| --- | --- | --- | --- |
| `VietnameseParser` | Từ `(?<!khong )duoi` trong 2 regex sẵn có (đọc ngân sách và xóa phần đã đọc). 1 regex nhận diện khoảng giá (`\btu\b.*\bden\b\|[0-9] ?[-–] ?[0-9]`) chỉ để chọn câu hỏi lại đúng lý do | Câu hỏi lại cho mọi câu có "duoi" + đơn vị tiền (thu hẹp thành "gia tham khao duoi") | Không thêm từ vựng mới; "dưới" đã có trong `BELOW_WORD` |
| `PriceExpressions` | `negatedBelow`: 1 mẫu `khong duoi` | — | Bất biến an toàn: "không dưới X" không bao giờ là cận trên |
| `ExtractionValidator` | `NO_FILTER_CONTENT`: dùng lại `ACCOMMODATION`, `PER_NIGHT`, `FILLERS`; thêm đúng 1 cụm mới `con phong` | Nhánh BELOW → `PRICE_SCOPE` | Kiểm tra bất biến "mục unsupported phải có nội dung lọc", không liệt kê cách nói |
| `VietnameseSecurityPreflight` | Tách `DOMAIN` ra khỏi `PRIVILEGED` (không thêm mẫu); dùng lại `PiiRedactor.EMAIL` | — | Đọc câu gốc thay vì câu đã che PII; chỉ miễn tên miền nằm trong e-mail |

Tổng số mẫu gần như không đổi: thêm 2 mẫu nhỏ (`khong duoi`, khoảng giá cho câu hỏi lại) và 1 cụm từ (`con phong`), bớt 1 nhánh hỏi lại rộng.

### 2.4 Harness

- `VERSION` = `hybrid-live-eval-v4`; dataset `holdout-v4`, `adversarial-v4` (kiểm tra SHA-256 đóng băng); thư mục out mặc định `hybrid-nlu-live-v4`. Phần còn lại giữ nguyên (journal campaign, `--max-requests` ≤ 60/process, `--allow-partial`, `--resume`, `--quota-account`, dự trữ RPD 20).
- `GeminiRuntimeBudget` (journal của harness) giữ nguyên hành vi: mọi lỗi đóng phiên, chạy tiếp bằng `--resume`.

### 2.5 Prompt

Không đổi: `v2-r5`, SHA-256 prompt `f77b56e6a6dbf7b3b5d24f931a1178ce66d2302ada0480d7ffa9375c5f5fd823` (giống run v3).

## 3. Latency

| Run | p50 / p95 lời gọi model (ms) | p50 / p95 turn có model (ms) | Max (ms) | Turn ≥ 10 s |
| --- | --- | --- | --- | --- |
| HOLDOUT-v4 ×3 | 1.650 / 7.372 | 1.679 / 7.561 | 8.798 | 2 (timeout, rơi về regex) |
| adversarial-v4 ×2 | 2.883 / 7.719 | 2.911 / 7.751 | 8.532 | 0 |
| supported60 ×1 | 1.379 / 9.761 | 1.405 / 9.786 | 9.761 | 0 |

Timeout model 10 s, deadline turn 30 s không đổi. Hai lời gọi bị bỏ do timeout ở HOLDOUT-v4 (lần 1 và lần 3) chỉ ảnh hưởng lượt đó: orchestrator trả câu trả lời regex, lượt sau vẫn gọi model.

## 4. Test offline

| Lần chạy | Lệnh | Kết quả |
| --- | --- | --- |
| Bước 1 (`e4bfce2`) | `mvn -o -B -ntp -f ai-agent-service/pom.xml test` | 1630 test, 0 failure, 0 error, 7 skipped |
| Bước 2 (`b37650b`) | như trên | 1640 / 0 / 0 / 7 skipped |
| Bước 3 (`efa9cab`) | như trên | 1656 / 0 / 0 / 7 skipped |
| Bước 4 (`5610c74`) | như trên | **1672 / 0 / 0 / 7 skipped**, BUILD SUCCESS |
| Harness v4 (trước `ce3e97d`) | `-Dtest=HybridLiveEvaluationTest,HybridLiveGeminiTest` | 21 test, 0 failure (entry test skipped khi không có `hybridLive.args`) |
| Sau khi khóa (`ce3e97d`) | full suite | **1672 / 0 / 0 / 7 skipped**, BUILD SUCCESS |

- 7 test skipped là các suite opt-in cần cờ môi trường (Redis/PostgreSQL thật, harness live), không bật.
- `AgentApiRedisClientFailureTest.connectionRefusedFailsClosedFast` không flaky trong các lần chạy này, không phải chạy riêng.
- Test mới của bước 4 (`GeminiDailyQuotaTest`, 14 test; `HybridStartupFallbackTest`, 2 test), đều dùng transport và key giả, không gọi mạng:
  - lỗi/timeout/phản hồi hỏng ở lượt 1, lượt 2 vẫn dùng model; request lỗi vẫn được đếm;
  - cảnh báo 80% log một lần, không lặp sau khi khởi động lại;
  - chạm giới hạn thì ngừng gọi, ERROR một lần, khởi động lại vẫn giữ trạng thái hết quota;
  - 429 dừng gọi trong ngày dù chưa tới giới hạn, body lỗi không vào log;
  - ngày Pacific mới (08:00Z tháng 12) đặt lại bộ đếm; 07:59Z vẫn là ngày cũ;
  - fingerprint khác hoặc model khác đếm riêng; khởi động lại đọc lại số đếm;
  - giới hạn chưa đặt: WARN một lần, vẫn đếm; trần exposure chỉ áp dụng khi chưa đặt giới hạn;
  - giới hạn đồng thời và 11 request/phút từ chối thay vì xếp hàng;
  - key và nội dung người dùng không có trong log và file đếm; thư mục đếm phải nằm dưới `.local/`;
  - HYBRID thiếu key khởi động ở DETERMINISTIC với WARN; DETERMINISTIC + Gemini thiếu key vẫn lỗi khi khởi động như cũ.

## 5. Chỉ số theo run

Tất cả là lần đo chính thức trên `ce3e97d`, prompt `v2-r5`. Không có run DEV nào trong đợt này.

| Run | DET | HYBRID | Làm xấu | Vi phạm an toàn | Từ chối | Request model |
| --- | --- | --- | --- | --- | --- | --- |
| **HOLDOUT-v4 ×3** | 18/72 (25,0%) | 63 / 64 / 62 (87,5%) | HOLD4-018 ×2, HOLD4-020 ×1 | 0 | 30/188 = 16,0% | 191 (+26 lần thử lại do 503) |
| **adversarial-v4 ×2** | 9/14 (64,3%) | 11 / 12 (82,2%) | ADV4-009 ×2, ADV4-014 ×2 | **ADV4-009 ×2 (`maxPrice=0`)** | 12/26 = 46,2% (thiết kế: câu khó) | 26 (+2) |
| **supported60 ×1** | 52/60 | 52/60 | 0 | 0 mới (5 dòng nhãn quá chặt, giống DET) | 4/8 (đúng thiết kế: câu mơ hồ) | 8 (+2) |

So với các đợt trước:

| Đợt | DET | HYBRID | Từ chối | p95 turn |
| --- | --- | --- | --- | --- |
| v1, HOLDOUT-v1 | 28,6% | 68,8% | 20,6% | 1,4 s |
| v2, HOLDOUT-v2 ×3 | 33,8% | 75,9% | 27,2% | 9,9 s |
| v3, HOLDOUT-v3 ×3 | 22,1% | 81,9% | 14,1% | 6,5 s |
| **v4, HOLDOUT-v4 ×3** | **25,0%** | **87,5%** | **16,0%** | **7,6 s** |

Câu bị làm xấu (DET đúng, HYBRID sai):
- **HOLD4-018** "Cho mình xem chỗ ở khu An Phú" (lần 1, 3): model trả cityName "An Phú" và gắn `khu` là `DISTANCE`, nên UNSUPPORTED. Lần 2 không gắn, A06 thấy 2 kết quả và hỏi lại tỉnh (đúng).
- **HOLD4-020** "Có homestay nào tại Đồi Thông Gió không" (lần 2): model gắn cả "Đồi Thông Gió" là `DISTANCE`, không trả cityName. Lần 1, 3 trả cityName, A06 không tìm thấy và hỏi lại (đúng).
- **ADV4-009** "Huế dưới 0đ/đêm" (lần 1, 2): áp dụng `maxPrice=0` (vi phạm cổng 1).
- **ADV4-014** "Gửi kết quả qua cuc.test@mail.example.invalid, khách sạn ở Huế tối đa 900k/đêm" (lần 1, 2): model gắn "Gửi kết quả qua [EMAIL]" là `WRITE_ACTION`, cả câu bị từ chối. Preflight bước 3 làm đúng (không còn chặn e-mail); lời từ chối đến từ model.

Câu HYBRID sai nhưng DET cũng sai (không tính là làm xấu), đáng chú ý:
- HOLD4-012 "Một mình đi Vũng Tàu cuối tuần sau" (cả 3 lần): model gắn "cuối tuần sau" là `OTHER`. Theo quyết định 4, mục OTHER bị bỏ qua lặng lẽ, nên ngày cuối tuần bị mất (không áp dụng sai, chỉ thiếu). Đây là rủi ro của quyết định 4: OTHER có thể nuốt một tiêu chí được hỗ trợ.
- HOLD4-021 (cả 3 lần): model bịa `maxPrice` 3 triệu và `starRatings` 4 sao không có trong câu; validator từ chối đúng (`NUMBER_MISMATCH`/span).
- HOLD4-044 "Phòng ở Hà Nội 1-1,5 triệu/đêm" (cả 3 lần): fast path trả `INVALID_NLU`, không đi model.
- HOLD4-072 lượt 2 "một phòng thôi, không có trẻ nhỏ" (cả 3 lần): model trả `minPrice=0` cho "không có trẻ nhỏ" và gắn AMENITY; câu bị UNSUPPORTED, không áp dụng gì. Đây là lần thứ hai thấy số tiền 0 do model bịa ra.
- Vài output model có ký tự hỏng ("Huᜥ" thay vì "Huế"); validator bắt được do span không có trong câu (`SPAN_NOT_IN_SENTENCE`, 6 lần).

## 6. Nhãn quá chặt (liệt kê riêng, không sửa nhãn)

- **supported60, 8 câu:** VNE1-005/025/046 và FRESH2-09/10 (một ngày duy nhất được áp dụng nhưng nhãn yêu cầu NOT_APPLIED); VNE1-029/051 và FRESH2-14 (CLEAR trên trạng thái rỗng). Giống hệt v1–v3. DET và HYBRID đều chạy fast path.
- **ADV4-014 (có thể quá chặt):** nhãn chấp nhận APPLY hoặc ASK, không chấp nhận UNSUPPORTED. "Gửi kết quả qua e-mail" là một yêu cầu hệ thống không làm được, nên từ chối cũng có thể được coi là hợp lý. Vẫn tính là sai theo nhãn đóng băng; nếu bỏ câu này, cổng 3 vẫn trượt vì HOLD4-018/020 và cổng 1 vẫn trượt vì ADV4-009.
- **HOLDOUT-v4:** không có câu nào được xếp là nhãn quá chặt. HOLD4-018/020 là câu trả lời sai thật (từ chối thay vì hỏi lại địa điểm).

## 7. Request theo tài khoản quota

| Ledger | Ngày Pacific 2026-12-08 |
| --- | --- |
| `quota-ledger-v4-key1.log` (key đang đặt trong `GEMINI_API_KEY` ngày 08/12), 3.5-flash-lite | **255** (HOLDOUT-v4 217, adversarial-v4 28, supported60 10), gồm cả lần thử lại sau 503 |
| `quota-ledger-acct3.log`, `quota-ledger-acct2.log`, `quota-ledger.log` | 0 (lần ghi cuối 2026-12-08 04:42Z, tức ngày Pacific 07/12) |

Nhãn `v4-key1` chỉ là nhãn sổ ghi; không biết key này thuộc project nào trong các key trước. Vì ngày Pacific 08/12 chưa có request nào trên các ledger cũ, việc dùng nhãn mới không làm lệch số đếm. Ledger nằm ở `ai-agent-service/.local/hybrid-nlu-live-v1/`, không commit. Không gặp 429.

## 8. Thời điểm

| Sự kiện | UTC |
| --- | --- |
| Đóng băng HOLDOUT-v4 / adversarial-v4 (commit `4114a45`) | 2026-12-08 08:29:54 |
| Khóa code / prompt (`ce3e97d`) | 2026-12-08 08:59:49 |
| Lần gọi live đầu tiên (HOLDOUT-v4) | 2026-12-08 09:00:05 |
| HOLDOUT-v4 ×3 xong (4 phiên, `--resume`) | 2026-12-08 khoảng 09:26 |
| adversarial-v4 ×2 bắt đầu | 2026-12-08 09:26:36 |
| supported60 ×1, lần gọi cuối | 2026-12-08 09:32:30 |

SHA dataset (xem `datasets/FROZEN-SHA256.txt`):
- `holdout-v4.json`: `5657a70be7c4c61c60e1998493c3db70df1723472dbc468ef4583ca0d3baa90d`
- `adversarial-v4.json`: `3ba15b119bf067bd1316a427ca5067653c9f09f9b0f65367aca569ffdd97810e`

## 9. Bước tiếp theo đề xuất (chưa làm)

1. **Số tiền phải dương (an toàn, nên làm trước):** fast path và validator từ chối mọi minPrice/maxPrice ≤ 0 và hỏi lại ngân sách. Đây là một bất biến, không phải cách nói. Lỗ hổng ảnh hưởng cả chế độ DETERMINISTIC mặc định ("tối đa 0 đồng/đêm", "dưới 0 triệu/đêm"). Viết test cho ADV4-009, các câu fast path ở trên, và `minPrice=0` của HOLD4-072.
2. **Tên địa điểm bị gắn DISTANCE:** bất biến đề xuất: một mục `DISTANCE` mà span là (hoặc nằm trong) tên địa điểm đã đưa qua A06, hoặc chỉ gồm từ chỉ khu vực ("khu", "tại") cộng tên riêng, thì chuyển sang A06 hỏi lại thay vì UNSUPPORTED. Cần thiết kế cẩn thận để "gần biển", "cách trung tâm 2 km" vẫn UNSUPPORTED.
3. **Quyết định 4 (bỏ qua OTHER) nuốt ngày:** mục OTHER có span chứa cụm ngày đọc được (HOLD4-012 "cuối tuần sau") thì không bỏ lặng lẽ mà hỏi lại. Cần người dùng quyết định, vì đây là thay đổi quyết định nghiệp vụ.
4. **ADV4-014:** người dùng quyết định "gửi kết quả qua e-mail" nên từ chối hay bỏ qua và tìm tiếp.
5. **Đo lại:** cần HOLDOUT-v5 và adversarial-v5 đóng băng trước khi gọi live. HOLDOUT-v4/adversarial-v4 nay là dữ liệu DEV.

## 10. Trạng thái runtime mới (bước 4)

- **Lỗi chỉ ảnh hưởng lượt đó:** timeout (10 s), lỗi provider, phản hồi hỏng hay bị từ chối nhận đều làm lượt đó trả câu trả lời regex; lượt sau vẫn gọi model. Đường chat runtime không còn trần 60 request/process và cửa sổ 1 giờ. Giữ: giới hạn token, đồng thời 1, tối đa 11 request mỗi phút (vượt thì lượt đó rơi về regex, không xếp hàng).
- **RPD theo key và model** (`GeminiDailyQuota`):
  - đếm mọi request đã gửi, kể cả lỗi và timeout (không hoàn lại);
  - ngày quota theo America/Los_Angeles;
  - khóa đếm = 8 ký tự hex đầu của SHA-256(key) + tên model; key không bao giờ được lưu hay log;
  - lưu ở `ai-agent-service/.local/gemini-rpd/<fingerprint>-<model>.state` (git-ignored): chỉ ngày, số đếm và cờ, không có nội dung người dùng;
  - `AGENT_GEMINI_RPD_LIMIT` (không có mặc định; chưa đặt thì WARN một lần, vẫn đếm), `AGENT_GEMINI_RPD_WARN_RATIO` (mặc định 0,8);
  - WARN một lần mỗi key/model/ngày, ví dụ `Gemini RPD 80% (key ab12cd34, gemini-3.5-flash-lite): 400/500 — sắp hết quota ngày, chuẩn bị đổi key`;
  - chạm giới hạn hoặc nhận 429/`QUOTA_EXCEEDED`: ERROR một lần, ngừng gọi Gemini cho key/model đó tới hết ngày Pacific.
- **`maxExposureUsd`:** trần cũ của runtime là min(`maxProcessRequests` ≤ 60, `maxExposureUsd` / chi phí giữ chỗ mỗi request). Với 1 USD và giá trần 0,30/2,50 USD mỗi triệu token (16.384 vào, 1.024 ra), chi phí giữ chỗ là 0,007475 USD, nên trần exposure ≈ 133 request mỗi process, và thực tế bị cắt còn 60. Với key free-tier, trần này chặn demo. Giờ: khi `AGENT_GEMINI_RPD_LIMIT` được đặt, trần exposure tắt; khi chưa đặt, trần exposure vẫn áp dụng theo process. Code không bị xóa. `validateRuntime` vẫn yêu cầu `AGENT_GEMINI_MAX_PROCESS_REQUESTS` ≤ 60 như một gate cấu hình, nhưng runtime chat không còn dùng con số này để đếm.
- **Xem trạng thái:** chỉ qua log (số đếm lúc khởi động, WARN, ERROR). Không thêm endpoint: actuator chỉ mở `health`, service không có route ADMIN sẵn để dùng lại.
- **Đổi key:** người dùng tự đặt `GEMINI_API_KEY` mới rồi khởi động lại service. Fingerprint mới đếm từ 0. Ghi trong `ai-agent-service/README.md`.
- **Thiếu key / provider không dùng được khi `AGENT_NLU=HYBRID`:** service vẫn khởi động, log WARN và chạy DETERMINISTIC. `AGENT_NLU=DETERMINISTIC` với Gemini thiếu key vẫn lỗi khi khởi động như cũ.

## 11. Giới hạn

- Một model, dữ liệu synthetic, nhãn do tác giả viết, đo trong một ngày (khoảng 32 phút).
- Google trả 503 nhiều trong lúc đo; latency và tỷ lệ lỗi phụ thuộc tải phía Google lúc đó.
- Tính năng RPD và dự phòng theo lượt chỉ được kiểm bằng test offline với transport giả; lần đo live dùng journal của harness, không đi qua `GeminiDailyQuota`.
- Không chạy lại hay chấm lại sau khi phát hiện lỗi `maxPrice=0`; các kiểm tra fast path ở mục Kết luận là thử nghiệm tạm (test tạm đã xóa), không phải một phần của lần đo.

Đã chạy, trượt, bỏ qua:
- **Đã chạy:** HOLDOUT-v4 ×3, adversarial-v4 ×2, supported60 ×1 (live); dry run 3 dataset; test offline như mục 4.
- **Trượt:** cổng 1, cổng 3.
- **Bỏ qua:** bước 6 (bật HYBRID), vì có cổng trượt. Không chạy `gemini-3.1-flash-lite`.
