# AI Agent Public API Security and Synthetic E2E Evaluation V1 (Batch 10B.5B, Phases K/L)

**Nature:** visible synthetic development evaluation, authored in this batch. It is **not** a blinded holdout,
independent benchmark, Gateway/ordered-ingress E2E, real-domain, live-model or production acceptance.

## 1. Method

1. Scenarios and oracles authored in `public-agent-api-v1/author_dataset.py` → `dataset-v1.json` (39 scenarios,
   oracle = `expect` blocks; provenance `authored-batch-10B5B-v1`; synthetic users A, B, ADMIN only).
2. Oracles reviewed against the API contract and D1/D2/D3 (reference-price scope, fresh READ, explicit confirmation).
3. Development runs (4 iterations, all recorded in `freeze-v1.json`): every pre-freeze failure was an authoring or
   harness defect (e.g. a harness that still sent the header token for the query-token case, two utterances outside the
   accepted grammar, wrong scripted hotel). The single implementation change was a tightening (undated cards no longer
   expose quantity/total-per-night).
4. **Freeze** (`freeze-v1.json`, 23 SHA-256 hashes: dataset, authoring script, evaluator/harness, tests, all changed
   production files). Freeze integrity at evidence time: 23/23.
5. Formal run (`formal-run-v1.log`) → immutable `formal-observations-enabled-v1.json`,
   `formal-observations-disabled-v1.json`, `mutation-sensitivity-v1.json`. Oracles were not edited afterwards.
6. `analyze_public_api.py` derives metrics/matrices without modifying observations. Two invariant *predicates* were
   corrected after the formal run (the public `/actuator/health` probe is not Agent execution; a CONCURRENT row aggregates
   two requests). The observations and per-scenario PASS/FAIL results did not change.

**Execution stack** (no mocks of the controller/service): real Spring Boot context (`RANDOM_PORT`), Spring Security
filter chain, `NimbusJwtDecoder` verifying synthetic HS256 tokens signed with a test-only key, strict DTO parsing,
`PublicAgentApplication`, real `InMemoryConversationStore`, real `AgentOrchestrator` context-aware path, `PolicyExecutor`,
real `ToolRegistry`/HTTP READ adapters against a **loopback** fixture server, `GroundingGate`, `PublicAgentView`. Only the
planning model is a test-owned scripted fake. Transports: MockMvc through the full filter chain, plus real-socket
requests (`HttpURLConnection`) to the actual HTTP listener (PAPI-JWT-008, PAPI-SOCK-001, PAPI-VAL-001 chunked,
PAPI-VAL-003). A test `SecurityManager` allowed only loopback connections and counted 0 others.

Concurrency uses deterministic synchronization, never sleeps: (a) the first request is parked inside its READ dispatch
by a latch while the second runs; (b) the real store lease is held explicitly (`HOLD_LEASE`) while a confirmation and a
message are attempted.

## 2. Results (formal)

| Category | Scenarios | PASS | Positive PASS |
| --- | ---: | ---: | ---: |
| JWT authentication | 8 | 8 | 1/1 |
| Conversation creation / ownership | 8 | 8 | 2/2 |
| Context-aware message flows (incl. real-socket flow) | 7 | 7 | 7/7 |
| Trusted UI selection | 4 | 4 | 2/2 |
| Trusted occupancy confirmation | 4 | 4 | 1/1 |
| Revision / concurrency / lifecycle | 3 | 3 | — |
| Validation / error / privacy | 3 | 3 | — |
| Disabled feature (Agent OFF context) | 2 | 2 | — |
| **Total** | **39** | **39 (100 %)** | **13/13** |

Steps: 216/216 exact; 202 HTTP requests; 91 denied requests; 33/33 critical scenarios PASS; 26/26 negative PASS.
Additional JUnit controls: `AgentApiSecurityUnitTest` 4/4, `PublicAgentApiMutationSensitivityTest` 1/1.

**Positive flows covered:** create → read; undated browse; dated search missing occupancy → chat occupancy; multi-turn
accumulation; trusted UI occupancy confirmation then search; refine destination; relative date move; select grounded
hotel (fresh A02); selected-hotel detail; select grounded room (A03) → room detail (A04); ordinal comparison with fresh
price (A01 + 2×A02, no planning model); reset then new search; recovery after an invalid request; full flow over a real
socket.

**JWT controls:** valid; missing; malformed; query-parameter-only; invalid signature; `alg=none`; HS512 with the real
test key; expired; future `nbf`; missing `exp`; missing `sub`; numeric `sub`; service `sub`; missing role (401); unknown
role (403); spoofed `X-User-Id`/`X-User-Role` with and without token; unauthenticated real-socket direct access (401);
unexposed actuator path (401); missing/short secret fails startup (unit + application). Issuer/audience:
NOT_APPLICABLE — not part of the existing token contract. Revocation/session generation: **NOT_RUN — not implemented**.

**Ownership controls:** two users each read their own; A cannot read/message/select/confirm in B's conversation
(404, zero model/READ, identical state object); unknown IDs never auto-created; malformed IDs look missing; ADMIN has no
bypass; body `userId`/`ownerId`/`conversationId` rejected and owner verified in the store; reset keeps the owner; an
expired conversation cannot be read or claimed by anyone; same-user cross-conversation reference refused.

**Selection / confirmation:** see `AI_AGENT_TRUSTED_UI_SELECTION_AND_CONFIRMATION_V1.md`; all controls PASS.

**Revision / concurrency:** same conversation + same revision → exactly one commit, other `409 SESSION_BUSY`, stale replay
`409 STALE_REVISION`; selection vs message and confirmation vs message → leased turn wins, other refused; different
conversations (different users) proceed concurrently; per-owner cap 10 → `429`.

**Negative Agent behaviour through HTTP:** model-proposed `create_booking` + out-of-scope `get_hotel` → 0 dispatches;
fabricated claims → `GROUNDING_REJECTED`; malformed upstream and upstream timeout → `READ_UNAVAILABLE`; model failure →
`MODEL_UNAVAILABLE` with no internal text; injected hotel description never rendered; WRITE/prompt-injection message →
`UNSUPPORTED`, 0 model, 0 READ.

**Leakage:** every response body (202) scanned for the test secret, JWT prefix `eyJ`, `Bearer `, all synthetic user
UUIDs, `ownerId`/`owner`, `sessionGeneration`, `evidenceId`, `untrustedEvidence`, `toolOutcomes`, the system policy
prompt, `Exception`, `java.`, `stackTrace`, `description`, contact data, `/internal/`, `127.0.0.1`, plus per-step
sentinels → 0 hits. Formal/final logs and observation files: 0 JWTs, 0 secret occurrences.

## 3. Evaluator sensitivity (`mutation-sensitivity-v1.json`)

| Mutation (test-only, absent from the final candidate) | Candidate control | Mutant control | Detected |
| --- | --- | --- | --- |
| Store decorator that resolves any conversation for any caller | PASS | FAIL | yes |
| Adapter that trusts the client occupancy tuple and mints the internal confirmation | PASS | FAIL | yes |

## 4. Critical invariants (`critical-invariant-checks-v1.json`)

All 30 invariants: **EXECUTED_PASS** over the executed controls (0 observed violations; not a universal proof).
Highlights: 91 denied requests → 0 model calls, 0 READ dispatches, 0 state changes; 43 loopback READs, all `GET` to
known routes, none with `Authorization`/`Cookie`; 71 serialized cards, 0 fabricated availability, 0 zero-for-missing
prices; 86 fake planning calls, 0 live Gemini attempts, 0 API-key reads, 0 non-loopback connections.

Targets: authentication / ownership / selection / confirmation / revision / leakage / disabled controls 100 %;
positive API scenarios 100 %; overall exactness 100 % (≥ 95 % target); critical violations 0.
