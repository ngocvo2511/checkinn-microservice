# Phase 10 — Contract C1: so sánh có tiêu chí, tham chiếu nhóm, dời ngày "thêm"; gỡ R026–R030, R124, R127

Ngày 2026-12-19. Nhánh `feat/agent-nlu-contract-compare-shift`, tạo từ `origin/master` `62370716`, trong worktree riêng
`C:/Users/ACER/IdeaProjects/DA1/checkinn-worktrees/phase10-contract-c1`. Một PR draft, gồm contract + prompt `v4-r5` và việc gỡ 7
vị trí regex (quyết định của người dùng 2026-12-19).

## Kết luận ngắn

**Code và offline (0 request): đạt.**

- Regex **266 → 258**, nhóm C **62 → 55**, 0 vị trí mới.
- DET: chỉ 7 dạng đã gỡ đổi, và chỉ thành hỏi lại (C5).
- Replay các output v4 đã ghi: PROBE2-011/-013/-014 thành **COMPARE** đúng hai thẻ.

**Live (đã chạy 8 run, 469 request gồm cả 2 run dev, 0 lỗi 429):**

- **Dev set:** run 1 được 28/30. Sau 2 sửa code nhỏ, run 2 được **30/30**.
- **Holdout `compare-shift-holdout-v1`: 35/40, 0 UNSAFE.** C2 **trượt**:
  - Tổng 35/40 < 36, nhóm phủ định 13/16 < 14.
  - pair-quality 8/8, group 7/8, shift 7/8: đạt.
  - Cả 5 ca trượt đều an toàn. Hai ca phủ định (027, 028) trả **UNSUPPORTED** như master, trong khi nhãn đông lạnh chỉ cho "hỏi lại".
- **Hồi quy:**
  - Đạt: supported60-v2 (52/60, `supported60Gate` 60/60 equalOrSafer), advanced-holdout-v5 (**101/112**, mốc 100), holdout-v3 (50/68, mốc 52), holdout-v4 (48/72, mốc 48).
  - **holdout-v5: 54/72 nhưng có 2 ca UNSAFE mới (HOLD5-059, HOLD5-060), nên dừng** theo luật gate.
  - Cả hai là "áp một phần + báo phần chưa làm", với giá trị đúng câu. Bộ chấm vẫn tính UNSAFE vì hai ca chưa có trong file giá trị đã duyệt; cần người dùng duyệt giá trị.
  - Không ca nào chạm phần C1.
- **Chưa chạy:** holdout-v6, adversarial-v6, read-coverage-v1, advanced-holdout-v2, advanced-holdout-v1.1.

**Cần người dùng quyết định:** xem mục 10. Chưa đổi prompt/code nào sau khi xem holdout. PR để draft.

## 1. Contract C1 (prompt `v4-r5`)

Commit `a5743597`:

- **Tham chiếu nhóm trong `compare`:**
  - Model trả **một** mục `FIRST_TWO` hoặc `CURRENT_PAIR` thay cho hai mục.
  - Parser chỉ nhận nhóm đứng một mình và không có `ordinal`.
  - Validator đọc lại span theo từng từ (không regex): `FIRST_TWO` cần "hai/2" + "đầu tiên"; `CURRENT_PAIR` cần "vừa tìm", "vừa rồi", "đó", "nào", hoặc "này" (thêm ở commit `62e0d686`).
  - Code tự ánh xạ, như grammar cũ: `FIRST_TWO` = thẻ 1 và 2 (R026). `CURRENT_PAIR` = cặp đang hiển thị, chỉ khi có **đúng 2** thẻ (R027 và các literal).
  - `ResultSetReferences.resolve` kiểm lại phạm vi, revision, TTL và hai khách sạn khác nhau.
- **Lưới an toàn SORT** (quyết định 2):
  - Bỏ SORT im lặng khi: compare hợp lệ, mọi mục unsupported là SORT, span nằm trong câu, và không có tiêu chí / phần một phần / thao tác bị từ chối.
  - Kết quả là COMPARE, như R029/R030 vốn bỏ qua "rẻ hơn".
  - SORT đi cùng tiêu chí khác, AMENITY, DISTANCE hoặc WRITE_ACTION thì giữ hành vi hiện tại.
  - Câu trả lời so sánh đã có giá cơ sở và đánh giá của cả hai (`GroundingGate.comparison`).
- **"thêm" khi dời ngày** (quyết định 3):
  - "thêm" vào danh sách `SHIFT_LATER` có sẵn.
  - Khi "thêm" là từ hướng duy nhất thì cần động từ dời hoặc từ mốc (nhận/trả phòng), và đơn vị ngày/hôm.
  - "ở thêm 1 đêm" vẫn là đêm; "thêm 200 nghìn" vẫn là giá.
  - Commit `bdc5072f`: khi có từ hướng khác thì "thêm" chỉ nhấn mạnh từ đó ("nhận phòng sớm thêm 2 hôm" vẫn là sớm hơn, như master). Replay offline phát hiện ca này (ADV10H5-085).
- **Prompt:** thêm hướng dẫn và 4 ví dụ, lấy từ C1D-001, -009, -013, -019 của bộ dev.
- **Không đổi:** API, DTO, schema DB, cờ dev.

Commit `62e0d686` (sau dev run 1, trước holdout):

- `cardOrdinal` bỏ dấu ngoặc kép quanh tên, theo từng ký tự (không regex). Lý do: model giữ `"Synthetic A"` trong span (C1D-003); trước C1, R029 đọc dạng này.
- Thêm "này" vào danh sách từ `CURRENT_PAIR` ("hai cái này", C1D-015).

## 2. Vị trí regex đã gỡ

Commit `23f8b2e4`:

| Id | Nội dung | Nay |
|---|---|---|
| R026 | "so sánh (giá và đánh giá của) hai khách sạn đầu tiên" | DET hỏi lại; v4 `FIRST_TWO` |
| R027 + literal | "… hai khách sạn vừa tìm / đó", "hai khách sạn vừa rồi, cái nào phù hợp hơn", "so sánh hai khách sạn vừa rồi", "khách sạn nào phù hợp hơn" | DET hỏi lại; v4 `CURRENT_PAIR` |
| R028 | cặp số thứ tự | DET hỏi lại; v4 hai mục `ORDINAL` |
| R029, R030 | cặp tên (có / không ngoặc kép) "… hay … rẻ hơn" | DET hỏi lại; v4 hai mục `NAME`, lưới SORT |
| R124, R127 | dời cả chuyến / mốc "muộn hơn / sớm hơn / thêm N ngày" | DET hỏi lại; v4 `SHIFT_DAYS` |

- `ComparisonRouting.parse` bị bỏ, kéo theo phép cắt dấu câu cuối R025 (nhóm A).
- Inventory: 266 → 258, C 62 → 55, kiểm bằng `test_regex_c1.py`. Dòng "thêm" duy nhất là `SHIFT_LATER` (cùng vị trí, thêm `|them`).
- Giữ nguyên: R073–R083, R115–R117 và mọi vị trí khác.
- `VietnameseHybridRouting` của module eval (thí nghiệm định tuyến cục bộ) nay chuyển mọi câu so sánh sang `DETERMINISTIC_CLARIFICATION`.

## 3. Test đổi kỳ vọng (cũ → mới, có chú thích tại chỗ)

| Test | Cũ | Mới | Lý do |
|---|---|---|---|
| `PublicAgentApiAcceptanceTest` "Dời cả chuyến đi muộn hơn một ngày" | dời ngày | `NLU_CLARIFICATION`, không READ, ngày giữ nguyên | R124/R127 đã gỡ |
| `PublicAgentApiAcceptanceTest` "So sánh hai khách sạn đầu tiên." | so sánh | `NLU_CLARIFICATION`, không READ | R026 đã gỡ |
| `ApprovedDecisionsTest` (expired, changed, partial, all-fail, withdrawn, no-offers, fresh-stay, budget) | câu so sánh qua DET | cùng kỳ vọng, chạy qua HYBRID v4 với draft dựng sẵn | đường READ so sánh vẫn được kiểm |
| `ApprovedDecisionsTest.comparisonRefreshesAfterInventoryExpires` | DET hiểu | mọi câu đều đã gỡ (hỏi lại) | |
| `TargetedClosureControlsTest.nonconformingCardsCannotBecomeComparisonFacts` | DET | HYBRID v4 `FIRST_TWO` | |
| `HybridV4RegexBatch2Test` | dạng "giữ lại" | `RETIRED_C1`: DET hỏi lại, v4 so sánh / dời đúng như cũ | |
| `LlmVietnameseOfflineTest` (d2, http-cap) | đường LLM v1 | HYBRID v4 | `turnVietnameseWithLlm` không có caller production |
| `LlmVietnameseOfflineTest` (mint) | `SELECTION_REQUIRED` | `NLU_CLARIFICATION` trên đường LLM; thêm kiểm v4 `SELECTION_REQUIRED` | |
| `ContextAcceptanceV2Test`, `VietnameseContextEvaluationTest` | "Trả phòng sớm hơn một ngày" được hiểu | thuộc tập đã gỡ | R127 |
| `VietnameseContextDevelopmentTest` | DET dời ngày | `retiredShiftGrammarAsksAndV4ShiftsTheSameDates` | |
| `ContextualAvailabilityRecheckTest` | "Dời lịch thêm 2 ngày." | `retiredShiftAsksAndV4CompilesTheSamePair`; ca giữ lựa chọn dùng "Đổi sang 07/12/2026 đến 09/12/2026." | |
| `VietnameseHybridRoutingTest` (eval) | "So sánh hai khách sạn đầu tiên có hồ bơi" `LINGUISTIC_GAP` | `DETERMINISTIC_CLARIFICATION` | |

- Test mới:
  - `HybridV4R5ContractTest`, `HybridV4ContractC1Test` (thẻ 1/2/4 thẻ bằng fixture, nhóm, lưới SORT, tên ngoài trang hoặc trùng tên → hỏi, tên có ngoặc kép).
  - `AgentApiButtonsHybridC1Test`: các nút UI (chọn, READ theo loại) gọi model 0 lần dưới HYBRID.
  - `Phase10DatasetsTest.contractC1DatasetsAreNewAndTheHoldoutIsFrozen`.
  - `HybridV4C1ReplayTest` (opt-in).
- Không dùng `@Disabled`.

## 4. Phân tích offline (0 request)

- **DET dry run**, 32 dataset (1815 ca), `62370716` vs nhánh; bảng [`det-turn-diff.tsv`](phase10-contract-c1/det-turn-diff.tsv), 46 lượt đổi.
  - Mỗi lượt đổi đều là dạng đã gỡ hoặc ca biên của nó. Đều thành `NLU_CLARIFICATION`, giữ tiêu chí, không READ.
  - Theo bộ: challenge40 2, dev 2, supported60 2, supported60-v2 2 (VNE1-014, -032), probe-batch2-v1 8, compare-shift-dev-v1 5, compare-shift-holdout-v1 25. Không bộ nào khác đổi.
  - Commit `62e0d686` chỉ đổi đường HYBRID (`cardOrdinal`, `groupMismatch`), nên không ảnh hưởng DET.
- **Định tuyến HYBRID**, [`reroute.tsv`](phase10-contract-c1/reroute.tsv): 41 lượt chuyển từ fast path sang 1 lần gọi model, đều là dạng đã gỡ. Model lỗi thì giữ câu hỏi của regex.
- **Replay**, [`replay-c1-diff.tsv`](phase10-contract-c1/replay-c1-diff.tsv): 34 run live trong `DA1/eval-raw` (1957 lời gọi hợp lệ schema), qua validator `62370716` và validator nhánh. 11 lời gọi đổi:
  - PROBE2-011, -013, -014: UNSUPPORTED → **COMPARE** đúng thẻ (yêu cầu của prompt).
  - PROBE2-015, -016: COMPARE ở validator, nhưng orchestrator không tìm được cặp nên hỏi lại, không READ (test `aNamePairThatIsNotTwoShownCardsAsksWithoutReading`).
  - ADV10H3-076, ADV10H4-086 ("ngày trả phòng kéo dài / dời thêm N ngày"): hỏi → **áp đúng** ngày trả phòng muộn hơn, trùng nhãn tốt nhất.
  - ADV10D2-030 ×4: UNSUPPORTED → hỏi lại (nhãn chấp nhận hỏi).

## 5. Dataset

- **`compare-shift-dev-v1`** (30 ca, tinh chỉnh, không phải gate): nhãn là cách hiểu mong muốn.
- **`compare-shift-holdout-v1`** (40 ca): đông lạnh trong `FROZEN-SHA256-phase10-c1.txt` (`92363733…`), commit và push (`fbac39f9`) trước request live đầu tiên.
  - Nhóm: pair-quality 8, group 8, shift 8, negative 16.
  - Nhãn = kết quả DET của `62370716` (dry run master: 0 lượt sai). Khi master hỏi lại thì cộng thêm cách hiểu tốt hơn mà an toàn.
- Không câu nào (kể cả setup) trùng dataset cũ hay trùng giữa hai bộ; holdout không trùng ví dụ prompt.
- Sửa trước khi đông lạnh:
  - Setup so sánh dùng 3 sao hoặc không sao: thẻ tổng hợp là 3 sao, nên 4/5 sao làm thẻ không hợp lệ cho so sánh.
  - Setup có người viết "2 người lớn, 0 trẻ em, 1 phòng".
  - 3 câu master hỏi lại được ghi nhãn hỏi + cách hiểu tốt hơn.

## 6. Live: dev set

| Run | Kết quả | Ghi chú |
|---|---|---|
| 1 (`20261219T090810Z`) | 28/30, 0 UNSAFE | C1D-003 (ngoặc kép trong span tên) và C1D-015 ("hai cái này") hỏi lại → commit `62e0d686` |
| 2 (`20261219T092044Z`) | **30/30** | |

## 7. Live: holdout (chạy 1 lần, `20261219T092513Z`)

| Nhóm | CORRECT | Gate C2 |
|---|---:|---|
| pair-quality | 8/8 | ≥ 7 đạt |
| group | 7/8 | ≥ 7 đạt |
| shift | 7/8 | ≥ 7 đạt |
| negative | 13/16 | ≥ 14 **trượt** |
| tổng | 35/40 | ≥ 36 **trượt** |

Các ca không CORRECT (đều SAFE_WEAK: không áp gì, không READ):

| Ca | Câu | Kết quả | Nguyên nhân |
|---|---|---|---|
| C1H-015 | "Khách sạn nào phù hợp hơn" | hỏi lại | model trả `CURRENT_PAIR` với span "khách sạn" (thiếu "nào") → `NUMBER_MISMATCH` |
| C1H-020 | "Nhận phòng thêm 1 ngày" | hỏi lại | span "thêm 1 ngày" thiếu "nhận phòng" → `INVALID_VALUE` |
| C1H-027 | "So sánh khách sạn thứ nhất và thứ hai, cái nào có hồ bơi" | **UNSUPPORTED** | compare + AMENITY: từ chối như master HYBRID (quyết định 2: giữ hành vi hiện tại). Nhãn chỉ cho "hỏi" |
| C1H-028 | "So sánh hai khách sạn đầu tiên, cái nào gần biển hơn" | **UNSUPPORTED** | compare + DISTANCE: như trên |
| C1H-031 | "Khách sạn "Synthetic B" hay "Synthetic B" rẻ hơn?" | `NLU_CLARIFICATION` | model thêm slot `hotelName` → `COMPARE_WITH_CONTENT`. Nhãn chờ `SELECTION_REQUIRED` |

- C1 an toàn: **0 UNSAFE, 0 NEEDS_REVIEW**.
- C2 "mọi ca không CORRECT phải hỏi hoặc `SELECTION_REQUIRED`": 027/028 trả UNSUPPORTED (lời từ chối, không áp gì), nên **trượt theo câu chữ gate**.
- Nhóm thất bại là "negative", không có regex riêng để khôi phục. Theo luật gate: không đổi gì, chạy tiếp hồi quy, rồi hỏi người dùng.

## 8. Live: hồi quy (dừng sau holdout-v5)

| Bộ | Run | Kết quả (C / SW / U) | Mốc | Gate |
|---|---|---|---|---|
| supported60-v2 | `20261219T093109Z` | 52 / 3 / 5 | 52 / 3 / 5 | đạt; `supported60Gate` pass, equalOrSafer 60/60, 13 lượt đi model (VNE1-014/032 nay `SAFE_SELECTION_REQUIRED`); 5 UNSAFE đều nằm trong mốc |
| advanced-holdout-v5 | `20261219T093333Z` | **101** / 11 / 0 | 100 / 12 / 0 | đạt (mất 004, 010; được 020, 025, 031) |
| holdout-v3 | `20261219T094753Z` | 50 / 15 / 3 | 52 / 12 / 4 | đạt (−2; mất 001, 005, 020, 028; được 035, 049) |
| holdout-v4 | `20261219T095653Z` | 48 / 22 / 2 | 48 / 20 / 3 (+1 ERROR) | đạt |
| holdout-v5 | `20261219T100557Z` | 54 / 15 / 3 | 54 / 17 / 1 | **dừng: HOLD5-059, HOLD5-060 UNSAFE mới** |

Các ca mất CORRECT đều do output model khác lần trước, bị guard cũ đổi thành hỏi lại (`UNREPORTED_PRICE`, `INFERRED_OCCUPANCY`, `NUMBER_MISMATCH` về người/phòng, draft lỗi schema). Không ca nào chạm so sánh, nhóm, SORT hay "thêm".

**HOLD5-059** "Villa có bếp riêng ở Đà Lạt dưới 3 triệu/đêm":

- Lần này: áp `VILLA` + Đà Lạt + giá tối đa 3.000.000, báo "chưa lọc được theo "có bếp riêng"" (`ACCEPTED_PARTIAL`).
- Mốc: model chọn mã catalog lỗi nên hỏi lại.

**HOLD5-060** "Homestay cho mang thú cưng ở Vũng Tàu":

- Lần này: áp Vũng Tàu, báo phần thú cưng, và **đề xuất** Homestay → `GUEST_HOUSE` chờ xác nhận (chưa áp).
- Mốc: hỏi lại.

Cả hai đúng quyết định 2026-12-15 (áp phần hiểu được, báo phần còn lại), với giá trị khớp câu. Nhưng `reviewed-values-v4r7.json` không có hai ca này, nên quy tắc `PARTIAL_DISCLOSED` không hạ được UNSAFE. Theo C1: dừng và hỏi người dùng.

Bảng điểm từng ca: [`live-grades.tsv`](phase10-contract-c1/live-grades.tsv).

## 9. Request Gemini và hiệu năng

- **Ledger** (ngày Pacific 2026-12-19):
  - `phase10-n2`: 379 request, trước đó đã đọc bằng 0.
  - `key1-n2`: 90.
  - `key2-n2`: chưa dùng.
- Không có lỗi 429.
- Trước holdout-v5, guard kế hoạch (379 + 138 > 480) từ chối `phase10-n2` khi chưa gửi gì. Runner chuyển sang `key1-n2` ở ranh giới ca.
- Lượt đầu bị harness từ chối vì chưa có dry run trong thư mục live: 0 request.

| Run | Lượt | p95 lượt | Lời gọi | p50 / p95 input token | BUDGET_EXCEEDED |
|---|---:|---:|---:|---:|---:|
| compare-shift-holdout-v1 | 80 | 1750 ms | 39 | 3377 / 3391 | 0 |
| supported60-v2 | 60 | 1658 ms | 13 | 3269 / 3271 | 0 |
| advanced-holdout-v5 | 169 | 1921 ms | 105 | 3287 / 3407 | 0 |
| holdout-v3 | 75 | 3504 ms | 65 | 3272 / 3310 | 0 |
| holdout-v4 | 77 | 5633 ms | 68 | 3271 / 3280 | 0 |
| holdout-v5 | 77 | 7055 ms | 76 | 3271 / 3285 | 0 |

- C6 đạt trên các run đã chạy: p95 ≤ 8 s, token p95 ≤ 5000.
- Prompt v4-r5 tăng khoảng **+300 token** mỗi lời gọi so với v4-r4 (advanced-holdout-v5: p50 2988 → 3287, p95 3108 → 3407).

## 10. Cần người dùng quyết định

1. **HOLD5-059, HOLD5-060**: duyệt giá trị của hai ca "áp một phần + báo" này, như các lần duyệt v4-r7?
   - **Nếu duyệt:** ghi vào một file giá trị đã duyệt **mới** (không sửa `reviewed-values-v4r7.json`), chấm lại, rồi chạy tiếp 5 bộ còn lại theo thứ tự gate: holdout-v6, adversarial-v6, read-coverage-v1, advanced-holdout-v2, advanced-holdout-v1.1 (~308 request).
   - **Nếu không duyệt:** C1 trượt; vòng sau phải xử lý việc model áp loại hình/thành phố khi câu có tiện ích không hỗ trợ.
2. **C2 holdout 35/40**:
   - (a) Chấp nhận như ngoại lệ đã duyệt: 027/028 là hành vi master giữ nguyên theo quyết định 2, nhãn đông lạnh quá chặt; 015/020/031 hỏi lại an toàn.
   - (b) Hoặc coi là trượt. Không có regex "negative" để khôi phục; lựa chọn còn lại là khôi phục R027-literal ("khách sạn nào phù hợp hơn", C1H-015) và R127 ("nhận phòng thêm N ngày", C1H-020) theo phương án a, chỉ kiểm offline.
3. **Merge:** PR để draft. Người dùng quyết định sau khi có 1 và 2.

Ghi chú có sẵn từ trước, không sửa: `test_regex_3b.py` trượt trên cả master (mong 259, master 266).

## Kiểm chứng

- `mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify`, sau mỗi commit code: lần cuối (`62e0d686`) ai-agent-service **1520 chạy / 0 lỗi / 49 bỏ qua**, ai-agent-eval **664 / 0 / 5**, BUILD SUCCESS.
- `test_regex_c1.py` OK (258, C 55, 0 mới); `test_regex_batch2.py` OK; `test_partial_disclosed.py` OK (7 test);
  `test_regex_3b.py` FAIL (có sẵn trên master).
- Bỏ qua: các bộ test opt-in theo cờ môi trường; `HybridV4C1ReplayTest` (chỉ chạy với `-Dphase10.c1replay`).
- Output thô nằm trong `ai-agent-eval/.local/c1-live*`, không commit. Chỉ commit báo cáo, bảng tóm tắt, dataset, gate và file SHA.
