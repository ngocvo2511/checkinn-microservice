# Synthetic E2E final acceptance and regression v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development acceptance only, not production acceptance. Fake planning model, loopback READs, evaluation clock 2026-11-22T03:00:00Z. Live Gemini 0, API-key reads 0, real Gateway/domain/Supabase 0, WRITE 0.

## Targeted dataset AI_AGENT_TARGETED_E2E_ACCEPTANCE_CLOSURE_V1

Authored by `prepare_closure.py` from the A01/A02 contract and approved D1/D2/D3, reusing the sealed v1 helpers read-only. 29 scenarios (AEC1-001…029), 53 turns: conformance 8, ordinal/reference 6, partial comparison 6, cancel/commit 4, budget 5. Partial comparison received one more than proposed (timeout mechanism); unauthorized scope runs as separate parameterized controls. Visible development evaluation, not a blinded holdout.

Process: one development pass on the authored oracle (29/29, no oracle edits after observing), a mutation-sensitivity run (20/29 with the conformance gate and commit guard disabled, then restored), then freeze of dataset, oracle, authoring script, all production sources, fixtures and evaluator ([freeze](full-synthetic-e2e-closure-v1/targeted-freeze-v1.json)), then a formal run that verified every frozen hash and wrote observations with CREATE_NEW. No production change after freeze.

The evaluator is the existing `FullSyntheticE2ETest`, extended backward-compatibly: optional `e2e.root`, per-path responses, multi-round/repeated proposals, test limits, the commit-admission decorator, and optional predicates (`itemHotelIds`, `starRatingsIn`, `nonconformingExcluded`, `unitPrices`, `forbiddenPrices`, `factTools`, `factHotelIds`, `resultSetHotelIds`, `selectionHotel`, `budget`, `fakeCalls`, `absentState`). Absent keys add no check, so previous cohorts score the same as before.

## Formal results

|Metric|Result|
|---|---|
|Scenarios / turns|29/29 / 53/53|
|Positive scenarios|12/12|
|By category|conformance 8/8, ordinal 6/6, partial 6/6, cancel-commit 4/4, budget 5/5|
|Core checks (category, state, revision, selection, resultSet, pending, http, arguments, response, bindings, budgets, mutation)|53/53 each|
|itemHotelIds / nonconformingExcluded / starRatingsIn|10/10 / 5/5 / 2/2|
|resultSetHotelIds / factHotelIds / selectionHotel|32/32 / 10/10 / 1/1|
|unitPrices / forbiddenPrices (stale)|4/4 / 2/2|
|budgetExact / fakeCalls / absentState|5/5 / 7/7 / 1/1|
|Fake planning calls / NLU model calls / loopback attempts|79 / 0 / 71|
|Authorization or Cookie sent / non-GET|0 / 0|

JUnit closure controls (`TargetedClosureControlsTest`, 12 invocations): multi-star and price precision, price edges, comparison conformance, ordinal grammar (7 accepted, 7 rejected), ordinal resolution, store admission, competing revisions, context deadline, tool timeout, HTTP reachability, 37-case unauthorized matrix, 6 authorized counterparts — all PASS.

## Gap closure

|Previous gap|Status|
|---|---|
|Final-response criteria conformance (AE2E1-018)|CLOSED_BY_EXECUTED_EVIDENCE (directly verifiable criteria); destination/occupancy/catalog filters NOT_APPLICABLE_WITH_RATIONALE (request-bound only)|
|Bounded ordinal comparison (AE2E1-033)|CLOSED_BY_EXECUTED_EVIDENCE|
|Trusted reference edge cases|CLOSED_BY_EXECUTED_EVIDENCE (new and cited existing controls)|
|Partial comparison failures|CLOSED_BY_EXECUTED_EVIDENCE; policy denial inside comparison tested at PolicyExecutor|
|Immediately-before-commit cancellation|CLOSED_BY_EXECUTED_EVIDENCE after a concrete fix|
|Context-entry budgets|rounds/proposals/model (tighter)/deadline/timeout executed; 4th model call and 6 HTTP PROVEN_UNREACHABLE_UNDER_CURRENT_POLICY plus shared and tighter-limit enforcement|
|A01–A10 unauthorized-scope matrix|CLOSED_BY_EXECUTED_EVIDENCE|

Full matrix: [coverage-closure-matrix-v1.json](full-synthetic-e2e-closure-v1/coverage-closure-matrix-v1.json).

## Regression replays (new candidate; sealed v1 unchanged, 88/88 artifact hashes identical)

|Track|Sealed|New candidate replay|Changes|
|---|---|---|---|
|main60 original oracle|55/60, 93/98, positive 24/28|59/60, 97/98, positive 27/28|004/005/006/025 fixed by the prior-batch reviewed scorer/fixture runner (not this batch); 033 fixed by ordinal grammar; 018 intentional change|
|main60 reviewed|59/60, 97/98, positive 28/28|59/60, 97/98, positive 27/28|033 FAIL→PASS; 018 PASS→FAIL (INSUFFICIENT_EVIDENCE vs oracle GROUNDED)|
|fresh12|12/12, 22/22, 8/8|12/12, 22/22, 8/8|none|
|current-policy v1 / v2|7/8 / 8/8|7/8 / 8/8|none; POLICY1-008 remains a diagnostic mismatch|
|supplemental / routes-extra|11/11 / 3/3|11/11 / 3/3|none|
|development|7/8|8/8|DEV-004 fixed by prior batch|
|Context checkpoint|strict 37/40, 81/85; monetary 39/40, 84/85; reviewed 40/40, 85/85|identical; 0 turn changes vs sealed v3|relative operations 26/26 (sealed metric, no turn changed); references category 6/6|
|Supported60|60/60, NLU calls 0|60/60, NLU calls 0|none|
|Historical E01–E40 (context mode, manifest `5a1b70ef…`)|26/13/0/1|26/13/0/1|0 status changes; E04/E05/E06 kept; E30 NOT_RUN; non-context mode 25/14/0/1 at baseline and now|
|Retained-response replays (A historical20/3, B historical40, C)|A 7 correct accepted / 13 incorrect rejected / 3 invalid rejected; B raw40, typed26, exact22, accepted22, wrong accepted0, compiler rejects14|same values asserted by `VietnameseCorroborationFixTest` and `VietnameseSemanticQualityTest` in the passing final package; C retained-response tests pass; no live calls|none|

AE2E1-018 is reported, not hidden: original sealed PASS preserved; new replay mismatches the original oracle because the generic fixture returns only 3-star cards for a 4-star request. The change is intentional and covered by AEC1-001 (conformant positive) and AEC1-002 (inconsistent negative). The reviewed main60 numerical target therefore holds at 59/60 with a different failing scenario. Message text also changed for AE2E1-004 (disclosure of a removed above-maximum card); still exact.

Dataset hashes verified: VEX1 `7188532…`, VNE1 `9771883…`, local development oracle `c049d90…`, Fresh20 `6cf4167…`, hybrid challenge40 `99d0759…`, historical `5a1b70e…`, and the 9-entry v1 preservation record ([verification](full-synthetic-e2e-closure-v1/preserved-dataset-hash-verification-v1.json)).

## Quality targets

All internal targets are met on executed evidence: targeted exact 100% scenarios/turns; positive controls 12/12; directly verifiable conformance, inconsistent-response safety, reference authority, partial comparison, commit/cancellation, revision/isolation, budget and applicable unauthorized-scope controls 100%. Observed critical invariant violations 0 ([checks](full-synthetic-e2e-closure-v1/critical-invariant-checks-v1.json)). Previous candidate: 2 nonconforming admissions in sealed AE2E1-018; new candidate: 0.

## Remaining failures and limitations

- Reviewed main60 AE2E1-018 (intentional, original oracle unchanged); current-policy v1 POLICY1-008 (authoring diagnostic, D4 unresolved); 13 historical failures (D2/D3 conflicts, E33 unverified-price behavior preserved).
- Request-bound-only criteria; returned-page-only filtering; synthetic fixtures only.
- Cooperative cancellation, single-process store; no ingress supersession; deadline controls use a 1 s test configuration.
- Unexecuted permutations are not claimed safe.

Final development acceptance: **FULL_SYNTHETIC_AGENT_E2E_DEVELOPMENT_TARGET_MET** (internal synthetic only).
