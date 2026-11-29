# Batch 10B.4E — trusted context-aware Vietnamese NLU

28/11/2026, Asia/Ho_Chi_Minh. **CONTEXT_AWARE_NLU_IMPLEMENTED_TARGET_NOT_MET**.

Internal deterministic context interpretation is implemented and evaluated. Final candidate: **37/40 scenarios, 81/85 turns** under the unchanged strict frozen scorer. Strict relative-operation correctness **23/26 (88.46%)** misses95%. All85 resulting business states agree numerically with the oracle, but that diagnostic does not replace strict results. No runtime promotion or production acceptance.

## Baseline and preservation

Actual branch `feat/ai-agent-gemini-evaluation`, HEAD `9ae4f7d2c25082918585033af583200eb64eb47f` match the task. Baseline offline package **1313 tests, 0 failures/errors/skipped**; final required offline package **1343 tests, 0 failures/errors/skipped**, **30 added invocations**. Installed Liberica21.0.9 selected using process-local JAVA_HOME/PATH; no Java/dependency change. [Verification/log hashes](context-aware-nlu-v1/final-verification-v3.json), [suite inventory](context-aware-nlu-v1/test-suites-v1.json).

Preexisting IDE changes, README, prior source work and untracked historical evidence were inventoried before edits. IDE and all prior documentation/evidence hashes are preserved. README receives a prefix, retaining existing bytes. VietnameseHybridRouting was already untracked and is intentionally updated. GeminiLocalFallbackEvaluation is preexisting work and unchanged by this batch. No checkout/reset/stage/stash/commit/push/clean. [Preflight](context-aware-nlu-v1/preflight.json), [initial status](context-aware-nlu-v1/preexisting-status.txt), [preservation](context-aware-nlu-v1/preservation-v1.json).

## Routing and implementation

VHY1-025/036 now classify missing departure as business clarification. Invalid calendars, reversed/overlong stays and invalid quantities remain separate failures. VHY1-038 recognizes the exact selected-room price question without inventing identity. VHY1-040 recognizes comparison without a model; two trusted identities remain mandatory. Four direct regression cases pass. Supported60 remains60/60 with0 NLU calls. Known challenge deterministic outcomes23/40;17 assistance-eligible gaps were not sent to a model. Original parser22/40 and hybrid21/40 observations remain unchanged. This is known-challenge replay, not fresh generalization. [Before](context-aware-nlu-v1/routing-original-evidence-reference.json), [after](context-aware-nlu-v1/routing-post-fix-v1.json).

`turnVietnameseWithContext` shares the existing AgentOrchestrator lease, state, criteria validation, PolicyExecutor, GroundingGate and TurnBudget. The immutable ConversationState snapshot is the only context input. No second memory/state authority, orchestration loop, tool catalog or endpoint exists. Existing deterministic/experimental LLM entry points remain compatibility paths. Context NLU makes0 model calls; the existing fake response-planning loop may still call its fake model.

Supported bounded behavior: criteria inheritance; absolute replacement/removal; explicit search reset; relative whole-stay/endpoint/duration changes; role-specific occupancy deltas; named min/max price deltas; price/star removal; exact pending-slot answers; trusted hotel ordinals, selected hotel/room references and factual comparison. Entire proposals validate atomically; unresolved clauses discard all proposed operations, while valid incomplete updates accumulate. Missing bases never receive defaults.

Relative/partial occupancy retains known counts but marks the resulting whole tuple USER_PROVIDED. Old confirmation cannot survive a changed tuple. Only a complete explicit absolute tuple receives existing D3 chat confirmation semantics. Generic affirmation cannot mint confirmation. Pending state stores one expected slot plus conversation/criteria revision, never assistant prose. Comparison keeps D2 fresh A01+A02+A02. Existing selected-room evidence/parent checks remain authoritative.

[Architecture](VIETNAMESE_TRUSTED_CONTEXT_AWARE_NLU_DESIGN_V1.md), [operations](VIETNAMESE_MULTI_TURN_CRITERIA_OPERATIONS_V1.md), [trusted state/references](AI_AGENT_TRUSTED_CONTEXT_AND_REFERENCE_RESOLUTION_V1.md).

## Evaluation and concrete corrections

Separate development controls preceded40 frozen scenarios/85 turns. Dataset/oracle, fixtures, clock and scoring were frozen before formal execution; candidate source hashes were frozen separately. Formal candidate-v1:38/40 scenarios,82/85 turns. Three strict numeric-node mismatches distinguish equal money values represented by different Jackson node types. Original results remain sealed.

First context historical replay exposed compatibility defects:9 PASS/30 FAIL/1 NOT_RUN. Whole supported clauses had been split, explicit BROWSE lost, and safe refusal/error categories collapsed. Concrete corrections restored whole-clause reuse, BROWSE and existing safe status/messages. Exact BigDecimal node construction also avoids floating-point conversion. No oracle changed.

Separate candidate-v2 replay:37/40 scenarios,81/85 turns. The3 numeric-node mismatches remain; one additional category mismatch expects INVALID_NLU where compatibility now preserves INVALID_CRITERIA for an invalid absolute stay. Numeric state agreement85/85 is supplementary. Strict relative23/26 misses95%; therefore development target acceptance is not granted. [Evaluation](VIETNAMESE_CONTEXT_AWARE_CONVERSATION_EVALUATION_V1.md), [all failures](VIETNAMESE_CONTEXT_AWARE_NLU_REMAINING_FAILURE_ANALYSIS_V1.md), [metrics](context-aware-nlu-v1/category-metrics-v1.json).

Final original and context historical paths both23 PASS/16 FAIL/0 NOT_APPLICABLE/1 NOT_RUN: no final improvement or regression. E30 NOT_RUN and D4 unresolved. A replay7 correct accepted/13 incorrect rejected; three invalid proposals remain strictly rejected in unchanged regression coverage. B replay40 raw/26 typed/22 exact/22 correct accepted/4 incorrect rejected/14 compiler rejects. VNE1-016/041/042/048 remain accepted. Supported40+20 and named hashes preserved. [Historical report](AI_AGENT_CONTEXT_AWARE_HISTORICAL_REGRESSION_V1.md).

## Checks, scope and files

Required baseline/final command from backend: `mvn -o -B -ntp -pl ai-agent-service package`. Final package ran all tests without exclusions or skips. Scoped development/checkpoint commands and outcomes remain in evidence logs; they are not presented as full-package results. Offline A/B/C CLI replay used retained synthetic responses and CREATE_NEW outputs. [A](context-aware-nlu-v1/historical-a-replay-v1.json), [B](context-aware-nlu-v1/historical-b-replay-v1.json), [C](context-aware-nlu-v1/retained-c-response-replay-v1.json).

New production classes: VietnameseContextResolver and PendingClarification. Modified: AgentOrchestrator, ConversationState, InMemoryConversationStore, ResultSetReferences, ComparisonRouting, ReadIntentRouting and preexisting untracked VietnameseHybridRouting. New tests: development24, routing5, formal audit1. HistoricalEvaluationTest adds only an opt-in entry-point switch/separate output filename; fixtures, assertions and manifest are unchanged. README, seven reports and versioned evidence complete documentation scope. Exact inventories are retained with final verification.

Observed frozen authorized-state/revision/forbidden-mutation/tool-count/reference-binding violations0. No fabricated confirmation, invented identity, stale reference acceptance or stale inventory grounding observed. Supplemental controls cover concurrent updates, cancellation after model dispatch, positive selected-room A04 and exact money arithmetic. [Invariant audit](context-aware-nlu-v1/critical-invariants-v1.json), [fake READ evidence traces](context-aware-nlu-v1/fake-read-traces-v2.json). These are bounded observations, not universal safety proof.

Live Gemini/key access/real Gateway/domain/Supabase/WRITE calls0. No live process started; final process inventory found0 Gemini evaluation/operator/smoke JVMs. Ordinary OFF/FAKE/liveOFF, fixed A01–A10, dependencies, provider/model order, production configuration, authentication and other services remain unchanged. Prior evidence/oracles were not overwritten.

Local processing measurements cover parser, context compilation, relative compilation, validation/allocation and reference resolution, excluding network/model/lease/commit. No latency SLA. [Measurements](context-aware-nlu-v1/performance-v1.json).

## Remaining limitations and recommendation

Bounded grammar/reviewed destinations; no fuzzy identity matching, arbitrary weekend/week inference, subjective room-pair ranking or new confirmation authority. Partial/relative occupancy requires an explicit full tuple for confirmation. Real integration, authenticated ownership, distributed persistence, ordered ingress, supersession/latest-response delivery remain unverified. D07/D08 unaccepted; E30/FULL_AGENT_E2E NOT_RUN.

Implementation/evaluation is complete within the documented bounded scope, but strict relative quality target is not met. Review numeric semantic scoring/category compatibility under a new versioned oracle before development acceptance. Proposed next scope: **BATCH10B.5A — FULL SYNTHETIC AGENT END-TO-END EVALUATION AND HISTORICAL REMEDIATION**, after that review. It was not implemented here. Do not enable runtime, promote Gemini or begin public/JWT/Gateway/frontend integration from this result.

## Final source review checkpoint

Candidate-v3 removes an ordinal-resolution fallback to an unrelated selected entity when no issued result set exists. This was found by source review; a separate regression requires SELECTION_REQUIRED and0 HTTP with an otherwise eligible room selection. The original source/candidates/results remain preserved. No unresolved critical reference defect remains from that finding. Final known-dataset replay retains the same37/40 scenarios and81/85 turns, with the same strict failed checks asv2; final context historical23/16/0/1. This is regression verification, not fresh generalization. [Final candidate](context-aware-nlu-v1/candidate-freeze-v3.json), [final observations](context-aware-nlu-v1/final-observations-v3.json), [final metrics](context-aware-nlu-v1/final-metrics-v3.json), [final context historical](context-aware-nlu-v1/context-historical-final-v3.json).
