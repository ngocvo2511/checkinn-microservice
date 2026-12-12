# AI Agent — giai đoạn 6B: tách code đánh giá Gemini sang `ai-agent-eval` (V1, 12/12/2026)

Nhánh `refactor/ai-agent-eval-module`, tách từ `origin/master` `b2758cd` (đã có PR #53 và #59).
Không gọi Gemini, không đọc `GEMINI_API_KEY`, không đụng 5 biến xác nhận, không sửa evidence đóng băng.

## 1. Kết quả

| | Trước (`origin/master`) | Sau |
| --- | --- | --- |
| `ai-agent-service/src/main`: file | 121 | 87 |
| `ai-agent-service/src/main`: dòng Java | 12 303 | 8 646 |
| Boot jar: class trong `BOOT-INF/classes` | 279 | 203 |
| Boot jar: resource trong `BOOT-INF/classes` | 11 | 6 |
| Boot jar: kích thước | 49 803 176 B | 49 525 203 B |
| `ai-agent-service/README.md` | 809 dòng | 190 dòng (+ `HISTORY.md` 829 dòng) |
| Test (tests / failures / errors / skipped) | 1832 / 0 / 0 / 43 | service 1190/0/0/42 + eval 642/0/0/1 = **1832 / 0 / 0 / 43** |

Đã chuyển sang `ai-agent-eval`: 29 class main (10/11 class có `main`), 30 class test, 5 resource main và 7 resource
test, tất cả bằng `git mv`, giữ nguyên byte trong commit chuyển (71 file `R100`). So với `origin/master`: 70 `R100` và
`GeminiLocalEvaluation` `R097`, vì commit trước đó thay thân `sanitizeResponse` bằng một lời gọi. Hành vi runtime không đổi. Thay đổi code duy
nhất trong service là chuyển nguyên văn `sanitizeResponse` (mục 2.2).

## 2. Phân loại class

### 2.1 Cách làm

1. `jdeps -verbose:class` trên `ai-agent-service/target/classes` (đồ thị cấp class, gộp class lồng `$` vào class
   ngoài), hợp với tham chiếu theo tên trong mã nguồn đã bỏ comment và chuỗi. Bước này bắt hằng số compile-time mà
   bytecode đã inline.
2. Gốc runtime: `AiAgentApplication`; các class `@Configuration`, `@Component`, `@RestController`,
   `@RestControllerAdvice`; các `@ConfigurationProperties` được bật (`AgentProperties`, `GeminiProperties`,
   `GeminiRuntimeProperties`). Mọi class được `application.yml` bind đều nằm trong các gốc này.
   `GeminiSmokeApproval` chỉ được bật trong cấu hình riêng của CLI smoke, nhưng runtime vẫn với tới nó qua hằng
   `MODEL`.
3. Kết quả trên `origin/master`: 94/110 class reachable. Nguyên nhân: `GeminiHttpTransport` (runtime) gọi
   `GeminiLocalEvaluation.sanitizeResponse`, kéo theo toàn bộ đồ thị đánh giá local (14 class).
4. Sau khi chuyển hàm đó (mục 2.2), còn 80 class reachable. Tập chuyển gồm 29 class: 14 class không còn reachable
   cộng 15 class vốn không reachable. Kiểm tra lại: các class bị xóa khỏi boot jar trùng **đúng** 29 class này
   (`removed == moveset: True`).
5. Test: một test chuyển nếu nó, trực tiếp hoặc qua helper test, phụ thuộc vào một class đã chuyển (30 class). Các
   test còn lại không phụ thuộc gì vào tập chuyển. Test ở module eval dùng 3 helper của service (`OrchestrationTest`,
   `GeminiProviderTest`, `VietnameseExtractionPreflightTest`) qua test-jar.

### 2.2 Tiện ích runtime lấy từ class đánh giá

`GeminiHttpTransport` (runtime) gọi `GeminiLocalEvaluation.sanitizeResponse(body, key)`, hàm che key và token trong
body lỗi. Thân hàm được chuyển **nguyên văn** vào `GeminiHttpTransport`. `GeminiLocalEvaluation.sanitizeResponse`
được giữ lại, chỉ gọi sang hàm mới, nên caller và test không đổi. Hai class vẫn package-private, không mở rộng
visibility.

Không tách `GeminiSyntheticSmoke`: mọi constructor của `GeminiLlmProviderAdapter` nhận
`GeminiSyntheticSmoke.FirstCallPermit`. Permit này có constructor private và chỉ `authorize(...)` cấp được. Tách nó ra
phải đổi tên kiểu mà test dùng và ranh giới cấp permit, không phải một thay đổi nhỏ. Vì vậy `GeminiSyntheticSmoke`
(class `main` thứ 11) và `GeminiDebugSession` (chỉ nó dùng) ở lại.

### 2.3 Bảng class `src/main/java`

| Package | Class | Kết quả | Lý do |
| --- | --- | --- | --- |
| `model` | `GeminiAuthorizedExtraction` | chuyển | Không reachable từ runtime; dùng bởi `GeminiInitialSmokeOperator` |
| `model` | `GeminiCampaignApproval` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvaluationPreflight`, `GeminiEvaluationRunner` |
| `model` | `GeminiEvaluationCampaign` | chuyển | Không reachable từ runtime; dùng bởi `GeminiCampaignApproval`, `GeminiEvaluationPreflight`, `GeminiEvaluationRunner` |
| `model` | `GeminiEvaluationDataset` | chuyển | Không reachable từ runtime; dùng bởi `GeminiCampaignApproval`, `GeminiEvaluationPreflight`, `GeminiEvaluationRunner`, `GeminiEvidenceEvaluation`… |
| `model` | `GeminiEvaluationMetrics` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvaluationRunner`, `GeminiLocalEvaluation` |
| `model` | `GeminiEvaluationPreflight` | chuyển | CLI đánh giá (`main`); dùng bởi `GeminiInitialSmokeOperator` |
| `model` | `GeminiEvaluationRunner` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvaluationCampaign`, `GeminiEvaluationPreflight` |
| `model` | `GeminiEvidenceEvaluation` | chuyển | CLI đánh giá (`main`); dùng bởi `GeminiHybridEvaluation`, `GeminiLocalFallbackEvaluation` |
| `model` | `GeminiExtractionJournal` | chuyển | Không reachable từ runtime; dùng bởi `GeminiExtractionSession` |
| `model` | `GeminiExtractionProtocol` | chuyển | Không reachable từ runtime; dùng bởi `GeminiAuthorizedExtraction`, `GeminiCampaignApproval`, `GeminiEvaluationCampaign`, `GeminiEvaluationDataset`… |
| `model` | `GeminiExtractionSession` | chuyển | Không reachable từ runtime; dùng bởi `GeminiAuthorizedExtraction`, `GeminiEvaluationPreflight`, `GeminiExtractionJournal`, `GeminiExtractionSmoke`… |
| `model` | `GeminiExtractionSmoke` | chuyển | Không reachable từ runtime; dùng bởi `GeminiAuthorizedExtraction`, `GeminiEvaluationRunner`, `GeminiHistoricalReplay`, `GeminiHybridReplay`… |
| `model` | `GeminiHistoricalReplay` | chuyển | CLI đánh giá (`main`) |
| `model` | `GeminiHybridEvaluation` | chuyển | CLI đánh giá (`main`); dùng bởi `GeminiLocalFallbackEvaluation` |
| `model` | `GeminiHybridReplay` | chuyển | CLI đánh giá (`main`) |
| `model` | `GeminiInitialSmokeOperator` | chuyển | CLI đánh giá (`main`) |
| `model` | `GeminiLocalEvaluation` | chuyển | Chỉ được runtime dùng qua `sanitizeResponse`; hàm này chuyển nguyên văn vào `GeminiHttpTransport` (commit đầu), class còn lại là CLI đánh giá |
| `model` | `GeminiLocalExtractionContract` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvidenceEvaluation`, `GeminiHybridEvaluation`, `GeminiLocalEvaluation`, `GeminiLocalFallbackEvaluation`… |
| `model` | `GeminiLocalFailurePolicy` | chuyển | Không reachable từ runtime; dùng bởi `GeminiLocalEvaluation`, `GeminiLocalFallbackEvaluation` |
| `model` | `GeminiLocalFallbackEvaluation` | chuyển | CLI đánh giá (`main`); dùng bởi `GeminiEvidenceEvaluation`, `GeminiHybridEvaluation`, `GeminiQualityEvaluation` |
| `model` | `GeminiLocalModelFallback` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvidenceEvaluation`, `GeminiHybridEvaluation`, `GeminiLocalFallbackEvaluation`, `GeminiQualityEvaluation` |
| `model` | `GeminiLocalModelProfile` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvidenceEvaluation`, `GeminiExtractionProtocol`, `GeminiExtractionSmoke`, `GeminiHybridEvaluation`… |
| `model` | `GeminiOperatorApproval` | chuyển | Không reachable từ runtime; dùng bởi `GeminiAuthorizedExtraction`, `GeminiCampaignApproval`, `GeminiEvaluationCampaign`, `GeminiEvaluationDataset`… |
| `model` | `GeminiQualityEvaluation` | chuyển | CLI đánh giá (`main`); dùng bởi `GeminiEvidenceEvaluation`, `GeminiHybridEvaluation`, `GeminiHybridReplay`, `GeminiLocalFallbackEvaluation` |
| `model` | `GeminiSemanticReplay` | chuyển | CLI đánh giá (`main`) |
| `model` | `GeminiSharedAllocation` | chuyển | Không reachable từ runtime; dùng bởi `GeminiAuthorizedExtraction`, `GeminiCampaignApproval`, `GeminiEvaluationDataset`, `GeminiEvaluationPreflight`… |
| `model` | `VietnameseEvidenceCompiler` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvidenceEvaluation`, `GeminiHybridEvaluation`, `GeminiHybridReplay`, `GeminiLocalExtractionContract`… |
| `model` | `VietnameseHybridRouting` | chuyển | Không reachable từ runtime; dùng bởi `GeminiHybridEvaluation`, `GeminiHybridReplay`, `GeminiLocalFallbackEvaluation` |
| `model` | `VietnameseSemanticCompiler` | chuyển | Không reachable từ runtime; dùng bởi `GeminiEvidenceEvaluation`, `GeminiLocalEvaluation`, `GeminiLocalExtractionContract`, `GeminiLocalFallbackEvaluation`… |
| `(root)` | `AiAgentApplication` | ở lại | Reachable: `AiAgentApplication` |
| `api` | `AgentApiController` | ở lại | Reachable: `AgentApiController` |
| `api` | `AgentApiErrors` | ở lại | Reachable: `AgentApiErrors` |
| `api` | `AgentApiRequests` | ở lại | Reachable: `AgentApiRequests` ← `AgentApiController` |
| `api` | `AgentApiSecurityConfiguration` | ở lại | Reachable: `AgentApiSecurityConfiguration` |
| `api` | `AgentSessionValidation` | ở lại | Reachable: `AgentSessionValidation` ← `AgentApiSecurityConfiguration` |
| `api` | `BoundedBodyFilter` | ở lại | Reachable: `BoundedBodyFilter` ← `AgentApiSecurityConfiguration` |
| `api` | `SessionStateLookup` | ở lại | Reachable: `SessionStateLookup` ← `AgentApiSecurityConfiguration` |
| `config` | `AgentProperties` | ở lại | Reachable: `AgentProperties` |
| `model` | `FakeLlmProviderAdapter` | ở lại | Runtime: `ProviderConfiguration` tạo khi `AGENT_PROVIDER=FAKE` (mặc định) |
| `model` | `GeminiBudget` | ở lại | Reachable: `GeminiBudget` ← `ProviderConfiguration` |
| `model` | `GeminiDailyQuota` | ở lại | Runtime: bộ đếm RPD do `ProviderConfiguration` tạo |
| `model` | `GeminiDebugSession` | ở lại | Ở lại: chỉ `GeminiSyntheticSmoke` (ở lại) dùng |
| `model` | `GeminiHttpTransport` | ở lại | Runtime (transport Gemini); nhận thêm `sanitizeResponse` từ `GeminiLocalEvaluation`, thân hàm không đổi |
| `model` | `GeminiLlmProviderAdapter` | ở lại | Reachable: `GeminiLlmProviderAdapter` ← `ProviderConfiguration` |
| `model` | `GeminiProperties` | ở lại | Reachable: `GeminiProperties` |
| `model` | `GeminiRequestProtocol` | ở lại | Runtime: adapter chuẩn bị request |
| `model` | `GeminiRuntimeAccounting` | ở lại | Reachable: `GeminiRuntimeAccounting` ← `ProviderConfiguration` |
| `model` | `GeminiRuntimeBudget` | ở lại | Runtime: adapter (journal campaign) dùng |
| `model` | `GeminiRuntimeProperties` | ở lại | Reachable: `GeminiRuntimeProperties` |
| `model` | `GeminiSmokeApproval` | ở lại | Runtime: `GeminiProperties`/adapter dùng hằng `MODEL` |
| `model` | `GeminiSmokeDiagnostics` | ở lại | Reachable: `GeminiSmokeDiagnostics` ← `ProviderConfiguration` |
| `model` | `GeminiSmokeWire` | ở lại | Runtime: `GeminiLlmProviderAdapter$GuardedSdkTransport` dùng |
| `model` | `GeminiSyntheticSmoke` | ở lại | Ở lại dù có `main`: `GeminiLlmProviderAdapter` (runtime) nhận `GeminiSyntheticSmoke.FirstCallPermit` trong constructor; permit có constructor private nên tách ra phải đổi tên kiểu mà test dùng và ranh giới cấp permit, không phải thay đổi nhỏ |
| `model` | `LlmProviderAdapter` | ở lại | Reachable: `LlmProviderAdapter` ← `ProviderConfiguration` |
| `model` | `ProviderConfiguration` | ở lại | Reachable: `ProviderConfiguration` |
| `model` | `ProviderException` | ở lại | Reachable: `ProviderException` ← `ProviderConfiguration` |
| `model` | `SyntheticGeminiFixtures` | ở lại | Runtime: `GeminiLlmProviderAdapter.fixture`/`FirstCallPermit` dùng request tổng hợp |
| `model` | `UnavailableNluProvider` | ở lại | Reachable: `UnavailableNluProvider` ← `ProviderConfiguration` |
| `nlu` | `ComparisonRouting` | ở lại | Reachable: `ComparisonRouting` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `DestinationLabels` | ở lại | Reachable: `DestinationLabels` ← `ExtractionValidator` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `ExtractionProposal` | ở lại | Reachable: `ExtractionProposal` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `ExtractionValidator` | ở lại | Reachable: `ExtractionValidator` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `HybridExtraction` | ở lại | Reachable: `HybridExtraction` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `PiiRedactor` | ở lại | Reachable: `PiiRedactor` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `PriceExpressions` | ở lại | Reachable: `PriceExpressions` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `ReadIntentRouting` | ở lại | Reachable: `ReadIntentRouting` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `RegexCache` | ở lại | Reachable: `RegexCache` ← `RelativeDateResolver` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `RelativeDateResolver` | ở lại | Reachable: `RelativeDateResolver` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `VietnameseContextResolver` | ở lại | Reachable: `VietnameseContextResolver` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `VietnameseExtraction` | ở lại | Reachable: `VietnameseExtraction` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `VietnameseNumbers` | ở lại | Reachable: `VietnameseNumbers` ← `ExtractionValidator` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `VietnameseParser` | ở lại | Reachable: `VietnameseParser` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `nlu` | `VietnameseSecurityPreflight` | ở lại | Reachable: `VietnameseSecurityPreflight` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `observability` | `RequestCorrelationFilter` | ở lại | Reachable: `RequestCorrelationFilter` |
| `orchestration` | `AgentOrchestrator` | ở lại | Reachable: `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `orchestration` | `ConversationCommitRules` | ở lại | Reachable: `ConversationCommitRules` ← `InMemoryConversationStore` ← `OrchestrationConfiguration` |
| `orchestration` | `ConversationState` | ở lại | Reachable: `ConversationState` ← `PublicAgentApplication` ← `AgentApiController` |
| `orchestration` | `ConversationStateCodec` | ở lại | Reachable: `ConversationStateCodec` ← `RedisConversationStore` ← `OrchestrationConfiguration` |
| `orchestration` | `ConversationStore` | ở lại | Reachable: `ConversationStore` ← `OrchestrationConfiguration` |
| `orchestration` | `ConversationStoreUnavailable` | ở lại | Reachable: `ConversationStoreUnavailable` ← `AgentApiErrors` |
| `orchestration` | `DeterministicReadPlanner` | ở lại | Reachable: `DeterministicReadPlanner` ← `AgentOrchestrator` ← `OrchestrationConfiguration` |
| `orchestration` | `EvidenceLedger` | ở lại | Reachable: `EvidenceLedger` ← `PublicAgentView` ← `AgentApiController` |
| `orchestration` | `GroundingGate` | ở lại | Reachable: `GroundingGate` ← `PublicAgentApplication` ← `AgentApiController` |
| `orchestration` | `InMemoryConversationStore` | ở lại | Reachable: `InMemoryConversationStore` ← `OrchestrationConfiguration` |
| `orchestration` | `MessageIngress` | ở lại | Reachable: `MessageIngress` ← `PublicAgentApplication` ← `AgentApiController` |
| `orchestration` | `OrchestrationConfiguration` | ở lại | Reachable: `OrchestrationConfiguration` |
| `orchestration` | `PendingClarification` | ở lại | Reachable: `PendingClarification` ← `PublicAgentView` ← `AgentApiController` |
| `orchestration` | `PolicyExecutor` | ở lại | Reachable: `PolicyExecutor` ← `PublicAgentView` ← `AgentApiController` |
| `orchestration` | `PublicAgentApplication` | ở lại | Reachable: `PublicAgentApplication` ← `AgentApiController` |
| `orchestration` | `PublicAgentView` | ở lại | Reachable: `PublicAgentView` ← `AgentApiController` |
| `orchestration` | `ReadComparison` | ở lại | Không reachable và không ai dùng (kể cả test), nhưng không phải code đánh giá: ở lại, không xóa (ngoài phạm vi) |
| `orchestration` | `RedisConversationStore` | ở lại | Reachable: `RedisConversationStore` ← `OrchestrationConfiguration` |
| `orchestration` | `ResponseSemantics` | ở lại | Reachable: `ResponseSemantics` ← `PublicAgentView` ← `AgentApiController` |
| `orchestration` | `ResultSetReferences` | ở lại | Reachable: `ResultSetReferences` ← `PublicAgentView` ← `AgentApiController` |
| `orchestration` | `RetryClassification` | ở lại | Reachable: `RetryClassification` ← `AgentApiErrors` |
| `orchestration` | `SearchCriteriaState` | ở lại | Reachable: `SearchCriteriaState` ← `PublicAgentApplication` ← `AgentApiController` |
| `orchestration` | `SelectedTarget` | ở lại | Reachable: `SelectedTarget` ← `PublicAgentApplication` ← `AgentApiController` |
| `orchestration` | `TrustedCriteriaConfirmation` | ở lại | Reachable: `TrustedCriteriaConfirmation` ← `PublicAgentApplication` ← `AgentApiController` |
| `orchestration` | `TurnBudget` | ở lại | Reachable: `TurnBudget` ← `PublicAgentApplication` ← `AgentApiController` |
| `tools` | `GatewayReadClient` | ở lại | Reachable: `GatewayReadClient` ← `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `ReadToolConfiguration` | ở lại | Reachable: `ReadToolConfiguration` |
| `tools` | `ToolArguments` | ở lại | Reachable: `ToolArguments` ← `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `ToolError` | ở lại | Reachable: `ToolError` ← `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `ToolExecutionContext` | ở lại | Reachable: `ToolExecutionContext` ← `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `ToolFailure` | ở lại | Reachable: `ToolFailure` ← `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `ToolId` | ở lại | Reachable: `ToolId` ← `PublicAgentView` ← `AgentApiController` |
| `tools` | `ToolProjection` | ở lại | Reachable: `ToolProjection` ← `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `ToolRegistry` | ở lại | Reachable: `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `ToolResult` | ở lại | Reachable: `ToolResult` ← `ToolRegistry` ← `OrchestrationConfiguration` |
| `tools` | `UpstreamErrors` | ở lại | Reachable: `UpstreamErrors` ← `ToolRegistry` ← `OrchestrationConfiguration` |

### 2.4 Test đã chuyển (30)

`GeminiAllocationChild`, `GeminiCampaignExecutionTest`, `GeminiCompatibilityTest`, `GeminiEvaluationCampaignTest`,
`GeminiEvaluationMetricsTest`, `GeminiEvaluationOperatorToolTest`, `GeminiEvaluationReviewTest`,
`GeminiEvaluationTestSupport`, `GeminiEvidenceTimeoutTest`, `GeminiExtractionUnblockTest`,
`GeminiInitialSmokeOperatorTest`, `GeminiLocalEvaluationTest`, `GeminiLocalFailurePolicyTest`,
`GeminiLocalModelFallbackTest`, `GeminiNluQualityTest`, `GeminiOperatorAuthorizationTest`,
`GeminiSharedAllocationTest`, `GeminiSmokeSequenceTest`, `HybridLiveEvaluation`, `HybridLiveEvaluationEntryTest`,
`HybridLiveEvaluationTest`, `HybridLiveGemini`, `HybridLiveGeminiTest`, `HybridLiveSummary`,
`VietnameseContextRoutingRegressionTest`, `VietnameseCorroborationFixTest`, `VietnameseEvidenceCompilerTest`,
`VietnameseHybridRoutingTest`, `VietnameseSemanticCompilerTest`, `VietnameseSemanticQualityTest`.

Không test nào bị sửa assertion, xóa, hay đánh `@Disabled`. Hai file test của service có thay đổi, chỉ ở đường dẫn:

- `FrozenEvidenceHash.checkout(key)` (mới): ánh xạ khóa manifest đóng băng `ai-agent-service/src/.../gemini/...` của
  12 resource đã chuyển sang `ai-agent-eval/src/...`. Khóa khác giữ nguyên.
- `FullSyntheticE2ETest`: đọc byte qua `FrozenEvidenceHash.checkout(e.getKey())` thay cho `e.getKey()`. Manifest
  `Docs/ai-agent/full-synthetic-e2e-v1/*-freeze-v1.json`, hash và phép so sánh không đổi. Riêng điều kiện
  `e.getKey().equals("ai-agent-service/src/main/resources/gemini/local-development-oracle-v1.json")` vẫn so trên khóa.

## 3. Resource đã chuyển

Cùng đường dẫn classpath (`/gemini/...`). SHA-256 của file trong worktree và blob trong `HEAD` đều bằng hash trước khi chuyển.

| Đường dẫn cũ | Đường dẫn mới | SHA-256 |
| --- | --- | --- |
| `ai-agent-service/src/main/resources/gemini/extraction-candidates-v1.json` | `ai-agent-eval/src/main/resources/gemini/extraction-candidates-v1.json` | `7188532021d1c2151ccf0cc611cc49a437bb2dd53a26306bf66eba60cfcc75a3` |
| `ai-agent-service/src/main/resources/gemini/local-development-oracle-v1.json` | `ai-agent-eval/src/main/resources/gemini/local-development-oracle-v1.json` | `3789ffa6169db4d1e251a6b5b37b525a6563f31d7f74371ffb27e16009d2815f` |
| `ai-agent-service/src/main/resources/gemini/nlu-quality-diagnostics-v1.json` | `ai-agent-eval/src/main/resources/gemini/nlu-quality-diagnostics-v1.json` | `d1effe09fbe41672497c2c282674927c8e02ea977fc33d506d484184c1a58f41` |
| `ai-agent-service/src/main/resources/gemini/semantic-quality-fresh-v2.json` | `ai-agent-eval/src/main/resources/gemini/semantic-quality-fresh-v2.json` | `d0c083e0197ad9b661372edb292ca33c390fa7bd330c7946ebc67d0edfcca42d` |
| `ai-agent-service/src/main/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.json` | `ai-agent-eval/src/main/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.json` | `57e1789cdae2f60f091c56d7d29528cce9ba6f6e28a503e6476cfbe635b96446` |
| `ai-agent-service/src/test/resources/gemini/actual-b40-semantic-v1.json` | `ai-agent-eval/src/test/resources/gemini/actual-b40-semantic-v1.json` | `0caee052d2096a189f9df6d036dd2ceb060aa7daa5fad5d80f1ead2c10cfed39` |
| `ai-agent-service/src/test/resources/gemini/actual-historical-responses-v1.json` | `ai-agent-eval/src/test/resources/gemini/actual-historical-responses-v1.json` | `bd56e6db0df78913c02827641dfa10a595a1506f72b6a0a2573ff91637804866` |
| `ai-agent-service/src/test/resources/gemini/actual-quality-diagnostic-r1-v2.json` | `ai-agent-eval/src/test/resources/gemini/actual-quality-diagnostic-r1-v2.json` | `47aa2ff826fb9a48cf9b6ef2e00036ff72d534cb59ab8cc5103ae6836964bda4` |
| `ai-agent-service/src/test/resources/gemini/compatibility/gemini-3.5-usage-metadata.json` | `ai-agent-eval/src/test/resources/gemini/compatibility/gemini-3.5-usage-metadata.json` | `fd403579d3e70543cb78b392acf638ee33ffface732e83c01c142fb937dadc5f` |
| `ai-agent-service/src/test/resources/gemini/compatibility/gemini-reference-price-missing-exclusive.json` | `ai-agent-eval/src/test/resources/gemini/compatibility/gemini-reference-price-missing-exclusive.json` | `5a7abf772fac9ef5fd239ab6679b60ecc1da9ed33d3a8d658677646306a369b5` |
| `ai-agent-service/src/test/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.json` | `ai-agent-eval/src/test/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.json` | `57e1789cdae2f60f091c56d7d29528cce9ba6f6e28a503e6476cfbe635b96446` |
| `ai-agent-service/src/test/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.sha256` | `ai-agent-eval/src/test/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.sha256` | `32e620ef4e98c974bf31a6524b99144394df7c4c904281e52c72ff3e50512f6c` |

`.gitattributes`:

- 3 dòng `text eol=lf` riêng từng file được trỏ sang `ai-agent-eval`.
- Thêm `ai-agent-eval/src/main/resources/** text=auto eol=lf` và `ai-agent-eval/src/test/resources/** text=auto eol=lf`.
- `.gitignore` không đổi: `**/target/` đã phủ `ai-agent-eval/target/`; `.local/` không neo nên phủ mọi thư mục
  `.local`; quy tắc `/Docs/ai-agent/hybrid-nlu-live-v*/gemini-*/` vẫn áp vì harness ghi vào `../Docs/ai-agent/...`
  như trước.

## 4. Module eval phụ thuộc service thế nào

Ràng buộc: `spring-boot-maven-plugin` repackage artifact chính của service (class trong `BOOT-INF/`), nên artifact đó
không dùng làm dependency được. `Dockerfile` gốc chạy `cp target/*.jar /app.jar`, nên `target/` chỉ được có một jar.

Cách làm, đúng như đề xuất:

- `ai-agent-service/pom.xml` thêm hai execution `maven-jar-plugin`. `jar` tạo bản class thường với classifier
  `classes`. `test-jar` tạo classifier `tests` (harness và fixture dùng chung). Cả hai ghi vào `target/eval-deps/`.
  `-Dmaven.test.skip=true` (dùng trong `Dockerfile`) bỏ qua `test-jar`.
- `ai-agent-eval/pom.xml` dùng cùng parent Boot `3.3.4`, version `0.0.1-SNAPSHOT`, không repackage, cùng
  `argLine -Djava.security.manager=allow`. Phụ thuộc `ai-agent-service:classes` (compile, kéo theo dependency
  transitive của service) và `ai-agent-service:tests` (`test-jar`, scope test). Không phụ thuộc boot jar.
- Module được khai báo trong `<modules>` gốc ngay sau `ai-agent-service`, nên job `backend` của CI (`clean verify`,
  `-pl !config-server,!eureka-server`) tự build module này; `ci.yml` không đổi. Không thêm thư viện. Plugin dùng
  `maven-jar-plugin` 3.4.2 và `maven-dependency-plugin` 3.7.0, đều do Boot quản lý và có sẵn trong cache offline.
- Giữ nguyên tên package, nên truy cập package-private qua hai jar vẫn chạy trên classpath (không dùng JPMS).
- Đường dẫn tương đối: test eval chạy với thư mục làm việc `ai-agent-eval/`, cũng nằm ngay dưới `checkinn/`, nên
  `../Docs/ai-agent/...` vẫn đúng. Chỗ đổi: sổ quota và journal của `HybridLiveEvaluationEntryTest`
  (`.local/hybrid-nlu-live-v1/...`) nay ở `ai-agent-eval/.local/`, trước ở `ai-agent-service/.local/`. Đã ghi trong
  README. Không chuyển được về chỗ cũ vì guard journal yêu cầu đường dẫn nằm dưới `.local/` của thư mục làm việc.
- Cách chạy CLI: `ai-agent-eval/run-eval.ps1 [-Build] <Class> [args…]`. Script tùy chọn build offline (test được biên
  dịch nhưng không chạy), ghi classpath runtime (`dependency:build-classpath`, chỉ scope runtime) rồi chạy `java -cp`
  với thư mục làm việc `checkinn/` như lệnh `-Dloader.main` cũ. Vì vậy `ai-agent-service/.local/...` và
  `Docs/ai-agent/...` của các CLI giữ nguyên. Script không đọc hay in credential.

## 5. Kiểm chứng (chạy thật, 12/12/2026)

| Kiểm tra | Kết quả |
| --- | --- |
| `mvn -o -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify` (từ `checkinn/`) | **BUILD SUCCESS** (service 2:15 min, eval 1:35 min) |
| Tổng test hai module | service 1190/0/0/42 + eval 642/0/0/1 = **1832 / 0 / 0 / 43**, bằng mốc |
| Từng class test (101 class có báo cáo surefire) | cùng số tests/failures/errors/skipped như mốc; 0 thiếu, 0 thêm, 0 trùng (bảng bên dưới) |
| `mvn -o -B -ntp -f ai-agent-service/pom.xml test` (service đứng riêng) | **BUILD SUCCESS**, 1190 / 0 / 0 / 42 (76 class), không cần module eval |
| Boot jar | `target/*.jar` đúng 1 file; `eval-deps/` có `-classes.jar` và `-tests.jar`. Class bị bỏ khỏi `BOOT-INF/classes` = đúng 29 class đã chuyển (kể cả class lồng), không thêm class nào; resource: bỏ đúng 5 file `gemini/*.json`, 6 resource runtime giữ nguyên. 49 803 176 → 49 525 203 byte |
| Hash resource | 12/12 resource đã chuyển: SHA-256 không đổi (mục 3); commit chuyển: 71 file `R100` |
| `docker build` (`Dockerfile` gốc, `SERVICE=ai-agent-service`) | lúc đầu NOT RUN (Docker Desktop tắt), chỉ mô phỏng bước Maven; đã chạy thật ngày 13/12, xem mục 5.1 |
| Chạy jar đã build (`java -jar`, `AGENT_CONVERSATION_STORE=IN_MEMORY`, `AGENT_NLU=DETERMINISTIC`, `SERVER_PORT=18092`, `SECRET_KEY` ngẫu nhiên tổng hợp, không Redis, không Gateway) | lên sau ~4 s; `/actuator/health` → `{"status":"UP"}`; `POST /api/agent/conversations` không token → 401; đã dừng process |
| Preflight eval: `.\ai-agent-eval\run-eval.ps1 -Build GeminiEvaluationPreflight` | class nạp từ module eval, không tham số thì từ chối theo thiết kế (`OFFLINE_PREFLIGHT_REJECTED`, exit 1). `git status --ignored` (trừ `target/`) và số mục `.local` trước/sau giống hệt; classpath chỉ có jar `-classes` của service (không boot jar, không test-jar). Script không đọc key |
| Quét secret trên diff `origin/master..HEAD` | không có key/token/private key; không có `.env*`, `.local/**`, `target/`, output thô |
| Line ending | mọi file thêm/chuyển (71 chuyển, `pom.xml`, `run-eval.ps1`, `HISTORY.md`, báo cáo này): blob trong index đều `i/lf`; 7 file sửa cũng `i/lf` |

### Số test từng class đã chuyển (so với mốc)

Các class đã chuyển có ở đây; 76 class còn lại ở service. Script so `TEST-*.xml` của hai module với mốc: không thiếu class, không thêm, không trùng giữa hai module, không class nào lệch số.

| Class (moved to ai-agent-eval) | tests | failures | errors | skipped | same as baseline |
| --- | --- | --- | --- | --- | --- |
| `GeminiCampaignExecutionTest` | 58 | 0 | 0 | 0 | yes |
| `GeminiCompatibilityTest` | 9 | 0 | 0 | 0 | yes |
| `GeminiEvaluationCampaignTest` | 23 | 0 | 0 | 0 | yes |
| `GeminiEvaluationMetricsTest` | 11 | 0 | 0 | 0 | yes |
| `GeminiEvaluationOperatorToolTest` | 8 | 0 | 0 | 0 | yes |
| `GeminiEvaluationReviewTest` | 3 | 0 | 0 | 0 | yes |
| `GeminiEvidenceTimeoutTest` | 6 | 0 | 0 | 0 | yes |
| `GeminiExtractionUnblockTest` | 86 | 0 | 0 | 0 | yes |
| `GeminiInitialSmokeOperatorTest` | 10 | 0 | 0 | 0 | yes |
| `GeminiLocalEvaluationTest` | 29 | 0 | 0 | 0 | yes |
| `GeminiLocalFailurePolicyTest` | 13 | 0 | 0 | 0 | yes |
| `GeminiLocalModelFallbackTest` | 21 | 0 | 0 | 0 | yes |
| `GeminiNluQualityTest` | 4 | 0 | 0 | 0 | yes |
| `GeminiOperatorAuthorizationTest` | 37 | 0 | 0 | 0 | yes |
| `GeminiSharedAllocationTest` | 12 | 0 | 0 | 0 | yes |
| `GeminiSmokeSequenceTest` | 9 | 0 | 0 | 0 | yes |
| `HybridLiveGeminiTest` | 4 | 0 | 0 | 0 | yes |
| `VietnameseContextRoutingRegressionTest` | 5 | 0 | 0 | 0 | yes |
| `VietnameseCorroborationFixTest` | 17 | 0 | 0 | 0 | yes |
| `VietnameseEvidenceCompilerTest` | 95 | 0 | 0 | 0 | yes |
| `VietnameseHybridRoutingTest` | 78 | 0 | 0 | 0 | yes |
| `VietnameseSemanticCompilerTest` | 26 | 0 | 0 | 0 | yes |
| `VietnameseSemanticQualityTest` | 53 | 0 | 0 | 0 | yes |
| `HybridLiveEvaluationEntryTest` | 1 | 0 | 0 | 1 | yes |
| `HybridLiveEvaluationTest` | 24 | 0 | 0 | 0 | yes |

### 5.1 Kiểm chứng bổ sung (13/12/2026, sau khi bật Docker và có key)

Người dùng bật Docker Desktop và cho dùng `GEMINI_API_KEY` trong biến môi trường người dùng. Key chỉ được đưa vào
process con theo tên biến, không in, không ghi file. Năm biến xác nhận được đọc từ môi trường người dùng, không sửa.
Mọi container, network, volume và Redis tạm đều đã xóa sau khi chạy.

| Kiểm tra | Kết quả |
| --- | --- |
| `docker build -f Dockerfile --build-arg SERVICE=ai-agent-service` (Dockerfile gốc, không sửa) | **thành công**. Image chạy bằng user `app` (uid 10001), có `/app/.local` thuộc `app`. `app.jar` trong image: 203 class `BOOT-INF/classes`, giống hệt danh sách của jar build local; 0 class đánh giá, 0 jar `eval-deps`/`tests`; 6 resource runtime |
| Container DETERMINISTIC (`IN_MEMORY`, volume gắn vào `/app/.local`) | `/actuator/health` UP sau 6 s; không token → 401; `/app/.local` ghi được bằng user `app` |
| Container HYBRID gọi Gemini thật (`gemini-3.5-flash-lite`, store `REDIS` trên một Redis tạm riêng, JWT tổng hợp ký bằng `SECRET_KEY` ngẫu nhiên) | tạo hội thoại 201; một lượt "Lên Hà Nội tối mai xem hòa nhạc" → 200 trong 1,8 s, `NEED_DATES`, criteria `cityName=Hà Nội`, `checkIn=2026-12-14`. Bộ đếm RPD trong volume: `used=1`. Redis có đúng 3 khóa `agent:conversation:*` |
| Reactor chỉ tới `test`: `mvn -o -B -ntp -pl ai-agent-service,ai-agent-eval -am clean test` | **BUILD SUCCESS**: 1190/0/0/42 + 642/0/0/1 = 1832/0/0/43. Không tạo jar nào trong `target/`: module eval phân giải service từ reactor (thư mục class), không cần `package` |
| Test opt-in Redis thật (`CHECKINN_AGENT_REDIS_TEST=true`, Redis tạm cổng 16390) | `RealRedisConversationStoreContractTest` 22, `OrderedIngressRealRedisTest` 14, `AgentRedisContractIntegrationTest` 2, `AgentApiRedisClientFailureTest` 2: 0 fail, 0 skip |
| Gateway E2E (`CHECKINN_GATEWAY_E2E=true`, jar `api-gateway` vừa build) | `GatewayOrderedIngressE2ETest` 1/0/0/0. Stack trace in ra log là từ các lần khởi động Gateway trong kịch bản, test vẫn pass |
| Harness live HYBRID từ module eval: dry-run rồi live, `--dataset dev-multiturn --max-requests 20 --quota-account phase6b-verify --out .local/phase6b-verify` | dry-run và live đều chạy từ `ai-agent-eval`. Live: `COMPLETED`, 9 request, 0 lỗi provider, 0 retry. Kết quả 4/8 case đúng; đây là tập dev, không phải cổng chấp nhận, nên không phải kết luận về chất lượng. Lần đầu với `--max-requests 12` bị từ chối trước khi gửi ("Planned upper bound 13 exceeds --max-requests 12; nothing sent"), đúng thiết kế |
| Chỗ ghi của harness | sổ quota và journal ở `ai-agent-eval/.local/hybrid-nlu-live-v1/`, output ở `ai-agent-eval/.local/phase6b-verify/`; `.local` bị Git bỏ qua, `git status` sạch |


## 6. Không chạy và lý do

- `docker build`, Redis thật, Gateway E2E, reactor chỉ tới `test` và harness live HYBRID đã chạy ngày 13/12 (mục 5.1).
- Vẫn không chạy: `CHECKINN_LOCAL_BACKEND_E2E` và `CHECKINN_FRONTEND_BROWSER_RUNTIME` (cần cả stack backend/frontend),
  `docker/agent-hybrid-smoke.py`, campaign niêm phong, export `CREATE_NEW`, và các lệnh `main` live của
  `run-eval.ps1` (chỉ preflight offline đã chạy).
- Không chạy lại `Docs/ai-agent/**/report.py`/`verify.py`. Các file này và báo cáo đóng băng vẫn ghi lệnh
  `-Dloader.main` cũ, không sửa; `HISTORY.md` có ghi chú điều này.

## 7. README: chỗ cũ sai hoặc lỗi thời đã sửa

- README cũ mở đầu bằng mục 6A và một chuỗi mục "Current: …" từ nhiều thời điểm. Nhiều mục mâu thuẫn nhau, ví dụ
  "Current: Batch 10B.4E … ordinary OFF/FAKE/liveOFF" trong khi Docker mặc định HYBRID. README mới chỉ mô tả trạng thái
  hiện tại.
- Lệnh test cũ `mvn -o -B -ntp -pl ai-agent-service package` (mục 10B.5B-R) và các lệnh
  `-pl ai-agent-service -Dtest=GeminiCompatibilityTest,GeminiNluQualityTest,GeminiLocalEvaluationTest` (mục
  10B.4D). Sau 6B, các test này nằm ở `ai-agent-eval`; README mới ghi lệnh hai module.
- Lệnh `java -Dloader.main=… -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar …PropertiesLauncher`
  không còn chạy được với class đã chuyển; thay bằng `run-eval.ps1`.
- Mục 6A nói "như checklist ở trên" trong khi checklist nằm bên dưới. Mục 6A cũng không nói `AGENT_ENABLED=false`
  trả 503 `AGENT_DISABLED` với `retryable=false`. README mới ghi đúng theo `AgentApiErrors`/`RetryClassification`.
- README cũ không liệt kê `CHECKINN_FRONTEND_BROWSER_RUNTIME` (cần thêm `CHECKINN_FRONTEND_STOP_FILE`),
  `CHECKINN_GATEWAY_E2E` và `CHECKINN_LOCAL_BACKEND_E2E` cùng các điều kiện của chúng; README mới có.
- Timeout model/READ/lượt (`10s`/`10s`/`30s`) không có biến `AGENT_*` trong `application.yml`. README mới nói rõ thay
  vì ngầm định có biến.

## 8. Rủi ro còn lại

- CI: `clean verify` của reactor nay build thêm `ai-agent-eval`, nên thời gian job tăng khoảng thời gian test eval
  (~1 phút ở máy này). Đã kiểm `verify` (có `package`). Chưa thử reactor chỉ chạy tới `test`; khi đó
  `ai-agent-service:classes` phải được lấy từ `target/classes` của reactor thay vì jar.
- Ai chạy harness live HYBRID phải chép sổ quota từ `ai-agent-service/.local/hybrid-nlu-live-v1/` sang
  `ai-agent-eval/.local/hybrid-nlu-live-v1/` nếu muốn cộng dồn quota ngày.
- `GeminiEvidenceEvaluation.candidate()`/`GeminiHybridEvaluation.candidate()` (chỉ dùng cho freeze của campaign
  `--live` đã niêm phong) băm mã nguồn theo đường dẫn `ai-agent-service/src/main/java/...`. Với các file đã chuyển,
  lệnh này giờ fail closed (không tìm thấy file → từ chối). Trước 6B, lệnh cũng đã không khớp freeze vì mã nguồn đổi
  sau khi niêm phong. Không test nào gọi các hàm này. Code giữ nguyên.
- `ReadComparison` không được ai dùng (kể cả test). Class này ở lại service, nên xem xét xóa ở một PR riêng.
- `GeminiSyntheticSmoke`/`GeminiDebugSession` (CLI first-call/debug của 10B.4A) vẫn ở trong boot jar (mục 2.2).
