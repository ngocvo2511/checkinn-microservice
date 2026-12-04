# Kế hoạch: Đọc tất định + NLU lai (LLM hiểu, code kiểm) cho ai-agent-service — V1

Ngày lập: 03/12/2026. Phạm vi: `checkinn/ai-agent-service` (+ frontend adapter khi đổi API).
Tài liệu này tự đủ ngữ cảnh để một phiên làm việc mới thực hiện. Đọc `DA1/AGENTS.md` và
`DA1/CLAUDE.md` trước; các ràng buộc ở đó được ưu tiên.

---

## 1. Bối cảnh (đã khảo sát mã nguồn)

Agent là chatbot tìm khách sạn tiếng Việt, chỉ READ. Luồng public:

```
AgentApiController (JWT + Redis revocation)
 → PublicAgentApplication (owner, expectedRevision)
 → MessageIngress (thứ tự, tin mới huỷ tin cũ)
 → AgentOrchestrator.runTurn (NluMode.CONTEXT)
     1. NLU tất định: VietnameseParser (regex) + VietnameseContextResolver
     2. Thiếu tiêu chí → clarification (NEED_DESTINATION / NEED_DATES / NEED_OCCUPANCY)
     3. PolicyExecutor.exposed(): code chọn tool cho phép (ToolId A01..A10)
     4. LLM đề xuất gọi tool → PolicyExecutor.matches() bắt tham số TRÙNG criteria
     5. ToolRegistry → GatewayReadClient: GET qua Gateway
     6. LLM trả {"evidenceIds":[...]} → GroundingGate dựng câu trả lời
 → InMemoryConversationStore.commit
```

### Vấn đề chính cần giải quyết

1. **Vòng LLM (bước 4 & 6) không đưa ra quyết định nào.** `PolicyExecutor.matches()`
   (`orchestration/PolicyExecutor.java`) yêu cầu tham số A01 bằng đúng
   `criteria.searchArguments()`; A02/A03/A04/A05/A09 bị ràng buộc theo scope; bước chọn
   evidence chỉ chọn ID có sẵn. LLM chỉ thêm độ trễ (≤3 lần gọi × ≤10s), chi phí, điểm lỗi.
2. **Với `AGENT_PROVIDER=FAKE` (mặc định), không bao giờ có kết quả thật**:
   `FakeLlmProviderAdapter` trả prose → `GroundingGate.validate` → `GROUNDING_REJECTED`.
3. **NLU regex hẹp**: 8 điểm đến cứng (`nlu/DestinationLabels.reviewedDefaults`), ngày
   `d/M/yyyy`; bản thử LLM trước đây bị `VietnameseExtraction.corroborate()` bắt trùng
   đúng regex nên không thể vượt regex (giải thích kết quả "0/18 incremental").
4. `runTurn` ~290 dòng, nhiều cờ boolean; `VietnameseParser`/`Pattern`/`ObjectMapper`
   tạo lại mỗi lượt; pool model/tool chỉ 2 thread, `SynchronousQueue + AbortPolicy`,
   `GatewayReadClient` maxConnTotal=2 → ≥3 người đồng thời bị từ chối.
5. State chỉ trong RAM; service không có trong Docker; ~3.500 dòng công cụ đánh giá
   Gemini nằm trong `src/main`.

### Nền móng có sẵn nên tận dụng

- `SearchCriteriaState.Origin.MODEL_PROPOSED` đã tồn tại; `confirmed()`/`occupancy()`
  không coi giá trị này là đã xác nhận → hợp cho "LLM đề xuất, người dùng xác nhận".
- `VietnameseExtraction` (schema JSON + parse chặt), `VietnameseHybridRouting`,
  endpoint `/confirmations` (hiện chỉ cho số khách), tool A06 `resolve_locations`.

---

## 2. Quyết định đã chốt

| # | Quyết định | Nội dung |
|---|---|---|
| D1 | Gửi câu chat lên Gemini | **Đồng ý** (giai đoạn 4). Chỉ câu hiện tại, không danh tính/lịch sử; che SĐT/email trước khi gửi. |
| D2 | Lưu hội thoại | **Redis** (giai đoạn 5), không dùng database. Lý do: state ngắn hạn (TTL 30 phút), ghi mỗi lượt, Redis đã được kết nối; agent không phải canonical DB owner, thêm bảng sẽ cần quy trình migration riêng theo AGENTS.md. Dùng prefix riêng `agent:conversation:*` (hoặc Redis DB index riêng), tách khỏi `auth:*`. Không bao giờ ghi/xoá key `auth:*`. |
| D3 | Vòng LLM chọn tool / chọn evidence | **Xoá** sau khi đường tất định ổn định. Giữ hai đường song song làm gấp đôi chi phí test/bảo trì mà không thêm giá trị. Làm 2 bước trong giai đoạn 3: 3a thêm đường tất định làm mặc định, 3b xoá vòng LLM và chuyển test. `LlmProviderAdapter`/Gemini adapter vẫn giữ để dùng cho NLU ở giai đoạn 4. |

---

## 3. Ràng buộc bắt buộc (tóm tắt từ AGENTS.md)

- Không đổi route public `/api/agent/conversations/**`, mã trạng thái, tên trường DTO
  hiện có trong giai đoạn 0–3. Thêm trường mới chỉ khi cần và sửa frontend cùng lúc.
- Giữ nguyên: xác thực JWT + Redis fail-closed, kiểm tra owner, `MessageIngress`
  supersession, `TurnBudget` (deadline/huỷ/giới hạn), `PolicyExecutor` admission,
  `GroundingGate` (câu trả lời chỉ dựng từ evidence thật, không bịa giá/phòng trống).
- Không nới lỏng/xoá assertion chỉ để test xanh. Khi xoá vòng LLM (3b), assertion về
  hành vi nghiệp vụ phải được chuyển sang đường tất định, không bị bỏ.
- Không chạy live Gemini, không đụng Supabase/dữ liệu thật, không ghi đè file evidence
  đã đóng băng trong `Docs/ai-agent/**` (chúng dùng CREATE_NEW). Kết quả mới ghi vào `target/`.
- Không commit/push/stage nếu người dùng chưa yêu cầu. `ai-agent-service/pom.xml` đang có
  thay đổi chưa commit từ trước — không động vào/không revert.
- Không thêm dependency mới nếu không thật cần.

Lệnh (chạy từ `checkinn/`, Java 21):

```powershell
mvn -o -B -ntp -pl ai-agent-service test
mvn -o -B -ntp -pl ai-agent-service -Dtest=ClassName test
mvn -o -B -ntp -pl ai-agent-service package
```

(Bỏ `-o` nếu thiếu dependency trong local repo.)

---

## 4. Giai đoạn 0 — Baseline

1. Chạy toàn bộ test module; ghi số tests/failures/errors/skipped (README ghi 1343 — xác minh lại).
2. Chạy các test đánh giá offline có sẵn (ví dụ `HistoricalEvaluationTest`,
   `VietnameseContextDevelopmentTest`, `VietnameseHybridRoutingTest` nếu có) để có số liệu
   bộ 60 "supported" và 40 challenge. Đọc annotation/README trước, không bật cờ live.
3. Lưu tóm tắt baseline vào `ai-agent-service/target/baseline-phase0.md` (không commit).

**Xong khi:** có con số baseline; không sửa mã nguồn.

---

## 5. Giai đoạn 1 — Tối ưu nhanh (không đổi hành vi)

1. **Cache đối tượng nặng**
   - `nlu/VietnameseParser`: chuyển các regex trong `match(...)` và chuỗi
     `replaceFirst/replaceAll` sang hằng `private static final Pattern`.
   - `nlu/DestinationLabels`: cache `Pattern` theo alias khi khởi tạo (thay `pattern(alias)` mỗi lần).
   - Dùng một instance parser/labels dùng chung (immutable) thay vì `new VietnameseParser()`
     2–3 lần mỗi lượt trong `AgentOrchestrator`; tương tự `VietnameseContextResolver` nếu stateless.
   - `new ObjectMapper()` trong `AgentOrchestrator.modelRequest` và
     `PolicyExecutor.refreshComparisonDetails` → hằng static.
2. **Đồng thời**
   - `AgentOrchestrator.models` và `ToolRegistry.workers`: thay pool 2 thread +
     `SynchronousQueue` bằng executor có giới hạn hợp lý (ví dụ virtual-thread-per-task
     kèm `Semaphore` giới hạn số lời gọi đồng thời toàn process, cấu hình qua properties,
     mặc định ~16–32). Khi vượt giới hạn: vẫn trả lỗi có kiểu như hiện tại (không treo vô hạn).
   - `GatewayReadClient`: `setMaxConnTotal/PerRoute` lấy từ cấu hình (mặc định ~20).
   - Giữ nguyên deadline, polling huỷ 20ms, `future.cancel(true)`, `request.cancel()`.
3. **Cấu hình bind**: `server.address: ${AGENT_SERVER_ADDRESS:127.0.0.1}`.

**Test:** toàn bộ test như baseline; thêm test ~5–8 lượt đồng thời (FAKE provider + tool
handler giả) xác nhận không còn `ADAPTER_BUSY`/`UNAVAILABLE` ở mức tải nhỏ, và vẫn bị chặn
có kiểu khi vượt giới hạn cấu hình.

---

## 6. Giai đoạn 2 — Tách `AgentOrchestrator.runTurn` (không đổi hành vi)

Mục tiêu: chia hàm ~290 dòng thành các bước có kiểu, làm nền cho giai đoạn 3–4.

```java
record TurnPlan(PolicyExecutor.Scope scope, Map<String, SearchCriteriaState.Slot> patch,
                GroundingGate.Answer clarification, ComparisonRouting.Reference comparison,
                boolean automaticBrowse, boolean contextReset, boolean selectContextHotel,
                SelectedTarget retainedSelection, boolean recheck) {}

TurnPlan plan       = resolveNlu(request, mode, previous, uiSelection, budget);   // UI / CONTEXT / DETERMINISTIC / LLM_OFFLINE
SearchCriteriaState criteria = applyCriteria(plan, previous);                     // + BROWSE/SEARCH điều chỉnh
ReadOutcome read    = executeReads(plan, criteria, evidence, budget);             // giai đoạn 3 thay ruột hàm này
ConversationState next = buildNextState(previous, plan, criteria, read);
```

- Có thể tách sang lớp package-private (`TurnNlu`, `TurnStateBuilder`) trong `orchestration/`.
- Thay tên đầy đủ `com.example.aiagent.nlu.*` bằng import.
- Giữ nguyên thứ tự `budget.check()`, kiểm tra `expiresAt`, `lease.commit(next, cancelled)`
  cho CONTEXT/LLM, và mọi đường trả `result(...)` sớm.

**Test:** 100% test hiện có pass, không sửa assertion. Diff test = 0 là tiêu chí chính.

---

## 7. Giai đoạn 3 — Đọc tất định, xoá vòng LLM chọn tool

### 3a. Thêm đường tất định (mặc định)

1. Lớp mới `orchestration/DeterministicReadPlanner`:
   - Từ `Scope` + `SearchCriteriaState` + `EvidenceLedger` sinh `ToolExecutionRequest`
     (cùng kiểu đang dùng) cho các tool `policy.exposed(...)` trả về:
     - SEARCH/BROWSE: A07/A08 nếu cần mã → vòng sau A01 với `criteria.searchArguments()`
       (+ page/size/sort mặc định như `GatewayReadClient`).
     - DETAIL → A02 `{hotelId}`; ROOMS → A03; ROOM_DETAIL → A04 `{roomTypeId}`.
     - AVAILABILITY → A04 (nếu chưa có quan hệ room→hotel) rồi A05 với ngày/số lượng đã xác nhận.
     - REVIEWS → A09 `{hotelIds:[hotelId]}`; LOCATIONS → A06 `{query: cityName}`; CANCELLATION → A10.
     Tham số phải khớp đúng contract trong `resources/tools/read-input-schemas.json`
     và `tools/ToolArguments`.
   - Thực thi qua `policy.executeRound(...)` — KHÔNG gọi `ToolRegistry` trực tiếp — để giữ
     admission, `matches`, chống trùng, budget proposal/round/HTTP.
   - Lặp tối đa `properties.toolRounds()` vòng cho tới khi `exposed` không còn tool mới
     cần gọi (ví dụ A07 → A01, A04 → A05).
2. Chọn evidence bằng code: `GroundingGate.fromEvidence(ledger, criteria, scope)` lấy mọi record
   `CURRENT` trong `EvidenceLedger` (TTL 30s, cùng `criteria.revision()`), `relevant(...)` đúng scope,
   tối đa 6, rồi đi qua đúng logic render/conformance/`INSUFFICIENT_EVIDENCE` hiện có
   (tái sử dụng phần thân của `validate`, chỉ khác nguồn danh sách ID).
   **Quy tắc READ mới mỗi lượt (quyết định 04/12/2026, thay quyết định (a) "dùng lại evidence còn
   CURRENT"):** mỗi tin nhắn/lựa chọn của người dùng phải READ mới cho thực thể được hỏi; không dùng
   evidence của lượt trước thay cho READ dù còn `CURRENT` (đã xoá `DeterministicReadPlanner.reusable`).
   Trong cùng một lượt vẫn chống trùng bằng tập `executed` của `PolicyExecutor`. Điều kiện tiên quyết
   mà `PolicyExecutor.exposed()` gốc không offer lại khi còn hiệu lực được giữ như baseline: catalog
   A07/A08 trước A01, và quan hệ phòng A04 trước A05 (A05 — thực thể được hỏi — luôn đọc mới).
   **Quyết định A04 (04/12/2026): giữ như baseline, không đổi `exposed()`**, vì A05 luôn READ mới và
   `/api/v1/availability/check` tự kiểm tra lại `requirePublished` (phòng/khách sạn active, khách sạn
   `APPROVED`) và `requireInventoryApproved` mỗi lần gọi (`AvailabilityService.getAvailableRoomCount`):
   phòng bị bỏ duyệt trong 30s thì A05 lỗi có kiểu, không bao giờ báo sai là còn phòng; A04 dùng lại chỉ
   mang quan hệ phòng→khách sạn (bất biến) và mô tả/giá cơ sở. Khi A05 lỗi mà A04 còn CURRENT, câu trả
   lời có thể là một phần (fact A04 + lỗi có kiểu), không có khẳng định còn phòng.
   `fromEvidence` chỉ render record mới nhất của cùng tool + tham số chuẩn hoá, để READ lại không nhân
   đôi fact. Tồn phòng (A01 offer, A05 availability) vẫn chỉ `CURRENT` trong lượt đã đọc nó
   (`PREVIOUS_TURN_INVENTORY`). Giữ nguyên các quy tắc bắt buộc READ mới đã có: recheck A05 khi đổi ngày
   (câu trả lời recheck phải có A05 của lượt này) và `freshComparison` (luôn đọc A01 + A02 mới). Một READ
   làm mới thất bại vẫn xoá record thành công cũ cùng tool/tham số (`EvidenceLedger.invalidate`), và câu
   trả lời không bao giờ lùi về evidence cũ.
3. Giữ nguyên xử lý sau vòng đọc: recheck A05, `READ_UNAVAILABLE` khi có lỗi, `ResultSetReferences`,
   chọn hotel A02, so sánh `freshComparison` (vốn đã tất định).
4. Tạm thời có cờ `checkinn.agent.read-execution: DETERMINISTIC|MODEL` (mặc định
   `DETERMINISTIC`) chỉ để chuyển test an toàn; cờ này bị xoá ở 3b.
5. Kết quả mong đợi: `AGENT_PROVIDER=FAKE` vẫn trả kết quả thật; số lần gọi model mỗi lượt = 0.

**Test quy tắc READ mới (3b):** lượt sau luôn READ mới kể cả khi evidence lượt trước còn trong 30s
(1 HTTP, evidence ID mới, chỉ 1 fact — `DeterministicReadTest.nextTurnAlwaysReadsAfreshEvenWhileEarlierEvidenceIsCurrent`);
READ mới thất bại không lùi về evidence cũ dù cũ còn CURRENT (`failedFreshReadNeverFallsBackToEarlierEvidence`);
quá 30s / đổi criteria revision vẫn READ lại; A05 luôn đọc mới (`inventoryIsNeverReusedAcrossTurns`).
Dataset: `deterministic-read-v1/public-api-dataset-v4.json` (PAPI-SEL-001 bước cuối: 1 READ A02) và
`deterministic-read-v1/full-synthetic-development-dataset-v2.json` (DEV-007 → GROUNDED); file v1/v2/v3
không sửa.

**Test 3a:** test mới cho từng intent (SEARCH, BROWSE, DETAIL, ROOMS, ROOM_DETAIL,
AVAILABILITY A04→A05, REVIEWS, CANCELLATION, A07/A08→A01) bằng tool handler giả; kiểm tra
budget, huỷ giữa chừng (supersession), lỗi upstream → `READ_UNAVAILABLE`, không commit evidence
mới khi lượt lỗi. `FullSyntheticE2ETest`, `OrchestrationTest` chạy được ở chế độ tất định.

### 3b. Xoá vòng LLM chọn tool/evidence

1. Xoá trong `AgentOrchestrator`: `POLICY` prompt, `modelRequest(...)`, nhánh
   proposal/selectEvidence/gemini trong vòng lặp, `generate(...)` nếu không còn ai dùng
   cho đường đọc (giữ phần dùng cho `LLM_OFFLINE` extraction — nó sẽ được làm lại ở giai đoạn 4).
2. Xoá cờ `read-execution`. Giữ `LlmProviderAdapter`, `ProviderConfiguration`,
   `GeminiLlmProviderAdapter` (dùng cho NLU giai đoạn 4).
3. `AgentProperties`: `modelRequests`/`toolProposals` vẫn giữ (proposal vẫn được đếm bởi
   `PolicyExecutor`); điều chỉnh validator `isWithinApprovedLimits` nếu cần nhưng không nới giới hạn an toàn.
4. Chuyển test: 8 file đang dùng `FakeLlmProviderAdapter(` — `AgentFoundationTest`,
   `ApprovedDecisionsTest`, `FullSyntheticE2ETest`, `HistoricalEvaluationTest`,
   `LlmVietnameseOfflineTest`, `OrchestrationTest`, `TargetedClosureControlsTest`,
   `ReadToolsTest`. Với mỗi test:
   - Test về **hành vi nghiệp vụ** (kết quả tìm kiếm, clarification, grounding, budget, huỷ,
     ownership) → giữ assertion, bỏ script LLM, chạy qua đường tất định.
   - Test chỉ kiểm tra **giao thức LLM chọn tool** (prose bị từ chối, evidence ID lạ, proposal
     tool không được offer, …) → các bất biến tương ứng chuyển thành test trực tiếp cho
     `PolicyExecutor`/`GroundingGate`; chỉ xoá test khi đường code đó không còn tồn tại, và
     liệt kê rõ trong báo cáo từng test bị xoá + lý do.
   - `LlmVietnameseOfflineTest` (extraction) giữ nguyên cho tới giai đoạn 4.
5. Cập nhật README service: mục "Current" mô tả đường đọc tất định; không xoá lịch sử cũ.

### 3c. Dọn planner/script model trong test

Xoá các planner/script model không bao giờ được gọi trong code Java của test (provider trên đường
READ được thay bằng provider báo lỗi nếu bị gọi); không sửa dataset/oracle đóng băng, không đổi
assertion nghiệp vụ. Giữ các script của đường trích xuất `LLM_OFFLINE` (vẫn được gọi).

**Xong giai đoạn 3 khi:** toàn bộ test pass; số test giảm (nếu có) được giải thích từng cái;
supported60 = 60/60; ContextAcceptanceV2 = 40/40 & 85/85; VietnameseContextEvaluation = 37/40 & 81/85;
FullSyntheticE2E = 8/8 trên dataset v2; Historical 10A = 25/14/0/1 (bằng baseline); một lượt SEARCH
đầy đủ với FAKE trả `GROUNDED`. Chỉ số lệch baseline phải liệt kê từng ca kèm nguyên nhân; không tự
sửa oracle đóng băng.

---

## 8. Các giai đoạn sau (làm trong phiên khác, sau khi 0–3 xong)

### Giai đoạn 4 — NLU lai "LLM hiểu, code kiểm"
- Contract v2 `resources/nlu/vietnamese-extraction-v2.schema.json`: mỗi slot có `value` + `span`
  (đoạn trích nguyên văn); `stay` có `kind: ABSOLUTE|RELATIVE`; mảng `unsupported`.
  Prompt kèm ngày hôm nay (Asia/Ho_Chi_Minh) + tiêu chí hiện tại; không lịch sử/danh tính;
  che SĐT/email trước khi gửi (D1).
- `ExtractionValidator` thay `VietnameseExtraction.corroborate()`: span phải có trong câu
  (sau normalize); `RelativeDateResolver` do code tính ngày ("mai", "cuối tuần này", "15/12");
  số phải parse đúng từ span; suy luận (ví dụ "2 vợ chồng") → `Origin.MODEL_PROPOSED` (cần xác nhận);
  `unsupported` → nói rõ không hỗ trợ; dùng lại validator `SearchCriteriaState.update`.
- Điểm đến qua A06 `resolve_locations` thay 8 nhãn cứng (1 kết quả → dùng; nhiều → hỏi; 0 → báo).
- Định tuyến: bộ lọc an toàn regex → regex trọn vẹn thì dùng luôn → không thì LLM v2 → validator;
  LLM lỗi → kết quả regex hoặc clarification.
- Mở rộng `/confirmations` cho ngày/điểm đến; sửa `checkinn-frontend/lib/api/agent.ts`,
  `components/AgentChat.tsx`.
- Cờ `checkinn.agent.nlu: DETERMINISTIC|HYBRID` (mặc định DETERMINISTIC tới khi đánh giá đạt).
  Mục tiêu: 60/60 giữ nguyên, 40 challenge tăng rõ.

### Giai đoạn 5 — `RedisConversationStore` (D2)
- JSON serialize `ConversationState`, TTL 30 phút trượt, commit CAS theo `revision` bằng Lua.
- Bước 1: một instance, `MessageIngress` vẫn in-memory. Bước 2 (tùy chọn): lease phân tán/sticky routing.
- Bộ chọn store qua cấu hình, mặc định InMemory; Redis outage → lỗi có kiểu, fail closed.

### Giai đoạn 6 — Triển khai & dọn dẹp
- Thêm service vào Docker Compose/`docker/stack.ps1`; Gateway `AGENT_SERVICE_URI` theo tên service;
  giữ exclusion Eureka discovery-locator cho `ai-agent-service`.
- Thông báo lỗi phân biệt (bận/thử lại, không lấy được dữ liệu, chưa hiểu) — thêm trường mới
  (ví dụ `retryable`) vào `PublicAgentView`, giữ `category`; sửa frontend cùng lúc.
- Tách `model/Gemini*Evaluation|Smoke|Campaign|Replay*` + oracle JSON sang module `ai-agent-eval`;
  cập nhật lệnh `-Dloader.main` trong README/Docs; không đụng evidence đã đóng băng.
- Viết lại phần đầu README thành trạng thái hiện tại; chuyển nhật ký batch sang `Docs/ai-agent/HISTORY.md`.

---

## 9. Báo cáo cuối mỗi giai đoạn

- File đã đổi + tóm tắt hành vi thay đổi.
- Lệnh đã chạy và kết quả thật (tests/failures/errors/skipped), so với baseline.
- Test bị sửa/xoá và lý do từng cái.
- Việc bị bỏ qua/chặn và rủi ro còn lại.
