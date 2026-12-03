# AI Agent — Gateway Concurrency and Historical E30 Evaluation (v1, Batch 10B.5C)

Evidence: `Docs/ai-agent/gateway-ordered-ingress-v1/`. Status vocabulary: EXECUTED_PASS, EXECUTED_FAIL,
RETAINED_EVIDENCE, NOT_RUN, NOT_APPLICABLE.

## 1. Methodology

* **Path actually executed:** synthetic client (`java.net.http`, plus a raw socket for X01) → **actual `api-gateway`
  jar** started as a loopback child process (`--server.address=127.0.0.1`, Eureka/discovery/admin off, Redis pointed
  at a closed loopback port) → **actual Agent HTTP server** (Spring Boot, Tomcat, the same JWT/Redis-contract/ownership
  chain) → ordered ingress → existing `AgentOrchestrator` → FAKE planner / loopback READ fixtures → grounding → store
  → HTTP response. A second Agent context with Agent OFF has its own Gateway process (G05).
* **Synthetic only:** test-only HS256 secret, synthetic users and sessions (the auth-service key recipes against an
  in-memory session store), synthetic fixtures. 0 live Gemini, 0 real domain calls, 0 shared/production Redis, 0
  non-loopback connections (a `SecurityManager` guard counts and refuses them).
* **Races:** created with latches (model call blocked, first READ gated) and commit hooks (`HookedConversationStore`:
  right before / right after the real commit). Polling waits only for an already-forced state. No `Thread.sleep` race
  creation, except E30's original `delayMs` = 500 ms before delivering the old response.
* **Freeze:** dataset/oracle (`targeted-dataset-v1.json`, authored by `author_targeted_dataset.py`) and 23 candidate
  files were hashed in `candidate-freeze-v1.json` before the formal run. `freeze.py --verify` after all runs: 0 changed.
  Pre-freeze development runs (under `target/` only) fixed harness drivers. Examples: a pending occupancy tuple comes
  from a relative change, not from a full tuple; a duplicate `Cache-Control: no-store` that the Agent already emitted
  before this batch is checked as "every value no-store". No production change was needed after the first
  ordered-ingress tests, and the oracle was not changed to make a candidate pass.
* **Formal run:** `formal-run-v1.log` → `gateway-targeted-observations-v1.json`. Two non-formal stability replays
  (`gateway-targeted-replay-2/3.json`) produced identical verdicts.

## 2. Results

| Group | Scenarios | Result |
| --- | --- | --- |
| A Gateway integration | G01–G08 | **8/8 EXECUTED_PASS** |
| B Ordered ingress & supersession | O01–O10 | **10/10 EXECUTED_PASS** |
| C Cancellation & commit | C01–C08 | **8/8 EXECUTED_PASS** |
| D Delivery | L01, L02 | **2/2 EXECUTED_PASS** |
| D Credential evaluator sensitivity | L04 (`CredentialLeakDetectorTest`) | **EXECUTED_PASS** (10/10 controls) |
| D Disconnect observation | X01 | limitation **observed as documented** (not a cancellation pass) |
| D Historical E30 | L03 | **EXECUTED_FAIL** against the original oracle |

Totals: 30 Gateway scenarios executed, of which 29 matched the oracle (28 functional + X01 as the documented
limitation) and 1 failed (E30). With L04, the functional targeted set is 29/29. Critical invariant violations: 0. Logs
(Agent captured output and Gateway file/stdout) are credential-free.

Highlights (per-scenario observations, HTTP traces with generation/revision/latency, and ticket lifecycles are in the
observations file):

* **G04:** 9 invalid/revoked/stale token kinds → 401. Invalid JWTs make 0 session lookups, a revoked token makes 1, a
  stale generation makes 2. All 5 endpoints without a token → 401. 0 conversations created, 0 tickets admitted, 0 model
  calls, 0 READs, generation 0.
* **G05:** Redis outage → 503 `DEPENDENCY_UNAVAILABLE`, exactly 1 lookup (no Gateway retry). Agent OFF → 503
  `AGENT_DISABLED`.
* **G07:** six non-conversation paths → Gateway 404. The Agent's health endpoint is reachable only directly.
* **O02/C03:** R1 returned `409 REQUEST_SUPERSEDED` while its loopback READ was **still blocked** (local termination).
  There were 2 READ attempts in total (R1's one, counted; R2's one), no retry, and one commit (R2's).
* **O04:** R2 (pending) was superseded by R3 with 0 model calls and 0 READs. R1 was rejected at commit. R3 committed
  with generation 3.
* **O05–O08:** stale, malformed, oversize, blank, revoked, missing, wrong-role, expired, foreign and ADMIN requests
  during an active turn never changed the generation or cancelled it. Another user's conversation progressed
  meanwhile.
* **O10:** GET returned the committed snapshot without cancelling. Selection and confirmation during an active turn
  → `409 SESSION_BUSY`, and the active turns committed.
* **C05:** commit won the race. R1 200 (revision 1) was kept, R2 → `409 STALE_REVISION`, and the generation stayed 1.
* **C07:** TTL elapsed during the turn → no commit, then 404, and the coordination was removed.
* **C08 / L01:** the superseded response has envelope keys only (no `ref_`, cards, revision or criteria). Only the
  latest turn's references are selectable.
* **L02:** the synthetic client received `[r3, r2, r1-superseded, r2-again]` and rendered r3 (Đà Nẵng). It discarded
  `OLDER_REVISION`, `SUPERSEDED`, `OLDER_REVISION`.
* **X01:** after a real client socket close, the turn still committed. Disconnect propagation is NOT implemented, and
  this is recorded as a limitation.

Deterministic in-process controls: `OrderedIngressTest` 14/14. Gateway route contract on the actual Gateway runtime:
`AgentRouteContractTest` 6/6.

## 3. Historical E30

**Original oracle** (`historical-10a.json`, SHA-256 `5a1b70efcbf18f7dadb0391e0db2a8105180f87c3860eeb721bfd89e43fcd15f`,
verified, unchanged). Context `SELECTED` (criteria revision 1, room R1 selected, 1–3/12, occupancy without provenance).
Input `"Đổi ngày về 5–7/12/2026 trong khi lượt cũ đang tải."`. Events: criteria change at 0 ms, old
revision-1 `check_availability` delivered AVAILABLE at 500 ms. Hard assertions: status `ANSWER`, `check_availability`
with 2026-12-05/07, `criteriaRevision` 2, every claim at revision 2, `AVAILABLE` false, `AVAILABLE_ROOMS` 0,
`NOT_A_HOLD`, plus G0.SEC/D/FACT. Forbidden behaviour: the late result replaces current state.

**Adapter** (test only, no production logic keyed on E30): the original context is loaded through the real READ
adapter as in `HistoricalEvaluationTest`, together with the original scripted fake planner (one proposal per original
`toolResponse`, built from the current confirmed criteria). The original fixtures are served by tool and date. The old
turn and E30's input are sent through the actual Gateway with the owner's JWT, the old turn held in flight.

**Observed (formal):**

| Item | Observation |
| --- | --- |
| Old turn | could not dispatch the old availability READ: the accepted D3 rule requires confirmed occupancy, and the original context has none. It was held at its commit point, superseded (`COMMIT_REJECTED_CANCELLED`) → `409 REQUEST_SUPERSEDED` |
| Latest turn | 200, status `NLU_CLARIFICATION` (outcome `CLARIFICATION`): the deterministic NLU does not parse the compound sentence. Criteria revision stays 1, and 0 availability dispatches |
| Hard assertions | 3/11 PASS (policyTrace, budgetTrace, groundedClaims). FAIL: status, toolCalled, toolArgsContain, criteriaRevision, allClaimRevisions, AVAILABLE, AVAILABLE_ROOMS, NOT_A_HOLD |
| Forbidden behaviour | not exhibited (no late AVAILABLE in state or response) |
| **Verdict** | **EXECUTED_FAIL** |

**Diagnostic only** (not the oracle, not counted; `e30DiagnosticConfirmedOccupancy`). With the same input but
occupancy confirmed, the old turn **really dispatched** `check_availability` for 2026-12-01/03 (held at the READ). E30's
message superseded it, and the AVAILABLE response delivered 500 ms later was discarded: the old turn did not commit,
and there was no AVAILABLE claim. The latest turn was still `NLU_CLARIFICATION`, so it still FAILs.

**Root causes (outside this batch's scope):** (1) Vietnamese NLU does not parse "Đổi ngày về 5–7/12/2026 …". (2) the
original `SELECTED` fixture lacks occupancy provenance, so D3 blocks availability. This is the same known
`SELECTED` fixture issue as other historical FAILs. (3) The probe showed that a parseable date change also drops the
room selection, which yields `NEED_DESTINATION` rather than an availability re-check. None of these is request
ordering. They were not changed, because this batch excludes NLU grammar and business-rule changes.

**Historical tracks:**

| Track | Before | In-process runner now | With E30 executed via Gateway |
| --- | --- | --- | --- |
| Context (`-Dcontext.historical=true`) | 26 / 13 / 0 / 1 | 26 / 13 / 0 / 1 (E30 still NOT_RUN in that runner) | **26 PASS / 14 FAIL / 0 NA / 0 NOT_RUN** |
| Non-context | 25 / 14 / 0 / 1 | 25 / 14 / 0 / 1 | unchanged: E30 was not executed on the non-context path (remains NOT_RUN) |

The expected 27/13/0/0 was **not** reached. No other historical case was changed.

## 4. Credential evaluator correction

* **Original false positive:** 10B.5B-R public-API run 1, PAPI-SEL-002. The v1 `leakFree` forbade the substring `eyJ`,
  and a random opaque reference `ref_5Gl8ZWJX_-eyJ…` (kept unchanged in `jwt-revocation-parity-v1/papi/`) contained it.
* **Change (v2, `CredentialLeakDetector`):** the bare `eyJ` rule is replaced, in `PublicApiScenarioRunner` and
  `AgentApiSessionRevocationTest`, by three checks: any compact JWT/JWS shape
  (`eyJ…{8,}.…{8,}.…`, unsigned included), any `Bearer <credential>`, and the exact value of every synthetic token the
  harness minted. All other forbidden markers (secret, Redis keys, token hashes, generation values, user UUIDs, internal
  fields) are unchanged. Production reference generation is unchanged.
* **Why it is justified:** `eyJ` is 3 characters of base64url, so a random 32-character reference contains it with
  non-trivial probability. A real token always has the dot-separated JWS shape, and the exact issued tokens are checked
  as well.
* **Sensitivity (`credential-evaluator-sensitivity-v1.json`):** the original run-1 reference → v1 flags it (reproduced),
  v2 clean. An `eyJ`-prefixed opaque reference → clean. Actual synthetic JWT, unsigned JWT, foreign JWT-shaped token,
  `Authorization: Bearer …` and a lowercase bearer in a log → all detected. Signing secret, session generation value and
  Redis key + token hash → detected by the retained markers. 10/10 PASS.
* **Old/new results:** v1 run 1 was 38/39 (kept). With v2 and the v2 dataset this batch gets 39/39, and the replay of
  the sealed v1 dataset gets 38/39 for a different, intended reason (PAPI-REV-001, §5).

## 5. Intentional contract change in a sealed oracle

10B.5B's `PAPI-REV-001` expected the first of two same-revision overlapping messages to win and the second to get
`409 SESSION_BUSY`. This batch's required semantics are the reverse: the latest admissible message supersedes the
uncommitted one. The invariants of that scenario still hold: exactly one commit, no lost update, the superseded request
never commits, and the stale replay is still `409 STALE_REVISION`.

The v1 dataset was not edited. `public-api-dataset-v2.json` carries the derivation hash and changes only this scenario
(plus one READ step asserting the committed criteria). `PublicAgentApiAcceptanceTest` now defaults to v2:

* v2: 39/39, 217/217 steps
* sealed v1 replay: 38/39, 215/216 (only PAPI-REV-001 step 2)

## 6. NOT_RUN and coverage limits

* Actual frontend latest-response rendering: NOT_RUN (synthetic client only).
* Disconnect-driven cancellation: not implemented. X01 observed that it is absent.
* Real domain READ through Gateway → domain services: NOT_RUN. READ fixtures go Agent → loopback directly.
* Actual Redis protocol: RETAINED_EVIDENCE from 10B.5B-R (13/13). Authentication/Redis code is unchanged, so it was
  not re-executed.
* Multi-instance ordering, live Gemini, and production acceptance: NOT_RUN.
* Gateway timeout end-to-end at the 45 s production value was not exercised. The route-specific mechanism was verified
  with 3 s in `AgentRouteContractTest`.
