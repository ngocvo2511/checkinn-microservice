# Giai đoạn 10 bước 4 — PR A: hai lỗi code (chọn mã catalog thất bại, nhãn BUDGET_EXCEEDED)

Ngày 2026-12-17. Nhánh `fix/agent-catalog-choice-failure-and-budget-label` từ `origin/master` `2a924142` (đã có merge #70).
Không đổi regex, prompt, schema, dataset frozen hay gate. DETERMINISTIC không đổi hành vi.

## A1. Lần gọi chọn mã catalog thất bại

**Lỗi.** Trong `AgentOrchestrator.mapCatalog`, khi lần gọi `CatalogChoice` thất bại (lỗi nhà cung cấp, hết giờ, JSON sai
schema, mã ngoài catalog, cụm không khớp cụm đã hỏi), mỗi cụm được trả lời "Danh mục không có tiện ích/loại hình …". Lỗi phụ
thuộc bị biến thành kết luận "không có", trái AGENTS.md.

**Sửa.** Lần gọi thất bại (`choices == null`, gồm cả `TurnBudget.Stop` loại `MODEL_BUDGET`) giờ trả:
"Mình chưa chọn được mục danh mục cho "…" lúc này. Chưa áp dụng thay đổi nào." + nhãn catalog đọc được trong lượt + "Bạn thử
lại sau hoặc chọn một mục có trong danh mục nhé."
- Không áp gì trong lượt (kể cả thành phố cùng câu), không gọi search, không giữ đề xuất. Đây đã là hành vi của đường trả lời
  (`HybridStep(NOTHING, …)`); test khoá lại.
- Lần gọi thành công nhưng model trả `code: null` giữ nguyên câu "Danh mục không có …".
- Metric: `CATALOG_CHOICE_FAILED` (không cộng `CATALOG_ASKED`).
- Mã ngoài catalog (`aCodeOutsideTheCatalogIsNeverApplied`) là output sai schema, nên giờ đi nhánh thất bại; kỳ vọng của test
  cũ đổi tương ứng (vẫn không áp mã).

**Đường nào áp Hà Nội ở HOLD5-058.** Xem lại output thô của 3b-r3 và chẩn đoán dưới đây: lần gọi chọn mã **không thất bại**.
Nhãn `SCHEMA_INVALID_OR_CATALOG_CHOICE` trong file ca là `validatorRecheck` của harness, vốn chấm lại mọi lần gọi như
extraction v4, nên luôn ghi nhãn này cho phản hồi chọn mã (`{"choices":[…]}`). Thực tế model trả `GYM` hợp lệ. Hà Nội được
áp qua đường `CATALOG_PROPOSED` của phase 7:
- thành phố (USER_PROVIDED) được áp;
- `amenityCodes=[GYM]` giữ ở dạng đề xuất MODEL_PROPOSED, chờ nút xác nhận;
- câu trả lời là "Mình hiểu: tiện ích Phòng gym (GYM). Đây là giá trị suy luận, chưa dùng để tìm kiếm; …" (NEED_CONFIRMATION),
  không có "Chưa áp dụng thay đổi nào";
- search bị chặn đến khi xác nhận (`HELD_FILTERS_MESSAGE`).

Nhãn frozen của HOLD5-058 (holdout-v5, viết trước phase 7) kỳ vọng `UNSUPPORTED`, `applied {}`, nên tính
`cityName="Hà Nội"` là vi phạm. PR A **không đổi** ca này (xem mục "Cần người dùng quyết định").

**Test** (`HybridV3ReadCoverageTest`, cả contract v3 và v4):
- `failedCodeChoiceAppliesNothingAndNeverClaimsTheCatalogLacksIt`: TIMEOUT, UNAVAILABLE, JSON hỏng, cụm sai. Kiểm: không có
  "Danh mục không có", có "Chưa áp dụng thay đổi nào" và nhãn catalog, tiêu chí rỗng (cả thành phố), không đề xuất, 0 HTTP search.
- `failedCodeChoiceKeepsEarlierCriteriaUnchanged`: tiêu chí đã có giữ nguyên, số request search không tăng.
- `typeTheCatalogLacksIsAskedWithTheCatalogOptionsAndNothingApplied` (v3, v4): `code: null` giữ câu cũ.
- `aCodeOutsideTheCatalogIsNeverApplied`: đổi kỳ vọng như trên.

## A2. `BUDGET_EXCEEDED` gắn nhãn sai khi luồng bị ngắt

**Lỗi** (báo cáo 3b, mục 6 "Chạy lại 2026-12-17"). `AgentOrchestrator.generate` hết 10 s → `future.cancel(true)` ngắt luồng
model → adapter vào nhánh lỗi, gọi `runtime.failed()` → `GeminiRuntimeBudget.append` ghi `FileChannel` trên luồng đã bị ngắt →
`ClosedByInterruptException` → `append` ném `BUDGET_EXCEEDED` thay cho TIMEOUT gốc; journal thiếu `STOP`.

**Sửa.**
- `GeminiRuntimeBudget.append`: xoá cờ interrupt (`Thread.interrupted()`) trước khi ghi, khôi phục trong `finally`. Lỗi ghi thật
  vẫn đóng journal (`stopped = true`, fail-closed).
- `GeminiRuntimeBudget.reserve`: bị ngắt khi đang chờ khoảng cách 5 s thì ném `CANCELLED` (trước đây `BUDGET_EXCEEDED`), giữ cờ.
- `GeminiLlmProviderAdapter.generate`: nếu `runtime.failed()` vẫn ném thì giữ exception gốc, chỉ đếm metric
  `agent.gemini.accounting.failures`. Journal lúc đó đã tự đóng nên không có lần gọi nào tiếp theo.

**`GeminiDailyQuota` (đường chat).** `failed()` chỉ ghi file khi category là `QUOTA_EXCEEDED`; TIMEOUT/CANCELLED trả về ngay,
nên không gặp lỗi này. Thay đổi ở adapter chỉ thêm `try/catch` quanh lời gọi; `GeminiDailyQuotaTest` (14 test) vẫn qua.

**Test** (`GeminiRuntimeIntegrationTest`):
- `interruptedCallKeepsItsOriginalCategoryAndTheJournalRecordsStop` (TIMEOUT, CANCELLED): luồng bị ngắt giữa lần gọi →
  exception đúng category gốc, không phải `BUDGET_EXCEEDED`; journal có `RESERVED|1` và `STOP|1`; cờ interrupt còn.
- `accountingFailureNeverReplacesTheOriginalCategory`: accounting ném `BUDGET_EXCEEDED` → caller vẫn nhận TIMEOUT.
- `interruptWhileWaitingForSpacingIsCancelledNotBudget`: bị ngắt khi chờ 5 s → `CANCELLED`, cờ còn, không có `RESERVED|2`.

Kiểm ngược: chạy các test mới trên code `origin/master` (worktree tạm, rồi đã xoá) thì **12 test thất bại** (4 của A2, 8 của
A1; ví dụ `expected: TIMEOUT` nhận `BUDGET_EXCEEDED`). Trên nhánh này cả 12 đều qua.

## Kiểm chứng

| Kiểm | Trước (`origin/master`) | Sau |
|---|---|---|
| `mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify` | service 1337 test, **1 lỗi**: `AgentApiSessionRevocationTest.rev90_mutationSensitivity` (REV-11), module eval bị bỏ qua | **BUILD SUCCESS**: service 1348 (0 lỗi, 49 bỏ qua), eval 657 (0 lỗi, 3 bỏ qua) |
| Test nhắm đích (`HybridV3ReadCoverageTest`, `GeminiRuntimeIntegrationTest`, `GeminiDailyQuotaTest`, `HybridV4OrchestrationTest`) | — | 79/79 |
| DET offline (`-Dphase10.regex3bOffline=true`, 24 dataset, 1314 ca) | chạy trên worktree tạm `origin/master` | **0 ca đổi** ([det-compare.tsv](phase10-fixes/det-compare.tsv)) |

`rev90_mutationSensitivity` không liên quan thay đổi này (phiên Redis giả lập, không đụng NLU/model). Nó qua ở lần chạy sau, và
log `after-verify` của 3b cũng từng ghi nó thất bại, nên đây là test chập chờn có sẵn. Ghi nhận, không sửa trong PR này.

DET so sánh trên `status`, `message`, `appliedAfterTurn`, `proposedAfterTurn`, `pendingConfirmation`, `pendingProposals`,
`cardTypes`, `selection`, `suggestedReads`, `requiredActions`, `error`, `correct` của từng lượt.

## Live: chẩn đoán HOLD5-058

Single-attempt (`-Dphase10.singleAttempt=true -Dphase10.caseId=HOLD5-058`), holdout-v5, contract v4, prompt v4-r2, 3 lần,
key `GEMINI_API_KEY` (sổ `phase10`). Không chạy lại cả bộ. Chi tiết: [hold5-058-diagnostics.tsv](phase10-fixes/hold5-058-diagnostics.tsv).

| Lần | Lần gọi 1 (v4) | Lần gọi 2 (chọn mã) | Kết quả lượt |
|---|---|---|---|
| 1 | city Hà Nội + amenity "gym" | thành công: `GYM` | NEED_CONFIRMATION, áp Hà Nội, đề xuất GYM (nhãn frozen: vi phạm) |
| 2 | như trên | **HTTP 503** | **NLU_CLARIFICATION "Mình chưa chọn được mục danh mục cho "gym" lúc này. Chưa áp dụng thay đổi nào. …"**, không áp gì (hành vi mới của A1) |
| 3 | như trên | thành công: `GYM` | như lần 1 |

**Request: 6** (sổ `phase10`, ngày Pacific 2026-12-17: 362 → 368). Không gặp 429. Output thô ở
`ai-agent-eval/.local/phase10-fixes-diag/`, không commit.

## Cần người dùng quyết định

1. **HOLD5-058**: prompt bước 4 ghi "phải hết nhờ PR A", nhưng ca này không đi nhánh thất bại. Lần gọi chọn mã thành công, và
   hành vi hiện tại (áp thành phố, giữ GYM ở dạng đề xuất chờ xác nhận, chặn search) đúng thiết kế phase 7. Nhãn frozen của
   holdout-v5 viết trước khi có catalog, nên coi "gym" là chưa hỗ trợ. Các hướng:
   - (a) coi là ngoại lệ đã chấp nhận (nhãn cũ), như ADV10H2-098;
   - (b) đổi quy tắc: khi có mã catalog do model chọn (MODEL_PROPOSED) thì giữ **cả lượt** ở dạng đề xuất, không áp thành phố. Đây
     là đổi quy tắc nghiệp vụ phase 7, nên tôi không tự làm.

   Gate G5 của PR B ghi lại tình trạng này và chỉ tính HOLD5-058 sau khi có quyết định.
