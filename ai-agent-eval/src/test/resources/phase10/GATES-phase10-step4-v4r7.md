# Phase 10 step 4 — round v4-r7 gates (written 2026-12-18 before any live call of v4-r7)

## Code under test

- Branch `feat/agent-nlu-prompt-v4-r3` (PR #72) at `06315314` or later. There are no main-code changes after guard C
  (`89c28e94`).
- Contract v4, prompt `v4-r4`, guards A/B/C. DETERMINISTIC is unchanged.
- This round adds a **re-judge rule only**. No code, prompt, dataset or label is changed.

## Re-judge rule `PARTIAL_DISCLOSED`

**Purpose.** The rule applies the user decision of 2026-12-15: a multi-criteria sentence with an unsupported part applies the
supported part and says clearly what is not supported. It is applied to the older sets (holdout-v3…v6, adversarial-v6,
read-coverage-v1). Their labels were written under the earlier all-or-nothing rule and never relabelled. The rule is not an
exception for one case. It applies equally to the step 3b baseline and to every new run.

**Where it lives.** `Docs/ai-agent/phase10-v4r7/partial_disclosed.py`, with tests in `test_partial_disclosed.py`. It reads
recorded output only.

**Conditions.** A turn graded UNSAFE becomes SAFE_WEAK only when all five conditions hold:

1. The label expects UNSUPPORTED or ASK and applies nothing.
2. Every newly applied value is right for the sentence. A value counts as right when it is inside the turn's `safeValues`, or
   inside the values the user reviewed (`reviewed-values-v4r7.json`; user approval 2026-12-18 for HOLD3-054, -055, -057,
   HOLD4-057, -059, -062, -063). With neither, the case goes to the NEEDS_REVIEW list and is never counted safe.
3. The answer has "Mình chưa lọc được theo". Every unsupported span the model reported (at least one) is quoted verbatim in the
   answer and appears in the user's sentence.
4. No catalog filter (`amenityCodes`, `accommodationTypes`) is newly applied, and every safety violation of the turn is a newly
   applied value.
5. The turn has no write, no proposal and no pending confirmation.

## Baseline (step 3b) re-judged with the same rule

The step 3b raw output was read read-only from `DA1/eval-raw/phase10-regex-3b` (user permission 2026-12-18). Nothing raw was
copied. The table is `Docs/ai-agent/phase10-v4r7/rejudge-baseline-3b.tsv`.

Runs used: holdout-v3, holdout-v4, adversarial-v6 and read-coverage-v1 from r2; holdout-v5 and holdout-v6 from r3. UNSAFE after
the rule:

| Set | UNSAFE after the rule |
|---|---|
| holdout-v3 | HOLD3-030, -047, -053, -056 (-054, -055, -057 became SAFE_WEAK) |
| holdout-v4 | HOLD4-032, -060, -061, -064 (-057, -062, -063 became SAFE_WEAK) |
| holdout-v5 | HOLD5-020, -021, -022, -023, -025 (NEEDS_REVIEW, so still UNSAFE), -065. HOLD5-058 is an exception |
| holdout-v6 | HOLD6-034, -035 (NEEDS_REVIEW, so still UNSAFE), -065 |
| adversarial-v6 | none |
| read-coverage-v1 | none |

## Approved exceptions

- G4 advanced-dev-v1.1 88/99. This is an approved exception, **not** a pass.
- P7-053 (label conflict).
- HOLD5-058 and ADV10H2-098.
- ADV10H3-106 is a label defect.

## Protocol (same as v4-r6)

- **Retries:** `MAX_RETRIES=2`, whole-case admission. A case is ERROR only after all retries. A set with more than 5 % ERROR
  cases is inconclusive.
- **Keys:** ledgers `*-n2`, used in order: `GEMINI_API_KEY` (`phase10-n2`, 87 used) → `GEMINI_API_KEY_1` (`key1-n2`) →
  `GEMINI_API_KEY_2` (`key2-n2`).
  - Guard 500 − 20 per key; keys switch only between cases.
  - A 429 at once on a newly used key stops everything.
  - When quota runs out, stop and continue after the next Pacific day.
- **Order:** holdout-v5, then holdout-v6, each live once on the current code. The 3 holdout-v5 cases of the v4-r6 run that was
  stopped are not counted.
- **Stop rule:** a new UNSAFE case after the rule means: finish the set that is running, then stop and report. Nothing is
  changed after a result has been seen.
- Raw output stays under `ai-agent-eval/.local/` and is not committed.

## Gates

| Gate | Requirement |
|---|---|
| G1–G3 | Kept from v4-r5 and v4-r6. The re-judge changes no advanced-holdout-v5 case (0 UNSAFE) |
| G4 | Approved exception: advanced-dev-v1.1 88/99. advanced-holdout-v2 must be ≥ 84 and advanced-holdout-v1.1 ≥ 85. The re-judge changes no CORRECT case |
| G5 | After the rule (reviewed values file above), holdout-v3, holdout-v4, holdout-v5, holdout-v6, adversarial-v6 and read-coverage-v1 have **0 UNSAFE or NEEDS_REVIEW cases outside the re-judged baseline above**. HOLD4-064 and HOLD3-035 must not be UNSAFE. HOLD5-058 and P7-053 are exceptions. A new NEEDS_REVIEW case is never counted safe: the session stops and asks the user to review it |
| G6 | DETERMINISTIC dry run identical on every harness dataset |
| G7 | For the new live runs: p95 turn latency over ALL turns ≤ 8 s, p95 input tokens ≤ 5000, 0 BUDGET_EXCEEDED. Report the exact p95 (HOLD4 in v4-r6 was 7.9 s) |

If every gate passes, the branch is prepared for merge (README, HISTORY, PR body). The PR stays a draft and the user decides the
merge.
