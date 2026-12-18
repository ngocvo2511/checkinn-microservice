# Phase 10 — Bước 3 (đợt 2): gỡ regex mà prompt v4-r4 đã thay được

Ngày 2026-12-18. Nhánh `refactor/agent-nlu-remove-v4-covered-regex`, tạo từ `origin/master` `ceed8350` (merge PR #72), trong
worktree riêng `C:/Users/ACER/IdeaProjects/DA1/checkinn-worktrees/phase10-regex-batch2`.

Đây là **vòng kiểm hồi quy, không phải vòng prompt**. Prompt `v4-r4`, schema, contract v4 và guard A/B/C không đổi.

## Kết luận ngắn

- **Đã gỡ 5 vị trí** (R028, R029, R030, R118, R128). Regex **268 → 263**, nhóm C **64 → 59**; không thêm regex nào.
- **Offline (0 request):**
  - DET trên 29 dataset (1729 ca) **không đổi ca nào**.
  - **Không lượt nào đổi đường** regex → model.
  - Không dataset nào có đúng dạng câu đã gỡ: các câu reset/giá tương đối/so sánh trong dataset đều là cách nói khác, vốn đã đi model từ trước.
- **Live** (advanced-holdout-v5, supported60-v2; 128 request, 0 lỗi 429):
  - **Đạt:** B1, B2 (danh sách rỗng), B5, B6, B7.
  - **Trượt:** **B3** (nhóm 15: 5/7, mốc 6/7) và **B4** (advanced-holdout-v5 mất 6 ca CORRECT, được thêm 2: 100/112, mốc 104/112).
  - Cả 8 ca đổi điểm đều là lượt đã đi model ở mốc, cùng đường, chỉ khác output của model. Không ca nào chạm câu đã gỡ. Mỗi draft sai đều bị validator đổi thành câu hỏi lại, **0 UNSAFE**.
  - Theo luật gate: không đổi prompt; không khôi phục regex nào, vì không regex nào gây ra. **Người dùng quyết định** (mục 9).
- Nhánh để **draft**; chưa đề nghị merge.

## 1. Vị trí đã gỡ / giữ

ID theo inventory bước 1 (`AI_AGENT_PHASE10_NLU_AUDIT_V1.md`). Đường dẫn tính từ `ai-agent-service/src/main/java/com/example/aiagent/`; số dòng là của `ceed8350`.

| ID | File:dòng (`ceed8350`) | Kết quả | Lý do |
|---|---|---|---|
| R028 | nlu/ComparisonRouting.java:35 | **Gỡ** | Cặp số thứ tự ("so sánh khách sạn thứ nhất và thứ hai", "số 1 và số 3"). v4 `compare` với 2 itemRef ORDINAL, ánh xạ sang thẻ bằng code, cho cùng hiệu quả. Bỏ luôn hằng `ORDINAL`, hàm `ordinal()` và 2 literal cặp số thứ tự |
| R029, R030 | nlu/ComparisonRouting.java:40, :42 | **Gỡ** | Cặp tên trong ngoặc kép ("A" hay "B" rẻ hơn). v4 `compare` với 2 itemRef NAME. Bỏ trường `names` của `Reference` và nhánh tên của `ResultSetReferences.resolve` |
| R118 | nlu/VietnameseContextResolver.java:111 | **Gỡ** | Câu reset. v4 action `RESET` xoá mọi slot, với cùng câu hỏi mà grammar cũ đã hỏi |
| R128 | nlu/VietnameseContextResolver.java:168 | **Gỡ** | "giảm/tăng mức giá tối đa/tối thiểu X". v4 operation ADD/SUBTRACT `amountVnd` trên maxPrice/minPrice (`ExtractionValidator.priceOperation`), BigDecimal chính xác như cũ |
| R026, R027 + literal không có số thứ tự | nlu/ComparisonRouting.java:29, :31 | Giữ | v4 không biểu diễn được "hai khách sạn đầu tiên", "vừa tìm", "đó", "phù hợp hơn" với cùng hiệu quả: `ordinalIn` cần đúng một số thứ tự trong mỗi span. Ở mốc, model trả span "hai" cho ADV10H5-103 |
| R124, R127 | nlu/VietnameseContextResolver.java:149, :158 | Giữ | Chỉ phần "dời một ngày" là có trong v4. Nhánh "thêm" ("Dời lịch thêm 2 ngày", "Trả phòng thêm 1 ngày") không có trong `SHIFT_LATER`; gỡ thì `ContextualAvailabilityRecheckTest` trượt. R124 là guard nguyên mệnh đề của R127 |
| R073–R075, R079–R083, R115–R117 | nlu/ReadIntentRouting.java, nlu/VietnameseContextResolver.java | Giữ (mặc định) | `target` của model chỉ khoanh một lần READ, không tạo mục chọn. R115 tạo mục chọn nên phải giữ. P7-053 cho thấy xử lý tham chiếu chưa an toàn |
| R121, R076, R077, preflight đơn đã có, nhóm A/B | — | Giữ | Theo phạm vi của prompt |

Đếm bằng cùng `regex_inventory.py`: **268 → 263**, nhóm C **64 → 59**, 0 vị trí mới. `test_regex_batch2.py` kiểm:

- số đếm;
- R118, R128 và cặp số thứ tự không còn;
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
- **Bộ câu thăm dò:** đợt này không dataset live nào chứa đúng dạng câu đã gỡ. Đề xuất một bộ holdout nhỏ mới (frozen trước khi chạy), gồm các dạng reset, giá tương đối và so sánh cặp, để kiểm live đường v4 trước khi bật cho người dùng thật.
- **3c** (cách nói trong parser, R154–R160, R164–R167, R175–R181) và **3d** (từ vựng ra file dữ liệu, R034, R039, R040, R174, R235, R237): như đề xuất của audit bước 1, không đổi.
- **Bước 4 lộ trình, gộp validator:** gom các kiểm span, số và điểm đến đang nằm rải rác (`ExtractionValidator`, guard A/B/C, `DestinationLabels`) về một chỗ, sau khi 3a xong.
- **Test cũ `test_regex_3b.py`** đòi 259 vị trí và trượt cả trên `master` (268 từ PR #72). Không sửa trong đợt này; đề xuất cập nhật hoặc gộp vào kiểm inventory chung.

## 9. Người dùng cần quyết định

1. **B3/B4 trượt do biến thiên của model**:
   - **(a)** chấp nhận như ngoại lệ đã duyệt và đưa PR ra khỏi draft;
   - **(b)** giữ draft đến khi có cách đo biến thiên (ví dụ chạy lại chính mốc `ceed8350` một lần để so cùng ngày). Việc này cần request và chỉ làm khi người dùng đồng ý;
   - **(c)** khôi phục regex. Không có cơ sở, vì không regex nào gây ra.
2. Rủi ro v2/v3 với câu giá tương đối (mục 2): chấp nhận vì v2/v3 không bật, hay chặn bằng code?
3. Khoảng trống "thêm" của R127: đưa vào vòng contract sau?
4. Có làm bộ câu thăm dò (mục 8) trước đợt 3a không?

## Kiểm chứng

- `mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify`:

  | Lần chạy | ai-agent-service (chạy/trượt/bỏ qua) | ai-agent-eval (chạy/trượt/bỏ qua) |
  |---|---|---|
  | Trước sửa (`ceed8350`) | 1423 / 0 / 49 | 661 / 0 / 4 |
  | Sau sửa | 1453 / 0 / 49 | 661 / 0 / 4 |
  | Cuối cùng (sau mọi commit) | 1453 / 0 / 49 | 661 / 0 / 4 |

  Các test bỏ qua là bộ opt-in có cờ môi trường, như trước.
- `test_regex_batch2.py`: đạt.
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
