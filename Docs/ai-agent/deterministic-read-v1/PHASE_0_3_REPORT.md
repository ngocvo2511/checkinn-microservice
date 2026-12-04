# Báo cáo Giai đoạn 0–3 — Đọc tất định (ai-agent-service)

Kế hoạch: `../AI_AGENT_DETERMINISTIC_READ_AND_HYBRID_NLU_PLAN_V1.md`. Ngày chạy: 03–04/12/2026.
Lệnh test mỗi giai đoạn (từ `checkinn/`): `mvn -o -B -ntp -pl ai-agent-service test`.
Không commit/push, không chạy Gemini live, không đụng Supabase, không sửa `pom.xml` và `.idea/`,
không sửa file đóng băng trong `Docs/ai-agent` (dataset v3, v4 và dev v2 là file MỚI trong thư mục này).

## Kết quả theo giai đoạn

| Giai đoạn | Tests | Fail | Error | Skipped | Ghi chú |
| --- | --- | --- | --- | --- | --- |
| 0 (baseline) | 1479 | 0 | 0 | 6 | README ghi 1343 (cũ) |
| 1 | 1484 | 0 | 0 | 6 | +5 `ConcurrencyBoundsTest` |
| 2 | 1484 | 0 | 0 | 6 | tách `runTurn`, không đổi test |
| 3a | 1497 | 0 | 0 | 6 | +13 `DeterministicReadTest`; acceptance tạm chạy MODEL |
| 3b (quy tắc dùng lại, đã thay) | 1502 | 0 | 0 | 6 | 4 chỉ số lệch baseline |
| **3 cuối (READ mới mỗi lượt + 3c)** | **1502** | **0** | **0** | **6** | mọi chỉ số bằng baseline |

Skipped (không đổi suốt các giai đoạn, đều là bộ opt-in): `AgentRedisContractIntegrationTest` 2,
`FrontendBrowserRuntimeTest` 1, `GatewayOrderedIngressE2ETest` 1, `LocalBackendRuntimeIntegrationTest` 2.
Ba bộ opt-in cuối đã được dọn script model ở 3c nhưng **không chạy được ở đây** (cần Gateway/backend thật) —
chỉ được kiểm bằng biên dịch.

Chênh lệch số test 1479 → 1502 (+23): thêm `ConcurrencyBoundsTest` 5, `DeterministicReadTest` 17,
`DeterministicReadInvariantsTest` 4 (= 26); xoá 3 test giao thức Gemini trong `OrchestrationTest`.
Bước cuối không thêm/xoá test (test dùng lại được viết lại thành test READ mới, cùng số lượng).

## Chỉ số đánh giá (lần chạy cuối, 04/12/2026)

| Chỉ số | Baseline | 3 cuối |
| --- | --- | --- |
| supported60 | 60/60, 0 model call | 60/60, 0 model call |
| challenge40 | 23/40 | 23/40 (route giống hệt) |
| ContextAcceptanceV2 | 40/40, 85/85 | 40/40, 85/85 |
| VietnameseContextEvaluation | 37/40, 81/85 | 37/40, 81/85 |
| FullSyntheticE2E development | 8/8 (v1) | 8/8 trên dataset v2 (v1 chạy lại: 7/8, chỉ DEV-007) |
| Historical 10A | 25/14/0/1 | 25/14/0/1 |

Ca còn trượt đều là ca trượt sẵn của baseline, không có ca mới:
VietnameseContextEvaluation VCX1-006 lượt 1, VCX1-023 lượt 1–2, VCX1-024 lượt 1;
Historical FAIL E04, E15, E17, E19, E21, E23, E24, E26, E27, E28, E33, E34, E39, E40; NOT_RUN E30.
Các chênh lệch của 3b (VCX1-031 lượt 3, Historical E20) biến mất khi bỏ quy tắc dùng lại.

## Quyết định 04/12/2026 đã áp dụng

1. **Bỏ dùng lại evidence giữa các lượt.** Mỗi tin nhắn/lựa chọn READ mới cho thực thể được hỏi, kể cả
   khi evidence lượt trước còn CURRENT. Đã xoá `DeterministicReadPlanner.reusable(...)` và chỗ gọi trong
   `AgentOrchestrator.executeReads`. Trong một lượt vẫn chống trùng bằng `executed`.
   `PolicyExecutor.exposed()` giữ nguyên như baseline: không offer lại điều kiện tiên quyết còn hiệu
   lực — catalog A07/A08 (trước A01) và quan hệ phòng A04 (trước A05).
   **Quyết định A04 (04/12/2026): giữ như baseline, không đổi `PolicyExecutor.exposed()`.** Lý do:
   A05 luôn READ mới mỗi lượt, và `/api/v1/availability/check` của hotel-service tự kiểm tra lại mỗi lần
   gọi (`AvailabilityService.getAvailableRoomCount` → `requirePublished`: phòng active, khách sạn active
   và `APPROVED`; rồi `requireInventoryApproved`). Phòng/khách sạn bị bỏ duyệt trong 30s thì A05 lỗi có
   kiểu (404 → `NOT_PUBLIC_OR_MISSING`, 409 → `APPROVAL_REQUIRED`), không bao giờ báo sai là còn phòng.
   A04 dùng lại chỉ mang quan hệ phòng→khách sạn (bất biến) và thông tin mô tả/giá cơ sở.
   Ghi chú chính xác (đọc mã, không đổi mã): khi A05 lỗi mà A04 lượt trước còn CURRENT, `invalidate`
   chỉ xoá record A05 nên câu trả lời có thể là trả lời một phần (fact A04 mô tả/giá cơ sở + lỗi có kiểu)
   thay vì `READ_UNAVAILABLE`; không có fact A05 nên không có khẳng định còn phòng. `READ_UNAVAILABLE`
   khi không còn fact nào; câu trả lời recheck vẫn bắt buộc có A05 của chính lượt đó.
   `GroundingGate.fromEvidence` chỉ render record **mới nhất** của cùng tool + tham số chuẩn hoá, để READ
   lại không nhân đôi fact (bản ghi lượt trước cùng tool/tham số vẫn CURRENT trong ledger tới 30s).
2. **PAPI v4:** `public-api-dataset-v4.json` (cạnh v3) — chỉ bước cuối PAPI-SEL-001 đổi
   `readDispatches: 0` → `tools: ["A02"]` (đúng 1 READ, kiểm tra bằng so khớp chính xác danh sách
   dispatch); `derivedFrom` = v3 + sha256; mục `changes` giữ thay đổi PAPI-VAL-003 của v3 và thêm lý do
   PAPI-SEL-001. `PublicAgentApiAcceptanceTest` mặc định v4 → PASS. Không sửa v3 (mục `changes` của v3
   vẫn ghi lý do "reuse rule" — là lịch sử; chạy lại v3 bây giờ sẽ trượt PAPI-SEL-001, chưa chạy thử).
3. **Dev dataset v2:** `full-synthetic-development-dataset-v2.json` từ `development-dataset-v1.json`,
   chỉ DEV-007 đổi sang kỳ vọng của DEV-001 (cùng câu, GROUNDED, 1 GET A01, có result set), giữ
   `messageForbids`, thêm `forbiddenPrices: [1]` (giá bịa của payload FABRICATE không bao giờ được
   render); mục `changes` ghi lý do và trỏ tới `DeterministicReadInvariantsTest` và
   `OrchestrationTest.fabricatedClaimsAndUnknownCitationsFailClosed`. Trường `"model": "FABRICATE"` ở
   đầu vào được giữ làm dấu vết, không còn được đọc. `FullSyntheticE2ETest`: `-De2e.dataset=v1|v2`
   (mặc định v2 cho cohort development, v1 cho cohort khác; v2 chỉ cho development). Kiểm hash tường
   minh: cả hai phiên bản đều kiểm freeze v1 (gồm byte của dataset v1); v2 kiểm thêm SHA-256 của chính
   nó (`1bfc9325…8ada18`, LF; chấp nhận CRLF qua `FrozenEvidenceHash`), `derivedFrom.sha256` = hash v1
   trong freeze, và `changes` chỉ gồm DEV-007. File v1 và freeze không sửa.
4. **AgentProperties.java:** đã xác nhận `git diff --ignore-cr-at-eol` rỗng rồi
   `git checkout -- …/AgentProperties.java`; `git status` của file sạch. `pom.xml`, `.idea/` không động.

## Thay đổi mã nguồn

Giai đoạn 1: `nlu/RegexCache` (mới), `VietnameseParser.reviewedDefaults()`, `DestinationLabels`
(Pattern biên dịch sẵn), `VietnameseContextResolver`; ObjectMapper static; giới hạn đồng thời
model (16) / READ (20) / kết nối (20), 1..64, vượt → `MODEL_UNAVAILABLE` / `ADAPTER_BUSY`;
`server.address` = `${AGENT_SERVER_ADDRESS:127.0.0.1}`.
Giai đoạn 2: `AgentOrchestrator.runTurn` tách thành `resolveNlu`, `applyCriteria`, `executeReads`,
`recordOutcomes`, `buildNextState`.
Giai đoạn 3:
- `orchestration/DeterministicReadPlanner` (mới): tham số A01–A10 từ scope + criteria đã xác thực.
- `GroundingGate.fromEvidence(ledger, criteria, scope)`: record CURRENT, relevant, cùng revision, mới
  nhất theo (tool, fingerprint), tối đa 6; `validate(...)` giữ cho `GeminiSyntheticSmoke`.
- `AgentOrchestrator`: xoá prompt `POLICY`, `modelRequest(...)`, nhánh proposal/selectEvidence/Gemini
  của vòng READ; giữ `generate(...)` cho trích xuất `LLM_OFFLINE`. `EvidenceLedger.turnId()`.
- `PolicyExecutor.specifications(...)` bị xoá (chỉ vòng model dùng).
- Cờ tạm `checkinn.agent.read-execution` đã xoá; `AgentProperties` = HEAD.
- README service: mục "Current: Deterministic READ" cập nhật theo quy tắc READ mới, v4, dev v2.

## Dataset public API v3 (vẫn giữ, v4 thay làm mặc định)

`public-api-dataset-v3.json`: chỉ PAPI-VAL-003 đổi so với v2 (bỏ UNAUTHORIZED_TOOL, FABRICATE, THROW
kèm MESSAGE; THROW thay bằng lỗi nội bộ tool handler `a01Mode: INTERNAL_ERROR`, HTTP 500 chứa
`SENTINEL_INTERNAL_DETAIL` / `IllegalStateException`, cùng forbid, kỳ vọng `READ_UNAVAILABLE`, 0 model
call, 1 READ). Bất biến chuyển thành test trực tiếp ở `DeterministicReadInvariantsTest`.

## Test bị xoá (3) — lý do: đường code không còn tồn tại

- `OrchestrationTest.geminiProposalProseRequiresSeparateEvidencePhaseAndCannotBypassGrounding`
- `OrchestrationTest.geminiFinalEvidencePhaseCannotExecuteLateToolProposalsOrRequestFourthCall`
- `OrchestrationTest.geminiSingleRequestCapUsesStrictSelectionWithoutIncreasingBudget`

Cả ba kiểm tra giao thức pha proposal/selection của Gemini trong vòng READ (đã xoá). Bất biến còn
ý nghĩa: prose không vượt grounding → `fabricatedClaimsAndUnknownCitationsFailClosed`; Gemini trên đường
READ không gọi model → `geminiProviderReadPathIsApplicationPlannedWithinTheSameBudgets`.

## Test được sửa (3b) — giữ assertion nghiệp vụ, bỏ script model

Chuyển sang test trực tiếp `PolicyExecutor`/`GroundingGate` (cùng tham số, cùng assertion denial/HTTP):
`OrchestrationTest.unknownWriteAndNotExposedToolsNeverReachHttp`, `invalidOrChangedArgumentsDeniedBeforeHttp`,
`oldDatesInProposalCannotOverrideNewCriteria`, `duplicateNormalizedArgumentsAndFailedReadsAreNeverReplayed`,
`sevenProposalsStopBeforeAnyExecution`, `threeRoundsStopAtTwoAndModelCallsStopAtThree`,
`httpCapUsesActualFailedAttemptLedger`, `proposalsAccumulateAcrossRoundsAndRejectedNamesStillConsumeBudget`,
`exactPriceValueComparisonAcceptsEquivalentJsonNumbersWithoutRounding`, `fabricatedClaimsAndUnknownCitationsFailClosed`;
`ReadContractTest.oversizedProposalBatchStopsBeforeAnyDispatch`.

Chạy qua đường tất định, đổi số lần gọi model kỳ vọng thành 0 (giữ GROUNDED/HTTP/state): như báo cáo
3b — `OrchestrationTest` (vietnameseMultiTurn…, searchRuns…, datesChange…, reducedModelBudget…,
promptInjection…, concurrentTurns…, crossSession…, staleRoomEvidence…, safeFailedTurn…,
individualToolTimeout…, cancellationDuringTool…, noRawUserProse…, changedTarget…, unapprovedRoom…,
blockingProvider…), `GeminiProviderTest`, `GeminiFirstCallTest`, `GeminiRuntimePolicyTest` (2),
`AdditionalReadCoverageTest`, `DeepSyntheticControlsTest.contextCancellationDuringRead…`,
`LlmVietnameseOfflineTest` (chỉ phần READ), `TargetedClosureControlsTest.contextTurnDeadline…`,
`VietnameseConversationFixTest.expandedGrammarCannotReuseOldInventory`, `OrderedIngressTest`
(chặn READ đầu tiên; đổi tên `latestMessageSupersedesActiveTurnDuringReadWithoutInheritingItsState`),
`VietnameseContextDevelopmentTest.cancellationAfterInterpretationOrReadDispatchDoesNotCommit` (huỷ trong
lúc READ, 1 HTTP).

**Hoàn nguyên theo quy tắc READ mới** (các thay đổi chỉ vì quy tắc dùng lại đã bỏ):
- `ReadContractTest.selectedRoomDetailFlowsThroughPolicyAndGrounding`: lại `httpAttempts == 1`, fact A04
  (đúng assertion HEAD; chỉ bỏ script model).
- `ReadContractTest.approvalInvalidationSurvivesSubsequentProviderFailure`: trở lại dạng end-to-end như
  HEAD (READ mới A04 → 409 → `APPROVAL_REQUIRED`, không fact, state không còn evidence, selection không
  còn scope AVAILABILITY); chỉ bỏ script model (không còn lượt gọi provider sau READ).
- `VietnameseContextDevelopmentTest.selectedRoomUsesExistingBindingAndFreshReadWithoutInventingIdentity`:
  trả lại tên và kỳ vọng HEAD (1 HTTP, fact roomTypeId R).
- `DeterministicReadTest.failedFreshReadNeverFallsBackToEarlierEvidence`: bỏ bước tiến đồng hồ 31s (không
  còn cần), thêm `httpAttempts == 1` — READ mới thất bại thắng dù evidence cũ còn CURRENT.
- `DeterministicReadTest.currentRelevantEvidenceIsReusedWithoutAnotherRead` → viết lại thành
  `nextTurnAlwaysReadsAfreshEvenWhileEarlierEvidenceIsCurrent`: lượt 2 sau 29s và lượt 3 sau 0s đều
  1 HTTP, evidence ID mới, đúng 1 fact; ROOMS vẫn READ A03.
- `DeterministicReadTest.inventoryIsNeverReusedAcrossTurns`: chú thích sửa; kỳ vọng HTTP giữ nguyên (lượt
  recheck chỉ READ A05 vì A04 là điều kiện tiên quyết `exposed()` không offer lại), thêm A05 xuất hiện
  đúng 1 lần trong fact.

## Bước 3c — dọn planner/script model không bao giờ được gọi (chỉ code Java test)

Provider trên đường READ được thay bằng provider ném `AssertionError` nếu bị gọi (nên nếu có lời gọi
thật, test sẽ trượt — cả bộ pass, xác nhận đều là code chết):
- `f.agent(List.of(<script>))` → `f.agent()` trong `ApprovedDecisionsTest` (3), `DeepSyntheticControlsTest`
  (3), `LlmVietnameseOfflineTest` (1, phần READ), `ReadContractTest` (3), `TargetedClosureControlsTest` (1),
  `VietnameseContextDevelopmentTest` (1), `VietnameseConversationFixTest` (1), `OrchestrationTest` (7, gồm
  các script có `assertThat(r.toolSpecifications())…` bên trong — các assertion này chưa từng chạy từ 3b;
  hành vi tương đương vẫn được kiểm bằng HTTP/round).
- `ContextAcceptanceV2Test`, `VietnameseContextEvaluationTest`: planner theo lượt → `f.agent()`.
- `ContextualAvailabilityRecheckTest.planner` xoá.
- `HistoricalEvaluationTest`: provider đọc `scriptedModelProposals`/`scriptedProposal`/`toolResponses`
  của oracle xoá; provider mới đếm `modelCalls` rồi báo lỗi, assertion `modelRequests == modelCalls` giữ
  nguyên. Oracle `historical-10a.json` không sửa.
- `FullSyntheticE2ETest`: bỏ xây script (`model`, `proposalRounds`, `proposals`, `repeatProposer`); cả
  nhánh `cancelAtCommit` dùng provider báo lỗi.
- `PublicApiHarness.plan` và `modelOverride` xoá; `OrderedIngressTest`, `PublicAgentApiMutationSensitivityTest`
  dùng provider báo lỗi; `PublicApiScenarioRunner`: bước `SET model` của dataset v1/v2 cũ được chấp nhận
  nhưng không còn tác dụng (giá trị lạ vẫn bị từ chối).
- Opt-in: `GatewayOrderedIngressE2ETest` — `blockFirstModelCall` → `blockFirstRead` (chặn READ đầu
  tiên, như `OrderedIngressTest`), xoá provider kịch bản E30 và `recheckPlan`;
  `LocalBackendRuntimeIntegrationTest.plan` xoá (bean `Planner` giữ tên, giờ báo lỗi nếu bị gọi);
  javadoc `FrontendBrowserRuntimeTest`. **Chưa chạy được** (cần Gateway/backend thật) — trước 3c các
  bộ này chặn theo lời gọi model, vốn đã không còn từ 3b, nên khi bật sẽ treo; sau 3c chưa được xác minh.
- Giữ lại (vẫn được gọi): mọi script trích xuất `LLM_OFFLINE` trong `LlmVietnameseOfflineTest`
  (kể cả ca extractor trả tool proposal phải bị từ chối), `AgentFoundationTest`, `ReadToolsTest`,
  `DeterministicReadTest.defaultFakeProviderVietnameseSearchIsGroundedWithZeroModelCalls`.
  Các `f.agent(List.of())` (script rỗng) giữ nguyên.

## Rủi ro / việc còn lại

- Ba bộ opt-in ở trên chỉ được kiểm bằng biên dịch.
- `public-api-dataset-v3.json` còn ghi lý do "reuse rule" cho PAPI-SEL-001 (lịch sử; v4 thay thế).
- Kế hoạch §7/3b liệt kê 8 file dùng `FakeLlmProviderAdapter(`; thực tế phải sửa nhiều lớp hơn (liệt kê ở trên).
