# Batch 10B.5A — synthetic evaluation and remediation

**FULL_SYNTHETIC_AGENT_E2E_PARTIAL**. Measured reviewed main/fresh targets and context checkpoint pass. Full requested qualification is withheld because final-response predicates and some fault/authority/timing permutations remain incomplete.

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. Real production parser/resolver/criteria/store/policy/adapters/projection/grounding/commit; simulated fake model, loopback domains and evaluation clock. No public API/authenticated ingress/live Gemini/real domain/hosted Supabase/WRITE acceptance. OFF/FAKE/liveOFF unchanged. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

## Baseline and preservation

Branch `feat/ai-agent-gemini-evaluation`; HEAD `9ae4f7d2c25082918585033af583200eb64eb47f`. Independently reproduced baseline1343 tests PASS. Default Java8 was replaced only in process-local JAVA_HOME/PATH with installed Liberica21.0.9. Final exact command `mvn -o -B -ntp -pl ai-agent-service package`:1361 tests PASS, failures/errors/skips0, +18 invocations. No dependencies, public contracts, schema or other service changed. Existing dirty/untracked candidate-v3 and IDE changes were preserved. No staging/commit/push/reset/stash/checkout.

## Changes

Evaluation-only exact monetary scorer; one versioned context category correction; bounded clarification fixes for missing destination/group, missing price units/range explanation, malformed amenity-code syntax; selected-hotel natural room question routed through existing ROOMS authority. New tests reuse actual orchestration, FakeLlmProviderAdapter and loopback adapters; no parallel Agent or state authority.

|Track|Scenarios|Turns|Positive exact scenarios|Fake calls|Loopback attempts|
|---|---|---|---|---|---|
|main60|55/60|93/98|24/28|150|79|
|main60-reviewed|59/60|97/98|28/28|150|79|
|fresh12|12/12|22/22|8/8|34|19|
|current-policy|7/8|10/11|3/3|10|8|
|current-policy-v2|8/8|11/11|3/3|10|8|
|supplemental|11/11|11/11|1/1|22|6|
|routes-extra|3/3|9/9|3/3|18|9|

Context strict37/40,81/85 → monetary/original-category39/40,84/85 → reviewed40/40,85/85. Relative operations26/26; references9/9. Known-data replay, not fresh generalization. Original artifacts remain sealed.

Original main55/60 and93/98 are preserved. Reviewed replay59/60 and97/98 corrects exact monetary HTTP spelling and a nonexistent AVAILABILITY fixture lookup to existing AVAILABLE; it adds criteria-revision assertions. No comparison category oracle was changed. Fresh12 passes12/12 and22/22 without mid-cohort tuning. Original policy7/8 included an improper normative D4 expectation; separate reviewed track8/8 repeats7 cases and uses actual E33 as the replacement counterpart, not8 independent samples.

Historical23/16/0/1 →26/13/0/1; E04/E05/E06 improved, regressions0. Supported60 remains60/60, NLU calls0. A retained replay7 correct accepted/13 incorrect rejected; B raw40/typed26/exact22/correct accepted22/incorrect rejected4/compiler rejects14; incorrect accepted0. C replay uses retained responses only.

## Coverage and limits

All10 tools have adapter and internal scoped Agent success coverage. Actual context-entry cohorts execute A01–A05/A09; A06/A07/A08/A10 have no established Vietnamese context route and were exercised through existing scoped Request.198 structured field-group grounding checks pass after a preserved auditor ordering correction. Observed exercised state/reference/policy/budget invariant violations0; unexecuted permutations are not claimed safe.

Full requested coverage remains incomplete: exhaustive final-response/filter assertions, all specified reference and partial-comparison permutations, independent immediately-before-commit cancellation injection, every budget exhaustion at context entry, and full per-tool unauthorized-scope matrix. Shared lower-boundary controls are real but are not substituted for missing complete flows. AE2E1-018 requests4 stars but the generic synthetic response retains3-star cards; its rubric checks request/state, not this response predicate. This fixture/oracle gap must be corrected in a separate frozen control before full qualification. No domain implementation defect is inferred from that fixture.

## Recommendation

Complete targeted synthetic acceptance coverage before public API/JWT batch10B.5B. No runtime promotion, broad extraction research or new live authorization. Public API/authenticated ingress/real domain/live Gemini remain NOT_RUN; E30 NOT_RUN; D07/D08 UNACCEPTED.

[Machine metrics](full-synthetic-e2e-v1/category-metrics-v1.json), [preflight](full-synthetic-e2e-v1/preflight-v1.json), [final verification](full-synthetic-e2e-v1/final-verification-v1.json).
