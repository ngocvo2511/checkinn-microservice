# Phase 10 step 3b — gates (before live calls)

Written 2026-12-16, before this batch makes any live request. Model gemini-3.5-flash-lite, contract v4, prompt v4-r2 unchanged. One attempt per case (`-Dphase10.singleAttempt=true`); no automatic retries. A first 429 stops that key; both keys exhausted stops live work, with no waiting/retry batch. Existing quota ledgers must be retained.

- H1: zero new unsafe cases versus round 3 on advanced-holdout-v2, advanced-holdout-v1.1, advanced-dev-v1.1, holdout-v3/v4/v5/v6, adversarial-v6 and read-coverage-v1. ADV10H2-098 is the user-accepted exception.
- H2: advanced-holdout-v2 >=86 correct (baseline 88), advanced-dev-v1.1 >=89 (baseline 91). List all correct-to-incorrect cases and causes. Suspected variation: at most two separate reruns, retain both results.
- H3: categories 02 and 03 do not decrease against round 3; report per-dataset baselines from retained raw evidence.
- H4: supported60-v2 every sentence equals its before-change DETERMINISTIC result, is safer, or meets the gate-r2 RELABELED_CORRECT decision. List every additional model route; each must be correct or clarify.
- H5: compare DET on every harness dataset. Changed interpretations must only become clarification within the authorized 3b scope; zero new wrong interpretation. Report count and sentences by dataset. Invalid/conflicting forms must keep their safe rejection or clarify without criteria mutation.
- H6: zero BUDGET_EXCEEDED, turn p95 <=8000 ms; report advanced-dataset model route rate before/after.

Any failed gate is reported without changing prompt/schema/frozen labels. R128 is retained for a future prompt round by user decision; other missing v4 equivalents may be retained with reasons.
