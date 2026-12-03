# Batch 10B.5A-final — targeted synthetic E2E acceptance closure

**FULL_SYNTHETIC_AGENT_E2E_DEVELOPMENT_TARGET_MET** (internal synthetic development acceptance; not production acceptance).

28/11/2026, Asia/Ho_Chi_Minh. Real production parser, context resolver, criteria, store, policy, adapters, projection, grounding and commit; scripted fake planning model, loopback domains, evaluation clock. OFF/FAKE/liveOFF unchanged.

|Track|Status|
|---|---|
|CONTEXT_ACCEPTANCE_CHECKPOINT|PASSED (40/40, 85/85 reviewed; strict 37/40, 81/85 preserved)|
|FULL_SYNTHETIC_AGENT_E2E|DEVELOPMENT_TARGET_MET|
|PUBLIC_API_E2E / AUTHENTICATED_INGRESS_E2E|NOT_RUN|
|REAL_DOMAIN_INTEGRATION / LIVE_GEMINI_EVALUATION|NOT_RUN|
|E30|NOT_RUN|
|D07/D08|UNACCEPTED|
|D4|UNRESOLVED|

## Baseline and preservation

Branch `feat/ai-agent-gemini-evaluation`, HEAD `9ae4f7d2c25082918585033af583200eb64eb47f` (unchanged). Default Java is 8; Liberica 21.0.9 was used through process-local JAVA_HOME/PATH only. Baseline `mvn -o -B -ntp -pl ai-agent-service package`: 1361 PASS, 0 failures/errors/skips, matching the reported baseline ([log](full-synthetic-e2e-closure-v1/baseline-verification.log)). Preflight git status saved ([status](full-synthetic-e2e-closure-v1/preflight-git-status.txt)); all preexisting tracked/untracked/IDE changes preserved. Git was used only for status, diff and rev-parse: nothing staged, committed, pushed, stashed, reset, checked out or cleaned. All 88 sealed `full-synthetic-e2e-v1/` artifacts are byte-identical. Actual evidence matched the reported baseline; one clarification: the non-context historical mode was already 25/14/0/1 at baseline, while the reported 26/13/0/1 is the context mode.

## Implemented changes (6 production files, all in ai-agent-service)

1. `GroundingGate` — A01 criteria-conformance gate (star set, inclusive min/max on `unitPrice`, exact BigDecimal), before rendering, result-set references and comparison. All-nonconforming → `INSUFFICIENT_EVIDENCE`; partial → excluded count, returned-page scope and disclosure. D1 strict boundary unchanged.
2. `ComparisonRouting` — one bounded ordinal-pair pattern (thứ nhất…thứ năm, thứ/số 1–9, "và"/"với", either order); repeated ordinal does not parse.
3. `ConversationStore` / `InMemoryConversationStore` — guarded `commit(state, cancelled)` evaluated inside the store monitor.
4. `AgentOrchestrator` — builds the full next state, then the final cancellation/deadline/expiry check, then the guarded commit (context and offline-extraction modes).
5. `ResultSetReferences` — package-private read accessor for evaluation evidence only.

Tests: `FullSyntheticE2ETest` extended backward-compatibly; new `TargetedClosureControlsTest`. No dependency, public API, schema, Gateway, config, other service, frontend or historical oracle change. No new route, tool, framework or persistence.

## Results

- Formal targeted dataset: 29/29 scenarios, 53/53 turns, positive 12/12; every added predicate 100%; mutation run proves the evaluator detects the absence of either fix (20/29).
- Criteria conformance: AE2E1-018 root cause shown; 307 A01 conformance checks and 552 grounded field groups across targeted and replays, 0 failures. [Report](AI_AGENT_FINAL_RESPONSE_CRITERIA_CONFORMANCE_V1.md).
- Ordinal/reference/partial comparison: AE2E1-033 now SELECTION_REQUIRED with 0 READ; first/third, reversed, numeric, 2nd/4th of four resolve correctly; six partial-failure mechanisms safe; no stale price. [Report](AI_AGENT_ORDINAL_REFERENCE_AND_PARTIAL_COMPARISON_CLOSURE_V1.md).
- Commit/cancellation and budget: check-then-commit gap fixed; immediately-before-commit cancellation leaves state identical; recovery and competing revisions correct; round/proposal/model/deadline/timeout limits executed at context entry, HTTP six proven unreachable (max 3) plus a tighter-limit control. [Report](AI_AGENT_COMMIT_CANCELLATION_AND_CONTEXT_BUDGET_CLOSURE_V1.md).
- Unauthorized scope: 37/37 denied with 0 dispatches across A01–A10 and shared controls; 6 authorized counterparts dispatch once. [Report](AI_AGENT_READ_TOOL_UNAUTHORIZED_SCOPE_MATRIX_V1.md).
- Regressions: context checkpoint, supported60 (60/60, 0 NLU calls), fresh12, current-policy v1/v2, supplemental, routes-extra and historical 26/13/0/1 unchanged; reviewed main60 59/60 with 033 fixed and 018 intentionally changed. [Report](AI_AGENT_SYNTHETIC_E2E_FINAL_ACCEPTANCE_AND_REGRESSION_V1.md).
- Critical invariants: observed violations 0 in executed assertions; previous candidate's 2 nonconforming admissions eliminated.

Final `mvn -o -B -ntp -pl ai-agent-service package`: **1373 tests PASS**, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS (+12 invocations) ([log](full-synthetic-e2e-closure-v1/final-package-v1.log)). JUnit PASS is not by itself the business evaluation result; the evaluation evidence is the frozen formal cohort, the replays and the audits above.

## Remaining limitations

Destination, adults/children, amenity, accommodation-type and guest-rating criteria are request-bound only (no sufficient A01 witness). Filtering applies to the returned page only. Cancellation is cooperative with store-monitor admission, single-process, with no authenticated ordered ingress or supersession. Deadline controls use a 1 s test configuration on the real monotonic clock. A06/A07/A08/A10 have no Vietnamese route. Synthetic fixtures only; universal safety is not claimed from zero observed violations.

## Next batch

Proceed to **BATCH 10B.5B — Public Agent API, JWT Authentication and Conversation Ownership**: public DTO contract, JWT authentication, authenticated conversation creation/ownership and cross-user denial, input validation and safe errors, the trusted UI selection/confirmation boundary, and integration with this internal Agent. Gateway integration, ordered ingress/supersession, E30, runtime model, frontend chatbot and real domain integration follow afterwards. Do not promote runtime, activate Gemini or carry local live-evaluation approval infrastructure into the ordinary runtime.

Evidence index: [full-synthetic-e2e-closure-v1/](full-synthetic-e2e-closure-v1/) — preflight, baseline, dataset/freeze/oracle, formal observations, per-scenario/per-turn, traces, final responses, state transitions, budget counters, closure controls, scope matrix, invariants, coverage matrix, regression comparison, replays, preserved hashes, changed files, final verification.
