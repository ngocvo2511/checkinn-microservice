# AI Agent Public API Regression and Compatibility V1 (Batch 10B.5B, Phase M)

## 1. Maven

| Run | Command | Result |
| --- | --- | --- |
| Baseline (before edits) | `mvn -o -B -ntp -pl ai-agent-service package` | 1373 tests, 0 failures, 0 errors, 0 skipped — BUILD SUCCESS (`public-agent-api-v1/baseline-package.log`) |
| Final | same | **1380 tests, 0 failures, 0 errors, 0 skipped — BUILD SUCCESS** (`final-package.log`) |

Delta +7: `AgentApiSecurityUnitTest` (4), `PublicAgentApiAcceptanceTest` (1 cohort test, 37 scenarios),
`PublicAgentApiDisabledTest` (1, 2 scenarios), `PublicAgentApiMutationSensitivityTest` (1). Java 21.0.9 was already the
default JDK (no `JAVA_HOME` override), Maven 3.9.9, Spring Boot 3.3.4, Spring Security 6.3.3 (BOM), Nimbus 9.37.3.

## 2. Accepted-baseline replays against the final candidate (`regression-comparison-v1.json`)

| Track | Accepted | Final |
| --- | --- | --- |
| Targeted E2E closure | 29/29, 53/53, positive 12/12 | 29/29, 53/53, 12/12 |
| Reviewed main60 | 59/60, 97/98, positive 27/28 (only AE2E1-018) | identical, only AE2E1-018 |
| main60 replay | 59/60, 97/98 | identical |
| Fresh12 | 12/12, 22/22 | identical |
| Current-policy v1 / v2 | 7/8, 10/11 / 8/8, 11/11 | identical |
| Supplemental / routes-extra / development | 11/11 / 3/3 / 8/8 | identical |
| Context checkpoint reviewed / strict | 40/40, 85/85 / 37/40, 81/85 | identical |
| Supported Vietnamese NLU | 60/60, 0 NLU model calls | 60/60, 0 |
| Historical (context mode) | 26 PASS / 13 FAIL / 0 NA / 1 NOT_RUN | identical |
| Historical (non-context mode) | 25 PASS / 14 FAIL / 0 NA / 1 NOT_RUN | identical |
| AE2E1-018 intentional mismatch | INSUFFICIENT_EVIDENCE (oracle untouched) | unchanged |
| AE2E1-033 fix | exact | exact |

Replays ran with each cohort's own runner in non-formal mode (outputs only under `target/`). Remaining
historical/strict failures are unchanged pre-existing results; no oracle, fixture or policy was modified. D4 and E30 were
not touched.

## 3. Sealed evidence (`preserved-hash-verification-v1.json`)

- 89/89 sealed `full-synthetic-e2e-v1` entries byte-identical (88 artifacts + freeze script).
- VEX1, VNE1, historical-10A datasets: 3/3 hash-identical.
- Closure-v1 targeted freeze: 13/13 non-Java artifacts identical. Its recorded `.java` hashes now differ for
  `AgentOrchestrator`, `ConversationStore`, `InMemoryConversationStore`, `OrchestrationConfiguration`,
  `ResultSetReferences` — expected source changes of this batch. A formal closure-v1 replay would correctly refuse the
  new candidate; non-formal replays above prove behavioural equivalence.

## 4. Intentional behaviour changes

| Change | Cause | Security / business impact | Test impact |
| --- | --- | --- | --- |
| Unauthenticated unknown paths (`/api/ai/read/chat`, `/actuator/env`) → 401 instead of 404 | secure default `denyAll()` outside health and the Agent API | stricter; nothing reachable that was not before | `AgentFoundationTest` assertion 404→401 (still proves no legacy endpoint), plus a new 401 assertion for the Agent API |
| Service refuses to start without `jwt.secret` (≥ 32 bytes) | fail-closed authentication | deployments must provide `SECRET_KEY` (ai-agent-service is not in Docker Compose today) | `AgentFoundationTest` now supplies a synthetic test secret |
| `begin(id, rev)` refuses owned conversations | owner-checked admission only via `beginOwned` | stricter | none (internal cohorts never use owned conversations) |

No unintended regression was found. Internal `turn`, `turnVietnamese*`, `selectTarget`, `confirmCriteria` signatures and
semantics are unchanged; the owner is an extra parameter on new methods only. Runtime defaults (Agent OFF, FAKE, live
OFF) and `application.yml` are unchanged.

## 5. Compatibility notes

- Gateway: `/api/v1/**` belongs to hotel-service, so the Agent API uses `/api/agent/**`; 10B.5C must add a Gateway route.
- Redis revocation must be added before exposure (see main report).
- Live-evaluation infrastructure (Ed25519 approvals, allocations, campaigns) is untouched and unused by the API.
