# Context-aware conversation evaluation v1

28/11/2026. **CONTEXT_AWARE_NLU_IMPLEMENTED_TARGET_NOT_MET**. Targeted internal synthetic integration; **FULL_AGENT_E2E NOT_RUN**.

## Dataset and freeze

Forty scenarios,85 turns:6 inheritance,5 refinement/reset,6 dates,5 occupancy,4 price,4 pending,6 references,4 revision/isolation. IDsVCX1-001–040. Synthetic hotels/rooms/prices and loopback READs only. Clock pinned explicitly to2026-11-22T03:00:00Z; dates were not silently rewritten.

Each scenario specifies trusted initial slots/provenance, conversation/revision, ordered utterances, allowed fake READs and forbidden effects. Frozen oracle provides expected operations, full resulting values/provenance, revision, category, pending slot, selection/result-set presence and READ count. [Dataset](context-aware-nlu-v1/scenarios-v1.json), [oracle](context-aware-nlu-v1/oracle-v1.json), [hash/scoring freeze](context-aware-nlu-v1/dataset-freeze-v1.json), [candidate-v1](context-aware-nlu-v1/candidate-freeze-v1.json), [candidate-v2](context-aware-nlu-v1/candidate-freeze-v2.json).

Codex authored/reviewed the dataset before formal execution; no independent human/blinded adjudication claim. Separate development controls did not contribute to accuracy. No scenario was removed, difficult case excluded or oracle changed after freeze.

## Method and exact results

Existing context entry point, criteria/store/lease/policy/grounding, scripted fake model and backend-shaped loopback fixtures. One JUnit audit exports40 scenarios/85 turns; its green status does not mean every business case passed. Exact correctness requires all frozen checks, including strict Jackson node equality. Every expected/actual state and failed check is retained. Scenario passes only when every turn passes.

|Category|Formal-v1 scenarios|Formal-v1 turns|Post-fix-v2 scenarios|Post-fix-v2 turns|
|---|---:|---:|---:|---:|
|Inheritance|6/6|14/14|5/6|13/14|
|Refinement/reset|5/5|10/10|5/5|10/10|
|Dates|6/6|12/12|6/6|12/12|
|Occupancy|5/5|10/10|5/5|10/10|
|Price|2/4|5/8|2/4|5/8|
|Pending|4/4|8/8|4/4|8/8|
|References|6/6|15/15|6/6|15/15|
|Revision/isolation|4/4|8/8|4/4|8/8|
|Total|38/40|82/85|37/40|81/85|

Formal-v1:95% scenarios,96.47% turns. Final known-dataset replay:92.5% scenarios,95.29% turns. Relative strict correctness23/26 (88.46%) in both. The26 applicable instructions have bounded relative semantics with resolved or defined-invalid-result oracles; ambiguous/missing-base clarifications remain in overall accuracy but outside this denominator. Reference checks9/9 include eligible, expired, missing/bounds cases; positive selected-room behavior is supplemental.

Three price failures distinguish equal monetary numeric values with unequal Jackson node types (H15). All85 resulting business states agree numerically with expected values/provenance. V2 adds one invalid-absolute-stay category disagreement after restoring existing INVALID_CRITERIA compatibility (H2/H15). These diagnostics do not convert strict failures to PASS. V2 is regression on known frozen data after a concrete historical fix, not fresh generalization.

[Original per-turn](context-aware-nlu-v1/per-turn-observations-v1.json), [original per-scenario](context-aware-nlu-v1/per-scenario-observations-v1.json), [post-fix transitions](context-aware-nlu-v1/post-fix-state-transitions-v2.json), [metrics](context-aware-nlu-v1/category-metrics-v1.json), [all failures](VIETNAMESE_CONTEXT_AWARE_NLU_REMAINING_FAILURE_ANALYSIS_V1.md).

## Targets and invariants

Scenario≥36/40 met; turn≥95% met; strict relative≥95% **not met**; applicable references≥95% met. Internal revision/cancellation/isolation observed checks100%, with24 supplemental development controls including concurrent turns and cancellation during provider dispatch. Frozen observed incorrect business state, wrong revision, forbidden mutation, wrong READ count and invalid reference binding counts0. No confirmation/provenance escalation, invented identity or stale inventory grounding observed.

[Invariant audit and limits](context-aware-nlu-v1/critical-invariants-v1.json), [references](context-aware-nlu-v1/reference-observations-v2.json), [revision](context-aware-nlu-v1/revision-conflict-observations-v2.json), [fake READ traces](context-aware-nlu-v1/fake-read-traces-v2.json). Trace artifacts contain executed budget counts and rendered fresh projections, not packet captures. Gemini/key/real Gateway/domain/Supabase/WRITE calls0.

## Limitations and acceptance

Small synthetic bounded corpus with shared author/scorer; no external/blinded holdout. Most dated operation cases intentionally stop at occupancy clarification rather than full-search READs. Positive selected-room behavior, concurrency, precision and timing are separate controls. No subjective room pair, real model/domain/authentication, persistence or public E2E. D4 unresolved; D07/D08 unaccepted; E30/FULL_AGENT_E2E NOT_RUN.

Review numeric semantic scoring and category compatibility in a new version before development acceptance. No inference behavior was tuned to these frozen numeric/category failures. Current strict relative score prevents a target-met claim.

## Final source review checkpoint

Candidate-v3 removes an ordinal-resolution fallback to an unrelated selected entity when no issued result set exists. This was found by source review; a separate regression requires SELECTION_REQUIRED and0 HTTP with an otherwise eligible room selection. The original source/candidates/results remain preserved. No unresolved critical reference defect remains from that finding. Final known-dataset replay retains the same37/40 scenarios and81/85 turns, with the same strict failed checks asv2; final context historical23/16/0/1. This is regression verification, not fresh generalization. [Final candidate](context-aware-nlu-v1/candidate-freeze-v3.json), [final observations](context-aware-nlu-v1/final-observations-v3.json), [final metrics](context-aware-nlu-v1/final-metrics-v3.json), [final context historical](context-aware-nlu-v1/context-historical-final-v3.json).
