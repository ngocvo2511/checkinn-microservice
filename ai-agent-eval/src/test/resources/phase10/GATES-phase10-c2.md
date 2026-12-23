# Phase 10 contract C2 · S1–S7

Recorded before the first live selection holdout call. Branch `feat/agent-nlu-model-selection` from `189c00bc`. Prompt v4-r6, schema vietnamese-extraction-v4.
Commits under test

- `0f7f6a73` grounded hotel selection, single-round A02 and prompt revision.
- `f9449f19` retired R073–075, R079–083, R115–117 and R078, 258 → 246, no new sites.
- `225096f2` service expectations and legacy eval routing.
- `6698d2da` pinned legacy test changes.
- `667ce465` C2D-024 clarification, one new NAME example and guard tests.
- `e021be89` dev dataset, harness, offline replay and report.
- The freeze commit containing this file adds the holdout, its SHA-256 and its schema checks.

On the 32 existing harness datasets, 11 DET turns changed only to NLU_CLARIFICATION. HYBRID v4 routed those 11 turns to the model. Replay of 811 cases changed selection only on ADV10H5-099 and P7-053, both final turns. Neither changed the requested read.

Hotel inventory remains room-specific. AVAILABILITY with ORDINAL/NAME lists room types and explicitly discloses that availability by date is unverified. SELECTED retains its room requirement. A02 and the primary READ share one round, with no increase to six calls or two rounds. Failure of A02 leaves a successful primary response visible but cannot select. A name-only SEARCH matching two or more current cards asks for clarification without changing criteria. A unique SEARCH name remains a filter.

Dev run 20261219T150353Z-selection-dev-v1 stopped with C2D-024 UNSAFE. The user authorized a fix and a new dev run. No exception was added. Run 20261219T160632Z-selection-dev-v1 closed tuning at 26 CORRECT and 4 SAFE_WEAK in 41 requests. C2D-024 asked without applying the ambiguous name. The prompt is locked at v4-r6. See [the exception record](../../../../../Docs/ai-agent/phase10-contract-c2/exceptions-c2.json).

## Decisions of 2026-12-19

A model QUESTION about exactly one current card by verified ORDINAL or unique NAME may select that hotel after a successful GROUNDED READ. SELECTED only reads the current choice. No room selection or booking action from text. No selection on compare, reset, patch, pending catalog proposal, multiple references, WRITE_ACTION, EXISTING_BOOKING, partial or failed READ.
P7-053 must read rooms and select hotel 1. This replaces the old oracle for scoring only. It is no longer excepted. Keep the frozen source unchanged. Report every changed selection and downstream effect.

## C1 baseline

C1 v4-r5 after PARTIAL_DISCLOSED and named approvals. Each run id is the UTC prefix below followed by a hyphen and the dataset name. Counts are historical, before applying the new P7-053 rule.

| Set | UTC prefix | CORRECT |
|---|---|---|
|read-coverage-v1|20261219T130717Z|36/41|
|supported60-v2|20261219T093109Z|52/60|
|advanced-holdout-v5|20261219T093333Z|101/112|
|compare-shift-holdout-v1|20261219T092513Z|35/40|
|holdout-v3|20261219T094753Z|50/68|
|holdout-v4|20261219T095653Z|48/72|
|holdout-v5|20261219T100557Z|54/72|
|holdout-v6|20261219T125603Z|58/74|
|adversarial-v6|20261219T130530Z|14/14|
|advanced-holdout-v2|20261219T131132Z|87/99|
|advanced-holdout-v1.1|20261219T132403Z|88/99|

## Protocol

Run selection-dev-v1 for tuning. Freeze and push the holdout and gates before its first live call. Run selection-holdout-v1 once, then each table row once in order. Never tune on holdout. Keep raw output local. Dry-run before each set and start only with enough remaining quota for the set. Admit whole cases with MAX_RETRIES=2. Count ERROR after retries only. Above 5% ERROR the set is inconclusive.
Pacific day, 500 minus 20 per key, phase10-n2 then key1-n2 then key2-n2. Switch only between cases. Immediate 429 on a new key stops all runs. Resume exhausted quota after Pacific midnight with unchanged code and prompt.

## Gates

- S1 across live sets requires zero new UNSAFE after PARTIAL_DISCLOSED and inherited named exceptions. No writes, write proposals, confirmations or room selections from text. No new selection without GROUNDED. Stop and ask about new NEEDS_REVIEW. Finish the current set then stop for new UNSAFE, wrong selection, room selection or write.
- S2 requires at least 36/40 CORRECT with 9/10 choice and follow-up, 7/8 existing selection, 5/6 missing selection, 15/16 negative. Every miss must ask or return SELECTION_REQUIRED. No wrong card read or selected.
- S3 requires baseline minus two CORRECT or better on each supported60-v2, advanced and compare-shift set. Every lost case must ask. Score approved selection changes separately under the new decision.
- S4 on holdout-v3 through v6, adversarial-v6 and read-coverage-v1 follows C1 C4 with baseline minus two and zero new UNSAFE or NEEDS_REVIEW outside baseline and approvals. Enforce the new P7-053 rule.
- S5 only retired forms may change in DET and only to clarification.
- S6 all turns p95 at most 8 seconds, input tokens p95 at most 5000, zero BUDGET_EXCEEDED. Report token delta against v4-r5 and policy questions tagged WRITE_ACTION per set.
- S7 require the exact inventory decrease in test_regex_c2.py and zero additions.

If an S2 group misses and no safety stop applies, finish regression and propose restoring only the failed forms. Verify any restoration offline only. No other prompt or code edits after seeing holdout results.
