# AI Agent — Gateway Integration and Response Ordering (v1, Batch 10B.5C)

## 1. Route

`api-gateway/src/main/resources/application.yml`:

```yaml
- id: ai-agent-service
  uri: ${AGENT_SERVICE_URI:http://127.0.0.1:8092}
  predicates:
    - Path=/api/agent/conversations, /api/agent/conversations/**
  metadata:
    response-timeout: ${AGENT_GATEWAY_RESPONSE_TIMEOUT_MS:45000}
    connect-timeout: ${AGENT_GATEWAY_CONNECT_TIMEOUT_MS:3000}
  filters:
    - RemoveRequestHeader=X-User-Id
    - RemoveRequestHeader=X-User-Role
```

* The path is the existing `/api/agent/...`. `/api/v1/**` stays with hotel-service, with no collision (verified at
  runtime).
* The URI is an explicit upstream. The Agent has no Eureka client, so `lb://` would have no instance. The default is the
  Agent's own loopback binding (`127.0.0.1:8092`). For container deployment, set `AGENT_SERVICE_URI` and the Agent's
  `server.address` explicitly. The Agent is not exposed to the network by default.
* The discovery locator `include-expression` now also excludes `ai-agent-service`, so a future Eureka registration
  cannot create `/ai-agent-service/**`.
* Only the conversation resource is routed. `/api/agent/actuator/**`, `/api/agent`, `/api/agent/internal/**`,
  `/ai-agent-service/**` and `/api/agentx/**` return a Gateway 404. Agent actuator/internal/evaluation endpoints are
  not reachable through the Gateway.

## 2. Forwarding and authentication parity

The Gateway is `permitAll` and authenticates nothing. It forwards method, path, query, body and the `Authorization`
bearer **unchanged** (no rewrite, no token exchange). The Agent then performs, by itself, on every request:
JWT verification → Redis revocation → Redis session generation → role → ownership.

* Spoofed `X-User-Id`/`X-User-Role` are stripped at the Gateway. They carried no authority in the Agent before either
  (G06: spoof + foreign token → 404, spoof without token → 401).
* The Agent never forwards the bearer token or client identity headers to READ tools. All dispatches were anonymous GET.
* Through the Gateway: invalid JWT kinds make 0 Redis lookups, a revoked token makes 1 (short-circuit), a stale
  generation makes 2. Redis outage → 503 `DEPENDENCY_UNAVAILABLE` with exactly 1 upstream attempt. Agent OFF → 503
  `AGENT_DISABLED`. Foreign/missing/ADMIN → the same 404. All responses keep the safe envelope and `Cache-Control: no-store`.

## 3. Timeouts and retries

* The global Gateway timeout (20 s) is **not** raised. The Agent route has its own 45 s response timeout: two Redis
  lookups (2 s connect + 2 s command each; worst case not measured, so not a hard bound) + 5 s supersession handoff +
  ≤ 30 s turn + serialization ≈ 41 s, plus margin. On timeout the Gateway answers 504 `DEPENDENCY_TIMEOUT`. The turn
  may still commit (see §6).
* No Retry filter exists, on the route or in `default-filters`. A POST is never replayed after a timeout or disconnect
  (AgentRouteContractTest: 1 upstream hit on 503 and on 504; G08: 1 session lookup on a failed POST).

## 4. Public API metadata change (additive)

Response body `Conversation` gains one field:

| Field | Type | Present on | Meaning |
| --- | --- | --- | --- |
| `ingressGeneration` | number or `null` | `POST /messages` 200 responses | server-assigned admission order of this message within the conversation |

`null` on create, snapshot, selection and confirmation responses. The existing `revision` stays the order of committed
state. No request field was added, and no client sequence or request id is read.

## 5. Error outcomes

| Situation | HTTP | `code` |
| --- | --- | --- |
| Message superseded by a newer admitted message before it committed | 409 | `REQUEST_SUPERSEDED` (new) |
| Stale `expectedRevision` (including "older turn committed first") | 409 | `STALE_REVISION` |
| Lease held by a non-cooperative operation past the 5 s handoff; selection/confirmation while a turn runs | 409 | `SESSION_BUSY` |
| TTL elapsed during the turn | 409 then 404 | `STALE_REVISION`, then `NOT_FOUND` |
| Missing / invalid / expired / revoked / stale-session token | 401 | `UNAUTHORIZED` |
| Wrong role | 403 | `FORBIDDEN` |
| Missing / foreign conversation | 404 | `NOT_FOUND` |
| Session store unavailable | 503 | `DEPENDENCY_UNAVAILABLE` |
| Agent OFF | 503 | `AGENT_DISABLED` |

`REQUEST_SUPERSEDED` carries only `timestamp,status,error,code,message,path,requestId`: no cards, availability facts,
references, criteria, revision or model output (L01).

## 6. Latest-response handling (what a frontend must do)

The backend guarantees state correctness: a superseded uncommitted turn never commits. It cannot guarantee delivery
order. These are separate things:

| Notion | Guaranteed by |
| --- | --- |
| Latest authoritative state | store (`revision`) |
| Latest admitted request | store (`ingressGeneration`) |
| Latest response prepared | backend (superseded → 409) |
| Latest response forwarded / received | not guaranteed (HTTP can reorder; nothing can be recalled) |
| Latest response rendered | **frontend, NOT_RUN in this batch** |

Client rule, verified with a synthetic client in L02 under adversarial delivery order:

1. Discard `409 REQUEST_SUPERSEDED`.
2. Render a 2xx conversation only if its `revision` is greater than the last rendered `revision`. Older responses and
   stale snapshots are dropped.
3. After `409 STALE_REVISION`, `SESSION_BUSY` or a 504, reload `GET /{id}`. Never replay the POST automatically.
4. `ingressGeneration` is **issued by the server in the response**; the frontend never sends it (the request has no
   such field). A client tracks its own in-flight requests locally (e.g. a local request counter per conversation) and
   may combine that with the `revision` and `ingressGeneration` it *received* to ignore a 2xx from an older message (not
   needed for correctness: two committed responses never share a revision). *(Corrected in Batch 10B.5C-R; the earlier
   wording "sent per conversation" was inaccurate.)*

Future frontend work (not done here): apply rules 1–3 in the chatbot, show "the previous request was replaced", and
handle a 504 by reloading.

## 7. HTTP delivery limitations

* A response already sent cannot be recalled, and responses can arrive in any order.
* Client disconnect is not propagated to the synchronous servlet turn (X01: committed after the client closed its
  socket). A 504 or disconnect therefore does not mean "not committed": reload.
* Single Agent instance only.
