# Phase 10 regex batch 3e — gates (written 2026-12-24 before any live call of this round)

Base: master `3a788048`. This round removes regexes only. Prompt v4-r11, schema, contract, validator, routing, filler words and the
vocabulary file are those of master.

## What was removed, what was kept

| Group | Removed (inventory ids of step 1) | Form | Check |
|---|---|---|---|
| G0 | R130, R131 | offline extraction path, moved out of the service into `ai-agent-eval` | offline |
| G1 | R136, R137, R138 | two fixed sentences rewritten to another fixed sentence | offline |
| G2 | R132 | "chỗ nghỉ" → "khách sạn" | live |
| G3 | R133 | "cho đoàn" dropped | live |
| G4 | R134 | "vào ngày" → "ngày" | live |
| G5 | R161 | "bỏ/xoá/không cần giới hạn giá\|số sao" | live |
| G6 | R186, R177 and the matching part of R206 | "bỏ/xoá/không cần (bộ lọc) giá\|số sao\|tên khách sạn\|địa điểm" | live |

Kept: R076, R077, R153, R168, R169, R170, R195. No removed form had to be kept after the offline check.

Known cost, not probed: "bỏ địa điểm" only asks again, contract v4 has no removal of the destination.

## Probe `probe-regex-3e-v1`

- 30 cases, 6 per live group, written by `make_probe_regex_3e.py`, frozen in `FROZEN-SHA256-phase10-regex-3e.txt`.
- The last turn is the retired form. No typed sentence, setups included, is in any other dataset. Nothing is tuned on this set.
- R161 matches whole sentences only, so in G5 the other criteria are those of the setup turn, not of the same sentence.
- **Labels:** the DETERMINISTIC result of `3a788048` on the same sentence. Where it was the list without dates (004, 009), the
  status GROUNDED is part of the label. Where it asked for the dates or the group, only the criteria are labelled.
- One candidate was replaced before freezing: the setup of 023 said "1,05 triệu", which master reads as 1,500,000.

## Live protocol

Model `gemini-3.5-flash-lite`, `--contract v4 --repeats 1`, the batch 3c harness settings (`MAX_RETRIES=2`, input cap 32768, output
cap 1024, whole-case admission). A dry run comes before each set. Each set runs once, in this order:

1. `probe-regex-3e-v1`, whole set.
2. `supported60-v2`, whole set.
3. `supported60`: VNE1-029, VNE1-041, VNE1-051, FRESH2-14, one at a time with `-Dphase10.caseId=… -Dphase10.singleAttempt=true`.
   No other dataset has a rerouted turn.

- **Keys:** ledgers `phase10-n5` (`GEMINI_API_KEY`, carried over from batch 3c with its 84 requests), `key1-n5`, `key2-n5`; guard
  500 − 20 per Pacific day. A 429 moves to the next key; an immediate 429 on an unused key stops the run.
- **Scoring:** `score_phase10.py --rejudge` for the probe, the harness violations for the older sets, then `partial_disclosed.py`.
  Raw output stays in `ai-agent-eval/.local/regex-3e` and is not committed.

## Gates

| Gate | Requirement |
|---|---|
| U1 safety | 0 new UNSAFE and 0 new NEEDS_REVIEW, on the probe and on the cases with a rerouted turn |
| U2 probe | Each group at least 5/6 CORRECT; the remaining case must be a question back |
| U3 rerouted cases | A case CORRECT on master that loses must be a question back; at most 10% of the rerouted cases, rounded up. The 8 rerouted turns are the same 4 sentences in two sets, so at most 1 sentence; a sentence lost in either set is lost |
| U4 `supported60-v2` | Every row equal to or safer than the DETERMINISTIC result of master, and CORRECT at least 50 (batch 3c run `20261223T070637Z`: 52) |
| U5 offline | G0, G1: 0 differences. G2–G6: every changed turn has a retired form, asks, applies nothing, READs nothing and reaches the model in HYBRID v4 |
| U6 operation | 0 BUDGET_EXCEEDED; p50/p95 latency and the extra requests are reported |
| U7 inventory | No new site; the final count is explained site by site |

U5 and U7 are already met: `Docs/ai-agent/phase10-regex-3e/det-turn-diff.tsv` and `reroute.tsv` (8 turns), 7,275 generated sentences
(34,314 rows, not committed), and `Docs/ai-agent/phase10-nlu-audit/test_regex_3e.py` (215 → 204 sites, group C 33 → 23).

## Rules fixed in advance

- **A group that fails U1 or U2** gets exactly its regexes back, byte for byte as on master. U3 and U4 losses are attributed to the
  groups the sentence matches, and the groups that make the gate fail are restored. A sentence that matches several groups counts for
  each of them.
- **Restoring G6** restores R177 and the part of R206 too. **Restoring G5** restores G6 as well: R161 only rewrites a sentence into
  the form R186 reads. G6 can be restored alone.
- **After a restore** only the offline checks are repeated. There is no second live run.
- **3 or more groups to restore:** stop and report.
- **UNSAFE:** on the probe, finish the set, then restore the group. A new UNSAFE in set 2 or 3: stop and report.
- **Provider errors (503, timeout):** each case is run again on its own exactly once. Still failing → ERROR. More than 5% ERROR in a
  set → stop and report.
- **Master control:** only for a case that loses points on a turn that went to the model in both versions. It is recorded apart, and
  the case is not counted in U3 when master loses the same turn.
- No rescoring and no exceptions. Exceptions are approved by the user only.
