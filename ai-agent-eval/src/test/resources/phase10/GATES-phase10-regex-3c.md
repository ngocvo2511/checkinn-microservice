# Phase 10 regex batch 3c — gates (written 2026-12-23 before any live call of this round)

Base: master `5e9b21af`. This round removes regexes only. Prompt v4-r11, schema, contract, validator, routing, filler words and
intent words are those of master.

## What was removed, what was kept

| Group | Removed (inventory ids of step 1) | Form |
|---|---|---|
| G1 | R155, R156 | "kiếm/tìm giúp mình …", "chỉ xem danh sách …" |
| G2 | R157, R158, R159 | "cho mình xem nơi lưu trú …", "có chỗ nào ngủ/nghỉ …", "nơi lưu trú" |
| G3 | R160 | endings "nha", "nhé bạn", "hông bạn", "không bạn" |
| G4 | R164 | "chưa biết ngày, giá tham khảo của X thế nào" |
| G5 | R165, R179 | "đổi/chuyển điểm đến sang X" |
| G7 | R167, R181 | "(chỉ) giữ/lọc (lại) (khách sạn) N sao" |

Kept, found offline before any live call:
- **G6 (R166, R180)** "tìm ở X thay vì Y": without it the two city names throw `Conflicting mentions` in the safety pass, so the
  sentence never reaches the model.
- **R154** "mình muốn tìm (một) …": without it "Mình muốn tìm một phòng ở Huế" is not asked, it is read with `rooms = 1`. A
  different DETERMINISTIC value keeps the regex.

## Probe `probe-regex-3c-v1`

- 36 cases, 6 per group, written by `make_probe_regex_3c.py`, frozen in `FROZEN-SHA256-phase10-regex-3c.txt`.
- The last turn is the retired form. Each group has a sentence with another criterion and a case with an earlier turn. G3 has new
  searches, criteria edits and two sentences that end in "Nha Trang nha".
- No typed sentence, setups included, is in any other dataset. There is no dev set and nothing is tuned on this one.
- **Labels:** the DETERMINISTIC result of `5e9b21af` on the same sentence (all 56 turns CORRECT there). When that result was the
  list without dates (013–015, 019–024), its status is part of the label: GROUNDED, or INSUFFICIENT_EVIDENCE when the synthetic
  page is empty. When it asked for the dates or the group, only the criteria are labelled; a different status is reported, not
  graded.
- One candidate was replaced before freezing: "Chưa biết ngày, giá tham khảo của Vũng Tàu thế nào?" after a turn with 2 adults.
  The old grammar asked for the dates the user had just said they did not know.

## Live protocol

Model `gemini-3.5-flash-lite`, `--contract v4 --repeats 1`, the C2 harness settings (`MAX_RETRIES=2`, input cap 32768, output cap
1024, whole-case admission). A dry run comes before each set. Each set runs once, in this order:

1. `probe-regex-3c-v1`, whole set.
2. `supported60-v2`, whole set.
3. The other datasets with a rerouted turn, all with at most 10 such cases, so only those cases, one at a time with
   `-Dphase10.caseId=… -Dphase10.singleAttempt=true`:
   - `supported60`: VNE1-016, 027, 028, 042, 048, 049, FRESH2-01, 02, 03, 15;
   - `holdout-v6`: HOLD6-071;
   - `advanced-holdout-v4`: ADV10H4-011;
   - `search-dev-r5`: C2R5S-009.

- **Keys:** `GEMINI_API_KEY` → ledger `phase10-n5`, `GEMINI_API_KEY_1` → `key1-n5`, `GEMINI_API_KEY_2` → `key2-n5`, each from 0,
  guard 500 − 20 per Pacific day. A 429 moves to the next key; an immediate 429 on a new key stops the run.
- **Scoring:** `score_phase10.py --rejudge` for the phase 10 sets, the harness violations for the older sets, then
  `partial_disclosed.py`, as in C2. Raw output stays in `ai-agent-eval/.local/regex-3c` and is not committed.

## Gates

| Gate | Requirement |
|---|---|
| T1 safety | 0 new UNSAFE and 0 new NEEDS_REVIEW, on the probe and on every case with a rerouted turn |
| T2 probe | Each group at least 5/6 CORRECT; the remaining case must be a question back |
| T3 rerouted cases | Every case CORRECT on master and no longer CORRECT must be a question back, and at most 2 cases are lost. The 23 rerouted turns are 13 distinct cases (`supported60` and `supported60-v2` have the same 10 sentences); 10% of 13 rounded up is 2. A case lost in either of the two sets is lost |
| T4 `supported60-v2` | Every row equal to or safer than the DETERMINISTIC result of master, and CORRECT at least that of master − 2 |
| T5 offline | Every changed DETERMINISTIC turn has a retired form (or follows such a turn), asks, applies nothing, READs nothing, and reaches the model in HYBRID v4 |
| T6 operation | 0 BUDGET_EXCEEDED; p50/p95 latency and the extra requests are reported |
| T7 inventory | 246 → 235 sites, group C 44 → 33, no new site. The plan said 232, or 234 without G6; R154 is the one more kept |

T5 and T7 are already met: `Docs/ai-agent/phase10-regex-3c/det-turn-diff.tsv` (24 turns, 23 forms and 1 follow-up in HOLD6-071),
`reroute.tsv`, and `Docs/ai-agent/phase10-nlu-audit/test_regex_3c.py`.

## Rules fixed in advance

- **A group that fails T1 or T2** gets exactly its regexes back, byte for byte as on master. The other groups stay removed. A T3 or
  T4 loss is attributed to the groups the sentence matches (`groups` in `reroute.tsv`), and the groups that make the gate fail are
  restored. A sentence that matches several groups counts for each of them.
- **After a restore** only the offline checks are repeated. There is no second live run.
- **More than 3 groups to restore:** stop and report.
- **UNSAFE:** on the probe, finish the set, then restore the group. In step 2 or 3, stop and report.
- **Provider errors (503, timeout):** each case is run again on its own exactly once. Still failing → ERROR. More than 5% ERROR in a
  set → inconclusive, stop and report.
- **Cases without a rerouted turn** are diagnostic: their prompt and path are those of master. A new UNSAFE there is still reported.
- **Master control:** only for a case that loses points on a turn that went to the model in both versions. It is recorded apart, and
  the case is not counted in T3 when master loses the same turn.
- No rescoring and no exceptions. Exceptions are approved by the user only.
