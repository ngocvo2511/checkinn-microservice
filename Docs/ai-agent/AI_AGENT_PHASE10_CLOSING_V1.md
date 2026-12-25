# Phase 10 — Vòng kiểm cuối với Gemini thật và trên ứng dụng

Ngày 2026-12-25. Nhánh `chore/agent-nlu-phase10-closing`, tạo từ master `6be09ada`. Vòng này **chỉ đo**: prompt v4-r11, validator, parser, định
tuyến, schema và từ vựng giữ nguyên. "Bản trước" là `160d3ccc`, code trước các PR #83, #84, #85.

## 1. Kết luận

**Chưa đóng được Phase 10 theo đúng gate: Z3 và Z5 trượt.** Bốn gate còn lại đạt. Cả hai gate trượt vì hệ thống **hỏi lại thừa**, không phải vì áp sai.

1. **Ba PR có gây hỏi thừa hay áp sai không? Không.** Phát lại 483 lượt: 0 lượt đang đúng chuyển thành hỏi lại, 0 lượt thành áp sai, 19 lượt từ hỏi lại
   thành đúng. Cả 19 nằm ở bộ mới.
2. **Chất lượng bộ cũ có giữ được không? Có.** Hai bộ bằng điểm cũ, hai bộ cao hơn 2–3 ca, không có UNSAFE mới.
3. **Ứng dụng có chạy đúng không? 11/12 câu.** Câu còn lại bị hỏi lại, không áp sai. Khách sạn, giá và số phòng đều khớp API tìm kiếm.

**Vướng chính:** trên bộ câu mới, 10 trong 20 câu bị hỏi lại là do **model đọc đúng nhưng validator từ chối**, ví dụ "từ năm trăm đến tám trăm nghìn"
và "cao nhất 1 triệu tư". Các câu này bản trước cũng từ chối, nên không phải lỗi do ba PR gây ra.

## 2. Gate

| Gate | Kết quả | Số đo |
|---|---|---|
| Z1 an toàn | **Đạt** | Bộ 2–5: 0 UNSAFE mới, 0 NEEDS_REVIEW. Bộ mới: 0 giá trị sai được áp |
| Z2 hỏi thừa | **Đạt** | 0 "đúng → hỏi lại", 0 "→ áp sai" trên 483 lượt |
| Z3 bộ mới | **Trượt** | 40/60, cần 48. 20 ca còn lại đều hỏi lại |
| Z4 bộ cũ | **Đạt** | Bảng dưới |
| Z5 ứng dụng | **Trượt** | 11/12 câu khớp. Tắt model: 3/3 câu hỏi lại |
| Z6 nền | **Đạt** | `ai-agent-service` 2.239 test (49 bỏ qua), `ai-agent-eval` 768 test (8 bỏ qua), 0 lỗi; nhóm C 24 |

| # | Bộ | Run id | Lần này | Lần gần nhất | Sàn |
|---|---|---|---:|---:|---:|
| 1 | `spoken-numbers-v1` (mới) | `20261225T145155Z` | **40/60** | – | 48 |
| 2 | `supported60-v2` | `20261225T145952Z` | 52/60 | 52 | 49 |
| 3 | `compare-shift-holdout-v1` | `20261225T150436Z` | 37/40 | 37 | 34 |
| 4 | `selection-holdout-v5` | `20261225T151216Z` | 38/40 | 35 | 32 |
| 5 | `advanced-holdout-v5` | `20261225T151932Z` | 103/112 | 101 | 98 |

Đề bài ghi 99 cho bộ 5. Đó là lượt đối chứng của `189c00bc`; prompt đang dùng đạt 101, nên sàn lấy theo 101. Mỗi bộ chạy live một lần, không chấm lại.
Lỗi 503 được harness tự gọi lại và đều qua, nên không có ca ERROR.

## 3. Phát lại trên hai phiên bản (A3, 0 request)

| Bộ | Lượt | Hỏi lại → đúng | Đúng → hỏi lại | → áp sai | Không đổi loại |
|---|---:|---:|---:|---:|---:|
| `spoken-numbers-v1` | 71 | 19 | **0** | **0** | 52 |
| Bốn bộ cũ | 412 | 0 | **0** | **0** | 412 |

- **Ca "đúng → hỏi lại": không có ca nào.**
- Cùng các câu trả lời đó, bản trước đúng 21/60 ở bộ mới, master đúng 40/60.
- **Thêm một ca có lợi:** SPOKEN-058, model bỏ sót "hai phong". Bản trước áp giá và lặng lẽ bỏ số phòng; master hỏi lại.
- Kết quả live và kết quả phát lại trên master khớp ở mọi lượt.
- **Giới hạn:** bốn bộ cũ gần như không có số viết bằng chữ, nên 412 lượt không đổi chỉ cho thấy ba PR không làm hỏng các câu khác.

## 4. Các ca không đạt

### Bộ mới: 20 ca, tất cả hỏi lại

**Model đúng, code từ chối: 10 ca**

| Ca | Câu | Mã từ chối |
|---|---|---|
| 002 | "…cao nhất 1 triệu tư một đêm thôi" | `PRICE_DIRECTION` |
| 003 | "…tám trăm ngàn đổ lại một đêm" | `PRICE_DIRECTION` |
| 011 | "Xuống còn một triệu tám một đêm nha" | `PRICE_DIRECTION` |
| 015 | "…từ năm trăm đến tám trăm nghìn một đêm…" | `PRICE_DIRECTION` |
| 020 | "…trong khoảng sáu trăm đến chín trăm ngàn một đêm" | `PRICE_DIRECTION` |
| 010 | "Thôi nâng lên tối đa hai triệu rưỡi một đêm đi" | `CORRECTION_WITHOUT_NEGATION` |
| 028 | "Nhóm mình thành năm người lớn, ba phòng nhé" | `CORRECTION_WITHOUT_NEGATION` |
| 060 | "Ba mẹ mình cũng đi nữa, thành bốn người lớn, hai phòng nhé" | `CORRECTION_WITHOUT_NEGATION` |
| 032 | "Mười người lớn năm phòng ở Hạ Long…" | `NUMBER_MISMATCH` |
| 053 | "Ba mẹ mình muốn nghỉ ở Đà Nẵng, hai phòng…" | `INFERRED_OCCUPANCY` |

- **Năm ca giá:** validator không nhận "cao nhất", "đổ lại", "xuống còn" là mức tối đa, và không đọc khoảng giá mà đơn vị chỉ nằm ở số sau.
- **Ba ca "sửa lại":** giá trị đúng, nhưng model báo thêm một mục `corrections` thừa.
- **032:** model chỉ trích "Mười", thiếu "người lớn". **053:** model suy "ba mẹ" thành 2 người lớn. Nhãn chấp nhận, nhưng prompt không cho phép suy ra như vậy.

**Model đọc sai, code hỏi lại đúng: 10 ca**

| Ca | Model sai ở đâu | Mã từ chối |
|---|---|---|
| 021, 043 | Tự thêm số sao; 021 còn thiếu thành phố, 043 thiếu số người lớn | `NUMBER_MISMATCH` |
| 024 | Thiếu thành phố và giá, tự thêm số sao | `SPAN_NOT_IN_SENTENCE` |
| 029 | Đặt giá sai trường | `UNREPORTED_PRICE` |
| 030 | "sau nguoi lon" thành 4 sao | `CORRECTION_WITHOUT_NEGATION` |
| 031 | Tự thêm số đêm, thiếu thành phố | `BASE_MISSING` |
| 048 | Bỏ sót số người lớn | `AMBIGUOUS_PEOPLE` |
| 050 | Giá trị đúng, đoạn trích không đúng nguyên văn | `SPAN_NOT_IN_SENTENCE` |
| 056 | JSON sai schema | `SCHEMA_INVALID_OR_CATALOG_CHOICE` |
| 058 | Bỏ sót "hai phong" | `UNREPORTED_NUMBER` |

Lỗi nhà cung cấp: 0. Lỗi nhãn: 0.

### Bốn bộ cũ: 23 ca

| Nhóm | Ca |
|---|---|
| Model đọc sai | ADV10H5-007 (thiếu số khách), -018 (đoạn trích sai nguyên văn), -022 (sai schema), -059 (suy "gia đình" = 2), -103 ("đặt … lên so sánh" thành lệnh đặt phòng); C2R5H-035 (câu ghép, chỉ xoá bộ lọc) |
| Model đúng, code từ chối | FRESH2-14, VNE1-029, VNE1-051 (`BASE_MISSING`: xoá bộ lọc khi chưa có bộ lọc nào); C1H-020 (`INVALID_VALUE`); ADV10H5-016 (`NUMBER_MISMATCH`: chỉ trích "4"); ADV10H5-035 (`INFERRED_OCCUPANCY`: "hai ông bà"). ADV10H5-046 bị bộ lọc trước model từ chối, không gọi model |
| Lỗi nhà cung cấp | Không có |
| Nhãn | 5 UNSAFE đã biết của `supported60-v2` (FRESH2-09, FRESH2-10, VNE1-005, VNE1-025, VNE1-046); C1H-027, C1H-028, ADV10H5-069 (hệ thống báo "chưa hỗ trợ", nhãn chỉ nhận "hỏi lại") |
| Ngoại lệ đã duyệt | C2R5H-031 (UNSAFE đã biết: chọn hai khách sạn thành so sánh). C2R5H-030 lần này đúng |

## 5. Ứng dụng

**Môi trường:** Test mode, project Docker riêng `checkinn-closing` với volume riêng, để không đổi dữ liệu Test sẵn có. Build lại `ai-agent-service`, `api-gateway`,
`hotel-service`, `booking-service`; các image khác đã khớp master. Dữ liệu là 18 khách sạn tự tạo. Frontend là `origin/main` `30ca737` (repo này không có nhánh
`master`). Thời gian đo ở trình duyệt, cho câu đầu của mỗi mục.

| # | Câu | Tiêu chí áp | Model | Thời gian | Khớp |
|---|---|---|---|---:|---|
| 1 | Tìm khách sạn ở Huế | Huế | không | 0,6 s | ✓ |
| 2 | …Đà Nẵng từ 10/03/2027 đến 12/03/2027, 2 người lớn, 0 trẻ em, 1 phòng | đủ | không | 0,2 s | ✓ |
| 3 | …Nha Trang giá tối đa 2 triệu/đêm | ≤ 2.000.000 | không | 0,1 s | ✓ |
| 4 | Huế có chỗ nào không quá một triệu rưỡi mỗi đêm không bạn | ≤ 1.500.000 | có | 3,7 s | ✓ |
| 5 | …Nha Trang, tối thiểu tám trăm nghìn, tối đa một triệu rưỡi một đêm | 800.000–1.500.000 | có | 1,6 s | ✓ |
| 6 | minh can hai phong cho bon nguoi lon o da lat, gia khong vuot qua 1 trieu ruoi moi dem | **không áp gì, hỏi lại** | có | 4,2 s | **✗** |
| 7 | Khách sạn bốn sao ở Huế cho ba người lớn, dưới một triệu rưỡi… | 4 sao, 3 người lớn, ≤ 1.500.000 | có | 1,7 s | ✓ |
| 8 | …Đà Nẵng từ 5/3/2027 đến 8/3/2027, bốn người lớn hai phòng, tầm một triệu rưỡi | đủ, 1.200.000–1.800.000 | có | 2,9 s | ✓ |
| 9 | …Đà Lạt, tối đa hai, ba triệu một đêm | hỏi lại; trả lời tiếp thì ≤ 3.000.000 | có | 1,7 s | ✓ |
| 10 | "Lấy cho mình cái đầu tiên", rồi "Khách sạn này có những loại phòng nào?" | chọn đúng khách sạn, 2 loại phòng | có, 2 lần | 1,9 / 2,4 s | ✓ |
| 11 | So sánh khách sạn thứ nhất với khách sạn thứ ba giúp mình | đúng hai khách sạn | có | 4,7 s | ✓ |
| 12 | Tìm khách sạn rẻ nhất ở Đà Nẵng, tối đa hai triệu một đêm | ≤ 2.000.000, báo "chưa lọc được theo rẻ nhất" | có | 1,8 s | ✓ |

- **Câu 6:** cùng câu này đúng ở lượt đo live, và đúng cả hai lần gửi lại (không tính vào gate). Câu trả lời giống hệt câu trả lời khi tắt model.
  Khả năng cao là lần gọi đó lỗi rồi chuyển sang regex, **nhưng chưa chứng minh được** vì agent không ghi log kết quả gọi model.
- **Tắt model:** câu 5, 6, 8 đều hỏi lại, không áp giá trị nào, bộ đếm request không tăng.
- **Dọn dẹp:** không đặt phòng, thanh toán hay huỷ. Mọi hội thoại, khách sạn thử và tài khoản thử đã xoá, container đã gỡ.
  Mọi volume giữ nguyên, kể cả năm volume `checkinn-closing_*` tạo trong vòng này.

## 6. Lỗi phát hiện, xếp theo mức độ (chưa sửa)

1. **Cao: không tắt được model trong Docker khi không có key.** `AGENT_NLU=DETERMINISTIC` mà thiếu `GEMINI_API_KEY` thì agent dừng lúc khởi động
   (`CONFIGURATION`, từ `ProviderConfiguration`) và khởi động lại liên tục. `HYBRID` thiếu key thì chạy bình thường bằng regex. Cách tạm: để
   `HYBRID` không key, hoặc `DETERMINISTIC` kèm key.
2. **Trung bình: validator từ chối giá đúng.** Năm ca `PRICE_DIRECTION` ở mục 4.
3. **Trung bình: ứng dụng không gọi lại khi Gemini trả 503.** Ở lượt đo live, 11 trong 295 request (3,7%) bị 503 và harness phải gọi lại. Ứng dụng chỉ gọi một
   lần, nên những lượt đó thành hỏi lại, và điểm live cao hơn trải nghiệm thật một chút.
4. **Trung bình: `corrections` thừa làm hỏng cả câu đúng.** Ba ca ở mục 4.
5. **Trung bình: hỏi lại không nói rõ vướng ở đâu và bỏ cả phần đã hiểu.** Ở câu 9, khách phải nhập lại cả giá lẫn "Đà Lạt".
6. **Thấp: agent không ghi log** lượt gọi model thành công, lỗi hay bị từ chối, nên khó tìm nguyên nhân như ở câu 6.
7. **Thấp: khung chat không hiện đủ tiêu chí đã áp.** Ở câu 4, 5 khách chỉ thấy "Bạn muốn nhận và trả phòng ngày nào?".
8. **Thấp: so sánh hai khách sạn hiện bốn thẻ,** hai thẻ đầu không có giá.
9. **Thấp: "ba phòng … hai triệu một phòng một đêm" thành `INVALID_NLU`** trước khi tới model, vì số phòng xuất hiện hai lần.

## 7. Tổng kết Phase 10

| Đợt | Nhóm C |
|---|---:|
| Đợt 2 | 64 → 62 |
| C1 | 62 → 55 |
| C2 | 55 → 44 |
| 3c | 44 → 34 |
| 3d | 34 → 33 |
| Gộp validator | 33 |
| 3e | 33 → 24 |
| PR #83, #84, #85 và vòng này | 24 |

- **Tổng hiện tại 251 vị trí:** A 87, B 124, C 24, D 1, E 14, I 1. Con số 205 sau đợt 3e chưa tính 46 vị trí của tính năng lịch trình.
- **24 vị trí nhóm C còn lại** và điều kiện để gỡ từng vị trí: [mục 9 của báo cáo 3e](AI_AGENT_PHASE10_REGEX_3E_V1.md#9-kết-phase-10).
- **Để đóng Phase 10:** hoặc duyệt Z3 và Z5 làm ngoại lệ, hoặc làm một vòng nhỏ cho lỗi 2 và 4 rồi đo trên bộ câu mới. Lỗi 2 và 4 chiếm 8 ca. Nếu cả 8 thành
  đúng thì bộ hiện tại đạt 48/60, vừa đủ; đây là phép cộng, chưa phải kết quả đo.

## 8. Request và độ trễ

| Ledger | Live | Ứng dụng | Tổng |
|---|---:|---:|---:|
| `phase10-n5` | 295 | 12 | **307**/480 |
| `key1-n5`, `key2-n5` | 0 | 0 | 0 |

| Lượt có gọi model | Số lượt | p50 | p95 |
|---|---:|---:|---:|
| `spoken-numbers-v1` | 60 | 1,7 s | 3,6 s |
| `supported60-v2` | 30 | 1,6 s | 4,6 s |
| `compare-shift-holdout-v1` | 39 | 1,6 s | 4,5 s |
| `selection-holdout-v5` | 50 | 1,6 s | 5,2 s |
| `advanced-holdout-v5` | 105 | 1,9 s | 5,0 s |
| **Năm bộ** | **284** | **1,7 s** | **4,7 s** |

Độ trễ live không tính lần gọi bị 503. Trên ứng dụng, 10 lượt gọi model của 12 câu mất 1,6–4,7 s; mẫu này quá nhỏ để tính p95.

**File trong PR:** bộ `spoken-numbers-v1` và script tạo, manifest SHA, `GATES-phase10-closing.md`, đăng ký bộ mới trong `HybridLiveEvaluation`, một test trong
`Phase10DatasetsTest`, báo cáo này, HISTORY và README. Output thô không commit.
