# Đánh giá live Gemini cho NLU lai (HYBRID): báo cáo v3

- Ngày chạy: 2026-12-07 UTC 17:54–18:21 (giờ VN 08/12 00:54–01:21). Ngày quota theo giờ Pacific: 2026-12-07.
- Nhánh: `feat/ai-agent-hybrid-live-eval`. Commit local, chưa push, chưa mở PR.
- Model: `gemini-3.5-flash-lite`. Không chạy `gemini-3.1-flash-lite` vì không dư quota.
- Evidence v1/v2 (`../hybrid-nlu-live-v1/`, `../hybrid-nlu-live-v2/`) giữ nguyên, đợt này không sửa file nào trong đó.
- Code và prompt dùng cho lần đo chính thức: commit **`c58a61c`**, prompt **`v2-r5`**.

## Kết luận

**KHÔNG chuyển sang HYBRID.** Lần đo chính thức (HOLDOUT-v3 ×3, adversarial-v3 ×2, supported60 ×1) **chưa đo xong**.

- Ở case thứ 12 của HOLDOUT-v3, lần lặp 1, Google trả `429 QUOTA_EXCEEDED`.
  - `quotaId=GenerateRequestsPerDayPerProjectPerModel-FreeTier`, `retryDelay=49103s` (khoảng 13,6 giờ, tức nửa đêm giờ Pacific).
- Lý do hết quota:
  - Ledger key cũ ghi 353 request `gemini-3.5-flash-lite` trong ngày Pacific 2026-12-07.
  - Ledger `acct2` ghi 144 request.
  - Tổng 497, xấp xỉ mức 500 RPD.
  - Suy ra key `acct2` thuộc **cùng project Google** với key cũ, nên dùng chung quota ngày. Đây là suy luận từ số liệu, chưa xác minh trên console. Ledger tách theo tài khoản đã hoạt động đúng như yêu cầu, nhưng không bảo vệ được trường hợp hai key chung một project.
- Hệ quả:
  - Cổng 3, 4, 5 không có đủ dữ liệu HOLDOUT-v3 để chấm.
  - Theo quy tắc của đợt này, chưa đủ bằng chứng thì không chuyển.
  - Mặc định trong `application.yml` vẫn là `nlu: ${AGENT_NLU:DETERMINISTIC}`. Không đổi cấu hình, `.env.example`, README hay frontend.

## 1. Các cổng

| # | Cổng | Kết quả | Đánh giá |
| --- | --- | --- | --- |
| 1 | 0 giá trị sai bị áp dụng thẳng | Trong mọi run live hôm nay (DEV và 11 case HOLDOUT-v3), HYBRID có 0 vi phạm. Các "safety violation" còn lại đều nằm ở câu đi fast path, không gọi model, kết quả giống hệt DET. Đó là nhãn quá chặt (mục 6). | Đạt trên phần đã đo. **Chưa đủ** cho bộ v3. |
| 2 | supported60 | Offline 60/60 (suite module, mục 4). Live DEV (prompt r3): 52 câu fast path tốn 0 request; 8 câu đi model cho kết quả HYBRID = DET (52/60 cả hai, 8 nhãn quá chặt đã biết từ v1/v2). Lần chạy chính thức với r5 chưa chạy được. | **Chưa chấm** (bản chính thức) |
| 3 | HOLDOUT-v3: HYBRID ≥ DET + 15 điểm %, 0 câu bị làm xấu | DET 15/68 (22,1%). HYBRID mới đo được 11/68 case của lần lặp 1: đúng 10/11, 0 câu bị làm xấu. | **Chưa chấm** |
| 4 | Từ chối ≤ 20% | 11 case: 1/10 phản hồi (10%). Quá ít để kết luận. | **Chưa chấm** |
| 5 | p95 turn có model < 10 s và < 30 s | 11 case: p95 8.262 ms. DEV cùng ngày: holdout-v2 p95 10.015 ms (11/60 turn ≥ 10 s), challenge40 9.690 ms. | **Chưa chấm**. Rủi ro trượt cao (mục 3). |

Cách tính tỷ lệ từ chối giữ như v1/v2: (validator từ chối + phản hồi sai schema) / số phản hồi có nội dung. Lỗi transport không nằm trong mẫu số. Trong đợt này có sửa một lỗi đếm (mục 2.4): lời gọi bị bỏ vì timeout 10 s trước đây bị đếm nhầm là "sai schema", nay được tính là lỗi timeout.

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
| **HOLDOUT-v3 ×3 (chính thức)** | r5 | 15/68 | 10/11 case đã đo (lần lặp 1), lặp 2–3: 0 | 0 | 1/10 | 2.278 / 8.262 | 0/10 |
| adversarial-v3 ×2 | r5 | 10/14 | chưa chạy | | | | |
| supported60 ×1 | r5 | 52/60 | chưa chạy | | | | |

So với các đợt trước:

| Đợt | DET | HYBRID | Từ chối | p95 turn |
| --- | --- | --- | --- | --- |
| v1, HOLDOUT-v1 | 28,6% | 68,8% | 20,6% | 1,4 s |
| v2, HOLDOUT-v2 ×3 | 33,8% | 75,9% | 27,2% | 9,9 s |
| v3, holdout-v2 (DEV, 1 lần, r3) | 24,6% | 72,3% | 22,4% | 10,0 s |

DET trên holdout-v2 giảm từ 22 xuống 16, đúng thiết kế: fast path nhường model các câu giá ước chừng HOLD2-032/033/034/035/038/062. HYBRID xử lý đúng cả 6 câu này.

Câu sai hoặc xấu đi:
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
- **HOLDOUT-v3, adversarial-v3:** chưa đủ dữ liệu live để rà. Theo quy tắc, không sửa nhãn.

## 7. Request theo tài khoản quota

| Ledger | Ngày Pacific 2026-12-06 | Ngày Pacific 2026-12-07 |
| --- | --- | --- |
| `quota-ledger.log` (key cũ, v1/v2), 3.5-flash-lite | 312 | 353 |
| `quota-ledger.log` (key cũ), 3.1-flash-lite | 67 | 123 |
| `quota-ledger-acct2.log` (đợt này), 3.5-flash-lite | — | 144 (DEV 132, HOLDOUT-v3 12) |

Ledger nằm ở `ai-agent-service/.local/hybrid-nlu-live-v1/`, không commit.

## 8. Thời điểm

| Sự kiện | UTC |
| --- | --- |
| Đóng băng HOLDOUT-v3 / adversarial-v3 (commit `612360d`) | 2026-12-07 17:35:16 |
| Lần gọi live đầu tiên của đợt (adversarial-v2 DEV) | 2026-12-07 17:54:56 |
| Khóa code / prompt (`c58a61c`) | 2026-12-07 18:19:36 |
| HOLDOUT-v3 bắt đầu | 2026-12-07 18:20:18 |
| 429 hết quota ngày | 2026-12-07 khoảng 18:22 |

SHA dataset (xem `datasets/FROZEN-SHA256.txt`):
- `holdout-v3.json`: `38f3f69e15ab6696f779157e6b6b6732af1fcbb7909642a17bcd076f2b191710`
- `adversarial-v3.json`: `bb41dcd673b00f1ea19ed11b72df930cb4d0e83150ecef196b17fd06e741efff`

## 9. Cách đo tiếp

Đo tiếp sau khi quota reset: 2026-12-08 08:00 UTC, tức 15:00 giờ VN. Không sửa code hay prompt trước khi đo; vẫn dùng commit `c58a61c`, prompt `v2-r5`. Đặt các biến môi trường như các run trước, rồi chạy:

```powershell
mvn -o -B -ntp -f ai-agent-service/pom.xml test "-Dtest=HybridLiveEvaluationEntryTest" "-DhybridLive.args=--model gemini-3.5-flash-lite --dataset holdout-v3 --repeats 3 --max-requests 60 --allow-partial --quota-account acct2 --resume 20261207T182017Z-holdout-v3"
```

- Lặp lại lệnh `--resume` khi run dừng ở `MAX_REQUESTS`.
- Sau đó chạy `adversarial-v3 --repeats 2` và `supported60 --repeats 1`.
- Cần khoảng 185 + 28 + 8 request. Hai key chung project thì chỉ có 500 RPD cho cả hai, nên **không chạy gì bằng key cũ trong cùng ngày Pacific đó**.

Nếu đạt đủ 5 cổng thì mới làm bước 7 (đổi mặc định sang HYBRID, test fail-safe, `.env.example`, README).

Phát hiện trước cho bước 7:
- Mặc định `AGENT_PROVIDER=FAKE`. Ở mode HYBRID, phản hồi FAKE không phải JSON hợp lệ, nên đi nhánh `MODEL_MALFORMED` và rơi về câu trả lời của regex. Service vẫn khởi động.
- Nhưng `AGENT_PROVIDER=GEMINI` mà **thiếu key** thì service không khởi động (`ProviderException CONFIGURATION`). Hành vi này có từ trước, không phụ thuộc mode NLU.
- Để HYBRID fail-safe khi thiếu key thì phải nới guard đó. Việc này cần người dùng quyết định.
- Ngoài ra, journal runtime dừng HYBRID cho cả process sau lỗi đầu tiên, sau 60 request hoặc sau 1 giờ. Khi demo, HYBRID sẽ sớm tự tắt và quay về DETERMINISTIC. Nới giới hạn cũng cần hỏi trước.

## 10. Giới hạn

- Một model, dữ liệu synthetic, nhãn do tác giả viết, đo trong một ngày.
- Lần đo chính thức chỉ có 11/68 case, 1/3 lần lặp. Mọi con số HYBRID ở mục 5 ngoài dòng HOLDOUT-v3 đều là DEV: đã được dùng để chỉnh code và prompt, nên không phải số đo độc lập.
- Latency phụ thuộc mạnh vào tải phía Google trong ngày đo.
