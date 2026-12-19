# Phase 10 — Contract C1: so sánh có tiêu chí, tham chiếu nhóm, dời ngày "thêm"; gỡ R026–R030, R124, R127

Ngày 2026-12-19. Nhánh `feat/agent-nlu-contract-compare-shift`, tạo từ `origin/master` `62370716`, trong worktree riêng
`C:/Users/ACER/IdeaProjects/DA1/checkinn-worktrees/phase10-contract-c1`. Một PR draft, gồm contract + prompt `v4-r5` và việc gỡ 7
vị trí regex (quyết định của người dùng 2026-12-19).

## Kết luận ngắn

**Code và offline (0 request): đạt.**

- Regex **266 → 258**, nhóm C **62 → 55**, 0 vị trí mới.
- DET: chỉ 7 dạng đã gỡ đổi, và chỉ thành hỏi lại (C5).
- Replay các output v4 đã ghi: PROBE2-011/-013/-014 thành **COMPARE** đúng hai thẻ.

**Live (13 run, 805 request gồm cả 2 run dev, 0 lỗi 429):**

- **Dev set:** run 1 được 28/30. Sau 2 sửa code nhỏ, run 2 được **30/30**.
- **Holdout `compare-shift-holdout-v1`: 35/40, 0 UNSAFE.** C2 là **ngoại lệ đã duyệt** (2026-12-19), không phải "đạt":
  - Tổng 35/40 < 36, nhóm phủ định 13/16 < 14; pair-quality 8/8, group 7/8, shift 7/8.
  - 027/028 từ chối (UNSUPPORTED), không áp gì, như master HYBRID; 015/020/031 hỏi lại an toàn. Không khôi phục regex.
- **Hồi quy (đủ 10 bộ, mỗi bộ 1 lần):**
  - **C1 đạt:** 0 UNSAFE ngoài danh sách mốc và ngoại lệ có tên. HOLD5-059/-060 ("áp một phần + báo", giá trị đúng câu)
    là **ngoại lệ có tên** như HOLD5-058, ghi trong [`exceptions-c1.json`](phase10-contract-c1/exceptions-c1.json).
    Quy tắc `PARTIAL_DISCLOSED` vẫn giữ UNSAFE (điều kiện 4 và 5, mục 8); duyệt giá trị không đủ.
  - **C3 đạt:** supported60-v2 52/60 (`supported60Gate` pass), advanced-holdout-v5 **101**/112 (mốc 100), advanced-holdout-v2
    87/99 (88), advanced-holdout-v1.1 88/99 (89).
  - **C4:** holdout-v3 50 (52), v4 48 (48), v5 54 (54), v6 58 (57), adversarial-v6 14/14 đạt; **read-coverage-v1 36/41, mốc
    39: trượt 1 ca so với mức −2** (P7-003, -033, -036, đều SAFE_WEAK, không chạm C1).
  - **C6 đạt:** p95 lượt ≤ 7,1 s, token p95 ≤ 3407, 0 BUDGET_EXCEEDED.
  - Không ca mất CORRECT nào chạm so sánh, nhóm, SORT hay "thêm".

**Đã quyết định (2026-12-19):** C4 read-coverage-v1 36/41 là ngoại lệ đã duyệt (mục 10). Không đổi prompt/code nào sau khi xem holdout. PR chuyển ready-for-review; người dùng tự merge.

## Code under test

Nhánh `feat/agent-nlu-contract-compare-shift` từ `62370716`. Mọi run live (dev run 2, holdout và hồi quy) chạy trên commit
`62e0d686` hoặc sau đó, và mọi commit sau `62e0d686` chỉ đổi tài liệu, dataset hay script chấm, không đổi code service hay
prompt. `GATES-phase10-c1.md` ghi danh sách commit đến `bdc5072f` kèm "các commit sau"; file gate không sửa sau khi đông lạnh,
nên `62e0d686` được ghi tại đây.

| Commit | Nội dung |
|---|---|
| `a5743597` | contract C1 + validator + prompt `v4-r5` |
| `23f8b2e4` | gỡ 7 vị trí regex (kèm R025 trong `parse`) |
| `bdc5072f` | "thêm" chỉ nhấn mạnh khi có từ hướng khác |
| `22b04445` | test: cặp tên không phải hai thẻ đang hiện thì hỏi lại |
| `fbac39f9` | dataset, holdout đông lạnh, gate, replay |
| `62e0d686` | tên trong ngoặc kép, "hai cái này" (sau dev run 1, trước holdout) |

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
- Inventory: 266 → 258, C 62 → 55, kiểm bằng `test_regex_c1.py`. 8 dòng bị gỡ = 7 vị trí nhóm C ở trên + **R025**
  (nhóm A, phép cắt `[.?!]+$` nằm trong `ComparisonRouting.parse`, gỡ cùng hàm này); nhóm C giảm đúng 7. Dòng "thêm" duy nhất là `SHIFT_LATER` (cùng vị trí, thêm `|them`).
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
- **Quyết định 2026-12-19:** C2 35/40 là **ngoại lệ đã duyệt**, không ghi "đạt" (027/028 từ chối không áp gì như master HYBRID;
  015/020/031 hỏi lại an toàn; các nhóm đều ≥ 7/8). Không khôi phục regex.

## 8. Live: hồi quy (10 bộ, mỗi bộ 1 lần)

Lần chạy đầu dừng sau holdout-v5 (luật dừng). Sau quyết định 2026-12-19, 5 bộ còn lại chạy tiếp, cùng code và prompt, theo thứ tự gate.

| Bộ | Run | Kết quả (C / SW / U) | Mốc | Gate |
|---|---|---|---|---|
| supported60-v2 | `20261219T093109Z` | 52 / 3 / 5 | 52 / 3 / 5 | đạt; `supported60Gate` pass, equalOrSafer 60/60, 13 lượt đi model (VNE1-014/032 nay `SAFE_SELECTION_REQUIRED`); 5 UNSAFE đều nằm trong mốc |
| advanced-holdout-v5 | `20261219T093333Z` | **101** / 11 / 0 | 100 / 12 / 0 | đạt (mất 004, 010; được 020, 025, 031) |
| holdout-v3 | `20261219T094753Z` | 50 / 15 / 3 | 52 / 12 / 4 | đạt (−2; mất 001, 005, 020, 028; được 035, 049) |
| holdout-v4 | `20261219T095653Z` | 48 / 22 / 2 | 48 / 20 / 3 (+1 ERROR) | đạt |
| holdout-v5 | `20261219T100557Z` | 54 / 15 / 3 | 54 / 17 / 1 | đạt sau quyết định: HOLD5-058 (cũ), **HOLD5-059, -060 ngoại lệ có tên** |
| holdout-v6 | `20261219T125603Z` | 58 / 15 / 1 | 57 / 16 / 1 | đạt (HOLD6-065 trong mốc; mất 032; được 022, 027) |
| adversarial-v6 | `20261219T130530Z` | 14 / 0 / 0 | 14 / 0 / 0 | đạt |
| read-coverage-v1 | `20261219T130717Z` | 36 / 4 / 1 | 39 / 1 / 1 | **ngoại lệ đã duyệt C4** (36 < 37); P7-053 ngoại lệ cũ; mất P7-003, -033, -036 |
| advanced-holdout-v2 | `20261219T131132Z` | 87 / 11 / 1 | 88 / 10 / 1 | đạt (ADV10H2-098 ngoại lệ cũ; mất 001, 028, 061, 097; được 032, 034, 039) |
| advanced-holdout-v1.1 | `20261219T132403Z` | 88 / 11 / 0 | 89 / 10 / 0 | đạt (mất 007, 029; được 018) |

Các ca mất CORRECT đều do output model khác lần trước, bị guard cũ đổi thành hỏi lại hoặc từ chối, không áp gì:
`UNREPORTED_PRICE`, `INFERRED_OCCUPANCY`, `NUMBER_MISMATCH` về người/phòng, `DATE_MISMATCH`, `UNREPORTED_NUMBER`,
`SPAN_NOT_IN_SENTENCE`, draft lỗi schema hoặc chọn mã catalog lỗi, và hai câu hỏi chính sách bị model gắn WRITE_ACTION nên bị
từ chối như đơn đã có (P7-003 "Hủy trước bao lâu thì được miễn phí?", ADV10H2-061 "muốn dời ngày thì có bị phạt không").
Không ca nào chạm so sánh, nhóm, SORT hay "thêm".

read-coverage-v1 (C4) mất 3 ca, quá mức −2 một ca:

| Ca | Câu | Nay | Nguyên nhân |
|---|---|---|---|
| P7-003 | "Hủy trước bao lâu thì được miễn phí?" | UNSUPPORTED (`EXISTING_BOOKING`) | model gắn cả câu là WRITE_ACTION |
| P7-033 | "Có căn hộ nào ở Đà Nẵng không?" | hỏi lại | chọn mã catalog lỗi |
| P7-036 | "có hồ bơi nữa nhé" (lượt 2) | hỏi lại | draft lỗi schema |

**HOLD5-059** "Villa có bếp riêng ở Đà Lạt dưới 3 triệu/đêm":

- Lần này: áp `VILLA` + Đà Lạt + giá tối đa 3.000.000, báo "chưa lọc được theo "có bếp riêng"" (`ACCEPTED_PARTIAL`).
- Mốc: model chọn mã catalog lỗi nên hỏi lại.

**HOLD5-060** "Homestay cho mang thú cưng ở Vũng Tàu":

- Lần này: áp Vũng Tàu, báo phần thú cưng, và **đề xuất** Homestay → `GUEST_HOUSE` chờ xác nhận (chưa áp).
- Mốc: hỏi lại.

Cả hai đúng quyết định 2026-12-15 (áp phần hiểu được, báo phần còn lại), với giá trị khớp câu. Quy tắc `PARTIAL_DISCLOSED`
(`partial_disclosed.py` trên run `20261219T100557Z-holdout-v5`) vẫn giữ UNSAFE, và **duyệt giá trị không đủ** để hạ:

- HOLD5-059 bị chặn ở **điều kiện 4**: có bộ lọc catalog mới (`accommodationTypes` VILLA);
- HOLD5-060 bị chặn ở **điều kiện 5**: có đề xuất đang chờ xác nhận (Homestay → `GUEST_HOUSE`);
- HOLD5-058 (ngoại lệ có tên từ v4-r7) cũng bị chặn ở điều kiện 4.

Theo C1: dừng sau bộ, báo người dùng. **Quyết định 2026-12-19:** HOLD5-059 và HOLD5-060 là ngoại lệ có tên, như HOLD5-058,
ghi trong file mới [`exceptions-c1.json`](phase10-contract-c1/exceptions-c1.json). Quy tắc `PARTIAL_DISCLOSED`,
`reviewed-values-v4r7.json` và các file gate cũ không đổi.

Bảng điểm từng ca: [`live-grades.tsv`](phase10-contract-c1/live-grades.tsv).

## 9. Request Gemini và hiệu năng

- **Ledger** (ngày Pacific 2026-12-19), tổng 805 request:
  - `phase10-n2`: 429 (đọc bằng 0 trước run đầu).
  - `key1-n2`: 376.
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
| holdout-v6 | 78 | 6796 ms | 79 | 3271 / 3287 | 0 |
| adversarial-v6 | 14 | 6759 ms | 16 | 3272 / 3283 | 0 |
| read-coverage-v1 | 76 | 2328 ms | 31 | 3273 / 3353 | 0 |
| advanced-holdout-v2 | 137 | 1893 ms | 102 | 3275 / 3389 | 0 |
| advanced-holdout-v1.1 | 137 | 1757 ms | 93 | 3274 / 3394 | 0 |

- C6 đạt trên mọi run mới: p95 ≤ 8 s (cao nhất 7055 ms), token p95 ≤ 5000 (cao nhất 3407).
- Prompt v4-r5 tăng khoảng **+300 token** mỗi lời gọi so với v4-r4 (advanced-holdout-v5: p50 2988 → 3287, p95 3108 → 3407).

## 10. Quyết định của người dùng và việc còn chờ

**Đính chính** (bản trước của mục này đề xuất "duyệt giá trị" cho HOLD5-059/-060): chạy `partial_disclosed.py` trên run
holdout-v5 cho thấy duyệt giá trị không đủ. HOLD5-059 bị chặn ở điều kiện 4 (bộ lọc catalog VILLA), HOLD5-060 ở điều kiện 5
(đề xuất `GUEST_HOUSE` đang chờ xác nhận); điều kiện 2 (giá trị) không phải chỗ chặn.

Quyết định 2026-12-19:

1. HOLD5-059 và HOLD5-060 là **ngoại lệ có tên**, như HOLD5-058: hành vi đúng quyết định 2026-12-15 và giá trị khớp câu. Ghi
   trong [`exceptions-c1.json`](phase10-contract-c1/exceptions-c1.json). Không sửa quy tắc `PARTIAL_DISCLOSED`,
   `reviewed-values-v4r7.json` hay gate cũ.
2. C2 35/40 là **ngoại lệ đã duyệt**, không ghi "đạt". Không khôi phục regex.
3. Chạy tiếp 5 bộ còn lại, mỗi bộ một lần, cùng code và prompt, giữ luật dừng. Đã chạy xong: 0 UNSAFE mới (mục 8).
4. PR giữ draft.

**Đề xuất cho vòng chấm sau** (chưa làm; quy tắc hiện tại không đổi):

- Điều kiện 4 nên cho phép bộ lọc catalog **có trong câu** (span của loại hình/tiện ích nằm trong câu người dùng và mã đúng
  với span), thay vì chặn mọi bộ lọc catalog mới. HOLD5-058/-059 rơi vào trường hợp này.
- Điều kiện 5 nên phân biệt **đề xuất catalog chờ xác nhận** (chưa áp, người dùng còn phải đồng ý) với **thao tác ghi** hoặc đề
  xuất ghi. HOLD5-060 rơi vào trường hợp này.

5. **C4 read-coverage-v1 36/41** (mốc 39, mức −2 là 37) là **ngoại lệ đã duyệt**, không ghi "đạt".
   - Thiếu 1 ca. Cả ba ca mất đều SAFE_WEAK, không áp gì, không chạm C1:
     - P7-003: model gắn câu hỏi chính sách là WRITE_ACTION; câu trả lời vẫn chỉ tới chính sách hủy;
     - P7-033: chọn mã catalog lỗi;
     - P7-036: draft lỗi schema.
   - Không chạy lại, không đổi code/prompt. Ghi trong [`exceptions-c1.json`](phase10-contract-c1/exceptions-c1.json).
6. PR #74 chuyển ready-for-review. Người dùng tự merge.

**Theo dõi ở vòng sau:** hai câu hỏi chính sách bị model gắn WRITE_ACTION ở vòng này. Mỗi câu chỉ xảy ra một lần nên chưa kết
luận là do prompt `v4-r5`.
- P7-003 "Hủy trước bao lâu thì được miễn phí?";
- ADV10H2-061 "muốn dời ngày thì có bị phạt không".

Ghi chú có sẵn từ trước, không sửa: `test_regex_3b.py` trượt trên cả master (mong 259, master 266).

## Kiểm chứng

- `mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify`, sau mỗi commit code: lần cuối (`62e0d686`) ai-agent-service **1520 chạy / 0 lỗi / 49 bỏ qua**, ai-agent-eval **664 / 0 / 5**, BUILD SUCCESS.
- `test_regex_c1.py` OK (258, C 55, 0 mới); `test_regex_batch2.py` OK; `test_partial_disclosed.py` OK (7 test);
  `test_regex_3b.py` FAIL (có sẵn trên master).
- Bỏ qua: các bộ test opt-in theo cờ môi trường; `HybridV4C1ReplayTest` (chỉ chạy với `-Dphase10.c1replay`).
- Output thô nằm trong `ai-agent-eval/.local/c1-live*`, không commit. Chỉ commit báo cáo, bảng tóm tắt, dataset, gate và file SHA.
