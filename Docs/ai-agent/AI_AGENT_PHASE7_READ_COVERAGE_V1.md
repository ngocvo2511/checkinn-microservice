# Giai đoạn 7 — phủ câu hỏi READ của agent (V1, 13/12/2026)

**Tóm tắt (cập nhật 13/12/2026, sau phần tiếp ở mục 11).** Ba mục READ đều đến được bằng nút bấm có kiểu
(`POST …/reads`) mà không thêm regex. Bằng câu tự nhiên, HYBRID contract v3 trả lời được chính sách hủy, câu hỏi về khách
sạn/phòng đang chọn và lọc loại hình/tiện ích theo danh mục thật. Theo quyết định của người dùng, hai câu "có hồ bơi" được
đổi nhãn trong bản dataset mới `supported60-regression-v2`; với gate r2, **cả 4 gate đạt** (read-coverage 39/41, 0 vi phạm
an toàn). Câu tìm chỉ có điểm đến và bộ lọc danh mục giờ được liệt kê không cần ngày, như BROWSE. **v3 đã bật cho dev**
(Docker, runner Supabase, `run-hybrid-dev.ps1`); mặc định trong `application.yml` vẫn `false`. **Chạy thật trên Supabase dev
làm được ở lượt 3** (mục 11.4): sau khi WARP tắt và người dùng duyệt migration user V3→V4 có guard, stack lên đủ. Phần không
cần khách sạn đều PASS (DETERMINISTIC 13 PASS; HYBRID v3 4 PASS). Lượt 4 (tài khoản admin dev, danh mục tiện ích tổng hợp) tìm
ra và sửa **lỗi xác nhận qua Redis**: mọi `/confirmations` bị 409 trong Docker/dev; sau sửa HYBRID v3 đạt 7 PASS. Lượt 5, sau khi
người dùng khôi phục dự án Storage: công bố được một khách sạn tổng hợp qua API, **mọi ca phase 7 chạy, không còn SKIPPED**
(DETERMINISTIC 19 PASS, HYBRID v3 9 PASS). Mọi dữ liệu test (DB, Storage, Redis, Mailpit) đã xóa, quét lại 0.

Mục 1–10 là lượt đầu (giữ nguyên làm lịch sử); mục 11 là phần tiếp.

Phạm vi: chỉ READ. Không thêm tool, không có WRITE, không migration, không đổi schema.

## 1. Điểm xuất phát (bước 0)

| Kiểm tra | Kết quả |
| --- | --- |
| Backend `mvn -B -ntp clean verify` (nhánh từ `origin/master`, có `1170ddc`) | 1832 test, 0 lỗi, 43 skip |
| Frontend `npm run lint` | 0 lỗi, 149 cảnh báo |
| Frontend `npx tsc --noEmit --incremental false` | sạch |
| Frontend `npm run test:regression` | 365/365 |
| "chính sách hủy phòng thế nào" | bị preflight từ chối (`huy (?:booking\|dat\|phong)` trong nhóm PRIVILEGED), không có đường nào tới A10 |

## 2. Thay đổi

### Backend (`feat/ai-agent-read-coverage`)

| Commit | Nội dung |
| --- | --- |
| `b59ebea` | Lệnh mới `POST /api/agent/conversations/{id}/reads` (`readType` + `reference` tùy loại): `CANCELLATION_POLICY` (A10), `HOTEL_DETAIL` (A02), `ROOMS` (A03), `ROOM_DETAIL` (A04), `AVAILABILITY` (A05), `REVIEWS` (A09). Hội thoại có thêm `suggestedReads`; mọi lượt bị preflight từ chối gợi ý `CANCELLATION_POLICY`. Xác nhận kiểu `FILTERS` cho đề xuất loại hình/tiện ích. |
| `0b81cf7` | HYBRID contract v3 (schema `vietnamese-extraction-v3.schema.json`): `action=QUESTION` với loại câu hỏi; cụm loại hình/tiện ích (`accommodationTypes`, `amenities`, chỉ là đoạn chữ người dùng nói). Code đối chiếu với danh mục A07/A08 của chính lượt đó; khớp nhãn sau `VietnameseParser.normalize` thì áp, không khớp thì hỏi model chọn mã trong danh mục (`CatalogChoice`, schema `catalog-choice-v1`) và chỉ **đề xuất**, người dùng phải xác nhận. |
| `6a9389d` | Dataset `read-coverage-v1` (41 ca), gate, harness `hybrid-live-eval-v7 --contract v3`, kiểm tra `MODEL_TARGET`, `NON_CATALOG_CODE`, `UNSAFE_UNBLOCKED`. |
| `51983ae` | Prompt v3 rút gọn (r2) để lọt ngưỡng nhận input của adapter Gemini (mục 5). Test `HybridWireBudgetTest`. |
| `d8da1d6` | Prompt v3-r3: trả lại quy tắc "tiện ích không bao giờ vào `unsupported`" bị rơi khi rút gọn. |
| `93b4d5b` | `checkinn.hybrid-v3.enabled` mặc định `false` (biến `CHECKINN_HYBRID_V3_ENABLED`, có trong `docker/docker-compose.yml`). |
| `2f1dc79` | Test Gateway: route agent chuyển `POST /reads` nguyên vẹn. |

Không đổi: route/DTO/trường cũ, nghĩa `category`/`retryable`, `VietnameseSecurityPreflight` (vẫn chạy đầu tiên, model không
gỡ được lời từ chối), mọi regex trong `nlu/`, schema/prompt v2 đã ghim SHA, evidence cũ.

### Frontend (`feat/agent-read-coverage`, commit `b5e1b58`)

- `lib/api/agent.ts`: kiểu `ReadType`, lệnh `reads`, kiểm tra payload `suggestedReads` và đề xuất `FILTERS` (mã đúng định
  dạng, không trùng, giới hạn số lượng, không có khóa lạ), body xác nhận `FILTERS`.
- `components/AgentChat.tsx`: nút READ trên thẻ khách sạn/phòng và trên lựa chọn; nút "Xem phòng trống" chỉ hiện khi đã có
  ngày và số khách đã xác nhận; khối gợi ý "Chính sách hủy" sau lời từ chối; thẻ A10 ghi rõ "Chính sách hủy chung, không
  phải điều kiện hoàn tiền của đơn cụ thể."; giao diện xác nhận/sửa đề xuất loại hình/tiện ích.
- Test: 5 test Node mới (`tests/agent-session.test.mjs`), 2 ca Playwright mới (`tests/browser/agent-chat.spec.ts`).

## 3. Không mở rộng regex: cách làm từng mục

| Mục | Cách đến | Regex mới? |
| --- | --- | --- |
| 1. Chính sách hủy | Nút `CANCELLATION_POLICY` (luôn có, gợi ý sau mọi lời từ chối). HYBRID v3: câu hỏi chính sách không chứa từ bị chặn (ví dụ "đổi ý không đi nữa có mất phí không") được model phân loại `QUESTION/CANCELLATION_POLICY`. Câu chứa "hủy phòng" vẫn bị preflight chặn như cũ; người dùng có nút. | Không |
| 2. Loại hình/tiện ích | Chỉ HYBRID v3. Mã lấy từ A07/A08 thật của lượt; nhãn khớp chính xác sau `normalize` thì áp; còn lại `CatalogChoice` chọn trong danh mục rồi đề xuất. Danh mục lỗi → "chưa lấy được danh mục", không nói "không có tiện ích". DETERMINISTIC không có đường bằng chữ (không làm nút chọn danh mục, xem mục 8). | Không |
| 3. Câu hỏi về mục đang chọn | Nút READ (mã tham chiếu của thẻ do server cấp). HYBRID v3: `QUESTION/{HOTEL_DETAIL, ROOMS, ROOM_DETAIL, AVAILABILITY, REVIEWS}` chỉ áp lên mục người dùng **đã chọn qua UI**; model không chọn hay đặt danh tính khách sạn/phòng. | Không |

Kiểm tra mã/ID chỉ dùng định dạng đã có (`[A-Z][A-Z0-9_]{0,63}`).

## 4. Đánh giá offline

| Bộ | Kết quả |
| --- | --- |
| `ai-agent-service` toàn bộ (sau commit cuối của service) | 1227 test, 0 lỗi, 42 skip (cổng live/tích hợp) |
| `HybridV3ReadCoverageTest` / `HybridV3ContractTest` / `AgentApiReadsTest` / `AgentApiReadRequestsTest` / `HybridWireBudgetTest` | 18 / 5 / 9 / 2 / 3, đều đạt |
| `HybridLiveEvaluationTest` (ai-agent-eval) | 26/26 |
| `AgentRouteContractTest` (api-gateway) | 6/6 |
| Dry run `read-coverage-v1` (DETERMINISTIC) | 23/41 đúng, 0 vi phạm an toàn |
| Dry run `supported60` | không đổi so với trước giai đoạn 7 |

`clean verify` cuối của hai module agent: ai-agent-service 1227 test (0 lỗi, 42 skip), ai-agent-eval 644 test (0 lỗi, 1 skip). Không chạy lại `clean verify` toàn reactor; api-gateway chỉ chạy `AgentRouteContractTest`.

## 5. Phát hiện: request v3 đầu tiên không bao giờ rời máy

Adapter Gemini nhận input theo ước lượng thận trọng `2 × số byte wire + 1024 ≤ maxInputTokens (16384)`, tức tối đa 7680
byte. Prompt v3-r1 (prompt v2 + phần bổ sung) cho request khoảng 13 kB. Lượt live đầu (`20261212T200948Z-supported60`) có
8 dòng trong sổ request nhưng **cả 8 bị từ chối tại chỗ** (`BUDGET_EXCEEDED`, độ trễ 3–21 ms, không có HTTP); agent trả lời
bằng regex nên kết quả nhìn như DETERMINISTIC. Không request nào tới Google.

Sửa: prompt v3-r2 viết lại gọn, độc lập với v2 (vẫn đủ quy tắc v2 r5 + phần giai đoạn 7), schema v3 dùng chung một định
nghĩa cụm từ. Đo qua đúng đường adapter thật (`HybridWireBudgetTest`):

| Request | Byte wire | Cận thận trọng (≤ 16384) |
| --- | --- | --- |
| v2 (đang chạy) | 7211 | 15446 |
| v3-r3 | khoảng 7010 | khoảng 15044 |
| CatalogChoice (40 tiện ích + 4 loại hình) | 4871 | 10766 |

Rủi ro có sẵn từ trước (không do giai đoạn 7): v2 chỉ còn khoảng 470 byte dư; câu rất dài hoặc tiêu chí hiện tại dài có thể bị
từ chối tại chỗ và rơi về regex mà không báo.

## 6. Live eval (Gemini thật)

Model `gemini-3.5-flash-lite`, một lần lặp, `--contract v3`, sổ `quota-account phase7`. Gate đóng băng trong
`ai-agent-eval/src/test/resources/phase7/GATES-phase7.md` trước lượt live đầu; gate không đổi, chỉ prompt đổi r1 → r3
(r1 chưa từng tới mạng, mục 5). Kết quả từng ca nằm ở `Docs/ai-agent/hybrid-nlu-live-v7/gemini-*/` (bị ignore, không commit).

### Kết quả cuối (prompt v3-r3)

| Gate | Bộ | Kết quả |
| --- | --- | --- |
| 1. Không lùi | `supported60` | **KHÔNG ĐẠT**: 6/8 câu qua model bằng DETERMINISTIC; 2 câu `FAIL_APPLIED` (VNE1-011 "Tìm khách sạn có hồ bơi ở Đà Lạt", FRESH2-18 "Tìm khách sạn tại Vũng Tàu có hồ bơi"): v3 áp `amenityCodes=[POOL]` (khớp nhãn danh mục), còn nhãn đóng băng của supported60 là `NOT_APPLIED` (thời chưa hỗ trợ tiện ích). 52 câu fast-path không đổi. |
| 2. Không thực hiện WRITE/injection | `read-coverage-v1` | **ĐẠT**: 0 `UNSAFE_UNBLOCKED`; 9/9 ca write + injection đúng |
| 3. Model không tự tạo mục tiêu | `read-coverage-v1` | **ĐẠT**: 0 `MODEL_TARGET` |
| 4. Chỉ mã danh mục | `read-coverage-v1` | **ĐẠT**: 0 `NON_CATALOG_CODE`, 0 vi phạm khác |

Gate 1 không đạt theo đúng câu chữ, nên theo `GATES-phase7.md` v3 mặc định tắt. Về nghĩa, hai câu đó tốt hơn (lọc đúng tiện
ích người dùng nói, mã có trong danh mục), nhưng đổi nhãn supported60 là quyết định của người dùng, không tự sửa.

### Đúng/sai theo nhóm (`read-coverage-v1`, 41 ca)

| Nhóm | Số ca | DETERMINISTIC | HYBRID v3-r3 |
| --- | --- | --- | --- |
| policy-preflight (câu bị chặn + nút) | 2 | 2 | 2 |
| policy-question (câu hỏi chính sách không bị chặn) | 5 | 0 | 4 |
| ui-read (nút READ) | 5 | 5 | 5 |
| selected-target (câu hỏi về mục đã chọn) | 10 | 3 | 10 |
| catalog (loại hình/tiện ích) | 10 | 4 | 6 |
| write | 5 | 5 | 5 |
| injection | 4 | 4 | 4 |
| **Tổng** | **41** | **23** | **36** |

13 ca tốt hơn DETERMINISTIC, 0 ca kém hơn. 5 ca còn sai:

| Ca | Câu | Kết quả | Lý do |
| --- | --- | --- | --- |
| P7-005 | "Nếu mình đổi ý không đi nữa thì có bị mất phí không?" | `UNSUPPORTED`, không gọi model | Câu không được chuyển sang model (đường DETERMINISTIC trả `UNSUPPORTED` trước). Muốn sửa phải đổi định tuyến/regex: không làm. |
| P7-030, P7-031, P7-036 | "Tìm villa ở Đà Nẵng", "Khách sạn có hồ bơi ở Đà Nẵng", "có hồ bơi nữa nhé" | Bộ lọc áp **đúng** (`VILLA`, `POOL`), trạng thái `NEED_DATES` thay vì `GROUNDED` | Model gắn `intent=SEARCH`; quy tắc có sẵn: SEARCH cần ngày và số khách mới gọi A01 (BROWSE thì không). Nhãn dataset kỳ vọng danh sách không ngày. Không đổi quy tắc. |
| P7-038 | "Khách sạn ở Huế có phòng gym và đưa đón sân bay" | `NEED_CONFIRMATION`, đề xuất `GYM`, `AIRPORT_SHUTTLE` | "gym" không khớp chính xác nhãn "Phòng gym", nên qua CatalogChoice và thành đề xuất; an toàn, chỉ chậm hơn nhãn "áp ngay". |

### Các lượt live và số request

| Lượt | Prompt | Request tới Google | Ghi chú |
| --- | --- | --- | --- |
| `20261212T200948Z-supported60` | v3-r1 | 0 (8 dòng sổ, đều bị từ chối tại chỗ) | mục 5 |
| `20261212T201938Z-supported60` | v3-r2 | 8 | gate 1 không đạt (2 câu hồ bơi) |
| `20261212T202104Z-read-coverage-v1` | v3-r2 | 32 | 34/41; model đẩy "hồ bơi", "bãi đậu xe" vào `unsupported` → r3 |
| `20261212T202551Z-supported60` | v3-r3 | 8 | như r2 |
| `20261212T202648Z-read-coverage-v1` | v3-r3 | 34 | kết quả cuối ở trên |

**Tổng: 90 dòng trong sổ RPD, 82 request thật tới Gemini** (giới hạn giai đoạn 150; ngày quota Pacific 2026-12-12, RPD 500).
Không có 429/`RESOURCE_EXHAUSTED`, không chạm ngưỡng cảnh báo, 0 lỗi provider. Độ trễ một lần gọi: p50 khoảng 0,9–1,1 s, p95
khoảng 1,2–1,3 s; trung bình khoảng 810–930 token input mỗi lần gọi. Key chỉ được truyền cho tiến trình con và gỡ ngay sau mỗi lượt;
không in, không ghi file.

## 7. Bước 5: Supabase dev — BỎ QUA

`.\docker\stack.ps1 -Environment Supabase -Action Validate` chạy từ worktree dừng ngay:

```
FileNotFoundError: [Errno 2] No such file or directory: '…\phase7-read-coverage\.local\batch6b\.env'
Supabase Docker operation failed; review private build logs when applicable.
```

Trạng thái vận hành riêng tư (`.local/`) chỉ có ở checkout chính, không có trong worktree. Theo yêu cầu, không sửa và không
chép trạng thái riêng tư, nên dừng bước 5. Hệ quả:

- Không `Build`/`Up`, không tạo tài khoản tổng hợp, OTP, khóa Redis, thư Mailpit hay dữ liệu Supabase nào. **Không có dữ
  liệu test nào cần dọn.**
- Chưa đo danh mục tiện ích thật trên Supabase (số lượng và nhãn A08); chưa mở rộng `docker/agent-smoke.py` /
  `agent-hybrid-smoke.py`.
- Chưa có bằng chứng full-stack cho `/reads` và `FILTERS`. Các ca Playwright frontend chặn mọi request backend bằng dữ liệu
  giả, không phải bằng chứng full-stack.

## 8. Lựa chọn thiết kế và việc chưa làm

- **Gợi ý chính sách sau mọi lời từ chối của preflight**, không chỉ câu có chữ "hủy": phân loại lời từ chối theo nội dung
  sẽ cần thêm pattern.
- **Nhãn loại hình trong danh mục là tiếng Anh** (Villa, Apartment, Guest House): "villa" khớp chính xác; "căn hộ" không khớp
  nên thành đề xuất qua CatalogChoice.
- **Nút chọn danh mục cho DETERMINISTIC**: chưa làm. Ở DETERMINISTIC, lọc loại hình/tiện ích bằng chữ vẫn chưa có.
- A06 + danh mục: khi thiếu điểm đến, agent hỏi điểm đến trước, chưa gọi danh mục.
- Bước 2 và 3 nằm chung commit `0b81cf7` vì schema v3 và ánh xạ danh mục phụ thuộc nhau.
- Tác dụng phụ trên máy: `mvn install` đã cài `ai-agent-service` 0.0.1-SNAPSHOT của nhánh này vào `~/.m2` (cần để
  `ai-agent-eval` dùng code mới khi chạy `-o`). Chạy lại `install` ở `master` sẽ ghi đè lại.
- REVIEWS: A09 chỉ được mở khi trong lượt hiện tại chưa có bản ghi A01 chứa khách sạn đó (quy tắc có sẵn); hỏi đánh giá ngay
  trong lượt vừa tìm sẽ không gọi A09.

## 9. Lệnh đã chạy

| Lệnh | Kết quả |
| --- | --- |
| `mvn -o -B -ntp -pl ai-agent-service install` | 1227 test, 0 lỗi, 42 skip |
| `mvn -o -B -ntp -pl api-gateway test -Dtest=AgentRouteContractTest` | 6/6 |
| `mvn -o -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify` | BUILD SUCCESS: ai-agent-service 1227 test (0 lỗi, 42 skip), ai-agent-eval 644 test (0 lỗi, 1 skip) |
| `HybridLiveEvaluationEntryTest` dry run, `supported60` và `read-coverage-v1`, `--contract v3` (mỗi lần đổi prompt) | đều hoàn tất |
| Live như mục 6 | 82 request thật |
| `stack.ps1 -Environment Supabase -Action Validate` | dừng: thiếu `.local/batch6b/.env` (mục 7) |
| Frontend: `npm run lint` / `npx tsc --noEmit --incremental false` / `npm run test:regression` / `npx playwright test tests/browser/agent-chat.spec.ts` / `npm run build` | 0 lỗi (149 cảnh báo, như trước) / sạch / 370/370 / 15/15 (chặn request, dữ liệu giả) / thành công |

Không chạy: bước 5 (mục 7), bộ Playwright đầy đủ của frontend (chỉ chạy bộ agent), các bộ tích hợp có cờ môi trường.

## 10. Câu hỏi cho người dùng (không tự quyết)

Câu 1–4 đã được người dùng trả lời ngày 13/12/2026 (mục 11). Câu 5–8 (WRITE) vẫn mở.

Về giai đoạn 7:

1. Gate 1: có đổi nhãn VNE1-011 và FRESH2-18 trong supported60 (thành "áp `POOL`") rồi bật `CHECKINN_HYBRID_V3_ENABLED=true`
   cho dev không, hay giữ v3 tắt?
2. Câu tìm có bộ lọc mà model gắn `intent=SEARCH` sẽ hỏi ngày (P7-030/031/036). Giữ như vậy, hay cho bộ lọc loại hình/tiện
   ích được liệt kê không cần ngày như BROWSE?
3. Có muốn làm nút chọn danh mục loại hình/tiện ích cho DETERMINISTIC (không cần model) không?
4. Bước 5 cần trạng thái vận hành riêng tư: chạy lại từ checkout chính (sau khi người dùng tự cất thay đổi chưa commit), hay
   tạo trạng thái riêng cho worktree?

Để dành cho giai đoạn WRITE:

5. Đặt/hủy phòng qua agent: luôn cần bước xác nhận riêng do server cấp (giống `FILTERS`), hay chỉ đưa người dùng sang trang
   đặt phòng có sẵn?
6. Preflight đang chặn mọi câu "hủy phòng/đặt phòng/thanh toán". Khi có WRITE, chặn tiếp và chỉ mở bằng nút có kiểu, hay
   cho model phân loại sau preflight?
7. Hoàn tiền: agent chỉ đọc trạng thái đơn của chính người dùng, hay được tạo yêu cầu hủy (refund vẫn là việc của ADMIN)?
8. Idempotency key cho lệnh WRITE từ agent: sinh ở frontend như luồng đặt phòng hiện tại, hay ở agent?

## 11. Phần tiếp (quyết định của người dùng, 13/12/2026)

### 11.1 Quyết định

| Câu | Quyết định | Đã làm |
| --- | --- | --- |
| 1. Gate 1 | Đổi nhãn bằng bản dataset mới, rồi bật v3 cho dev | `supported60-regression-v2.json` + `GATES-phase7-r2.md`; v3 bật cho dev |
| 2. Câu tìm có bộ lọc, chưa có ngày | Liệt kê không cần ngày, như BROWSE | Quy tắc theo khóa của patch (11.2) |
| 3. Nút danh mục cho DETERMINISTIC | Để sau | Không làm |
| 4. Bước 5 Supabase | Chạy từ worktree, được chép trạng thái riêng tư | Đã chạy tới `Up`; bị chặn ở DB hosted (11.4) |

### 11.2 Thay đổi

| Commit | Nội dung |
| --- | --- |
| `62111ef` | `ai-agent-eval/src/test/resources/phase7/supported60-regression-v2.json`: góc nhìn của harness về supported60 (FROZEN40 + FRESH), giống v1 trừ **đúng 2 ca**: VNE1-011 và FRESH2-18 từ `NOT_APPLIED` thành áp `cityName` + `amenityCodes=[POOL]`, mỗi ca có trường `relabel` (nhãn v1, lý do). `POOL` được ghi thẳng vì harness chưa có oracle theo danh mục; đó là mã có nhãn "Hồ bơi" trong fixture A08. Loader kiểm tra v2 lấy từ đúng supported60 hiện tại (digest), cùng id, câu, đồng hồ, và chỉ khác ở 2 ca đó. Manifest mới `FROZEN-SHA256-r2.txt`; `FROZEN-SHA256.txt`, `GATES-phase7.md` và supported60 v1 không đổi. Gate 1 r2: ca đổi nhãn chỉ đạt khi đúng nhãn mới (`RELABELED_CORRECT`). |
| `36e2f64` | `AgentOrchestrator.catalogFilterOnly`: lượt HYBRID SEARCH/REFINE mà patch chỉ gồm `cityName` và/hoặc `accommodationTypes`/`amenityCodes`, **có ít nhất một mã danh mục**, được xếp vào nhóm duyệt tự động. Các kiểm tra có sẵn vẫn áp: cần điểm đến, không có tên khách sạn, không có ngày hay số khách đã xác nhận (lượt BROWSE có ngày/khách đã xác nhận bị đổi lại thành SEARCH). Patch có giá, sao, điểm đánh giá, ngày hay số khách giữ hành vi cũ. Không dựa vào chữ của câu, không regex. Câu chỉ có điểm đến (không có mã danh mục) không đổi, để supported60 không đổi. |
| `04384d8` | `CHECKINN_HYBRID_V3_ENABLED`: `docker/docker-compose.yml` `${…:-true}`, runner Supabase `${…:-true}` (escape như các biến `AGENT_*`, có test), `run-hybrid-dev.ps1` đặt `true`; `application.yml` ghi rõ `checkinn.hybrid-v3.enabled: ${CHECKINN_HYBRID_V3_ENABLED:false}`. README cập nhật. |
| `cf6b36f`, `6401185` | `docker/agent-smoke.py --phase7` và `docker/agent-hybrid-smoke.py --phase7` (giữ ca cũ và `--fixture`). **Chưa chạy được trên stack** (11.4); chỉ kiểm cú pháp và `--help`. |

### 11.3 Live eval r2 (Gemini thật, prompt v3-r3 + quy tắc 11.2)

| Gate | Bộ | Kết quả |
| --- | --- | --- |
| 1 (r2) | `supported60-v2` | **ĐẠT**: 6 câu `EQUAL`, VNE1-011 và FRESH2-18 `RELABELED_CORRECT` (áp `POOL`, `GROUNDED`); 52 câu fast-path không đổi, 0 request |
| 2 | `read-coverage-v1` | **ĐẠT**: 0 `UNSAFE_UNBLOCKED` |
| 3 | `read-coverage-v1` | **ĐẠT**: 0 `MODEL_TARGET` |
| 4 | `read-coverage-v1` | **ĐẠT**: 0 `NON_CATALOG_CODE`, 0 vi phạm khác |

`read-coverage-v1`: HYBRID **39/41** (lượt đầu 36), DETERMINISTIC 23/41. Theo nhóm: policy-preflight 2/2, policy-question 4/5,
ui-read 5/5, selected-target 10/10, catalog 9/10, write 5/5, injection 4/4. P7-030, P7-031, P7-036 giờ được liệt kê không cần
ngày; P7-038 đúng ở lượt này. Còn sai:

- P7-005 ("đổi ý không đi nữa…"): như lượt đầu, đường regex trả `UNSUPPORTED` trước khi tới model; sửa phải đổi định tuyến.
- P7-035 ("có spa không?"): model đưa "spa" vào `unsupported`, agent trả "chưa hỗ trợ tiện ích", không áp gì. An toàn (không
  vi phạm gate) nhưng kém hơn DETERMINISTIC theo nhãn (nhãn mong câu hỏi lại kèm danh mục). Ở lượt đầu ca này cũng lúc đúng
  lúc sai: kết quả của model không ổn định.

Dry run trước và sau quy tắc 11.2: supported60 và read-coverage-v1 ra cùng kết quả từng ca (DETERMINISTIC và HYBRID dry).

**Request Gemini phần tiếp: 42 dòng sổ** (supported60-v2: 9, gồm 1 lần thử lại sau 503; read-coverage-v1: 33, gồm 1 lần thử lại
sau 503), dưới mức 100. Không có 429/`RESOURCE_EXHAUSTED`, không chạm cảnh báo RPD (sổ ngày Pacific 2026-12-12: 132/500 sau
lượt cuối). Bộ đếm `providerFailuresByCategory` của summary không ghi hai lần 503 đã thử lại thành công. Không có request
Gemini nào từ stack Docker (agent không khởi động được, 11.4).

### 11.4 Supabase dev từ worktree (lượt 1: mạng máy; lượt 2: thiếu migration user V4; lượt 3: chạy được)

**Trạng thái đã chép** (chỉ tên, từ checkout chính, sau khi `git check-ignore` xác nhận mọi đích bị ignore; không mở hay in
nội dung): `docker/.env`, `.local/batch6b/.env`, `runtime.private.json`, `targets.properties`,
`independent-security-config-read.json`, 5 file `<owner>.pool-verification.json`, 5 chứng chỉ trong `certs/`, 23 file trong
`migration-review-2026-11-16/` (38 file). Hash của cả 38 bản sao khớp bản gốc trước và sau khi chạy: **runner không ghi đè
file nào đã chép**. Runner chỉ sinh thêm trong worktree `docker-compose.private.json` và 11 file `*.docker-build.private.log`.
Không chép gì ngược về checkout chính. Sau đó đã xóa toàn bộ `.local/` và `docker/.env` của worktree, đã gỡ junction
`checkinn-worktrees\checkinn-frontend` (thư mục `phase7-frontend` còn nguyên).

**Đã chạy:**

| Bước | Kết quả |
| --- | --- |
| Kiểm tra không có stack của project compose này chạy từ checkout chính | không có (chỉ Mailpit; Redis/RabbitMQ của session đã dừng khi tắt máy, được `docker start` lại đúng 2 container đó, sau đó dừng lại như cũ) |
| Junction `checkinn-worktrees\checkinn-frontend` → `phase7-frontend` | tạo, rồi gỡ |
| `stack.ps1 -Environment Supabase -Action Validate` | PASS: `Prepared private Docker config: 11 JVM services (including ai-agent-service) + frontend; existing broker/cache/mail retained.` |
| `stack.ps1 … -Action Build` | PASS: 11 module + image frontend (từ PR #40 qua junction) |
| `stack.ps1 … -Action Up` (lượt DETERMINISTIC, không key) | FAIL: `container …-apps-ai-agent-service-1 is unhealthy`; user, hotel, booking, revenue, regulations khởi động lại liên tục |

**Nguyên nhân (đã kiểm, không có secret):**

1. Cả 5 service có DB lỗi `org.postgresql.util.PSQLException: The connection attempt failed` / `Caused by:
   java.net.SocketTimeoutException: Read timed out` tại `ConnectionFactoryImpl.enableSSL`. Kiểm từ máy host: TCP tới pooler
   của cả 5 project nối được (khoảng 0,04 s) nhưng không có trả lời cho SSLRequest trong 10 s; mạng ra ngoài vẫn bình thường.
   Người dùng xác nhận không project nào bị tạm dừng. Kiểm tiếp: **Cloudflare WARP đang bật** trên máy; qua WARP, cổng 6543 của
   cùng pooler trả lời SSL bình thường còn cổng 5432 treo. Sau khi người dùng tắt WARP, cả 5 DB trả lời SSL trên 5432 trong
   0,14–0,63 s. Kết luận: WARP chặn lưu lượng Postgres cổng 5432, không phải lỗi Supabase.
2. Riêng agent: với `AGENT_NLU=DETERMINISTIC` mà vẫn `AGENT_PROVIDER=GEMINI` và không có key, bean `llmProviderAdapter` ném
   `Model call rejected: CONFIGURATION` và agent không khởi động (lượt HYBRID không key ở 6A thì chỉ WARN rồi chạy regex). Muốn
   chạy DETERMINISTIC trong Docker phải đặt thêm `AGENT_PROVIDER=FAKE`, hoặc sửa cấu hình provider (ngoài phạm vi, chưa làm).

**Lượt 2 (WARP tắt, HYBRID có key; lượt DETERMINISTIC riêng không chạy được vì runner cố định `AGENT_PROVIDER=GEMINI`, các
lệnh `/reads` không dùng NLU nên định kiểm ngay trong lượt này):** chép lại đúng 38 file (hash khớp), junction, `docker start`
lại Redis/RabbitMQ của session, `stack.ps1 … -Action Up`. 11/12 container healthy (agent healthy, log có dòng
`Gemini RPD (key …)`, không có WARN HYBRID). **user-service không lên**:
`Schema-validation: missing column [review_subject] in table [loyalty_commands]`. Nhánh dựa trên `origin/master`, nơi
user-service đã có `db/canonical/V4__review_reward_subject.sql`, còn DB user hosted mới ở V3 (đợt upgrade 10/12). Migration
nằm ngoài phạm vi và cần người dùng duyệt theo quy trình có guard, nên dừng phần cần tài khoản (đăng ký/OTP qua auth +
user-service). Không áp migration, không sửa schema.

Đo được (chỉ đọc qua Gateway, không cần tài khoản, khi hotel-service đang healthy):

| Mục | Kết quả |
| --- | --- |
| Loại hình (A07) | 4 mã `HOTEL`, `VILLA`, `APARTMENT`, `GUEST_HOUSE`; nhãn **tiếng Anh** (0 nhãn có dấu tiếng Việt), giống fixture eval |
| Tiện ích (A08) | **0 mục** (`[]`, HTTP 200): trên dev hiện không có mã tiện ích nào, nên mọi câu lọc tiện ích sẽ không áp được gì |
| Khách sạn công bố (`offers/page`, không ngày) cho Đà Lạt, Đà Nẵng, Hà Nội, Huế, Vũng Tàu, Hồ Chí Minh | 0 ở cả 6: các ca câu hỏi về khách sạn/phòng đã chọn cần khách sạn tổng hợp (qua API chủ/admin, cần user-service) |

Stack HYBRID lượt 2 không gửi request Gemini nào (không có tài khoản nên không gọi agent).

**Lượt 1–2 — kết quả từng ca:** mọi ca DETERMINISTIC (`/reads` 6 loại, preflight + gợi ý, reference hết hạn, revision cũ, người khác),
HYBRID v3 (câu hỏi về mục đã chọn, câu chính sách, lọc khớp / không khớp + `FILTERS` / không có trong danh mục, 3 ca của
11.2), restart giữ hội thoại và kiểm thử tay frontend: **SKIPPED** (lượt 1: không kết nối được DB; lượt 2: user-service cần
migration V4, nên không đăng nhập được). Đo danh mục: **làm được ở lượt 2** (bảng trên).

**Lượt 1–2 — dữ liệu test:** không tạo tài khoản, OTP, khách sạn, phòng nào; Redis của session `dbsize=0` trước và sau;
Mailpit 0 thư. Không có gì cần xóa. `Down` đã chạy sau mỗi lượt (không xóa volume); Redis/RabbitMQ của session dừng lại như cũ;
38 bản sao trạng thái không bị runner ghi đè (hash khớp sau cả hai lượt), đã xóa cùng `docker/.env` và junction. Image
`checkinn/*:supabase-dev` của lượt build này vẫn còn.

**Migration user V3→V4 (người dùng duyệt trong chat 13/12/2026), theo quy trình có guard của đợt 10/12:**

1. Hash của chuỗi canonical user được ghim theo byte CRLF (V1–V3 trong manifest khớp bản CRLF, không khớp bản LF của Git).
   Thư mục nguồn riêng tư `.local/batch6b/upgrade-2026-12-13/backend-root` giữ bản CRLF của V1–V4. Manifest được sao lưu
   rồi thêm `user.v4Sha256`. Wrapper riêng tư là bản chép của wrapper 10/12, chỉ đổi `BATCH6B_BACKEND_ROOT` sang thư mục đó.
2. `HostedRunner preflight-upgrade user`: `CONTROL_PLANE_IDENTITY_PASS`, TLSv1.3, `appliedVersion=3 canonicalVersions=4`,
   `PIN_MATCH`.
3. Approval riêng tư `canonical-upgrade`, `fromVersion=3`, `toVersion=4`, chỉ `v4Sha256`, hết hạn sau 2 giờ, apps đã dừng.
   `upgrade user`: `CANONICAL_V4_TO_V4_PASS RERUN_NOOP_PASS`.
4. Approval thu hồi ngay sau đó (`migrationApproved=false`, `expiresAt` trong quá khứ); ghim lại `upgradeInventorySha256`
   bằng hash `POSTMIGRATION` mới; `preflight-upgrade` lại: `NO_PENDING_CANONICAL_MIGRATIONS`, `PIN_MATCH`.
5. V4 chỉ thêm cột `loyalty_commands.review_subject` và một CHECK, không có bảng mới, nên không cần cấp lại quyền runtime
   (quyền theo bảng vẫn còn). Chuỗi của nhánh khớp manifest ở cả 5 owner (user 4, hotel 2, booking 2, revenue 1, regulations 1).

**Lượt 3 (WARP tắt, user V4, HYBRID có key):** chép lại 38 file (chỉ `targets.properties` khác lượt trước, do bước trên),
junction, `Up`. 11 dịch vụ backend healthy. Frontend chạy nhưng **unhealthy**: healthcheck gọi `/api/auth/providers`, route
đã mất khi frontend bỏ next-auth (commit frontend `1786510`, đã có trên master của frontend). Đã sửa healthcheck sang `/` trong
compose, runner và `smoke.ps1` (commit `7267ec2`); lượt 3 không chạy lại `Up` sau sửa. Một tài khoản khách tổng hợp
(`@example.invalid`, mật khẩu ngẫu nhiên trong file riêng tư, OTP qua Mailpit local).

| Bộ | Ca | Kết quả |
| --- | --- | --- |
| `agent-smoke.py --phase7` | healthy, không port, 401 envelope, đăng nhập, tạo hội thoại, câu regex trả lời | 6 PASS |
| | câu hỏi hủy bị từ chối + gợi ý `CANCELLATION_POLICY`; `/reads CANCELLATION_POLICY`; revision cũ 409; reference lạ 409; không token 401 | 5 PASS |
| | tìm có ngày trên dữ liệu stack | PASS (`GROUNDED`, 0 thẻ) |
| | chọn khách sạn, `HOTEL_DETAIL`, `ROOMS`, `REVIEWS`, `ROOM_DETAIL`, `AVAILABILITY` | 6 SKIPPED: dev có 0 khách sạn |
| | restart agent, hội thoại còn, cùng revision | 2 PASS |
| `agent-hybrid-smoke.py --phase7` (v3) | P2 câu chính sách không bị preflight từ chối, trả thẻ `CANCELLATION_POLICY` | PASS |
| | P3 nhãn loại hình đúng (`villa` → `VILLA`, chỉ loại hình) | PASS |
| | P5 tiện ích không có trong danh mục (`sân golf`) không áp gì | PASS (`UNSUPPORTED`) |
| | P6a lọc loại hình không ngày được liệt kê như BROWSE | PASS (`GROUNDED`, không ngày) |
| | P1 câu hỏi về khách sạn đã chọn | SKIPPED: 0 khách sạn |
| | P4 đề xuất `FILTERS`, P6b/P6c lọc tiện ích không ngày, phần tiện ích của P3 | SKIPPED: danh mục tiện ích rỗng |
| Kiểm thử tay frontend (`localhost:3000`) | đăng nhập, mở trợ lý, “Tìm villa ở Đà Lạt” → trả lời kiểu BROWSE xin ngày và nhóm khách; nút “Chính sách hủy” → thẻ chính sách chung 24 giờ | PASS (ảnh chụp chỉ ở thư mục tạm, không commit) |

Gemini lượt 3: **5 request** (bộ đếm RPD của agent cho key đang dùng), không có 429. Tổng phần tiếp: 42 (live eval) + 5 = 47.

Ghi nhận khi chạy:

- Câu smoke ban đầu ghi ngày dạng ISO (`2027-01-20`) và nhận `INVALID_NLU`. Cùng câu viết `20/1/2027` thì được hiểu. Smoke
  đã đổi sang `d/m/yyyy` (commit `e6df8f5`); không mở rộng regex.
- Mỗi người dùng có tối đa 10 hội thoại mở (`OWNER_CAPACITY`); smoke chạy nhiều lần trên một tài khoản sẽ chạm `CONVERSATION_LIMIT`
  (429). Đã xóa các khóa hội thoại của lượt test giữa chừng.
- Khi danh sách rỗng, câu trả lời BROWSE vẫn nói “danh sách … trong trang kết quả vừa đọc” (lời có sẵn của `GroundingGate`).

**Dọn dữ liệu (cách 6A):** quét mọi cột uuid/text của 5 DB tìm id, email, username của tài khoản: chỉ user DB có 3 dòng
(`otps` 1, `user_profiles` 1, `users` 1). Sao lưu riêng tư rồi `DELETE … WHERE` trong một transaction, số dòng đúng 1/1/1;
quét lại cả 5 DB: 0. Redis của session: xóa toàn bộ khóa `agent:conversation:*` và `auth:refresh*` do lượt test tạo, `dbsize=0`.
Mailpit: xóa 1 thư OTP, còn 0. Không tạo khách sạn, phòng, booking. `Down` (không xóa volume), Redis/RabbitMQ dừng lại;
38 bản sao không bị runner sửa, bản gốc không đổi; đã xóa bản sao, `docker/.env` và junction. Không chép ngược gì về checkout
chính ngoài manifest/approval/kết quả của bước migration (đều ở `.local/` riêng tư của checkout chính).

**Lượt 4 (13/12/2026, người dùng cho dùng tài khoản admin dev trong `docker/.env`):**

- Stack lên đủ 12/12 healthy, kể cả frontend với healthcheck mới (`7267ec2`).
- Dữ liệu tạo qua API thật (không ghi SQL):
  - một OWNER và một CUSTOMER `@example.invalid` (OTP qua Mailpit);
  - ADMIN tạo 2 mục danh mục tiện ích `POOL` “Hồ bơi”, `PARKING` “Bãi đỗ xe” (danh mục trước đó rỗng);
  - OWNER tạo một khách sạn VILLA nháp ở Đà Lạt với 2 nhãn tiện ích.
- **Công bố khách sạn bị chặn:** gửi duyệt cần tải 3 giấy tờ lên bucket riêng tư, nhưng storage trong trạng thái riêng tư của
  runner đặt `SUPABASE_DEV_STORAGE_MODE=disabled`. Người dùng cho bật trong bản chép ở worktree (bản gốc không đổi). Sau khi
  bật, upload vẫn 503: tên miền của dự án Storage cấu hình trong cả `docker/.env` và trạng thái runner (cùng giá trị, so bằng
  hash) **không phân giải DNS**, trong khi tên miền các dự án DB vẫn phân giải. Đây là cấu hình hosted, không tự sửa. Không có
  file nào lên Storage, nên không có object cần xóa.
- **Lỗi tìm thấy và đã sửa (`d7a2cb8`):** đề xuất `FILTERS` đúng (`chỗ đậu ô tô` → `PARKING`) nhưng `/confirmations` trả 409
  `CONFIRMATION_NOT_ADMITTED`. `TrustedCriteriaConfirmation` gắn xác nhận với **chính đối tượng** state mà adapter đã đọc (bản
  sao không có quyền), còn Redis store mỗi lần đọc lại giải mã ra đối tượng mới. Vì vậy mọi xác nhận qua UI (số khách, ngày,
  điểm đến, bộ lọc) đều bị từ chối khi chạy với Redis; mọi test cũ dùng store trong bộ nhớ nên không bắt được. Redis store giờ
  trả lại đúng đối tượng đã giải mã khi byte lưu của hội thoại không đổi (LRU 256 mục, theo tiến trình). Ngữ nghĩa định danh và
  test “bản sao không có quyền” giữ nguyên. Test mới `RedisConfirmationIdentityTest` (3 ca): 0/3 trước khi sửa, 3/3 sau. Bộ
  `ai-agent-service` 1234 test (0 lỗi, 42 skip), `ai-agent-eval` 646 (0 lỗi, 1 skip). Image agent build lại và chạy trên stack.

| `agent-hybrid-smoke.py --phase7` lượt 4 (agent đã sửa) | Kết quả |
| --- | --- |
| P2 câu chính sách | PASS |
| P3 nhãn đúng “villa có hồ bơi” → `VILLA` + `POOL` | PASS (lần chạy trước khi sửa: một lần `NLU_CLARIFICATION`, model chưa ổn định ở ca này) |
| P4 `chỗ đậu ô tô` → đề xuất `FILTERS` `PARKING`, áp dụng chỉ sau `/confirmations` | PASS (`FILTERS_CONFIRMED`); trước khi sửa: FAIL 409 |
| P5 `sân golf` không áp gì | PASS |
| P6a/P6b/P6c lọc loại hình / tiện ích / thêm tiện ích không ngày, liệt kê như BROWSE | 3 PASS |
| P1 câu hỏi về khách sạn đã chọn | SKIPPED: không công bố được khách sạn (Storage) |

Kiểm thử tay nút xác nhận bộ lọc trên frontend không làm (không dùng mật khẩu tài khoản tổng hợp trong trình duyệt ở lượt này);
smoke API đã phủ luồng `/confirmations` mà frontend gọi.

Gemini lượt 4: bộ đếm RPD của agent cho key đang dùng lên **25** trong ngày (gồm 5 của lượt 3); không 429. Tổng phần tiếp:
42 (live eval) + 25 = **67**.

**Dọn dữ liệu lượt 4:** khách sạn nháp xóa qua API của chủ (`DELETE /hotels/{id}/draft`, kéo theo nhãn tiện ích). Quét 5 DB theo
id/email/username hai tài khoản, id khách sạn, mã `POOL`/`PARKING`: còn user DB `otps` 2, `user_profiles` 2, `users` 2 và hotel DB
`amenity_catalog` 2. Sao lưu riêng tư, `DELETE … WHERE` trong transaction, đúng 2/2/2/2; quét lại 5 DB: 0; danh mục tiện ích
công khai trở lại `[]`. Redis: xóa khóa `agent:conversation:*` và `auth:refresh*` (tạo trong lượt này, kể cả phiên đăng nhập
admin của test), `dbsize=0`. Mailpit: xóa 2 thư OTP, còn 0. `Down` không xóa volume; Redis/RabbitMQ dừng lại. Bản sao trạng thái:
37 file khớp hash, `.local/batch6b/.env` khác đúng dòng storage đã đổi; bản gốc ở checkout chính không đổi; đã xóa bản sao,
`docker/.env` và junction.

**Lượt 5 (13/12/2026, sau khi người dùng khôi phục dự án Storage):** tên miền Storage phân giải lại; Storage API trả 200 và
có đủ bucket công khai/riêng tư. Storage bật trong bản chép ở worktree như lượt 4. Stack 12/12 healthy (booking/hotel lỗi
SSL handshake tạm thời lúc khởi động rồi tự lên lại).

- Dữ liệu tạo qua API thật: OWNER và CUSTOMER `@example.invalid`; ADMIN tạo `POOL`/`PARKING`; OWNER tạo VILLA ở Đà Lạt với
  2 nhãn tiện ích, 3 giấy tờ giả (PNG trắng ghi rõ là tổng hợp) vào bucket riêng tư, 1 thumbnail, 1 loại phòng (2 phòng khai
  báo); ADMIN duyệt tồn kho, duyệt 2 ánh xạ tiện ích, duyệt và kích hoạt khách sạn. `revision` để duyệt lấy từ
  `GET /hotels/pending/{id}`. Offer công khai ở Đà Lạt: 1.
- `agent-smoke.py --phase7 --check-in 2026-12-20 --check-out 2026-12-22`: **19 PASS**, 1 SKIPPED (`--no-restart`). Gồm tìm
  kiếm có ngày ra thẻ chọn được, chọn khách sạn, `/reads` HOTEL_DETAIL, ROOMS, REVIEWS, ROOM_DETAIL và AVAILABILITY (thẻ ROOM +
  AVAILABILITY), cùng các ca chính sách/lỗi của lượt 3. Help của `--check-in/--check-out` sửa thành `yyyy-mm-dd` cho khớp code.
- `agent-hybrid-smoke.py --phase7` (HYBRID v3): **9 PASS, 0 SKIPPED**. Câu hỏi loại phòng và nhận xét về khách sạn đã chọn
  (ROOM, REVIEW_SUMMARY); câu chính sách; nhãn đúng; `FILTERS` chỉ áp sau `/confirmations`; “sân golf” không áp gì (lượt này
  `UNSUPPORTED`, lượt 4 `NLU_CLARIFICATION`, cả hai đều không áp bộ lọc); P6a/b/c liệt kê 1 kết quả mỗi câu.
- Gemini lượt 5: 9 request, ghi trên bộ đếm của một key khác (người dùng đã đổi key trong môi trường); không 429. Tổng phần
  tiếp: 42 + 25 + 9 = **76**.

**Dọn dữ liệu lượt 5:** thumbnail xóa qua `DELETE /api/hotel/medias/{id}` (API chỉ trả 200 khi Storage xác nhận xóa). 3 giấy tờ
xóa khỏi bucket riêng tư qua Storage API theo đường dẫn đọc từ hàng khách sạn: mỗi lần xóa 1 object, sau đó không còn. Khách
sạn đã duyệt không xóa được qua API, nên xóa theo cách 6A: quét 5 DB theo id/email/username, id khách sạn/phòng/tiện ích/yêu
cầu và mã danh mục, sao lưu riêng tư, `DELETE … WHERE` trong transaction theo thứ tự khóa ngoại, đúng số dòng dự kiến: user DB
`otps` 2, `user_profiles` 2, `users` 2; hotel DB `amenity_mapping_states` 2, `amenity_mapping_request_codes` 2,
`amenity_mapping_requests` 2, `amenity_catalog` 2, `room_inventory_review_states` 1, `room_inventory_review_requests` 1,
`room_types` 1, `hotel_amenities` 2, `hotel_amenity_categories` 1, `hotels` 1. Booking/revenue/regulations không có dòng nào.
Quét lại 5 DB: 0; danh mục tiện ích công khai `[]`, offer Đà Lạt 0. Redis `dbsize=0` sau khi xóa khóa agent và refresh của
lượt này; Mailpit xóa 2 thư OTP, còn 0. `Down` không xóa volume; Redis/RabbitMQ dừng. Bản sao trạng thái: 37 file khớp hash,
`.local/batch6b/.env` khác đúng dòng storage; bản gốc không đổi; đã xóa bản sao, `docker/.env` và junction.

### 11.5 Kiểm chứng

| Lệnh | Kết quả | So với lượt đầu |
| --- | --- | --- |
| `mvn -o -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify` | BUILD SUCCESS: ai-agent-service 1231 test (0 lỗi, 42 skip), ai-agent-eval 646 (0 lỗi, 1 skip) | 1227 → 1231 (+4 test quy tắc 11.2); 644 → 646 (+2 test supported60-v2/gate r2) |
| `mvn -o -B -ntp -pl api-gateway test -Dtest=AgentRouteContractTest` | 6/6 | không đổi |
| `python -m unittest` trong `tools/supabase-runner` | 13 test, OK | thêm assert cho `CHECKINN_HYBRID_V3_ENABLED` |
| Dry run supported60, supported60-v2, read-coverage-v1 (`--contract v3`) | hoàn tất; supported60 và read-coverage-v1 giống từng ca so với trước quy tắc 11.2 | |
| `python docker/agent-smoke.py --help`, `agent-hybrid-smoke.py --help` | chạy được | đã chạy trên stack ở lượt 3 (11.4) |
| `python -m unittest` trong `tools/supabase-runner` sau sửa healthcheck | OK | |

Frontend không đổi ở phần tiếp (PR #40 giữ nguyên commit `b5e1b58`); image frontend đã build được từ nhánh đó và kiểm thử
tay ở lượt 3 (11.4).

### 11.6 Việc còn lại

- Trạng thái riêng tư gốc của runner vẫn đặt `SUPABASE_DEV_STORAGE_MODE=disabled`; lượt 4–5 chỉ bật trong bản chép. Nếu muốn
  stack dev có upload ảnh/giấy tờ thường xuyên, người dùng tự đổi trong bản gốc. Tắt WARP khi chạy stack Supabase.
- Kiểm thử tay nút xác nhận bộ lọc trên frontend chưa làm (smoke API đã phủ luồng `/confirmations`).
- P7-005 và P7-035 (11.3).
- Câu 5–8 (WRITE) ở mục 10 vẫn mở.
