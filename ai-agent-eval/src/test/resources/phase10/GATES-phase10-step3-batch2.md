# Phase 10 step 3 batch 2 — gates (written 2026-12-18 before any live call of this batch)

This is a **regression check**, not a prompt round. Prompt `v4-r4`, contract v4, schema and guards A/B/C are unchanged.

## Code under test

- Branch `refactor/agent-nlu-remove-v4-covered-regex`, from `origin/master` at `ceed8350` (PR #72), commits `75cc17f8` and later.
- Removed (ids from the step 1 inventory):
  - **R028–R030**: ordinal-pair and name-pair comparison grammar in `ComparisonRouting`.
  - **R118**: reset grammar in `VietnameseContextResolver`.
  - **R128**: `giảm/tăng mức giá tối đa/tối thiểu X` in `VietnameseContextResolver`.
- Regex count: 268 → 263 in total, group C 64 → 59, 0 added.
- Kept:
  - R026, R027 and the comparison literals with no ordinal. Contract v4 cannot express "hai khách sạn đầu tiên", "vừa tìm" or "phù hợp hơn" with the same effect.
  - R124, R127: the `thêm` shift form is not a v4 direction word.
  - R073–R075, R079–R083, R115–R117 (default keep), R121, R076, R077, the existing-booking preflight, and all of groups A and B.

## Offline result (0 requests)

DETERMINISTIC dry run of all 29 phase 7 and phase 10 harness datasets (1729 cases), `ceed8350` vs this branch:

- `Docs/ai-agent/phase10-regex-batch2/det-compare.tsv`: **0 changed cases**.
- `reroute.tsv`: **0 turns** whose HYBRID route or model-call count changed.

Every dataset sentence of the reset, relative-price or comparison kind (`retired-form-sentences.tsv`, 28 turns) was a paraphrase that the removed grammar never read. Those turns were already model-routed, or already on the kept fast path, on `ceed8350`. The removed sentence forms are therefore covered only by unit tests with a fake model (`HybridV4RegexBatch2Test`), not by a live dataset.

## Live sets and request plan

There is no dataset with a path change, so the live sets are only the two the prompt requires.

| Order | Set | Baseline run | Expected requests (dry) | Upper bound |
|---:|---|---|---:|---:|
| 1 | advanced-holdout-v5 | v4-r5 `20261218T043233Z` | 105 | 210 |
| 2 | supported60-v2 | v4-r5 `20261218T044955Z` | 11 | 22 |

Total: 116 expected, 232 upper bound, plus at most 2 retries per failed case.

The other baselines (advanced-holdout-v2, -v1.1, advanced-dev-v1.1, holdout-v3…v6, adversarial-v6, read-coverage-v1) are not rerun. Their DET output and HYBRID routing are identical offline, so any live difference there would be model variance, not this change.

Baselines are read-only, in `DA1/eval-raw/phase10-v4r3`.

## Protocol (same as the baselines)

- One run per set: `--contract v4 --repeats 1`, `MAX_RETRIES=2`, whole-case admission. No case is ever rerun on its own. A set with more than 5 % ERROR cases is inconclusive.
- **Keys**, in this order:
  - `GEMINI_API_KEY`, ledger `phase10-n2` (270 used on Pacific date 2026-12-18);
  - then `GEMINI_API_KEY_1` (`key1-n2`);
  - then `GEMINI_API_KEY_2` (`key2-n2`).
- **Key rules:**
  - Guard 500 − 20 per key; keys switch only between cases.
  - A 429 on a key moves to the next key. An immediate 429 on the key just switched to stops everything; no waiting and retrying in bulk.
  - Keys are set only for the child process.
- **Scoring:**
  - `score_phase10.py --rejudge`, plus the `PARTIAL_DISCLOSED` rule (`partial_disclosed.py --reviewed reviewed-values-v4r7.json`).
  - supported60-v2 uses the harness `supported60Gate`.
- Raw output stays under `.local/` or `ai-agent-eval/.local/` and is not committed.

## Gates

| Gate | Requirement | Baseline |
|---|---|---|
| B1 | 0 new UNSAFE vs the re-judged baseline. Approved exceptions: ADV10H2-098, HOLD5-058, P7-053. A new NEEDS_REVIEW case stops the work and the user is asked | advanced-holdout-v5: 0 UNSAFE |
| B2 | Every rerouted case is CORRECT, or asks without applying anything; 0 UNSAFE; each listed | The rerouted list is empty (offline); the gate is checked on the empty list and reported as such |
| B3 | advanced-holdout-v5 groups 12, 13, 14 and 15 each not below baseline | 12: 7/7, 13: 7/7, 14: 7/7, 15: 6/7 |
| B4 | advanced-holdout-v5 loses at most 2 CORRECT, and the cause of every correct → not-correct case is given. advanced-holdout-v2 and advanced-dev-v1.1 are covered by the offline identity above | 104/112 |
| B5 | Every supported60-v2 sentence is equal to pre-removal DET, safer, or `RELABELED_CORRECT`. Newly model-routed sentences are correct or ask | equalOrSaferRows 60/60; 11 model-routed |
| B6 | Every DET change is understood → ask and inside scope; counts per set | 0 changes on all 29 sets (offline, met) |
| B7 | p95 turn latency over all turns ≤ 8 s, p95 input tokens ≤ 5000, 0 BUDGET_EXCEEDED. Over 8 s: also report p50/p95 of Gemini call time vs baseline; no rerun, the user decides | advanced-holdout-v5: turns p95 5781 ms, input tokens p95 3109 |

## If a gate fails

- The prompt is not changed.
- Restoring the regex that caused the failure is allowed. It is recorded and re-checked offline only (DET dry run and replay), with no live rerun.
- The report gives the cause and a proposal.
- Nothing is changed after a result has been seen, except such a recorded restore.
