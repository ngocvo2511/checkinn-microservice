# AI Agent Authentication and Conversation Ownership V2 (Batch 10B.5B-R)

Supersedes the authentication part of V1 (`AI_AGENT_AUTHENTICATION_AND_CONVERSATION_OWNERSHIP_V1.md`, kept unchanged).
Ownership, lifecycle limits and error semantics of V1 §2–§3 are unchanged and restated briefly in §6.

## 1. Request admission boundary

```text
Authorization: Bearer <JWT>            (header only; no query/form token, no identity headers)
  → Nimbus HS256 signature + algorithm (HS256 only, alg=none/HS512 rejected)
  → JwtTimestampValidator (60 s skew; exp mandatory, nbf honoured)
  → userIdentity validator (UUID sub, non-blank textual role, sessionGeneration absent/""/UUID string)
  → Redis revocation:   EXISTS auth:revoked-token:<sha256-hex(raw JWT)>          (new)
  → Redis generation:   GET    auth:session-generation:<canonical sub UUID>       (new)
  → role authorization  (CUSTOMER | OWNER | ADMIN, otherwise 403)
  → body bound (16 KiB) → DTO validation → conversation ownership → Agent
```

Steps 1–4 run inside Spring Security's `BearerTokenAuthenticationFilter`; the two Redis lookups run in
`AgentSessionValidation` (the resource server's JWT authentication converter), i.e. after a JWT is fully verified and
before any authorization decision, controller, conversation store, NLU, model, policy or READ tool. An unverified JWT
never reaches Redis (asserted: 0 lookups for bad signature, HS512, expired, unsigned, malformed, missing/invalid `sub`,
missing `exp`, future `nbf`, malformed `sessionGeneration`).

## 2. JWT verification (unchanged from V1)

HS256 with shared `jwt.secret` (≥ 32 bytes, fail-closed startup), mandatory `exp`, canonical UUID `sub`, textual role,
stateless, CSRF off (no cookie auth), `/api/agent/**` only for user roles, everything else `denyAll` except
`GET /actuator/health/**`. No `iss`/`aud`/`typ` validation because auth-service issues none. Service tokens
(`sub`=service name) fail identity validation (401).

## 3. Token revocation and session generation (new)

Contract verified from `auth-service` `TokenRevocationService`/`JwtService`/`AuthGrpcService`, `user-service`
`TokenRevocationService` and `booking-service`/`hotel-service` `TokenRevocationService`/`SessionClaims`/`JwtFilter`
(matrix: `jwt-revocation-parity-v1/existing-security-contract-matrix-v1.json`).

| Rule | Behaviour |
| --- | --- |
| Revocation key | `auth:revoked-token:` + lowercase hex SHA-256 of the raw compact JWT (UTF-8). Existence only; value ignored. TTL is set by auth-service logout (remaining token life) |
| Generation key | `auth:session-generation:` + canonical lowercase `sub` UUID; value = UUID string written by user-service rotation (no TTL, monotonic) |
| Claim absent / JSON null / `""` | treated as `""` |
| Key absent | current generation = `""` — legacy tokens (claim `""`/absent) stay valid **only until the account's first rotation**; a token claiming a UUID while the key is absent is rejected |
| Comparison | exact `String.equals(current, claim)`; mismatch (old generation, other UUID, different case) → 401 |
| Malformed claim (non-string, non-UUID, blank) | 401 by the identity validator, before Redis |
| Malformed stored value (non-UUID, empty) | treated as a session-store fault → 503 (same as auth/booking) |
| Revoked | 401; the generation key is not read |
| Order | revocation first, then generation (same as auth-service) |
| Property names | `app.token-revocation.key-prefix`, `app.token-revocation.user-generation-prefix` (same names/defaults as other services) |

Every protected request performs both lookups (2 Redis commands; 1 when revoked). Decisions are never cached, the
client cannot supply revocation state, and the Agent never writes, rotates, deletes, SCANs or KEYS Redis.

## 4. Fail-closed behaviour

| Condition | HTTP | Code | Body / headers |
| --- | --- | --- | --- |
| Revoked token, old/mismatched generation | 401 | `UNAUTHORIZED` | `WWW-Authenticate: Bearer`, fixed message |
| Redis connection refused / unavailable / auth failure | 503 | `DEPENDENCY_UNAVAILABLE` | `Service temporarily unavailable` |
| Redis command or connect timeout | 503 | `DEPENDENCY_UNAVAILABLE` | bounded by the configured timeout |
| First lookup succeeds, second fails | 503 | `DEPENDENCY_UNAVAILABLE` | — |
| Malformed stored generation, null EXISTS reply | 503 | `DEPENDENCY_UNAVAILABLE` | — |

503 follows the verified CheckInn convention (booking/hotel `JwtFilter` → `ApiErrorSupport` 503
`DEPENDENCY_UNAVAILABLE`; auth-service gRPC `UNAVAILABLE`), distinguishing an outage from an invalid credential.
Responses use the existing Agent envelope (`timestamp/status/error/code/message/path/requestId`, `Cache-Control:
no-store`) and never contain Redis host/port/key, raw token, token hash, generation value, exception text or stack
trace. Logs contain only `agent_api_auth outcome=SESSION_REJECTED` or `outcome=SESSION_STORE_UNAVAILABLE
category=<exception simple name>`. There is no fail-open flag, no signature-only fallback and no retry loop.

Outage and recovery: during an outage every user request fails closed; after recovery the next request is evaluated
against the then-current Redis state, so a token revoked during the outage is rejected after recovery (tested).

## 5. Configuration

| Property | Default | Purpose |
| --- | --- | --- |
| `jwt.secret` | none (startup fails) | HS256 key, shared with auth-service |
| `spring.data.redis.host` / `port` / `password` | `${REDIS_HOST:localhost}` / `${REDIS_PORT:6379}` / `${REDIS_PASSWORD:}` | same variables as auth/booking/hotel/user (database 0) |
| `spring.data.redis.timeout` | `${REDIS_TIMEOUT:2s}` | Lettuce command timeout, same as other services |
| `spring.data.redis.connect-timeout` | `${REDIS_CONNECT_TIMEOUT:2s}` | explicit bound (Lettuce default is 10 s) |
| `management.health.redis.enabled` | `false` | health stays the unchanged liveness probe; Redis status surfaces as 503 on authenticated requests |

Worst-case authentication latency while Redis hangs is roughly connect timeout + command timeout per request
(≈ 4 s with defaults); measured in tests with 500 ms settings: ≈ 0.5–1 s. This is not a production SLA.

The Redis instance must be the same one auth-service and user-service write to. Pointing the Agent at a different
Redis (e.g. an empty local one) would make every rotated account fail (generation mismatch) and every revocation
invisible for legacy accounts — a deployment responsibility outside this service.

## 6. Ownership (unchanged)

Owner = canonical lowercase verified `sub`. Missing/expired/foreign/malformed conversation → identical 404. Ownership
is checked before busy/revision; ADMIN has no bypass; per-owner cap 10, global cap 1000, TTL 30 min; Agent OFF → 503
`AGENT_DISABLED` **after** authentication (a revoked/stale token on Agent OFF still gets 401; an outage gets 503
`DEPENDENCY_UNAVAILABLE`). Session generation never substitutes for ownership and ownership never substitutes for
session checks.

## 7. Guarantees and remaining limitations

- A token revoked (or whose generation was rotated) before a request is admitted is rejected on that request; revoked
  between two requests, it is rejected on the next request.
- No guarantee of immediate termination of a turn already admitted before logout: the turn completes and may commit.
  In-flight cancellation, request supersession and latest-response delivery are later work (10B.5C).
- No atomic revocation across a whole Agent turn, no request-wide Redis lock, no distributed transaction between
  authentication and conversation commit.
- `/actuator/health` without a token never touches Redis; a Bearer token sent to it is still authenticated (existing
  Spring behaviour) and can yield 401/503, never an Agent action.
- Single instance, in-memory conversations; no Gateway route yet (Gateway integration is NOT_RUN).
- Actual Redis protocol compatibility was verified by the opt-in `AgentRedisContractIntegrationTest` against a
  test-owned Redis 7.4.12 container (13/13 PASS). Managed Redis with TLS or ACL users was not tested.
