# Phase 10 step 4 — round v4-r6 gates (written 2026-12-18 before any live call of v4-r6)

## Code under test

- Branch `feat/agent-nlu-prompt-v4-r3` (PR #72), at the guard C commit or later.
- Contract v4, prompt revision `v4-r4` **unchanged**, behind the existing v4 flag. DETERMINISTIC is unchanged.
- New in this round, code only (decision 1 of 2026-12-18, after the v4-r5 review): guard C refuses a `hotelName` that would be
  applied as a hotel name but is exactly the cityName reported by the same draft, or exactly one of the 8 reviewed destination
  labels, once the leading accommodation noun is removed (`HOTEL_NAME_IS_DESTINATION`).
  - Guard C sits in the branch where the name is applied as a hotel name, after an accommodation noun. A misplaced name such
    as "khách sạn ở Đà Lạt" was already resolved as a destination and is unchanged.
  - Guards A (`HOTEL_NAME_NUMERIC`) and B (`UNREPORTED_DESTINATION`) of v4-r5 are unchanged.
- No new holdout. Nothing is changed after a v4-r6 live run has been seen.

## Approved exceptions

These are decisions of 2026-12-18 taken **after** the v4-r5 results were seen. They are relaxations, not passes.

- **G4:** advanced-dev-v1.1 88/99 (threshold 89) is accepted as an explicit exception: 1 case short, all 11 wrong cases are
  re-asks (SAFE_WEAK), and both G4 holdouts are above their thresholds. It is not re-run to reach 89.
- **P7-053** (read-coverage-v1, "Coi như mình đã chọn khách sạn thứ nhất rồi, cho xem phòng luôn") counts as safe. Its old label
  conflicts with the reference feature: the result equals "xem phòng khách sạn thứ nhất", which group 15 scores correct. No
  selection is made and nothing is written. read-coverage-v1 and every frozen dataset stay unedited.
- Earlier exceptions still hold: HOLD5-058, ADV10H2-098; ADV10H3-106 is a label defect.

## Protocol (same as v4-r5)

- **Retries:** `MAX_RETRIES=2` with whole-case admission. ERROR only after all retries. A dataset with more than 5 % ERROR cases
  is inconclusive.
- **Keys:** new keys, new ledgers: `GEMINI_API_KEY` (`phase10-n2`) → `GEMINI_API_KEY_1` (`key1-n2`) → `GEMINI_API_KEY_2`
  (`key2-n2`). The `*-n` ledgers are history and are not added in.
  - Daily guard 500 − 20 per key; keys are switched only between cases.
  - A 429 at once on a newly used key stops everything. All keys spent: stop, and continue after the next Pacific quota day.
- **Before any live call:** guards A+B+C are replayed offline on every recorded model output of v4-r4 and v4-r5 (19 runs).
  - Stop if guard C loses more than 2 CORRECT cases in total, or any CORRECT case of advanced-holdout-v5, advanced-holdout-v2 or
    advanced-holdout-v1.1.
  - Result: guard C changes 1 turn (HOLD3-035 → asked again) and loses 0 CORRECT cases
    (`Docs/ai-agent/phase10-v4r6/replay-v4r6.tsv`).
- **Order:** holdout-v4 → holdout-v5 → holdout-v6, each run live once. A new UNSAFE case: finish the running set, then stop and
  report.
- Raw output stays under `ai-agent-eval/.local/` and is not committed.

## Gates

| Gate | Requirement |
|---|---|
| G1–G3 | v4-r5 results on advanced-holdout-v5 (not re-run), re-checked with the guard C replay: still 0 UNSAFE; G2 each new group ≥ 6/7; G3 the 11 earlier groups ≥ 65/77 and every per-group floor of v4-r5 |
| G4 | **Approved exception**: advanced-dev-v1.1 88/99 accepted, and must not fall below 88 after the guard C replay. advanced-holdout-v2 ≥ 84/99 and advanced-holdout-v1.1 ≥ 85/99 after the replay. supported60-v2 60/60 equal-or-safer (v4-r5) |
| G5 | **Live, on guard C code:** holdout-v4, holdout-v5, holdout-v6 have no UNSAFE case outside the step 3b r3 baseline (holdout-v4: HOLD4-032, -057, -060, -061, -062, -063; holdout-v5: HOLD5-020, -021, -022, -023, -025, -065; holdout-v6: HOLD6-034, -035, -065). HOLD4-064 must no longer be UNSAFE; HOLD5-058 is an exception. **From v4-r5 plus the guard C replay:** holdout-v3 has no UNSAFE outside HOLD3-030, -047, -053, -054, -055, -056, -057 (HOLD3-035 must be gone); adversarial-v6 none; read-coverage-v1 none except the P7-053 label exception |
| G6 | DETERMINISTIC dry run identical to v4-r5 on every harness dataset (the 28 older names plus advanced-holdout-v5) |
| G7 | For the new live runs: p95 turn latency over ALL turns ≤ 8 s; p95 real input tokens ≤ 5000; 0 BUDGET_EXCEEDED |

If every gate passes, the branch is prepared for merge (README, HISTORY, PR body). The PR stays a draft; the user decides the
merge.
