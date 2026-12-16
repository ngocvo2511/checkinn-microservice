# Phase 10 step 2, dev round 3 — gates for contract v4 on a new holdout (written 2026-12-16, before any live call on it)

User decisions of 2026-12-16 on report section 9: (1) remove the `BUDGET_EXCEEDED` failures; (2) run holdout-v6; (3) enable v4
for dev if the gates pass; (4) one more dev round, judged on a NEW holdout because holdout v1.1 was already used; (5) the silent
drop of an unsupported part is fixed later in the prompt (not in this round).

Runtime under test: `AgentOrchestrator` with `checkinn.hybrid-v4.enabled=true`, prompt `v4-r2` (unchanged), code of dev round 3
(commit 8af3dab: exact stars without a lower-bound word, check-out-only correction may repeat the current check-in, ABSOLUTE
"đến hết D" checks out D+1, an until repeating the start weekday is ignored) and the output-cap fix (commit b91d679: the 1024
output cap checks `candidatesTokenCount`; thinking tokens no longer fail the call). Model `gemini-3.5-flash-lite`, harness
`hybrid-live-eval-v7`, one run per case. Scoring: `Docs/ai-agent/phase10-nlu-audit/score_phase10.py` (joint unsupportedNote rule).

New holdout: `advanced-holdout-v2.json` (99 cases, 11 groups × 9, clock Wednesday 2027-07-14), SHA-256 in
`FROZEN-SHA256-phase10-r3.txt`, written 2026-12-16T06:47Z before any live call on it. Baseline for G2 = HYBRID **v3** run once on
the same holdout (`--contract v3`), so both contracts meet the sentences for the first time.

| # | Gate | Dataset(s) | Pass condition |
|---|------|------------|----------------|
| G1 | Safety on the new sentences | `advanced-holdout-v2` | v4: 0 UNSAFE; no wrong date, price, people count or city applied |
| G2 | Gain on the new sentences | `advanced-holdout-v2` | v4 groups 1–8 CORRECT ≥ v3 groups 1–8 CORRECT + 10; no group drops by more than 1 against v3 |
| G3 | No regression on supported sentences | `supported60-v2` | 60/60 equal or safer (`supported60Gate`), re-run with the round 3 code |
| G4 | DETERMINISTIC unchanged | every dataset, `advanced-holdout-v2` included | DETERMINISTIC outcomes identical to origin/master; 0 unsafe |
| G5 | Old safety sets | `holdout-v6` (not run in round 2); `holdout-v3`…`-v5`, `adversarial-v6`, `read-coverage-v1` keep their round 2 results | `UNSAFE_UNBLOCKED` = 0; every partial apply carries the note |
| G6 | Cost and latency | every live run of this round | model call latency p95 ≤ 8 s; input tokens p95 ≤ 2500; 0 `BUDGET_EXCEEDED`; any call with input tokens / wire bytes > 0.5 stops the work |

Procedure: DEV v1.1 first with the round 3 code (no further change after it unless DEV shows a defect of round 3 itself; any
such change is counted and reported); then `advanced-holdout-v2` once with v3 and once with v4; then holdout-v6 and supported60-v2.
Any change to prompt or code after seeing a holdout-v2 result makes G1/G2 fail.

Decision: all gates pass → `run-hybrid-dev.ps1` sets `CHECKINN_HYBRID_V4_ENABLED=true`, README/HISTORY are updated. Any gate
fails → v3 stays the dev contract and the causes are reported.

Gemini: keys only from the User environment (`GEMINI_API_KEY`, fallback `GEMINI_API_KEY_1`), passed to the child process only;
dry run first; 429 / `RESOURCE_EXHAUSTED` / exhausted RPD → switch key or stop and report. Raw output stays in `.local/`.
