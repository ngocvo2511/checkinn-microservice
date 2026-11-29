# Commit cancellation and context budget closure v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. OFF/FAKE/liveOFF unchanged. No authenticated ingress, supersession or latest-response delivery. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

## Actual commit boundary (before this batch)

`AgentOrchestrator.runTurn`, context/extraction path: (1) last `budget.check()` and lease-expiry check; (2) build next selection, result-set references (`ResultSetReferences.fromAnswer`), pending clarification and the next `ConversationState`; (3) `lease.commit` → `InMemoryConversationStore` monitor writes the state (linearization point); (4) try-with-resources releases the lease; (5) return. A cancellation set during step 2 was not observed, so a turn could commit after cancellation had been requested: a concrete check-then-commit gap.

## Fix (minimal, no new infrastructure)

- `ConversationStore.Lease` gains `commit(state, BooleanSupplier cancelled)`; the default checks then commits. `InMemoryConversationStore` checks inside its commit monitor, so admission and the write are one critical section.
- The orchestrator builds the complete next state first, then runs the final `budget.check()` and lease-expiry check, then commits through the guarded method (context and offline-extraction modes only; legacy scoped `turn()` semantics unchanged).

Guarantee: a cancellation that is visible when the store evaluates commit admission prevents the commit, so no criteria, evidence, selection, references, revision or pending-clarification write happens. A commit that has linearized is never rolled back. A dispatched HTTP request is not retracted; its result is ignored. Response delivery is outside this internal boundary. This is not a universal race-freedom claim: a cancellation arriving after admission is a post-commit cancellation.

## Deterministic control

Test-only store decorator (in the existing evaluator): its guarded `commit` sets the turn's cancellation flag and then delegates to the real store, after the orchestrator's last check and before the real monitor admission. No sleeps, no debug endpoint, no production flag, no mocked commit outcome.

|ID|Scenario|Before/after|
|---|---|---|
|AEC1-021|dated state → "Đổi sang Huế": interpretation, A01 READ (1 attempt), grounding done, cancel at admission|CANCELLED; state object identical (criteria Đà Lạt, revision 1, references kept); 2 fake calls, none after|
|AEC1-022|same, then same expected revision 1|GROUNDED, revision 2, Huế, new references; no leaked lease or pending|
|AEC1-023|first-ever turn cancelled at admission|no session exists; next turn starts at revision 1|
|AEC1-024|comparison (3 READs) cancelled at admission|evidence/references/revision unchanged|
|JUnit store admission|guard true / cancel after linearization|NOT_COMMITTED / COMMITTED_RETAINED|
|JUnit competing turns|A blocked in READ (latch); B same conversation+revision; other conversation|B SESSION_BUSY; A commits revision 1; stale B retry REVISION_CONFLICT with identical state; other conversation unaffected|

With the guard removed, AEC1-021…024 fail (mutation run), so the control detects the gap. Existing in-flight READ, pre-interpretation and model-step cancellation controls still pass.

## Context-entry budget

Production limits verified in `AgentProperties` defaults and approval check: 30 s turn, 10 s model, 10 s tool, 3 model calls, 2 rounds, 6 proposals, 6 HTTP attempts, 0 retries. Not changed. Shorter limits below are test configurations only.

|Limit|Context reachable?|Executed boundary|Counters|Outcome/state|
|---|---|---|---|---|
|Tool rounds (2)|yes|AEC1-025 repeating proposer|models 3, rounds 2, proposals 3, HTTP 1, denials 1|ROUND_BUDGET; no 4th model call; no new evidence/references|
|Model calls (3)|not beyond 3 at production limits: each call either ends the turn or consumes a round|AEC1-025 (max 3) + AEC1-026 models=2|models 2, rounds 2, HTTP 1|MODEL_BUDGET; no 3rd dispatch|
|Proposals (6)|yes|AEC1-027 4+3 across rounds; AEC1-028 exactly 6 mixed|4 / 6 admitted; denials 3 / 5; HTTP 1|PROPOSAL_BUDGET before any 2nd-round dispatch / GROUNDED|
|HTTP attempts (6)|PROVEN_UNREACHABLE: max 3 per context turn (catalogs+A01; A01+2×A02; A04+A05), dedup per args/revision|AEC1-029 attempts=2 in comparison; shared six-failure/seventh-blocked test|HTTP 2; third never dispatched|HTTP_BUDGET; references kept|
|Turn deadline|yes|JUnit 1 s configuration: model blocked; READ beyond deadline|0 / 1 attempt|TURN_TIMEOUT; no session committed; recovery revision 1|
|Tool timeout|yes|JUnit 1 s registry timeout; AEC1-020|1 attempt, 0 retries|READ_UNAVAILABLE, no OK A01 evidence|

No budget reset was observed across route changes, comparison or failures (single `TurnBudget` per turn). NLU model calls 0; fake planning calls are counted separately (79 in the targeted cohort). The orchestrator has no injectable ticker, so deadline controls use the real monotonic clock with a 1 s test deadline and a latch-blocked model; no production limit changed.

[Budget counters](full-synthetic-e2e-closure-v1/targeted-budget-counters-v1.json), [state transitions](full-synthetic-e2e-closure-v1/targeted-state-transitions-v1.json), [controls](full-synthetic-e2e-closure-v1/targeted-closure-controls-v1.json).
