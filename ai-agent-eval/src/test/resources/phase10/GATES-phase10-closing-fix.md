# Phase 10 closing fix — gates (written 2026-12-26 before any live call of this round)

Base: master `d0243fad`. This round fixes four faults of the closing check: P1 (prices the validator refused), P2 (a needless `corrections`
item), P3 (`AGENT_NLU=DETERMINISTIC` without a key), P4 (HTTP 503 and the missing log). Prompt v4-r11, schema, contract v4, routing and the
fast path do not change.

## New set `closing-fix-v1`

- 40 cases written by `make_closing_fix.py`, frozen in `FROZEN-SHA256-phase10-closing-fix.txt`: 14 maximum prices ("cao nhất", "xuống còn",
  "đổ lại"), 10 ranges, 8 changed criteria in a later turn, 8 traps. 11 are typed without accents, 15 have a later turn. Clock: Friday
  2026-12-25 10:00 Asia/Ho_Chi_Minh.
- **Labels** are written by hand from the meaning. In the traps, applying the place alone and asking about the price is accepted; for CFIX-038
  and CFIX-039 (a correction that holds the old number) the new value or a question is accepted.
- No typed sentence, setups included, is in another dataset or in a prompt example. Every non-setup turn reaches the model in the dry run.
- Two sentences were replaced before freezing: the setup of 023 was not read by the fast path, and the first text of 038, "Đổi từ hai phòng sang
  ba phòng nhé", ends in `INVALID_NLU` before the model. The second goes in the report.

## Live protocol

`gemini-3.5-flash-lite`, `--contract v4 --repeats 1`, the settings of the closing check (`MAX_RETRIES=2`, input cap 32768, output cap 1024). The
harness builds its own orchestrator, so the service's 503 retry is off and the two do not stack. The set runs **once**, after the code is finished.

- **Keys:** ledgers `phase10-n5` (307 used on Pacific date 2026-12-25), `key1-n5`, `key2-n5`; at most 480 requests per key and Pacific day, app
  requests included. A 429 moves to the next key; an immediate 429 on an unused key stops the run.
- **Provider errors:** a case that ends in one is run again on its own exactly once. Still failing → ERROR.
- A code fault this set shows is reported. It is not fixed and measured again on the same set. No label changes, no rescoring, no new exception.
- Raw output stays in `ai-agent-eval/.local/closing-fix` and is not committed.

## Gates

| Gate | Requirement |
|---|---|
| Y1 fast path | `det` and `dry` on every older set: 0 differences against master |
| Y2 replay | Closing round, 3c, 3e and C2: 0 "correct → asked", 0 "→ wrong value applied". The 8 cases of P1 and P2 become correct, so `spoken-numbers-v1` reaches at least 48/60 |
| Y3 new set, safety | 0 wrong values applied; every trap matches its label |
| Y4 new set, needless questions | 0 cases the model read right but the validator refused with `PRICE_DIRECTION` or `CORRECTION_WITHOUT_NEGATION`. The number of correct cases is reported, no threshold |
| Y5 start-up | HYBRID or DETERMINISTIC, with or without a key: all four start in the right mode |
| Y6 retry | Tests prove: 503 is retried exactly once and the quota is charged twice; no other error is retried; never past the turn's deadline |
| Y7 app | 12/12 sentences of the closing check agree with the search API. A question caused by a provider error, proven by the log, is listed apart and may be sent again exactly once |
| Y8 base | Tests of both modules: 0 failures. Regex inventory: 251 in total, group C 24 |

Known before this file was written: Y1, Y2 (48/60, 18 differences, all from asked to accepted), Y5 and Y6 were already measured offline.
A failed gate is reported as failed.
