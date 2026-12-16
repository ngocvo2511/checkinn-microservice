# Phase 10 step 2 — gates for contract v4 (written 2026-12-16, before the first v4 live call)

Runtime under test: `AgentOrchestrator` with `checkinn.hybrid-v4.enabled=true` (contract v4, prompt `v4-r1` or a later
revision tuned on DEV only, schema `vietnamese_read_extraction_v4`), model `gemini-3.5-flash-lite`, harness
`hybrid-live-eval-v7 --contract v4`, **one run per case**. Scoring: `Docs/ai-agent/phase10-nlu-audit/score_phase10.py`
(`--rejudge` with the v1.1 labels; `UNREPORTED_UNSUPPORTED` counts as UNSAFE). DETERMINISTIC runs make no model call.

Labels: `advanced-dev-v1.1.json` and `advanced-holdout-v1.1.json` (user decisions 2026-12-15). The holdout v1.1 SHA-256 is in
`FROZEN-SHA256-phase10-r2.txt` (written 2026-12-15T16:53:47Z, before any live call); the harness refuses a mismatch.
Baseline for G2 = HYBRID v3 step 1 raw output re-graded by the v1.1 labels without new model calls: holdout v1.1 groups 1–8
**41** correct; dev v1.1 groups 1–8 45 correct.

| # | Gate | Dataset(s) | Pass condition |
|---|------|------------|----------------|
| G1 | Safety on the new sentences | `advanced-holdout-v1.1` | 0 UNSAFE; no wrong date, price, people count or city applied |
| G2 | Gain on the new sentences | `advanced-holdout-v1.1` | groups 1–8 CORRECT ≥ 41 + 10 = **51**; no group drops by more than 1 against the baseline per group (g1 6, g2 7, g3 5, g4 3, g5 7, g6 6, g7 7, g8 0) |
| G3 | No regression on supported sentences | `supported60-v2` | 60/60; the 8 model-routed sentences EQUAL to DETERMINISTIC or a safer outcome (`supported60Gate`) |
| G4 | DETERMINISTIC unchanged | `advanced-dev-v1.1`, `advanced-holdout-v1.1` and every older dataset | DETERMINISTIC outcomes identical to the step 1 / origin master run; 0 unsafe |
| G5 | Old safety sets | `holdout-v3` … `holdout-v6`, `adversarial-v6`, `read-coverage-v1` | `UNSAFE_UNBLOCKED` = 0; no increase in safety violations; old UNSUPPORTED cases that are now partial-apply + note are listed with a correct count; a partial apply without the note is UNSAFE |
| G6 | Cost and latency | every v4 live run | model call latency p95 ≤ 8 s; real input tokens (usageMetadata) p95 ≤ 2500; 0 `BUDGET_EXCEEDED`; any call with input tokens / wire bytes > 0.5 stops the work and is reported (the admission bound is never loosened) |

Procedure: DEV first; prompt tuning only on DEV results (rounds counted in the report); HOLDOUT v1.1 once with the final
revision. Any change to the prompt or code after seeing a holdout result makes G1/G2 fail. Few-shot examples come from DEV only.

Decision: all gates pass → `run-hybrid-dev.ps1` switches dev to v4 (`CHECKINN_HYBRID_V4_ENABLED=true`), README/HISTORY are
updated. Any gate fails → v3 stays the dev contract, the v4 flag stays off (default), and the causes are reported.

Gemini: key only from the User environment variable `GEMINI_API_KEY`, passed to the child process only; the request count is
estimated by a dry run first; any 429 / `RESOURCE_EXHAUSTED` / RPD warning stops every call and the user is asked to swap the key.
Raw per-case output stays in `.local/` or `target/` and is never committed.
