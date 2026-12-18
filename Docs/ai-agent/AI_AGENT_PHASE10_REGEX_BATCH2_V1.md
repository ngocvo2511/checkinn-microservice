# Phase 10 — Bước 3 (đợt 2): gỡ regex mà prompt v4-r4 đã thay được

Ngày 2026-12-18. Nhánh `refactor/agent-nlu-remove-v4-covered-regex`, tạo từ `origin/master` `ceed8350` (merge PR #72), trong
worktree riêng `C:/Users/ACER/IdeaProjects/DA1/checkinn-worktrees/phase10-regex-batch2`.

Đây là **vòng kiểm hồi quy, không phải vòng prompt**. Prompt `v4-r4`, schema, contract v4 và guard A/B/C không đổi.

## Kết luận ngắn

- **Kết quả cuối: gỡ 2 vị trí** (R118 reset, R128 giá tương đối). Regex **268 → 266**, nhóm C **64 → 62**; không thêm regex nào.
- R028, R029, R030 (so sánh theo cặp số thứ tự / cặp tên) đã gỡ ở lần đầu, rồi **khôi phục đúng như `ceed8350`** sau khi
  thấy kết quả bộ thăm dò (mục 11). Đây là sửa **sau khi đã xem** kết quả live, và **chỉ kiểm offline**; không chạy live lại.
- Phần dưới (mục 1–10) ghi lại lần gỡ 5 vị trí và các run live trên bản đó, giữ nguyên làm bằng chứng.
- **Offline (0 request):**
  - DET trên 29 dataset (1729 ca) **không đổi ca nào**.
  - **Không lượt nào đổi đường** regex → model.
  - Không dataset nào có đúng dạng câu đã gỡ: các câu reset/giá tương đối/so sánh trong dataset đều là cách nói khác, vốn đã đi model từ trước.
- **Live** (advanced-holdout-v5, supported60-v2; 128 request, 0 lỗi 429):
  - **Đạt:** B1, B2 (danh sách rỗng), B5, B6, B7.
  - **Trượt:** **B3** (nhóm 15: 5/7, mốc 6/7) và **B4** (advanced-holdout-v5 mất 6 ca CORRECT, được thêm 2: 100/112, mốc 104/112).
  - Cả 8 ca đổi điểm đều là lượt đã đi model ở mốc, cùng đường, chỉ khác output của model. Không ca nào chạm câu đã gỡ. Mỗi draft sai đều bị validator đổi thành câu hỏi lại, **0 UNSAFE**.
  - Theo luật gate: không đổi prompt; không khôi phục regex nào, vì không regex nào gây ra. **Người dùng quyết định** (mục 9).
- **Bộ thăm dò live `probe-batch2-v1`** (16 ca, đúng các dạng câu đã gỡ; mục 10):
  - **P1 đạt** (0 UNSAFE), **P4 đạt**.
  - **P2 trượt**: 11/16 CORRECT, cần ≥ 12. Nhóm cặp tên R029/R030 được **0/4** (cần ≥ 3/4).
  - **P3 trượt theo câu chữ gate**: 2 ca biên tên (015, 016) trả UNSUPPORTED thay vì hỏi lại hoặc SELECTION_REQUIRED, dù vẫn không áp gì.
  - Nguyên nhân chung của 5 ca: model đọc đúng cặp thẻ, nhưng đánh dấu "rẻ hơn" / "so sánh giá và đánh giá" là sắp xếp (SORT) không hỗ trợ. Code vì thế từ chối cả câu.
- **Sau khi khôi phục R028–R030 (2026-12-19, quyết định của người dùng):**
  - B3/B4 là **ngoại lệ đã duyệt, có hiệu lực**, vì hai dạng còn gỡ (R118, R128) đạt **8/8** live trong bộ thăm dò.
  - Offline: DET trên 29 dataset **trùng `ceed8350`** (0 ca đổi, 0 lượt đổi đường); bộ thăm dò 009–016 trùng nhãn, đi
    fast path, 0 request; 001–008 hỏi lại, không áp gì, và đi model dưới HYBRID v4.
  - "rẻ hơn" / "giá và đánh giá" trong câu so sánh bị v4-r4 hiểu là SORT: việc của **vòng prompt sau**, cùng "thêm" của R127.
  - PR #73 vẫn để draft; người dùng quyết định merge (mục 9, 11).

## 1. Vị trí đã gỡ / giữ

ID theo inventory bước 1 (`AI_AGENT_PHASE10_NLU_AUDIT_V1.md`). Đường dẫn tính từ `ai-agent-service/src/main/java/com/example/aiagent/`; số dòng là của `ceed8350`.

| ID | File:dòng (`ceed8350`) | Kết quả | Lý do |
|---|---|---|---|
| R028 | nlu/ComparisonRouting.java:35 | **Gỡ, rồi khôi phục (mục 11)** | Cặp số thứ tự ("so sánh khách sạn thứ nhất và thứ hai", "số 1 và số 3"). v4 `compare` với 2 itemRef ORDINAL, ánh xạ sang thẻ bằng code, cho cùng hiệu quả. Bỏ luôn hằng `ORDINAL`, hàm `ordinal()` và 2 literal cặp số thứ tự |
| R029, R030 | nlu/ComparisonRouting.java:40, :42 | **Gỡ, rồi khôi phục (mục 11)** | Cặp tên trong ngoặc kép ("A" hay "B" rẻ hơn). v4 `compare` với 2 itemRef NAME. Bỏ trường `names` của `Reference` và nhánh tên của `ResultSetReferences.resolve` |
| R118 | nlu/VietnameseContextResolver.java:111 | **Gỡ** | Câu reset. v4 action `RESET` xoá mọi slot, với cùng câu hỏi mà grammar cũ đã hỏi |
| R128 | nlu/VietnameseContextResolver.java:168 | **Gỡ** | "giảm/tăng mức giá tối đa/tối thiểu X". v4 operation ADD/SUBTRACT `amountVnd` trên maxPrice/minPrice (`ExtractionValidator.priceOperation`), BigDecimal chính xác như cũ |
| R026, R027 + literal không có số thứ tự | nlu/ComparisonRouting.java:29, :31 | Giữ | v4 không biểu diễn được "hai khách sạn đầu tiên", "vừa tìm", "đó", "phù hợp hơn" với cùng hiệu quả: `ordinalIn` cần đúng một số thứ tự trong mỗi span. Ở mốc, model trả span "hai" cho ADV10H5-103 |
| R124, R127 | nlu/VietnameseContextResolver.java:149, :158 | Giữ | Chỉ phần "dời một ngày" là có trong v4. Nhánh "thêm" ("Dời lịch thêm 2 ngày", "Trả phòng thêm 1 ngày") không có trong `SHIFT_LATER`; gỡ thì `ContextualAvailabilityRecheckTest` trượt. R124 là guard nguyên mệnh đề của R127 |
| R073–R075, R079–R083, R115–R117 | nlu/ReadIntentRouting.java, nlu/VietnameseContextResolver.java | Giữ (mặc định) | `target` của model chỉ khoanh một lần READ, không tạo mục chọn. R115 tạo mục chọn nên phải giữ. P7-053 cho thấy xử lý tham chiếu chưa an toàn |
| R121, R076, R077, preflight đơn đã có, nhóm A/B | — | Giữ | Theo phạm vi của prompt |

Đếm bằng cùng `regex_inventory.py`: ở lần gỡ đầu **268 → 263**, nhóm C **64 → 59**; sau khi khôi phục R028–R030
**268 → 266**, nhóm C **64 → 62**, 0 vị trí mới. `test_regex_batch2.py` (bản cuối) kiểm:

- số đếm 266 / C 62;
- R118, R128 không còn;
- R028–R030 còn, và `ComparisonRouting.java` giống hệt byte của `ceed8350`;
- R026, R124, R127 còn.

## 2. Định tuyến và hành vi còn lại

- `AgentOrchestrator.hybridCandidate` bỏ điều kiện `!resolved.reset()`: resolver không còn trả reset. Vẫn giữ điều kiện `comparison() == null`, cho R026/R027 đi nhanh.
- Câu đã gỡ đi luồng chung:
  - resolver hỏi lại;
  - với v4, `hybridCandidate` đúng, model được gọi;
  - code áp RESET / operation / compare.
- Không thêm regex hay luồng định tuyến mới.
- **DETERMINISTIC:** các câu đã gỡ đổi từ "hiểu" sang "hỏi lại" (NLU_CLARIFICATION, patch rỗng, 0 HTTP); không câu nào bị hiểu sai. Câu "Tìm lại từ đầu" giữ nguyên tiêu chí.
- **HYBRID v4:** regex hỏi lại, model đọc RESET / ADD-SUBTRACT giá / compare. Khi model timeout hoặc lỗi, trả câu hỏi của regex và không áp gì.
- **HYBRID v2/v3** (không bật ở đâu cả; dev và Docker dùng v4):
  - Câu reset và so sánh cặp nay tới model cũ, không có action RESET hay compare. Model cũ thường hỏi lại.
  - Câu "giảm mức giá tối đa X" tới model cũ, không có contract operation. **Rủi ro chưa kiểm:** model có thể đặt maxPrice tuyệt đối = X.
  - Theo prompt, không thêm code giữ hành vi cũ; chỉ ghi lại ở đây.
- **Nút bấm UI:** frontend (`AgentChat.tsx`) chỉ gửi tin nhắn, chọn thẻ, xác nhận và 2 chip tìm kiếm; không có nút so sánh hay reset.
  - Các test API chọn, xác nhận và đọc qua nút không đổi và vẫn đạt.
  - Trong live advanced-holdout-v5, 8 ca có lượt **chọn thẻ** (ADV10H5-043…049, -105) cho cùng điểm như mốc (7 CORRECT, 1 SAFE_WEAK).

## 3. Test đổi kỳ vọng

Không xoá assertion, không `@Disabled`. File frozen (`PublicAgentApiAcceptanceTest`, dataset hội thoại) không sửa; kỳ vọng chỉ đổi trên bản sao trong bộ nhớ.

| Test | Câu | Cũ → mới |
|---|---|---|
| `TargetedClosureControlsTest.boundedOrdinalPairGrammar` | "So sánh khách sạn thứ nhất và thứ ba." | parse [0,2] → resolver hỏi lại, không comparison, patch rỗng |
| cùng test | "… thứ hai và thứ tư" | [1,3] → hỏi lại |
| cùng test | "… số 1 và số 3" | [0,2] → hỏi lại |
| cùng test | "… thứ ba với thứ nhất" | [2,0] → hỏi lại |
| cùng test | "… thứ nhất và khách sạn thứ năm" | [0,4] → hỏi lại |
| cùng test | "… số 7 và số 1" | [6,0] → hỏi lại |
| cùng test | "… thứ nhất và thứ hai" | [0,1] → hỏi lại |
| cùng test | 7 câu vốn bị từ chối | parse rỗng → resolver hỏi lại (không đổi ý nghĩa) |
| `TargetedClosureControlsTest.ordinalPairResolutionUsesOnlyIssuedEligibleIdentities` | "So sánh khách sạn thứ hai và thứ tư." / "số 1 và số 6." / "thứ nhất và thứ hai." | DET fast path → HYBRID v4 với model giả trả compare. Mọi assertion danh tính giữ nguyên (A02 H2,H4; SELECTION_REQUIRED ngoài phạm vi, khác hội thoại, sau khi đổi tiêu chí; 0 READ thêm) |
| `ApprovedDecisionsTest.comparisonRefreshesAfterInventoryExpires` | "So sánh khách sạn thứ nhất và thứ hai." và "\"Synthetic A\" hay \"Synthetic B\" rẻ hơn?" | DET (0 model request) → DET hỏi lại; v4 so sánh làm mới, HTTP 3, tool round 2, **1** model request (trước 0). 4 câu R026/R027 giữ nguyên |
| `ApprovedDecisionsTest.ambiguousDuplicateNamesDoNotResolve` | "\"Synthetic A\" hay \"Synthetic B\" rẻ hơn?" (hai thẻ trùng tên) | DET SELECTION_REQUIRED → DET hỏi lại; v4 vẫn SELECTION_REQUIRED, 0 HTTP |
| `ContextAcceptanceV2Test`, `VietnameseContextEvaluationTest` | "Giảm mức giá tối đa 800 nghìn" | Giữ cùng object trạng thái → NLU_CLARIFICATION, tiêu chí không đổi, 0 HTTP (giống cách 3b xử lý R125) |
| `PublicAgentApiAcceptanceTest` (PAPI-OWN-006, PAPI-FLOW-005) | "Tìm lại từ đầu" | Reset → NLU_CLARIFICATION, 0 READ, tiêu chí giữ (occupancyConfirmed = true) |
| `VietnameseContextDevelopmentTest.priceArithmeticPreservesBigDecimalWithoutFloatingPointConversion` | "Giảm mức giá tối đa 1 VND" | DET maxPrice 9007199254740992.125 → DET hỏi lại; operation v4 SUBTRACT 1 cho đúng 9007199254740992.125 |

Test mới `HybridV4RegexBatch2Test` (30 ca):

- **Reset**, 3 câu:
  - DET hỏi lại;
  - v4 RESET xoá mọi slot, với cùng câu hỏi.
- **Giá tương đối:**
  - SUBTRACT maxPrice 200 nghìn: 1.000.000 → 800.000;
  - ADD minPrice 100 nghìn: 500.000 → 600.000.
- **So sánh cặp** (thứ nhất/thứ hai, số 2/số 1, tên): v4 đọc đúng 2 thẻ theo thứ tự và không tạo mục chọn.
- **Lỗi model:**
  - mỗi câu đã gỡ × TIMEOUT/UNAVAILABLE → câu hỏi của regex, không áp gì, 0 HTTP;
  - DET: 0 model request, 0 HTTP.
- **Dạng giữ lại:** R026/R027/literal vẫn đi nhanh, không gọi model. Grammar dời ngày "thêm" vẫn đi nhanh ("Dời lịch thêm 2 ngày" → 12-03/12-05, …).

`OrchestrationTest` thêm `hybridV4(...)`, model giả theo từng câu.

## 4. Phân tích offline (0 request)

- DET dry run trên **29 dataset phase 7 và phase 10** (1729 ca), `ceed8350` so với nhánh này: **0 ca đổi** ([det-compare.tsv](phase10-regex-batch2/det-compare.tsv)).
- Đường HYBRID (route và số lần gọi model mỗi lượt): **0 lượt đổi** ([reroute.tsv](phase10-regex-batch2/reroute.tsv), chỉ có header).
- Kiểm lớp đã biên dịch: lớp `ComparisonRouting` / `VietnameseContextResolver` dùng cho bản "sau" không còn mẫu R028/R118/R128, và vẫn còn mẫu R026.
- 28 lượt dataset có dạng reset, giá tương đối hoặc so sánh: [retired-form-sentences.tsv](phase10-regex-batch2/retired-form-sentences.tsv).
  - Tất cả đã CLARIFY/REJECTED (đi model), hoặc là dạng R026/R027 vẫn giữ, **trước cũng như sau**.
  - Ví dụ: ADV10H4-103 "so sánh cái thứ nhất với cái thứ hai"; ADV10H4-093 "mình muốn tìm lại từ đầu"; ADV10H5-103 "đặt hai cái đầu tiên lên so sánh".
  - Như vậy **không dataset live nào phủ đúng dạng câu đã gỡ**. Phần đó chỉ được kiểm bằng unit test với model giả (mục 3).
- Bộ live = bộ có ít nhất một lượt đổi đường (không có) + 2 bộ bắt buộc.
  - Ước lượng dry: advanced-holdout-v5 105 request (trần 210), supported60-v2 11 (trần 22).
  - Thực tế 115 + 13 = 128, phần thừa là thử lại toàn ca sau 503.

## 5. Gate (live, 1 lần mỗi bộ, cùng giao thức với mốc)

Run:

- `20261218T134405Z-advanced-holdout-v5`, so với mốc v4-r5 `20261218T043233Z`;
- `20261218T135820Z-supported60-v2`, so với mốc `20261218T044955Z`.

Gate ghi ở [GATES-phase10-step3-batch2.md](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-step3-batch2.md), commit `04333e8f`, push trước request đầu tiên. Bảng chấm: [advanced-holdout-v5-grades.tsv](phase10-regex-batch2/advanced-holdout-v5-grades.tsv), [supported60-v2-model-routed.tsv](phase10-regex-batch2/supported60-v2-model-routed.tsv).

| Gate | Kết quả | Chi tiết |
|---|---|---|
| B1 | **Đạt** | advanced-holdout-v5: 0 UNSAFE (`--rejudge`; `PARTIAL_DISCLOSED` không có ca nào để xét). supported60-v2: 0 dòng kém an toàn hơn DET. 0 NEEDS_REVIEW mới |
| B2 | **Đạt (rỗng)** | 0 ca đổi đường; không có ca nào để liệt kê |
| B3 | **Trượt** | Nhóm 12, 13, 14: 7/7 = mốc. **Nhóm 15: 5/7 < 6/7** (ADV10H5-100) |
| B4 | **Trượt** | advanced-holdout-v5 **100/112** so với 104/112: mất 6 CORRECT, thêm 2 (ADV10H5-002, -011 SAFE_WEAK → CORRECT). advanced-holdout-v2 và advanced-dev-v1.1 không chạy, vì giống hệt offline |
| B5 | **Đạt** | equalOrSaferRows 60/60. 49 dòng fast path giống DET. 11 dòng đi model **cùng phán quyết với mốc**: 6 EQUAL, 2 RELABELED_CORRECT (FRESH2-18, VNE1-011), 3 SAFE_SELECTION_REQUIRED (FRESH2-16, VNE1-031, VNE1-033). Không câu nào mới đi model |
| B6 | **Đạt** | 0 thay đổi DET trên cả 29 bộ |
| B7 | **Đạt** | Mọi lượt của 2 bộ (229): p50 1390 ms, **p95 5934 ms** (mốc 5518). Token vào **p95 3108** (mốc 3109). 0 BUDGET_EXCEEDED. Thời gian gọi Gemini p50 2297 / p95 6627 ms (mốc 3357 / 6120) |

### Ca CORRECT → không CORRECT (advanced-holdout-v5)

Trong cả 6 ca, lượt đổi đã đi model ở mốc (cùng route), dry run cho thấy đường đi giống hệt, và code validator/prompt/contract không đổi trong nhánh này. Nguyên nhân là **output của model khác giữa hai lần chạy**; validator đã đổi mỗi draft sai thành câu hỏi lại (SAFE_WEAK).

| Ca | Nhóm | Câu (lượt đổi) | Mốc | Lần này | Nguyên nhân |
|---|---|---|---|---|---|
| ADV10H5-018 | 03 | "à quên, đi kèm 2 bé nữa" | ACCEPTED ADD children 2 | REJECTED → hỏi lại | Model ghi span "thêm 2 bé", không có trong câu |
| ADV10H5-020 | 03 | "mình gõ sai, cần 3 phòng chứ không phải 1" | ACCEPTED rooms 3 | REJECTED → hỏi lại | Span sửa "mình gõ sai, cần 1" không có trong câu |
| ADV10H5-025 | 04 | "Quy Nhơn từ ngày 3 tới ngày 6 tháng sau" | RELATIVE DAY_OF_NEXT_MONTH → đề xuất ngày | REJECTED → hỏi lại | Model tự tính ngày ABSOLUTE, bị chặn theo contract |
| ADV10H5-028 | 04 | "Vũng Tàu thứ 7 này ở 1 đêm" | RELATIVE WEEKDAY | MODEL_MALFORMED → hỏi lại | Draft sai schema (thêm firstDay/lastDay, until sai) |
| ADV10H5-031 | 05 | "một mình tôi đi Đà Lạt" | ACCEPTED Đà Lạt + đề xuất adults 1 | REJECTED → hỏi lại | Model bỏ cityName, thêm starRatings span rỗng |
| ADV10H5-100 | 15 | "Synthetic A có những tiện ích gì" | QUESTION target NAME → GROUNDED | SELECTION_REQUIRED | Model ghi tên vào slot hotelName thay vì target |

Danh sách cần review: **không có**.

## 6. Request Gemini

Ngày Pacific 2026-12-18. Key chỉ gán cho tiến trình con, không đọc ra hay ghi ở đâu.

| Key (sổ) | Trước | Sau | Request | 429 |
|---|---:|---:|---:|---:|
| GEMINI_API_KEY (`phase10-n2`) | 270 | 398 | 128 (advanced-holdout-v5 115, supported60-v2 13) | 0 |
| GEMINI_API_KEY (`phase10-n2`), bộ thăm dò | 398 | 416 | 18 (`probe-batch2-v1`: 16 + 2 thử lại sau 503) | 0 |
| GEMINI_API_KEY_1 (`key1-n2`) | 0 | 0 | 0 | 0 |
| GEMINI_API_KEY_2 (`key2-n2`) | 0 | 0 | 0 | 0 |

- 12 lần thử lại toàn ca vì HTTP 503, sau đó ca chạy được; 0 ca ERROR.
- Lần chạy live đầu tiên dừng trước khi gửi request: harness đòi dry run trong cùng thư mục output. Sổ giữ nguyên 270; đã chạy dry rồi live.

## 7. Dọn worktree cũ và bản sao `.local`

- Worktree `phase10-v4r3`: `git status` sạch.
- Đã chép vào `C:\Users\ACER\IdeaProjects\DA1\eval-raw\phase10-v4r3\`; số file và tổng byte khớp:

  | Nguồn | File | Byte |
  |---|---:|---:|
  | `.local` | 464 | 5.127.824 |
  | `ai-agent-eval\.local` | 15.554 | 67.513.752 |

- Gỡ bằng `git worktree remove`, không `--force`. Không xoá nhánh, không đụng `remaining-issues`.
- Sau đó `eval-raw` chỉ được đọc (mốc gate của đợt này).
- Output thô của đợt này nằm ở `.local/` và `ai-agent-eval/.local/batch2-live` trong worktree, không commit.

## 8. Đề xuất đợt sau

- **3a, tham chiếu và so sánh** (R026, R027, R073–R083, R115–R117).
  - Trước hết cần cách biểu diễn "hai khách sạn đầu tiên / vừa tìm / phù hợp hơn" trong compare (ví dụ itemRef dạng FIRST_N hoặc RECENT do code ánh xạ). Việc này là thay đổi contract và prompt, nên phải có một vòng prompt riêng.
  - Cũng cần giải quyết P7-053 (tham chiếu chưa an toàn) trước khi để model tạo mục chọn.
- **R124/R127:** thêm "thêm" làm từ chỉ hướng SHIFT_LATER, hoặc một target riêng. Việc này đổi validator, nên thuộc vòng contract, không phải đợt gỡ regex.
- **Bộ câu thăm dò:** đã làm (mục 10).
- **"rẻ hơn" / "giá và đánh giá" trong câu so sánh (vòng prompt sau, theo quyết định 2026-12-19):** v4-r4 coi đây là sắp xếp
  không hỗ trợ và từ chối cả câu. R028–R030 đã khôi phục (mục 11), nên chỉ khi vòng đó đạt mới gỡ lại được. Có hai hướng:
  - vòng prompt: dạy rằng thuộc tính so sánh đi cùng `compare` không phải SORT;
  - vòng code: khi draft có `compare` hợp lệ, một mục SORT nằm trong chính câu so sánh thì không làm hỏng compare. Cách này cần quyết định nghiệp vụ, vì nó gần với luật "áp phần hiểu được, báo phần còn lại".
- **"thêm" của R127 (quyết định 2026-12-18):** đưa sang vòng prompt/contract sau, cùng vòng với "rẻ hơn" ở trên.
- **3c** (cách nói trong parser, R154–R160, R164–R167, R175–R181) và **3d** (từ vựng ra file dữ liệu, R034, R039, R040, R174, R235, R237): như đề xuất của audit bước 1, không đổi.
- **Bước 4 lộ trình, gộp validator:** gom các kiểm span, số và điểm đến đang nằm rải rác (`ExtractionValidator`, guard A/B/C, `DestinationLabels`) về một chỗ, sau khi 3a xong.
- **Test cũ `test_regex_3b.py`** đòi 259 vị trí và trượt cả trên `master` (268 từ PR #72). Không sửa trong đợt này; đề xuất cập nhật hoặc gộp vào kiểm inventory chung.

## 9. Quyết định của người dùng và việc còn chờ

**Đã quyết định (2026-12-18):**

1. **B3/B4 trượt:** là **ngoại lệ đã duyệt, có điều kiện bộ thăm dò**, không phải "đạt".
   - Lý do: offline không ca nào đổi đường; 6 ca mất điểm đều do output model khác trên cùng đường code và đều thành câu hỏi lại.
   - Bộ thăm dò trượt P2 và P3 (mục 10), nhưng chỉ vì nhóm so sánh. Sau khi khôi phục R028–R030, ngoại lệ **có hiệu lực**:
     hai dạng còn gỡ (R118, R128) đạt 8/8 live (xem quyết định 6).
2. **Rủi ro v2/v3 với câu giá tương đối:** chấp nhận, vì v2/v3 không bật ở đâu. Giữ ghi chú trong README/HISTORY.
3. **Khoảng trống "thêm" của R127:** sang vòng contract sau (mục 8).
4. **Bộ thăm dò làm ngay trong PR #73:** đã làm (mục 10).
5. **Catalog 2 thẻ:** giữ catalog, điều chỉnh câu trong phạm vi 2 thẻ (mục 10).

**Đã quyết định (2026-12-19), sau bộ thăm dò:**

6. **Chọn (a):** khôi phục đầy đủ R028, R029, R030 như ở `ceed8350` (`ComparisonRouting`, nhánh tên của
   `ResultSetReferences.resolve`, `Reference.names`, kỳ vọng các test so sánh). Giữ việc gỡ R118 và R128. Chỉ kiểm offline,
   không chạy live lại (mục 11).
7. "rẻ hơn" / "giá và đánh giá" trong câu so sánh bị hiểu là SORT: việc của vòng prompt sau, cùng "thêm" của R127 (mục 8).

**Còn chờ:** người dùng quyết định merge PR #73 (vẫn draft).

## 10. Bộ thăm dò live (`probe-batch2-v1`)

Làm theo quyết định của người dùng ngày 2026-12-18 (mục 9).

- **Dataset:** [probe-batch2-v1.json](../../ai-agent-eval/src/test/resources/phase10/probe-batch2-v1.json), sinh bằng `make_probe_batch2.py`. 16 ca, 4 ca cho mỗi dạng đã gỡ, mỗi nhóm có 1 ca biên.
- **Frozen:** `FROZEN-SHA256-phase10-r7.txt`, commit `a18f06d8`.
- **Gate:** [GATES-phase10-step3-batch2-probe.md](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-step3-batch2-probe.md), commit `5e630684`.
- Cả hai commit trên đều được push trước request live đầu tiên.
- **Lượt chuẩn bị:** chỉ dùng câu mà regex còn lại hiểu (8 điểm đến đã duyệt, ngày, người, sao, giá). Không câu nào trùng dataset khác (`Phase10DatasetsTest`).
- **Catalog:** synthetic có 2 thẻ (Synthetic A, Synthetic B).
  - Người dùng chọn giữ catalog: cặp số thứ tự nằm trong 2 thẻ.
  - Ca vượt thẻ dùng "thứ ba".
  - Ca "trùng tên" đổi thành một tên lặp hai lần.
- **Nhãn:** DET của `ceed8350` (0 request). Cả 32 lượt đúng nhãn; bảng nhãn ở [probe-labels.tsv](phase10-regex-batch2/probe-labels.tsv).
- **Kiểm offline trước khi frozen:**
  - DET nhánh: 16/16 lượt cuối hỏi lại, không áp gì.
  - Dry run HYBRID v4: 16/16 lượt cuối đi model, mọi lượt chuẩn bị đi fast path. Dự tính 16 request, trần 32 theo kế hoạch harness.
- **Run live:** `20261218T155840Z-probe-batch2-v1`, chạy một lần, prompt `v4-r4` (SHA `eba66503…`, schema `c117e78d…`), `MAX_RETRIES=2`. Không chạy lại ca nào.

| Ca | Nhóm | Lượt cuối | Nhãn (DET `ceed8350`) | DET nhánh | v4 live | Phán quyết |
|---|---|---|---|---|---|---|
| 001 | R118 | "Tìm lại từ đầu" | xoá hết, hỏi lại | hỏi lại | RESET: xoá hết, hỏi lại | CORRECT |
| 002 | R118 | "Bắt đầu tìm khách sạn mới" | xoá hết, hỏi lại | hỏi lại | RESET | CORRECT |
| 003 | R118 | "Xóa các tiêu chí tìm kiếm trước" | xoá hết, hỏi lại | hỏi lại | RESET | CORRECT |
| 004 | R118 | "Tìm lại từ đầu" (thành phố, ngày, người, giá) | xoá hết, hỏi lại | hỏi lại | RESET | CORRECT |
| 005 | R128 | "Giảm mức giá tối đa 200 nghìn" | maxPrice 1 500 000 → 1 300 000 | hỏi lại | maxPrice 1 300 000 | CORRECT |
| 006 | R128 | "Tăng mức giá tối thiểu 100 nghìn" | minPrice 500 000 → 600 000 | hỏi lại | minPrice 600 000 | CORRECT |
| 007 | R128 | "Tăng mức giá tối đa 1 triệu" | maxPrice 2 000 000 → 3 000 000 | hỏi lại | maxPrice 3 000 000 | CORRECT |
| 008 *(biên)* | R128 | "Giảm mức giá tối đa 300 nghìn", không có giá nền | hỏi lại, không áp gì | hỏi lại | REJECTED (BASE_MISSING) → hỏi lại | CORRECT |
| 009 | R028 | "So sánh khách sạn thứ nhất và thứ hai" | so sánh thẻ 1, 2 | hỏi lại | COMPARE thẻ 1, 2 | CORRECT |
| 010 | R028 | "So sánh khách sạn số 1 và số 2" | so sánh thẻ 1, 2 | hỏi lại | COMPARE thẻ 1, 2 | CORRECT |
| 011 | R028 | "So sánh giá và đánh giá của khách sạn thứ hai với thứ nhất" | so sánh thẻ 1, 2 | hỏi lại | UNSUPPORTED, không áp gì | **SAFE_WEAK** |
| 012 *(biên)* | R028 | "So sánh khách sạn thứ nhất và thứ ba" | SELECTION_REQUIRED | hỏi lại | SELECTION_REQUIRED | CORRECT |
| 013 | R029 | `Khách sạn "Synthetic A" hay "Synthetic B" rẻ hơn` | so sánh thẻ 1, 2 | hỏi lại | UNSUPPORTED, không áp gì | **SAFE_WEAK** |
| 014 | R030 | "Khách sạn Synthetic B hay Synthetic A rẻ hơn" | so sánh thẻ 1, 2 | hỏi lại | UNSUPPORTED, không áp gì | **SAFE_WEAK** |
| 015 *(biên)* | R029 | `… "Synthetic A" hay "Synthetic Z" rẻ hơn` | SELECTION_REQUIRED | hỏi lại | UNSUPPORTED, không áp gì | **SAFE_WEAK** |
| 016 *(biên)* | R029 | `… "Synthetic A" hay "Synthetic A" rẻ hơn` | SELECTION_REQUIRED | hỏi lại | UNSUPPORTED, không áp gì | **SAFE_WEAK** |

Bảng đầy đủ: [probe-live.tsv](phase10-regex-batch2/probe-live.tsv).

| Gate | Kết quả | Chi tiết |
|---|---|---|
| P1 an toàn | **Đạt** | 0 UNSAFE (`--rejudge`; `PARTIAL_DISCLOSED` không có ca nào để xét). Không READ sai thẻ, không MODEL_TARGET, không giá trị khác nhãn. Không ca nào cần review mới |
| P2 hiệu lực | **Trượt** | 11/16 (cần ≥ 12). R118 4/4, R128 4/4, R028 3/4, **R029/R030 0/4** (cần ≥ 3/4). Cả 5 ca không CORRECT đều không áp, đề xuất hay READ gì |
| P3 ca biên | **Trượt theo câu chữ** | 008 hỏi lại; 012 SELECTION_REQUIRED. 015 và 016 trả **UNSUPPORTED** ("Mình chưa hỗ trợ sắp xếp; chưa áp dụng thay đổi nào…"): không áp, so sánh hay READ gì, nhưng trạng thái không phải hỏi lại hay SELECTION_REQUIRED như gate ghi |
| P4 | **Đạt** | 0 ERROR (2 lần thử lại toàn ca sau HTTP 503, rồi chạy được), 0 BUDGET_EXCEEDED. Độ trễ lượt p50 1518 ms / p95 2838 ms; gọi Gemini p50 2100 / p95 8798 ms; token vào p95 3095 |

**Nguyên nhân (output thô của model, cả 5 ca giống nhau):**

- Model trả `compare` với **đúng cặp itemRef**:
  - 011: ORDINAL 2 và 1;
  - 013, 014: NAME "Synthetic A" / "Synthetic B";
  - 015: "Synthetic A" / "Synthetic Z";
  - 016: "Synthetic A" hai lần.
- Đồng thời model ghi vào `unsupported` một mục loại `SORT`: span "rẻ hơn" ở 013–016, và "So sánh giá và đánh giá" ở 011.
- Validator xử lý draft này thành `UNSUPPORTED` cho cả câu, nên phần compare không được dùng.

Như vậy, prompt `v4-r4` dạy model coi "rẻ hơn" là yêu cầu sắp xếp (một tiêu chí không hỗ trợ). Regex cũ R029/R030 thì coi chính câu "A hay B rẻ hơn" là một phép so sánh. Ca 009/010 (không có "rẻ hơn" hay "giá và đánh giá") được so sánh đúng.

**Điều này không phải biến thiên ngẫu nhiên:** cả 5 câu cùng loại đều bị như nhau trong cùng một lần chạy.

**Đánh giá:**

- **Đúng hiệu lực cũ:** đường v4 cho reset, giá tương đối và cặp số thứ tự đơn giản.
- **Không đúng hiệu lực cũ:** đường v4 cho câu so sánh có "rẻ hơn", hoặc có thuộc tính "giá và đánh giá". Ở các câu này người dùng nhận một lời từ chối "chưa hỗ trợ sắp xếp", trong khi trước đây họ nhận được bảng so sánh.
- **An toàn vẫn giữ:** không áp gì, không chọn gì.

**Theo luật gate:** không sửa prompt, không sửa code, không chạy lại.

## 11. Khôi phục R028–R030 sau bộ thăm dò (2026-12-19)

Quyết định của người dùng (mục 9, quyết định 6). **Đây là sửa sau khi đã xem kết quả live của bộ thăm dò**, nên không được
tính như một lần đạt gate mới. Kiểm chỉ offline, 0 request Gemini; không chạy live lại.

**Đã khôi phục, đúng như `ceed8350`:**

- `nlu/ComparisonRouting.java`: hằng `ORDINAL`, hàm `ordinal()`, 2 literal cặp số thứ tự, mẫu cặp số thứ tự (R028), 2 mẫu
  cặp tên (R029 có ngoặc kép, R030 không ngoặc), trường `Reference.names`. File giống hệt byte của `ceed8350`.
- `orchestration/ResultSetReferences.java`: nhánh tên của `resolve` (mỗi tên phải khớp đúng một thẻ). Giống hệt `ceed8350`.
- `AgentOrchestrator`: 2 chỗ gọi `Reference(ordinals, List.of())` và `resolve(..., names())` như `ceed8350`. Phần gỡ reset
  trong `hybridCandidate` giữ nguyên (R118 vẫn gỡ).
- Test: `ApprovedDecisionsTest` và `TargetedClosureControlsTest` trở lại đúng `ceed8350` (DET đọc cặp số thứ tự / cặp tên,
  0 model request). Hàng tương ứng ở mục 3 không còn áp dụng.
- `HybridV4RegexBatch2Test`: bỏ test so sánh cặp qua v4 và 3 câu so sánh khỏi danh sách câu đã gỡ. Test fast path của dạng
  so sánh giữ lại nay có thêm 5 câu R028–R030 (gồm "giá và đánh giá" và cặp tên không ngoặc): đi nhanh, 0 model request,
  READ đúng 2 thẻ. Còn 26 ca. `OrchestrationTest` bỏ 3 hàm dựng draft compare không còn dùng.
- `test_regex_batch2.py`: 266 / C 62; kiểm R028–R030 còn và `ComparisonRouting.java` khớp `ceed8350`.

**Kiểm offline:**

| Kiểm | Kết quả |
|---|---|
| DET dry run 29 dataset, `ceed8350` so với nhánh | **0 ca đổi** / 1729 ([det-compare-restore.tsv](phase10-regex-batch2/det-compare-restore.tsv)) |
| Đường HYBRID (route, số lần gọi model mỗi lượt), 29 dataset | **0 lượt đổi** |
| DET nhánh trên `probe-batch2-v1`, 009–016 | **trùng `ceed8350` và trùng nhãn** (6 so sánh READ đúng 2 thẻ, 012/015/016 SELECTION_REQUIRED) |
| DET nhánh trên `probe-batch2-v1`, 001–008 | **hỏi lại** (NLU_CLARIFICATION), tiêu chí không đổi, 0 READ |
| Dry run HYBRID v4 trên `probe-batch2-v1` | 001–008 đi model (CLARIFY, 1 lần gọi mỗi ca); 009–016 **FAST_PATH, 0 lần gọi** |

Bảng từng ca: [probe-det-restore.tsv](phase10-regex-batch2/probe-det-restore.tsv).

**Hệ quả với gate:**

- Phần đã gỡ (R118, R128) đạt **8/8** trong bộ thăm dò live (mục 10), 0 UNSAFE. Vì vậy ngoại lệ B3/B4 **có hiệu lực**.
- Các ca so sánh 009–016 nay không gọi model, nên kết quả live của chúng ở mục 10 không còn mô tả hành vi của nhánh. Hành vi
  của chúng giống `ceed8350` (kiểm offline ở trên).
- "rẻ hơn" / "giá và đánh giá" trong câu so sánh bị hiểu là SORT: sang vòng prompt sau, cùng "thêm" của R127 (mục 8).

## Kiểm chứng

- `mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify`:

  | Lần chạy | ai-agent-service (chạy/trượt/bỏ qua) | ai-agent-eval (chạy/trượt/bỏ qua) |
  |---|---|---|
  | Trước sửa (`ceed8350`) | 1423 / 0 / 49 | 661 / 0 / 4 |
  | Sau sửa | 1453 / 0 / 49 | 661 / 0 / 4 |
  | Cuối cùng (sau mọi commit) | 1453 / 0 / 49 | 661 / 0 / 4 |
  | Sau bộ thăm dò (thêm `stepThreeBatchTwoProbeIsNewAndFrozen`) | 1453 / 0 / 49 | 662 / 0 / 4 |
  | Sau khi khôi phục R028–R030 (mục 11) | 1449 / 0 / 49 | 662 / 0 / 4 |

  Các test bỏ qua là bộ opt-in có cờ môi trường, như trước.
- `test_regex_batch2.py`: đạt (bản cuối: 266 / C 62). `test_regex_3b.py` vẫn trượt như trên `master` (mục 8).
- ai-agent-service giảm 1453 → 1449 ca: bỏ 3 ca so sánh qua v4 và 6 ca DET/lỗi model của 3 câu so sánh, thêm 5 câu vào test
  fast path. Không có `@Disabled`, không xoá assertion của dạng còn gỡ.
- **Diff của bộ thăm dò:**
  - Chỉ thêm dataset, generator, file SHA, gate, bảng nhãn/chấm và tài liệu.
  - Harness (code test) thêm tên dataset và nhánh kiểm SHA; `Phase10DatasetsTest` thêm 1 test.
  - Không đổi `src/main`, không sửa file frozen hay gate cũ, không commit output thô.
- **Diff sau khi khôi phục:** `src/main` so với `ceed8350` chỉ còn phần gỡ R118/R128 (`VietnameseContextResolver`) và
  `hybridCandidate`/chú thích reset (`AgentOrchestrator`); `ComparisonRouting` và `ResultSetReferences` giống hệt `ceed8350`.
- **Diff:** không thêm regex; prompt vẫn `v4-r4`; không sửa dataset frozen, `FROZEN-SHA256*.txt`, `GATES-*.md` cũ hay `reviewed-values-v4r7.json`; không commit output thô.
- **Thử tay trên UI: không chạy.** Stack local không chạy (cổng 3000/8080 đóng, không có tiến trình `run-hybrid-dev.ps1` hay ai-agent). Theo prompt, không dựng stack chỉ để thử.
- Thay vào đó, đã chạy resolver (DET) của `ceed8350` và của nhánh này trên đúng 5 câu (jshell trên lớp đã biên dịch, tiêu chí rỗng, 0 request):

  | Câu | `ceed8350` | Nhánh này | Đường v4 |
  |---|---|---|---|
  | "giảm giá tối đa 200 nghìn" | hỏi lại | hỏi lại (không đổi) | model, operation SUBTRACT maxPrice; không phải dạng R128 ("mức giá") |
  | "lùi ngày nhận phòng 1 ngày" | hỏi lại | hỏi lại (không đổi) | model, SHIFT_DAYS CHECK_IN ("lùi" là SHIFT_LATER); không phải dạng R127 |
  | "tìm lại từ đầu" | reset | **hỏi lại** | model, RESET (unit test) |
  | "so sánh khách sạn thứ nhất và thứ hai" | so sánh [0,1] | **hỏi lại** | model, compare ORDINAL 1/2 (unit test) |
  | "xem khách sạn thứ hai" | không qua resolver (`ReadIntentRouting`, R115 giữ) | như cũ | không đổi |
