# Phase 10 step 3b — gates r3 (written 2026-12-17 before any live call of this run)

Same gates H1–H6 and the same protocol as `GATES-phase10-step3-3b-r2.md` (round 3 retry policy, no
`-Dphase10.singleAttempt`, whole-case admission, ERROR / > 5 % inconclusive rule, three ledgers in order, unchanged guard).

Code under test: PR #70 at `00a50dff` = r2 code plus the user-approved validator fix (word-number amounts of nights
ADD/SUBTRACT and SHIFT_DAYS read back from the span; no regex added; DETERMINISTIC identical on 24 datasets, 1314 cases).
Prompt v4-r2, schema, frozen datasets and scoring unchanged. Output directory `ai-agent-eval/.local/phase10-3b-r3`.

User decisions of 2026-12-17 applied to scoring: HOLD4-064 is an accepted exception (like ADV10H2-098), to be fixed in the next
prompt round. The BUDGET_EXCEEDED journal mislabel is left for a separate PR; H6 counts budget failures recorded in case files
and reports the harness throw-site diagnostic separately.

Datasets of this run, in order: advanced-dev-v1, advanced-dev-v1.1 (H2/H3 and the re-routed turn ADV10D-016 turn 2),
holdout-v5, holdout-v6, advanced-holdout-v1.1 (H1). Baselines as before: round 3 for advanced-dev-v1.1 (91, groups 02=10,
03=7); the latest earlier v4 live run for the others. advanced-holdout-v2, supported60-v2, holdout-v3, holdout-v4,
adversarial-v6 and read-coverage-v1 keep their r2 results (the fix only changes the validator path of nights/shift operations
written in words); this is reported as a limitation.
