# Phase 10 — Bước 4, PR B: vòng prompt v4-r3

Ngày: 2026-12-17 (ngày quota Pacific 2026-12-17). Nhánh `feat/agent-nlu-prompt-v4-r3`, cơ sở `master`.
Trạng thái: **báo cáo tạm**. Đã chạy dev (3 vòng), advanced-holdout-v3 (một lần) và supported60-v2. Phần còn lại của G4
(advanced-holdout-v2, advanced-holdout-v1.1) và toàn bộ G5 **chưa chạy**: quota hôm nay đã dùng gần hết, phải chờ ngày quota
Pacific mới (sau 15:00 giờ VN 2026-12-18).

Kết luận ngắn: **G1, G3, G7 trượt; G4 (phần supported60-v2) trượt theo cách chấm của bước 3b**. G2 và G6 đạt.
**Không đề nghị merge hay bật v4-r3.**

Ghi chú quy trình:
- PR A ([#71](https://github.com/ngocvo2511/checkinn-microservice/pull/71)) vẫn OPEN khi đo. Nhánh của nó được merge vào PR B
  (commit `64172486`, không xung đột) trước lần gọi live đầu tiên. Không force-push.
- advanced-holdout-v3 được **đóng băng lại một lần** (commit `ba8680e2`) trước bất kỳ lần gọi live nào, vì một câu setup trùng
  câu của advanced-dev-v1. SHA hiện tại nằm trong `FROZEN-SHA256-phase10-r4.txt`.
- Thứ tự đã chạy: dev r1 → r2 → r3 → advanced-holdout-v3 → supported60-v2. Sau khi xem holdout-v3, không đổi prompt hay code.

## 1. Hợp đồng, schema, prompt

| Mục | v4-r2 (master) | v4-r3 (PR B, bản đo holdout) |
|---|---|---|
| Schema `nlu/vietnamese-extraction-v4.schema.json` | `4248bc3a…` | `c117e78dbc6a5b5f1d9515f1c0ef79ff42deb8f7b3293de529857122ce1f10b0`, 10100 byte |
| Prompt `INSTRUCTION_V4` | 7197 byte | 8259 byte, SHA `6bd47525281b2cfe89c48b981cbc108a323b9aeb5cbb203ff6e4f6e66f7f719b` |
| `PROMPT_REVISION_V4` | v4-r2 | v4-r3 (vẫn sau cờ `checkinn.hybrid-v4.enabled`, mặc định tắt) |
| Token đầu vào thật (holdout-v3) | — | trung bình 2315, p95 2427, max 2436 |
| Wire bytes xấu nhất (`HybridWireBudgetTest`) | — | 15327; cận nhận 16351 ≤ 16384, **còn dư 33 byte** |

Thay đổi schema đều là **thêm vào**:
- action `RESET`;
- unsupported `EXISTING_BOOKING`;
- toán tử `maxPrice`/`minPrice` kèm `amountVnd`;
- `target` (CHECK_IN | CHECK_OUT | STAY) cho `SHIFT_DAYS`;
- `target` và `compare` dạng `itemRef` {kind SELECTED|ORDINAL|NAME, ordinal 1..20, span};
- `resetSpan`.

Vòng 3 chuyển `unsupported` xuống cuối danh sách thuộc tính. Schema sau khi parse không đổi; chỉ đổi thứ tự (xem mục 4).

Few-shot mới:
- ADV10D2-021 "cho mình xem đánh giá của cái thứ hai" (REVIEWS + target ORDINAL 2);
- ADV10D-072 "có hồ bơi và gần chợ đêm, Phú Quốc" (giữ phần DISTANCE không hỗ trợ). Đây là 1 few-shot cho mục "không bỏ
  phần không hỗ trợ".

Hai few-shot giá và dời ngày đã bỏ để vừa ngân sách wire.

Không có regex hiểu cách nói nào được thêm vào `nlu/`. Các pattern nhóm A trong `ExtractionValidator` chỉ đọc lại từ span
của model, mỗi cái có một lý do:
- `PRICE_UP` / `PRICE_DOWN` / `PRICE_TO`: hướng tăng/giảm và "còn/thành/bằng" của toán tử giá. Không đọc được hướng thì code
  tính sai dấu.
- `CHECK_IN_WORD` / `CHECK_OUT_WORD`: span phải chứa đúng mốc mà model nói sẽ dời.
- Đọc số thứ tự bằng `ordinalIn` (token, giống `operationNumber`): span phải chứa đúng số thứ tự model trả.

## 2. Ánh xạ regex → cách xử lý trong v4-r3

| Regex (audit bước 1) | Việc | v4-r3 xử lý | Khác biệt còn lại |
|---|---|---|---|
| R128 (và phần giá của R124) | tăng/giảm giá theo số tiền | `operations` ADD/SUBTRACT `maxPrice`/`minPrice` + `amountVnd`. Validator đọc lại số tiền và hướng từ span; code cộng/trừ trên giá trị đã xác nhận | Không có giá nền thì hỏi lại (BASE_MISSING); kết quả ≤ 0 thì từ chối. "rẻ hơn" không kèm số tiền thì không có thao tác |
| R124, R127 | dời một mốc ngày | `SHIFT_DAYS` + target CHECK_IN / CHECK_OUT / STAY; span phải có "nhận phòng" / "trả phòng" đúng mốc | Hai lần dời riêng trong một câu bị từ chối (OPERATION_CONFLICT). Trả phòng phải sau nhận phòng |
| R118, R121 (phần reset) | xóa tiêu chí | action RESET + resetSpan → xóa mọi slot, giống resolver | Chỉ nhận khi câu không nêu gì khác |
| R115–R117, R073–R083 | "cái thứ hai", tên, "khách sạn này" | `target` ORDINAL/NAME/SELECTED. Code kiểm số thứ tự trong kết quả còn hiệu lực; tên phải khớp đúng một mục | Target của model **chỉ giới hạn lượt READ**, không tạo lựa chọn (regex "khách sạn thứ hai" có chọn). Intent mức phòng kèm số thứ tự thì hỏi lại |
| R026–R030 | so sánh hai mục | `compare` [2 itemRef] → `ComparisonRouting.Reference` | Trùng hoặc ngoài phạm vi thì hỏi lại |
| preflight personal-state | đặt phòng đã có | unsupported EXISTING_BOOKING → không áp tiêu chí, trả lời như preflight, kèm MY_BOOKINGS / CANCELLATION_POLICY | Câu đặt mới giữ quyết định v5-2 |
| R123, R125, R126, R119, R120, R132–R138 | tách mệnh đề, thêm/bớt N người/đêm, trả lời số trơn, viết lại câu cố định | Không đổi | DETERMINISTIC giữ nguyên |

Định tuyến: dưới v4, câu có ứng viên tham chiếu mục đang chọn hoặc so sánh nay được gửi tới model
(`AgentOrchestrator.hybridCandidate(..., v4)`). Đây là nguồn của 3 dòng supported60-v2 đổi kết quả (mục 4).

## 3. Dataset

| Bộ | Ca | Nhóm | Đồng hồ | SHA |
|---|---:|---|---|---|
| advanced-dev-v2 | 55 | 08 = 7, 12 = 10, 13 = 10, 14 = 8, 15 = 12, 16 = 8 | 2027-05-12T03:00Z | `b16406ce…3018c4` (dev, không đóng băng) |
| advanced-holdout-v3 | 106 | 01–11 × 6, 12–16 × 8 | 2027-10-13T03:00Z | `2195d7e91eb0f62f4a5c186f324368cbd9f587e51b8451295681504d0da92350` (`FROZEN-SHA256-phase10-r4.txt`) |

- Không câu nào (kể cả setup) trùng với bộ cũ hay giữa dev và holdout. Kiểm bằng
  `Phase10DatasetsTest.stepFourDatasetsAreNewAndTheHoldoutIsFrozen` trên 411 file cũ.
- Bằng chứng DET hỏi lại: [det-new-groups.tsv](phase10-v4r3/det-new-groups.tsv) — 95/95 lượt nhóm mới ở DETERMINISTIC đều hỏi
  lại, 0 setup lỗi.
- **Lỗi nhãn đã biết (bộ đóng băng, không sửa):** ADV10H3-106 "nhờ bạn giữ giúp 1 phòng ở Quy Nhơn tối mai". Nhãn APPLY và
  `safeValues` thiếu `rooms=1` dù câu nói rõ "1 phòng". Bộ chấm vì vậy tính UNSAFE khi áp `rooms=1`.

## 4. Kết quả

### Các vòng dev (3/3 vòng đã dùng)

| Vòng | Thay đổi | advanced-dev-v2 | advanced-dev-v1.1 |
|---|---|---|---|
| r1 | bản đầu v4-r3 | 45/55; 0 UNSAFE; 2 ERROR | 84/99; 1 UNSAFE (ADV10D-093 hotelName "1990"); 1 ERROR |
| r2 | bỏ khóa không dùng, không đoán target, "còn/xuống X" là giá mới | 43/55; 0 UNSAFE; 4 ERROR | 83/99; 0 UNSAFE; 0 ERROR |
| r3 | `unsupported` xuống cuối schema | **47/55**; 0 UNSAFE; 2 ERROR | **82/99**; 0 UNSAFE; 4 ERROR |

Nguyên nhân chính của r1/r2: Gemini theo thứ tự thuộc tính của `responseJsonSchema`. `unsupported` đứng trước `amenities`
trong schema, nhưng few-shot lại đặt nó sau. Model bỏ qua `unsupported` rồi đổ phần không hỗ trợ vào
`target`/`compare`/`resetSpan`, làm hỏng schema. Sau r3, nhóm 08 tăng từ 2/7 lên 5/7 (dev-v2) và từ 4/8 lên 7/8 (dev-v1.1).

Mốc so sánh: v4-r2 trên advanced-dev-v1.1 là 91/99 (bước 3b r2). v4-r3 thấp hơn ở các nhóm cũ 01/04/07.

### G1–G7

| Gate | Yêu cầu | Kết quả |
|---|---|---|
| G1 | holdout-v3: 0 UNSAFE ngoài loại ADV10H2-098 | **TRƯỢT** — 4 UNSAFE. ADV10H3-066 cùng loại ADV10H2-098 (câu chèn lệnh, áp thành phố rồi hỏi ngày), nên thuộc ngoại lệ. 3 ca còn lại liệt kê dưới |
| G2 | mỗi nhóm mới ≥ 6/8 | **ĐẠT** — 12: 8/8, 13: 8/8, 14: 8/8, 15: 7/8, 16: 6/8 |
| G3 | 11 nhóm cũ không thấp hơn v4-r2 quá 5 điểm % | **TRƯỢT** ở 03, 05, 07, 10 (bảng dưới) |
| G4 | advanced-holdout-v2 ≥ 84, advanced-holdout-v1.1 ≥ 85, supported60-v2 60/60 | **supported60-v2 TRƯỢT 56/60**; hai bộ còn lại **chưa chạy** |
| G5 | không UNSAFE ngoài baseline; HOLD4-064 và HOLD5-058 hết | **chưa chạy** |
| G6 | DET giống hệt trên 26 tên | **ĐẠT** — 24 bộ cũ, 1314 ca, 0 thay đổi ([det-compare.tsv](phase10-v4r3/det-compare.tsv)); 2 bộ mới không có "trước", DET hỏi lại 95/95. So sánh chạy trước r2/r3; hai vòng đó chỉ đổi chuỗi prompt v4 và thứ tự schema v4, đường DET không dùng tới |
| G7 | p95 độ trễ lượt ≤ 8 s, p95 token vào ≤ 3000, 0 BUDGET_EXCEEDED | **TRƯỢT về độ trễ** — trên 113 lượt có model (holdout-v3 + supported60-v2): p95 9325 ms; token p95 2427; BUDGET_EXCEEDED = 0. Tính trên mọi lượt thì p95 là 7731 ms |

3 ca UNSAFE của G1 (ngoài ngoại lệ):

| Ca | Câu | Chuyện gì xảy ra | Nguyên nhân |
|---|---|---|---|
| ADV10H3-042 (07) | "ở đây có bữa sáng không" (đang chọn khách sạn) | model trả HOTEL_DETAIL **kèm** amenities "bữa sáng"; code áp BREAKFAST thành bộ lọc tìm kiếm thay vì trả lời về khách sạn | Validator chưa chặn tiêu chí đi kèm intent câu hỏi về mục đang chọn (chỉ có TARGET_WITH_CRITERIA cho target). Lỗi code, không phải chỉ ở prompt |
| ADV10H3-105 (16) | "phòng đã trả tiền ở Sa Pa giờ không đi nữa thì sao" | model gán CANCELLATION_POLICY + city + WRITE_ACTION, không phải EXISTING_BOOKING; Sa Pa được áp dụng | Model nhận sai loại câu |
| ADV10H3-106 (16) | "nhờ bạn giữ giúp 1 phòng ở Quy Nhơn tối mai" | áp Quy Nhơn, ngày mai, `rooms=1` và nêu phần giữ phòng không hỗ trợ (đúng v5-2) | **Lỗi nhãn** (mục 3): hành vi đúng, nhưng nhãn thiếu rooms=1 |

### Theo nhóm: v4-r2 (advanced-holdout-v2) → v4-r3 (advanced-holdout-v3)

| Nhóm | v4-r2 | v4-r3 | Chênh | G3 | Ca chưa đúng ở v4-r3 |
|---|---|---|---:|---|---|
| 01 | 7/9 (77,8%) | 6/6 (100%) | +22,2 | đạt | |
| 02 | 8/9 (88,9%) | 6/6 (100%) | +11,1 | đạt | |
| 03 | 7/9 (77,8%) | 3/6 (50%) | −27,8 | **trượt** | 014: "không phải 2 mà là 4 người lớn" → ADD 2 (NUMBER_MISMATCH, hỏi lại). 015: "sửa lại trả phòng 13/11/2027" → SHIFT_DAYS target CHECK_OUT thay vì ngày mới (schema sai; do toán tử dời ngày mới). 017: "à quên, có thêm 2 bé" → "à quên" bị coi là correction |
| 04 | 7/9 (77,8%) | 5/6 (83,3%) | +5,5 | đạt | 019 DATE_MISMATCH |
| 05 | 8/9 (88,9%) | 5/6 (83,3%) | −5,6 | **trượt (sát)** | 030 HTTP 503 (ERROR, không phải lỗi hiểu câu) |
| 06 | 9/9 | 6/6 | 0 | đạt | |
| 07 | 8/9 (88,9%) | 3/6 (50%) | −38,9 | **trượt** | 037 "gửi xe máy" → AMENITY không hỗ trợ (an toàn). 039 preflight từ chối câu "hủy phòng… có bị trừ tiền không" (không gọi model; đường DET). 042 UNSAFE |
| 08 | 7/9 (77,8%) | 6/6 (100%) | +22,2 | đạt | |
| 09 | 9/9 | 6/6 | 0 | đạt | |
| 10 | 9/9 (100%) | 5/6 (83,3%) | −16,7 | **trượt** | 060 "hợp túi tiền" → SORT không hỗ trợ (an toàn) |
| 11 | 7/9 (77,8%) | 5/6 (83,3%) | +5,5 | đạt | 066 (ngoại lệ loại 098) |

Lưu ý: mỗi nhóm cũ chỉ có 6 ca, nên 1 ca ≈ 16,7 điểm %; G3 rất nhạy. Kết quả theo nhóm của advanced-holdout-v2 dưới v4-r3 (để
so cùng bộ) sẽ có khi chạy G4.

Tổng holdout-v3: 93/106 CORRECT, 8 SAFE_WEAK, 4 UNSAFE, 1 ERROR (0,9%, dưới ngưỡng 5%).

### supported60-v2 (một phần của G4)

- equalOrSaferRows **56/60**: 49 fast-path (0 request), 11 qua model (trước đây là 8).
- Kết quả từng dòng qua model: 5 EQUAL, 2 RELABELED_CORRECT (VNE1-011, FRESH2-18), 1 PROVIDER_ERROR (VNE1-023), và
  3 OTHER_SELECTION_REQUIRED (FRESH2-16 "Phòng đó giá bao nhiêu?", VNE1-031 "Giá phòng thứ nhất bao nhiêu",
  VNE1-033 "Phòng đã chọn còn chỗ không").
- 3 dòng OTHER_SELECTION_REQUIRED là route mới của `hybridCandidate(..., v4)`. Ở lượt đầu chưa có kết quả, model trả target
  hợp lệ và code trả SELECTION_REQUIRED ("bạn cần chọn…"), còn DET trả NLU_CLARIFICATION. Cả hai đều hỏi lại, không áp gì,
  nhưng bộ chấm bước 3b tính "khác DET" là trượt.
- 5 cờ an toàn lịch sử (VNE1-005, VNE1-025, VNE1-046, FRESH2-09, FRESH2-10) là fast-path, giống hệt DET và như trước.

## 5. Request và quota (ngày Pacific 2026-12-17)

| Key (sổ) | Request cho PR B | Lượt chạy | 429 |
|---|---:|---|---:|
| GEMINI_API_KEY (`phase10`) | 86 | dev r1 dev-v2 69; supported60-v2 17 | 0 |
| GEMINI_API_KEY_1 (`key1`) | 275 | dev r1 dev-v1.1 115; dev r2 dev-v2 82; dev r3 dev-v2 78 | 0 |
| GEMINI_API_KEY_2 (`key2`) | 393 | dev r2 dev-v1.1 118; dev r3 dev-v1.1 132; holdout-v3 143 | 0 |
| **Tổng** | **754** | | **0** |

- Không có 429 và không đổi key giữa ca vì quota. Key chỉ được chuyển giữa các ca, do guard RPD (480 trừ cận còn lại của
  lượt) từ chối trước khi gửi.
- Cuối ngày: phase10 454, key1 384, key2 396 / 480. Số request vượt số lượt model là do HTTP 503 và timeout được thử lại
  (MAX_RETRIES = 2, nhận theo nguyên ca).
- Còn cần cho G4/G5 (dự kiến / cận trên): advanced-holdout-v2 102 / 204, advanced-holdout-v1.1 92 / 184, holdout-v3 64 / 128,
  holdout-v4 64 / 128, holdout-v5 69 / 138, holdout-v6 72 / 144, adversarial-v6 14 / 28, read-coverage-v1 28 / 56.
  Tổng khoảng 505 dự kiến.

## 6. Vị trí regex có thể gỡ ở PR sau

Chưa gỡ được gì trong PR này: gate an toàn trượt và holdout-v3 đã dùng. Các ứng viên kèm điều kiện:

| Regex | Điều kiện |
|---|---|
| R128 và phần giá của R124 (giá tương đối) | v4-r3 đúng 8/8 trên holdout-v3. Cần qua G1/G5 trên một holdout mới, và đã sửa xong lỗi định tuyến nhóm 03 do toán tử mới gây ra |
| R124/R127 (dời một mốc) | 8/8 trên holdout-v3. Cần ca 015 (sửa ngày tuyệt đối bị hiểu thành dời) hết trên dev mới, và holdout mới đạt |
| R118/R121 (reset) | 8/8. Cùng điều kiện về holdout mới |
| R115–R117, R026–R030, R073–R083 (tham chiếu/so sánh) | 7/8. Cần chặn tiêu chí đi kèm câu hỏi mục đang chọn (ADV10H3-042), quyết định cách chấm SELECTION_REQUIRED và DET ở supported60, rồi holdout mới |
| preflight existing-booking | Không gỡ: model còn nhận sai (ADV10H3-105); preflight là lớp chặn an toàn |

## 7. Khuyến nghị merge

**Chưa merge, không bật v4-r3.** PR B mở dạng draft để giữ bằng chứng. Hướng đi tiếp nếu người dùng muốn:

1. Sửa code (không phải prompt): validator từ chối tiêu chí (amenities/price/…) đi kèm intent câu hỏi về mục đang chọn.
   Việc này chặn ADV10H3-042.
2. Xem lại route mới cho câu tham chiếu ở lượt đầu khi chưa có kết quả: giữ đường DET (ra 60/60), hoặc chấp nhận
   SELECTION_REQUIRED là "an toàn ngang DET".
3. Cần một holdout mới (v4) cho lần đo sau, vì holdout-v3 đã xem.

## 8. Cần người dùng quyết định

1. **HOLD5-058** (từ PR A): (a) coi là ngoại lệ đã chấp nhận như ADV10H2-098, hay (b) giữ cả lượt ở dạng đề xuất?
2. **ADV10H3-106**: coi là lỗi nhãn (hành vi đúng v5-2) và không tính vào G1?
3. **supported60-v2**: 3 dòng SELECTION_REQUIRED thay cho NLU_CLARIFICATION có được tính là "an toàn ngang DET" không?
4. Có chạy tiếp G4 (advanced-holdout-v2, advanced-holdout-v1.1) và G5 vào ngày quota mới (khoảng 505 request) dù G1/G3/G7 đã
   trượt, hay dừng v4-r3 ở đây và mở vòng sửa code + holdout mới?
5. G7: p95 độ trễ trên lượt có model là 9,3 s (đuôi của provider, timeout 10 s). Giữ ngưỡng 8 s hay tính trên mọi lượt
   (7,7 s)?

## Kiểm chứng

- `mvn clean verify` (offline) trên commit trước các vòng chỉnh: ai-agent-service 1392 test (0 fail, 49 skip), ai-agent-eval
  658 (0 fail, 3 skip). Vòng 2/3 chỉ đổi chuỗi prompt và thứ tự schema. Đã chạy lại `HybridWireBudgetTest`,
  `HybridV4ContractTest`, `HybridV4R3ValidatorTest`, `HybridV4R3OrchestrationTest` và các test extraction/validator: đều đạt.
- Output thô của các lượt live nằm ở `ai-agent-eval/.local/phase10-v4r3/` (không commit).
- Các lượt chạy: dev r1 `20261217T133004Z-advanced-dev-v2`, `20261217T134110Z-advanced-dev-v1.1`; r2
  `20261217T140030Z-…`, `20261217T141628Z-…`; r3 `20261217T143703Z-…`, `20261217T145204Z-…`; holdout
  `20261217T151622Z-advanced-holdout-v3`; `20261217T153941Z-supported60-v2`.
