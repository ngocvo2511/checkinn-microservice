# Budget, cancellation and isolation verification v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. OFF/FAKE/liveOFF unchanged; no public/authenticated/live/real-domain acceptance. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

Actual approved maximums:30s turn,3 model calls,2 rounds,6 proposals,6 HTTP attempts,10s tool timeout,0 retries. Test harness uses shorter10s turns and1s registry timeout; timeout controls do not change production limits or replenish budgets.

Frozen main executes seven-proposal admission rejection. Existing hardCapsUseMonotonicTimeAndNeverReset exhausts model/proposal/round counts and the30s ticker; sixActualFailedHttpAttemptsAreCountedAndSeventhIsBlocked executes6 failures and denies the seventh. Individual tool/provider/turn timeouts, catalog and comparison shared budgets run in the final package. Rejected and failed calls consume their defined counters; no nested budget reset.

Context pre-interpretation/fake-model cancellation are frozen in main. New context in-flight READ control sends1 request, observes cancellation, stops follow-up model dispatch and leaves the store absent: no criteria/evidence commit. Subsequent valid turn commits revision1. Context development controls cover cancellation after interpretation/model and competing relative turns. A dispatched HTTP request is not claimed retractable; local results are ignored and commit prevented.

Existing lease/stale revision/relative update/selection-event concurrency/session TTL tests execute. No automatic rebase, cross-session mutation or lost update is observed. Internal isolation is not authenticated conversation ownership. Legacy/scoped Request cancellation is not relabeled as context-entry cancellation.

Missing: every exhaustion limit as an independently frozen complete Vietnamese conversation and deterministic injection at every requested dispatch/immediately-before-commit point. Shared unit/policy controls prove their own boundary. Cooperative polling does not prove atomic cancellation at every race instant. These gaps prevent full requested qualification; E30 remains NOT_RUN.

[Executed counters](full-synthetic-e2e-v1/budget-counters-v1.json), [in-flight observation](full-synthetic-e2e-v1/context-inflight-cancellation.json), [full package log](full-synthetic-e2e-v1/final-package-v2.log).
