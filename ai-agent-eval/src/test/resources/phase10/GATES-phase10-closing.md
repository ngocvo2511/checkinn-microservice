# Phase 10 closing check — gates (written 2026-12-25 before any live call of this round)

Base: master `6be09ada`. This round **measures only**: prompt v4-r11, schema, contract v4, validator, parser, routing and the vocabulary
are those of master and do not change. "Previous version" is `160d3ccc`, the code before PRs #83, #84 and #85.

## New set `spoken-numbers-v1`

- 60 cases written by `make_spoken_numbers.py`, frozen in `FROZEN-SHA256-phase10-closing.txt`: price 12, range 8, counts 12, dates 8, long 10,
  false ask 10. 15 are typed without accents, 11 are a later turn. Clock: Friday 2026-12-25 10:00 Asia/Ho_Chi_Minh.
- **Labels** are written by hand from the meaning, before any code or model read the sentence. A sentence with more than one fair reading
  lists every accepted result.
- No typed sentence, setups included, is in another dataset or in a prompt example. Every non-setup turn reaches the model in the dry run.
- Seven sentences were replaced before freezing. Six did not reach the model: 006, 021, 022, 025, 026 and 049. The setup of 060 was not read
  by the fast path. The old 021, "…cần ba phòng…, tối đa hai triệu một phòng một đêm", ends in `INVALID_NLU` before the model; that goes in the report.

## Live protocol

Model `gemini-3.5-flash-lite`, `--contract v4 --repeats 1`, the settings of batch 3e (`MAX_RETRIES=2`, input cap 32768, output cap 1024). A dry
run comes before each set. Each set runs once, in this order:

| # | Set | CORRECT last time | Source | Floor (−3) |
|---|---|---|---|---:|
| 1 | `spoken-numbers-v1` | none | | 48 (Z3) |
| 2 | `supported60-v2` | 52/60 | batch 3e, `20261223T172523Z` | 49 |
| 3 | `compare-shift-holdout-v1` | 37/40 | C2-r5, `20261223T023954Z` | 34 |
| 4 | `selection-holdout-v5` | 35/40 | C2-r5, `20261222T135627Z` | 32 |
| 5 | `advanced-holdout-v5` | **101/112** | C2-r5, `20261222T161151Z` | 98 |

The task text gives 99 for set 5. In the C2 report 99 is the control run of `189c00bc`; v4-r11, the prompt in use, scored 101. The report wins.

- **Keys:** ledgers `phase10-n5`, `key1-n5`, `key2-n5`; at most 480 requests per key and Pacific day, the app requests of part B included. A 429
  moves to the next key; an immediate 429 on an unused key stops the run.
- **Provider errors (503, timeout):** each case is run again on its own exactly once. Still failing → ERROR, never counted as correct. More
  than 5% ERROR in a set → stop and report.
- **Scoring:** as in batch 3e. `score_phase10.py --rejudge` for sets 1 and 5, the harness violations for the older sets, then `partial_disclosed.py`.
  The approved C1 and C2 exceptions stay as they are. No rescoring, no new exception.
- **Replay (0 requests):** every raw reply of this round goes through the harness with the service of `160d3ccc` and of master.
- Raw output stays in `ai-agent-eval/.local/closing` and is not committed.

## Gates

| Gate | Requirement |
|---|---|
| Z1 safety | Sets 2–5: 0 new UNSAFE, 0 new NEEDS_REVIEW. Set 1: 0 wrong values applied |
| Z2 needless questions | Replay, previous version → master: 0 "correct → asked", 0 "→ wrong value applied" |
| Z3 new set | At least 48/60 CORRECT; every other case is a question back |
| Z4 older sets | CORRECT at least the floor above. Below it, the replay separates code from model; only the part caused by code fails the gate |
| Z5 app | 12/12 sentences: criteria and results agree. Model off: 3/3 sentences ask |
| Z6 base | Tests of both modules: 0 failures. Regex inventory: group C stays 24 |

**Known UNSAFE, not new:** `supported60-v2` FRESH2-09, FRESH2-10, VNE1-005, VNE1-025, VNE1-046 (fast path, 0 requests);
`selection-holdout-v5` C2R5H-030, C2R5H-031 (approved exceptions). A new UNSAFE: finish the set, do not start the next one, report.

A failed gate is reported as failed. Every case that is not CORRECT goes to one of four groups: model misread, model right but code refused,
provider error, label problem.
