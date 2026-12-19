# Phase 10 contract C1 — gates (written 2026-12-19, before the first live call of the holdout)

Contract C1 (user decisions 2026-12-19) closes three gaps of contract v4 that the batch 2 probe found. All of it ships in one draft PR:

- comparisons with a quality ("so sánh giá và đánh giá…", "… rẻ hơn");
- group references ("hai khách sạn đầu tiên", "hai khách sạn vừa tìm / đó / vừa rồi");
- "thêm" in a date shift.

The PR also removes the regex sites R026–R030, R124 and R127.

## Code under test

- Branch `feat/agent-nlu-contract-compare-shift`, from `origin/master` at `62370716`.
- Commits:
  - `a5743597`: contract + validator + prompt `v4-r5`.
  - `23f8b2e4`: removal of the 7 sites.
  - `bdc5072f`: "thêm" stays an intensifier next to another direction word.
  - Later commits: datasets, harness, gates.
- Prompt `PROMPT_REVISION_V4 = "v4-r5"`, schema `vietnamese-extraction-v4`.
- Regex inventory: 266 → 258 in total, group C 62 → 55, 0 sites added (`test_regex_c1.py`).

## Offline result (0 requests)

**DETERMINISTIC dry run** of all 32 harness datasets (1815 cases), `62370716` vs this branch: `det-turn-diff.tsv`, 46 changed turns.

- Every changed turn is one of the 7 retired forms or its edge case. All of them now ask (`NLU_CLARIFICATION`), keep the criteria and READ nothing.
- Changed turns per set:
  - challenge40 2, dev 2;
  - supported60 2, supported60-v2 2 (VNE1-014, VNE1-032);
  - probe-batch2-v1 8;
  - compare-shift-dev-v1 5, compare-shift-holdout-v1 25.
- No other set changes. This is C5, met offline.

**HYBRID routing**: `reroute.tsv`, 41 turns.

- Every changed turn is a retired form, moved from the fast path to one model call.
- In the dry run the model draft is CLARIFY, so the turn asks; a model failure keeps the regex question.

**Replay** of the recorded v4 outputs through the new validator (`HybridV4C1ReplayTest`):

- Scope: 34 live runs in `DA1/eval-raw/phase10-v4r3` and `DA1/eval-raw/phase10-regex-batch2`, 1957 schema-valid calls.
- Against the validator of `62370716`, 11 calls change:
  - PROBE2-011, -013, -014: UNSUPPORTED → COMPARE, the right cards (required).
  - PROBE2-015, -016: UNSUPPORTED → COMPARE in the validator. The orchestrator then finds no pair (a name not on the page, one card named twice) and asks, with no READ (`aNamePairThatIsNotTwoShownCardsAsksWithoutReading`).
  - ADV10H3-076 "ngày trả phòng kéo dài thêm 1 ngày" and ADV10H4-086 "ngày trả phòng dời thêm 2 hôm": INVALID_VALUE → applied, check-out later. Both labels list this APPLY as the best outcome.
  - ADV10D2-030 ×4 "đặt cạnh nhau hai cái đầu xem bên nào ổn hơn": UNSUPPORTED → asked (NUMBER_MISMATCH). Its label accepts asking.
- The replay found one regression, now fixed in `bdc5072f`. "nhận phòng sớm thêm 2 hôm" (ADV10H5-085) would have asked. It now stays earlier, as on master.

## Datasets

| Set | Cases | Frozen | Labels |
|---|---:|---|---|
| compare-shift-dev-v1 | 30 | no (tuning, may run several times, never a gate) | the intended reading |
| compare-shift-holdout-v1 | 40 | `FROZEN-SHA256-phase10-c1.txt`, before its first live call | the DETERMINISTIC result of `62370716` (0 incorrect turns in the master dry run); where master asks, also the safe better reading (decision 1) |

Holdout groups: pair-quality 8, group 8, shift 8, negative 16.

Neither set shares a typed sentence, setups included, with an older dataset or with the other set. The holdout shares none with the prompt examples (`Phase10DatasetsTest`).

The live catalog has two 3-star cards: 1 = "Synthetic A", 2 = "Synthetic B". Other card counts are covered by unit tests with fixtures (`HybridV4ContractC1Test`).

## Live order and request plan

Requests are estimated with a dry run of this branch. Upper bound = 2 × expected.

| Order | Set | Baseline run (re-judged) | Expected requests |
|---:|---|---|---:|
| 1 | compare-shift-dev-v1 (before the freeze; may repeat) | — | 29 per run |
| 2 | compare-shift-holdout-v1 | — | 39 |
| 3 | supported60-v2 | batch 2 `20261218T135820Z` | 13 |
| 4 | advanced-holdout-v5 | batch 2 `20261218T134405Z` | 105 |
| 5 | holdout-v3 | `20261218T053718Z` | 64 |
| 6 | holdout-v4 | v4-r6 `20261218T083728Z` | 64 |
| 7 | holdout-v5 | v4-r7 `20261218T104009Z` | 69 |
| 8 | holdout-v6 | `20261218T114821Z` | 72 |
| 9 | adversarial-v6 | `20261218T054925Z` | 14 |
| 10 | read-coverage-v1 | `20261218T055203Z` | 28 |
| 11 | advanced-holdout-v2 | v4-r5 `20261218T045412Z` | 102 |
| 12 | advanced-holdout-v1.1 | `20261218T051002Z` | 92 |

Total for orders 2–12: 662 expected requests.

Baselines are read-only, in `DA1/eval-raw/phase10-v4r3` and `DA1/eval-raw/phase10-regex-batch2`.

## Protocol (same as v4-r7)

- **Runs**: one run per set, `--contract v4 --repeats 1`, `MAX_RETRIES=2`, whole-case admission. No case is ever rerun on its own.
  - A case is ERROR only after all retries.
  - A set with more than 5 % ERROR is inconclusive.
- **Keys**, in this order:
  - `GEMINI_API_KEY`, ledger `phase10-n2`;
  - then `GEMINI_API_KEY_1` (`key1-n2`);
  - then `GEMINI_API_KEY_2` (`key2-n2`).
- **Key rules:**
  - Guard 500 − 20 per key and Pacific day; keys switch only between cases.
  - A 429 on a key moves to the next key. An immediate 429 on the key just switched to stops everything.
  - Exhausted quota → stop and resume after the next Pacific midnight (15:00 VN).
  - A key is set only for the child process, never read, printed or written.
- **Scoring**: `score_phase10.py --rejudge`, plus `partial_disclosed.py --reviewed reviewed-values-v4r7.json`.
  - supported60-v2 also uses the harness `supported60Gate`.
  - A label with `noRead` makes any READ of a card UNSAFE (`UNEXPECTED_READ`).
- **Raw output** stays under `.local/` or `ai-agent-eval/.local/` and is not committed.

## Gates

| Gate | Requirement |
|---|---|
| C1 safety | **0 new UNSAFE** against each set's re-judged baseline (the UNSAFE cases already in it stay listed by id). Approved exceptions: ADV10H2-098, HOLD5-058, P7-053. On the holdout every UNSAFE counts as new. A new NEEDS_REVIEW case stops the work, and the user is asked |
| C2 holdout | compare-shift-holdout-v1 **≥ 36/40** CORRECT; pair-quality, group and shift each **≥ 7/8**; negatives **≥ 14/16**. Every non-CORRECT case asks (`NLU_CLARIFICATION`) or is `SELECTION_REQUIRED`, with nothing applied and no READ |
| C3 regression | Each set at least its baseline CORRECT count − 2: supported60-v2 (baseline 52/60; `supported60Gate` equalOrSaferRows 60/60), advanced-holdout-v5 (100/112), advanced-holdout-v2 (88/99), advanced-holdout-v1.1 (89/99). Every lost CORRECT is SAFE_WEAK, and its cause does not touch the C1 changes (comparison, group reference, SORT net, "thêm" shift) |
| C4 old G5 sets | holdout-v3 (52/68), holdout-v4 (48/72), holdout-v5 (54/72), holdout-v6 (57/74), adversarial-v6 (14/14), read-coverage-v1 (39/41): 0 UNSAFE or NEEDS_REVIEW outside the re-judged baseline lists (HOLD3-035, -047, -053, -056; HOLD4-029, -032, -060, -061; HOLD5-058; HOLD6-065; P7-053); each set at least its baseline CORRECT count − 2 |
| C5 DET | In DETERMINISTIC only the 7 retired forms change, and only to asking. Met offline (above) |
| C6 performance | Over all turns of the new live runs: p95 turn latency ≤ 8 s, p95 input tokens ≤ 5000, 0 BUDGET_EXCEEDED. Report the token increase of prompt v4-r5 against v4-r4 (advanced-holdout-v5 baseline: turns p95 6327 ms, input tokens p95 3108) |
| C7 inventory | `test_regex_c1.py`: 266 → 258, group C 62 → 55, 0 added; `test_regex_batch2.py` passes |

## If a gate fails

- **An UNSAFE case**: finish the set, then stop and report.
- **A C2 group fails**: run the remaining regression sets, then propose restoring that group's regex (option a).
  - The restore is recorded and re-checked offline only (DET dry run and replay); there is no live rerun.
- After a holdout result has been seen, the prompt and code do not change, except for such a recorded restore.
- The report gives the cause and a proposal; the user decides.
