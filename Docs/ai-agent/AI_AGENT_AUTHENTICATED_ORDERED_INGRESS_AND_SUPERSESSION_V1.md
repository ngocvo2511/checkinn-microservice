# AI Agent — Authenticated Ordered Ingress and Request Supersession (v1, Batch 10B.5C)

Scope: `ai-agent-service`, single process, in-memory conversation store. This describes the implemented behaviour
(`MessageIngress`, `ConversationStore.beginOwnedMessage`, `InMemoryConversationStore`, `AgentOrchestrator.turnOwnedMessage`,
`PublicAgentApplication.message`, the `TurnBudget` → `ToolExecutionContext` cancellation binding). Machine-readable
version: `gateway-ordered-ingress-v1/design-evidence-v1.json`.

## 1. Existing behaviour (before this batch)

| Concern | Where | Behaviour |
| --- | --- | --- |
| Admission | `PublicAgentApplication.message` → `AgentOrchestrator` → `store.beginOwned` | owner, busy and revision checked under the store monitor |
| Lease | `runTurn` try-with-resources | exclusive per conversation; `close()` cleared the busy flag |
| Cancellation | `TurnBudget.check` (NLU, model reserve + 20 ms polling, policy, HTTP admission, pre-commit) | the public path passed a fresh flag that nothing ever set |
| Commit | `Lease.commit(next, cancelled)` | flag + expected revision checked inside the store monitor |
| Overlap | any second request while busy | `409 SESSION_BUSY` (first request wins) |
| READ in flight | `ToolRegistry.execute` polling | saw only the tool context's own flag, so a turn cancellation waited up to the 10 s tool timeout |

## 2. Authority boundary

A message becomes an ordering participant only after all of these succeed, in this order:

1. HS256 JWT, mandatory `exp`, canonical UUID `sub`, textual role (Spring resource server + `userIdentity`).
2. Redis revocation, then Redis session generation (`AgentSessionValidation`, fail closed).
3. Role `CUSTOMER`/`OWNER`/`ADMIN`.
4. Body bound (16 KiB), strict DTO (exact keys, message ≤ 4096 bytes, no coercion).
5. Conversation ownership (missing, foreign and expired all return the same 404; ADMIN gets no bypass).
6. `expectedRevision == committed revision`.

Only then is a `MessageIngress` created. The store re-checks owner and revision under its monitor before it assigns a
generation. Requests that fail any step create no ticket and change no ordering state, so they cannot supersede or
cancel anything. The client supplies no sequence number, cancellation target, request id or owner.

## 3. Identities and versions (kept distinct)

| Concept | Meaning | Source |
| --- | --- | --- |
| `revision` | version of committed business state | store, +1 per committed turn/selection/confirmation |
| Request identity | one `MessageIngress` ticket per admitted POST `/messages` | server object, single use, never exposed |
| `ingressGeneration` | admission order of message tickets within one conversation | per-conversation counter under the store monitor; monotonic; gaps allowed |
| Active lease | exclusive right to execute and commit | busy token, released only by its own lease |
| `X-Request-ID` | correlation only | server-generated, no authority |

Ordering is **server admission order**, not the order in which the user typed. Network reordering *before* admission
is not corrected. Client sequence numbers are not accepted, so a client cannot lock a conversation with a huge value.
`Long.MAX_VALUE` fails closed (`SESSION_CAPACITY`), which is unreachable in practice.

## 4. Lifecycle

```
POST /messages (authenticated, validated, owned, current revision)
  └─ beginOwnedMessage  [store monitor]
       re-check owner + revision ─ fail → 404 / 409 STALE_REVISION (no generation)
       generation = ++coordination.generation
       pending?.supersede()   → that waiter exits 409 REQUEST_SUPERSEDED without executing
       active?.supersede()    → cancellation flag set (no-op if already committed)
       pending = this; notifyAll
       wait (timedWait, monitor released) while lease busy, ≤ 5 s
         superseded meanwhile → 409 REQUEST_SUPERSEDED
         timeout              → 409 SESSION_BUSY (old lease is never force-released)
       re-check revision (an older commit may have linearized) → 409 STALE_REVISION
       acquire lease; active = this
  └─ existing context turn (NLU → policy → model/READ → grounding), cancellation = ticket flag
  └─ Lease.commit [store monitor]: flag or superseded → CANCELLED (no write); TTL elapsed → EXPIRED; else write + markCommitted
  └─ Lease.close  [store monitor]: release own busy token, active = null, notifyAll
```

Each conversation has at most one active and one pending message ticket. Conversation A never waits for B: waiting
releases the monitor, and the coordination is per conversation.

## 5. Supersession semantics

* **Uncommitted R1, then R2 (valid, current revision):** R1 is cancelled and never commits, publishes references,
  raises occupancy provenance or dispatches further model/READ calls once it observes the flag. R2 runs on the
  authoritative committed state and inherits nothing speculative from R1. R1's HTTP response is `409 REQUEST_SUPERSEDED`
  with the standard envelope only.
* **Committed R1, then R2 with the old revision:** R1 is never rolled back. R2 gets `409 STALE_REVISION` and no
  generation. There is no automatic rebase or retry.
* **R1 active, R2 pending, R3 arrives:** R2 is superseded before it gets the lease (0 model calls, 0 READs). R1 is
  cancelled and R3 runs.
* **Operations:** `GET` never cancels, waits or reveals ingress state. Selections and confirmations keep
  `409 SESSION_BUSY` while a lease is held, and they are also refused while a message is pending, so trusted UI events
  cannot jump the queue. Only messages supersede, and only messages.
* **Duplicates:** there is no idempotency key, so an identical duplicate is a new request and supersedes the uncommitted
  original. Clients must not replay automatically. The Gateway route has no Retry filter.

## 6. Cancellation propagation

| Boundary | Mechanism | Evidence |
| --- | --- | --- |
| Before execution (pending) | superseded waiter exits | C01 `SUPERSEDED_BEFORE_LEASE`, 0 model calls |
| NLU/context boundaries | `TurnBudget.check` | existing |
| Model dispatch / in-flight model | reserve check; 20 ms polling, provider future cancelled + `CallControl.cancel` | O03/C02 |
| Tool proposal / round / HTTP admission | budget reservations; attempt counted at admission, never retried | existing |
| In-flight READ | **new:** `ToolExecutionContext.checkCancelled` sees the turn flag, so the polling loop aborts the local exchange | C03: R1 ended while the loopback READ was still blocked; 2 attempts total, no retry |
| Pre-commit / commit | budget check, then the store commit check under the monitor | C04 `COMMIT_REJECTED_CANCELLED` |

States we distinguish: cancellation *requested* (`SUPERSEDED_CANCELLATION_REQUESTED`), *observed*
(`CANCELLATION_OBSERVED_NO_COMMIT` / `COMMIT_REJECTED_CANCELLED` / `SUPERSEDED_BEFORE_LEASE`), *local execution
terminated* (`LEASE_RELEASED`), and *already committed* (`COMMITTED`, never superseded). Remote termination of a dispatched
model or READ exchange is **unknown**: closing the local transport does not prove the remote side stopped.
`Thread.stop` is not used, and `InterruptedException` re-asserts the interrupt flag and becomes `CANCELLED`.

## 7. Commit linearization

Supersession (`supersede()` inside `beginOwnedMessage`) and commit (`Lease.commit`) both run under the
`InMemoryConversationStore` monitor. Exactly one of the following happens:

* supersession first → the commit sees `superseded`/flag → no write;
* commit first → `markCommitted()` makes later `supersede()` a no-op; the new request then fails the revision check.

The commit also requires: the same lease token still owns the busy slot, the expected revision + 1, the state bounds,
and (for ordered messages) an unexpired TTL. An old lease's `close()` can never release a newer lease (token check).
Races were tested with latches and commit hooks (`HookedConversationStore`, test-only), not sleeps:
before model, during model, during READ, right before commit, commit-wins, cleanup, expiry
(`OrderedIngressTest` 14/14; Gateway C01–C08).

## 8. Bounded resources

| Resource | Bound |
| --- | --- |
| Coordination entries | one per live conversation (≤ 1000 global, ≤ 10 per owner), removed with the conversation |
| Tickets per conversation | ≤ 1 active + ≤ 1 pending; older pending ones exit immediately |
| Handoff wait | 5 s (`MESSAGE_HANDOFF`), hard cap 10 s (`MessageIngress.MAX_HANDOFF`) |
| Threads | none added: waiting uses the request thread; the model pool (2) and READ pool are unchanged |
| Ticket trace | ≤ 16 category strings, garbage-collected with the ticket |
| Turn budget | unchanged: 30 s, 3 model calls, 2 rounds, 6 proposals, 6 HTTP attempts, 10 s per tool, 0 retries. A superseded turn keeps its own spent budget; the new turn gets its own budget and never continues the old turn's work |

## 9. Limitations

* **Single instance only.** Ordering lives in memory beside the in-memory store. There is no multi-instance ordering
  and no claim of horizontal scalability.
* **Client or Gateway disconnect is not propagated** into the synchronous servlet turn. X01 shows the turn committed
  after the client closed its socket. Supersession is not the same thing as a TCP disconnect.
* **Logout** keeps the 10B.5B-R guarantee: a token revoked before admission, or between requests, is rejected. A turn
  admitted before logout is not cancelled, and there is no Redis polling during a turn.
* **Expiry during a turn** maps to the existing orchestrator pre-commit check (`409 STALE_REVISION`). The conversation
  then returns 404.
* **The HTTP layer cannot recall a response.** Latest-response handling is a client responsibility: see the Gateway/API
  contract document.
