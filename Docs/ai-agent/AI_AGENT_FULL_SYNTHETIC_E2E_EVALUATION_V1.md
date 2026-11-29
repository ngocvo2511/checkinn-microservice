# Full synthetic E2E specification and results v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. Real production parser/resolver/criteria/store/policy/adapters/projection/grounding/commit; simulated fake model, loopback domains and evaluation clock. No public API/authenticated ingress/live Gemini/real domain/hosted Supabase/WRITE acceptance. OFF/FAKE/liveOFF unchanged. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

Actual boundary: turnVietnameseWithContext → feature/input/security → exclusive ConversationStore lease/revision → deterministic parser/context resolver → typed patch and business validation → existing routing/planning → PolicyExecutor → actual HTTP request builder/strict adapter → evidence projection → GroundingGate/Answer/ResponseSemantics → commit. Comparison follows the existing deterministic refresh branch. One budget/lease per turn; no parallel orchestration.

Main IDs AE2E1-001–060:6 discovery,6 dated,8 multi-turn/refinement/reset,8 selection,6 comparison,10 domain failures,8 adversarial,8 budget/state scenarios;98 turns. Six complete dated requests, four complete three-turn accumulations and three fresh comparisons execute READs. Room selection uses the existing internal evidence-ID/type/ordinal event after actual A03; arbitrary client roomId is not trusted.

Dataset embeds the oracle before execution. Freeze hashes include candidate source, fixtures, scripts and evaluator. Convenience oracle extracts are not new post-observation oracles. Candidate production snapshots are retained. Every turn checks category, complete criteria/provenance, revisions, pending, selection/reference presence, READ sequence/count/path/query, specific final-response predicates, evidence bindings, caps and forbidden mutations. Scenario requires all turns. Failures continue with actual state; expected state is never injected. Green JUnit audit does not mean all business cases passed.

|Track|Scenarios|Turns|Positive exact scenarios|Fake calls|Loopback attempts|
|---|---|---|---|---|---|
|main60|55/60|93/98|24/28|150|79|
|main60-reviewed|59/60|97/98|28/28|150|79|
|fresh12|12/12|22/22|8/8|34|19|
|current-policy|7/8|10/11|3/3|10|8|
|current-policy-v2|8/8|11/11|3/3|10|8|
|supplemental|11/11|11/11|1/1|22|6|
|routes-extra|3/3|9/9|3/3|18|9|

|Reviewed main category|Scenarios|Turns|
|---|---|---|
|adversarial|8/8|8/8|
|budget-state|8/8|12/12|
|comparison|5/6|11/12|
|dated|6/6|6/6|
|discovery|6/6|6/6|
|domain-failure|10/10|10/10|
|multi-turn|8/8|21/21|
|selection|8/8|23/23|

Reviewed numerical targets pass:59/60≥54/60;97/98≥95%; positive28/28; fresh12/12 and22/22. Fresh was authored after stabilization and frozen before execution, with wording, dates, year boundary, ordering, relative shift, reversed named pair, recovery, timeout and expiry variations. It is visible development data, not blinded evidence. New synthetic identities are exercised separately in routes-extra, not relabeled as part of fresh12.

Complete qualification remains PARTIAL because the rubric does not exhaust every returned attribute/filter and every required fault/authority/timing permutation. [Main data](full-synthetic-e2e-v1/main60-dataset-v1.json), [reviewed observations](full-synthetic-e2e-v1/main60-reviewed-observations-v1.json), [fresh observations](full-synthetic-e2e-v1/fresh12-observations-v1.json), [freeze](full-synthetic-e2e-v1/main60-reviewed-freeze-v1.json). Each observation contains expected/actual state, actual response, requests, budgets and checks.
