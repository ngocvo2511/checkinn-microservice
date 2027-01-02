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

## Mixed load with 50, 100 and 200 users, and 100 requests for one room

Both runners work on the Test overlay only and refuse to start when port 8080 belongs to another stack. They need the
stack lease, the `grafana/k6` image and the catalog of `docker/hotel-seed.py`. Run them from the backend root, one at a
time, with nothing else heavy on the machine:

```powershell
.\docker\stack.ps1 -Test -Action Up -Scope App
python -X utf8 docker/load-test.py --users 5 --warmup 5 --duration 20            # checks the setup only
python -X utf8 docker/load-test.py --repeat 3                                    # 50, 100, 200 users: about 45 minutes
python -X utf8 docker/booking-hold-burst.py --attempts 100 --free-rooms 1 --lock on --repeat 3
```

| Scenario | Target |
| --- | --- |
| 50 users | recorded only |
| 100 users | at least 50 requests/s, p95 ≤ 1 s, p99 ≤ 2 s, technical errors ≤ 1% |
| 200 users | recorded only |
| 100 requests for 1 room | exactly 1 booking, p95 ≤ 2 s |

**Mixed load** (`mixed-load.k6.js`). Each virtual user has its own account and repeats: search with dates → hotel detail
→ reviews (half of the journeys) → availability (60%) → booking (20%) → pay at hotel. It waits 0.5–1.5 s between steps.
The first 30 s warm the JVMs and are not measured. Creating a booking also places the inventory hold, so holding and
booking are one request. VNPay is not called, and text search (`q=`) is not part of the mix.

- The number of users is fixed, so slower answers also lower the request rate. Compare runs only with the same think time.
- Bookings go to 40 synthetic room types with 1,000 rooms each: this measures load, and the burst measures contention.
- A booking answered 409 or 429 is a refusal and is counted separately. Timeouts, 5xx and any other 4xx are technical errors.

**Burst** (`booking-hold-concurrency.k6.js`). All requests start together, one account each. One unmeasured burst runs
first (`--no-warmup` skips it; the 11/12/2026 results above had none). A request can wait `HOLD_ADMISSION_WAIT` (2 s) for
the lock before it gets 429, so p95 ≤ 2 s is hard to reach with the default. To try another value, set it in the shell
and recreate the service: `$env:HOLD_ADMISSION_WAIT="1s"`, then
`.\docker\stack.ps1 -Test -Action Up -Scope App -Service booking-service`. The runner prints the value in use.

**Check against the databases.** After every run the active bookings of each room and night are compared with the room
capacity and with hotel-service's `held + booked`. `overbooked_room_nights` and `bookings_without_inventory` must be 0,
otherwise the exit code is 1. A missed speed target is only reported. The fixtures are then removed.

`load-test.py` writes every run with latency per endpoint, container limits, pool sizes, peak CPU and pool use to
`performance/results/load-<time>.json`. Copy the burst output by hand.

### Comparing configurations

Change one thing at a time and compare it with a run of the same day, because other work on the machine moves the numbers.
Three shell variables change only the Test overlay: `TEST_HOTEL_CPUS` (default 1), `TEST_HOTEL_DB_POOL` and
`TEST_BOOKING_DB_POOL` (default 4). After recreating a service, wait about 90 s and run one burst that is not used: until
booking-service has discovered hotel-service through Eureka it answers 503.
Both runners record the image, CPU limit and pool size that the containers really run with.

`TEST_HOTEL_INSTANCES` and `TEST_BOOKING_INSTANCES` (default 1) start several instances of the two services. CPU limit and pool
size are per instance. The runners add the instances up, and list HTTP requests and CPU seconds of each one under `instances`
(`booking_instances` in the burst):

```powershell
$env:TEST_HOTEL_INSTANCES="3"; $env:TEST_BOOKING_INSTANCES="3"
.\docker\stack.ps1 -Test -Action Up -Scope App -Service hotel-service,booking-service
```

| Step | Setting | Question | Measure |
| --- | --- | --- | --- |
| A | defaults, booking image without stack traces for 409 | does the logging slow the burst down? | burst, load |
| B | `TEST_HOTEL_CPUS=2` | is hotel-service CPU the limit? | load |
| C | `TEST_HOTEL_CPUS=2`, `TEST_HOTEL_DB_POOL=10` | is the pool the next limit? | load |
| D | the better of B and C, `HOLD_ADMISSION_WAIT=1s` | does a shorter wait reach p95 ≤ 2 s? | burst |
| E | the better of B and C, `TEST_BOOKING_DB_POOL=10` | is booking-service's own pool the next limit? | load |

```powershell
.\docker\stack.ps1 -Test -Action Up -Scope App                                    # A
python -X utf8 docker/booking-hold-burst.py --attempts 100 --free-rooms 1 --lock on --repeat 3
python -X utf8 docker/load-test.py --users 100 --repeat 3 --duration 120 --cooldown 15
$env:TEST_HOTEL_CPUS="2"                                                          # B, then C with TEST_HOTEL_DB_POOL="10"
.\docker\stack.ps1 -Test -Action Up -Scope App -Service hotel-service
python -X utf8 docker/load-test.py --users 100 --repeat 3 --duration 120 --cooldown 15
```

Afterwards remove the variables and run `Up` for both services again to return to the defaults.

### Results on 29/12/2026

Commit `842e1027`, Test overlay, 16-thread host with 15 GB of memory shared with other containers. Every Java service is
limited to 1 CPU, connection pools hold 4, `HOLD_ADMISSION_WAIT=2s`, 159 public hotels and 1,312 reviews. Only the
services on the booking path were running. Commands: `load-test.py --repeat 3 --duration 120 --cooldown 15` and the burst
command above. Raw data: `results/load-20261229-212145.json`.

Mixed load, 30 s warm-up and 120 s measured, range over 3 runs:

| Users | Requests/s | p95 | p99 | Technical errors | Bookings per run | Over-booked | Target |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 50 | 23.5–27.4 | 3.0–4.2 s | 4.5–6.1 s | 0% | 180–226 | 0 | recorded only |
| 100 | 29.9–30.2 | 10.0 s | 17.6–19.4 s | 3.2–3.9% | 109–126 | 0 | all four missed |
| 200 | 30.9–31.4 | 6.7–6.9 s | 7.2–10.0 s | 6.0–6.7% | 0–1 | 0 | recorded only |

100 requests for 1 room, lock on, 3 runs:

| Created | 409 | 429 | 5xx | p95 | p99 | Over-booked | Target |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1, 1, 1 | 34–46 | 53–65 | 0 | 5.7, 6.9, 6.6 s | 5.8–6.9 s | 0 | one booking: met; p95 ≤ 2 s: missed |

- **Throughput stops at about 30 requests/s because hotel-service uses its whole CPU.** It ran at 100% of its 1 CPU at every
  level and was throttled in 81% of scheduler periods, while the gateway stayed below 40%. Up to 171 requests waited for its
  4 connections. Whether more CPU, a larger pool or cheaper queries helps most has not been tested.
- **At 200 users almost nobody can book.** Calls to hotel-service time out and booking-service refuses bookings quickly, which
  is also why p95 is lower than at 100 users: the slow bookings and payments no longer happen.
- **In the burst, waiting for the lock explains only 2 s.** Most requests needed 3–4 s to reach the booking controller while
  booking-service used about 6 s of CPU per 100 requests. It writes a full stack trace for every ordinary 409, about 90% of
  its log lines. How much of the CPU that costs has not been measured. The stack trace was removed on 30/12/2026, after
  these runs.

### Results on 30/12/2026: one change at a time

Same machine, data and commands as on 29/12/2026, 3 runs per row, 120 s measured per load run. booking-service was rebuilt
from the working tree on top of `842e1027`, and the only code change is that a 409 no longer logs a stack trace. Raw data:
`results/load-20261230-*.json` and `results/burst-20261230.json`.

100 users:

| Step | hotel CPU | hotel pool | booking pool | Requests/s | p95 | p99 | Technical errors | Bookings per run | Targets met |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| A | 1 | 4 | 4 | 28.3–29.3 | 10.0 s | 17.1–19.1 s | 3.6–4.3% | 91–127 | none |
| B | 2 | 4 | 4 | 60.1–62.0 | 3.6–4.0 s | 5.4–5.6 s | 0% | 468–510 | requests/s, errors |
| C | 2 | 10 | 4 | 45.7–47.3 | 4.1–6.1 s | 7.8–10.4 s | ≤ 0.07% | 303–335 | errors |
| E | 2 | 4 | 10 | 59.7–60.3 | 1.9–2.0 s | 2.7–2.8 s | 0% | 457–490 | requests/s, errors |

100 requests for 1 room, lock on:

| Step | hotel CPU | Lock wait | Created | 409 | 429 | 5xx | p95 of each run | booking CPU per 100 requests |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| A | 1 | 2 s | 1, 1, 1 | 41–45 | 54–58 | 0 | 6.2, 6.2, 5.1 s | 5.5 s |
| B | 2 | 2 s | 1, 1, 1 | 40–43 | 56–59 | 0 | 6.1, 6.3, 4.2 s | 5.2 s |
| D | 2 | 1 s | 1, 1, 1 | 19–22 | 77–80 | 0 | 4.5, 5.8, 3.0 s | 4.7 s |

No run over-booked a room, lost inventory or left fixtures behind. **The p95 and p99 targets are still missed in both
scenarios.**

- **hotel-service CPU was the main limit.** A second CPU doubled the throughput and removed the technical errors. It still
  used both CPUs fully, so cheaper queries in hotel-service are the next thing to look at.
- **More hotel connections made it slower.** C is worse than B in every run, probably because more queries compete for the
  same two CPUs.
- **booking-service's own pool was the second limit.** With 4 connections and 1 hotel CPU, bookings waited the full 10 s for a
  connection and then failed: that is the 10.0 s p95 and most of the 5xx, also in the results of 29/12/2026. Ten connections
  halved p95 (B to E), while searches became slower (p50 from about 0.44 s to 0.74 s). In E, bookings (p95 3.4–3.5 s) and
  payments (2.2–2.4 s) are slowest; reads have a p95 of 0.9–1.0 s.
- **A shorter lock wait helps the burst but is not enough.** It turns 409 into 429 sooner. Runs of one step differ by up to
  3 s and the last is always the fastest, so the JVM is still warming up and only large differences count.
- **Removing the 409 stack traces shows no clear speed gain.** p95 was 5.7–6.9 s before and 5.1–6.2 s after, on different
  days. It does keep the log readable: no stack trace lines in 86 refused bookings.
- The first burst of the day is not counted: it started 24 s after booking-service and got 503 because hotel-service was
  not discovered yet.

Not tested on 30/12/2026: 50 and 200 users with 2 CPUs, more CPU for booking-service, cheaper hotel-service queries (see the
next section), and a pool of 10 for booking-service in the burst.

### Results on 01/01/2027: cheaper queries in hotel-service

What changed, on top of `842e1027`:

- SQL statements are no longer printed in hotel-service and user-service. Set `JPA_SHOW_SQL=true` to print them again.
- The query that checks the approval of many rooms, and the one that reads amenity codes, take one array parameter, so
  PostgreSQL reuses the plan. The approval query went from 4.7 ms plus 3.5 ms of planning to 0.35 ms for 65 rooms.
- A search no longer reads its rooms and hotels again to compute availability. Approval is still read on every request.
- hotel-service keeps guest display names for 1 minute instead of calling user-service 10 times per review page. A changed
  name can therefore appear up to 1 minute late. Feedback of a signed-in guest is read once per page.

CPU per request, warm services, 4 parallel clients, 200 requests per endpoint:

| Endpoint | hotel-service | PostgreSQL | user-service | Average latency |
| --- | --- | --- | --- | --- |
| Search | 73 → 54–58 ms | 27 → 13–14 ms | – | 310 → 226–241 ms |
| Reviews | 21 → 7 ms | 5.9 → 1.1 ms | 67 → 0 ms | 282 → 36 ms |
| Availability | 11 → 8 ms | 2.5 → 1.9 ms | – | 54 → 40 ms |
| Hotel detail | 14 → 15 ms | 4.1 → 4.4 ms | – | 65 → 66–69 ms |

65 saved responses of these four endpoints are identical before and after, apart from `checkedAt`. For search, the gain in
hotel-service comes from no longer printing SQL; removing the repeated reads made no difference that could be measured.

100 users, 120 s per run, every run listed in the order in which it was measured:

| Step | Code | Requests/s | p95 | p99 | Technical errors | Targets met |
| --- | --- | --- | --- | --- | --- | --- |
| A | new | 32.9, 33.3, 32.9 | 10.0 s | 18.7–19.5 s | 2.9–3.4% | none |
| E | new | 59.4, 55.5, 54.0 | 1.9, 2.3, 2.5 s | 3.2, 3.4, 3.8 s | 0% | requests/s, errors |
| E | old | 52.3, 37.4, 37.2 | 2.9, 5.6, 5.9 s | 4.1, 7.0, 7.3 s | 0% | errors; requests/s in 1 of 3 |
| E | new, final build | 42.6, invalid, 63.0 | 4.4, –, 1.7 s | 5.9, –, 2.5 s | 0% | errors; requests/s in 1 of 2 |

100 requests for 1 room, lock on, always exactly 1 booking: p95 was 6.6, 6.8, 5.1 s (A, new), 5.0, 6.2, 6.5 s (E, new) and
6.1, 7.1, 5.1 s (E, old). Raw data: `results/load-20270101-*.json` and `results/burst-20270101.json`.

- **The p95 and p99 targets are still missed, and the burst did not get faster.** The burst hardly uses the queries that
  changed.
- **The load runs do not prove a higher throughput.** The new code was faster than the old code of the same day on average,
  but the same code gave 42.6 and 63.0 requests/s, and the old code reached 60 on 30/12/2026. The machine varies more than
  the change does. The CPU per request above is the reliable result.
- **One run is invalid.** The second run of the last row contains requests of 12.7 hours, so the machine probably slept during
  it. At the end 100 of its 172 bookings had no inventory and background work was still open. Expired holds would explain
  that, but it was not investigated. It over-booked nothing and its fixtures were removed.
- **What is left in a search is about 12 queries that load entities**, none above 7% of the CPU. Going further means reading
  only the needed columns, or returning less than 190 KB per page. The full JIT compiler (without `TieredStopAtLevel=1`)
  did not help within the same warm-up.

Tests: hotel-service 703 run, 0 failed, 72 skipped; user-service 248 run, 0 failed, 7 skipped. The PostgreSQL acceptance
tests are among the skipped ones. The new approval query was compared with the old one on a copy of 396 rooms, 13 kinds of
broken approval included, and returned the same rooms.

To compare code versions again, alternate old and new after every run and keep the machine awake.

### Results on 01/01/2027: 1, 2 and 3 instances

hotel-service and booking-service were scaled together; every other service and PostgreSQL stayed at one instance. Each
instance has the default limits (1 CPU, pool of 4). Same code and images for all rows: the final build of the previous section.
The order was 1, 2, 3, 3, 2, 1, so that a slow change of the machine does not favour one row. Each row has 4 load runs (100
users, 60 s warm-up, 120 s measured) and 6 bursts. Raw data: `results/load-20270101-17*.json`, `-180638.json` and
`results/burst-20270101-scale.json`.

100 users:

| Instances of each | Requests/s (average) | p95 | p99 | Technical errors | Bookings per run, warm-up included | Over-booked | Targets met |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 33.3–34.3 (33.8) | 10.0–10.3 s | 18.9–19.2 s | 2.4–3.5% | 172–196 | 0 | none |
| 2 | 58.7–62.4 (60.8) | 2.3–2.6 s | 3.5–4.1 s | 0% | 535–641 | 0 | requests/s, errors |
| 3 | 85.4–90.3 (88.7) | 0.89–1.07 s | 1.2–1.4 s | 0% | 842–928 | 0 | all four in 3 of 4 runs; p95 was 1,065 ms in the other |

100 requests for 1 room, lock on, `HOLD_ADMISSION_WAIT=2s`:

| Instances of each | Created | 409 | 429 | 5xx | p95 of each run | Average p95 | Target p95 ≤ 2 s |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | always 1 | 48–59 | 40–51 | 0 | 3.9, 5.9, 6.5, 5.0, 6.6, 6.4 s | 5.7 s | missed |
| 2 | always 1 | 46–61 | 38–53 | 0 | 3.9, 4.2, 3.9, 3.6, 3.7, 3.6 s | 3.8 s | missed |
| 3 | always 1 | 46–57 | 42–53 | 0 | 3.3, 3.5, 2.6, 2.6, 3.5, 3.6 s | 3.2 s | missed |

- **Scaling out carries more load.** Two instances gave 1.8 times and three gave 2.6 times the throughput of one. The ranges
  do not overlap, so this is larger than the variation of the machine.
- **Three instances are just enough for 100 users.** The worst p95 is over the limit by 65 ms, so there is no reserve.
- **Instances share the work evenly and do not over-book.** Under load, requests per instance differ by less than 1%. One room was
  sold once in every burst although different instances handled the requests: the admission lock is in Redis and the
  inventory is decided by row locks in PostgreSQL.
- **The burst gains less, and the third instance adds little.** More instances shorten the work before and after the lock, but
  requests for one room still pass it one after another, and a request may wait 2 s for it before it gets 429.
- **At 100 users three instances are already close to their limit.** The run with 200 users below gives the same throughput.
- **hotel-service is still the service that is full.** With three instances its containers used 74–92% of their CPU on
  average, the gateway peaked at 71–76% of its one CPU, and PostgreSQL at 90–111% of one CPU (it has no limit).
- **Three holds had no booking in one run** (three instances, `load-20270101-173807.json`). booking-service gave up on a hold
  call after its 5 s read timeout during the warm-up, while hotel-service still completed the hold. Two of the three are in the
  log of the first instance; the logs of the other instances are gone. Such a hold blocks a room until it expires, but cannot
  cause over-booking.

What this does not show: CPU and connections grew together (three instances also have 12 connections per service), and both
services were scaled together, so the share of each is unknown. All instances ran on one machine, which tests neither the
network between machines nor the loss of an instance.

#### Three instances: 200 users, and a lock wait of 1 s

Measured later on the same day with the same images. Order: 3 bursts with a wait of 1 s, 3 load runs with 200 users and 3
bursts with the default of 2 s, then again 3 bursts with 1 s. Before each series of bursts the services were warmed with load.
Raw data: `results/load-20270101-182958.json` and `results/burst-20270101-scale-wait.json`. The files
`load-20270101-182528.json` and `-184401.json` are only the warm-up with 100 users.

200 users, 60 s warm-up and 120 s measured, recorded only. The row with 1 instance is from 29/12/2026, before the queries were
optimised and with a 30 s warm-up:

| Instances of each | Requests/s | p95 | p99 | Technical errors | Bookings per run, warm-up included | Over-booked |
| --- | --- | --- | --- | --- | --- | --- |
| 1 (29/12/2026) | 30.9–31.4 | 6.7–6.9 s | 7.2–10.0 s | 6.0–6.7% | 0–1 | 0 |
| 3 | 86.8, 86.9, 88.0 | 5.7–6.5 s | 10.1–11.5 s | 0.04–0.12% | 568–605 | 0 |

100 requests for 1 room, three instances:

| Lock wait | Created | 409 | 429 | 5xx | p95 of each run | Average p95 | Target p95 ≤ 2 s |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2 s | 1, 1, 1 | 57–60 | 39–42 | 0 | 2.80, 3.36, 3.65 s | 3.3 s | missed |
| 1 s | always 1 (6 runs) | 23–28 | 71–76 | 0 | 2.15, 2.63, 2.00, 2.21, 2.19, 2.69 s | 2.3 s | missed, the best run by 4 ms |

- **Three instances stop at about 88 requests/s.** Twice as many users gave the same throughput as 100 users and only longer
  waits, so this setup is suited to about 100 users of this scenario.
- **hotel-service is the limit again.** Its containers used 79–101% of their CPU on average, all 12 connections were in use and
  up to 103 requests waited for one. The gateway peaked at 74–87% of its CPU, so it would probably be the next limit.
- **With 200 users the system stays usable but slow.** Guests can book, which was impossible with one instance, and almost no
  request fails. Bookings (p95 9.4–11.3 s) and payments (12.4–16.3 s) are slow; reads have a p95 of 2.6–3.0 s.
- **A wait of 1 s cuts the burst p95 by about 1 s, but the target is still missed.** The cost is that about 73 instead of 41
  guests get "busy, try again" (429) instead of a definite "sold out" (409). The default stays at 2 s.
- One hold had no booking in the third run with 200 users. Its cause was not looked up.

### Results on 02/01/2027: a shared sold-out answer

Until now, 99 guests queued for the lock of a room that was already sold. booking-service now keeps hotel-service's "not enough
rooms" answer in Redis for 1 second (`HOLD_ADMISSION_SOLD_OUT_TTL`) for the same room type, dates and number of rooms. Guests in
line and new guests get 409 at once. hotel-service still decides every sale.

Measured in the night of 01–02/01/2027 on top of the optimised build, default limits, `HOLD_ADMISSION_WAIT=2s`. The old
code and the two first variants were measured in turn and again in reverse order. The final code was measured about one hour
later, in the order 3, 1, 1, 3 instances, without old code in between. Every block starts with a warm-up load and one burst that
is not counted. Raw data: `results/burst-20270102-lock.json`.

100 requests for 1 room, always exactly 1 booking and no over-booking:

| Instances of each | Code | Runs | 409 | 429 | p95 | Average p95 | Runs with p95 ≤ 2 s |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | old | 6 | 39–49 | 50–60 | 6.1–7.2 s | 6.5 s | 0 |
| 1 | final | 6 | 96–99 | 0–3 | 3.5–5.5 s | 4.4 s | 0 |
| 3 | old | 9 | 27–54 | 45–72 | 2.7–3.9 s | 3.3 s | 0 |
| 3 | final | 6 | 99 | 0 | 1.49–2.05 s | 1.8 s | 4 (the others 2,004 and 2,049 ms) |

- **The sold-out answer is what helps.** With three instances 98 of 100 requests are answered from it and only 2 take the lock;
  none ran without the lock. The burst runner now prints these numbers as `admission`.
- **The p95 target is reached with three instances in most runs, without reserve.** With one instance it is still missed: the
  service needs about 4.8 s of CPU for 100 requests.
- **Guests get a clear answer.** "Sold out" replaces "busy, try again" for almost everyone.
- **The price:** a room freed by a cancellation can look sold out for up to 1 second. Two live checks sold it again after 0.7 and 0.9 s. A
  retry with the idempotency key of an existing booking still gets that booking.
- **The mixed load was not measured again.** The change is not expected to raise the 88 requests/s, because hotel-service limits
  them, but the results with 50, 100 and 200 users above are from before this change.

**Tried and dropped: reading the catalog before queueing.** Each turn in line gets shorter, but every request of a burst then
reads the catalog. Both variants were measured with the first version of the sold-out answer, which used two Redis calls:

| Instances of each | Code | p95 for 1 room (average) | Bookings from 100 requests for 100 rooms (average) |
| --- | --- | --- | --- |
| 1 | old | 6.5 s | 37 |
| 1 | sold-out answer | 4.4 s | 37 |
| 1 | sold-out answer and early catalog read | 4.9 s | 51 |
| 3 | old | 3.3 s | 34 |
| 3 | sold-out answer | 1.7 s | 54 |
| 3 | sold-out answer and early catalog read | 2.1 s | 49 |

It only helped with one instance and many free rooms. The sold-out answer cannot apply when 100 rooms are free, so the difference
between 34 and 54 shows how much that column varies by itself.

**Known problem, older than this change: the first burst after a start can run without the lock.** Redis calls of a cold service
take longer than 200 ms, the `hold-admission-store` breaker opens, and the lock key of the first request stays until its lease of
10 s ends. `booking-resilience-smoke.py --skip-outage` then fails with "no admission lock key outlives the burst". It happened in 3
of 5 cold starts with the old code and in 3 of 5 with the final code. Exactly the free rooms were sold every time. Not fixed here.

Each cold start sent 50 requests for 3 rooms to one instance, old and final code in turn. In the 6 failed starts, 1 request took
the lock and 49 ran without it. In the others no request did: old code 18 and 6 took the lock and 32 and 44 got 429; final code 4
took the lock and 46 got the sold-out answer, twice. The raw log of this check was not kept.

Tests: booking-service 549 run, 0 failed, 4 skipped, the tests against a real Redis included; booking security smoke 20 of 20
with one instance. The same smoke stops with an error while three instances run; the reason was not looked up.
