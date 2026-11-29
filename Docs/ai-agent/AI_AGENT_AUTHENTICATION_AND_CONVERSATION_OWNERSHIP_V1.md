# AI Agent Authentication and Conversation Ownership V1 (Batch 10B.5B, Phases C/D)

## 1. JWT authentication (`api/AgentApiSecurityConfiguration`)

| Property | Implementation |
| --- | --- |
| Framework | Spring Security 6.3.3 OAuth2 Resource Server (`spring-boot-starter-oauth2-resource-server`, Boot 3.3.4 BOM; the only new dependency) |
| Signature | `NimbusJwtDecoder.withSecretKey(HmacSHA256(jwt.secret UTF-8)).macAlgorithm(HS256)` — same key/charset convention as hotel/media/revenue/travel-social |
| Algorithm restriction | HS256 only. HS512 signed with the real test key, `alg=none` and malformed tokens → 401 (tested) |
| Time | `JwtTimestampValidator(60 s skew)`: `exp`, `nbf` when present; **`exp` is mandatory** (custom validator) |
| Identity | custom `userIdentity` validator: `sub` must be a UUID string (case-insensitive, normalized to canonical lowercase owner), `role` a non-blank string, `sessionGeneration` absent/empty/UUID |
| Authorization | `/api/agent/**` requires `role ∈ {CUSTOMER, OWNER, ADMIN}` (otherwise 403). Service identities (`sub`=service name) fail identity validation (401) |
| Token source | `Authorization: Bearer` only (`DefaultBearerTokenResolver`, query/form tokens disabled) |
| Session/CSRF | `STATELESS`; CSRF disabled because no cookie/session authentication exists (CheckInn convention); httpBasic/formLogin/logout/requestCache disabled |
| Other paths | `GET /actuator/health/**` public; ERROR dispatch permitted (container-internal); **everything else `denyAll()`** — no broad `permitAll` |
| Fail-closed config | blank/missing or < 32-byte `jwt.secret` → `IllegalStateException` at startup (unit + whole-application test). No default secret in `application.yml`; synthetic secrets exist only in test sources |
| Not issued | ai-agent-service never mints tokens and has no login/register/refresh endpoints |
| Not applicable | `iss`, `aud`, `typ` validation — the existing auth-service contract has none (see architecture review). Not fabricated |
| **Not implemented (gap)** | Redis revocation / `sessionGeneration` check (out of scope: Redis). Tokens of logged-out/reset sessions are accepted until `exp`. Blocks Gateway exposure |

Identity never comes from body/query `userId`, `X-User-Id`/`X-User-Role`, email/username, model output or the
conversation ID. The controller derives `owner = UUID.fromString(jwt.getSubject()).toString()` from the verified
`Jwt` principal only.

## 2. Ownership design

**Representation.** `InMemoryConversationStore` keeps `Map<String, Entry(owner, state)>`: owner and state share one map
entry under one monitor, so creation, commit and expiry change both atomically (no second map, no lifecycle drift).
`ConversationState` (and every DTO) stays owner-free, so owner identity can never be serialized.

**Store contract** (`ConversationStore`, fail-closed defaults for stores without ownership):

- `create(owner)` — server-generated 128-bit base64url ID (22 chars, `SecureRandom`), revision 0 state, owner bound at
  creation. Capacity: 1000 global (existing), **10 live per owner** (new bound against per-user memory growth).
- `findOwned(id, owner)` — missing, expired and foreign are the same `Optional.empty()`.
- `beginOwned(id, owner, expectedRevision)` — NOT_FOUND (missing/foreign/expired/malformed) is decided **before**
  busy and revision checks, and it never auto-creates. Commit carries the owner from admission, never from the next
  state or the caller.
- Legacy `begin(id, rev)` keeps internal auto-create for existing internal tests but refuses owned conversations.

**Where ownership is checked.** `PublicAgentApplication` resolves `findOwned` first for every endpoint (read, message,
selection, confirmation) — before NLU, reference resolution, pending-confirmation access, model invocation or tool
execution — and `AgentOrchestrator` re-checks at lease admission via `beginOwned` (owner threaded through the existing
`runTurn` → lease path). There is exactly one Agent engine; the public layer adds no parallel state machine.

| Case | Behaviour |
| --- | --- |
| Created, no turn yet | owned revision-0 entry; first message uses `expectedRevision=0` against it |
| First turn fails / is cancelled before commit | no commit; entry and owner unchanged |
| Expired (30 min idle) | entry removed atomically with its owner; later access → 404 for everyone; nobody can claim the ID |
| Reset criteria ("Tìm lại từ đầu") | ordinary commit; owner carried from admission (tested) |
| Concurrent requests / revision conflict | single lease per conversation; loser gets 409 `SESSION_BUSY`/`STALE_REVISION`, no owner effect |
| Agent disabled | no conversation can be created or read (503 after authentication) |
| Unknown ID / first message to unknown ID | 404, nothing created (tested with `absent` state check) |
| ADMIN | no bypass; foreign conversation → 404 |

**Cross-user error semantics.** Missing, expired, malformed and foreign conversations all return the identical
`404 NOT_FOUND` envelope with no revision, criteria or owner data. Ownership is checked before busy/revision, so a
foreign caller cannot probe state through 409s.

## 3. Lifecycle limits (documented)

- TTL: 30 min since last commit (sliding, existing store rule); expired entries are dropped lazily on store access.
- Capacity: 1000 conversations per process (existing), 10 per owner (`429 CONVERSATION_LIMIT`), `503 CAPACITY_EXHAUSTED`
  when global capacity is reached. Busy conversations are never evicted.
- Restart: all conversations are lost; clients must create new ones.
- Single instance only: no Redis/database persistence, no distributed lease. Multiple instances would not share
  ownership or state (next batches).
- No per-user rate limiting beyond the per-owner conversation cap; production rate limiting is a future requirement.

## 4. Evidence

`public-agent-api-v1/authentication-matrix-v1.json`, `ownership-matrix-v1.json`, `mutation-sensitivity-v1.json`
(owner-bypass mutant detected), `AgentApiSecurityUnitTest`.
