# Phase 4 — NLU lai (HYBRID) — Báo cáo

Ngày: 2026-12-04. Kế hoạch: [AI_AGENT_DETERMINISTIC_READ_AND_HYBRID_NLU_PLAN_V1.md](../AI_AGENT_DETERMINISTIC_READ_AND_HYBRID_NLU_PLAN_V1.md) §8.
Nhánh: `checkinn` `feat/ai-agent-hybrid-nlu` (từ `origin/master` c6f4bb0), `checkinn-frontend` `feat/ai-agent-hybrid-nlu` (từ `origin/main` 06e811e). **Chưa commit/push/PR.**

> **Vị trí báo cáo.** Yêu cầu ghi vào `Docs/ai-agent/hybrid-nlu-v1/PHASE_4_REPORT.md`, nhưng `hybrid-nlu-v1/` là thư mục evidence đóng băng ngày 2026-11-28 và `hybrid-nlu-v1/verify.py` quét toàn bộ thư mục đó (`OUT.rglob('*')`) để lập manifest. Thêm file vào đó sẽ làm thay đổi kết quả của script đóng băng, nên báo cáo và evidence mới được ghi vào thư mục mới `Docs/ai-agent/hybrid-nlu-phase4-v1/`. Không file nào trong `hybrid-nlu-v1/` bị sửa. Tên file cũng tránh chuỗi `HYBRID` ở `Docs/ai-agent/` vì `verify.py` glob `*HYBRID*.md` ở đó.

## 1. Quyết định nghiệp vụ (đã hỏi và được trả lời)

| Câu hỏi | Quyết định |
| --- | --- |
| "cuối tuần này" | T7 → CN (1 đêm). Nếu hôm nay đã là T7/CN → hỏi lại, không đoán. |
| Ngày nào áp dụng thẳng, ngày nào cần xác nhận | Áp dụng: hôm nay/mai/ngày kia và ngày đầy đủ có năm. `MODEL_PROPOSED` (phải xác nhận): ngày không có năm, cuối tuần, "N ngày nữa". |
| A06 trả 1 kết quả | `cityName` = tên chuẩn A06 (không dùng cityId/provinceId). |

## 2. Thay đổi

### Backend (`checkinn/ai-agent-service`)

| File | Thay đổi |
| --- | --- |
| `config/AgentProperties.java` | Cờ `nlu: DETERMINISTIC \| HYBRID`, mặc định DETERMINISTIC; giữ constructor 13 tham số cũ. |
| `resources/application.yml` | `checkinn.agent.nlu: ${AGENT_NLU:DETERMINISTIC}`. |
| `resources/nlu/vietnamese-extraction-v2.schema.json` (mới) | Contract v2: mỗi slot `{value, span, inferred}`; `stay.kind ABSOLUTE\|RELATIVE`; mảng `unsupported`. |
| `nlu/HybridExtraction.java` (mới) | Prompt v2. Payload gửi model chỉ có `today` (Asia/Ho_Chi_Minh), `timeZone`, `currentCriteria` (allowlist) và câu hiện tại đã che PII; không có lịch sử hay danh tính. Parser JSON chặt (khóa chính xác, trùng khóa, token thừa, ≤8 KiB). |
| `nlu/PiiRedactor.java` (mới) | Che email → `[EMAIL]`, số điện thoại → `[SĐT]` trước khi gửi (D1). |
| `nlu/RelativeDateResolver.java` (mới) | Code tự tính ngày theo lịch dân sự HCM. Ngày tương đối và tuyệt đối đều tính từ span; năm cuộn khi checkOut < checkIn. |
| `nlu/ExtractionValidator.java` (mới) | Thay `corroborate()` trên đường HYBRID: span phải nằm trong câu; số đọc lại từ span; ngày do code tính phải khớp; `inferred` → `MODEL_PROPOSED`; phát hiện ràng buộc không hỗ trợ bị model bỏ sót; "N người" mơ hồ → hỏi lại; cuối cùng gọi lại `SearchCriteriaState.update`. |
| `orchestration/AgentOrchestrator.java` | Thứ tự: bộ lọc an toàn regex → fast path regex (0 lần gọi model) → LLM v2 → validator. Lỗi, timeout, JSON hỏng → kết quả regex/hỏi lại. Đích đến được resolve qua A06 (1 → dùng, nhiều → hỏi, 0 → báo không tìm thấy, lỗi A06 → `READ_UNAVAILABLE` và không commit). Tôn trọng `TurnBudget`. Metric `agent.nlu.hybrid{outcome}`. |
| `orchestration/TrustedCriteriaConfirmation.java` | Thêm `Kind` STAY_DATES / DESTINATION (mặc định OCCUPANCY như cũ). |
| `orchestration/PublicAgentView.java` | `Conversation.pendingProposals` (mới, chỉ thêm) và `requiredActions` `CONFIRM_STAY_DATES` / `CONFIRM_DESTINATION`. |
| `orchestration/PublicAgentApplication.java` | `confirmStayDates`, `confirmDestination`; phải khớp chính xác đề xuất đang chờ. |
| `api/AgentApiRequests.java`, `api/AgentApiController.java` | `/confirmations` nhận thêm `confirmationType` `STAY_DATES` / `DESTINATION`. Body occupancy cũ vẫn đi đường cũ với lỗi như cũ. |

### Frontend (`checkinn-frontend`)

| File | Thay đổi |
| --- | --- |
| `lib/api/agent.ts` | Kiểu `PendingProposal`; validate `pendingProposals` (khóa chính xác, ngày hợp lệ và checkIn < checkOut, ≤2, không trùng loại; trường được phép vắng); body xác nhận STAY_DATES / DESTINATION. |
| `lib/agent-session.ts` | Xác nhận phải trùng đề xuất server đang chờ; nhãn lịch sử. |
| `components/AgentChat.tsx` | Hiển thị đề xuất và nút xác nhận, tiếng Việt, ngày dd/MM/yyyy. |
| `tests/agent-session.test.mjs` | +2 test. |

Chỉ thêm trường; không trường nào bị đổi hay xóa.

### Test mới (chỉ thêm; không sửa/xóa test nào)

- `nlu/HybridExtractionValidatorTest` (32), gồm:
  - span giả, số lệch, ngày sai;
  - prompt injection;
  - 15 dạng JSON hỏng;
  - nội dung prompt (che PII, đúng khóa, có `today`).
- `orchestration/HybridNluOrchestrationTest` (12), gồm:
  - timeout, model chậm, model không khả dụng, JSON hỏng, văn xuôi, tool call → fallback an toàn;
  - A06 (1 / nhiều / 0 / 503);
  - luồng xác nhận đầy đủ;
  - DETERMINISTIC gọi model 0 lần.
- `api/AgentApiConfirmationRequestsTest` (11).
- `orchestration/HybridChallengeFlowTest` (1) và dữ liệu `src/test/resources/nlu/hybrid-challenge40-scripted-v2.json`.

## 3. Lệnh đã chạy và kết quả

**Sai lệch so với lệnh yêu cầu.** `mvn -o -B -ntp -pl ai-agent-service test` lỗi ở bước reactor offline: các module `transport-service` và `tour-service` cần `testcontainers-bom 1.21.4`, chưa có trong cache. Vì vậy chạy `mvn -o -B -ntp -f ai-agent-service/pom.xml test` (từ `checkinn/`) — cùng module, không qua reactor. Không bỏ `-o` để tải phụ thuộc.

### Backend — chế độ mặc định DETERMINISTIC

| Chỉ số | Baseline | Phase 4 |
| --- | --- | --- |
| Tổng test | 1502 / 0 fail / 0 error / 6 skip | 1558 / 0 / 0 / 6 (1502 cũ + 56 mới) |
| supported60 | 60/60, 0 lần gọi model | 60/60, 0 lần gọi model |
| challenge40 (extraction-level, `context-routing-regression.json`) | 23/40 | 23/40 |
| ContextAcceptanceV2 | 40/40 & 85/85 | 40/40 & 85/85 |
| VietnameseContextEvaluation | 37/40 & 81/85 (fail VCX1-006/023/024) | 37/40 & 81/85 (fail VCX1-006/023/024) |
| FullSyntheticE2E development | 8/8 & 14/14 | 8/8 & 14/14 |
| Historical | 25 / 14 / 0 / 1 | 25 / 14 / 0 / 1 |

**Ghi chú về tổng test.**
- Lần chạy đầy đủ thứ nhất có 1 fail: `AgentApiRedisClientFailureTest.connectionRefusedFailsClosedFast`, giới hạn thời gian thực 3000 ms, đo được 3158 ms khi chạy chung cả suite.
- Test này chạy riêng thì đạt 2/2. Nó không đi qua code NLU (lỗi Redis xảy ra trước orchestrator).
- Kết quả lần chạy đầy đủ thứ hai: xem §3.1.

### 3.1 Lần chạy đầy đủ thứ hai

`mvn -o -B -ntp -f ai-agent-service/pom.xml test`: **Tests run: 1558, Failures: 0, Errors: 0, Skipped: 6, BUILD SUCCESS**. Mọi chỉ số ở bảng trên được đọc lại từ lần chạy này (supported60 60/60 với 0 lần gọi model, challenge40 23/40, 40/40 & 85/85, 37/40 & 81/85 với VCX1-006/023/024, 8/8 & 14/14, 25/14/0/1) và trùng baseline. `AgentApiRedisClientFailureTest` đạt ở lần này; đó là test phụ thuộc thời gian thực, có thể chập chờn khi máy tải nặng.

### Frontend

| Lệnh | Kết quả |
| --- | --- |
| `npm run lint` | 0 error, 149 warning. Tất cả warning nằm ở file không bị sửa; `npx eslint` trên 4 file đã sửa: sạch. |
| `npx tsc --noEmit --incremental false` | exit 0 |
| `npm run test:regression` | 274/274 pass |

Chưa chạy Playwright (`npm run test:browser`): không thuộc lệnh được yêu cầu.

## 4. challenge40 với model giả lập — FLOW TEST, KHÔNG phải bằng chứng chất lượng

`HybridChallengeFlowTest` chạy 40 câu đóng băng (chỉ đọc `hybrid-nlu-v1/challenge40-v1.json`) qua orchestrator với hai kịch bản model **do chính người triển khai viết** (biết trước đáp án):

- "oracle": trả lời đúng.
- "naive": cố tình sai — bịa số người, JSON hỏng, span giả, bỏ ràng buộc, bỏ qua phủ định, suy diễn "3 người", giá không rõ phạm vi.

| Chạy | Exact /40 | Lần gọi model | Không exact |
| --- | --- | --- | --- |
| DETERMINISTIC | 22 | 0 | — |
| HYBRID + oracle script | 38 | 26 | VHY1-025, 036 (fast path giữ checkIn một phần như baseline) |
| HYBRID + naive script | 35 | 26 | VHY1-002, 005, 010: bị chặn, fallback hỏi lại an toàn. VHY1-025, 036: như trên. |

Cách đọc bảng:
- Chỉ số "exact" ở đây là mức orchestrator (tiêu chí đã áp dụng), khác chỉ số extraction 23/40 ở §3.
- Con số 38/40 chỉ chứng minh **luồng** (định tuyến, validator, A06, xác nhận) hoạt động khi model trả lời đúng. Nó **không** chứng minh Gemini thật làm tốt hơn.
- Điều kiểm chứng được là phía an toàn: với các câu đi qua model trong kịch bản naive, không giá trị sai nào được áp dụng mà không qua xác nhận (test assert).
- 26 lần gọi bao gồm VHY1-037 (`MODEL_UNSCRIPTED_FALLBACK`): câu này vẫn đi qua model vì không thuộc nhóm ứng viên selection/comparison bị loại trừ. Model không có script → fallback hỏi lại.

Evidence: [hybrid-challenge40-flow-v1.json](hybrid-challenge40-flow-v1.json).

## 5. Đề xuất chạy live Gemini trên challenge40 (CHƯA chạy — người dùng quyết định)

Harness cũ `GeminiHybridEvaluation --live` dùng contract v1 và campaign `.local/hybrid-nlu-v1` đã **sealed** (README: "do not repeat --live"), nên **không** dùng lại được cho v2. Hiện chưa có harness live cho contract v2.

Đề xuất (chưa viết code):
- Thêm chế độ opt-in vào `HybridChallengeFlowTest`, chỉ bật khi `CHECKINN_HYBRID_LIVE_TEST=1`. Chế độ này dùng `LlmProviderAdapter` Gemini thật qua các guard hiện có (`AGENT_GEMINI_*`: reviewed model id, giới hạn request/token/USD).
- Mỗi câu gọi model tối đa 1 lần, không retry.
- Ghi kết quả CREATE_NEW vào `Docs/ai-agent/hybrid-nlu-phase4-v1/live-gemini-challenge40-v1.json`.

Khi đã có harness, lệnh dự kiến (từ `checkinn/`, PowerShell; tự đặt API key):

```powershell
$env:CHECKINN_HYBRID_LIVE_TEST='1'; $env:AGENT_PROVIDER='GEMINI'; $env:AGENT_GEMINI_LIVE_ENABLED='true'; $env:AGENT_GEMINI_MAX_RUN_REQUESTS='40'; $env:AGENT_GEMINI_MAX_EXPOSURE_USD='<giới hạn>'; $env:GEMINI_API_KEY='<key của bạn>'
mvn -o -B -ntp -f ai-agent-service/pom.xml '-Dtest=HybridChallengeFlowTest' test
```

Chi phí: tối đa 26 lần gọi (số câu không đi fast path). Kết quả live chỉ đo một model, một lần chạy, trên dataset đã biết; không phải bằng chứng tổng quát.

## 6. Bỏ qua, chặn và rủi ro còn lại

1. **`corroborate()` và đường `LLM_OFFLINE` được giữ nguyên.** Validator chỉ thay chúng trên đường HYBRID mới, vì các harness/test đánh giá offline cũ (và các số baseline) phụ thuộc vào chúng. Gỡ bỏ cần một quyết định riêng.
2. **Thay đổi ngữ nghĩa.** `pendingOccupancy` không còn loại trừ tuple có origin `MODEL_PROPOSED`, để số người do model suy ra có thể được xác nhận qua `/confirmations`. `confirmOccupancy` lưu các slot là `USER_PROVIDED` từ giá trị yêu cầu (bằng tuple server). Mọi test cũ vẫn đạt.
3. **Ngân sách HTTP.** A06 thêm 1 HTTP/vòng. Khi lượt cũng cần A07/A08, có thể chạm giới hạn 2 vòng sớm hơn; hiện trả lời an toàn (`READ_UNAVAILABLE` / hỏi lại), chưa đo trên dữ liệu thật.
4. **Che PII quá mức.** Regex điện thoại có thể che cả số 9–15 chữ số không phải SĐT (giá đã viết liền như `1500000` có 7 chữ số nên không bị ảnh hưởng). Hệ quả chỉ là model nhận ít thông tin hơn; giá vẫn do code đọc từ câu gốc.
5. **Ràng buộc không hỗ trợ.** Danh sách `KNOWN_UNSUPPORTED` hữu hạn. Một ràng buộc ngoài danh sách mà model thật bỏ sót sẽ không bị phát hiện (các trường giá trị vẫn được kiểm tra từ span).
6. **Không chạy:** các suite opt-in (`CHECKINN_*_TEST`, `BATCH5B_ACCEPTANCE`), Playwright, Gemini thật, stack Docker. Không có bằng chứng full-stack hay provider thật.
7. **Test chưa thêm.** Không có test HYBRID-equivalence trên ContextAcceptanceV2 với model luôn trả CLARIFY. Đường HYBRID chỉ được kiểm bằng test riêng ở §2.
8. **Không đụng:** `.idea/`, thay đổi có sẵn trong `ai-agent-service/pom.xml`, các file evidence đóng băng.

## 7. Sửa sau review (2026-12-05)

Các mục 1–6 ở trên là kết quả vòng đầu và được giữ nguyên làm bản ghi. Mục này ghi lại phần sửa theo review và kết quả chạy lại.

### 7.1 Lỗi 1 — đề xuất thiếu bộ tạo ngõ cụt

**Nguyên nhân.**
- Nhánh HYBRID trả `NEED_CONFIRMATION` khi có bất kỳ giá trị `MODEL_PROPOSED` nào, kể cả khi bộ giá trị chưa đủ. View chỉ tạo hành động xác nhận cho bộ đủ (`OCCUPANCY` cần đủ 3 giá trị, `STAY_DATES` cần đủ 2 ngày), nên `requiredActions` rỗng.
- Ở câu sau, `SearchCriteriaState.update` thay cả nhóm (số khách, hoặc ngày) và resolver regex chỉ mang theo giá trị đã xác nhận. Vì vậy giá trị đề xuất đang giữ bị xóa (`adults` thành `null`).
- "ở 2 đêm" không thuộc ngữ pháp regex.

**Sửa** (`AgentOrchestrator`, chỉ áp dụng khi `nlu=HYBRID`):
- `proposalAnswer` thay `confirmationQuestion`. Trạng thái tiêu chí *sau* lượt này quyết định câu trả lời:
  - đề xuất đủ bộ → `NEED_CONFIRMATION`, view có `CONFIRM_OCCUPANCY` / `CONFIRM_STAY_DATES` / `CONFIRM_DESTINATION`;
  - thiếu số khách → `NEED_OCCUPANCY`, giữ giá trị đã hiểu và hỏi đúng phần thiếu ("Bạn đi mấy phòng, có trẻ em không?", "Bạn đi mấy phòng?", "Có trẻ em đi cùng không?");
  - thiếu ngày → `NEED_DATES`, hỏi "Bạn ở mấy đêm hoặc trả phòng ngày nào?" hoặc "Bạn nhận phòng ngày nào?".
- `carryProposals`: khi câu sau (fast path regex hoặc model) sửa cùng nhóm mà không nói lại thành viên đang được đề xuất, thành viên đó được mang theo nguyên giá trị, vẫn `MODEL_PROPOSED`. Thành viên người dùng nói giá trị mới thì giá trị mới thắng. Câu sửa nhóm khác không đụng tới đề xuất.
- `stayCompletion` + `RelativeDateResolver.nightsReply`: khi server đang giữ một ngày nhận phòng đề xuất chưa có ngày trả, câu trả lời chỉ gồm độ dài lưu trú ("ở 2 đêm", "hai đêm nhé"; 1..30 đêm) cho ra checkOut = checkIn + N. Cả cặp vẫn `MODEL_PROPOSED` và không gọi model (metric `STAY_COMPLETED`). Không có đề xuất đang giữ thì câu này không được dùng.
- Phòng thủ thêm ở `PublicAgentView.build`: nếu trạng thái là `NEED_CONFIRMATION` mà không có hành động `CONFIRM_*` thì đổi thành `NLU_CLARIFICATION` + `REPHRASE`. Với code hiện tại nhánh này không bao giờ được chạm tới.
- Giá trị đề xuất vẫn không được dùng cho READ: `confirmed()` và `occupancy()` vẫn loại `MODEL_PROPOSED`; test assert không có request `offers` nào.

### 7.2 Lỗi 2 — "mai" trong địa danh

`RelativeDateResolver.expresses` cho TODAY / TOMORROW / DAY_AFTER_TOMORROW (các giá trị áp dụng thẳng, không cần xác nhận) giờ yêu cầu **toàn bộ span** là cụm thời gian. Có thể có tiền tố "từ / vào / bắt đầu từ" và buổi trong ngày, ví dụ "mai", "ngày mai", "sáng mai", "tối mai", "từ ngày mai". Span có chữ khác ("Mai Châu", "Hoa Mai", "mai đi Mai Châu") → `DATE_MISMATCH` → câu trả lời model bị từ chối và fallback hỏi lại.

### 7.3 Mục 3 (tùy chọn, đã làm) — "28/12 - 2/1/2027"

Ngày nhận phòng thiếu năm lấy năm của ngày trả, lùi 1 năm nếu khi đó ngày nhận rơi sau ngày trả. Ví dụ "28/12 - 2/1/2027" → 2026-12-28 → 2027-01-02. Kết quả vẫn là `MODEL_PROPOSED` vì năm không được nói rõ.

### 7.4 Test thêm (chỉ thêm; không sửa/xóa test nào)

- `HybridExtractionValidatorTest` +3:
  - `tomorrowOnlyWhenTheSpanIsExactlyTheTimePhrase`;
  - `crossYearRangeTakesTheCheckOutYearMinusOne`;
  - `nightsReplyIsOnlyABareLengthOfStay`.
- `HybridNluOrchestrationTest` +6 (hội thoại nhiều lượt; MutableClock 2026-11-22):
  - `partialCoupleProposalAsksForRoomsAndChildrenThenOffersTheFullTuple` — case a: `NEED_OCCUPANCY` + `PROVIDE_OCCUPANCY`, rồi "1 phòng, không có trẻ em" (fast path) → `NEED_CONFIRMATION`, `pendingConfirmation` (2,0,1), `CONFIRM_OCCUPANCY`, xác nhận thành công.
  - `restatedAdultsReplaceTheHeldProposal`.
  - `inDaysCheckInProposalAsksForTheStayLengthThenOffersTheStayPair` — case b, IN_DAYS: `NEED_DATES` + `PROVIDE_DATES`, `pendingProposals` rỗng. Câu đổi điểm đến không xóa checkIn đề xuất. "ở 2 đêm" → `CONFIRM_STAY_DATES` 25→27/11, xác nhận thành công.
  - `yearlessCheckInProposalIsCompletedByAFastPathCheckOut` — case b, không năm: "trả phòng ngày 17/12/2026" (fast path) → `CONFIRM_STAY_DATES`, xác nhận thành công.
  - `yearlessCheckInPlusNightsReplyOffersTheStayPair`.
  - `nightsReplyWithoutAHeldProposalIsNotCompleted`.
- Mọi lượt trong các test trên đều kiểm tra không có ngõ cụt: `NEED_CONFIRMATION` ⇒ có `CONFIRM_*`, và `requiredActions` không rỗng.

### 7.5 Kết quả chạy lại

Lệnh backend: `mvn -o -B -ntp -f ai-agent-service/pom.xml test`, cùng lý do dùng `-f` như §3.

**Backend, chế độ mặc định DETERMINISTIC:** Tests run **1567**, Failures 0, Errors 0, Skipped 6, BUILD SUCCESS (1558 + 9 test mới). Các chỉ số khác giữ đúng baseline:

| Chỉ số | Kết quả |
| --- | --- |
| supported60 | 60/60, 0 lần gọi model |
| challenge40 (extraction) | 23/40 |
| ContextAcceptanceV2 | 40/40 & 85/85 |
| VietnameseContextEvaluation | 37/40 & 81/85 (fail VCX1-006/023/024) |
| FullSyntheticE2E development | 8/8 & 14/14 |
| Historical | 25/14/0/1 |

**Flow test challenge40:** không đổi so với §4 — DETERMINISTIC 22/40, oracle 38/40, naive 35/40, 26 lần gọi model; từng dòng giống hệt [hybrid-challenge40-flow-v1.json](hybrid-challenge40-flow-v1.json). Vẫn chỉ là flow test, không phải bằng chứng chất lượng.

**Frontend:** không có thay đổi frontend trong vòng sửa này; lệnh vẫn được chạy lại. `npm run lint` 0 error (149 warning ở file không sửa), `npx tsc --noEmit --incremental false` exit 0, `npm run test:regression` 274/274. Các status mới dùng trong vòng này (`NEED_OCCUPANCY`, `NEED_DATES`) là status đã có sẵn, kèm `PROVIDE_OCCUPANCY` / `PROVIDE_DATES`.

**Rủi ro còn lại sau review:**
- `nightsReply` chỉ nhận câu trả lời gồm đúng độ dài lưu trú. Câu kết hợp ("ở 2 đêm, 2 người lớn") vẫn đi qua regex/model như trước và không hoàn tất cặp ngày.
- Model trả về chỉ checkOut thiếu năm ("trả phòng 17/12") ở lượt sau chưa có test riêng.
- `carryProposals` mang giá trị đề xuất theo cả khi người dùng chỉ sửa một thành viên khác cùng nhóm. Đây là đúng yêu cầu review; người dùng muốn bỏ giá trị đó cần nói giá trị mới hoặc bắt đầu tìm lại.
