# Travel ecosystem — execution plan

Branch: `feature/travel-ecosystem` in both `checkinn-microservice` (from `origin/master` c6f4bb0) and `checkinn-frontend` (from `origin/main` 06e811e). Every work item runs in its own worktree on `agent/<change>-<item>`, branched from the integration branch, and is merged back with `--no-ff` only after its tests pass and a reviewer has cleared it.

## Where the platform stands

| Vertical | Service | Sellable through order saga |
|---|---|---|
| Hotels, rooms, reviews | hotel-service, booking-service | Not yet: booking-service has no `LegProvider` (this plan) |
| Bus seats | transport-service | `LegProvider` implemented, `leg.cancelled_by_provider` published |
| Tours | tour-service | `LegProvider` implemented, `leg.cancelled_by_provider` published |
| Places, routing | place-service | Read-only content for trip days |
| Social, verified stays | travel-social-service | Not sellable |
| Assistant | ai-agent-service | Read-only (trips later) |

Missing pieces that keep the ecosystem from being "one trip, one payment":

1. No `order-service`: no trip plan, no multi-leg checkout, no saga, no package payment.
2. Hotels cannot be a leg (`ORDER_BACKED` booking mode).
3. Loyalty only understands bookings (order/leg correlation missing) and does not reward reviews.

## Changes in scope

| Change | Size | Purpose |
|---|---|---|
| `review-loyalty-rewards` | 28 tasks | Fixed points for a verified hotel review; revocation with debt |
| `trip-order-saga` | 48 tasks | Trip planning + orchestrated saga across hotel/bus/tour with one VNPay payment |

Decisions taken on open questions are recorded in each change's `design.md` ("Resolved Questions (2026-12-04)").

## Work items

`R*` = review-loyalty-rewards, `T*` = trip-order-saga. Agent tiers follow `.claude/skills/orchestrate-change`: contracts and reviews on Opus; items touching booking/inventory state, loyalty idempotency or lock order on Opus up front; the rest on Sonnet.

| Item | Agent | Repo / service | Tasks | Depends on |
|---|---|---|---|---|
| R0 | done | regulations-service, frontend helper | 2.1–2.3, 5.1 | — |
| R1 | contract-owner | user.proto (user, hotel, auth) | 3.5 (proto), 3.9 | — |
| R2 | backend-impl (Opus) | user-service | 1.2, 3.1–3.8 | R1 |
| R3 | backend-impl | hotel-service | 4.1–4.6 | R1 |
| R4 | frontend-impl | checkinn-frontend | 5.2–5.4 | R0 |
| R5 | backend-impl + smoke-runner | docker README, smoke script | 6.1–6.3 | R2, R3 |
| T1 | contract-owner | loyalty order correlation DTOs, order REST contract, order email events, frontend `types/` | 1.2 (contract), 10.1 | R1 (one contract-owner at a time) |
| T2 | backend-impl (Opus) | booking-service | 1.1 (copy), 2.1–2.4 | — |
| T3 | backend-impl (Opus) | order-service (new), api-gateway | 1.1 (copy), 1.3, 3.1–3.3 | — |
| T4 | backend-impl (Opus) | user-service | 1.2 (impl) | R2, T1 |
| T5 | backend-impl | order-service | 4.1–4.2 | T3, T1 |
| T6 | backend-impl (Opus) | order-service | 4.3, 5.1–5.8, 6.1–6.4, 11.1–11.2 | T3, T1 |
| T7 | backend-impl (Opus) | order-service | 7.1–7.6, 8.1–8.3 | T6, T4 |
| T8 | backend-impl | notification-service, revenue-service | 9.1, 9.2 | T1 |
| T9 | backend-impl | docker, README | 9.3 | T3 |
| T10 | frontend-impl ×2 | checkinn-frontend | 10.2–10.3 / 10.4–10.6 | T1 |
| T11 | smoke-runner | test overlay | 2.5, 11.3, 11.4 | all |

## Order and parallelism

- Wave 1: R1, T2, T3, R4.
- Wave 2: R2 and R3 (after R1); T1 (after R1, one contract-owner at a time).
- Wave 3: T4 (after R2 — both edit user-service loyalty migrations), T5 and T6 (after T3, T1), T8, T9, T10.
- Wave 4: T7, R5; smoke on the `-Test` overlay; regression.

Never in parallel: two items on the same service's Flyway migrations (user-service R2 → T4), the same `.proto`, or two contract-owners.

## Gates for every item

1. Targeted unit tests pass (reported verbatim).
2. Reviewer clears it (correctness vs spec, contract compatibility, JWT-only authority, lock order, idempotency, no secrets/PII in logs).
3. Merge `--no-ff` into `feature/travel-ecosystem`, tick `tasks.md`.
4. After a slice: smoke-runner on the `-Test` overlay only.

## Deploy order

regulations-service → user-service → hotel-service → booking-service → transport/tour (unchanged) → order-service + gateway routes → notification/revenue → frontend. Rewards stay off until an admin sets `REVIEW_REWARD_POINTS`.

## Cross-cutting safety rules applied

- Authority comes only from signed JWTs; service calls use 5-minute service JWTs with `sub`, `role` and `aud` pinned to the callee.
- Every mutation in the saga locks Order → Leg → Payment/Allocation/Refund; booking-service keeps booking → payment; user-service keeps booking → account.
- Every remote side effect carries a deterministic command ID; `UNKNOWN` outcomes are queried, never re-executed.
- Inbound events and callbacks are deduplicated in the same transaction as their effect (inbox table, one-use VNPay transaction numbers).
- Money columns are whole VND (`bigint`), `refunded ≤ net` enforced by a DB check.
