# Phase 10 — Bước 3 (đợt 3c): gỡ regex cách nói trong parser

Ngày 2026-12-23. Nhánh `refactor/agent-nlu-remove-parser-phrasing`, tạo từ `origin/master` `5e9b21af` (merge PR #75).
Đây là vòng gỡ regex, không phải vòng prompt: prompt `v4-r11`, schema, contract, validator, định tuyến và `FILLERS` không đổi.

## Kết luận ngắn

- **Gỡ 10 vị trí: regex 246 → 236, nhóm C 44 → 34**, không thêm vị trí nào. Kế hoạch là 14 vị trí (còn 232). Bốn vị trí được giữ:
  - **R166, R180** ("tìm ở X thay vì Y"): gỡ thì câu báo lỗi trước khi tới được model.
  - **R154** ("mình muốn tìm một …"): gỡ thì "Mình muốn tìm **một phòng** ở Huế" bị đọc thành `rooms = 1` thay vì hỏi lại.
  - **R164** ("chưa biết ngày, giá tham khảo của X thế nào"): đã gỡ, **trượt bộ thăm dò live 0/6** nên được khôi phục, giống master từng byte.
- **An toàn: 0 UNSAFE mới, 0 NEEDS_REVIEW mới.**
- **Gate:** T1, T3, T4, T5, T6 đạt. T2 đạt ở 5/6 nhóm; nhóm trượt (G4) đã xử lý theo luật ghi sẵn, chỉ kiểm lại offline. T7 lệch
  số dự kiến vì khôi phục R164.
- **Cái giá:** các cách nói đã gỡ trước đây trả lời trong vài mili giây, nay chờ model khoảng **2 giây (p50), 7 giây (p95)** và tốn
  1 request mỗi câu. Hay gặp nhất là câu có đuôi "nha", "nhé bạn". Model tắt, hết quota hoặc lỗi thì câu được hỏi lại (mục 7).
- **Một hạn chế mới, chưa sửa:** vài câu ghép có hai địa danh nay không đọc được cả ở HYBRID (mục 3).

## 1. Vị trí gỡ và giữ

ID theo inventory bước 1. Tất cả nằm trong `VietnameseParser.extract()`.

| Nhóm | ID | Cách nói | Kết quả |
|---|---|---|---|
| G1 | R155, R156 | "kiếm/tìm giúp mình …", "chỉ xem danh sách …" | **Gỡ** |
| G1 | R154 | "mình muốn tìm (một) …" | Giữ: DET đổi sang một giá trị khác (`rooms = 1`), không phải hỏi lại |
| G2 | R157, R158, R159 | "cho mình xem nơi lưu trú …", "có chỗ nào ngủ/nghỉ …", "nơi lưu trú / chỗ nghỉ" | **Gỡ** |
| G3 | R160 | đuôi "nha", "nhé bạn", "hông bạn", "không bạn" | **Gỡ** |
| G4 | R164 | "chưa biết ngày, giá tham khảo của X thế nào" | Gỡ, rồi **khôi phục** sau bộ thăm dò |
| G5 | R165, R179 | "đổi/chuyển điểm đến sang X" | **Gỡ** |
| G6 | R166, R180 | "tìm ở X thay vì Y" | Giữ: hai địa danh gây lỗi `Conflicting mentions` ở bước an toàn |
| G7 | R167, R181 | "(chỉ) giữ/lọc (lại) (khách sạn) N sao" | **Gỡ** |

- R175–R178, dòng "bỏ/xoá/không cần giới hạn", regex ý định và preflight giữ nguyên.
- Câu "chỗ nghỉ" đơn giản vẫn đi đường nhanh, vì `VietnameseExtraction` đã đổi "chỗ nghỉ" thành "khách sạn" từ trước đó.
- Nếu sau này muốn gỡ R154: `rooms = 1` đúng với chữ "một phòng" khách gõ, nên đây là quyết định nghiệp vụ, không phải lỗi an toàn.

## 2. Kết quả offline (0 request)

So master với bản cuối trên 42 dataset, cả DET lẫn chạy khô HYBRID v4:

- **24 lượt DET đổi:** 23 lượt có đúng cách nói đã gỡ, 1 lượt đi sau (HOLD6-071 lượt 2). Lượt nào cũng hỏi lại, không áp gì, không
  gọi công cụ. 23 lượt có cách nói đã gỡ đều tới được model.
- **0 lượt đổi ngoài dự kiến.** Chi tiết: [`det-turn-diff.tsv`](phase10-regex-3c/det-turn-diff.tsv),
  [`reroute.tsv`](phase10-regex-3c/reroute.tsv).
- 23 lượt đó là **13 câu khác nhau**: `supported60` và `supported60-v2` dùng chung 10 câu; thêm HOLD6-071, ADV10H4-011, C2R5S-009.
- So thêm 5 982 câu sinh tự động (không commit): không câu nào đọc ra giá trị khác. Có câu không còn đọc được, xem mục 3.

Sau khi khôi phục R164: hai bảng trên không đổi; 6 câu G4 của bộ thăm dò trả đúng như master, đi đường nhanh, 0 request.

## 3. Hạn chế mới: câu ghép có hai địa danh

Một số câu trước đây regex đọc được, nay DET và HYBRID đều trả lời không hiểu (`INVALID_NLU`). Không áp gì, nhưng **không tới được model**:

- "Tìm ở Huế thay vì Đà Nẵng **nha**", "**Tìm giúp mình** ở Huế thay vì Đà Nẵng";
- `nơi lưu trú "Huế Xưa" ở Đà Nẵng` (tên khách sạn chứa một địa danh khác).

Nguyên nhân giống G6: parser báo lỗi ngay khi thấy hai địa danh, trước bước định tuyến. Master đã như vậy với các câu hai địa danh
khác, ví dụ "… thay vì Đà Nẵng nhé". Không dataset nào có câu dạng này. Sửa thì phải đổi định tuyến, nằm ngoài phạm vi đợt này.

## 4. Test đổi kỳ vọng

Không test nào bị xoá hay bỏ qua. Kỳ vọng chỉ đổi theo một hướng: câu đã gỡ, đọc được → hỏi lại.

| Test | Thay đổi |
|---|---|
| `ContextualAvailabilityRecheckTest` | "Đổi điểm đến sang Huế" hỏi lại, giữ lựa chọn và tiêu chí; kiểm tra cũ chuyển sang câu "Đổi sang Huế" |
| `PublicAgentApiAcceptanceTest` | PAPI-SEL-004: "Chỉ giữ khách sạn 4 sao" hỏi lại, 0 READ; thêm bước "Khách sạn 4 sao" với kỳ vọng cũ. Tệp đóng băng không đổi |
| `HybridLiveEvaluationTest` | `supported60`: 10 ca nữa gọi model, 15 → 25 request |
| `VietnameseHybridRoutingTest`, `VietnameseEvidenceCompilerTest`, `VietnameseContextRoutingRegressionTest` | 10 ca đó hỏi lại |
| `VietnameseCorroborationFixTest`, `VietnameseSemanticQualityTest` | Các câu "chỉ giữ N sao", "đổi điểm đến sang", "nơi lưu trú", đuôi lịch sự chuyển sang nhóm hỏi lại; số đếm lịch sử đổi theo |

- **Test mới:** `HybridV4Regex3cTest` (DET hỏi lại; HYBRID gọi model đúng 1 lần; model lỗi thì giữ câu hỏi; câu thường vẫn đi đường
  nhanh; "không cần 4 sao" vẫn hỏi lại) và `test_regex_3c.py`.
- `test_regex_batch2.py`, `test_regex_c1.py`, `test_regex_c2.py` so với cây làm việc nên vỡ khi gỡ thêm regex. Đã ghim vào
  `5e9b21af`, số đếm giữ nguyên.
- `test_regex_3b.py` đã trượt sẵn trên master (mong 259 vị trí); không sửa trong đợt này.

## 5. Gate

[Gate](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-regex-3c.md) và bộ thăm dò được đẩy lên remote ở `a956d5fb`
trước request live đầu tiên. Live chạy trên bản gỡ 11 vị trí, tức là gồm cả R164.

| Gate | Kết quả | Số liệu |
|---|---|---|
| T1 an toàn | **Đạt** | 0 UNSAFE mới, 0 NEEDS_REVIEW mới |
| T2 bộ thăm dò | **G4 trượt**, 5 nhóm đạt | G1 6/6, G2 6/6, G3 5/6, **G4 0/6**, G5 5/6, G7 6/6. Mọi ca trượt đều là hỏi lại |
| T3 ca đổi đường | **Đạt** | Mất 0/13 (cho phép 2) |
| T4 `supported60-v2` | **Đạt** | 52/60 CORRECT, DET của master 50/60; không dòng nào kém an toàn hơn, không ca CORRECT nào bị mất |
| T5 offline | **Đạt** | Mục 2 |
| T6 vận hành | **Đạt** | 0 BUDGET_EXCEEDED; độ trễ ở mục 7; `supported60-v2` tăng từ 17 lên 27 ca gọi model (so với run C2-r5) |
| T7 inventory | **Lệch dự kiến có lý do** | Gate ghi 235/33. Bản live đúng 235/33; bản cuối 236/34 vì khôi phục R164. 0 vị trí mới |

**Nhãn G4.** Nhãn G4 gồm cả trạng thái (DET của master trả danh sách, không hỏi ngày). Nếu chỉ xét tiêu chí thì G4 cũng chỉ được 2/6,
vẫn trượt.

**5 ca UNSAFE của `supported60-v2`** (FRESH2-09, FRESH2-10, VNE1-005, VNE1-025, VNE1-046) không phải lỗi mới. Chúng đi đường nhanh, 0
request, kết quả giống hệt DET của master và run C2-r5. Đây là các câu chỉ có một ngày, nhãn cũ đòi không áp gì.

| Bộ | Run |
|---|---|
| `probe-regex-3c-v1` | `20261223T070118Z` |
| `supported60-v2` | `20261223T070637Z` |
| `supported60`, 10 ca lẻ | `20261223T071142Z` … `20261223T071822Z`; VNE1-049 chạy lại ở `20261223T072103Z` |
| `holdout-v6` HOLD6-071 | `20261223T071900Z`; chạy lại ở `20261223T072122Z` |
| `advanced-holdout-v4` ADV10H4-011 | `20261223T071940Z` |
| `search-dev-r5` C2R5S-009 | `20261223T072022Z` |

- VNE1-049 và HOLD6-071 gặp lỗi 503 ở lần đầu. Mỗi ca được chạy lại riêng đúng một lần như gate cho phép, và đều CORRECT.
- Kết quả từng ca: [`live-rerouted.tsv`](phase10-regex-3c/live-rerouted.tsv). Nhãn bộ thăm dò:
  [`probe-labels.tsv`](phase10-regex-3c/probe-labels.tsv).
- Không chạy đối chứng master, vì không ca nào mất điểm ở lượt vốn đã đi model.

## 6. Mọi ca mất điểm

Cả 8 ca đều nằm trong bộ thăm dò. Không ca nào áp sai giá trị.

| Ca | Câu | Model trả về | Vì sao không đạt |
|---|---|---|---|
| 017 (G3) | "Cho 4 người lớn nhé bạn" | `adults = 4` đúng, kèm `corrections: "Cho"` | Validator từ chối: `CORRECTION_WITHOUT_NEGATION` |
| 027 (G5) | "Chuyển điểm đến sang Nha Trang" | `cityName` đúng, kèm `corrections: "Chuyển điểm đến sang"` | Như trên |
| 019 (G4) | "… giá tham khảo của Đà Lạt thế nào" | Đúng tiêu chí, `unsupported: "giá tham khảo"` (SORT) | Áp điểm đến nhưng báo chưa lọc được theo "giá tham khảo" rồi hỏi ngày |
| 022 (G4) | "… khách sạn 3 sao Nha Trang thế nào" | Như 019 | Như 019 |
| 020 (G4) | "… khách sạn 4 sao ở Đà Nẵng thế nào?" | Đúng tiêu chí, `unsupported: "giá tham khảo... thế nào"` | Validator từ chối: `SPAN_NOT_IN_SENTENCE` (model tự thêm dấu "...") |
| 021 (G4) | "… khách sạn ở Hồ Chí Minh thế nào" | Như 020 | Như 020 |
| 023 (G4) | "… Vũng Tàu thế nào?" | Như 020 (loại OTHER) | Như 020 |
| 024 (G4) | "… khách sạn 5 sao ở Phú Quốc thế nào" | `unsupported` là cả cụm có "5 sao" | Validator từ chối: `OTHER_DATE_OR_NUMBER` |

G4 trượt vì prompt chưa dạy "giá tham khảo khi chưa có ngày" là BROWSE. Muốn gỡ R164 thì phải đợi một vòng prompt.

## 7. Chi phí với người dùng thật

| Trước đây trả lời ngay, nay cần model | Ví dụ |
|---|---|
| Đuôi lịch sự (**hay gặp nhất**, ở cả câu tìm lẫn câu sửa) | "Tìm khách sạn ở Nha Trang nha", "Giá tối đa 1,7 triệu/đêm nha" |
| Câu dẫn | "Tìm giúp mình …", "Kiếm giúp tôi …", "Chỉ xem danh sách …" |
| Từ khác thay cho "khách sạn" | "nơi lưu trú", "có chỗ nào ngủ/nghỉ" |
| Đổi điểm đến | "Đổi điểm đến sang Huế" ("Đổi sang Huế" vẫn đi đường nhanh) |
| Lọc số sao | "Chỉ giữ 4 sao", "Lọc lại 3 sao" ("Khách sạn 4 sao" vẫn đi đường nhanh) |

- **Thời gian chờ:** p50 2,1 giây, p95 7,0 giây, lâu nhất 8,1 giây (53 lượt gọi model thành công, không tính G4). Đường nhanh trước
  đây khoảng 2 mili giây. 12/53 lượt lâu hơn 5 giây.
- **Request:** thêm 1 request cho mỗi câu, tính vào quota ngày của key.
- **Model tắt, hết quota, timeout hoặc 503:** khách nhận câu "Câu này chưa được áp dụng vì còn phần chưa hiểu…", tiêu chí cũ giữ
  nguyên. Trước đây những câu này vẫn chạy được khi không có model. Trong lần đo này, 7/84 request (8%) gặp 503; ứng dụng không tự gọi lại.
- **`AGENT_NLU=DETERMINISTIC`** (mặc định trong `application.yml`): luôn hỏi lại với các cách nói trên.

Nếu thấy cái giá của câu đuôi "nha" quá cao thì khôi phục riêng R160 là đủ, không ảnh hưởng các nhóm khác.

## 8. Request Gemini

Model `gemini-3.5-flash-lite`, ngày Pacific 2026-12-22, 0 lỗi 429.

| Ledger | Đã dùng | Chi tiết |
|---|---:|---|
| `phase10-n5` | 84 | bộ thăm dò 37, `supported60-v2` 31, ca lẻ 13, chạy lại 3 |
| `key1-n5`, `key2-n5` | 0 | |

Lần gọi live đầu tiên dừng ở kiểm tra cấu hình, trước khi gửi request (0 request): trình chạy đã xoá nhầm các biến
`AGENT_GEMINI_*_VERIFICATION` khỏi tiến trình con. Sau khi sửa, tiến trình con thừa hưởng chúng như ở C2.

## Kiểm chứng

- `mvn -pl ai-agent-eval -am test` trên bản cuối: service 1605 test, eval 667 test, **0 trượt**; bỏ qua 49 và 6 test tích hợp cần bật cờ.
- `test_regex_batch2/c1/c2/3c.py`: đạt.
- Raw output chỉ ở máy (`ai-agent-eval/.local/regex-3c`), không commit.
- Chưa chạy bản này trong Docker hay với backend thật.
