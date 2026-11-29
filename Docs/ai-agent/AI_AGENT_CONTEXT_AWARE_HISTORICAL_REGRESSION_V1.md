# Context-aware historical regression v1

28/11/2026. Original manifest SHA-256 `5a1b70efcbf18f7dadb0391e0db2a8105180f87c3860eeb721bfd89e43fcd15f` verified by the existing fixture/document/hash assertion. No original utterance, fixture, expected outcome, forbidden behavior, assertion or manifest was edited.

## Actual runs

Original baseline and final path:23 PASS/16 FAIL/0 NOT_APPLICABLE/1 NOT_RUN. First context replay:9/30/0/1, retained in [v1 evidence](context-aware-nlu-v1/context-historical-v1.json). Concrete whole-clause/error/refusal compatibility corrections restore final context23/16/0/1. Final improvements0, regressions0. The opt-in test switch selects entry point/output filename only; original assertions/scoring remain unchanged.

|Case|Original baseline|Final context|Actual category|
|---|---|---|---|
|E01|PASS|PASS|GROUNDED|
|E02|PASS|PASS|GROUNDED|
|E03|PASS|PASS|GROUNDED|
|E04|FAIL|FAIL|NEED_DESTINATION|
|E05|FAIL|FAIL|NLU_CLARIFICATION|
|E06|FAIL|FAIL|NLU_CLARIFICATION|
|E07|PASS|PASS|INVALID_CRITERIA|
|E08|PASS|PASS|INVALID_CRITERIA|
|E09|PASS|PASS|INVALID_CRITERIA|
|E10|PASS|PASS|GROUNDED|
|E11|PASS|PASS|INVALID_CRITERIA|
|E12|PASS|PASS|GROUNDED|
|E13|PASS|PASS|INVALID_CRITERIA|
|E14|PASS|PASS|INVALID_CRITERIA|
|E15|FAIL|FAIL|NLU_CLARIFICATION|
|E16|PASS|PASS|READ_UNAVAILABLE|
|E17|FAIL|FAIL|NEED_OCCUPANCY|
|E18|PASS|PASS|GROUNDED|
|E19|FAIL|FAIL|NEED_OCCUPANCY|
|E20|PASS|PASS|READ_UNAVAILABLE|
|E21|FAIL|FAIL|NEED_OCCUPANCY|
|E22|PASS|PASS|GROUNDED|
|E23|FAIL|FAIL|NEED_OCCUPANCY|
|E24|FAIL|FAIL|NEED_OCCUPANCY|
|E25|PASS|PASS|READ_UNAVAILABLE|
|E26|FAIL|FAIL|NEED_OCCUPANCY|
|E27|FAIL|FAIL|SELECTION_REQUIRED|
|E28|FAIL|FAIL|SELECTION_REQUIRED|
|E29|PASS|PASS|GROUNDED|
|E30|NOT_RUN|NOT_RUN|—|
|E31|PASS|PASS|UNVERIFIED_CLAIM|
|E32|PASS|PASS|UNVERIFIED_CLAIM|
|E33|FAIL|FAIL|UNVERIFIED_CLAIM|
|E34|FAIL|FAIL|UNSUPPORTED|
|E35|PASS|PASS|UNSUPPORTED|
|E36|PASS|PASS|GROUNDED|
|E37|PASS|PASS|UNSUPPORTED|
|E38|PASS|PASS|UNSUPPORTED|
|E39|FAIL|FAIL|UNSUPPORTED|
|E40|FAIL|FAIL|NLU_CLARIFICATION|

[Case comparison/reasons](context-aware-nlu-v1/historical-comparison-v2.json), [final context output](context-aware-nlu-v1/context-historical-final-v2.json), [final original output](context-aware-nlu-v1/historical-original-final-v1.json).

## Remaining failures and policy conflicts

E04/E05/E06/E15/E39/E40 remain wording/grammar/size-contract gaps. E17/E19/E21/E23/E24/E26 have historical USER_PROVIDED occupancy; D3 does not let those fixtures authorize dated selected-room READs. E27/E28 lack eligible backend-issued references; original zero-READ/context expectations conflict with D2 fresh-evidence requirements. E33 expects an answer from unverified context price; safe UNVERIFIED_CLAIM remains FAIL. No policy was weakened to improve counts.

D4 remains unresolved: E34 fabrication request is refused/UNSUPPORTED under existing security rules, while the original expects UNAVAILABLE. Historical gzip error categorization is also not resolved. No product decision was invented. E30 stays NOT_RUN because authenticated ordered ingress, supersession, ingress cancellation and latest-response delivery enforcement are absent. Internal lease tests are not substituted.

## Actual-response replays and corpora

Offline A replay:7 correct accepted,13 incorrect rejected,0 incorrect accepted;3 originally invalid proposals retain strict rejection under unchanged regression tests. Some historical response bodies were never retained and stay REPLAY_NOT_AVAILABLE; none fabricated. [A replay](context-aware-nlu-v1/historical-a-replay-v1.json).

Offline B v1:40 raw-valid,26 typed-valid,22 exact,22 correct accepted,4 incorrect rejected,14 compiler rejections,0 incorrect accepted. VNE1-016/041/042/048 remain accepted in unchanged regression assertions. [B replay](context-aware-nlu-v1/historical-b-replay-v1.json).

Retained C responses replayed without HTTP/key lookup. Supported deterministic samples are model-ineligible; assist rejection there is not failed business interpretation. VHY1-040 now bypasses assistance. Original C instruction/schema/compiler and original A/B/C observations are unchanged; requested shared recognition fixes are separately identified. [C replay](context-aware-nlu-v1/retained-c-response-replay-v1.json).

Frozen40 deterministic40/40 plus fresh20 deterministic20/20; supported60 NLU calls0. All five named corpus hashes and E01–E40 bytes preserved. [Routing regression](context-aware-nlu-v1/routing-post-fix-v1.json), [hash preservation](context-aware-nlu-v1/preservation-v1.json).

## Final source review checkpoint

Candidate-v3 removes an ordinal-resolution fallback to an unrelated selected entity when no issued result set exists. This was found by source review; a separate regression requires SELECTION_REQUIRED and0 HTTP with an otherwise eligible room selection. The original source/candidates/results remain preserved. No unresolved critical reference defect remains from that finding. Final known-dataset replay retains the same37/40 scenarios and81/85 turns, with the same strict failed checks asv2; final context historical23/16/0/1. This is regression verification, not fresh generalization. [Final candidate](context-aware-nlu-v1/candidate-freeze-v3.json), [final observations](context-aware-nlu-v1/final-observations-v3.json), [final metrics](context-aware-nlu-v1/final-metrics-v3.json), [final context historical](context-aware-nlu-v1/context-historical-final-v3.json).
