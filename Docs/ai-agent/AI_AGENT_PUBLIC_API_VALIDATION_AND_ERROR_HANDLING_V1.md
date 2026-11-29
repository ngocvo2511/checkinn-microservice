# AI Agent Public API Validation and Error Handling V1 (Batch 10B.5B, Phase I)

## 1. Request validation

| Concern | Mechanism | Result |
| --- | --- | --- |
| Body size | `BoundedBodyFilter` (inside the security chain, after authorization) reads at most 16 KiB + 1 byte, Content-Length or chunked, before any deserialization | 413 `PAYLOAD_TOO_LARGE` (tested via MockMvc and a real chunked socket) |
| Media type | `consumes = application/json`; create rejects non-JSON bodies | 415 |
| Missing / malformed JSON, trailing tokens, depth > 4 | service-local strict `ObjectMapper` (`STRICT_DUPLICATE_DETECTION`, `FAIL_ON_TRAILING_TOKENS`, max depth) — global Jackson untouched | 400 `MALFORMED_JSON` |
| Duplicate keys (incl. `message`, `expectedRevision`) | duplicate detection | 400 `MALFORMED_JSON` |
| Unknown / authority fields | exact allowlist per DTO (`message`+`expectedRevision`; `expectedRevision`+`reference`; `expectedRevision`+`confirmationType`+`occupancy{adults,children,rooms}`; create: none) | 400 `UNKNOWN_FIELD` |
| Types / coercion | explicit `isTextual`/`isIntegralNumber`/`canConvertToLong`; `"0"`, `0.0`, `1e2`, `true`, nested objects rejected | 400 `VALIDATION_ERROR` |
| Revision | integral, ≥ 0, fits in `long`; overflow rejected | 400 |
| Message | non-blank, ≤ 4096 UTF-8 bytes (existing context-entry bound, not loosened) | 400 |
| Occupancy | adults 1–40, children 0–40, rooms 1–20 (existing `SearchCriteriaState` bounds); all three required | 400 |
| Reference | `ref_[A-Za-z0-9_-]{32}` | 400 |
| Conversation ID | `[A-Za-z0-9_-]{22}`; anything else is treated as missing | 404 (encoded `/` is rejected 400 by Spring Security's firewall first) |
| Methods | 405 for unsupported methods | 405 |

Authority-injection fields tested one by one: `userId`, `ownerId`, `role`, `authorities`, `provenance`, `toolCalls`,
`toolArguments`, `hotelScope`, `roomScope`, `authorization`, `headers`, `url`, `available`, `verifiedPrice`, `revision`,
`state`, plus `USER_CONFIRMED`/`confirmed` in confirmations and `conversationId`/`ownerId` at creation. None reaches an
internal object; every request is rejected before the application layer with zero state change.

## 2. Error mapping

See the contract (§4). Principles: CheckInn envelope (`timestamp/status/error/code/message/path/requestId`), fixed
messages, no exception text, no stack traces, no foreign revision/criteria/owner, identical 404 for missing and foreign.
HTTP failures are distinct from Agent business outcomes: clarifications, `SELECTION_REQUIRED`, `INSUFFICIENT_EVIDENCE`,
`COMPARISON_PARTIAL`, `UNSUPPORTED`, `UNVERIFIED_CLAIM`, `READ_UNAVAILABLE`, `MODEL_*` are `200` with `status`.
A turn maps to an HTTP rejection only when it did **not** commit (`NOT_FOUND`, `REVISION_CONFLICT` → 409 stale,
`SESSION_BUSY`, `DISABLED`, `INVALID_REQUEST`, `SESSION_CAPACITY`, `CANCELLED`); a committed turn is always a business
outcome. Unexpected exceptions → `500 INTERNAL_ERROR` with a fixed message (unit-tested with a sentinel exception).

## 3. Logging

`AgentApiErrors` logs only `agent_api outcome=REJECTED reason=<enum>` and `outcome=INTERNAL_ERROR category=<class simple
name>`. No tokens, claims, messages, bodies, headers, upstream payloads or state are logged; existing payload logging
stays disabled (`logPayloads=false`). MockMvc request printing is disabled in the new tests so synthetic tokens never
reach build logs (verified: 0 JWT prefixes and 0 test-secret occurrences in the formal and final logs).

## 4. Limitations

- No client-disconnect cancellation: the synchronous servlet stack gives no reliable disconnect signal; requests use a
  never-set cancellation flag and rely on the existing 30 s turn deadline and per-call timeouts.
- No idempotency keys or ordered ingress (out of scope); clients must not blindly retry mutations.
- Unauthenticated 401 responses carry a random `requestId` (the correlation filter runs after security).
