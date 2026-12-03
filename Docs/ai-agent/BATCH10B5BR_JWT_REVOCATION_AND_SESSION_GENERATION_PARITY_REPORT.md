# Batch 10B.5B-R — JWT Token Revocation and Session Generation Parity

## 1. Final status

**`PUBLIC_AGENT_API_SECURITY_REMEDIATION_COMPLETED`**

Revocation and session-generation checks are implemented, fail closed, and pass every targeted control, the mutation
and regression checks. The criterion that was initially missing, **actual Redis protocol verification, now PASSES**
(13/13 subcases, 2/2 tests). After the user explicitly approved pulling `redis:7-alpine` (Redis 7.4.12, digest
`sha256:7f7d30b7…`), `AgentRedisContractIntegrationTest` ran against a test-owned container bound only to
`127.0.0.1:16399` with persistence off. DBSIZE was 0 after the run (the test deletes only its own keys, no FLUSH) and
the container was stopped and removed. The first status recorded for this batch was PARTIAL (actual Redis NOT_RUN).
The development target is met for this batch's security-remediation scope only; Gateway, ordered ingress,
supersession and E30 remain NOT_RUN (10B.5C).

## 2. Baseline (preflight)

| Item | Value |
| --- | --- |
| Repo / branch / HEAD | `checkinn/`, `feat/ai-agent-gemini-evaluation`, `9ae4f7d2c25082918585033af583200eb64eb47f` (matches 10B.5B) |
| Working tree | 10B.5B tracked modifications and untracked files preserved (`preflight-git-status.txt`); nothing committed, stashed, reset or reverted |
| JDK / Maven | Liberica 21.0.9 already on PATH (no JAVA_HOME override), Maven 3.9.9 |
| Baseline package | `mvn -o -B -ntp -pl ai-agent-service package`: **1380 tests, 0 F/E/S, BUILD SUCCESS** (`baseline-package.log`) |

## 3. Existing security contract (verified from source)

Sources: auth-service `JwtService`, `TokenRevocationService`, `AuthGrpcService.validateToken`; user-service
`TokenRevocationService` (rotation); booking-service and hotel-service `TokenRevocationService`, `SessionClaims`,
`JwtFilter`, `ApiErrorSupport`. Booking and hotel are byte-identical apart from the package name, and auth-service's
gRPC validation has the same semantics. No conflicting behaviour was found. Full matrix:
`jwt-revocation-parity-v1/existing-security-contract-matrix-v1.json`.

| # | Question | Verified answer |
| --- | --- | --- |
| 1–2 | Hash input / encoding | SHA-256 of the raw compact JWT (UTF-8), lowercase hex (`HexFormat`) |
| 3 | Prefixes | `auth:revoked-token:`, `auth:session-generation:` (`app.token-revocation.*`) |
| 4 | Serializer / DB | `StringRedisTemplate`, database 0. user-service writes the generation as raw UTF-8 bytes, without a TTL |
| 5 | Revocation | key existence only. The value `"revoked"` is ignored. TTL is the token's remaining lifetime, set at logout |
| 6 | Generation format | `UUID.randomUUID().toString()` |
| 7–8 | Claim absent / empty | both `""` |
| 9 | Malformed claim | rejected (401) |
| 10 | Key absent | current = `""`. Legacy tokens stay valid only until the account's first rotation |
| 11 | Match | exact `equals`. A mismatch counts as revoked (401) |
| 11b | Malformed stored value | `SessionStoreUnavailableException` (fail closed) |
| 12 | Redis failure | any exception → `SessionStoreUnavailableException`. Never fails open for user tokens |
| 13 | HTTP | 401 + `WWW-Authenticate: Bearer` / 503 `DEPENDENCY_UNAVAILABLE` "Service temporarily unavailable" |
| 14 | Order | signature/claims → revocation → generation |

No blocker was found. The contract can be enforced fail-closed without changing auth-service.

## 4. Implementation

- **`api/SessionStateLookup`** (new): a read-only port with exactly two commands, `exists` (EXISTS) and `get` (GET).
- **`api/AgentSessionValidation`** (new): the resource server's JWT authentication converter. Spring Security calls
  it once per request, after Nimbus has checked the HS256 signature, the timestamps (with `exp` mandatory) and the
  existing 10B.5B `userIdentity` rules, and before role authorization.
  - It mirrors `TokenRevocationService.isRevoked`: revocation first, then generation.
  - Rejection throws `InvalidBearerTokenException`, which returns 401.
  - Any lookup failure throws `SessionStoreUnavailable`, which returns 503. `SessionStoreUnavailable` is a plain
    `AuthenticationException`, so the entry point maps it instead of Spring rethrowing it.
  - The production adapter wraps Boot's `StringRedisTemplate`. A `null` EXISTS reply counts as a failure.
- **`AgentApiSecurityConfiguration`**: wires the converter, maps `SessionStoreUnavailable` to
  `503 DEPENDENCY_UNAVAILABLE` and defines the production `SessionStateLookup` bean.
- **`AgentApiErrors`**: adds the `DEPENDENCY_UNAVAILABLE` message, the same text as booking's.
- **Not done**: no caching, no writes, no SCAN/KEYS, no retries, no fail-open flag, no feature flag to turn checks off.
  Conversation persistence stays in memory.

### Changed files, dependencies and configuration (`changed-file-inventory-v1.json`)

| Kind | Files |
| --- | --- |
| Production (modified) | `pom.xml`, `application.yml`, `api/AgentApiSecurityConfiguration.java`, `api/AgentApiErrors.java` |
| Production (new) | `api/SessionStateLookup.java`, `api/AgentSessionValidation.java` |
| Test (modified) | `orchestration/PublicApiHarness.java`: synthetic session store with seeded rotated generations, so VALID tokens carry the current generation. `Fakes` now extends `Core` |
| Test (new) | `api/AgentSessionValidationTest`, `orchestration/AgentApiSessionRevocationTest`, `AgentApiSessionRevocationDisabledTest`, `AgentApiRedisClientFailureTest`, `AgentRedisContractIntegrationTest` (opt-in) |
| Docs | this report, `AI_AGENT_AUTHENTICATION_AND_CONVERSATION_OWNERSHIP_V2.md` (V1 untouched), README section |

**Dependency**: `spring-boot-starter-data-redis`, managed by the Boot 3.3.4 BOM (spring-data-redis 3.3.4, Lettuce
6.3.2.RELEASE). It resolved offline. No other version changed.

**Configuration**:
- `spring.data.redis.{host,port,password}` use the same variables as the other services.
- `timeout` is `${REDIS_TIMEOUT:2s}`, the CheckInn convention.
- `connect-timeout` is `${REDIS_CONNECT_TIMEOUT:2s}`. It is bounded explicitly because Lettuce's default is 10 s.
- `app.token-revocation.*` prefixes are set.
- `management.health.redis.enabled=false`, so the public health probe keeps its liveness-only behaviour.

Runtime defaults are unchanged: Agent OFF, FAKE, live Gemini OFF.

## 5. Targeted evaluation (`targeted-security-results-v1.json`)

All requests go through the actual Spring Security filter chain and the public HTTP API, via MockMvc. The principal
is never mocked. The session store is a synthetic test-owned store that uses the auth-service key formulas.
70 rows, 70 PASS.

| Control | Rows | Result |
| --- | --- | --- |
| REV-01 valid, compatible generation | 3 | admitted: owner = A only, revision 1, READ-only GET dispatches, no forwarded credentials |
| REV-02 revoked on **all five endpoints** | 8 | 5 × 401, 1 lookup each (generation never read), zero effects. Valid-token SELECT → GROUNDED and CONFIRM → OCCUPANCY_CONFIRMED on the same conversations. Revoked ADMIN token → 401 |
| REV-03 old/unknown/empty-after-rotation/upper-case generation | 4 | 401 |
| REV-04 current generation | 1 | 201 |
| REV-05 revoked between requests | 4 | the next READ and MESSAGE → 401. Another live token of the same user still works, and the conversation is untouched |
| REV-06 rotation between requests | 4 | old token → 401. New token → 200 on the same conversation (same owner). Other user unaffected |
| REV-07 / 08 absent / empty claim | 2 + 2 | rotated account → 401, legacy account → 201 |
| REV-09 missing key | 3 | UUID claim → 401. After the first rotation, empty claim → 401 and current claim → 201 |
| REV-10 malformed | 9 | 6 malformed claims (string, number, boolean, list, object, blank) → 401 with 0 lookups. 3 malformed stored values → 503 |
| REV-11 store unavailable, all five endpoints + legacy user | 6 | 503 `DEPENDENCY_UNAVAILABLE`, zero effects |
| REV-12 command timeout (adapter, 300 ms) | 2 | 503 in 300–3000 ms (EXISTS and GET) |
| REV-13 first lookup OK, second fails | 2 | 503 |
| REV-14 invalid JWT before Redis | 12 | bad signature, HS512, expired, unsigned, malformed, no/numeric/service `sub`, no `exp`, future `nbf`, no token → 401 with **0 lookups**, even though a revocation marker for the token existed. Unknown role → 403 after the session checks |
| REV-15 outage → recovery | 4 | 503 during the outage. The same token is admitted after recovery. A token revoked during the outage → 401 after recovery. A second outage after a success → 503 (no cached success) |
| REV-16 ownership / privacy / health | 4 + Agent-OFF test | foreign valid session → 404 with zero effects. Revoked token plus `X-User-Id`/`X-User-Role` headers → 401. Health without a token during an outage → 200 with 0 lookups. Health with a bearer token during an outage → 503 |

Agent OFF (`AgentApiSessionRevocationDisabledTest`):
- revoked → 401
- valid → 503 `AGENT_DISABLED`
- stale generation → 401
- outage → 503 `DEPENDENCY_UNAVAILABLE`
- 0 model calls and 0 dispatches

**Side effects** (`authentication-side-effect-checks-v1.json`):
- All 53 rejected rows show 0 conversations created, 0 state mutations, 0 model calls and 0 READ dispatches.
- Invalid-JWT rows made 0 Redis lookups. Revoked rows made 0 generation reads.
- There is no NLU counter. NLU runs only after authentication, inside the application layer, which rejected
  requests never reach.

**Mutation sensitivity** (`mutation-sensitivity-v1.json`, test harness only): the evaluator catches both mutants.
- `HIDE_REVOCATION`: the REV-02 predicate fails, with 7 failing rows.
- `FAIL_OPEN`: the REV-11 predicate fails, with 6 failing rows. The legacy user and the rotated users are wrongly
  admitted.
- The real candidate passes both predicates.

## 6. Redis verification — three levels kept separate

| Level | Evidence | Result |
| --- | --- | --- |
| Unit, fake store | `AgentSessionValidationTest` (5): FIPS SHA-256 vector, exact keys including upper-case `sub` → lowercase key, short-circuit, generation semantics, malformed/failure → `SessionStoreUnavailable`, null EXISTS → failure | PASS |
| API + controlled adapter | §5 (MockMvc, real filter chain) | PASS |
| Real Lettuce client, no Redis server | `AgentApiRedisClientFailureTest` against test-owned loopback endpoints, 500 ms timeouts (`redis-client-failure-results-v1.json`) | PASS. Refused: 503 in 1733 ms on the first request (includes Netty/Lettuce bootstrap), then 13 ms. Silent listener: 503 in 556 ms and 610 ms. No cached success |
| **Actual Redis protocol** | `AgentRedisContractIntegrationTest` (opt-in, `CHECKINN_AGENT_REDIS_TEST=true`, dedicated loopback port, refuses 6379). It writes keys with the auth-service/user-service recipes for a run-unique user and checks legacy, rotation, revocation with TTL, malformed value, and `CLIENT PAUSE` timeout and recovery. It deletes only its own keys and never runs FLUSH | **PASS** (follow-up run 29/11/2026; `redis-integration-results-v1.json`, `redis-integration-run-v1.log`): 13/13 subcases. Legacy `""`/absent claim with no key → 201; UUID claim with no key → 401; legacy token after first rotation → 401; current generation → 201; revoked current token → 401; other token, same generation → 201; old generation after rotation → 401; new generation → 201; malformed stored value → 503; `CLIENT PAUSE` with 500 ms timeout → 503 in 519 ms; recovery → 201. All rows leak-free. Still skipped (2) in the default offline suite by design |

No production or shared Redis was contacted. The Redis connections in this batch went only to test-owned closed or
silent loopback ports and to the test-owned `redis:7-alpine` container on `127.0.0.1:16399` (not 6379), removed
after the run.

## 7. Regression (`regression-replay-v1.log`, `regression-comparison-v1.json`)

| Track | Accepted | Final |
| --- | --- | --- |
| Public API | 39/39, 216/216 | runs 2, 3 and the final package: **39/39, 216/216**. Run 1: 38/39 — see note |
| Targeted synthetic E2E | 29/29, 53/53 | 29/29, 53/53 |
| Reviewed main60 / main60 | 59/60, 97/98 (AE2E1-018) | identical, only AE2E1-018 |
| Fresh12 | 12/12, 22/22 | identical |
| Current-policy v1 / v2 | 7/8, 10/11 / 8/8, 11/11 | identical |
| Supplemental / routes-extra / development | 11/11 / 3/3 / 8/8 | identical |
| Context reviewed / strict | 40/40, 85/85 / 37/40, 81/85 | identical |
| Supported Vietnamese NLU | 60/60, 0 NLU model calls | `VietnameseNluTest` PASS (part of the 66-test context/NLU run) |
| Historical context / non-context | 26/13/0/1 and 25/14/0/1 | identical |

**Public API run-1 note (pre-existing evaluator flake).** In PAPI-SEL-002, the existing `leakFree` oracle forbids the
substring `eyJ`, the prefix of a JWT. A random 128-bit base64url selection reference happened to contain it. Nothing
leaked, and this batch does not touch reference generation. The oracle was left unedited. Run 1's observations are
kept (`papi/run1-*`). The next evaluator version should match token-shaped strings only.

Test-infrastructure change: `PublicApiHarness` now registers a `@Primary` synthetic session store. Generations are
seeded, VALID tokens carry the current generation, and every scenario resets the store. Scenario oracles, datasets
and negative controls are unchanged.

**Sealed evidence** (`preserved-hash-verification-v1.json`):
- full-synthetic-e2e-v1 artifacts: 88/88
- datasets: 9/9
- closure freeze: 94/99. The other 5 are orchestration `.java` files changed by 10B.5B; they still match the 10B.5B
  freeze.
- 10B.5B freeze: 18/23. The other 5 are this batch's expected source changes.
- Unexpected mismatches: 0.

Earlier manifests were not edited.

## 8. Maven

| Run | Result |
| --- | --- |
| Baseline | 1380 tests, 0 F/E/S, BUILD SUCCESS |
| Final `mvn -o -B -ntp -pl ai-agent-service package` | **1404 tests, 0 failures, 0 errors, 2 skipped, BUILD SUCCESS** (`final-package.log`) |

The +24 tests break down as 5 unit, 14 targeted (13 controls + mutation), 1 Agent-OFF, 2 real-client and 2 opt-in.
The 2 skipped tests are the opt-in actual-Redis tests, not failures. They were run separately against the test-owned
Redis container: 2/2 PASS, BUILD SUCCESS (`redis-integration-run-v1.log`).

## 9. Security invariants (`critical-invariants-v1.json`)

| Invariant | Result |
| --- | --- |
| Critical invariants | 18 EXECUTED_PASS, 0 NOT_RUN, 0 FAIL (INV-17, actual Redis compatibility, passed in the follow-up run) |
| Credential leakage | 0 (70/70 response rows leak-free; per-test captured-log assertions; `final-package.log` has 0 matches for `eyJ`, revocation/generation keys, synthetic generation values, test secret) |
| Unauthorized dispatches | 0 |
| Critical security violations | 0 |
| Live Gemini | 0 |
| Real Gateway/domain calls | 0 |
| Non-loopback connections | 0 (SecurityManager guard) |

## 10. Resource usage

Each admitted request makes 2 Redis commands; a revoked request makes 1; an invalid JWT makes 0. These lookups are
authentication dependency operations, not Agent tool calls. The Agent budgets are unchanged (30 s turn, 3 model calls,
2 tool rounds, 6 proposals, 6 HTTP attempts, 10 s per tool, 0 retries).

Worst-case extra latency on a hanging Redis is about connect timeout + command timeout, roughly 4 s with the defaults.
This is not an SLA. Wall time: baseline package 2:10, final package 1:27, plus about 15 non-formal replay builds.

## 11. Remaining limitations and blockers

- Actual Redis protocol verification, initially NOT_RUN, is closed by the follow-up run (13/13 PASS). It was
  verified against Redis 7.4.12 only; managed Redis with TLS or ACL users was not tested.
- A turn admitted before logout is not cancelled. There is no atomic revocation across a turn, no request-wide lock
  and no distributed transaction (see V2 §7).
- The Agent must use the same Redis as auth-service and user-service. Pointing it at a different Redis is a
  deployment error that this service cannot detect.
- A bearer token sent to `/actuator/health` is authenticated (existing Spring behaviour). The result is 401/503,
  never an Agent action.
- Pre-existing evaluator flake: the `eyJ` substring check (see §7).
- Gateway, ordered ingress, supersession, latest-response delivery, real domain, runtime Gemini, frontend and E30 are
  all NOT_RUN. D07/D08 are UNACCEPTED, D4 is UNRESOLVED and production is NOT_ACCEPTED.

## 12. Decisions and trade-offs

1. **503 for store outage.** The verified booking/hotel convention is 503 with the same code. It keeps "credential
   invalid" (401) separate from "cannot verify" (503).
2. **Converter hook** instead of a token validator or a separate filter. It runs after full JWT verification and
   before authorization, with no change to Spring's filter order. It gives a 401/503 split through one entry point.
3. **Malformed stored generation is a store fault (503)**, not a session rejection. This is exact auth/booking parity.
4. **Stricter claim parsing kept.** 10B.5B already required the canonical UUID text form. Anything else would never
   equal a stored canonical value, so the outcome (401) is identical, and the check runs before Redis.
5. **Explicit 2 s connect timeout** in addition to the 2 s command timeout. Lettuce's 10 s default connect timeout
   would make an outage slow to fail.
6. **Redis health indicator disabled.** The health endpoint stays the unchanged liveness probe, and outages surface
   on the requests themselves.
7. **No caching of positive decisions.** Each request pays two lookups, so a revocation always takes effect on the
   next request.

## 13. Next batch

1. **This batch is closed**: actual Redis run PASS, status `PUBLIC_AGENT_API_SECURITY_REMEDIATION_COMPLETED`.
   To repeat it: `docker run --rm -d -p 127.0.0.1:<port>:6379 redis:7-alpine redis-server --save "" --appendonly no`,
   set `CHECKINN_AGENT_REDIS_TEST=true` and `CHECKINN_AGENT_REDIS_PORT=<port>` (never 6379), then run
   `mvn -o -B -ntp -pl ai-agent-service -Dtest=AgentRedisContractIntegrationTest test`.
2. **Then BATCH 10B.5C**: API Gateway integration, authenticated ordered ingress, request supersession and E30
   closure. Not started here.
