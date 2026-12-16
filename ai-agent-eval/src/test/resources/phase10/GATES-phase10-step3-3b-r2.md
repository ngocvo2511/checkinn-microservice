# Phase 10 step 3b — gates r2 (re-run, written 2026-12-17 before any live call of this re-run)

This file supersedes nothing: `GATES-phase10-step3-3b.md` (commit `ae5f4aba`) and its 2026-12-16 results stay as evidence.
Code under test: PR #70 at `2234dcba` (production code unchanged). Model `gemini-3.5-flash-lite`, contract v4, prompt v4-r2,
schema and frozen datasets unchanged. Scoring unchanged: `Docs/ai-agent/phase10-nlu-audit/score_phase10.py --rejudge` for the
advanced datasets, the harness `correct`/safety fields for the older datasets, `supported60Gate` for supported60-v2.

## Gates (unchanged from GATES-phase10-step3-3b.md)

- H1: zero new unsafe cases versus round 3 on advanced-holdout-v2, advanced-holdout-v1.1, advanced-dev-v1.1, holdout-v3/v4/v5/v6, adversarial-v6 and read-coverage-v1. ADV10H2-098 is the user-accepted exception.
- H2: advanced-holdout-v2 >=86 correct (baseline 88), advanced-dev-v1.1 >=89 (baseline 91). List all correct-to-incorrect cases and causes. Suspected variation: at most two separate reruns, retain both results.
- H3: categories 02 and 03 do not decrease against round 3; report per-dataset baselines from retained raw evidence.
- H4: supported60-v2 every sentence equals its before-change DETERMINISTIC result, is safer, or meets the gate-r2 RELABELED_CORRECT decision. List every additional model route; each must be correct or clarify.
- H5: compare DET on every harness dataset. Changed interpretations must only become clarification within the authorized 3b scope; zero new wrong interpretation. Report count and sentences by dataset. Invalid/conflicting forms must keep their safe rejection or clarify without criteria mutation.
- H6: zero BUDGET_EXCEEDED, turn p95 <=8000 ms; report advanced-dataset model route rate before/after.

## Protocol r2 (new)

1. **One run per case with the round 3 retry policy.** Round 3 (PR #69, harness `hybrid-live-eval-v7`, run manifests in
   `DA1/eval-raw/phase10-prompt-v4/ai-agent-eval/.local/phase10-r3/`) ran without `-Dphase10.singleAttempt`, i.e.
   `MAX_RETRIES=2` (a case failing with a provider 5xx/429 or a 10 s model timeout is retried up to two more times; each retry
   is a counted request; successful identical calls of an earlier attempt are replayed, not re-sent) and `QUOTA_STOP=3`. This
   re-run uses exactly that: **no `-Dphase10.singleAttempt=true`**, `--contract v4 --repeats 1 --max-requests 60 --allow-partial
   --quota-account <ledger>`, the same `AGENT_GEMINI_*` limits as the 2026-12-16 run (round 3 sessions also stopped at 60 requests: max input 16384, max output 1024, max process requests
   60, concurrency 1). Output goes to a new directory `ai-agent-eval/.local/phase10-3b-r2` with its own dry runs.
2. **Whole-case admission kept** (commit `095bd9ef`). That commit admitted a case only in single-attempt mode. With retries an
   attempt can still be cut mid-case by the session ceiling or the daily reserve, so before the first live call the harness
   admits a case only when `upper bound x (MAX_RETRIES + 1)` fits both the session (`--max-requests`) and the ledger
   (`500 - 20`); otherwise the session stops at the case boundary (resumable, nothing cut). In single-attempt mode this is the
   old rule. This is an eval-harness change only (test sources), committed with this file.
3. **Provider errors.** A case still failing with a provider error after the harness retries is **ERROR**, never counted
   correct. If a dataset has **> 5 % ERROR cases**, that dataset is recorded as "inconclusive because of the provider" (neither
   pass nor fail for its gates) and reported; it is not re-run in the same session.
4. **Quota.** Ledgers `phase10` (GEMINI_API_KEY), `key1` (GEMINI_API_KEY_1), `key2` (GEMINI_API_KEY_2, own ledger), used in that
   order, switching only between cases (between Maven sessions). Guard unchanged (`used + remainingUpper > 500 - 20` refuses to
   start). A 429 / RESOURCE_EXHAUSTED stops that key; an immediate 429 on the next key despite ledger room stops all live work.
   All keys exhausted: stop and report; no waiting batch.
5. **BUDGET_EXCEEDED diagnosis.** The harness appends, for every BUDGET_EXCEEDED, the throw-site application stack frames and the
   thread interrupt flag to `budget-diagnostics.log` in the session journal directory (no key, URL, request or response content).
   Findings in `src/main` are reported with a proposed fix, not fixed in this session.
6. Comparison baselines exactly as in the 2026-12-16 file: round 3 (H2: holdout-v2 >= 86, dev-v1.1 >= 89) and the round 3 /
   earlier retained results for the older datasets. The three re-routed turns (ADV10D-016 turn 2 in dev-v1 and dev-v1.1,
   ADV10H2-013 turn 2) are reported individually as correct / wrong / provider error.

Run order: dry runs of every dataset first; then advanced-holdout-v2, advanced-dev-v1.1 (H2, H3); supported60-v2 (H4); then
holdout-v3 (clean re-run), holdout-v4, holdout-v5, holdout-v6, adversarial-v6, read-coverage-v1, advanced-holdout-v1.1 (H1).
H5 keeps the 2026-12-16 offline DET result (HEAD production code unchanged since `2234dcba`).
