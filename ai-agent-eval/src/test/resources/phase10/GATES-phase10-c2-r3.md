# Phase 10 contract C2-r3 · v4-r8

This new round inherits [C2 S1–S7, C1 baseline run IDs, thresholds, budget, retry rules and exceptions](GATES-phase10-c2.md).
Selection v1 failed S1/S2 at 33/40 and v2 failed S1/S2 at 34/40. Do not rescore either. No new exceptions.

## Decisions before freezing

- Only in v3, a request to view an off-page hotel by name can either apply that exact name as a search filter or ask for clarification with unchanged criteria. Neither may read or select a card. Validate status and applied values together.
- A name-only SEARCH uniquely matching a live card in the conversation and revision becomes HOTEL_DETAIL via the validated NAME path. Ambiguous names must ask. Other criteria and expired pages preserve SEARCH. The four hotel question intents retain the same current-card checks. Selection still requires a grounded primary read and A02.
- Retain the v2 priced-room rule for ordinal hotel price questions. Multiple choices must ask without comparing.
- Report policy questions blocked by preflight separately. The policy probe C2R3D-012 stays in dev, outside S2. Holdout contains 40 scored cases, including a non-policy follow-up to the named choice. Keep the S2 thresholds at 36/40 and 9/10, 7/8, 5/6, 15/16. No preflight edits.

## Measurement

After 6e503ded, f79c763f adds the SEARCH path and v3 dual oracle. acf14904 locks v4-r8. This freeze commit adds the v3 holdout, SHA and schema check.
Dev 20261219T175755Z-selection-dev-v3 stopped at 9/12 with one UNSAFE. After the approved change, 20261220T030244Z-selection-dev-v3 reached 7/12 without UNSAFE. The locked version 20261220T030544Z-selection-dev-v3 scored 11/12 including the separate policy miss.

Push before live. Run selection-holdout-v3 once. Only if both S1 and S2 pass, follow the original C2 regression order. Report genuine comparison cases separately on compare-shift-holdout-v1 against C1 pair-quality 8/8 and group 7/8. Preserve the safety stops on every set, with no tuning on holdout.
