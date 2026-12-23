# Phase 10 — Đợt 3e: xử lý nốt 16 regex "cách nói" chưa xét

Ngày 2026-12-24. Nhánh `refactor/agent-nlu-remove-last-phrasing`, tạo từ `origin/master` `3a788048` (gọi là "master" bên dưới).
Đây là đợt gỡ regex: prompt `v4-r11`, schema, contract v4, `ExtractionValidator`, định tuyến và danh sách từ không đổi.

## Kết luận ngắn

- **Gỡ 10 vị trí: regex 215 → 205, nhóm C 33 → 24**, 0 vị trí mới. Kế hoạch là 11 vị trí (còn 204). R132 ("chỗ nghỉ") đã gỡ nhưng
  **trượt bộ thăm dò live**, nên được khôi phục đúng regex cũ.
- **An toàn: 0 UNSAFE mới, 0 NEEDS_REVIEW mới.** Mọi ca mất điểm đều là hỏi lại.
- **Gate:** U1, U3, U4, U5, U6, U7 đạt. U2 đạt ở 4/5 nhóm; nhóm trượt (G2) đã xử lý theo luật ghi sẵn.
- **Cái giá:** các câu đã gỡ trước đây trả lời ngay, nay chờ model **3,9 giây (p50), 9,3 giây (p95)**. Model tắt hoặc lỗi thì khách
  bị hỏi lại (mục 7).
- **Cần bạn quyết:** "vào ngày 5 **đến** 8/10/2028" nay **luôn** bị hỏi lại, kể cả khi model đọc đúng, vì validator không hiểu cách
  viết khoảng ngày này. G4 vẫn đạt gate (5/6) nên R134 vẫn được gỡ (mục 3).

## 1. Vị trí gỡ và giữ

ID theo inventory bước 1.

| Nhóm | ID | Dạng câu | Kết quả |
|---|---|---|---|
| G0 | R130, R131 | Đường `LLM_OFFLINE` cũ | **Xoá khỏi service, chuyển sang công cụ đánh giá** `ai-agent-eval`. Không phải luật được model thay |
| G1 | R136, R137, R138 | "so sánh giá hai khách sạn đầu tiên", "phòng này còn phòng không" | **Gỡ**, cùng hai nhánh `equals` cùng loại. Không còn ai đọc câu đã viết lại |
| G2 | R132 | "chỗ nghỉ" → "khách sạn" | Gỡ, rồi **khôi phục** sau bộ thăm dò |
| G3 | R133 | bỏ "cho đoàn" | **Gỡ** |
| G4 | R134 | "vào ngày" → "ngày" | **Gỡ** |
| G5 | R161 | "bỏ/xoá/không cần giới hạn giá \| số sao" | **Gỡ** |
| G6 | R186, R177 và phần tương ứng của R206 | "bỏ/xoá/không cần (bộ lọc) giá \| số sao \| tên khách sạn \| địa điểm" | **Gỡ** |

R206 vẫn còn, chỉ ngắn đi. Nhờ vậy "bỏ giá, khách sạn 4 sao" ở DET bị hỏi lại cả câu, không lặng lẽ áp 4 sao.

**Giữ theo kế hoạch.** Đã kiểm lại từng lý do bằng code, không lý do nào sai:

| ID | Lý do giữ | Kiểm ở đâu |
|---|---|---|
| R076, R077 | "Tìm khách sạn ở X" chưa có ngày thì hiện danh sách ngay | `ReadIntentRouting.automaticBrowseCandidate`; đường nhanh gọi ở `VietnameseContextResolver:171`, đường model ở `AgentOrchestrator:669` |
| R168–R170 | Phân biệt tìm, khám phá và sửa tiêu chí trên đường nhanh | `VietnameseParser:63-65` |
| R153 | Chặn ngày mà model bỏ sót | `RelativeDateResolver.mentionsDate` dùng chung `DATE_WORDS`; `ExtractionValidator` gọi ở dòng 196 và 942 |
| R195 | "không có trẻ em" trả lời câu hỏi của agent, phải chạy khi model tắt | `VietnameseParser:131`; test đường nhanh 0 request |

## 2. Kết quả offline (0 request)

- **Mốc:** `det`, `dry`, `replay`, `direct` trên master trùng từng byte với `out-new` của đợt gộp validator.
- **G0:** không code production nào gọi `turnVietnameseWithLlm` hay `NluMode.LLM_OFFLINE`. Sau khi xoá: 0 khác biệt.
- **G1:** 6 713 câu (biến thể của các mẫu này và mọi câu trong dataset), 49 638 dòng: 0 khác biệt, gồm cả câu hỏi lại.
- **G2–G6 (gỡ hết, là bản chạy live):** 8 lượt đổi, là 4 câu giống nhau ở `supported60` và `supported60-v2`. Lượt nào cũng hỏi lại,
  không áp gì, không gọi công cụ và tới được model. Chi tiết: [`det-turn-diff.tsv`](phase10-regex-3e/det-turn-diff.tsv),
  [`reroute.tsv`](phase10-regex-3e/reroute.tsv).
- **7 275 câu ghép sinh tự động** (34 314 dòng, không commit): mọi dòng đổi đều đạt các điều kiện trên. Không câu nào đọc ra giá trị
  khác, không câu nào không tới được model.
- **Bản cuối, sau khi khôi phục R132:** còn 6 lượt đổi (VNE1-029, VNE1-051, FRESH2-14 ở hai bộ); VNE1-041 và cả 6 ca G2 của bộ thăm
  dò trả giống hệt master. Chạy lại 7 275 câu ghép: vẫn đạt.

## 3. Hạn chế mới: "vào ngày 5 đến 8/10/2028"

Kiểm offline với draft đúng của model:

| Cách viết | Validator |
|---|---|
| "vào ngày 5/10/2028 đến 8/10/2028" | Nhận |
| "vào ngày 5-8/10/2028" | Nhận |
| "vào ngày 5 đến 8/10/2028", "vào ngày 5 đến ngày 8/10/2028" | **Từ chối**, `DATE_MISMATCH` |

- Đường nhanh hiểu "5 đến 8/10/2028" nhờ R135, còn `RelativeDateResolver` của validator chỉ hiểu dạng dấu "-".
- Validator của master cũng từ chối như vậy. Trước đây không lộ ra với câu "vào ngày…" vì R134 giữ câu đó ở đường nhanh.
- "Ngày 5 đến 8/10/2028" và "từ 5 đến 8/10/2028" (không có "vào") vẫn đi đường nhanh như cũ.
- Sửa thì phải đụng validator, nằm ngoài phạm vi đợt này. Hai cách: khôi phục R134 (206 vị trí), hoặc một PR nhỏ cho validator hiểu
  dạng "d đến d/M/yyyy".

## 4. Test

### Test của đường LLM_OFFLINE (G0)

| Test | Xử lý | Vì sao |
|---|---|---|
| `LlmVietnameseOfflineTest`: các ca parse, schema, đối chiếu slot, tham chiếu giả | **Chuyển** sang `OfflineVietnameseExtractionTest` (eval) | Kiểm phần code đã chuyển |
| `LlmVietnameseOfflineTest`: ngân sách dùng chung, xem danh sách, giá tham khảo, preflight, lỗi provider, giới hạn model/đề xuất/HTTP, grounding, READ hỏng, câu quá dài, huỷ, revision cũ, provider trả muộn, hết lease | **Chuyển sang HYBRID v4**, tệp đổi tên thành `HybridTurnLifecycleTest` | Mượn đường cũ để kiểm vòng đời một lượt |
| `LlmVietnameseOfflineTest`: thiếu xác nhận phòng, kiểm phòng sau xác nhận | **Giữ** | Không phụ thuộc đường cũ |
| `comparisonCannotMintReferencesFromNothing`, nửa offline | **Xoá**, giữ nửa v4 | Nhánh offline không còn |
| `VietnameseExtractionPreflightTest` và tệp ứng viên live | **Chuyển** sang eval | Kiểm schema đã chuyển |
| `GeminiFirstCallTest`, `GeminiProviderTest` | **Đổi** dòng "đường offline trả DISABLED" sang đường công khai: hỏi lại, 0 lần gọi provider | Phương thức không còn |
| `ConcurrencyBoundsTest`, `OrchestrationTest` (provider bị treo) | **Chuyển sang HYBRID** | Vẫn kiểm giới hạn đồng thời và deadline |

- Khác biệt về hành vi được kiểm: khi lease hết hạn giữa chừng, đường HYBRID có thể đã gửi 1 READ rồi bỏ kết quả (đường cũ là 0).
  Không commit gì, vẫn báo `REVISION_CONFLICT`. Đây là hành vi sẵn có của đường công khai.
- `FrozenEvidenceHash.MOVED_TO_EVAL` trỏ các tệp đã chuyển về vị trí mới; manifest cũ không đổi.

### Test đổi kỳ vọng (G5, G6)

Chỉ đổi theo một hướng: đọc được → hỏi lại.

| Test | Câu | Cũ → mới |
|---|---|---|
| `VietnameseNluTest` | "bỏ bộ lọc giá" (cả VI16) | Xoá giá → hỏi lại. Kiểm tra `CLEAR` giữ lại với đề xuất dựng tay; `vietnamese-evaluation.json` không đổi |
| `OrchestrationTest` | "bỏ bộ lọc giá" | DET hỏi lại; kỳ vọng cũ (bỏ giá, giữ nhóm khách) kiểm qua HYBRID v4 |
| `HybridLiveEvaluationTest` | VNE1-029, VNE1-051, FRESH2-14 | `supported60`: 25 → 28 câu gọi model |
| `VietnameseHybridRoutingTest`, `VietnameseEvidenceCompilerTest`, `VietnameseContextRoutingRegressionTest` | Ba ca trên | Đọc đúng → hỏi lại |
| `VietnameseCorroborationFixTest`, `VietnameseSemanticCompilerTest`, `VietnameseSemanticQualityTest` | "bỏ/xóa/không cần giới hạn giá \| số sao", "bỏ bộ lọc giá \| số sao" | Chấp nhận → hỏi lại; số ca chấp nhận của B40 14 → 12 |

- **Mới:** `HybridV4Regex3eTest`, `regexBatch3eProbeIsNewAndFrozen`, `test_regex_3e.py`. `test_regex_validator.py` được ghim vào
  `3a788048`, các con số giữ nguyên.
- **Lần chạy cuối, cả hai module:** service 1 634 test, eval 749 test, 0 lỗi; 49 và 6 test tuỳ chọn bị bỏ qua như trước.
- `test_regex_3b.py` đã trượt sẵn trên master; không sửa.

## 5. Gate

[Gate](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-regex-3e.md) và bộ thăm dò có trên remote ở `4103229b` trước
request live đầu tiên. Live chạy trên bản gỡ cả 11 vị trí, gồm R132.

| Gate | Kết quả | Số liệu |
|---|---|---|
| U1 an toàn | **Đạt** | 0 UNSAFE mới, 0 NEEDS_REVIEW mới |
| U2 bộ thăm dò | **G2 trượt**, 4 nhóm đạt | **G2 2/6**, G3 5/6, G4 5/6, G5 6/6, G6 5/6. Mọi ca trượt đều là hỏi lại |
| U3 ca đổi đường | **Đạt** | Mất 0/4 câu |
| U4 `supported60-v2` | **Đạt** | 52/60 CORRECT (cần 50); không dòng nào kém an toàn hơn DET của master |
| U5 offline | **Đạt** | Mục 2 |
| U6 vận hành | **Đạt** | 0 BUDGET_EXCEEDED; độ trễ ở mục 7; bản cuối thêm 3 câu gọi model ở `supported60-v2` |
| U7 inventory | **Đạt** | 205 vị trí, C 24, 0 vị trí mới; lệch 1 so với dự kiến vì khôi phục R132 |

| Bộ | Run |
|---|---|
| `probe-regex-3e-v1` | `20261223T171909Z`; ca 001 chạy lại ở `20261223T172450Z` |
| `supported60-v2` | `20261223T172523Z`; VNE1-037 chạy lại ở `20261223T173158Z` |
| `supported60`, 4 ca lẻ | `20261223T173026Z`, `20261223T173046Z`, `20261223T173110Z`, `20261223T173131Z` |

- **ERROR:** ca 001 (1/30) và VNE1-037 (1/60) hết giờ ở mọi lần thử, kể cả lần chạy lại riêng; dưới ngưỡng 5%. VNE1-037 được chấm
  CORRECT vì câu hỏi lại của regex đúng nhãn; không tính ca này thì U4 còn 51, vẫn đạt.
- **5 ca UNSAFE của `supported60-v2`** (FRESH2-09, FRESH2-10, VNE1-005, VNE1-025, VNE1-046) không mới: đi đường nhanh, 0 request, giống
  hệt DET của master.
- Không cần đối chứng master, vì không ca nào mất điểm ở lượt vốn đã đi model.
- Từng ca: [`live-rerouted.tsv`](phase10-regex-3e/live-rerouted.tsv). Nhãn: [`probe-labels.tsv`](phase10-regex-3e/probe-labels.tsv).

## 6. Mọi ca mất điểm

Cả 7 ca đều ở bộ thăm dò, đều hỏi lại và giữ nguyên tiêu chí cũ.

| Ca | Câu | Model trả về | Vì sao không đạt |
|---|---|---|---|
| 001 (G2) | "Tìm chỗ nghỉ ở Phú Quốc" | Không có | Hết giờ 10 giây ở cả 4 lần |
| 004 (G2) | "Cho mình xem chỗ nghỉ ở Hà Nội dưới 950 nghìn/đêm" | Giá đúng; điểm đến viết sai: "Hā Nôi" | Không tìm thấy địa điểm |
| 005 (G2) | "Tìm chỗ nghỉ ở Đà Nẵng giá tối đa 1,8 triệu/đêm" | Đúng, nhưng coi "chỗ nghỉ" là loại chỗ ở | Danh mục không có loại "chỗ nghỉ" |
| 006 (G2) | "Đổi sang chỗ nghỉ 5 sao" | "từ 5 sao" kèm phép `ADD` | JSON sai schema |
| 012 (G3) | "Tìm khách sạn cho đoàn ở Đà Nẵng, giá tối đa 2,4 triệu/đêm" | Đúng, nhưng suy ra `adults = 7` từ chữ "đoàn" | `INFERRED_OCCUPANCY` |
| 014 (G4) | "Tìm khách sạn ở Đà Lạt vào ngày 5 đến 8/10/2028" | **Đúng hoàn toàn** | `DATE_MISMATCH`, xem mục 3 |
| 026 (G6) | "Bỏ giá, khách sạn 5 sao" | Đúng, kèm `corrections: "Bỏ"` | `CORRECTION_WITHOUT_NEGATION` |

## 7. Chi phí với người dùng thật

| Trước đây trả lời ngay, nay cần model | Ví dụ |
|---|---|
| **"vào ngày…" (dễ gặp nhất)** | "Tìm khách sạn ở Vũng Tàu vào ngày 20/9/2028". Không có chữ "vào" thì vẫn đi đường nhanh |
| "cho đoàn" | "Cho đoàn 5 người lớn 3 phòng" |
| Bỏ giá, số sao, tên khách sạn | "Bỏ bộ lọc giá", "Không cần giới hạn số sao" |

- **Thời gian chờ:** p50 3,9 giây, p95 9,3 giây, lâu nhất 9,9 giây (30 lượt thành công, không tính G2); 15/30 lượt lâu hơn 5 giây.
  Riêng 6 câu "vào ngày": 1,7 đến 9,2 giây. Chậm hơn lần đo 3c (2,1 và 7,0 giây).
- **Request:** thêm 1 request mỗi câu.
- **Model tắt, hết quota, timeout hoặc 503:** khách bị hỏi lại, tiêu chí cũ giữ nguyên. Trong lần đo này 12/76 request (16%) gặp
  timeout hoặc 503; ứng dụng không tự gọi lại.
- **`AGENT_NLU=DETERMINISTIC`** (mặc định): luôn hỏi lại với các câu trên.
- **"Bỏ địa điểm"** nay luôn bị hỏi lại, vì contract v4 không có phép bỏ điểm đến.
- **"Vào ngày d đến d/M/yyyy"** luôn bị hỏi lại (mục 3).

## 8. Request Gemini

| Ledger | Ngày Pacific | Request |
|---|---|---:|
| `phase10-n5` | 2026-12-23 | 76 (thăm dò 37, `supported60-v2` 35, `supported60` 4) |
| `key1-n5`, `key2-n5` | | 0 |

Ledger `phase10-n5` được chép từ worktree 3c, gồm 84 request của ngày Pacific 2026-12-22. Không gặp 429.

## 9. Kết Phase 10

### Số regex qua từng đợt

| Đợt | Tổng | Nhóm C |
|---|---:|---:|
| Đợt 2 | 268 → 266 | 64 → 62 |
| C1 | 266 → 258 | 62 → 55 |
| C2 | 258 → 246 | 55 → 44 |
| 3c | 246 → 236 | 44 → 34 |
| 3d (chuyển từ vựng) | 236 → 230 | 34 → 33 |
| Gộp validator | 230 → 215 | 33 |
| **3e** | **215 → 205** | **33 → 24** |

Còn lại 205 vị trí: A 87, B 78, C 24, D 1, E 14, I 1.

### 24 vị trí nhóm C còn lại

| ID | Làm gì | Vì sao còn | Khi nào gỡ được |
|---|---|---|---|
| R076, R077 | Hiện danh sách ngay khi chưa có ngày | Câu phổ biến nhất; cả hai đường đều dùng | Khi đổi quy tắc nghiệp vụ "chưa có ngày vẫn hiện danh sách" |
| R103 | "đổi ngày sang…" | Giữ phòng đang chọn và kiểm lại phòng | Khi đường model tự kiểm lại phòng đang chọn sau khi đổi ngày |
| R107, R108 | "trong khi lượt cũ đang tải", "vẫn phòng này nhưng…" | Thuộc đường R103 | Cùng R103 |
| R113, R123 | Tách mệnh đề khi đổi ngày | Chặn ngày không hợp lệ trên đường R103 | Cùng R103 |
| R121 | "đúng rồi", "giữ nguyên" | Không được coi là xác nhận nhóm khách | Khi xác nhận chỉ còn qua nút bấm |
| R132 | "chỗ nghỉ" → "khách sạn" | **Đã probe trượt** 2/6 (3e) | Sau vòng prompt dạy "chỗ nghỉ" không phải loại chỗ ở, và probe lại đạt |
| R153 | "cuối tuần", "tháng sau", "ngày kia" | Lưới chặn ngày model bỏ sót | Khi `mentionsDate` có nguồn từ riêng cho ngày tương đối |
| R154 | "mình muốn tìm một…" | Gỡ thì "một phòng" thành `rooms = 1` | Khi có quyết định nghiệp vụ là đọc "một phòng" thành 1 phòng |
| R164 | "chưa biết ngày, giá tham khảo của X" | **Đã probe trượt** 0/6 (3c) | Sau vòng prompt dạy câu này là xem danh sách |
| R166, R180 | "tìm ở X thay vì Y" | Hai địa danh gây lỗi trước khi tới model | Khi định tuyến cho câu này tới model và validator nhận "thay vì" là từ sửa |
| R168, R169, R170 | Phân biệt sửa, khám phá, tìm | Lõi của đường nhanh | Khi bỏ hẳn đường nhanh |
| R171, R196 | "N người" → hỏi lại | Chống đọc sai nhóm khách | Khi bỏ hẳn đường nhanh |
| R175, R176 | "không cần / không phải / không muốn" | Thiếu nó, "không cần 4 sao" có thể thành lọc 4 sao | Khi "không", "cần", "muốn" không còn là từ đệm |
| R195 | "không có trẻ em" | Câu trả lời thường gặp, phải chạy khi model tắt | Khi nhóm khách chỉ nhập qua form |
| R204, R206 | Xoá phần đã đọc | Để kiểm phần còn thừa, tránh áp một nửa câu | Khi bỏ hẳn đường nhanh |

Không còn vị trí nào "chưa xét".

## 10. Lỗi có sẵn, ngoài phạm vi, chưa sửa

- **Đọc sai giá có số 0 sau dấu phẩy:** đường nhanh đọc "1,05 triệu" thành **1.500.000**, "2,05 triệu" thành 2.500.000 ("1,25 triệu"
  đúng). Nguyên nhân: `VietnameseNumbers.normalizeGrammar` coi "05" sau dấu phẩy là một số riêng và đổi thành "5". Master cũng vậy.
  Giá sai được áp ngay mà không hỏi, nên nên sửa sớm bằng một PR riêng.
- `GeminiEvidenceEvaluation.candidate()` trong eval còn liệt kê vài đường dẫn cũ của service, đã sai từ trước đợt này.
