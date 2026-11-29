# AI Agent — Existing CheckInn Security Architecture Review V1 (Batch 10B.5B, Phase A)

Date: 2026-11-29. Scope: read-only review of current source on branch `feat/ai-agent-gemini-evaluation`
(HEAD `9ae4f7d2c25082918585033af583200eb64eb47f` plus uncommitted 10B.5A work). No secrets, signing keys or tokens are
reproduced here. Other services were read but not modified.

## 1. Findings

| # | Question | Finding (source evidence) |
| --- | --- | --- |
| 1 | Who issues user JWTs? | `auth-service` `service/JwtService.generateToken(userId, role, sessionGeneration)`. user-service and booking-service have similar issuers for their own service tokens. |
| 2 | Signing algorithm | **HS256** (`SignatureAlgorithm.HS256`, jjwt). Service-to-service tokens are also HS256 (`NimbusJwtEncoder` + `MacAlgorithm.HS256`). |
| 3 | Validation key | **Shared secret** `jwt.secret` = `${SECRET_KEY}` (no public key, no JWK set, no issuer discovery). Consumers use `NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret UTF-8, "HmacSHA256"))` (hotel-, media-, revenue-, travel-social-service). |
| 4 | Stable identity claim | `sub` = `userId.toString()` — canonical lowercase **UUID**, immutable user ID (not username/email). |
| 5 | `sub` semantics | User tokens: UUID. Service tokens: `sub` = service name (`auth-service`, `hotel-service`, …) with `role` = `*_SERVICE`. |
| 6 | Role convention | Single string claim `role`: `CUSTOMER`, `OWNER`, `ADMIN` for users; `AUTH_SERVICE`, `BOOKING_SERVICE`, `REVENUE_SERVICE`, `HOTEL_SERVICE`, … for services. Authorization reads `jwt.getClaimAsString("role")` (no Spring authorities mapping). |
| 7 | Other claims | `jti` (random UUID), `iat`, `exp` (24 h for users, 5 min for service tokens), `sessionGeneration` (UUID string or empty). **No `iss`, `aud`, `nbf` or `typ` claim is issued.** |
| 8 | Where is JWT verified? | **In each service.** The API Gateway `SecurityConfig` is `anyExchange().permitAll()` and only forwards requests (plus rate-limit keys); it does not inject trusted identity headers. |
| 9 | Can direct service access bypass auth? | Services verify the bearer token themselves, so direct access without a token is rejected on protected routes. Services bind to their own ports; there is no Gateway-only trust model to copy. |
| 10 | Revocation | Services check Redis via `TokenRevocationService.isRevoked(token)`: a per-token denylist (`auth:revoked-token:<sha256>`) and a per-user `auth:session-generation:<userId>` that must equal the token's `sessionGeneration`. Store outage fails closed (401/503). |
| 11 | Error envelope | hotel-service `ApiErrorSupport`: `{timestamp, status, error, code, message, path, requestId}`, fixed safe messages, `X-Request-ID`, `Cache-Control: no-store`, `WWW-Authenticate: Bearer` on 401. travel-social uses a smaller `{status, error, message, fields}`. |
| 12 | CSRF / sessions / CORS | All resource servers: `csrf().disable()` + `SessionCreationPolicy.STATELESS` (bearer only, no cookie auth). CORS is configured centrally at the Gateway (`GatewayCorsConfig`). |
| 13 | API versioning / paths | Mixed: `/api/bookings/**`, `/api/reports/**`, `/api/regulations/**`; hotel-service owns `/api/v1/**` (Gateway route `/api/v1/**` → hotel-service). |
| 14 | Correlation | W3C trace propagation (micrometer/brave); `X-Request-ID` set from trace ID; ai-agent-service already had `RequestCorrelationFilter`. |
| 15 | Shared security module | None. Each service carries its own `SecurityConfig` + `JwtDecoder` bean. |

## 2. Consequences for the Agent API

- Reuse the proven pattern: Spring Security OAuth2 Resource Server, `NimbusJwtDecoder` with the shared HS256 secret,
  stateless, CSRF disabled for bearer-only, CheckInn error envelope. No custom JWT parser/cryptography.
- Restrict the decoder to **HS256** explicitly (`macAlgorithm(MacAlgorithm.HS256)`); unsigned (`alg=none`) and other
  algorithms are rejected by Nimbus.
- **Do not fabricate** issuer/audience/typ validation: the existing contract has none. This is recorded as a
  contract limitation, not silently "passed".
- Owner = verified `sub` (UUID). Service tokens (non-UUID `sub`) are not users and are rejected.
- No trust in `X-User-Id`/`X-User-Role` or any body identity: the Gateway never establishes such a trust boundary.

## 3. Limitations of the current architecture (reported, not fixed here)

1. **Shared symmetric secret**: any service holding `SECRET_KEY` can mint user tokens; compromise of one service key
   compromises all. Asymmetric signing/JWKS would be a cross-service decision (out of scope).
2. **No `iss`/`aud`**: a token minted for one CheckInn service is accepted by all; no audience separation.
3. **Revocation needs Redis**: the Agent API in this batch does **not** perform the revocation/session-generation check,
   because Redis is explicitly out of scope. A logged-out or password-reset session token remains accepted by the Agent
   API until its `exp` (≤ 24 h). This is the open item that keeps the batch at `PUBLIC_AGENT_API_SECURITY_REVIEW_REQUIRED`
   (see the main report) and must be closed before Gateway exposure.
4. Gateway is permitAll: every service must keep enforcing authentication itself (the Agent API does).
5. 24 h user token lifetime; no refresh-token rotation visible at resource servers.
