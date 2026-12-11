# Performance Checks

This folder contains lightweight performance scripts that verify quality targets from the architecture documents.

## Login Latency

Target: valid login should complete within 500ms under normal local/test load.

Run after the gateway, auth service, user service, database, and Eureka are running:

```powershell
$env:BASE_URL="http://localhost:8080"
$env:LOGIN_USER="ngocvo2511"
$env:LOGIN_PASSWORD="123123"
$env:VUS="25"
$env:DURATION="1m"
k6 run .\performance\login-latency.k6.js
```

For a small normal-load smoke test:

```powershell
$env:VUS="5"
$env:DURATION="3m"
k6 run .\performance\login-latency.k6.js
```

Record the resulting `http_req_duration` p95 value in the test evidence for the 500ms login latency requirement.

## Booking Hold Concurrency

Target: concurrent attempts to reserve the last available room must not over-allocate inventory.

Prepare a test room type with only one available room for the selected date range, then run:

```powershell
$env:BASE_URL="http://localhost:8080"
$env:HOTEL_ID="c1d2e3f4-a5b6-7890-cdef-111111111111"
$env:ROOM_TYPE_ID="d1e2f3a4-b5c6-7890-defa-111111111111"
$env:CHECK_IN_DATE="2026-06-07"
$env:CHECK_OUT_DATE="2026-06-08"
$env:ATTEMPTS="10"
$env:EXPECTED_SUCCESSES="1"
k6 run .\performance\booking-hold-concurrency.k6.js
```

The `successful_bookings` counter must stay at or below `EXPECTED_SUCCESSES`. Set `AUTH_TOKEN` (one guest) or
`AUTH_TOKENS` (comma-separated, one per VU) to a customer JWT signed with the environment's `SECRET_KEY`; the script has
no built-in token. `409` (sold out) and `429` `INVENTORY_BUSY` are expected answers; `server_errors` must stay at 0.

### Hot room type burst (booking-resilience, 11/12/2026)

`BURST=true` starts every attempt at once against one room type. On the Test overlay run
`python -X utf8 docker/booking-hold-burst.py`: it creates a synthetic room type with 3 rooms, sends 50 simultaneous
bookings through the gateway with `grafana/k6`, samples booking-service Hikari metrics, repeats with
`HOLD_ADMISSION_ENABLED=false`, then restores the defaults and removes the fixtures.

Results on 11/12/2026 (Test overlay, booking-service Hikari pool of 4, `HOLD_ADMISSION_WAIT=2s`):

| Lock | Created | 409 | 429 | 5xx | p95 | max | Hikari active (max) | Hikari pending (max) | held/booked after |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| on | 3 | 15 | 32 | 0 | 3.7 s | 3.8 s | 1 | 0 | 3 / 0 |
| off | 3 | 47 | 0 | 0 | 11.9 s | 12.1 s | 4 | 48 | 3 / 0 |

Both runs keep `successful_bookings ≤ EXPECTED_SUCCESSES` and never over-book: hotel-service row locks already decide
inventory. Without the lock all 50 requests wait for the 4 database connections at once (48 pending), and the slowest
answer takes 12 s. With the lock, one request per room type works at a time, the pool never queues, and requests that
cannot get the lock within 2 s get `429 INVENTORY_BUSY` with `Retry-After: 1` instead of waiting. The 409/429 split
varies between runs (the `docker/booking-resilience-smoke.py` burst saw between 1 and 20 conflicts).
