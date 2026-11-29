# AI Agent Public API Contract V1 (Batch 10B.5B)

Synchronous JSON API for **authenticated application clients** (future frontend chatbot via Gateway). "Public" means an
application-facing contract, not anonymous or Internet-exposed. Implemented in `ai-agent-service`
(`api/AgentApiController`, `orchestration/PublicAgentApplication`, `orchestration/PublicAgentView`).

## 1. Common rules

- Base path: `/api/agent/conversations` (not `/api/v1/agent`: the Gateway routes `/api/v1/**` to hotel-service).
- Auth: `Authorization: Bearer <SYNTHETIC_TEST_TOKEN>` — a CheckInn user access token (HS256, `sub` = user UUID,
  `role` ∈ CUSTOMER/OWNER/ADMIN, `exp` required). Tokens in query parameters or form bodies are ignored.
- Owner-only: every conversation belongs to the verified `sub` that created it. No sharing, transfer or admin bypass.
- `Content-Type: application/json` for bodies; request body ≤ 16 KiB (also enforced for chunked bodies); message ≤ 4096
  UTF-8 bytes. Strict JSON: exact field allowlists, no duplicate keys, no type coercion, no trailing tokens.
- Responses carry `Cache-Control: no-store` and `X-Request-ID` (errors). Conversation IDs are 22-char server-generated
  base64url (128-bit random).
- Agent OFF (runtime default): every endpoint returns `503 AGENT_DISABLED` after authentication; nothing is created,
  no model call, no READ dispatch. Authentication failures still return 401 first.

## 2. Endpoints

| Method / path | Request | Success | Side effects |
| --- | --- | --- | --- |
| `POST /api/agent/conversations` | empty body or `{}` (any field → 400 `UNKNOWN_FIELD`) | `201` snapshot, `status=CREATED`, `revision=0` | creates owned in-memory conversation |
| `GET /api/agent/conversations/{id}` | — | `200` snapshot, `status=SNAPSHOT` | none |
| `POST …/{id}/messages` | `{"message": string, "expectedRevision": long ≥ 0}` | `200` turn response | one context-aware Agent turn; commits revision+1 on a completed/clarification turn (existing semantics) |
| `POST …/{id}/selections` | `{"expectedRevision": long, "reference": "ref_<32 base64url>"}` | `200`: search-result card → turn response (fresh `A02` read binds selection); room/detail card → snapshot `status=SELECTED` | binds trusted selection; revision+1 |
| `POST …/{id}/confirmations` | `{"expectedRevision": long, "confirmationType": "OCCUPANCY", "occupancy": {"adults": 1–40, "children": 0–40, "rooms": 1–20}}` | `200` snapshot, `status=OCCUPANCY_CONFIRMED` | occupancy becomes `USER_CONFIRMED`; revision+1 |

No delete, history, export, share, rename, search, streaming or admin endpoints (YAGNI). Other methods → 405.

## 3. Response DTO (`PublicAgentView.Conversation`)

```json
{
  "conversationId": "server-generated-id",
  "revision": 1,
  "status": "GROUNDED",
  "outcome": "ANSWER",
  "message": "Danh sách và giá cơ bản (giá cơ sở/tham khảo) …",
  "criteria": {"cityName": "Đà Lạt", "occupancyConfirmed": false},
  "missingCriteria": ["CHECK_IN", "CHECK_OUT", "ADULTS", "CHILDREN", "ROOMS"],
  "pendingClarification": null,
  "pendingConfirmation": null,
  "selection": null,
  "results": [{
    "type": "HOTEL", "source": "SEARCH_RESULT", "reference": "ref_…",
    "hotelId": "11111111-1111-4111-8111-111111111111", "roomTypeId": "33333333-…", "name": "Synthetic A", "starRating": 3,
    "referencePrice": 800000, "priceScope": "BASE_REFERENCE_PRICE_NOT_FINAL_TOTAL",
    "availabilityScope": "NOT_CHECKED", "retrievedAt": "2026-11-22T12:17:01Z"}],
  "requiredActions": [],
  "disclosures": ["READ_ONLY_NO_BOOKING_OR_HOLD", "REFERENCE_PRICE_NOT_FINAL_TOTAL", "AVAILABILITY_NOT_CHECKED"],
  "errors": []
}
```

- `status`: Agent business category (`GROUNDED`, `NEED_DESTINATION`, `NEED_DATES`, `NEED_OCCUPANCY`, `NLU_CLARIFICATION`,
  `SELECTION_REQUIRED`, `INSUFFICIENT_EVIDENCE`, `COMPARISON_PARTIAL`, `UNSUPPORTED`, `UNVERIFIED_CLAIM`, `READ_UNAVAILABLE`,
  `GROUNDING_REJECTED`, `MODEL_*`, …) or a snapshot status (`CREATED`, `SNAPSHOT`, `SELECTED`, `OCCUPANCY_CONFIRMED`).
  Business outcomes are HTTP 200, never 500.
- `outcome`: `ANSWER | EMPTY | CLARIFICATION | REFUSED | UNAVAILABLE | PARTIAL | POLICY_STOP` (null on snapshots).
- `message`: server-authored fixed Vietnamese text (never model prose).
- `criteria`: user-provided/confirmed values only; `adults/children/rooms` shown with `occupancyConfirmed` flag.
  `missingCriteria` lists criteria not yet confirmed.
- `pendingConfirmation`: backend-issued occupancy tuple awaiting explicit confirmation (`CONFIRM_OCCUPANCY` action).
- `results`: cards projected only from `GroundingGate` facts; money as JSON numbers from `BigDecimal` (missing → field
  absent, never 0); `priceScope`/`availabilityScope` state that prices are reference/base prices and whether
  availability was checked (only `AVAILABILITY_CHECK` and dated search cards carry availability, never as a hold).
- `reference`: present only on selectable cards (live result set, current hotel/room evidence). Never on nonconforming
  or ungrounded cards.
- Never exposed: owner identity, evidence IDs/ledger, prompts, model output, tool arguments/scopes, raw upstream fields
  (descriptions, contact data), tokens, headers, stack traces, internal topology.

## 4. Errors (CheckInn envelope)

```json
{"timestamp":"…","status":409,"error":"Conflict","code":"STALE_REVISION","message":"Conversation revision is stale; reload the conversation","path":"/api/agent/conversations/…/messages","requestId":"…"}
```

| HTTP | code | When |
| --- | --- | --- |
| 400 | `MALFORMED_JSON`, `UNKNOWN_FIELD`, `VALIDATION_ERROR`, `INVALID_REQUEST` | missing/malformed body, duplicate keys, unknown/authority fields, wrong types, bounds |
| 401 | `UNAUTHORIZED` (+ `WWW-Authenticate: Bearer`) | missing/invalid/expired/unsigned/wrong-alg token, missing identity claims |
| 403 | `FORBIDDEN` | valid signed token whose `role` is not a user role |
| 404 | `NOT_FOUND` | missing, expired, malformed **or foreign** conversation (identical body) |
| 405 | `METHOD_NOT_ALLOWED` | unsupported method |
| 409 | `STALE_REVISION`, `SESSION_BUSY`, `SELECTION_NOT_ADMITTED`, `CONFIRMATION_NOT_ADMITTED` | revision mismatch, concurrent turn holds the lease, reference/confirmation not valid for current state |
| 413 | `PAYLOAD_TOO_LARGE` | body > 16 KiB (Content-Length or chunked) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | non-JSON body |
| 429 | `CONVERSATION_LIMIT` | owner already has 10 live conversations |
| 503 | `AGENT_DISABLED`, `CAPACITY_EXHAUSTED`, `UNAVAILABLE` | feature off, global capacity (1000), unexpected non-committed stop |
| 500 | `INTERNAL_ERROR` | unexpected failure (fixed message) |

## 5. Frontend expectations (future, no frontend change in this batch)

1. Conversation ID always comes from `POST /conversations`; never invent one.
2. Keep the latest `revision` from every 2xx response and send it as `expectedRevision`.
3. On `409 STALE_REVISION`/`SESSION_BUSY`: `GET` the conversation and let the user retry; never auto-replay a mutation.
4. Send only `reference` values received from the backend; references expire (search results 300 s, room/detail
   evidence 30 s) and become invalid after criteria changes.
5. Never send provenance, `confirmed: true`, owner, role, scopes, prices or availability — such fields are rejected.
6. Render `pendingConfirmation` and send exactly that tuple to `/confirmations`; to change it, send a message first.
7. Treat `referencePrice` as base/reference price, not a total; treat availability as read-time only, not a hold.
8. Handle `requiredActions` (`PROVIDE_DESTINATION`, `PROVIDE_DATES`, `PROVIDE_OCCUPANCY`, `CONFIRM_OCCUPANCY`,
   `SELECT_FROM_RESULTS`, `REPHRASE`) and `503 AGENT_DISABLED`.
9. Conversations do not survive service restart or 30 min of inactivity; on 404 start a new conversation.

## 6. Synthetic examples

```http
POST /api/agent/conversations
Authorization: Bearer <SYNTHETIC_TEST_TOKEN>
→ 201 {"conversationId":"oCWf_sqeYG8I5W18iqovlA","revision":0,"status":"CREATED",…}

POST /api/agent/conversations/oCWf_sqeYG8I5W18iqovlA/messages
{"message":"Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026.","expectedRevision":0}
→ 200 {"revision":1,"status":"NEED_OCCUPANCY","requiredActions":["PROVIDE_OCCUPANCY"],…}   (clarification)

POST …/messages {"message":"Tìm khách sạn ở Đà Lạt.","expectedRevision":0}
→ 200 {"revision":1,"status":"GROUNDED","results":[{"source":"SEARCH_RESULT","reference":"ref_5u_7…",…}]}

POST …/selections {"expectedRevision":1,"reference":"ref_5u_7…"}
→ 200 {"revision":2,"status":"GROUNDED","selection":{"type":"HOTEL","hotelId":"1111…"},…}      (select hotel)

POST …/messages {"message":"Khách sạn này có những loại phòng nào?","expectedRevision":2}
POST …/selections {"expectedRevision":3,"reference":"<ROOM_LIST card reference>"}
→ 200 {"revision":4,"status":"SELECTED","selection":{"type":"ROOM","hotelId":"1111…","roomTypeId":"3333…"}}

POST …/messages {"message":"Thêm một người lớn","expectedRevision":1}
→ 200 {"status":"NEED_OCCUPANCY","pendingConfirmation":{"confirmationType":"OCCUPANCY","adults":3,"children":0,"rooms":1},"requiredActions":["CONFIRM_OCCUPANCY"]}
POST …/confirmations {"expectedRevision":2,"confirmationType":"OCCUPANCY","occupancy":{"adults":3,"children":0,"rooms":1}}
→ 200 {"revision":3,"status":"OCCUPANCY_CONFIRMED","criteria":{…,"occupancyConfirmed":true}}

POST …/messages {"message":"Tìm khách sạn ở Huế.","expectedRevision":0}      (stale)
→ 409 {"code":"STALE_REVISION",…}
POST …/selections {"expectedRevision":1,"reference":"<expired reference>"}
→ 409 {"code":"SELECTION_NOT_ADMITTED",…}
POST …/messages {"message":"So sánh hai khách sạn đầu tiên.","expectedRevision":1}
→ 200 {"status":"GROUNDED" | "COMPARISON_PARTIAL","disclosures":["…","COMPARISON_TWO_SELECTED_ONLY"],…}
POST /api/agent/conversations     (Agent OFF)
→ 503 {"code":"AGENT_DISABLED",…}
```

OpenAPI/Swagger is not added (no existing infrastructure in this service; no new dependency).
