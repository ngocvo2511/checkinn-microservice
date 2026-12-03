# Batch 10B.5C — API Gateway Integration, Authenticated Ordered Ingress, Request Supersession and E30

## 1. Final status

**`GATEWAY_ORDERED_INGRESS_PARTIAL`**

What was delivered:

* The Gateway route works on the actual Gateway runtime.
* Authenticated ordered ingress, latest-message supersession, cooperative cancellation into in-flight READ, and the
  commit/supersession linearization are implemented.
* Every one of the 29 functional targeted scenarios passed through the actual Gateway, with 0 critical invariant
  violations and 0 credential leakage.
* Accepted regressions are unchanged except for one documented, intentional contract change (PAPI-REV-001).

Why the status is not TARGET_MET: **historical E30 was executed through the actual authenticated path and FAILS its
original oracle** (3/11 hard assertions). The causes are pre-existing NLU and fixture/D3 gaps, not request ordering.
The forbidden behaviour "late result replaces current state" was not exhibited. The oracle and NLU were left
unchanged as required, and the expected 27/13/0/0 was not reached.

Also not done in this batch: actual frontend latest-response rendering (NOT_RUN), and client-disconnect cancellation
(observed as not propagated).

| Distinct notion | Result |
| --- | --- |
| Backend state correctness (superseded turns never commit, commits never rolled back, one commit per overlap) | EXECUTED_PASS |
| Backend response semantics (`409 REQUEST_SUPERSEDED` content-free, `ingressGeneration`, `revision`) | EXECUTED_PASS |
| Synthetic client delivery verification (adversarial order) | EXECUTED_PASS (L02) |
| Actual frontend rendering | NOT_RUN |

## 2. Baseline

| Item | Value |
| --- | --- |
| Repo / branch / HEAD | `checkinn/`, `feat/ai-agent-gemini-evaluation`, `9ae4f7d2c25082918585033af583200eb64eb47f` (as reported) |
| Working tree | 100 entries of earlier-batch tracked/untracked work, all preserved (`preflight-git-status.txt`); no git operation performed |
| JDK / Maven | Liberica 21.0.9 already on PATH, Maven 3.9.9 |
| Baseline Agent | `mvn -o -B -ntp -pl ai-agent-service package`: 1404 tests, 0 F/E, 2 skipped, BUILD SUCCESS (1:18) |
| Baseline Gateway | module `api-gateway`, `mvn -o -B -ntp -pl api-gateway package`: 16 tests, 0 F/E/S, BUILD SUCCESS |
| Historical manifest | SHA-256 `5a1b70efcbf18f7dadb0391e0db2a8105180f87c3860eeb721bfd89e43fcd15f`, verified |

## 3. Existing Gateway findings

The Gateway is Spring Cloud Gateway (reactive, Cloud 2023.0.2, Boot 3.3.4). It authenticates nothing (`permitAll`),
uses Eureka `lb://` routes with a discovery locator, and has a global 3 s connect / 20 s response timeout. There is no
Retry filter, CORS is configured for localhost:3000, and its own error envelope is used for its failures while
downstream bodies are passed through. `/api/v1/**` belongs to hotel-service.

The Agent has no Eureka client and binds `127.0.0.1:8092`. Agent lifecycle gaps found before this batch: the public
path never set its cancellation flag, an overlapping message got `SESSION_BUSY`, and a cancelled turn kept waiting
for an in-flight READ (≤ 10 s). Details: `gateway-ordered-ingress-v1/design-evidence-v1.json`.

## 4. Implementation summary

* **Gateway route** `ai-agent-service`: `/api/agent/conversations[/**]` → `${AGENT_SERVICE_URI:http://127.0.0.1:8092}`.
  It has a route-specific 45 s response timeout (global 20 s untouched), no Retry, `Authorization` unchanged,
  `X-User-Id`/`X-User-Role` stripped, and the discovery locator now excludes `ai-agent-service`.
* **`MessageIngress`** (new): single-use ticket per authenticated message. It carries a server-assigned generation, a
  supersede/commit transition (mutually exclusive) and a bounded category trace.
* **`InMemoryConversationStore.beginOwnedMessage`:**
  * owner and revision re-check, then the generation;
  * supersedes the active and pending uncommitted message of that conversation;
  * bounded ≤ 5 s handoff wait on the store monitor;
  * the commit rejects superseded tickets under the same monitor;
  * a lease token means an old lease never releases a newer one;
  * TTL check at ordered commit;
  * UI selection/confirmation refused while a message is pending;
  * coordination removed with the conversation.
* **`AgentOrchestrator.turnOwnedMessage`:** the same context path; the lease comes from ordered ingress, and the turn
  cancellation is the ticket flag.
* **Cancellation into READ:** `TurnBudget.attach` binds the turn flag into `ToolExecutionContext.checkCancelled`, so
  the 20 ms READ polling aborts the local exchange.
* **API:** additive `ingressGeneration` response field; `409 REQUEST_SUPERSEDED`.
* Unchanged: authentication (`AgentApiSecurityConfiguration`, `AgentSessionValidation`), NLU, Gemini, READ tools
  A01–A10, budgets, the Agent's `pom.xml` and `application.yml`.

## 5. Changed files

Production (Agent): `orchestration/MessageIngress.java` (new), `ConversationStore`, `InMemoryConversationStore`,
`AgentOrchestrator`, `PublicAgentApplication`, `PublicAgentView`, `TurnBudget`, `tools/ToolExecutionContext`,
`api/AgentApiErrors`.

Gateway: `api-gateway/src/main/resources/application.yml`.

Tests:
* new: `OrderedIngressTest`, `HookedConversationStore`, `GatewayOrderedIngressE2ETest` (opt-in),
  `CredentialLeakDetector`, `CredentialLeakDetectorTest`, `api-gateway/.../AgentRouteContractTest`;
* updated: `PublicApiHarness`, `PublicApiScenarioRunner`, `AgentApiSessionRevocationTest`,
  `PublicAgentApiAcceptanceTest`.

Docs: the four reports, the Agent README section, and `gateway-ordered-ingress-v1/`. Hashes:
`changed-file-inventory-v1.json`, `candidate-freeze-v1.json`.

## 6. Gateway configuration

See `AI_AGENT_GATEWAY_INTEGRATION_AND_RESPONSE_ORDERING_V1.md`. Environment: `AGENT_SERVICE_URI`,
`AGENT_GATEWAY_RESPONSE_TIMEOUT_MS`, `AGENT_GATEWAY_CONNECT_TIMEOUT_MS`. No production host is hard-coded.
Agent localhost binding is unchanged. Container deployment needs an explicit `AGENT_SERVICE_URI` plus the Agent's
`server.address`.

## 7. Authentication preservation

Through the actual Gateway (G04–G06, O05–O08):

* 9 invalid/revoked/stale token kinds → 401, with 0, 1 and 2 session lookups exactly as in 10B.5B-R.
* No token on any of the 5 endpoints → 401. Wrong role → 403. Foreign, missing and ADMIN-on-foreign → identical 404.
* Redis outage → 503 `DEPENDENCY_UNAVAILABLE` (1 attempt). Agent OFF → 503 `AGENT_DISABLED`.
* Spoofed identity headers had no effect.
* Authentication failures created 0 conversations and 0 ordering tickets, acquired 0 leases, superseded nothing, and
  made 0 model or READ calls.
* Authentication controls re-executed: 70/70 PASS, Redis-client failure 4/4. Actual Redis 13/13 is
  **RETAINED_EVIDENCE**: the authentication/Redis code is unchanged and the opt-in tests were not re-run.

## 8. Targeted evaluation

Frozen dataset `targeted-dataset-v1.json` (SHA-256 `5425f50a…`), formal run on the frozen candidate, 2 identical
replays.

| Group | Result |
| --- | --- |
| Gateway G01–G08 | 8/8 |
| Ordering O01–O10 | 10/10 |
| Cancellation/commit C01–C08 | 8/8 |
| Delivery L01–L02 | 2/2 |
| Evaluator L04 | PASS (10/10 controls) |
| Disconnect X01 | limitation observed |
| E30 L03 | EXECUTED_FAIL |

Also run: `OrderedIngressTest` 14/14, `AgentRouteContractTest` 6/6. Details:
`AI_AGENT_GATEWAY_CONCURRENCY_AND_E30_EVALUATION_V1.md`.

## 9. Historical E30

Executed via synthetic JWT client → actual Gateway → actual Agent HTTP → JWT/session/ownership → ordered ingress →
orchestrator → original scripted fake planner / original fixtures. The old turn was superseded and did not commit.
The latest turn returned `NLU_CLARIFICATION`. Criteria revision stayed 1, and there were 0 `check_availability` calls
with 5–7/12.

**FAIL**: 3/11 hard assertions pass. The forbidden late-result behaviour was absent.

A labelled diagnostic (confirmed occupancy, so not the oracle) showed that the old turn's real `check_availability`
(1–3/12) was cancelled and its late AVAILABLE discarded. That diagnostic still FAILs on the NLU.

| Historical track | Result |
| --- | --- |
| Context | 26 PASS / **14 FAIL** / 0 NA / 0 NOT_RUN (E30 now executed) |
| Non-context | 25/14/0/1, unchanged: E30 not executed on that path |

No other historical case was touched, and D4 stays UNRESOLVED.

## 10. Regression

| Track | Accepted | Final |
| --- | --- | --- |
| Public API | 39/39, 216/216 | v2 dataset **39/39, 217/217**. Sealed v1 replay 38/39, 215/216: only PAPI-REV-001, the intentional supersession contract change |
| Authentication controls / critical invariants | 70/70 / 18/18 | 70/70 re-executed. Critical set: all executed controls PASS; INV-17 (actual Redis) retained |
| Actual Redis protocol | 13/13 | RETAINED_EVIDENCE |
| Targeted synthetic E2E | 29/29, 53/53 | 29/29, 53/53 |
| Reviewed main60 / main60 | 59/60, 97/98 | 59/60, 97/98 (only AE2E1-018) |
| Fresh12 | 12/12, 22/22 | 12/12, 22/22 |
| Current-policy v1 / v2 | 7/8, 10/11 / 8/8, 11/11 | identical |
| Supplemental / routes-extra / development | 11/11 / 3/3 / 8/8 | identical |
| Context reviewed / strict | 40/40, 85/85 / 37/40, 81/85 | identical |
| Supported Vietnamese NLU | 60/60, 0 NLU model calls | `VietnameseNluTest` 64/64 PASS |
| Historical context / non-context | 26/13/0/1, 25/14/0/1 | runner replays identical; context 26/14/0/0 once E30 is counted |

Unintended regressions: 0 (`regression-comparison-v1.json`, `regression-replay-v1.log`).

## 11. Maven

| Run | Result |
| --- | --- |
| Baseline Agent / Gateway | 1404 (2 skipped) / 16, BUILD SUCCESS |
| Final `-pl ai-agent-service package` | **1420 tests, 0 failures, 0 errors, 3 skipped (opt-in), BUILD SUCCESS** (2:12) |
| Final `-pl api-gateway package` | **22 tests, 0 F/E/S, BUILD SUCCESS** (16 existing + 6 `AgentRouteContractTest`) |
| Final combined `-pl api-gateway,ai-agent-service package` | **BUILD SUCCESS** (api-gateway 22, ai-agent-service 1420/3 skipped; 2:57) |
| Opt-in actual-Gateway E2E (`CHECKINN_GATEWAY_E2E=true`, formal) | 1 test, BUILD SUCCESS (`formal-run-v1.log`), with `CredentialLeakDetectorTest` and `OrderedIngressTest`: 16 tests, 0 F/E |

+16 Agent tests = `OrderedIngressTest` 14 + `CredentialLeakDetectorTest` 1 + `GatewayOrderedIngressE2ETest` 1 (skipped without the flag). Note: during the first final-build attempt an earlier background build was still running on the same `target/`; those overlapping logs were discarded and the three final builds above were re-run sequentially with no other JVM running. The opt-in skipped tests are the Gateway E2E (needs the Gateway jar plus the flag) and the two actual-Redis tests. Run
separately, they are not failures.

## 12. Critical invariants

0 violations across 17 executed invariants (`critical-invariants-v1.json`):

* unauthorized supersession, cancellation, dispatch and access: 0;
* superseded commits: 0; rollbacks: 0;
* stale reference publication: 0; leaked coordination: 0; POST replays: 0;
* credential leakage: 0; non-loopback connections: 0;
* live Gemini: 0; real domain calls: 0; WRITE operations: 0;
* unrelated services modified: 0.

## 13. Resource usage and cleanup

* Turn caps unchanged. No new thread pool.
* Coordination: ≤ 1 entry per live conversation, ≤ 1 active + 1 pending ticket, handoff ≤ 5 s.
* Each E2E run starts 2 Gateway child processes (loopback, destroyed in `@AfterAll`) and 1 in-JVM Agent-OFF context
  (closed).
* No Redis was started or contacted (Gateway pointed at a closed loopback port).
* Wall time: E2E run about 25–45 s; the regression replay script about 15 min.

## 14. Remaining limitations / blockers

* **E30 FAIL:** NLU does not parse the compound date-change utterance; the original `SELECTED` fixture lacks occupancy
  provenance (D3); a parseable date change drops the room selection. All three are outside this batch (no NLU or
  business-rule changes allowed).
* Disconnect is not propagated (synchronous servlet). A 504 or disconnect does not mean "not committed".
* Single instance only. In-memory state and ordering, no multi-instance coordination.
* A remote model/READ exchange that was already dispatched may still finish remotely.
* Pre-existing: the Agent emits `Cache-Control: no-store` twice (filter + `ResponseEntity`). Harmless, and recorded,
  not changed.
* Frontend latest-response rendering NOT_RUN. Real-domain READ through the Gateway NOT_RUN.

## 15. Decisions and trade-offs

1. **Coordination inside the store monitor** (not a new coordinator): supersession and commit linearize on one lock.
   No unbounded map and no new thread.
2. **Bounded handoff** (5 s) instead of a queue. A non-cooperative holder results in `409 SESSION_BUSY`; a lease is
   never forced.
3. **Server admission order only:** no client sequence or request id is accepted (no lock-out vector). Duplicates
   supersede.
4. **Only messages supersede.** Selections/confirmations keep `SESSION_BUSY` and cannot bypass a pending message.
5. **PAPI-REV-001** expected-outcome change versioned as dataset v2 (v1 sealed and replayable), because the batch
   requires supersession.
6. **E30 left FAIL** rather than changing the NLU, the D3 rule or the oracle. A diagnostic variant isolates the causes.
7. **Disconnect cancellation not attempted:** it cannot be verified end-to-end in synchronous MVC without a larger
   change. It is documented and observed.
8. **Evaluator v2** keeps every other marker. Production reference generation is untouched.

## 16. Next batch recommendation

**BATCH 10B.6A — LOCAL BACKEND RUNTIME INTEGRATION AND ACTUAL DOMAIN READ VERIFICATION** remains the planned next step:
local topology, shared local Redis under the existing contract, Gateway → Agent runtime, actual A01–A10 domain
endpoints with synthetic test-owned data, contract compatibility, grounding and failure behaviour.

E30 closure needs a separate, explicitly scoped NLU / selection-retention decision (an availability re-check on a
selected room after a date change, with the occupancy provenance the fixture lacks). That should be decided before or
alongside 10B.6A. It is not a lifecycle task.

Tracks that stay as they are:
* NOT_RUN: REAL_DOMAIN_INTEGRATION, RUNTIME_GEMINI_INTEGRATION, FRONTEND_CHATBOT, FRONTEND_LATEST_RESPONSE_RENDERING,
  DISTRIBUTED_CONVERSATION_COORDINATION;
* D07/D08 UNACCEPTED, D4 UNRESOLVED, PRODUCTION_ACCEPTANCE NOT_ACCEPTED.

## 17. Evidence

`Docs/ai-agent/gateway-ordered-ingress-v1/`:

* Preflight and baseline: `preflight-git-status.txt`, `baseline-*.log`.
* Design: `design-evidence-v1.json` (Gateway review, ordering semantics, operation matrix).
* Dataset and freeze: `targeted-dataset-v1.json` + `author_targeted_dataset.py`, `candidate-freeze-v1.json` + `freeze.py`.
* Formal run: `formal-run-v1.log`, `gateway-targeted-observations-v1.json`, `gateway-targeted-replay-{2,3}.json`.
* E30: `e30-original-oracle-verification-v1.json`, `e30-execution-observations-v1.json`.
* Comparisons: `historical-comparison-v1.json`, `regression-comparison-v1.json`, `regression-replay-v1.log`,
  `regression-cohort-counts-v1.json`, `cohort-*-observations-replay.json`, `historical-*-replay.json`.
* Public API: `public-api-dataset-v2.json`, `papi-v2/`, `papi-v1-replay/`, `auth-replay/`.
* Evaluator: `credential-evaluator-diff-v1.json`, `credential-evaluator-sensitivity-v1.json`.
* Checks: `critical-invariants-v1.json`, `budget-and-resource-checks-v1.json`, `preserved-hash-verification-v1.json`
  + `verify_preserved.py`, `changed-file-inventory-v1.json`.
* Final: `final-*-package.log`, `final-verification-v1.json`.
