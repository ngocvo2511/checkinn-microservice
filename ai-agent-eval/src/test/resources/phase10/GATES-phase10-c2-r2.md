# Phase 10 contract C2-r2 · v4-r7

All [C2 S1–S7 thresholds, baselines, run IDs, exceptions, safety stops and measurement rules](GATES-phase10-c2.md) remain binding. This is a new round on the same branch. Frozen v1 at 5780a607 failed S1 and S2 with 33/40 and two UNSAFE. Never rescore it. No new exceptions.

After 7bc7bc21, b3601971 introduced three prompt clarifications and selection-dev-v2. 0fe85dfe locked the prompt after 11/12 then 12/12. This freeze commit adds selection-holdout-v2, SHA and oracle support. For v2 only, an ordinal hotel price question succeeds when the selected hotel is the requested one and the grounded response lists its room types with prices. Multiple choices must clarify without comparing. No references from earlier turns.

Run selection-holdout-v2 once after push. Only proceed on S1 and S2 success. Then follow the original regression order, reporting comparison routes separately and comparing C1 pair-quality and group results on compare-shift-holdout-v1. No changes to the prompt or production code after holdout.
