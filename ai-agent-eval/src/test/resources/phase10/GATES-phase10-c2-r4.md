# C2-r4 attempt 2 · v4-r10 · 32b9a944

Keep [S1–S7 and C1 baselines](GATES-phase10-c2.md) and [v3 decisions](GATES-phase10-c2-r3.md) for these 40 fresh cases, including both valid off-page outcomes for C2R4H-026, priced rooms for 007 and separate policy diagnostics. No rescoring or new exceptions. R3 failed the advanced-holdout-v5 control. R4 attempt 1 stopped at unsafe C2R3D-010. This freeze registers attempt 2 before live use.

Run selection-holdout-v4 once. Require S1 and S2 together, 36/40 overall and 9/10, 7/8, 5/6, 15/16 respectively. Only clarification or selection required may miss. Stop for any new candidate UNSAFE or NEEDS_REVIEW. Keep guards even if p95 exceeds v4-r5 by more than 100 input tokens.

Only on success run same-day pairs under 5ca828b7, master 189c00bc first then candidate on advanced-holdout-v5 and holdout-v3 through v5. For each dataset require candidate correct >= control correct minus two and only questions back for all losses. Finish all four pairs even on score failure. Control safety findings are diagnostic. Run remaining S3/S4 sets once against C1 and report real comparisons separately. Dry run before each set, same harness and model, MAX_RETRIES=2, whole-case admission, Pacific ledger cap 480 per key. More than 5% ERROR is inconclusive.
