# Docker local development

## Current entry point: two environments

From `checkinn`:

```powershell
# Main app: hosted Supabase databases, configuration in docker/.env.
.\docker\stack.ps1 -Environment Supabase -Action Validate
.\docker\stack.ps1 -Environment Supabase -Action Up
.\docker\stack.ps1 -Environment Supabase -Action Status
.\docker\stack.ps1 -Environment Supabase -Action Down

# Tests: local PostgreSQL container, independent docker/.env.test.
.\docker\stack.ps1 -Environment Test -Action Validate
.\docker\stack.ps1 -Environment Test -Action Build
.\docker\stack.ps1 -Environment Test -Action Up
```

`Build` rebuilds source; `Up` starts existing images. Both modes use the same
`docker-compose.yml`; Supabase adds `docker-compose.supabase.yml` and reads `docker/.env`
(project `checkinn`), Test adds `docker-compose.test.yml` and reads `docker/.env.test`
(project `checkinn-test`). Stop one mode before
starting the other (ports 3000/8080/8761 overlap). Existing test volumes and
passwords are retained; no reset, clone, schema conversion or migration occurs
merely by selecting a mode. Check schema/source compatibility before rebuilding
against a historical local test clone. Test runtime was configuration-validated
during consolidation, not started against that retained clone.

### Supabase mode (simplified 14/12/2026)

The guarded runner (`tools/supabase-runner`, private `.local/batch6b` state, approval/pin files,
`SupabaseDevEnvironmentGuard`, profile `supabase-dev`) was removed on 14/12/2026. Supabase mode is
now plain Compose with values from `docker/.env` (copy `.env.example`):

- Per owner (`USER`, `HOTEL`, `BOOKING`, `REVENUE`, `REGULATIONS`): `<OWNER>_DB_URL` (session pooler,
  port 5432, `sslmode=require&currentSchema=public`), `<OWNER>_DB_USERNAME`/`_PASSWORD` (app role) and
  `<OWNER>_DB_MIGRATION_USERNAME`/`_PASSWORD` (migrator role, owner of the tables). Optional
  `<OWNER>_DB_POOL_MAX` (default 3; the app roles allow 4 connections, the migrators 2).
- The owner services run profile `canonical` (`ddl-auto: validate`). At startup Flyway applies
  pending files of `src/main/resources/db/canonical` with the migrator role, then Hibernate validates
  with the app role. The existing hosted history (written by the old runner with the same files)
  is reused unchanged.
- **New tables need grants.** The migrator owns what it creates and the app role gets nothing by
  default, so a canonical file that creates a table or sequence ends with the grants the service needs,
  for example `GRANT SELECT, INSERT, UPDATE ON TABLE public.x TO checkinn_hotel_app;` and
  `GRANT USAGE ON SEQUENCE public.x_id_seq TO checkinn_hotel_app;`. Test connects as the owner, so
  these grants are harmless there only if the role exists; guard them with
  `DO $$ BEGIN IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='checkinn_hotel_app') THEN ... END IF; END $$;`.
- Redis, RabbitMQ and Mailpit run locally (Mailpit UI http://localhost:8025; no real mail is sent).
  Media uses `SUPABASE_URL`/`SUPABASE_SERVICE_ROLE_KEY` directly; VNPay uses the `VNPAY_*` values.
- `place`, `travel-social`, `transport`, `tour` and `order` have no hosted project by default:
  `stack.ps1` leaves a service out of Build/Up unless its `<NAME>_DB_URL` is set in `docker/.env`.

### Chat agent `ai-agent-service` in both modes (phase 6A, 10/12/2026)

Both modes start `ai-agent-service` (Compose profile `app`). It has no
database, no gRPC, no Eureka client and **no host port**: clients reach it only through the Gateway route
`/api/agent/conversations` (`AGENT_SERVICE_URI=http://ai-agent-service:8092`; Gateway filters, 45 s route timeout
and the discovery-locator exclusion are unchanged). Its READ calls go back through `http://api-gateway:8080`.

| Variable (shell, optional) | Default in Docker | Meaning |
| --- | --- | --- |
| `AGENT_NLU` | `HYBRID` (user decision 09/12/2026) | `DETERMINISTIC` = regex only: it needs no `GEMINI_API_KEY` and never calls the model. `HYBRID` without a key falls back to regex. `application.yml` default stays `DETERMINISTIC`. |
| `CHECKINN_HYBRID_V4_ENABLED` | `true` in Docker dev | v4-r2 extraction; effective only when `AGENT_NLU=HYBRID`. Application default stays false. |
| `CHECKINN_AGENT_BOOKING_CREATE_ENABLED` | `false` (Test: `true`) | Booking from a confirmation card in the chat. Needs `CHECKINN_AGENT_WRITE_ENABLED=true` and a frontend that has the card. |
| `AGENT_CONVERSATION_STORE` | `REDIS` | Conversations survive an agent restart. `IN_MEMORY` also accepted; any other value stops startup. |
| `AGENT_GEMINI_RPD_LIMIT` | `500` | Requests per Pacific day per key/model, counted in volume `ai-agent-rpd` (`/app/.local`). |
| `GEMINI_API_KEY` + 5 `AGENT_GEMINI_*` attestations | empty / `NOT_VERIFIED` | **Shell environment only.** |

- The key and the five attestations (`AGENT_GEMINI_MODEL_VERIFICATION`,
  `AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION`, `AGENT_GEMINI_DATA_TERMS_VERIFICATION`,
  `AGENT_GEMINI_QUOTA_BILLING_VERIFICATION`, `AGENT_GEMINI_TRANSPORT_ACCEPTANCE`) are never written to a file:
  `stack.ps1` refuses them in `docker/.env` and `docker/.env.test`. Without them the agent starts
  **DETERMINISTIC** with one WARN (`AGENT_NLU=HYBRID nhưng không dùng được Gemini`). See
  `ai-agent-service/README.md` → "Chạy trong Docker" for enabling HYBRID.
- On Linux or macOS, `bash docker/with-gemini.sh` asks for the key without showing it, asks for the five attestations, and opens a
  shell that has them until `exit` (with a command after it, it runs only that command). Start the agent from that shell. The key
  is read when the container is created, so a running agent has to be recreated. `docker inspect` shows a container's
  environment, including the key.
- Do not run `docker compose ... config` without `--quiet` while the key is set: it prints resolved values.
- Smoke (running stack; prints case results only, never tokens or bodies):

  ```powershell
  python docker/agent-smoke.py                              # Test stack (project checkinn-test)
  python docker/agent-smoke.py --project checkinn            # Supabase stack
  ```

  It checks the Gateway → agent route (401 envelope with `retryable=false`) and that the agent has no host port.
  With `AGENT_SMOKE_LOGIN` / `AGENT_SMOKE_PASSWORD` set in the shell to an **existing** account of that stack it also
  creates a conversation, sends one regex-complete sentence (no Gemini request) and restarts only the agent container
  to check the conversation is still there (Redis store). It never creates accounts. `--fixture <file>` reads the
  account from a private JSON file (`email`, `password`) instead, in-process, without printing it.
  `python docker/agent-hybrid-smoke.py --fixture <file>` (agent started with the Gemini key and the five attestations in
  the shell) sends five synthetic sentences that go to the model, one Gemini request each, in new conversations, and
  confirms the proposals of scenario E through `/confirmations`. It prints only statuses, applied criteria, proposals,
  result counts and latency.
- To run the agent on the host instead, use `ai-agent-service/run-hybrid-dev.ps1` (the Gateway default
  `AGENT_SERVICE_URI` is `http://127.0.0.1:8092`).

### Test environment on the canonical schema (21/11/2026)

Supersedes the clone-based Test setup below for daily work. The Test overlay now mounts
`checkinn-test_postgres-test-canonical-data`. The five owner services (user, hotel, booking,
revenue, regulations) run profile `canonical`, with Hibernate `validate` and no application
Flyway. The pre-UUID clone volume `checkinn-test_postgres-test-data` is retained but no longer
mounted, so do not point current source at it. Initialize or recheck from the backend root:

```powershell
python -X utf8 docker/init-test-canonical.py [--place-dump <pg_dump -Fc file>]
.\docker\stack.ps1 -Test -Action Up -Scope App
```

The script refuses any volume other than the canonical one. It applies canonical V1 through the
`flyway/flyway:10.22.0` container with the same settings as `CanonicalSmokeMigrate.java`. It only
validates owner databases that already have V1, and refuses non-empty databases that have no V1.
It seeds the reviewed Vietnam catalog (34 provinces, 40 destinations, idempotent) and creates
`checkinn_place`. `checkinn_social` is still created by `social-db-init`. Clone-based smoke scripts
that expect legacy fixtures are not revalidated on this volume.

08/12/2026: `init-test-canonical.py` also seeds one synthetic fixture in `checkinn_hotel` (ids are uuid5 under
`checkinn/test-fixture/`): `Test fixture hotel` (active, APPROVED) with one active room type and its approved
inventory review rows. `order-saga-smoke.py`, `booking-hold-verification-smoke.py`, `booking-events-smoke.py`
and `booking-security-smoke.py` clone or read this hotel and depend on it. Seed an already initialized volume
with `python -X utf8 docker/init-test-canonical.py --fixtures-only`; it is idempotent.

### Hotel text search (25/12/2026)

`GET /api/hotel/hotels/offers/page?q=...` ranks the hotels that pass the normal filters by a description in Vietnamese.
Everything runs inside hotel-service; there is no extra container.

| Parameter | Values |
| --- | --- |
| `q` | 2-300 characters. Destination and hotel name become optional. |
| `mode` | `HYBRID` (default), `SEMANTIC`, `KEYWORD` |
| `rerank` | `true` (default) or `false`, `HYBRID` only |

Set up, from the backend root:

```powershell
python -X utf8 docker/fetch-search-model.py        # once, about 125 MB into docker/search-model
cd docker; ./stack.ps1 -Test -Action Build -Scope App -Service hotel-service
./stack.ps1 -Test -Action Up -Scope App -Service hotel-service
```

- `HOTEL_TEXT_SEARCH_ENABLED` is on in the test overlay and off elsewhere.
- The index is refreshed at startup and every 5 minutes. Administrators read its state with
  `GET /api/hotel/admin/search-index` and force a full run with `POST /api/hotel/admin/search-index/rebuild`.
- 503 `SEARCH_NOT_READY`: flag off, no pgvector, no model or no finished index run. 503 `SEARCH_BUSY`: too many text
  searches at once. Searches without `q` and bookings are not affected.
- Without the model files only `KEYWORD` works.
- `CHECKINN_AGENT_PREFERENCE_SEARCH_ENABLED` lets the chat assistant send wishes such as "yên tĩnh" as `q`. On in the test
  overlay, off elsewhere. Deploy hotel-service before ai-agent-service. Rules and test results:
  `Docs/ai-agent/AI_AGENT_PREFERENCE_SEARCH_V1.md`.

**Database.** `postgres-test` runs `checkinn/postgres-test:18-pgvector`, built from `docker/postgres-test/Dockerfile`: the
same pinned `postgres:18-alpine` with Alpine's pgvector 0.8.1 files added. Do not replace it with a Debian based image such
as `pgvector/pgvector`: its different text sorting would corrupt existing indexes. hotel-service creates schema `search` at
startup from `hotel-service/src/main/resources/db/search`, with its own history table `search.flyway_schema_history`;
`migrate-test-canonical.py` does not touch it. To return to the plain image, first remove schema `search` and extension
`vector` from `checkinn_hotel`.

**Tests.**

```powershell
python -X utf8 docker/text-search-schema-test.py    # throwaway databases, never the test stack
python -X utf8 docker/hotel-text-search-smoke.py    # test stack; hides a hotel and changes a price, then restores both
python -X utf8 docker/search-run.py docker/search-queries-dev.jsonl --repeat 2 --out result.json
```

**Memory** of the hotel-service container (`HOTEL_MEM_LIMIT`, now 896 MB):

| State | Memory |
| --- | --- |
| Before this change | 320-341 MB |
| With model and index, after start | 517-536 MB |
| After three index rebuilds and more than 200 searches | 581 MB |

**Quality** on the 18 development queries and the 11 seeded hotels with real content:

| Variant | MRR | nDCG@5 | Median time |
| --- | --- | --- | --- |
| `KEYWORD` | 0.963 | 0.932 | 53 ms |
| `SEMANTIC` | 0.798 | 0.782 | 81 ms |
| `HYBRID`, no re-ranking | 0.889 | 0.907 | 77 ms |
| `HYBRID` with re-ranking | 0.944 | 0.934 | 112 ms |

These numbers only guided the formula. With 11 hotels one query moves an average by up to 0.06, and most of these queries
share words with the hotel texts, which favours `KEYWORD`. They are not evidence for the thesis comparison. Full precision
instead of int8 changed the re-ranked nDCG@5 from 0.934 to 0.938, so int8 stays.

**Denials** (27/12/2026). "Không có thang máy" used to be the best match for "có thang máy". `NegatedWords` now marks denied
words, so `KEYWORD` and `HYBRID` no longer match them, and re-ranking lowers hotels that deny a wish. Vectors are unchanged:
no rebuild is needed, and `SEMANTIC` alone still mixes up denials. Measured on the 119 seeded hotels, all together and per
city, with labels taken from their amenities, policies and descriptions; `HYBRID` with re-ranking:

| Queries | nDCG@5 before | after | Wrong hotels in the top 5 before | after |
| --- | --- | --- | --- | --- |
| 3 used for tuning (18 runs) | 0.543 | 0.878 | 1.83 | 0.06 |
| 13 held out (78 runs) | 0.543 | 0.848 | 1.77 | 0.15 |
| 6 controls, only the pool query meets denials (34 runs) | 0.844 | 0.850 | 0.12 | 0.06 |

**Supabase runbook** (applied to the hosted hotel project on 27/12/2026; rehearsed by `HostedDatabaseRehearsalTest`, which
`text-search-schema-test.py` runs with separate owner and application roles and a pool of three):

1. In the hotel project, as `postgres` in the SQL editor, with the role names without the `.<project-ref>` suffix that the pooler login needs:

   ```sql
   CREATE SCHEMA IF NOT EXISTS extensions;
   CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA extensions;
   GRANT USAGE ON SCHEMA extensions TO checkinn_hotel_migrator, checkinn_hotel_app;
   ```

2. The migrator must be allowed to create schema `search`: `GRANT CREATE ON DATABASE postgres TO checkinn_hotel_migrator;`. The migration
   grants the table rights to `checkinn_hotel_app`; with another application role name, grant them by hand as listed at the end
   of `V1__text_search.sql`.
3. Keep `HOTEL_DB_URL` on the session pooler (port 5432). Indexing holds an advisory lock for the whole run, which the
   transaction pooler (port 6543) does not keep.
4. Run `docker/fetch-search-model.py`, set `HOTEL_TEXT_SEARCH_ENABLED=true`, then rebuild and restart hotel-service.
5. Read `GET /api/hotel/admin/search-index` until a run has finished, then try one search per `mode`.
6. Only then set `CHECKINN_AGENT_PREFERENCE_SEARCH_ENABLED=true` and `NEXT_PUBLIC_TEXT_SEARCH_ENABLED=true`, and rebuild
   the frontend. The chat extracts wishes only in `HYBRID` mode, so ai-agent-service also needs the Gemini key and the
   five attestations; in `DETERMINISTIC` mode the flag has no effect.

On the hosted database (about 105 ms per round trip, 129 hotels, 3,376 chunks) the first index run took 4 minutes and a
search over all hotels 3-4 seconds in every mode, with `HOTEL_DB_POOL_MAX=3`.

To go back, set the flags to `false`. Schema `search` is derived data and can stay.

### Answers from help articles and hotel content (27/12/2026)

`CHECKINN_AGENT_KNOWLEDGE_ENABLED` lets the chat assistant answer from the help articles and from the published content of the
selected hotel, with its sources. It is on in the test overlay and off elsewhere. It needs `HOTEL_TEXT_SEARCH_ENABLED` on
hotel-service with the model files, and contract v4 (`AGENT_NLU=HYBRID`). When passages cannot be read, the assistant answers as before.

**When it is on, hotel descriptions, amenities, room texts and policies are sent to Gemini.** Guest reviews are not. Sentences that
the safety filter refuses are never sent; they get a help article word for word.

| Gateway path (public) | Result |
| --- | --- |
| `GET /api/hotel/help-articles` | All articles. Works without the model |
| `GET /api/hotel/help-articles/passages?q=` | Up to 3 articles with a score from 0 to 1 |
| `GET /api/hotel/hotels/{id}/passages?q=&roomTypeId=` | Up to 4 passages of one public hotel |

`q` has 2-300 characters. The passage paths return 503 `SEARCH_NOT_READY` or `SEARCH_BUSY` like the text search.

### Canonical schema follow-up migrations (04/12/2026)

Supersedes "canonical is frozen at V1" wherever older sections, the canonical smoke text below or
the Batch 5B/6B reports say so. Each owner's `src/main/resources/db/canonical` (user, hotel, booking,
revenue, regulations) now holds an ordered chain `V1__canonical_schema.sql`, `V2__*.sql` … `V<n>__*.sql`.

- Versions are contiguous integers from 1, one file per version, only `V<n>__<name>.sql` files (no
  `R__`/`U__`, no `V2_1`, no padding). Never edit a file that has been applied anywhere; add `V<n+1>`.
- Every `db/migration` change that affects a table, column, constraint or index validated by the
  canonical profile (`ddl-auto: validate`) gets a matching canonical follow-up file in the same change.
- All tooling now expects the full chain: `CanonicalSmokeMigrate.java` (executed count = file count,
  history exactly V1..Vn, rerun no-op), `Docs/ai-agent/local-backend-runtime-integration-v1/local_cluster.py`
  (applies every file in version order), `migrate-test-canonical.py` and, in Supabase mode, Flyway at startup.

Apply pending files to the Test overlay (`checkinn-test`, volume `checkinn-test_postgres-test-canonical-data`
only; owner databases must already have canonical V1 history; a history that is not a successful V1..Vk
prefix of the folder is refused). It runs Flyway 10.22 `migrate` then `validate` per owner with pending files
and prints what it applied:

```powershell
python -X utf8 docker/migrate-test-canonical.py --dry-run   # list pending files per owner
python -X utf8 docker/migrate-test-canonical.py
.\docker\stack.ps1 -Test -Action Up -Scope App
```

Run `migrate-test-canonical.py` after `docker/init-test-canonical.py` on a fresh volume, and again
whenever a new canonical file arrives. It is the step for databases that already have V1, because it
runs `migrate` before `validate`. `init-test-canonical.py` only validates databases that already have
V1, and that validate-only path fails while follow-up files are pending. Test services connect as the
owning role, so no grants follow on the Test overlay.

Hosted databases (Supabase mode) apply pending files with Flyway when the owner service starts, using the
migrator role from `docker/.env`; see "Supabase mode" above, including the grants a new table needs.

### Canonical disposable Gateway smoke (Batch 9C, 18/11/2026)

The retained `checkinn-test` PostgreSQL volume is a pre-UUID developer clone
(created 27/10) and the Test profile uses `ddl-auto: update`; do not start current
source against it. For Gateway acceptance on the canonical schema use the separate,
test-only harness (own project `checkinn-canonical-smoke`, tmpfs only, loopback
ports 58080/58432/58025, profile `canonical`, Flyway 10.22 applies only V1):

```powershell
python -X utf8 docker/canonical-smoke.py prepare   # refuses existing .local/canonical-smoke state
python -X utf8 docker/canonical-smoke.py package   # overwrites module target/*.jar
python -X utf8 docker/canonical-smoke.py build
python -X utf8 docker/canonical-smoke.py infra
python -X utf8 docker/canonical-smoke.py migrate
python -X utf8 docker/canonical-smoke.py apps
python -X utf8 docker/canonical-smoke.py smoke     # writes Docs/evidence/batch-9c-canonical-smoke/results.json
python -X utf8 docker/canonical-smoke.py down
```

It never reads `docker/.env`/`.env.test`, calls Supabase, Storage or VNPay, or touches
other compose projects. Results: [evidence](../Docs/evidence/batch-9c-canonical-smoke/README.md).

| File/location | Purpose |
| --- | --- |
| `.env` / `.env.example` | Supabase mode: hosted database roles, Storage, VNPay, secrets |
| `.env.test` / `.env.test.example` | Independent local test credentials; no fallback to main .env |
| `docker-compose.yml` | Shared topology of both modes |
| `docker-compose.supabase.yml` | Supabase overlay: hosted URLs/roles, Flyway at startup, local Mailpit |
| `docker-compose.test.yml` | Test overlay; all five SQL URLs fixed to postgres-test |
| `config/reference-data/` | Reviewed real province/destination data |

Legacy `-SupabaseDev` and `-Test` switches remain aliases for older scripts;
new commands use `-Environment`. Supabase is the default.

Service resources retain `application.yml` (base) and `application-canonical.yml`
(canonical schema, Hibernate validate; used by both modes). The five comment-only local profile
files have been removed. Canonical and historical SQL are retained.

OSRM is optional via Compose's `routing` profile and requires separately
provisioned map data. It is not started by a normal application/test command.
The graph lives in the external Docker volume `checkinn-osrm-data`, which
`scripts/osrm/setup_osrm.ps1` (or `.sh`) builds. Use `-ImportExisting` to copy a graph
already prepared in `docker/osrm-data` and `-Refresh` to rebuild from the latest extract.
Start it on the Test network with
`docker compose -p checkinn-test --env-file .env.test -f docker-compose.yml -f docker-compose.test.yml --profile routing up -d --wait osrm-backend`.
The Vietnam MLD graph needs about 3 GB of free page cache in the Docker VM; with less,
cold and even repeated queries exceed place-service's 1.5 s timeout and fall back to estimates.
The container reads the mapped files once at startup to fill that cache (about a minute).
Every JVM service gets `JAVA_TOOL_OPTIONS` from `JVM_OPTS` (default `-Xmx256m`, SerialGC, C1 only);
set `JVM_OPTS` in the env file to override it. On a default WSL2 VM (half of host RAM) the
full App scope still leaves too little cache, so for routing tests stop the services routing
does not use:
`docker compose -p checkinn-test --env-file .env.test -f docker-compose.yml -f docker-compose.test.yml --profile app stop admin-server revenue-service regulations-service media-service travel-social-service booking-service notification-service`.
Each JVM container is also capped by `JVM_CPUS` (default `1.0`) and `JVM_MEM_LIMIT` (default `640m`).
The full App scope (16 JVMs) does not fit a default WSL2 VM on a 12 GB / 4-core host, so
`stack.ps1` controls the load (both modes):
- `-Action Build` builds images `-BuildParallel` at a time (default 2); each Maven build is capped by
  the Dockerfile's `MAVEN_OPTS` (`-Xmx512m`).
- `-Action Up -Scope App|Full` starts eureka/gateway/admin first, then the remaining services
  `-StartBatch` at a time (default 3), waiting for each batch to become healthy.
- `-Service a,b` limits Build/Up/Status/Logs to those services; Compose still starts their
  `depends_on` services. Example: `./stack.ps1 -Test -Action Up -Scope App -Service booking-service,hotel-service,user-service`.
Test Mailpit stays local; test external-provider values are placeholders.
VNPay Sandbox NCB/OTP and real Storage upload/signing passed their provider
follow-ups; see [VNPay acceptance](../Docs/BATCH6B_VNPAY_SANDBOX_ACCEPTANCE_2026-11-17.md).
No production rollout, external IPN or real-refund certification is implied.

The sections below preserve earlier checkpoint-specific commands and evidence.
Use the current entry point above for daily startup. The legacy local clone
tool now requires `--source-env <separate-local-source-file>` and rejects the
main Supabase .env before any Docker/database operation.

Media/private-document HTTP/gRPC contract checkpoint (09/11/2026):
[media-service/README.md](../media-service/README.md). This batch uses isolated
loopback providers and needs no schema/bucket change or live storage credentials.

Latest independent regulation checkpoint, migration and commands:
[regulations-service/README.md](../regulations-service/README.md). Apply its
REGULATIONS-only additive outbox script before deploying that writer. This
checkpoint does not implicitly merge the separate booking/revenue review branch.

Batch 9G options: `CANONICAL_SMOKE_LIVE=1` on `smoke` runs the non-intercepted Playwright suite (`checkinn-frontend/playwright.live.config.ts`, needs Edge and a free port 3000); `CANONICAL_SMOKE_SCALE=2` on **both** `apps` and `smoke` starts two hotel-service and two booking-service replicas and adds the multi-node checks. The stack includes Loki/Promtail (project `monitoring/` configs, Loki on 127.0.0.1:58100) and enables the Sandbox Internal refund mode for the paid-lifecycle check only.

## Sandbox Internal Refund demo (reviewed 2026-11-13)

**DONE — Refund Backend/API Demo Accepted** in [Batch 1.6](../Docs/BATCH1_6_REFUND_FINAL_ACCEPTANCE_2026-11-13.md),
with [service/DB/broker evidence](../Docs/BATCH1_3_REFUND_INTEGRATION_FINALIZATION_2026-11-12.md).
This mode records local demo completion; it never calls VNPay Refund API or
moves real money. Provider refund/query/reconciliation remains unimplemented.
Do not mix internal demo movements into production cash reports.

| Setting | Meaning / current source |
|---|---|
| `refund.internal.enabled` / application env `REFUND_INTERNAL_ENABLED` | Booking producer and Revenue consumer, default **false**; base Compose also defaults false |
| Smoke-only `REFUND_SMOKE_INTERNAL_ENABLED` | Refund overlay maps it to application env on **both** services; overlay fallback is **true**, deliberately different from the base/application default |
| Old `refund.sandbox-internal.enabled`, sandbox profile/pay-URL gates | Historical Batch 1.2 only; superseded by Batch 1.3, not current enablement requirements |

For the base Compose demo, inject `REFUND_INTERNAL_ENABLED=true` into both
Booking and Revenue and recreate those services in the designated isolated
project. For the Refund smoke overlay, explicitly set the process environment
`REFUND_SMOKE_INTERNAL_ENABLED=true` before its existing scoped compose command;
set it to `false` and recreate **both** services for disabled validation. These
are future operator steps, not operations performed in the documentation batch.
A disabled producer denies valid execution 503 without mutation; a disabled
consumer quarantines/reviews internal-mode facts instead of accepting a DEBIT.
Do not disable the consumer while expecting queued internal events to settle.

Before any runner, verify compose project labels, named volume ownership and
DB URLs. Use only disposable resources; no developer/shared DB, clone of user
data, reset of unknown volumes or global prune. The Batch 1.5 runner writes
fixtures and flips flags; it is not a read-only health probe. Retained Batch 1.6
resources ended with both flags false; that is historical evidence, not a fresh
runtime inspection in Batch 1.7. The acceptance image override references the
separately built `checkinn/refund-acceptance-booking:batch1.6` image.

Bootstrap/migration order and exact reproduction: [Batch 1.5 environment](../Docs/BATCH1_5_REFUND_GATEWAY_ACCEPTANCE_2026-11-13.md#b-isolated-environment),
[Batch 1.6 fixtures/cleanup](../Docs/BATCH1_6_REFUND_FINAL_ACCEPTANCE_2026-11-13.md).
Apply prerequisite Booking policy/idempotency/reservation/loyalty/transaction/outbox
SQL, then `booking-vnpay-create-date-v1-20261112.sql`, manual refund, sandbox refund;
Revenue source-version/cash/receipt/gap SQL precedes its sandbox-refund SQL.
These files are not auto-applied merely by being present. Use the existing
runners/reports for full dependencies; do not run this as an ad hoc production
migration checklist. Fresh User bootstrap/JPA update is test-only and does not
certify representative legacy upgrades or production rollout.

`refund-acceptance-smoke.py` covers Gateway barrier concurrency from APPROVED,
auth/invalid states, post-commit response loss/retry, SQL singleton checks and
existing hotel/date-scoped Revenue report net=0. `refund-integration.py` creates
its own disposable PostgreSQL/RabbitMQ and runs opt-in suites; never enable those
destructive test schemas against an existing DB. `refund-disabled-acceptance.py`
requires the smoke services already running with flags false. No passwords or
JWTs belong in reports. Booking creation/cancellation is a **separate** acceptance:
the Refund smoke stack has no Hotel catalog/availability, so that Gateway lifecycle
is BLOCKED there; live VNPay checkout, frontend Refund and full-chain E2E are not
proved by seeded completed payments. No Place service is needed for Refund scope.
## travel-social-service (12/11/2026)

`travel-social-service` (HTTP 8089, no gRPC server) serves community posts under `/api/social/**`.
It joins the `app` profile, so `-Scope App` now builds and starts it.

- **Database.** It owns `checkinn_social`; Flyway creates the schema (`ddl-auto: validate`).
  - Test overlay: the one-shot `social-db-init` container creates the empty database inside
    `postgres-test` if it is missing. Nothing is cloned, because there is no source database.
  - `.env` stack: create the empty database once on the host (`createdb checkinn_social`) and set
    `SOCIAL_DB_*`. `stack.ps1` refuses `Up -Scope App` while `SOCIAL_DB_PASSWORD` is blank.
- **place-service runs in Compose** (`app` profile, port 8087, database `checkinn_place` via
  `PLACE_DB_*`; the test overlay points it at `postgres-test`). travel-social-service waits for it to
  be healthy and reaches it at `PLACE_SERVICE_URL`, default `http://place-service:8087`, and only
  reads from it. To use a place-service running on the host instead, set
  `PLACE_SERVICE_URL=http://host.docker.internal:8087`. When place-service is unreachable, posts
  without a place still work and publishing with a place returns 503.
- **Rate limits** for `/api/social/**` mutations are applied by `api-gateway` in Redis, so the
  gateway now waits for Redis to be healthy. The gateway's discovery locator excludes
  travel-social-service, so `/travel-social-service/**` is not routed and cannot skip the limits.
- **Photos** go through `media-service`, which stores them under `social/` in the public bucket.

Rebuild order when these contracts change: `media-service` and `user-service` first, then
`travel-social-service`, then `api-gateway`.

```powershell
./stack.ps1 -Test -Action Build -Scope App
./stack.ps1 -Test -Action Up -Scope App
python docker/travel-social-smoke.py   # from the backend root; test overlay only
```

The smoke script covers publish, feed, pagination, search, like, comment, report, moderation,
soft delete and the gateway rate limit. It uploads no photos, and it reports the place-review
cases as `SKIP` when place-service is not reachable through the gateway.

**Release and rollback.** The frontend hides every community route and entry point unless it is
built with `NEXT_PUBLIC_COMMUNITY_ENABLED=true` (default `false`, a build argument of the
`frontend` service). To release: deploy the backend first, run the smoke script, then rebuild the
frontend with the flag on. To roll back: rebuild the frontend with the flag off, then remove the
`travel-social-*` routes from `api-gateway` and stop `travel-social-service`. Keep the
`checkinn_social` database; its migrations are additive and nothing else reads it.

## Social verified stays and stay invitations (23/11/2026)

This section extends the travel-social-service section above (change `social-verified-stays`).

- **New contracts, deployed in this order:**
  1. `booking-service`: gRPC `GetCompletedStay`. It accepts only `sub=travel-social-service` with
     role `TRAVEL_SOCIAL_SERVICE` and returns NOT_FOUND unless the booking is `CHECKED_OUT`. The
     `booking.proto` copies in hotel-service and user-service gain the same additive RPC.
  2. `hotel-service`: public `GET /hotels/batch?ids=`, with 1–50 IDs. It returns display fields
     of active `APPROVED` hotels only.
  3. `travel-social-service`: Flyway V3 adds `posts.hotel_id`, `stay_booking_id` and
     `verified_stay`, plus the new `stay_invitations` table. It now needs RabbitMQ and reaches
     hotel-service at `HOTEL_SERVICE_URL` (from `java-env`). It calls booking-service over gRPC
     through Eureka (`discovery:///booking-service`).
  4. Frontend.
- **RabbitMQ.** `social.booking.queue` is bound to `hotel.events` with `booking.status.*` and
  dead-letters to `social.dlx` → `social.events.dlq`. The queue and DLQ are declared both in
  `rabbitmq/definitions.json` and by the service, with identical arguments: a mismatch makes the
  broker refuse the declaration. The queue receives only events published after it exists. Stays
  completed earlier get no invitation, but their owners can still link them to a post from the
  composer.
- **Failure behaviour.**
  - An event that hits a booking-service or hotel-service outage is retried up to 5 times with
    backoff, then dead-lettered.
  - Inspect `social.events.dlq` in the management UI (port 15672). Re-publish messages from there
    after the outage. Replays are safe because invitations are keyed by booking ID.
  - Publishing a post with a linked stay returns 503 `BOOKING_SERVICE_UNAVAILABLE` while
    booking-service is down. Posts without a stay are unaffected.

```powershell
./stack.ps1 -Test -Action Build -Scope App   # rebuilds booking, hotel and travel-social images
./stack.ps1 -Test -Action Up -Scope App
python docker/travel-social-smoke.py         # from the backend root; test overlay only
```

**Rollback.**
- Rebuild the frontend with `NEXT_PUBLIC_COMMUNITY_ENABLED=false`, or deploy the previous
  frontend.
- Deploy the previous travel-social-service image, so nothing consumes the queue any more. Then
  delete `social.booking.queue` in the management UI, so that `hotel.events` stops routing booking
  events to it. revenue-service has its own queue and is not affected.
- V3 data stays.
- The booking RPC and the hotel batch endpoint can stay, because nothing else depends on them.

## Standardization regressions (29/10/2026)

After rebuilding the changed booking/hotel images and starting **only the test
overlay**, run from the backend repository root:

```powershell
python docker/booking-security-smoke.py
python docker/inventory-smoke.py
python docker/catalog-security-smoke.py
python docker/review-security-smoke.py
python docker/review-eligibility-smoke.py
python docker/loyalty-ledger-smoke.py
python docker/loyalty-ledger-audit.py
python docker/loyalty-preview-smoke.py
python docker/points-reservation-smoke.py
python docker/p0-boundary-smoke.py
python docker/hold-concurrency-smoke.py
python docker/cancellation-workflow-smoke.py
```

The booking check is read-only, uses short-lived test JWTs in memory, and checks
direct REST, gateway REST and unauthenticated/forged-header gRPC access. It prints
only case names and status codes. `--baseline` records pre-fix statuses and does
not enforce regression success; do not use that flag for acceptance.
The inventory check creates fresh room fixtures **only in the isolated clone**,
checks null/zero/negative/explicit-ten inventory and rejects invalid holds without
counter writes. Its `finally` cleanup removes only the generated fixture UUIDs.
The booking/inventory scripts refuse datasource configuration outside the test PostgreSQL clone.
They never print credentials, booking IDs, response bodies or copied room data.

The catalog check also verifies the running hotel datasource is the isolated
clone. It uses fresh UUIDs confirmed absent from city/hotel/room tables, so its
DELETE/PUT/PATCH requests cannot change existing records. It verifies admin/owner/
anonymous status codes through both direct service and the gateway rewrite.

The review eligibility check requires both hotel and booking clone datasources.
It creates synthetic booking UUIDs, tests guest/hotel/CHECKED_OUT binding through
direct REST and gateway REST, then removes only its synthetic reviews/bookings.
Deploy booking-service with the new CheckReviewEligibility RPC before hotel-service;
an older or unavailable booking server causes review creation to return 503.

Loyalty command validation (02/11/2026): rebuild/start **user-service before
booking-service** on the test overlay. Flyway V3 creates only `loyalty_commands`;
it does not rewrite existing accounts or ledger rows. The new user-service must
be present before the booking quote/receipt client is used. Keep the services
coordinated when publishing: older booking code still has the old rate/cap logic.

`loyalty-ledger-smoke.py` checks same-command retries, concurrent first accounts,
overspending, cancellation races, legacy ambiguity and transaction rollback. It
uses fresh user/booking UUIDs. Its temporary PostgreSQL trigger rejects receipt
insertion **only for one generated synthetic user**, then removes the trigger,
function and fixture rows in `finally`. It never changes Regulations or copied
accounts. The cancellation workflow now also covers quoted points, actual net
earning receipts and reversal through onsite and locally simulated VNPay paths.

Command receipts bind booking/type/user/input and retain the original discount.
Transaction locks serialize booking then account, including a first account.
Direct SQL writers bypass this protocol; ambiguous pre-existing accounts/ledger
return 409 for reconciliation. General inventory/provider/event outbox remains
open; durable loyalty work is described in batch13 below. Frontend quote preview coverage
is described below; pending reservations are covered by batch12 below.

Update 02/11/2026 (batch11): authenticated point preview is available at
`POST /api/loyalty-points/{userId}/quote`, guarded by the existing points read
scope. Body identity is ignored; the verified path user is authoritative. The
original `POST /quote` remains booking-service-only, as do all mutations.
`loyalty-preview-smoke.py` checks self/cross-user/anonymous scope, parity with the
internal quote, mutation denials and no ledger/account changes on synthetic
fixtures. Frontend booking and PointsDiscountSection now use this read-only
preview through a caller-token proxy.

Update 02/11/2026 (batch12): Flyway V4 adds `points_reservations` without
rewriting historical accounts or journals. Deploy the booking state RPC and
user-service reservation API together, then use the new booking creation flow;
avoid mixed old/new points writers. `BOOKING_GRPC_ADDRESS` defaults to
`booking-service:9093` in Compose. A signed user-service/USER_SERVICE credential
can read only the narrow recovery state RPC, not general booking data.
Available points exclude HELD funds. Creation reserves; payment commits its
bound snapshot; cancellation releases/reverses once. UI previews remain read-only.

Recovery checks HELD rows after the inventory deadline. ACTIVE, in-flight creation
and failed/unknown lookups retain funds with backoff; only MISSING/CANCELLED
releases them. A PostgreSQL transaction lock prevents uncommitted creation from
appearing missing. Expiry alone never releases a financial hold. Defaults are
30 seconds initial/scheduling delay, 60 seconds retry, and 20 candidates per pass.
The test overlay accelerates these intervals only for regression.

`points-reservation-smoke.py` covers concurrent reserve/commit/reversal, rollback
of reserved USE on receipt failure and conservative orphan recovery. It briefly
stops/restarts **only checkinn-test booking-service** to test lookup outage; run
it separately from booking workflow tests. Its receipt fault trigger is scoped
to a fresh booking UUID. `cancellation-workflow-smoke.py` also injects a deferred
commit fault scoped to its generated room UUID to test a remote hold surviving
local rollback. Both remove only their triggers/functions and synthetic rows.
These tests do not establish general inventory/event outbox recovery or actual
provider settlement/refunds.

Update 03/11/2026 (batch13, STD-022 completion): booking/payment transactions
persist `loyalty_status=PENDING` and the next attempt timestamp on the booking
row. They do not call USE/EARN/CANCEL before local commit. A worker locks the
committed booking, checks its paid receipt and reservation status, then replays
idempotent user-service commands. CANCELLED source always reverses, including
when an earlier settlement candidate was queued. Completion marker failure
keeps the durable intent pending; a crash/restart resumes it. No callback replay
is required. This is a transactional work queue using the source row, not an
in-memory task or a general RabbitMQ outbox.

Default cadence is 5 seconds (30 seconds initial delay), 30 seconds after a
transient failure, 20 candidates per pass. Two scheduling threads keep this
worker separate from booking expiry tasks. Unknown transport failures retry;
invalid receipts/source state or 400/409 move to `REVIEW_REQUIRED`, without
claiming an award/reversal. Read `loyalty_attempts`/`loyalty_last_error` from the
booking clone for diagnostics; do not rewrite ambiguous legacy journals.
`BookingResponse.loyaltyStatus` exposes PENDING/SETTLED/REVERSED/REVIEW_REQUIRED;
booking details explains pending/review and lets the customer refresh.
Cancellation still records the booking/refund request under the agreed policy;
point reversal may complete asynchronously. Cash/provider refund status is
separate and remains unavailable until provider integration is verified.

Legacy protection (03/11): Flyway V5 adds only two read indexes on the old
journal. New quotes/reservations, unreserved spending and new earnings reject409
when an account participates in duplicate EARN/USE for a booking, including
cross-user duplicates. Original command receipts and already backed reservations
remain replayable; valid reversal is still allowed. This does not normalize old
balances or assume that a missing journal opening entry is corruption. Customer
quote409 explicitly asks for reconciliation and permits booking without points.

`loyalty-ledger-audit.py` checks the running user clone and executes an explicit
read-only RepeatableRead transaction. It prints counts only and writes detailed
identifiers to **ignored** `docker/logs/loyalty-ledger-audit-private.json`. Keep that
report private; do not commit copied financial data. Duplicate accounts, duplicate
EARN/USE, missing receipts and unverified opening differences are review queues,
not automatic correction instructions. Verified opening provenance is required
before any manual backfill; direct SQL/older writers bypass the protocol.

Schema addition: `sql/loyalty-settlement-upgrade.sql` is the equivalent additive
DDL for reviewed deployments. Only the test clone's existing ddl-auto=update
was used here. Historical NULL markers are not automatically backfilled; no
copied account/ledger is normalized. Reservation booking ID plus immutable
rate/actual-points/discount snapshot identifies the accepted quote; later rate
changes cannot reprice its payment or command retries. Browser preview remains
indicative until booking creation returns that authoritative quote.

The workflow smoke now tests EARN failure after committed USE, a booking process
restart with pending work, remote success with failed local completion commit,
local cancellation rollback before remote reversal and reversal completion
commit failure. Triggers are scoped to generated UUIDs and removed in finally.
It briefly restarts test booking-service, so run separately from other booking
runtime suites. VNPay callbacks are still locally simulated, never settlement.

These checks do not verify actual VNPay sandbox settlement/refunds, legacy
inventory provenance or the remaining P0 surfaces. Current results and limits
are recorded in `../../PROJECT_STANDARDIZATION_PLAN.md`.

Update 30/10/2026: `hold-concurrency-smoke.py` now exercises PostgreSQL-backed
concurrent last-room holds, confirm/cancel replay, expiry cleanup and
confirm-versus-release. `cancellation-workflow-smoke.py` creates synthetic room,
booking and payment fixtures, validates price tampering, policy snapshots,
cancellation, refund request/ADMIN approval and revenue event compatibility.
Its VNPay return is **locally simulated with the test signing configuration**;
it never calls the provider or claims actual settlement/refund. When that config
is absent it uses the onsite flow and reports the provider scenario NOT_RUN.
The script requires Mailpit and clone datasources for affected services, and
cleans only generated fixture UUIDs in hotel/booking/revenue databases. Mailpit
may retain synthetic test messages; queues are never purged. Existing inventory
smoke tests mint the dedicated internal service JWT in memory for hold calls.

Compose này phục vụ chạy và kiểm thử trước khi sửa nghiệp vụ. Không dùng database production: hotel/booking/revenue/regulations đang có `ddl-auto: update`; user dùng Flyway và `ddl-auto: validate`.

## Kiến trúc đã kiểm tra

Không module nào có Dockerfile trước thay đổi này. Một Dockerfile dùng chung build từng module độc lập với Maven 3.9.9 / Java 21; runtime JRE 21, user thường. Giữ nguyên các phiên bản Spring Boot/Cloud/gRPC trong POM (bao gồm Config Server Boot 4.0.0, Eureka Boot 3.3.0 và các module Boot 3.3.4).

| Thành phần | HTTP nội bộ | gRPC nội bộ | Dependency chính |
|---|---:|---:|---|
| eureka-server | 8761 | — | Registry |
| admin-server | 9095 | — | Spring Boot Admin |
| api-gateway | 8080 | — | Eureka, routes `lb://` giữ nguyên |
| config-server (profile config) | 8888 | — | Native config tại `docker/config` |
| auth-service | 8081 | 9091 | Redis, user-service |
| user-service | 8082 | 9097 | PostgreSQL `checkinn_user`, Redis, RabbitMQ, regulations |
| hotel-service | 8083 | 9092 | PostgreSQL `checkinn_hotel`, Redis, user/media gRPC |
| booking-service | 8084 | 9093 | PostgreSQL `checkinn_booking`, Redis, RabbitMQ, user/hotel, VNPay |
| media-service | 8085 | 9096 | Supabase Storage bên ngoài |
| notification-service | Không có HTTP listener (YAML có port 8086) | — | AMQP worker, SMTP; không có Web/Eureka client dependency |
| revenue-service | 8088 | — | PostgreSQL `checkinn_revenue`, RabbitMQ, hotel/regulations |
| regulations-service | 8091 | — | PostgreSQL `checkinn_regulations`, Redis, RabbitMQ |
| travel-social-service | 8089 | — | PostgreSQL `checkinn_social`, Redis, RabbitMQ, user-service REST, media and booking gRPC, place-service REST (`PLACE_SERVICE_URL`), hotel-service REST (`HOTEL_SERVICE_URL`) |
| transport-service | 8093 | 9100 | PostgreSQL `checkinn_transport`, Redis (token revocation), RabbitMQ (`leg.events`), hotel-service REST (cities) |
| tour-service | 8094 | 9101 | PostgreSQL `checkinn_tour`, Redis (token revocation), RabbitMQ (`leg.events`), hotel-service REST (cities), place-service REST |
| ai-agent-service | 8092 (không mở ra host) | — | Redis (session + hội thoại), Gateway (READ); không DB, không Eureka; Gemini tùy chọn, key chỉ từ shell |
| frontend (profile web) | 3000 | — | Next.js 16 / React 19, Gateway, NextAuth; Google OAuth tùy chọn |
| redis / rabbitmq | 6379 / 5672 | — | Named volumes; RabbitMQ management 15672 |

Không có payment-service riêng trong Maven: payment nằm trong booking-service. Không có MongoDB dependency trong cấu hình database đã khảo sát.

## Chuẩn bị

Docker Desktop Linux engine hoạt động, Docker Compose v2 có `--wait`, Internet để tải Maven/npm/base images; PowerShell để dùng script. Không cần cài Java/Node/Maven trên host để build image. Hai repo phải nằm cạnh nhau: `DA1/checkinn` và `DA1/checkinn-frontend`.

Chạy tại `checkinn/docker`:

```powershell
Copy-Item .env.example .env  # chỉ lần đầu, không ghi đè .env đã có
```

Điền `.env` (đã được Git ignore):

- `SECRET_KEY`: chuỗi ngẫu nhiên riêng ít nhất 32 ký tự ASCII, dùng chung cho các backend; `NEXTAUTH_SECRET`: secret ngẫu nhiên riêng cho NextAuth. Có thể sinh từng giá trị bằng `node -e "console.log(require('crypto').randomBytes(48).toString('base64'))"`.
- Năm nhóm `USER/HOTEL/BOOKING/REVENUE/REGULATIONS_DB_URL`, `_DB_USERNAME`, `_DB_PASSWORD`: database **test** đã chuẩn bị schema. JDBC URL có thể chứa tham số SSL theo nhà cung cấp.
- `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY` và hai bucket test. Storage vẫn do Supabase host; Compose không thay thế bằng local database/storage.
- `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`: SMTP test có STARTTLS/auth (cấu hình ứng dụng hiện có yêu cầu cả hai).
- VNPay sandbox: `VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET`; thiếu chúng thì chưa kiểm thử được payment. Không cần cho health/read smoke tests.
- Google OAuth tùy chọn: `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, callback `${NEXTAUTH_URL}/api/auth/callback/google` tại nhà cung cấp.

Không chép credentials thật vào file example hoặc image. `.dockerignore` loại `.env`, Git, build output, logs; backend chỉ gửi POM và source. `.env` của frontend trên host không được copy vào image. Docker Compose dùng `docker/.env`, không tự load `.env` từ từng module. Biến shell ghi đè giá trị từ `.env`.

### Database và cấu hình từ xa

Đã xác minh ngày 28/10/2026: hệ thống hiện dùng PostgreSQL 18 local với đủ 5 database trong bảng trên; kết nối chỉ đọc từ host và container đều thành công. Compose **không tự tạo, di chuyển hoặc truy cập database** trong quá trình validate/build. Khi bật App, ứng dụng sẽ kết nối database đã cấu hình và có thể chạy DDL/migration. Việc chuyển sang Supabase chưa được thực hiện.

Mặc định URL trỏ `host.docker.internal:5432` (PostgreSQL trên host); cần host cho phép kết nối từ Docker. Nếu database ở ngoài, dùng hostname thật của database test. `localhost` bên trong container là chính container đó. Từ host vẫn dùng `localhost:<published-port>`.

Repo chưa có baseline tạo đầy đủ schema: user chỉ có V2 sửa bảng `users`, hotel V1 đã `ALTER TABLE hotels`; chưa xác minh schema hiện có. **Không thể bảo đảm database trống khởi chạy được.** Chuẩn bị schema/snapshot test đã loại dữ liệu nhạy cảm trước; không tắt validate/Flyway hoặc tự tạo schema giả để che lỗi. Không chạy payment/booking integration tests trên database thật.

Config Server gốc clone Git repo ngoài. Docker dùng profile `native` với config rỗng tại `docker/config/application.yml`; ứng dụng Docker tắt Config Client và dùng cấu hình trong module + environment để không bị cấu hình Git ngoài ghi đè. Profile `config` cho phép kiểm tra Config Server độc lập; nó không nằm trên critical startup path. Muốn dùng remote config, phải review nội dung và chủ động sửa các override này.

### Host và container

- Browser → `NEXT_PUBLIC_API_BASE_URL=http://localhost:8080`; giá trị được đóng vào frontend lúc build. Đổi giá trị cần build lại frontend.
- Next.js server → `API_INTERNAL_URL=http://api-gateway:8080` cho hai API routes server-side. `NEXTAUTH_URL=http://localhost:3000` là URL công khai.
- Backend → Eureka `eureka-server:8761`, Admin `admin-server:9095`, Redis `redis:6379`, RabbitMQ `rabbitmq:5672`. REST user/hotel/regulations dùng service DNS và port thật. gRPC discovery giữ cấu hình trong module.
- Chỉ publish loopback 3000, 8080, 8761, 9095, 15672; 8888 khi bật config. Có thể chỉnh các port backend qua `.env.example`; frontend cố định 3000 vì CORS hiện có. Đổi gateway port phải đổi `NEXT_PUBLIC_API_BASE_URL` và build lại frontend. HTTP/gRPC nghiệp vụ, Redis và AMQP không publish ra host.

## Build, chạy và quan sát

### Test bằng bản sao PostgreSQL đang dùng

Đây là cách đang dùng để kiểm tra hệ thống mà không khởi động ứng dụng trên database gốc. `schema.sql` và các file SQL khởi tạo có thể đã cũ; script clone dùng `pg_dump` trực tiếp từ 5 database trong `.env`, rồi so sánh metadata cột và số dòng từng bảng sau restore. Snapshot từng database nhất quán riêng, không phải một transaction chung cho cả 5 database.

Yêu cầu thêm Python và PostgreSQL 18 client binaries trên host. Mặc định script tìm `C:/Program Files/PostgreSQL/18/bin`; chỉnh `CHECKINN_PG_BIN` nếu cài ở chỗ khác. Credentials database nguồn chỉ đọc từ `.env`; source connections dùng `default_transaction_read_only=on`.

```powershell
# Chỉ lần đầu: tạo bản sao trong PostgreSQL Docker riêng.
python ./clone-test-databases.py
# Nếu bản sao đã có, bỏ qua lệnh clone; script từ chối ghi đè database.
./stack.ps1 -Test -Action Validate -Scope App
./stack.ps1 -Test -Action Up -Scope App
./stack.ps1 -Test -Action Up -Scope Config
./smoke.ps1 -Test -Scope App
python ./integration-smoke.py
./stack.ps1 -Test -Action Status -Scope App
./stack.ps1 -Test -Action Logs -Scope App
./stack.ps1 -Test -Action Down
```

`-Test` chọn project `checkinn-test`, overlay `docker-compose.test.yml` và `.env.test` (secret riêng, tự sinh, Git ignore). PostgreSQL test không publish port ra host; 5 datasource trong container trỏ `postgres-test:5432`, username `checkinn_test`. User/Flyway và Hibernate vẫn chạy đúng cấu hình hiện có nhưng chỉ tác động bản sao. Không tạo lại schema từ SQL cũ, không tắt schema validation/migrations để che lỗi.

Email test đi vào Mailpit tại [localhost:8025](http://localhost:8025), không có cấu hình relay ra ngoài. SMTP thật trong `.env` không bị sửa. PostgreSQL clone, Redis/RabbitMQ test và Mailpit dùng volumes riêng. Dump và manifest nằm trong `docker/logs/db-clones` đã Git ignore; chúng có dữ liệu sao chép, không đưa vào Git hoặc chia sẻ công khai. `--resume` của script clone chỉ dành cho lần clone bị gián đoạn trước khi bất kỳ app container test nào được tạo; không ghi đè các database đã tồn tại.

Stack `checkinn-local` trước đã được dừng để giải phóng cổng/RAM, không xóa containers hoặc volumes. Test dùng các public ports giống `.env`, cộng Mailpit 8025. Các lệnh **không có `-Test` vẫn trỏ `.env` gốc**, có thể kết nối và chạy DDL/migration trên database gốc khi Up App/Full; không dùng chúng nếu chỉ muốn test bản sao.

`integration-smoke.py` dùng grpcurl container để gọi RPC đọc theo proto/fixture có sẵn, kiểm tra consumers và phát một OTP event giả chỉ tới Mailpit. Không gọi VNPay, không ghi Supabase hoặc gửi email thật. Nó trả exit code 1 khi bất kỳ mục nào lỗi; hiện kiểm tra revenue summary không truyền hotelId còn HTTP 500, còn summary với hotelId hợp lệ pass. Xem báo cáo mới nhất bên dưới.

### Chạy với môi trường trong .env (không phải bản sao)

```powershell
./stack.ps1 -Action Validate -Scope Full
./stack.ps1 -Action Build -Scope Full
./stack.ps1 -Action Up -Scope Infra
./stack.ps1 -Action Up -Scope Platform
./smoke.ps1 -Scope Platform
# Sau khi đã cấu hình database và dịch vụ test bên ngoài:
./stack.ps1 -Action Up -Scope Full
./smoke.ps1 -Scope Full
./stack.ps1 -Action Status -Scope Full
./stack.ps1 -Action Logs -Scope Full
./stack.ps1 -Action Down
```

`Infra`: Redis/RabbitMQ. `Platform` (default): thêm Eureka/Admin/Gateway. `App`: thêm 8 business services. `Full`: thêm frontend và Config Server. `Config`: chỉ Config Server. Script Up kiểm tra cấu hình bắt buộc của App/Full trước khi tạo container; chưa kiểm chứng credentials, schema hoặc khả năng kết nối chỉ bằng kiểm tra đó. Build image bỏ qua chạy unit tests để không yêu cầu dependency runtime; không đồng nghĩa test suite đã pass.

Lệnh Compose tương đương (sau khi đã điền `.env`):

```powershell
docker compose --profile app --profile web --profile config config --quiet
docker compose --profile app --profile web --profile config build
docker compose up -d --wait redis rabbitmq
docker compose up -d --wait
docker compose --profile app --profile web --profile config up -d --wait --wait-timeout 300
docker compose --profile app --profile web --profile config ps -a
docker compose logs -f --tail 100 booking-service
docker compose --profile app --profile web --profile config down
```

`down` giữ named volumes; không dùng `down -v`, prune hoặc xóa data để khắc phục lỗi. Project name `checkinn-local` tách khỏi tên project cũ; không tiếp quản container/volume cũ. Dữ liệu Redis/RabbitMQ cũ không tự copy sang volumes mới. Credentials RabbitMQ chỉ được khởi tạo trên volume mới; sửa `.env` không đổi user/password trong volume đã có.

Health backend HTTP dùng `/actuator/health` (bao gồm contributor DB/Redis/Rabbit khi có), Admin dùng trang `/`, frontend dùng NextAuth providers. Notification là worker không mở HTTP: health kiểm tra subscriptions của hai notification queues và SMTP TCP; test Mailpit xác minh thêm gửi email thật qua worker tới SMTP sink. Health không chứng minh nghiệp vụ thành công.

RabbitMQ import definitions qua `rabbitmq.conf`. Definitions khai báo đầy đủ durable/auto_delete/internal/arguments và vhost ứng dụng `checkinn`; backend dùng cùng vhost. Script startup tạo user nếu chưa có và cấp quyền cho vhost mới nếu thiếu; không reset password hoặc ghi đè quyền đã có. Health chỉ pass sau bootstrap, listener và xác thực credentials đều thành công. Nếu đổi credentials trong `.env` nhưng user đã tồn tại với mật khẩu khác, startup sẽ báo lỗi thay vì tự thay password. Vhost `/` và dữ liệu từ cấu hình cũ vẫn giữ nguyên, không tự chuyển hoặc xóa; ứng dụng mới dùng `checkinn`.

Smoke script kiểm tra health trong container, broker/Redis, Eureka registration, GET `/cities` và `/hotels` qua gateway, TCP gRPC giữa container, frontend → gateway. Discovery có độ trễ: nếu registration chưa UP, đợi rồi chạy lại. Chưa gọi RPC thật, gửi SMTP, ghi Supabase, tạo booking hoặc gọi VNPay; các bước này cần integration fixtures và dịch vụ sandbox. Với App/Full thiếu dependency ngoài, khắc phục dependency rồi kiểm tra logs/health và chạy lại; không che lỗi bằng health check chỉ kiểm tra process.

Monitoring cũ tại `monitoring/docker-compose.yml` đã được khảo sát nhưng vẫn là stack tùy chọn riêng: Prometheus dùng `host.docker.internal:8761`, promtail đọc `checkinn/logs` của host. Stack ứng dụng mới ghi stdout và log bên trong container, nên promtail cũ **không tự nhận log của stack mới**. Dùng `docker compose logs` làm cách quan sát được tài liệu này hỗ trợ. Chưa xác minh Prometheus/Loki/Grafana và không tự khởi chạy stack monitoring cũ.

Kết quả mới nhất trên 5 database sao chép: [VALIDATION_CLONED_DATABASES_2026-10-28.md](VALIDATION_CLONED_DATABASES_2026-10-28.md). Báo cáo trước khi clone: [VALIDATION_2026-10-28.md](VALIDATION_2026-10-28.md); lần đầu chưa có Engine: [VALIDATION.md](VALIDATION.md).

Review authorization (30/10/2026): `review-security-smoke.py` requires healthy
hotel-service/gateway and the isolated PostgreSQL clone. It waits for gateway
discovery before creating fresh synthetic review UUIDs under a cloned hotel;
it tests header/body impersonation, hotel-owner response scope and persisted
feedback identity, then removes only those generated review/feedback/response
rows. It also checks anonymous and forged-metadata gRPC deletion are rejected.
Review gRPC mutations now require a valid Bearer JWT; proto user/owner/admin
fields and x-user-id metadata do not grant authority. The four public review
read RPCs remain anonymous. Other hotel gRPC services are outside this change.

P0 media/loyalty/report boundaries (30/10/2026): rebuild and deploy hotel,
media, booking, user and revenue together. Hotel storage calls use signed
hotel-service/HOTEL_SERVICE Bearer tokens (5 minute expiry); media gRPC rejects
user/admin identities for all storage and private signing RPCs. This uses the
existing shared SECRET_KEY convention; standalone media/revenue now also need
that configured key. Revenue checks JWT expiry/signature and Redis revocation.
Booking loyalty calls use signed booking-service/BOOKING_SERVICE tokens scoped
to that Feign client, not a global interceptor. Loyalty mutations cannot be called
directly by users or ADMIN; personal reads remain available to self and ADMIN.

`p0-boundary-smoke.py` checks clone datasources/readiness, creates synthetic
room/media/points fixtures, tests direct/gateway ownership and internal points
calls, and cleans only generated UUIDs. Storage RPC tests deliberately use
unauthenticated/admin calls that must fail before any Supabase request. Valid
storage upload/delete/signing are covered with mocks, not real bucket writes.
`cancellation-workflow-smoke.py` additionally verifies the booking Feign caller
creates exactly one EARN ledger row after a simulated callback replay and cleans
the generated user's points fixtures in the verified user clone. It still does
not contact VNPay. Wait for Eureka convergence after image recreation before
interpreting gateway transport failures as application authorization failures.


Review consistency (03/11/2026): run `python docker/review-consistency-smoke.py`
after rebuilding hotel-service in `checkinn-test`. The script verifies clone
connections, creates a separate synthetic hotel and CHECKED_OUT bookings, and
cleans only generated fixtures. Its private recovery manifest is in ignored
`docker/logs`; do not publish copied data or credentials.

The existing UNIQUE(hotel_id, guest_id, booking_id) constraint is retained.
Concurrent duplicate creation returns REST400 / gRPC ALREADY_EXISTS without SQL
details. PENDING/REJECTED reviews and their owner responses return public404 /
NOT_FOUND; votes are rejected. Authenticated self booking lookup retains private
reviews and uses the signed actor, including when gRPC supplies a booking ID.
Row locking serializes edits/votes with moderation; the smoke test holds a real
PostgreSQL lock and checks that a waiting vote cannot republish a rejected row.
This covers review status only; hotel active/approval and authorized hotel preview
remain separate work under STD-023. No schema migration or copied-data rewrite is
part of this change.


Hotel REST publication (03/11/2026): public `/hotels`, `/hotels/search`,
`/hotels/city/{cityId}` and `/hotels/{hotelId}` require active + APPROVED.
Detail returns404 for unpublished hotels even with an owner token. Owners/admins
use authenticated `GET /hotels/{hotelId}/preview` (Cache-Control: no-store).
The signed actor must own the hotel or have ADMIN role; identity headers do not
grant access. Own hotel lists retain all approval states. The host editor uses
preview for initial load and refresh and never falls back to public detail.

After rebuilding hotel-service, `python docker/hotel-publication-smoke.py` checks
direct/gateway REST behavior using five fresh synthetic hotels in the clone and
removes those rows. It does not change existing hotel state or call storage.
Hotel gRPC, room/availability parent-publication policy and location consistency
remain separate STD-023 follow-up work; internal raw hotel lookup is unchanged.


The cloned hotel schema originally had an outdated approval CHECK rejecting
DRAFT despite the existing Java create workflow. Reviewed deployment SQL is
`docker/sql/hotel-draft-approval-upgrade.sql`: it expands the named CHECK inside
a transaction, validates existing rows and rewrites no values. Applied only to
the test clone on03/11. Apply this schema upgrade before testing/deploying the
DRAFT workflow where the old constraint remains; `ddl-auto=update` did not
repair that legacy CHECK. Smoke scripts do not execute migrations automatically.


STD-023 completion (03/11/2026, supersedes the earlier follow-up boundaries):
public Hotel gRPC calls now use the same active+APPROVED hotel and active room
policy as REST. Missing/unpublished returns NOT_FOUND; invalid UUID returns
INVALID_ARGUMENT. Public hotel DTOs include only active rooms; owner/admin hotel
preview retains inactive rooms. Room preview endpoints are authenticated
`GET /api/v1/{roomTypeId}/preview` and `/api/v1/hotel/{hotelId}/preview`.
The host room editor uses private preview. Public media and review reads also
check hotel publication; `GET /medias/preview` requires actual target ownership
or ADMIN. Own booking-review lookup remains private and independent of catalog
publication, and CHECKED_OUT review creation still uses booking eligibility.

Public availability and new holds require a published hotel and active room.
Existing accepted hold confirmation, release, expiration and cancellation do not
reapply publication policy. Booking ownership lookup uses signed booking-service
JWT at `GET /internal/hotels/{id}/owner`, returning only ownerId, so unpublishing a
hotel does not remove the host's authority over historical bookings. User/admin
or a different subject with BOOKING_SERVICE role cannot use that endpoint.

Address JSON adds coordinateSource without a database migration. Missing
coordinates stay UNKNOWN; legacy unmarked coordinates are LEGACY_UNVERIFIED on
read and are not returned as an exact hotel pin. CITY_CENTROID is never a hotel
location. OWNER_PROVIDED/GEOCODED retain valid coordinates. No historical address
rows are rewritten. A city change requires a new address and resolves its city
name from the selected city; old street/coordinates cannot silently carry over.
The frontend removes city-coordinate fallback, labels city-area suggestions and
hides hotel travel distances when hotel coordinates are unavailable.

`python docker/publication-completion-smoke.py` verifies REST/gRPC and private
identity scopes on five generated hotels, active/inactive rooms, CHECKED_OUT
bookings and reviews, then cleans all generated records. It also tests legacy
coordinate provenance, city updates, historical booking access and confirm/cancel
after unpublication. The script fingerprints existing hotel data before/after;
all writes remain restricted to fresh UUIDs in checkinn-test clones.


Revenue reports also need unpublished historical catalog context. Their hotel
facade and capacity/info clients now use service-only REST endpoints
`/internal/reports/hotels/{id}` and `/internal/reports/rooms/{id}` with a signed
revenue-service/REVENUE_SERVICE JWT (5 minute expiry). They return only IDs,
name/city/owner and room capacities, without contact/media/documents/coordinates.
The booking-service credential cannot access report context, and revenue cannot
access the booking ownership endpoint. No public gRPC bypass was added. Report
owner/admin authorization remains in revenue-service; dependency failures return
503 and are not cached permanently as missing owner or zero capacity.
Deploy hotel, booking and revenue changes together on the test stack before
running `publication-completion-smoke.py`. Its report cases check all five hotel
states and inactive-room capacity for historical occupancy, with cross-owner
and exact machine-identity denial. Hotel service adds coordinate_source field6 to its public gRPC address. The
older revenue DTO proto remains wire-compatible; report lookup now uses REST
and never consumes hotel coordinates.


### Canonical room offers and search regressions (04/11/2026)

Deploy the new hotel-service before the corresponding frontend. The additive
public `GET /hotels/offers` endpoint (gateway `/api/hotel/hotels/offers`) accepts
`cityId` or `provinceId`, legacy `cityName`, `hotelName`, paired ISO `checkIn` /
`checkOut`, `rooms`, `adults`, `children`, and inclusive `minPrice` / `maxPrice`.
Prices are base prices per room/night, matching booking's existing basePrice
model. Defaults: one room, one adult, zero children, no backend price restriction.
Dates may be omitted together. Invalid criteria return400. Unknown inventory
returns409; dependency failures are not converted to sold-out results.

Each result wraps the existing public `hotel` DTO plus an `offer` binding one
roomTypeId, quantity, unitPrice, totalPerNight and optional date-aware
availableRooms/checkIn/checkOut/checkedAt. Capacity uses requested quantity,
with adult and child capacities checked independently on that same room type.
Undated offers have null availability and checkedAt; totalRooms is not current
availability. One repeatable-read transaction keeps catalog/inventory reads
consistent within the response. Results use hotel UUID order, offer price ties
use room UUID. This search is read-only and does not reserve inventory.

Province expansion uses the city/province relation; known IDs do not fall back
to display names. City/location DTOs now include additive parentId; no database
migration is needed. Legacy name/city hotel list routes keep their response shape.

After rebuilding/starting hotel-service **only in checkinn-test**, run:

```powershell
python docker/search-offers-smoke.py
```

The script verifies the hotel's datasource points to the clone, creates fresh
hotel/room UUIDs, checks capacity/price/per-night supply, public visibility,
HTTP validation, gateway routing and unknown inventory, then deletes only those
fixtures in finally. It does not contact payment, media or email providers.
No previous cloned hotel/room/inventory rows are modified.


### Accommodation classification — FEAT-ACCOMMODATION-TYPE (04/11/2026)

Hotel-service has **no Flyway dependency/history** in the inspected hotel clone.
The SQL files in `src/main/resources/db/migration` are not a migration runner.
Apply `sql/hotel-accommodation-type-20261104.sql` explicitly with PostgreSQL
`psql -X -v ON_ERROR_STOP=1 -f ...` against the reviewed target **before** starting
the new hotel image. This is a transactional, advisory-locked, receipted migration
(`checkinn_feature_migrations`), not a guessed Flyway V6. It adds nullable
`hotels.accommodation_type` without a default/backfill, a numeric hotel revision,
validated code CHECKs and a review table with one PENDING row per hotel enforced
by a partial unique index. The application refuses an incomplete expansion if
the deployment receipt/CHECK/index is missing. Keep the migration immutable once
applied; corrections require a new migration. Global clean-schema provisioning
is still separate work (STD-021).

For the **existing verified test clone only**, from the backend repository:

```powershell
python docker/accommodation-migration-test.py
# Rebuild/up hotel-service with -p checkinn-test and the .env.test/compose.test overlay.
python docker/accommodation-type-smoke.py
python docker/search-offers-smoke.py
python docker/hotel-publication-smoke.py
```

The migration harness verifies the resolved clone datasource, Compose project,
actual database/user, two applications of the migration, legacy fingerprint,
nullability, no default, validated constraint and absence of backfill. It refuses
non-clone execution. The workflow harness waits for gateway discovery, writes only
fresh synthetic hotel/room/request UUIDs, tests real PostgreSQL lock contention,
and checks that existing hotel values are identical after cleanup. It never calls
payment, storage or SMTP. Do not run it concurrently with other fixture writers.

The four codes/labels are HOTEL/Hotel, VILLA/Villa, APARTMENT/Apartment and
GUEST_HOUSE/Guest House. New create requests must include `accommodationType`,
even for DRAFT; old records may remain NULL. Omitted/null update keeps the current
classification. Invalid values and malformed query codes return400. Public
`GET /hotels/accommodation-types` is the catalog; repeated `accommodationTypes`
on `/hotels/offers` uses OR within types and AND with existing offer criteria.
NULL hotels remain eligible without this filter and do not match a type filter.

Owner `GET/POST /hotels/{id}/accommodation-type-changes` returns private history
or proposes a change. For APPROVED hotels, the published type and active state
remain unchanged. ADMIN `GET /hotels/accommodation-type-changes/pending` and
`POST /hotels/accommodation-type-changes/{requestId}/approve|reject` use a
specific immutable request ID; reject body is `{ "reason": "..." }`. Locks are
always hotel then request; duplicate submissions share the pending request,
replacement supersedes it, exact completed reviewer retries do not replay writes,
and stale/superseded/opposing decisions return409. History/queue responses are
no-store. Public DTOs contain only the published code/label, no review metadata.

Initial hotel approval now requires `PUT /hotels/{id}/approve?revision=N` using
`revision` from the pending-detail response. Editing a PENDING registration changes
that revision; an older decision returns409 and the admin must reload/review.
Generic hotel approval never approves a separate classification proposal.

Coordinate backend/frontend release: old read clients can ignore additive fields,
but an old create client without a selected type intentionally gets400. Do not
re-enable that client after enforcement. Roll back the search surface/disable the
new filter while retaining compatible create/approval forms and the enforcing
backend. Retain the expanded schema and all review history; never drop columns,
backfill HOTEL or promote a pending request as a rollback. A binary rollback to
pre-enforcement code is **not** a supported rollback target. No production rollout,
source database write or historical classification has been performed here.


### Booking create commands / verified hold gate (05/11/2026)

Deploy the additive SQL in `sql/booking-idempotency-20261105.sql` to the booking
DB and `sql/hold-idempotency-20261105.sql` to the hotel DB before the new binaries.
Both migrations are transactional/replayable, add nullable fields and unique
indexes, and never backfill historical rows. The hotel service must accept the
new inventory command before releasing the booking service and frontend.
`python docker/booking-idempotency-schema-test.py` applies/replays only against
verified running clones and checks historical row fingerprints and constraints.
No production migration was performed. Retain the schema on rollback; disable
new booking writes before reverting a writer that ignores these command fields.

REST create and booking gRPC accept additive UUID `idempotencyKey`. It is scoped
to the authenticated customer; body userId never changes the signed actor.
Concurrent same-key/same-input requests return the same current booking,
including after publication/price changes; a changed business input returns409.
Keys identify an attempt, not a guarantee that two intentionally different keys
represent the same stay. Legacy requests without a key retain their response
shape and cannot obtain command retry guarantees. New frontend forms always
send a key, retain it after an ambiguous response, and rotate it when input
changes. Reloading/remounting a form starts a new attempt: retain the caller's
key outside the form if implementing durable/reload retries in another client.

PostgreSQL transaction locks serialize initial creation across processes. The
key yields a stable booking ID and inventory command; hotel inventory serializes
and binds that command to room/dates/quantity. Replays return the original hold
state/deadline without adding stock or extending TTL. If local commit fails
after a remote hold succeeded, retry recovers the same hold. A compensated,
released or expired hold cannot silently become a new reservation; request409
requires reviewing the attempt. Unknown hold outcomes remain unavailable503.
Historical unkeyed orphans are not automatically linked or rewritten.

Payment eligibility checks never publish/cancel and then throw from a rolled
back transaction. Known missing/terminal/expired holds block a new payment409;
transport/discovery/malformed responses return503 and preserve booking/payment
state. The existing explicit cancellation and scheduled expiry workflows still
own cancellation. New bookings require an actual inventory expiry even without
points. `BookingResponse.holdExpiresAt` is now an absolute UTC ISO timestamp;
legacy local timestamp storage is unchanged and assumes the same deployment
zone used by its writer. Changing a historical database's writer timezone still
requires provenance review (STD-021), not a guessed backfill.

Payment UI never derives TTL from creation time or a local fifteen-minute clock;
unknown/expired deadlines disable payment and offer reload. Initial auth loading
and stale booking reads are handled. The browser suites use intercepted responses,
not a real provider. Native `python docker/booking-hold-verification-smoke.py`
uses API-created synthetic bookings on verified clones/Mailpit, temporarily
stops/restarts only test hotel-service and injects a UUID-scoped deferred booking
commit fault. Run separately from other runtime suites. It cleans generated
booking/room/hold/report records and its own trigger, without purging queues.
These changes do not implement provider query/refund/settlement, distributed
payment confirmation/cancellation recovery, or a general event outbox.


### Public hotel facts (05/11/2026)

Public hotel/offer DTOs expose only active amenity categories/items. Private
management previews keep inactive data. Search filters use the complete label
set, exact hotel-level names with AND, without inferring aliases, room scope or
shared semantic IDs. No catalog mapping/backfill was performed. Missing facts
never synthesize amenities, review scores, crossed-out prices, loyalty awards,
location, policies or FAQ. Detail labels totalRooms as configured total, not
availability for the selected dates. Unknown review data blocks an active rating
filter with retry; it is not a successful empty result. Autocomplete hides legacy
seed hotelCount; that legacy API field is not certified as a live aggregate.
`search-offers-smoke.py` now also verifies inactive item/category exclusion with
fresh fixtures and removes only those fixtures. Frontend regression uses the
actual production artifact with intercepted synthetic API responses.


### Room description round-trip (05/11/2026)

Apply `sql/room-description-20261105.sql` to the hotel database before deploying
the new hotel writer. It adds nullable TEXT with no default/backfill. Existing
clones can verify apply/replay and unchanged legacy fingerprints with:

```powershell
python -X utf8 docker/room-description-smoke.py --migrate-only
# Rebuild/up hotel-service only in checkinn-test.
python -X utf8 docker/room-description-smoke.py
```

REST create/update/response now round-trip plain room `description`. Omitted/null
partial update preserves existing text; an empty string clears it. New/legacy
create may omit it. No synthetic description is assigned to old rooms. Explicit
MapStruct expressions prevent generic JSON conversion of this String; frontend
room adapters do not JSON-decode user-entered quotes or JSON-looking text.
RoomTypeDto gRPC adds optional description field9, which older readers ignore.
The native harness verifies clone identity, uses only fresh UUID fixtures and
checks real PostgreSQL/API persistence plus owner authorization; its finally
block discovers lost-response fixtures under the generated hotel before cleanup.
Retain the additive column if reverting the binary. No production migration or
historical string normalization was performed.


## Onsite reservation V1 — approved 05/11/2026

New HOTEL payment choices persist ONSITE_PENDING and a durable V1_PENDING
reservation intent atomically. This is not a receipt: paidAmount remains zero.
Only a successful inventory confirmation changes the booking to CONFIRMED and
V1_CONFIRMED. Inventory is booked for the existing check-in/check-out dates,
independent of the original short HELD deadline. Same-choice retries return the
same existing payment; they do not create another payment or renew inventory.

A bounded two-thread wake-up executor starts work after local commit, with a
one-second durable DB polling fallback (ten seconds initial delay). It does not
block a committing request opening a second database transaction, avoiding
connection-pool starvation. Work locks booking before inventory, validates the
committed HOTEL payment and zero paid amount, and replays the existing idempotent
hold confirmation. Transport/unknown outcomes keep intent pending with five-second
backoff. Missing/terminal/inconsistent source needs review; no new hold is guessed.
A local completion commit failure leaves the intent retryable after process restart.

V1 bookings bypass calendar expiry/auto check-in/check-out/no-show jobs. Host
records attendance explicitly; no-show cannot be recorded before the arrival
date. Cancellation/no-show commit their source decision and queue an idempotent
inventory release; a queued confirmation never reopens a terminal booking.
Unpaid no-show releases the unused points reservation; an actual paid receipt is
not erased or automatically refunded. Existing cancellation/refund policy applies.

Host/ADMIN records an onsite receipt only after reservation confirmation. Its
amount comes from the persisted server total. Receipt retries do not add money;
loyalty USE/EARN is queued only after actual receipt commit. New onsite payment/
status events are sent after their local transaction commits, not on rollback.
This is not a general reliable RabbitMQ outbox: delivery gaps/ordering and actual
provider refund/query/settlement remain separate standardization work.

Apply docker/sql/onsite-reservation-v1-20261105.sql to the BOOKING database before
releasing the writer. Four nullable fields and an index have no default/backfill;
NULL policy identifies legacy rows and is never auto-promoted. Deploy the truthful
frontend first (it safely displays legacy/unknown states), then the new backend.
Keep expanded schema on rollback. Do not revert to an old writer/scheduler that
ignores V1 fields while V1 bookings exist; disable writes and forward-fix instead.
Historical onsite bookings require review, not a guessed inventory backfill.

Verified-clone commands (run runtime harnesses separately):

```powershell
python -X utf8 docker/onsite-reservation-smoke.py --migrate-only
# Build/up only booking-service in checkinn-test with the test overlay.
python -X utf8 docker/onsite-reservation-smoke.py
python -X utf8 docker/booking-security-smoke.py
python -X utf8 docker/booking-hold-verification-smoke.py
```

The onsite harness uses fresh synthetic hotel/room/guest/booking UUIDs, validates
clone datasources and Mailpit, injects UUID-scoped HTTP-timeout and deferred-commit
faults, restarts only test booking-service, then removes its faults and fixtures.
It records synthetic host cash receipts, never real cash or provider transactions.
BookingResponse.onsiteReservationStatus exposes V1_PENDING/V1_CONFIRMED/
V1_REVIEW_REQUIRED/V1_RELEASED. Clients must read authoritative booking state;
HTTP201 ONSITE_PENDING alone never proves the room was confirmed or money received.


## Request validation (05/11/2026 rollout notes)

Hotel/room create and partial update validate supplied fields at both MVC and
service boundaries, before persistence/geocoding. Nested address/capacity are
validated. New room capacity requires adults >= 1 and children >= 0; room price
and room count must be positive. Optional size/breakfast counts accept unknown
NULL and zero, reject negatives. Star rating, when supplied, follows the
existing 1..5 form contract. Existing hotel legal/contact constraints are now
active. No new optional update field becomes mandatory.

Booking validates contact, UUID identifiers, guest/item counts and nested items
before catalog/hold/points effects, including direct RPC/service entry. Existing
stay-date, same-item-date, quantity-overflow and rate-plan rules remain in force.
JSON fractional integers are rejected rather than truncated. Validation HTTP400
includes a fieldErrors map and never echoes rejected contact or raw JSON values.
Malformed JSON uses fieldErrors.request; nested bean paths retain their field
path. Authentication/authorization remains required on the original routes.

A legacy room with NULL/nonpositive total_rooms may still receive unrelated
partial edits. Attempting to assign a new room count returns409 for inventory
review; it does not infer a previous capacity or silently reset booked supply.
No schema/data migration is part of this change.

Run `python -X utf8 docker/input-validation-smoke.py` on checkinn-test only, after
building/updating hotel-service and booking-service. It verifies actual clone
datasources, uses fresh synthetic hotel/room UUIDs, checks direct and gateway
HTTP400/fieldErrors, source fingerprints, zero invalid booking/hold writes and
legacy inventory409, then removes only its generated fixtures. Run separately
from inventory/onsite recovery harnesses.


## Internal authentication/session contract (05/11/2026)

The frontend uses usernameOrEmail/password for both custom and NextAuth
credentials. The canonical backend response is token, UUID-string userId and
persisted uppercase CUSTOMER/OWNER/ADMIN role. External Google access tokens are
never accepted as internal bearer credentials; Google UI/provider is disabled
until a verified backend exchange is implemented. Existing OAuth cookies and
malformed storage are treated as an unauthenticated client state.

`python -X utf8 docker/auth-session-smoke.py` checks real registration/login,
UUID/JWT principal and roles, wrong-password/unverified-email denials, owner/
customer cross-user denials, logout and cross-service401 after token revocation.
It verifies user/booking clone datasources and the running Mailpit configuration.
It uses random-password synthetic accounts, sets verified email/ADMIN role only
as explicit fixture preparation, and removes its generated accounts/OTP rows
and token-hash revocation keys. No copied account is modified and no shared queue
or Redis database is purged. Native acceptance does not imply actual OTP/OAuth
or external identity-provider integration has been tested.


## Verified-payment inventory recovery V1 (05–06/11/2026)

New successful verified VNPay callbacks commit their immutable financial receipt,
paidAmount and a receipt-bound paid_reservation_status=V1_PENDING intent together.
They do not call inventory before that transaction commits. A bounded two-thread
wake-up pool and durable due-row scheduler confirm the original hold afterward;
CONFIRMED is written only after inventory acknowledges it. Unknown transport
retries; missing/expired/ambiguous source requires V1_REVIEW_REQUIRED, with money
retained and no replacement hold or second payment. Local completion commit
failure replays the same hold after restart without another provider callback.
Loyalty settlement queues only after room confirmation and actual receipt.

New V1 paid cancellations commit CANCELLED/refund-request/points-reversal intent
before remote inventory release. Source cancellation wins against a queued
confirmation. Inventory acknowledgement updates V1_RELEASED; it does not claim
provider refund execution. Release completion does not emit the already-published
CANCELLED/NO_SHOW booking transition again. Monetary refunds still require the
existing separate approved execution contract; no fake provider success is added.

Apply BOOKING SQL in order before the new binary:
1. docker/sql/paid-reservation-v1-20261105.sql (five nullable queue/bound-receipt fields + due index).
2. docker/sql/inventory-review-audit-20261106.sql (three nullable reviewer fields).
Neither defaults/backfills old rows. NULL identifies legacy work provenance and
is not automatically promoted. Deploy compatible truthful UI before the writer;
retain expanded schema and do not run an older writer over new V1 intents.

If a cancelled V1 onsite/paid booking needs inventory review, reconcile its
original hold reference through the existing controlled operational process.
An ADMIN may then POST /api/bookings/{id}/cancel-reviewed with a nonblank reason
to retry release against that same reference. Reviewer identity comes from the
signed principal; inventory_reviewed_by/reason/at and attempt history are stored.
Customer cancel replay cannot restart reviewed work. The endpoint does not
substitute a hold, reopen a booking, create another refund request or alter money.

Verified-clone-only commands, run each runtime harness separately:

```powershell
python -X utf8 docker/paid-reservation-smoke.py --migrate-only
python -X utf8 docker/paid-reservation-smoke.py
python -X utf8 docker/cancellation-workflow-smoke.py
python -X utf8 docker/onsite-reservation-smoke.py
python -X utf8 docker/booking-security-smoke.py
```

The paid harness signs SIMULATED local callbacks using test configuration, tests
wrong signatures/amounts, deferred receipt/cancellation/completion commit faults,
actual HTTP timeout, restart, concurrency, terminal inventory review and cleanup.
It never contacts a provider or performs actual payment/refund/QueryDR settlement.
Browser return-page refresh/polling reads booking state, never resubmits the
provider callback. Receipt success alone is not a room-confirmation acknowledgement.
This source-row queue is not a reliable general RabbitMQ outbox; delivery/order
recovery for reporting/notifications remains separately tracked in STD-029.


### Reviewed global amenity catalog (STD-016, 2026-11-06)

Apply `docker/sql/amenity-catalog-v1-20261106.sql` to the **hotel database** before
starting this hotel-service version. The script is transactional, additive and
replayable, with no catalog seeds or automatic label backfill. Startup checks the
required columns. Back up using the established deployment procedure; this is not
a command to modify a production database from the test harness. Rollback the
application only if necessary, leaving the new tables/audit rows intact.

- `GET /amenity-catalog`: active codes and labels, public.
- `GET/POST /admin/amenity-catalog`, `PUT /admin/amenity-catalog/{code}`: ADMIN only;
  code is immutable; label/description/active edits require the current revision.
  Create requires revision 0. Duplicate creates and stale edits return 409.
- `GET /hotels/{hotelId}/amenity-mappings`: owner of that hotel or ADMIN.
- `POST /hotels/{hotelId}/amenity-mappings/{amenityId}/requests`: owned existing
  raw amenity ID, existing active `codes`, `revision` and optional `note`.
  `codes: []` explicitly proposes clearing classification; it does not delete raw data.
- `GET /admin/amenity-mappings?page=0`: ADMIN pending queue, 50 per page.
  `/admin/amenity-mappings/history?page=0` retains past requests, actors and reasons.
- `POST /admin/amenity-mappings/{id}/review`: ADMIN `{approve,revision,reason}`;
  nonblank reason required for both decisions. A stale, superseded or changed-label
  approval is rejected. Deleted raw targets can be rejected, never approved.
- `GET /hotels/offers?...&amenityCodes=CODE_A&amenityCodes=CODE_B`: all codes must
  be effective on that property. Unknown, inactive and empty codes return 400.
  Existing list responses and literal `amenity` frontend URLs remain supported.
  Public amenity items add `verifiedCodes` without changing their original title.

An owner proposes a classification; an ADMIN checks the actual meaning before
approving. There is no automatic Wi-Fi/free/paid equivalence or production seed
list. The host detail Amenities section and `/admin/amenities` provide this workflow.
Mapping state is serialized with legacy raw amenities CRUD under the hotel row
lock. A checked title snapshot, active item/category/catalog and current raw UUID
are required for public effect. Physical replacement keeps audit records but does
not transfer mappings to the replacement UUID. Rejection keeps a previous valid
approval; approval of an empty set clears it. Concurrent stale writers get 409.

This catalog currently classifies **property-level** hotel amenities. Room JSON
labels remain literal and cannot fulfill a property-level code. Operators must
review legacy mappings individually; unclassified labels stay visible and usable
through their existing literal flow. No historical data migration or alias merge
is implied by deploying the schema.

Run `python -X utf8 docker/amenity-catalog-smoke.py` only with the isolated
`checkinn-test` clone stack. It verifies the running datasource, migration replay
and legacy fingerprints, real JWT authorization, revisions/parallel proposals,
review/clear/deactivate behavior, search semantics, legacy replacement and audit
retention, then removes only that run's UUID-scoped fixtures.


### Core HTTP errors and read deadlines (STD-026, 2026-11-06)

Hotel/booking JSON endpoints retain their HTTP statuses and successful DTOs. Errors
now include `status`, `error`, `code`, `message`, `path`, `timestamp`, `requestId`
and optional `fieldErrors`; `X-Request-ID` matches the body, with `Cache-Control:
no-store`. Codes distinguish INVALID_REQUEST/VALIDATION_ERROR, UNAUTHORIZED,
FORBIDDEN, NOT_FOUND, METHOD_NOT_ALLOWED, CONFLICT, INVENTORY_NOT_CONFIGURED,
INSUFFICIENT_INVENTORY, DEPENDENCY_UNAVAILABLE/DEPENDENCY_TIMEOUT and INTERNAL_ERROR.
Unexpected 5xx responses never expose exception messages, class names or stack
traces. Legacy String/empty errors are adapted; 204/success bodies remain intact.
Unknown resources are404 and unsupported methods405 (with Allow), rather than500.
Malformed/revoked bearer tokens remain denied401; unavailable revocation storage
in hotel-service is503 and never grants access.

Availability check derives `available` from a single `availableRooms` observation;
its room/hotel/date reads use a repeatable snapshot. It is not a reservation or a
promise that stock will remain unchanged after the response. Hold creation is the
stock authority: insufficient inventory is now409/INSUFFICIENT_INVENTORY, not400.
Consumers must retain legacy error compatibility during rollout, not retry a write
automatically merely because it timed out.

Booking outbound HTTP defaults remain connect3000/read5000ms (`clients.*-timeout-ms`).
Hotel user-profile RPC now uses `clients.user-grpc-deadline-ms` (positive, default5000);
RPC failure is a503 dependency error. This change does not broaden RPC permissions.
The frontend booking/payment/loyalty adapter bounds both headers and body to15000ms,
keeps safe error metadata and never automatically retries mutations. A timeout is
an **unknown outcome**: read the source booking/payment state and reuse an existing
idempotency command where applicable. These are per-call/client deadlines, not a
claim of a distributed end-to-end latency SLA or rollback of an already committed
transaction.

On isolated clones run `python -X utf8 docker/api-error-smoke.py`,
`python -X utf8 docker/hold-concurrency-smoke.py` and existing validation/security/
paid-reservation harnesses. The error harness uses scoped synthetic room/catalog
records, concurrent two-night commits and a deferred trigger restricted to one new
catalog code. Finally removes only that run's trigger/function and fixtures.


### User RPC credential boundary and password reset (STD-020 P0 follow-up, 2026-11-06)

UserService RPCs no longer trust network location or `x-user-id`. Auth-service
attaches a signed, five-minute `auth-service`/`AUTH_SERVICE` identity to register,
login and reset-password calls. Only that exact subject+role may call those RPCs;
end-user ADMIN tokens cannot bypass the HTTP OTP reset flow. Hotel-service attaches
its existing `hotel-service`/`HOTEL_SERVICE` identity for its read-only account
enrichment. GetUserById also allows a verified self or ADMIN user; cross-user reads
and unknown service identities are denied. Revoked/expired/invalid tokens fail closed.
This preserves existing trusted internal consumers; it does not expose service
credentials to the browser or grant a client-supplied role.

Roll out the updated auth/hotel clients **before** enabling the user-service RPC
interceptor. There is no anonymous compatibility fallback. In the local test stack
all three images are updated and health checked before regression tests. Auth/hotel
profile RPC deadlines default to5000ms and must remain positive.

Password reset preserves the existing verify-then-reset UI. The final reset requires
one stored verified, unexpired OTP proof, locks it, consumes it and updates the hash
in one user-database transaction. Commit failure restores proof/password together;
concurrent/reset replay cannot reuse the proof. Missing/expired/unverified/ambiguous
proof is rejected. Email verification updates only its flag so a concurrent request
cannot merge an old detached password over a successful reset. OTP format,10-minute
expiry and5-attempt policy are unchanged; generation uses SecureRandom. There is
no schema migration or historical-user/password modification in this change.

`python -X utf8 docker/user-rpc-security-smoke.py` is restricted to running clones
and Mailpit. It creates random-password synthetic accounts, sends RPC credentials
and payloads through memory/stdin, records status/boolean assertions only, exercises
OTP/replay/concurrency/deferred commit failure and actual client enrichment, then
removes only those accounts/OTPs/profiles, scoped fault objects and its own revoked
credential key. It never resets an existing account, sends real email, logs a
password/token/OTP/hash, or purges a shared database/queue/Redis keyspace.

Full-account field minimization remains separate. Account-wide OTP-reset revocation
is implemented by the approved policy below; individual-token logout still revokes
only the selected token.

### OTP reset: account-wide session revocation

A successful final OTP reset invalidates every prior session for that UUID account.
User/booking/hotel/revenue/regulations check an opaque per-account Redis generation,
including legacy tokens without the additive `sessionGeneration` claim. Accounts
never reset retain their existing valid legacy sessions. Auth signs the generation
captured by user-service while validating credentials under the account row lock;
it must not read a newer generation after validating an old password. Unique JWT
`jti` values preserve separate logout sessions. Machine identities retain their
narrow subject/role checks. HTTP security chains are stateless; a stored HTTP
security context cannot replace a verified bearer. The anonymous debug token
controller has been removed entirely.

The reset transaction locks the account, consumes the verified OTP, writes a new
`auth:session-generation:<UUID>` marker without TTL and waits for local Redis AOF
fsync (`WAITAOF 1 0 1500`) on the same connection before changing the password.
**Redis 7.2+ with AOF enabled and a persistent volume is required** (test stack:
7.4.9). No database schema change is needed. Every UUID-user session fails closed
when the revocation store is unavailable, even with the legacy fail-open option.
Do not expire, evict, flush, or restore old generation markers as ordinary cache:
a marker loss/old backup could make legacy sessions valid again. Coordinate any
Redis disaster recovery with signing-key/session invalidation; AOF confirmation
protects local process restart, not disk loss or stale-backup restore.

Revocation is monotonic: a later DB commit failure rolls back password and OTP,
but never restores the old generation. The old password can then log in again,
issuing a new session. A Redis write/fsync error aborts password reset; a timeout
may already have invalidated prior sessions, which is safe. Do not compensate by
restoring old session generations. This is deliberate fail-closed ordering, not
a claim of a distributed PostgreSQL/Redis transaction.

Deploy compatible token readers in all five services and the auth issuer before
enabling reset in the updated user-service. Drain old replicas before resuming
reset traffic; mixed old readers can accept revoked sessions. Verify AOF/durability
and preserve existing blacklist data. No anonymous fallback is provided.

Verification against isolated clones/Mailpit only:
- `python -X utf8 docker/session-store-integration.py`: opt-in real Redis/AOF and
  PostgreSQL transaction tests, temporary read-only ACL/loopback transport, scoped
  cleanup; no shared keyspace purge.
- `python -X utf8 docker/reset-session-smoke.py`: real login/reset JWTs across all
  five consumers, legacy compatibility, rollback/replay/signature tampering,
  account isolation, individual logout, concurrent login/reset and hard restart
  of the test Redis while retaining its volume. Never run against production.

`session-store-integration.py` supplies clone credentials through child-process
environment only. Integration classes are opt-in with `CHECKINN_SESSION_TEST=true`;
the helper establishes and cleans their isolated transport/fixtures. Existing
application-context tests remain unchanged.


### Public search review summaries (additive)

`GET /api/v1/reviews/summaries?hotelIds=<UUID>&hotelIds=<UUID>` (gateway prefix
`/api/hotel`) accepts 1–100 raw identifiers, deduplicates them, and returns rows in
request order. Only active APPROVED properties appear. Each row contains exactly
`hotelId`, `totalReviews`, `averageRating`; count includes PUBLISHED reviews only,
average is rounded HALF_UP to two decimals. Zero reviews is count0/average null.
Unknown/private properties are omitted, not fabricated as known zero. Bad/missing
IDs or an oversized batch return400. No schema/index migration is required.

One aggregate repository query returns these facts without hydrating review text,
feedback, responses or user profiles. Existing detail statistics/review APIs retain
their contracts. Search uses sequential chunks of at most100 and rejects invalid,
unsolicited or duplicate rows. Failed/missing summaries remain unknown; a selected
guest-rating filter cannot silently turn that failure into empty matches. Browser
credentials are unnecessary for these public aggregates.

`python -X utf8 docker/review-summary-smoke.py` verifies actual clone query/API
behavior, direct+gateway publication/privacy/rounding/input boundaries and legacy
detail compatibility. It reports response-byte and sequential-client timing
observations with data sizes and Compose/curl overhead. This small fixture is not
a throughput benchmark or an SLO. Cleanup targets only the generated property and
review fixtures. Full offer projection, global sorting/pagination and other
inventory/location query baselines remain separate STD-014/025 work.


### Global offer sorting and offset pages

The additive public endpoint is `GET /hotels/offers/page` (gateway prefix
`/api/hotel`). Legacy `/hotels/offers` remains a list with its original shape.
All existing location/name/dates/capacity/price/type/reviewed-code parameters apply.
Additional repeated parameters: `starRatings` (integers1..5), `guestRatings`
(thresholds0..10; OR), `amenities` (exact property-level literal labels; AND).
A comma inside one `amenities` value is preserved, not split into aliases/filters.
No room-only labels are promoted to hotel amenities.

Controls: `page=0` by default (zero-based), `size=20` by default (range1..50),
`sort=DEFAULT|PRICE_ASC|PRICE_DESC|RATING_DESC`. DEFAULT is lexical hotel UUID,
not a popularity recommendation. Other sorts use ascending UUID for ties;
known-unrated hotels sort last by rating and cannot satisfy a guest-score filter.
Invalid controls/filter values return400. Prices come from the same matched room
offer that satisfies occupancy, stock and dates; no client price/inventory guesses.

Response: `content[{hotel,offer,reviews}]`, `page`, `size`, `sort`, `totalElements`,
`totalPages`, `availableAmenities`. Review facts use the published aggregate from
the same read snapshot. All global filters and ordering precede the page boundary;
all totals follow filters. An out-of-range page is empty but keeps the true total.
`availableAmenities` contains observed literal labels from the room-eligible
candidate set before star/score/literal filters and pagination, so moving pages
does not remove filter choices. It contains labels, not per-hotel detail objects.

Each request uses one REPEATABLE_READ database snapshot. Separate offset requests
are not pinned to one historical snapshot: live changes may move rows between
pages. Reload applies current data; the UI resets page on sort/size/filter changes,
keeps URL/back/reload consistent and offers return-to-first on an empty stale page.
Search consumes server pages and review facts together, without browser filtering
or extra per-hotel review/profile calls. API errors remain errors with retry.

This bounds returned hotel content, not the server candidate scan: the current
matching pipeline still maps candidates and reads dated inventory before offset
selection. Broader projection/query/throughput work remains STD-025; no unsupported
latency SLO or distributed snapshot guarantee is claimed.

`python -X utf8 docker/search-pagination-smoke.py` uses exact synthetic clone
hotel/room/review/amenity fixtures to verify direct+gateway global sort/ties/counts,
dated supply/capacity/price consistency, invalid input, literal comma binding,
publication and legacy list compatibility. Reads preserve inventory; cleanup
removes only those fixture UUIDs. Do not run the smoke script against production.


### Canonical text encoding and rolling compatibility

HotelResponse and RoomTypeResponse now include additive `textEncoding: PLAIN_V1`.
Text is ordinary JSON string content, including intentional quotes, Unicode,
multiline text and literal null/undefined strings. Real optional nulls remain null.
Address/capacity/amenities remain object/object/array as before; no schema migration.
MapStruct JSON helpers are qualified so they only serve explicit JSON-column
expressions, not implicit conversion of every scalar String.

Roll out the compatible frontend adapter first, then the PN-tagged backend and
drain old replicas. Frontend supports absent-tag responses from the old generated
mappers: decode exactly one proven encoding layer for hotel scalar/nested city
and room name fields. Manual policy/FAQ/amenity and room-description text is
already plain even in the old contract. Never recursively strip quotes, interpret
plain null-like strings as null, or guess an unrecognized encoding version.
Existing address-object compatibility remains bounded and does not decode its
interior text fields. The compatibility fallback is deliberately retained.

This fixes DTO encoding, not a claim that JSONB+String is inherently invalid.
Aggregate-only clone audit and actual Hibernate API writes prove current JSONB
shapes. Do not auto-strip existing quoted database names: historical encoding
artifacts and intentional punctuation need provenance/manual review. No automatic
historical-data rewrite or migration is included.

`python -X utf8 docker/canonical-text-smoke.py` verifies actual validated owner API
writes, canonical direct/gateway text/shape/version, and real frontend Node
adapters against that verified test gateway's host port. It records assertions,
not data/credentials; exact synthetic cleanup also verifies existing hotel/room
fingerprints remain unchanged. Browser tests separately verify literal card/modal
rendering and description display. Use isolated clones only.

### Room facts and owner mutations

Unknown capacity, configured stock and optional descriptive metadata remain null;
zero children and explicit false breakfast are known values. Dated availableRooms
is never a replacement for configured totalRooms. Public selection requires known
positive price/stock and valid core capacity. Owner edits send only changed fields;
a description-only edit does not rewrite price, capacity or stock. Existing six
capacity fields roundtrip; descriptive metadata never changes booking prices.
Unknown historical stock requires review, rather than assigning an invented count.

Room update/activate/deactivate use the existing pessimistic RoomType row lock in
their transaction, shared with hold creation. This prevents Hibernate full-row
flushes from overwriting a concurrent price/stock change and makes the stock
no-decrease guard evaluate the committed current value. Explicit client updates
still replace the requested field; this is not optimistic versioning for stale UI
payloads or a global distributed transaction guarantee.

On verified checkinn-test clones only, run:

```powershell
python -X utf8 docker/unknown-room-facts-smoke.py
python -X utf8 docker/room-mutation-concurrency-smoke.py
```

The latter uses synthetic fixtures and scoped temporary trigger/advisory barriers
to observe real PostgreSQL blocking between two actual owner API requests. Cleanup
drops only its own objects/rows and checks existing hotel/room fingerprints. It
does not run against production or print credentials.

### Dated inventory read budget (STD-025)

`getAvailableRoomCount` reads configured stock and publication, then one scalar
MAX(held + booked) aggregate over [checkIn, checkOut). Missing dated rows mean no
recorded load; they are not created by a read. It retains the repeatable-read
snapshot and clamps the result to 0..configured stock. Counters widen to long
before addition; held/booked maxima from different nights are never combined.
Hold/confirm/release locks and mutations remain separate and unchanged.

```powershell
python -X utf8 docker/availability-range-integration.py availability-range-integration
```

This opt-in test boots JPA repositories only against a verified checkinn-test clone
through a temporary loopback transport. No application jobs or provider clients
start. Fixtures exist only inside a rolled-back PostgreSQL transaction; schema
creation is disabled. Hibernate Statistics measures prepared statements: 1-night
and 30-night single-room reads both use 3 statements (room, parent, stay aggregate),
versus 32 previously for 30 nights. This is a query-count result, not a latency SLO
or a claim that the complete search candidate pipeline is optimized. Default
unit runs skip the environment-dependent integration test; run it explicitly.


Selective location search now filters with escaped case-insensitive contains in
repository queries and fetches each matched city's province in the same query.
It retains literal Unicode labels, stable parent IDs and province/city grouping;
percent/underscore/backslash in input remain literal. No accent-folding, aliasing,
arbitrary limit, or new index is inferred. Explicit all-locations remains a catalog
API. On the measured selective fixture, loaded entities decrease from214 to4;
this is not a no-table-scan or latency claim.

```powershell
python -X utf8 docker/availability-range-integration.py location-search-integration location
python -X utf8 docker/location-search-smoke.py
```

The former is another opt-in actual JPA test with rollback and two-query/loaded
entity budgets. The latter checks direct/gateway lookup and legacy text-location
hotel offers with scoped fixtures and unchanged existing-record fingerprints.


Paged offers use internal eligibility/filter facts before the global page boundary,
then map the complete public hotel DTO only for selected content. Internal facts
are never emitted as partial public representations. Off-page hotel/room media,
policy, FAQ, city/address mapping is avoided; global inventory/review/filter/facet
semantics and the final response shape remain intact. The legacy list endpoint
continues to use full DTOs. This is not SQL LIMIT/projection across the entire
candidate pipeline: room/facet reads are grouped by published property IDs, dated
availability is grouped by eligible room IDs, and selected amenities can be read again during
full mapping. Invocation-budget unit tests are not reported as measured SQL SLOs.


Paged candidates now batch dated inventory reads: one room query, one parent
publication query, and one grouped peak-load query per at most500 unique eligible
room IDs. This is an internal SQL parameter chunk size, not a result cap. All
requested IDs and parent publication/configured stock are validated; missing rooms
or invalid inventory fail rather than returning partial/guessed counts. Undated
offers remain unverified (availableRooms/checkedAt null). Snapshot matching never
falls back to single-room reads or treats a missing snapshot entry as sold out.
Legacy single-room/list APIs remain compatible. The opt-in range JPA test also
checks3-room outcomes8/3/10 and an actual3-statement bulk budget (previous loop7,
with shared-parent first-level cache reuse). Unit501-room coverage verifies the
chunk boundary does not truncate results; it is not a real501-room load test.


### Persisted counter/hold safety

Malformed stored counters are not repaired automatically. Single and grouped
availability aggregates detect either held<0 or booked<0 even when their sum is
positive; reads fail409 with INVENTORY_INCONSISTENT rather than advertising a
configured count. This validation shares the existing aggregate query/budget.
Positive overcommitted load still reads as zero supply. Holding widens subtraction
before comparing quantity. Confirm refuses already-overcommitted load; positive
release/cancel can reduce load and retain the existing unknown-stock compatibility.
Persisted zero/negative hold quantity is rejected before state/counter mutations.
Release checks the held bound before subtraction, so corrupt negative values
cannot overflow into positive stock. Existing terminal idempotency is preserved.

These safeguards concern malformed persisted data; they do not establish that
healthy valid booking requests produce such values or that production has them.
Keep malformed records for reviewed repair using trusted source data. No automatic
backfill, new fee/payment policy, destructive migration, or production write is
included. Cleanup isolates each expired hold so one bad record does not stop the
remaining holds from being processed.

```powershell
python -X utf8 docker/inventory-counter-safety-smoke.py
python -X utf8 docker/availability-range-integration.py inventory-counter-range-integration
```

The native harness inserts only exact scoped malformed fixtures in verified clones,
checks authorized API conflict/unchanged-state behavior, and removes them while
verifying existing-record fingerprints. It never repairs historical data.


Province/city candidate hotel lookup is batched by stable city IDs with the same
active/APPROVED conditions; old single-city lookup remains compatible. Room and
literal facet facts for published candidates now use two JPA queries per at most500
properties (active rooms plus active category/item scalar projection). There is no
per-property lazy room/category/item read in this phase. Candidate facts never
become partial public DTOs: final selected hotels still use the full mapper. No
reviewed amenity codes are invented by raw-label projection; the existing validated
catalog eligibility and reviewed-code full response remain separate authorities.
Optional code-filter matching still has its previous per-property lookup until
its own measured/regression-tested change. No full-search latency SLO is inferred.

```powershell
python -X utf8 docker/availability-range-integration.py candidate-facts-integration candidates
```

This actual JPA test measures the candidate phase only (two hotels6→2 statements),
excluding initial hotel lookup/final selected detail/JDBC reviewed-code reads.
Fixtures verify inactive exclusions, literal comma/Vietnamese labels and per-hotel
room/capacity isolation. They roll back without starting application jobs.

### Reviewed legacy room stock (07/11/2026)

Apply `sql/room-inventory-review-v1-20261107.sql` to the reviewed HOTEL database
before deploying the updated hotel service. The script creates two additive audit
tables/indexes; it does not seed approvals, backfill counts or change bookings.
Replay was tested twice on the isolated clone with unchanged room fingerprints.
Keep the tables/audit if rolling application code back; do not drop production data.

OWNER proposes a positive room quantity with evidence/source in the room editor.
ADMIN reviews from `/admin/inventory-reviews`, with a mandatory decision reason.
Both operations use the displayed revision. A superseded/stale/replayed request
cannot be approved. Proposal never changes stock. Approval atomically updates only
configured quantity and review metadata, using the same room lock as inventory
holds and room edits. It rejects changed snapshots, negative counters, and counts
below the maximum combined held+booked on any recorded night. This conservative
legacy verification does not introduce date-effective capacity or rewrite history.

Review-managed quantities cannot be changed through the old room update API;
unchanged quantities/other edits and unmanaged legacy behavior remain compatible.
Unknown counts require sourced proposal and approval. Existing values such as10
remain unverified until humans review them; no value is automatically declared
wrong or trusted. Pending new proposals preserve an unchanged previously approved
quantity. An out-of-band quantity change makes the verified flag false.
Actual physical counts and source review remain human work, not test fixtures.

```powershell
python -X utf8 docker/room-inventory-review-smoke.py
```

The harness verifies the running clone before inserting scoped synthetic fixtures,
checks backend permissions, revisions, concurrent administrators, ledger bounds,
deferred-commit rollback, audit and exact cleanup. Never run it against production.

### Auth failure and validation contract (07/11/2026)

Auth logs exclude raw identity/credentials/OTP/JWT/provider payload and throwable
causes. OTP proxy preserves plus aliases, keeps known invalid proof false, and
reports unavailable outcomes503 instead of success or credential errors. Account
RPC infrastructure faults also return UNAVAILABLE; known business rejections keep
their existing contract. Reset commit faults are503/successfalse and leave password
and proof unchanged. ValidateToken RPC now applies the same logout/generation gate
as the resource consumers; Redis failure is UNAVAILABLE without issuing claims.
These changes do not claim User REST/service/notification logging is fully reviewed.

```powershell
python -X utf8 docker/auth-validation-smoke.py
python -X utf8 docker/reset-session-smoke.py
python -X utf8 docker/user-rpc-security-smoke.py
```

Run these sequentially on the test stack with Mailpit. Reset harness deliberately
crashes/restores test Redis and verifies AOF plus all six token-validation surfaces;
it never prints raw application logs or generated private inputs. Latest actual
acceptance:11 validator,117 reset,46 User RPC assertions passed. Auth-session fresh
retry33 passed; first registration failure remains recorded with undetermined cause.

### Historical working-tree checkpoint (07/11/2026, before final review)

Both repositories currently use `fix/user-otp-boundary`; earlier batch branches
carried the same uncommitted changes forward. They are not separate ready-made PRs.
Review the complete working tree, including new untracked source/tests/SQL, before
committing. No staging/commit/push was performed. The two pre-existing `.idea`
changes were preserved and should be reviewed separately from application code.
Local `.env` files remain ignored; runtime logs/build outputs are outside the
pending application changes.

Review in these dependency groups:

1. Auth/User plus session validators in resource services: reset proof, shared
   generation/revocation, internal RPC authorization, removal of debug token issuer,
   safe account/OTP errors and logs; corresponding NextAuth/custom session changes.
2. Booking/payment: durable paid/onsite inventory outcomes, recovery, validation and
   client payment-state interpretation. A paid receipt alone cannot promise a room.
3. Hotel/search: unknown facts, transaction locks/counter checks, global pagination,
   bounded candidate/review reads, stable location/amenity contracts, and reviewed
   OWNER/ADMIN physical inventory workflow; associated frontend forms/filter state.

Additional SQL introduced by these pending changes must be reviewed in its correct
database **before** deploying the new backend:

| Database | Additive scripts under `docker/sql` |
| --- | --- |
| HOTEL | `amenity-catalog-v1-20261106.sql`, `room-inventory-review-v1-20261107.sql` |
| BOOKING | `paid-reservation-v1-20261105.sql`, `inventory-review-audit-20261106.sql` |

Keep prior baseline migrations described above. Do not run HOTEL scripts against
BOOKING or infer rollout from Hibernate updates in the clone. No production schema
or data was changed. Do not discard audit/financial tables to roll application code
back; retain pending work and reconcile its authoritative state.

Remaining findings are explicit follow-up scope, not half-written features in this
checkpoint: real legacy physical counts/source review; provider-specific settlement/
refund integration and full recovery/outbox contracts; optional reviewed-code search
fan-out/full-load SLO; notification SMTP failure propagation and payload-safe retry/
DLQ logging. Notification source was inspected but not modified in this checkpoint.
Auth/User log probes do not certify the notification worker's logs.

Final checkpoint verification: the selected offline six-module package command
passed673 executed tests (User99/Auth47/Hotel274/Booking227/Revenue18/Regulations8),
with five opt-in integrations skipped explicitly. Environment-dependent
ApplicationTests remain unchanged and excluded from this selected command; they
are not counted as passes. Final User OTP runtime14, User RPC46 and extended
reset117 assertions all passed on fresh fixtures after all test services became
healthy. User OTP tests check safe503 through Auth's global HTTP error contract
and explicit503/verifiedfalse at the User DTO boundary, plus rollback and private
account log probes. Account-email marking and intermediate proof verification
retain their existing separate transactions; no combined atomicity is claimed.

```powershell
python -X utf8 docker/user-otp-boundary-smoke.py
```

The workspace-root PROJECT_STANDARDIZATION_PLAN.md is outside both Git repos;
its local update is not automatically pushed with either repository. This README
and the frontend tests README retain the operational checkpoint inside Git.


## Final review and PR preparation (07/11/2026)

See [REVIEW_2026-11-07.md](REVIEW_2026-11-07.md) for the final branch order,
fresh test results, ownership exclusions and current frontend build blocker.
The historical uncommitted checkpoint above is superseded by that review.

## Review contract checkpoint (09/11/2026)

See [hotel review checkpoint](../hotel-service/REVIEW_CONTRACT_2026-11-09.md).
Branches in both repos: `fix/review-contract-consistency`. Apply HOTEL
`sql/review-response-integrity-20261109.sql` before new writers, then deploy backend
`GET /api/v1/reviews/me` before frontend. The additive script rejects duplicate
replies and preserves existing orphans with NOT VALID FKs; no automatic cleanup.

Hotel304 executed tests PASS +8 opt-ins skipped; PostgreSQL/JPA4 PASS separately;
rebuilt healthy hotel image native HTTP/gRPC23 assertions PASS, including8 racing
HTTP replies → one201 + seven409. Only postgres-test/redis/rabbitmq/eureka/hotel
were started for this batch; no place/OSRM or production migration was involved.

```powershell
python -X utf8 docker/availability-range-integration.py review-history-final reviews
python -X utf8 docker/review-response-smoke.py
```

These runners require the verified isolated checkinn-test clone. Existing2 reply
and3 feedback orphans remain unchanged and need a separate retention decision.
After verification the five containers started for this batch were stopped;
their containers/volumes/data remain intact. Restart the clone before rerunning.

## Hotel policy/FAQ consistency (09/11/2026)

See [hotel content checkpoint](../hotel-service/HOTEL_CONTENT_2026-11-09.md), branch
`fix/hotel-content-consistency` in both repos. No new schema migration is needed.
Deploy backend validation/parent locking and embedded update support before the
frontend adapter/forms. Null whole-list replacement is invalid; explicit[] clears.

```powershell
python -X utf8 docker/availability-range-integration.py hotel-content-final content
python -X utf8 docker/hotel-content-smoke.py
```

Actual clone/JPA7 cases and rebuilt hotel native HTTP24 assertions passed, including
eight-way races per collection. The native runner requires only the verified hotel
test clone and uses fresh synthetic hotels/categories; it does not write production
or place data. Final fixtures never copy contacts/licenses/documents from existing
hotel rows. Unit/package317 executed PASS +14 opt-ins skipped are separate evidence.
After verification, the five test containers were stopped with volumes/data kept.
Docker Desktop was restored to its initially-stopped state after checking that no
containers remained running. Restart Desktop and the clone before rerunning.

## Public catalog RPC contract (09/11/2026)

See [catalog RPC checkpoint](../hotel-service/CATALOG_RPC_2026-11-09.md).
Current branch `fix/catalog-read-contract` carries the uncommitted content batch
above plus the new RPC fixes. No schema/proto migration or new frontend deployment
is required. Only the isolated hotel test stack is needed:

```powershell
python -X utf8 docker/availability-range-integration.py catalog-media-final catalog
python -X utf8 docker/catalog-rpc-smoke.py
```

Hotel344 executed PASS +17 opt-in skipped/JAR success; separate actual PostgreSQL4
cases and rebuilt-image native gRPC/HTTP20 assertions passed. Room/image reads use
at most3 SQL statements for1/12 rooms, versus5/38 before fixing N+1. No place,
provider storage, booking/payment mutation or production database was involved.
The five test containers and then Docker Desktop were stopped after verification;
volumes/data were retained. Restart the designated clone before rerunning.

## Amenity writes and mapping compatibility (10/11/2026)

See [amenity write checkpoint](../hotel-service/AMENITY_WRITES_2026-11-10.md).
Branch `fix/amenity-write-contract` retains the two preceding uncommitted batches.
No new migration; deploy backend validation/embedded support before frontend.

```powershell
python -X utf8 docker/availability-range-integration.py amenity-write-green amenity-writes
python -X utf8 docker/amenity-write-smoke.py
```

Hotel360 executed PASS +24 opt-ins skipped/JAR success; actual PostgreSQL7 and
rebuilt hotel HTTP29 assertions passed separately. Identical raw-label replacement
still creates new IDs without auto-approval and retains existing mapping history,
as required by the catalog migration. All writes/cleanup use synthetic fixture IDs
in the verified checkinn-test clone, not production or place data.
After verification those five test containers were stopped with data/volumes kept.
Docker Desktop was already running at entry and remains running; no engine or
machine shutdown occurred. Start the designated clone before rerunning.


## Media metadata and draft lifecycle checkpoint — 10/11/2026

See [MEDIA_METADATA_2026-11-10.md](../hotel-service/MEDIA_METADATA_2026-11-10.md)
and root plan72. On the verified running test overlay, after rebuilding hotel:

```powershell
python -X utf8 docker/availability-range-integration.py media-metadata-green media-metadata
python -X utf8 docker/media-metadata-smoke.py
```

Actual PostgreSQL10/10 and rebuilt native HTTP16/16 PASS; full hotel suite364
executed PASS +32 skipped/JAR success. Provider upload/delete are MOCKED only in
the JPA suite and assert no DB transaction during I/O; native checks never invoke
cloud writes. Local metadata atomicity does not imply distributed cloud atomicity.
Drafts with any room (even inactive) return409, per the user's explicit rule.
No schema or data migration. Branches contain prior uncommitted checkpoints.

After these runs the five started test containers were stopped, preserving data
and volumes; start the designated clone again before rerunning. Docker Desktop
was already running and remains running. No machine shutdown or commit/push.
## Event outbox and cash reporting V1 (07/11/2026)

Historical implementation checkpoint before the final review and branch split:
The new producer commits event snapshots in the SAME PostgreSQL transaction as
booking/payment state. Recovery transitions and scheduled transitions participate;
there is no source after-commit broker-send gap. The worker publishes persistent
messages with mandatory routing and correlated publisher confirms, preserves one
pending predecessor per booking, and retries an unknown/failed outcome. An event
keeps its ID/version across restart and a broker-accepted/local-commit failure.
Versions are monotonic ordering positions, with legitimate gaps after rollback.

Revenue applies source versions rather than arrival/receive time. Legacy events
use their source timestamp; equal-position conflicts, missing facts and invalid
new transaction metadata are durably REVIEW_REQUIRED, not silently overwritten.
One current projection per booking is enforced after a duplicate audit. An inbox
receipt, cash movement and projection share the consumer transaction. Notification
SMTP is still at-least-once: a broker replay can deliver another email after SMTP
accepted an earlier attempt; no exactly-once email claim is made.

### Apply schema/topology before coordinated deployment

Additive scripts, in their own databases (never generic destructive schema.sql):

| Database | Script under `docker/sql` |
|---|---|
| BOOKING | `booking-event-outbox-v1-20261107.sql` |
| BOOKING | `booking-transaction-time-v1-20261107.sql` |
| REVENUE | `revenue-event-receipts-v1-20261107.sql` |
| REVENUE | `revenue-source-versions-v1-20261107.sql` |
| REVENUE | `revenue-cash-transactions-v1-20261107.sql` |
| REVENUE | `revenue-history-gaps-v1-20261107.sql` |

All six replayed twice on verified clones. Receipt migration refuses ambiguous
pre-existing duplicate booking projections; it never deletes or chooses a winner.
Legacy source version/identity remain NULL. No historical cash rows are invented.
Keep these additive tables/financial history on application rollback.

`docker/rabbitmq/definitions.json` additionally declares revenue's booking binding,
durable dead-letter exchange/queue, and a scoped `revenue-quarantine-v1` policy.
The policy adds DLX to existing revenue queues without changing their declaration
arguments or deleting/recreating queues. Import/verify it for the correct vhost
before deploying consumers with bounded retry. The checked-in policy targets
`checkinn` and default revenue queue names; adapt the deployment policy if those
names differ. Never replace a production broker's users/credentials from fixtures.

On the isolated local stack the actual command was:

```powershell
docker compose -p checkinn-test --project-directory docker --env-file docker/.env --env-file docker/.env.test -f docker/docker-compose.yml -f docker/docker-compose.test.yml --profile app exec -T rabbitmq rabbitmqctl import_definitions /etc/rabbitmq/definitions.json
```

Deploy revenue before booking so the expanded event contract is understood. Then
deploy booking's transactional producer and compatible notification. Scoped `up`
commands use `--no-deps --wait` and do not manage unrelated routing/place services.

### Approved reporting policy and honest legacy limits

User-approved policy: keep CREDIT and DEBIT as separate immutable transactions;
report each on its actual transaction day. Full-payment V1 permits one credit and
one full refund per payment identity. Re-emitting a financial receipt with another
outbox ID cannot charge/report it twice. Conflicting identity/amount/time or partial
refund facts require review; partial settlement is not silently treated as full.
An out-of-order refund does not discard the later-arriving older credit movement.

New events carry payment identity, transaction reference and an explicit Instant.
Completed source receipts derive this Instant in the same process that records the
receipt. No refund timestamp is inferred from the original payment timestamp. The
provider refund adapter remains unavailable. Opt-in internal demo execution is now
accepted as described above; a consumer/internal completion is not proof that a
provider settled a refund.

Report dates are inclusive civil dates in `Asia/Ho_Chi_Minh`; database selection
uses an Instant start inclusive/end exclusive. UI month/day/negative cash charts
use the same calendar. Do not change `reporting.zone` independently of the matching
frontend calendar contract. Numeric API response shapes remain compatible, with
an additive owner-summary `commissionRate` fraction (0.23 displays as23%). A
booking count counts distinct bookings with a CREDIT in the selected period.

Commission/net-after-fee figures retain the existing current-rule calculation
and are labelled estimates, not settled platform payouts. One authoritative rate
is fetched through the bounded HTTP client per summary; unversioned cache events
and a hardcoded10% are not a reporting authority. Missing authority/occupancy
returns a dependency error, never a fabricated rate or0% occupancy.

Latest legacy payment projections do NOT reconstruct transaction history. Known
legacy or conflicted cash scope returns503 `REPORT_RECONCILIATION_REQUIRED`;
financial screens show that condition without empty/zero success. Actual historical
receipts and reviewed provenance are needed before those scopes can be certified.
The separate gap manifest survives a newer source projection; changing an event
version cannot clear evidence of missing history. Resolution requires an actor and
nonempty reviewed evidence. The manifest contains no inferred money/date. Native
`revenue-history-gap-smoke.py` red->green4/4 verifies this invariant.
No production historical data was changed or backfilled. Do not remove the gate
or infer transaction dates solely from old receive-time/latest-state records.

### Regressions and measured READ baseline

```powershell
python -X utf8 docker/availability-range-integration.py amenity-bulk-final amenities
python -X utf8 docker/availability-range-integration.py revenue-cash-integration revenue
python -X utf8 docker/availability-range-integration.py booking-outbox-integration outbox
python -X utf8 docker/booking-events-smoke.py
python -X utf8 docker/revenue-broker-smoke.py
python -X utf8 docker/revenue-history-gap-smoke.py
python -X utf8 docker/search-read-baseline.py
```

The integration runner only forwards verified test PostgreSQL to loopback, uses
JPA/JDBC transactions, rolls back or deletes exact generated fixtures, and never
prints database credentials. The booking smoke deliberately restarts ONLY test
RabbitMQ/booking, and injects commit faults scoped to generated UUIDs. Run it
alone. It verifies actual broker replay and the real authorized cash-report API.
The revenue smoke uses a separate disposable vhost/worker and retains malformed
or exhausted messages in its DLQ. DLQ/inbox/cash payloads contain private data;
operator-only review and controlled retention are required. Creation compensation also runs after a confirmed transaction rollback, including
a commit failure outside the method body; committed/UNKNOWN completion never
releases a potentially valid hold. Failed cleanup retains the existing inventory
TTL/points recovery safety net. Logs record safe
phase codes, not raw exception bodies, email/OTP or arbitrary message headers.

Evidence: booking event native33/33 PASS; revenue broker9/9 PASS; actual JPA
outbox1 and ordered/cash projection1 PASS; reviewed amenity API79/79 PASS. The
selected default package suites deliberately skip opt-in integrations; they do
not count as integration passes. Full module totals are recorded in plan62–64.

READ baseline:24 hotels,48 active room types,2-night stay, page size5/24 global
matches;10 sequential +8 requests at concurrency4. All18 HTTP responses, price
ordering and dated counts correct; no availability rows created by READ. Windows
Docker-exec/curl-inclusive p50=713.8ms, p95/max=837.1ms, warmup=1114.2ms. This is a
small measured local fixture baseline, not a production load/SLO certification.
Reviewed-code matching has actual PostgreSQL3→1 SQL and501 IDs→2 bounded queries.

Standard frontend build remains blocked by upstream `NearbyPlacesSection.tsx:161`
`showDistance` props. No place source or typecheck bypass changed. New report UI
was tested using its actual Next dev server; this is not a green production build.

Payment transaction timestamps are explicit instants. VNPay's HMAC-covered
`vnp_PayDate` is parsed strictly as its GMT+7 transaction time; delayed callbacks
do not move cash to the arrival day. Malformed provided dates return400, replay
with a conflicting known date409. The optional GET field may be absent: the
receipt remains compatible but cash reporting requires reconciliation rather
than inventing a date. Legacy `paid_at` is never used to backfill transaction
time. Onsite receipts record their actual local acceptance instant. Native33
cases include signed delayed/invalid/replayed callbacks and actual date-scoped
ledger/report reads, without contacting VNPay. Official field contract:
[GET/hash fields](https://sandbox.vnpayment.vn/apis/docs/chuyen-doi-thuat-toan/changeTypeHash.html)
and [transaction time spec](https://sandbox.vnpayment.vn/apis/files/VNPAY%20Payment%20Gateway_Techspec%20Post%20method%202.1.0-VN.pdf).


### Final event/reporting review

See [REVIEW_EVENTS_2026-11-07.md](REVIEW_EVENTS_2026-11-07.md) for review fixes,
fresh validation, the separate PR scopes and coordinated deployment requirements.
The older checkpoint results above remain historical.

## Bus and tour catalog (transport-and-tour-catalog, 25/11/2026)

Two new inventory providers for package trips. Neither takes payments: bus seats and tour slots are sold only
through the order layer (`trip-order-saga`), which calls them over the shared `checkinn.leg.v1.LegProvider` gRPC
contract (`src/main/proto/leg_provider.proto`, one copy per service, append-only).

- **Ports:** transport-service HTTP 8093 / gRPC 9100, tour-service HTTP 8094 / gRPC 9101. 9094, 9098 and 9099 stay
  reserved for the canonical smoke overlay.
- **Gateway:** `/api/transport/**` and `/api/tours/**`, path passed through unchanged.
- **Roles:** `TRANSPORT_OPERATOR` and `TOUR_OPERATOR`. Only an admin grants them, with
  `PUT /api/user/admin/users/{userId}/role` (CUSTOMER ↔ operator only; the user's sessions are rotated).
  Self-registration cannot pick them. Apply the user role constraint first: Flyway `V6__operator_roles.sql` on the
  default profile, or the reviewed `sql/user-operator-roles-v1-20261125.sql` on canonical databases.
- **gRPC caller:** leg operations accept only a service JWT with subject `order-service`, role `ORDER_SERVICE` and
  `aud` equal to the provider name, lifetime at most 5 minutes. User tokens get `PERMISSION_DENIED`.
- **Databases:** both use Flyway with `ddl-auto: validate`. On the host stack create `checkinn_transport` and
  `checkinn_tour` once (empty); see `.env.example`. The Test overlay creates them on `postgres-test` with the
  `travel-db-init` container, so no clone is needed.
- **Events:** operator departure cancellations and tour departures that miss their minimum group size publish
  `LegCancelledByProvider` (routing key `leg.cancelled_by_provider`) through each service's outbox with publisher
  confirms. Providers also declare the durable queue `order.leg-cancellations`, so events are kept until
  order-service exists.
- **Concurrency invariants:** a bus seat is never held or sold twice (partial unique index on active
  `seat_allocations`); tour `held + sold` never exceeds capacity (guarded UPDATE plus CHECK). Every write path locks
  departure → holds → allocations.
- **End of sale:** a bus leaves search, seat map, quote and hold 30 minutes before departure (`TRANSPORT_SALES_CUTOFF`, default `30m`), while its
  status stays `SCHEDULED`. A seat held before that can still be confirmed until the bus leaves. A tour sells until the end of its cutoff day.

Smoke checks (test overlay only, synthetic fixtures removed afterwards): `python -X utf8 docker/transport-smoke.py`
and `python -X utf8 docker/tour-smoke.py` after `./stack.ps1 -Test -Action Up -Scope App`. They call the LegProvider
gRPC ports through `fullstorydev/grpcurl` with a synthetic `ORDER_SERVICE` token. Their provider-cancellation events stay
in `order.leg-cancellations` until order-service consumes and ignores them. Demo listings: `python docker/travel-seed.py`
(`--purge` removes them), described under "Demo bookings, community, buses and tours".

Run the module tests from the backend root (`mvn -pl transport-service,tour-service test`). The inventory and gRPC
integration tests start a disposable `postgres:16-alpine` through Testcontainers 1.21.4 (1.20.x cannot talk to
Docker Engine 29) and are skipped when Docker is not running. They never use the host or Test databases.


Order saga check (test overlay only): `python -X utf8 docker/order-saga-smoke.py [--only seat-taken,duplicate-ipn]` with the App scope
up and `VNPAY_TMN_CODE` / `VNPAY_HASH_SECRET` set in the Test overlay. The overlay leaves the secret empty, so the runner exports a
throwaway `VNPAY_HASH_SECRET` (and `VNPAY_TMN_CODE`) in the shell, never in a file, for the order-service and booking-service
rebuild/restart under `-Test` and for the script run (the script signs its own IPN callbacks with that secret; nothing
reaches VNPay). It builds its own bus, tour and hotel fixtures and injects faults only through public means: a rival order takes the seat,
a provider hold is aged in the provider's test database, hotel-service is stopped and restarted (`confirm-timeout`), the tour operator
cancels a departure, the same IPN is replayed and the same `LegCancelledByProvider` message id is republished through the RabbitMQ
management API. Run the stack wrapper from the backend checkout whose compose defines order-service (the worktree when the
merge is not yet in the main checkout); a comma service list needs
`pwsh -Command "./stack.ps1 -Test -Action Up -Scope App -Service order-service,booking-service"`. After re-Up of order-service
wait for Eureka and the gateway (about 2 minutes; trip creation answers 503 until then).
Run `tour-cancelled` before `duplicate-event`. Teardown and the start of each run remove every row of the
"Order smoke coaches" / "Order smoke tours" operators, so rows from an interrupted run are cleaned up too.


## Review loyalty rewards (05/12/2026)

A published hotel review earns a flat number of loyalty points (`REVIEW_REWARD_POINTS`), once per booking.
hotel-service writes a durable task (`review_reward_tasks`) in the same transaction as the review, and a worker
calls user-service over gRPC (`GrantReviewReward` / `RevokeReviewReward`). Deleting the review revokes the points
and may leave a negative available balance (debt). A rewritten review for the same booking earns nothing
(`BLOCKED_BY_REVOCATION`). Booking points are unchanged.

### Deploy order

regulations-service, then user-service, then hotel-service, then the frontend. Each step is additive and can run
before the next one ships: nothing reads the new regulation until user-service is deployed, user-service RPCs stay
unused until hotel-service ships, and with `REVIEW_REWARD_POINTS` absent or `0` hotel-service records zero-point
receipts. Roll the user-service image before hotel-service: a hotel worker that reaches an older user-service
gets `UNIMPLEMENTED` and retries until user-service is upgraded.

### Schema steps

| Service | Legacy (`db/migration`) | Canonical (`db/canonical`) | Content |
| --- | --- | --- | --- |
| user-service | `V7__review_reward_commands.sql` (Flyway on the default profile) | `V2__review_reward_command_types.sql` | `loyalty_commands.command_type` accepts `REVIEW`, `REVIEW_REVOKE`; legacy `points_transactions.transaction_type` widened to `varchar(32)` |
| hotel-service | `V7__Review_Reward_Tasks.sql`, applied manually like V4-V6 (hotel-service has no Flyway on the legacy runtime) | `V2__review_reward_tasks.sql` | new table `review_reward_tasks` |

- Test overlay (canonical): apply the pending files before starting the services, then verify:
  `python -X utf8 docker/migrate-test-canonical.py --dry-run` then `python -X utf8 docker/migrate-test-canonical.py`,
  then `.\docker\stack.ps1 -Test -Action Up -Scope App`.
- Hosted canonical projects go through `tools/supabase-runner` (reviewed hash `v2Sha256` per owner). After the
  hotel-service file, re-run the runtime grants: `review_reward_tasks` needs DML for the runtime role
  (`db/security/runtime-grants.sql`, regenerated by `prepare-role-review.py`).
- Legacy hotel databases: apply `V7__Review_Reward_Tasks.sql` by hand before deploying hotel-service; the SQL is
  `IF NOT EXISTS`, so a rerun is safe.
- Tables are additive. No existing row is rewritten, and no backfill exists: reviews written before the release earn
  nothing.

### Enabling

The seed value is `0` (off), and only empty regulation stores are seeded, so an existing environment has no key
until an admin creates it. An ADMIN sets the launch amount (20 points = 10,000 VND at the default redemption rate)
through the regulations admin API, with the current `version` from `GET /api/regulations/REVIEW_REWARD_POINTS`
(a missing key is created with any version):

```http
PUT /api/regulations/REVIEW_REWARD_POINTS        (Authorization: Bearer <admin token>)
{ "regulationKey": "REVIEW_REWARD_POINTS", "name": "Review Reward Points", "value": "20",
  "description": "Loyalty points granted for a published review; 0 means off.", "active": true, "version": <current> }
```

The value must be a whole number >= 0; anything else is `400`. Check what the services see with the public
`GET /api/regulations/typed/review-reward` (`{ "points": 20 }`; `0` when the key is missing or inactive). user-service
reads the value on every grant, so the change applies to the next task without a restart. The amount is read when
the task is processed, not when the review is written.

### Worker properties (hotel-service)

| Property | Default | Meaning |
| --- | --- | --- |
| `review-rewards.worker.enabled` | `true` (also when missing) | `false` does not create the worker: tasks stay `PENDING`, reviews still publish |
| `review-rewards.worker.interval-ms` / `initial-delay-ms` | `5000` / `15000` | polling pass and first delay |
| `review-rewards.worker.batch-size` | `20` | tasks per pass |
| `review-rewards.worker.lease-seconds` | `120` | a claimed task is not due again until the lease ends (crash recovery); startup fails unless it exceeds 3 times `clients.user-grpc-deadline-ms` (default 5000) |
| `review-rewards.worker.base-backoff-seconds` | `30` | first retry delay; doubles per attempt, capped at 1 hour |
| `review-rewards.worker.purge-interval-ms` / `purge-initial-delay-ms` | `3600000` / `60000` | purge of `DONE` tasks older than 90 days |

Set them as environment variables (relaxed binding), for example `REVIEW_REWARDS_WORKER_ENABLED=false`. Network
errors and `UNAVAILABLE` retry without limit, so a grant is never dropped during a user-service outage.

### Tasks that need review

Ledger conflicts (`FAILED_PRECONDITION`: for example the booking key belongs to another user), malformed ids and
unexpected outcomes park the task as `REVIEW_REQUIRED` with a reason code in `last_error`; it is kept until an
operator resolves it. Read them from the hotel database (reason codes only, no free text):

```sql
SELECT id, kind, status, attempts, last_error, outcome, created_at, updated_at,
       now() - updated_at AS parked_for
FROM review_reward_tasks
WHERE status = 'REVIEW_REQUIRED'
ORDER BY updated_at;
```

For the same ids look at the user database: `loyalty_commands` (`command_type` `REVIEW` / `REVIEW_REVOKE`) and
`points_transactions` (`REVIEW_REWARD`, `REVERSE_REVIEW_REWARD`) share the booking key. After fixing the cause, queue
the task again; the RPC is idempotent, so it is safe to replay:

```sql
UPDATE review_reward_tasks
SET status = 'PENDING', next_attempt_at = now(), last_error = NULL, updated_at = now()
WHERE id = '<task id>' AND status = 'REVIEW_REQUIRED';
```

To inspect stuck work: `SELECT count(*), min(next_attempt_at) FROM review_reward_tasks WHERE status = 'PENDING' AND next_attempt_at < now() - interval '1 hour'`.

### Metrics

- hotel-service: counter `hotel.review_rewards{kind, result}` (`kind` `GRANT`/`REVOKE`, `result` `done`, `retry`,
  `review_required`) and gauge `hotel.review_rewards.pending_stale` (`PENDING` tasks older than one hour; alert on > 0).
- user-service: counter `loyalty.review_rewards{outcome}` with the RPC outcomes (`GRANTED`, `ALREADY_GRANTED`,
  `BLOCKED_BY_REVOCATION`, `REVOKED`, `ALREADY_REVOKED`, `NOTHING_TO_REVOKE`).
- Logs carry task ids, outcomes and reason codes. No line pairs a booking id with a user id.

### Rollback

1. Set `REVIEW_REWARD_POINTS` to `0` (same PUT with `"value": "0"`): new grants stop immediately. Receipts are still
   recorded, so a later re-enable does not pay out retroactively.
2. If needed, set `REVIEW_REWARDS_WORKER_ENABLED=false` on hotel-service: tasks stay `PENDING` and are delivered when
   the worker is switched on again. Revocations still pending are not lost.
3. Deploy the previous images. Migrations are additive and stay in place. Points already granted stay; deleting a review
   after rollback of hotel-service does not revoke them.

### Smoke test (Test overlay only)

After the migrations and `.\docker\stack.ps1 -Test -Action Up -Scope App`:

```powershell
python -X utf8 docker/review-reward-smoke.py                 # all scenarios
python -X utf8 docker/review-reward-smoke.py --skip-outage   # without stopping user-service
```

It sets `REVIEW_REWARD_POINTS` to 20 for the run and restores the previous value, writes synthetic reviews through the
gateway and removes its fixtures. Scenarios: grant, replay, delete revokes, spend then delete (negative balance),
rewrite blocked, user-service outage. The outage scenario runs `docker compose -p checkinn-test stop user-service` and
starts it again, even on failure.

## Trip order saga (06/12/2026)

order-service coordinates package trips: hotel bookings (booking-service REST/gRPC), bus seats (transport-service) and
tour slots (tour-service) are held and confirmed as legs of one order, paid once through VNPay.

- **Port:** HTTP 8090, no gRPC server. Database `checkinn_order`, Flyway (`V1` and later) with `ddl-auto: validate`.
- **Gateway:** `/api/trips/**`, `/api/orders/**`, `/api/admin/orders/**`, path passed through unchanged. The service is
  excluded from automatic `/order-service/**` discovery routes.
- **Compose:** profile `app`; waits for booking-, transport- and tour-service. Variables live in `.env.example`
  (`ORDER_DB_*`, `ORDER_VNPAY_RETURN_URL`, optional `ORDER_HOLDING_DEADLINE`, `ORDER_LEG_PROVIDER_DEADLINE`). VNPay credentials reuse
  `VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET` and `VNPAY_PAY_URL`.
- **Test overlay pool cap:** `docker-compose.test.yml` sets `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=4` and `SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=1` on every SQL-backed service, because ~10 services with the default pool of 10 exhaust `postgres-test` (`max_connections=100`, "too many clients already").

### Deploy order

1. `transport-and-tour-catalog` (transport-service, tour-service).
2. user-service with the order loyalty correlation.
3. booking-service: Flyway adds `booking_mode` (default `STANDALONE`), `order_id` and `order_leg_id` (unique, nullable);
   then the `LegProvider` server and guards. Re-run the existing booking smoke scripts.
4. Create `checkinn_order`, deploy order-service, enable the gateway routes and register the VNPay URLs.
5. Frontend trip builder and package checkout.

### Schema step

Create the empty database once (`createdb checkinn_order`); Flyway builds the schema on first start. The Test overlay
creates it on `postgres-test` through `travel-db-init`, together with `checkinn_transport` and `checkinn_tour`, so
`clone-test-databases.py` is unchanged (it clones only databases that already exist on the host).

### VNPay URLs

- Return page (browser): `ORDER_VNPAY_RETURN_URL`, default `http://localhost:3000/orders/payment/return`.
- IPN (server to server): `<public gateway>/api/orders/payments/vnpay/ipn`. This route is public; the signature is
  verified by order-service. Register it in the VNPay merchant portal next to the existing booking IPN.

### Rollback

Remove the order gateway routes and stop order-service. Orders already confirmed keep valid hotel bookings; the
booking-service columns are additive and can stay. Do not drop `checkinn_order`.

### Test overlay

```powershell
.\docker\stack.ps1 -Test -Action Validate -Scope App
.\docker\stack.ps1 -Test -Action Up -Scope App
.\docker\smoke.ps1 -Test -Scope App
```

`ORDER_HOLDING_DEADLINE` is `2m` in the overlay so hold expiry can be exercised quickly. Never use `down -v`.
## Refresh-token sessions (refresh-token-sessions, 10/12/2026)

auth-service issues a short-lived access JWT in the response body and a rotating refresh token in an HttpOnly cookie.
Refresh tokens live in Redis (hash only); `POST /api/auth/refresh` rotates the cookie and re-checks the account through
user-service `GetUserById`. Redis or user-service failure gives 503 and never consumes the rotation.

### Properties (auth-service)

| Property | Env | Default | Meaning |
| --- | --- | --- | --- |
| `app.jwt.access-ttl` | `JWT_ACCESS_TTL` | `PT15M` | Access token lifetime; also returned as `expiresIn` (seconds) |
| `app.refresh.idle-ttl` | `REFRESH_IDLE_TTL` | `P7D` | Refresh token lifetime since last rotation |
| `app.refresh.max-ttl` | `REFRESH_MAX_TTL` | `P30D` | Absolute family lifetime |
| `app.refresh.grace` | `REFRESH_GRACE` | `PT30S` | A just-rotated token replayed inside this window returns the same successor pair; later replay revokes the family |
| `app.cookies.secure` | `APP_COOKIES_SECURE` | `true` | `Secure` attribute of the cookie; `docker-compose.yml` sets `false` because the local and Test stacks use plain http |
| `app.frontend-origins` | `APP_FRONTEND_ORIGINS` | `http://localhost:3000,http://127.0.0.1:3000` | `Origin` values accepted on `/refresh` and `/logout`; a missing or foreign `Origin` gives 403 |

Cookie: `rt=<value>; HttpOnly; SameSite=Strict; Path=/api/auth; Max-Age=<remaining>`. auth-service has no CORS
configuration of its own any more; the gateway `globalcors` is the only source of CORS headers (verified: one
`Access-Control-Allow-Origin` and one `Access-Control-Allow-Credentials` on a credentialed preflight and request).

### Same-site requirement

`SameSite=Strict` means the frontend and the API must be same-site. In development open the frontend and call the
gateway with the same host name: `http://localhost:3000` with `NEXT_PUBLIC_API_BASE_URL=http://localhost:8080`. Do not mix
`127.0.0.1` and `localhost`: the browser treats them as different sites and drops the cookie. In production serve both
under one registrable domain over https and keep `APP_COOKIES_SECURE=true`.

### Redis

The refresh store and the revocation keys are in the same Redis. It must keep AOF on (`--appendonly yes`, already set in
`docker-compose.yml`). Losing Redis state signs every user out; a Redis outage makes refresh, login and logout return 503.

### Deploy order

user-service first (auth-service allowed on `GetUserById`; a role grant no longer rotates the session generation), then
auth-service together with the gateway and the frontend. Until the frontend is deployed set `JWT_ACCESS_TTL=PT24H`.

### Rollback

Set `JWT_ACCESS_TTL=PT24H` (the previous lifetime) and deploy the previous frontend; the refresh endpoints and cookie are
additive. Existing refresh keys expire on their own.

### Test overlay

`docker-compose.test.yml` sets `JWT_ACCESS_TTL=PT1M` and `REFRESH_GRACE=PT10S` for auth-service so expiry is observable
in a minute.

```powershell
.\docker\stack.ps1 -Test -Action Build -Scope App -Service user-service
.\docker\stack.ps1 -Test -Action Build -Scope App -Service auth-service
.\docker\stack.ps1 -Test -Action Up -Scope App -Service user-service
.\docker\stack.ps1 -Test -Action Up -Scope App -Service auth-service
python -X utf8 docker/session-refresh-smoke.py     # takes about 2 minutes (waits out the 1 minute TTL and the grace)
python -X utf8 docker/auth-session-smoke.py
python -X utf8 docker/booking-security-smoke.py
```

`session-refresh-smoke.py` talks to the gateway on `localhost:8080` with `Origin: http://localhost:3000`. It covers
login cookie attributes, rotation, grace replay, access expiry then refresh, reuse after grace revoking the family, foreign
and missing `Origin`, password reset, logout (with and without an access token) and single CORS headers.
`auth-session-smoke.py` now sends the `Origin` header on `/logout`.

The canonical Test schema's `users_role_check` allows only ADMIN, STAFF, CUSTOMER and OWNER (legacy `V6__operator_roles.sql`
is not part of the canonical folder), so an operator account cannot be created on the Test stack.

## Operator revenue reports (operator-revenue-reports, 10/12/2026)

Bus and tour operators read their own revenue, commission and net revenue; admins read any operator and a hotel/bus/tour
summary. revenue-service pulls raw sales facts from transport-service and tour-service on demand and applies the rule:
`revenue = confirmedAmount + (guestCancelledAmount - guestRefundedAmount)`; provider and compensation cancellations count
0. Commission is `round(revenue * rate, HALF_UP)` in whole VND with the existing commission regulation (`commissionRate` in
the response); `net = revenue - commission`. Listing commissions are rounded separately and may not sum to the total.
No new tables in revenue-service and no new events.

Endpoints in revenue-service (gateway `/api/reports/**`, path unchanged):

- `GET /api/reports/operator/revenue?from&to&groupBy=DAY|MONTH|YEAR` and `GET /api/reports/operator/summary?from&to`:
  role `TRANSPORT_OPERATOR` reads BUS, `TOUR_OPERATOR` reads TOUR; the operator is the JWT `sub`.
- `GET /api/reports/admin/operators/{operatorId}/revenue?vertical=BUS|TOUR&from&to&groupBy` (ADMIN).
- `GET /api/reports/admin/verticals?from&to` (ADMIN): one line per HOTEL, BUS, TOUR. A failing vertical returns
  `unavailable: true` with null amounts and the others are still served. The hotel line comes from the hotel admin
  aggregation: unsettled payment data keeps its recorded amounts and sets `incomplete: true`; it is `unavailable` only
  when that aggregation fails (see "Unsettled payment data in admin reports").
- Ranges: `from <= to`, at most 366 days, else 400. Provider down or commission regulation unavailable: 503 for operator
  reports.

Provider facts (internal, never routed by the gateway): `GET /internal/reports/operators/{operatorId}/sales` and
`GET /internal/reports/sales/summary` on transport-service (8093) and tour-service (8094). They accept only a service JWT with
`sub=revenue-service`, role `REVENUE_SERVICE`, lifetime of at most 5 minutes (shared `SECRET_KEY`); anything else is 401 or
403. revenue-service reaches them at `TRANSPORT_SERVICE_URL` / `TOUR_SERVICE_URL` (defaults `http://transport-service:8093`
and `http://tour-service:8094`, no override in Compose). Service dates are Asia/Ho_Chi_Minh dates (bus `departure_at`, tour
`start_date`).

### Deploy order

1. transport-service and tour-service (Flyway `V3` adds the service-date indexes, after the review migrations `V2`).
2. revenue-service.
3. Frontend operator and admin report pages.

Until step 2 the new revenue endpoints do not exist; until step 1 they answer 503. Existing hotel reports are unaffected.

### Rollback

Deploy the previous revenue-service (removes the endpoints) and frontend. The `V3` indexes are additive and can stay.
Nothing is written to revenue-service data.

### Test overlay

```powershell
.\docker\stack.ps1 -Test -Action Build -Scope App -Service transport-service
.\docker\stack.ps1 -Test -Action Build -Scope App -Service tour-service
.\docker\stack.ps1 -Test -Action Build -Scope App -Service revenue-service
.\docker\stack.ps1 -Test -Action Up -Scope App -Service transport-service
.\docker\stack.ps1 -Test -Action Up -Scope App -Service tour-service
.\docker\stack.ps1 -Test -Action Up -Scope App -Service revenue-service
python -X utf8 docker/operator-revenue-smoke.py
python -X utf8 docker/revenue-broker-smoke.py          # hotel revenue pipeline unchanged
python -X utf8 docker/revenue-history-gap-smoke.py
```

`operator-revenue-smoke.py` builds legs through the LegProvider gRPC ports (no payment): a confirmed bus seat, a seat the guest
cancels 10 hours before departure (BUS_STANDARD_V1 refunds half), and a tour departure cancelled by its operator next to one
that stays confirmed. It checks the provider facts through `docker exec ... curl` with a synthetic service token, then the
operator, admin and vertical endpoints, and removes its fixtures. Clones that already hold the review migrations need the
transport-tour-reviews code in the same build, otherwise Flyway validation fails.


## Bus and tour reviews (transport-tour-reviews, 10/12/2026)

Travellers review a finished bus or tour leg (`order_leg_id`). transport-service stores `route_reviews`, tour-service
stores `tour_reviews`. Each writes a durable `review_reward_tasks` row in the same transaction as the review (GRANT on
create, REVOKE on delete) and a worker calls user-service over gRPC (`GrantReviewReward` / `RevokeReviewReward`) with
`subject = ORDER_LEG` and `bookingId = order_leg_id`. Rewards follow the existing `REVIEW_REWARD_POINTS` regulation;
an edit grants nothing, delete revokes, and a rewritten review earns nothing (`BLOCKED_BY_REVOCATION`).

Endpoints (gateway passes both prefixes unchanged): `POST|GET /api/transport/legs/{legId}/review`,
`PUT|DELETE /api/transport/reviews/{id}`, `GET /api/transport/routes/{id}/reviews`,
`GET /api/transport/operator/routes/{id}/reviews`, and the same under `/api/tours` (`/api/tours/{id}/reviews`,
`/api/tours/operator/tours/{id}/reviews`). A bus leg is reviewable once `now >= arrival_at`; a tour leg once
`now >= (start_date + duration_days) 00:00 Asia/Ho_Chi_Minh`.

### Deploy order

user-service (with V4), then transport-service and tour-service, then the frontend. Until user-service is upgraded the
provider workers get `PERMISSION_DENIED` and retry (backoff capped at 1 hour), so reviews publish and points arrive
later. hotel-service is unaffected.

### Migrations

| Service | Migration | Content |
| --- | --- | --- |
| user-service | legacy `V9__review_reward_subject.sql`, canonical `V4__review_reward_subject.sql` | `loyalty_commands.review_subject` (NULL = hotel) and its check |
| transport-service | `V2__route_reviews.sql` (Flyway) | `route_reviews`, `review_reward_tasks` |
| tour-service | `V2__tour_reviews.sql` (Flyway) | `tour_reviews`, `review_reward_tasks` |

user-service runs `ddl-auto: validate`, so it refuses to start without the column
(`Schema-validation: missing column [review_subject] in table [loyalty_commands]`). On the Test clone the canonical file is
applied by the migration script, not by the service:

```powershell
python -X utf8 docker/migrate-test-canonical.py --dry-run   # expect: user: pending V4__review_reward_subject.sql
python -X utf8 docker/migrate-test-canonical.py
.\docker\stack.ps1 -Test -Action Build -Scope App -Service user-service,transport-service,tour-service
.\docker\stack.ps1 -Test -Action Up -Scope App -Service user-service,transport-service,tour-service
```

`-Service` takes a comma-separated list. Transport and tour migrations run on service start.

### Worker properties (transport-service and tour-service)

Same names and meanings as the hotel-service table in "Review loyalty rewards": `review-rewards.worker.enabled`
(env `REVIEW_REWARDS_WORKER_ENABLED`, `false` leaves tasks `PENDING`), `interval-ms`, `initial-delay-ms`, `batch-size`,
`lease-seconds`, `base-backoff-seconds`, purge settings, and `clients.user-grpc-deadline-ms`. The gRPC target is
`discovery:///user-service`; the service JWT uses the shared `SECRET_KEY` (sub `transport-service` / `tour-service`,
role `TRANSPORT_SERVICE` / `TOUR_SERVICE`, audience `user-service`).

### Tasks that need review

`FAILED_PRECONDITION` (for example the leg id already has a hotel receipt, or a different subject) and
`INVALID_ARGUMENT` park the task as `REVIEW_REQUIRED` with a reason code in `last_error`. Read them in
`checkinn_transport` or `checkinn_tour`:

```sql
SELECT id, kind, status, attempts, last_error, outcome, created_at, updated_at
FROM review_reward_tasks WHERE status = 'REVIEW_REQUIRED' ORDER BY updated_at;
```

After fixing the cause, requeue with `UPDATE review_reward_tasks SET status = 'PENDING', next_attempt_at = now(),
last_error = NULL, updated_at = now() WHERE id = '<task id>' AND status = 'REVIEW_REQUIRED'` (the RPC is idempotent).
In user-service compare `loyalty_commands` (`command_type` `REVIEW` / `REVIEW_REVOKE`, `review_subject` `ORDER_LEG`).

### Rollback

1. Set `REVIEW_REWARD_POINTS` to `0` to stop new grants, or `REVIEW_REWARDS_WORKER_ENABLED=false` on the providers to
   keep tasks `PENDING`.
2. Deploy the previous provider images. Tables and the user-service column are additive and stay; points already
   granted stay, and deleting a review after the rollback does not revoke them.

### Smoke test (Test overlay only)

```powershell
python -X utf8 docker/transport-tour-review-smoke.py
python -X utf8 docker/review-reward-smoke.py --skip-outage    # hotel rewards unchanged
python -X utf8 docker/order-saga-smoke.py                     # needs VNPAY_TMN_CODE / VNPAY_HASH_SECRET for most scenarios
```

`transport-tour-review-smoke.py` builds legs through the LegProvider gRPC port (no payment), simulates a finished leg by
editing departure times on the test clone, sets `REVIEW_REWARD_POINTS` to 20 for the run and restores it, and removes its
fixtures. It also checks that `/api/tours/legs/{id}/review` and `/api/tours/reviews/{id}` are not shadowed by
`/api/tours/{tourId}`.
## Trip leg reminders (09/12/2026)

order-service queues one `order.leg.reminder` per confirmed leg once its service starts within the next 24 h;
notification-service emails it to the order contact. A leg confirmed less than 24 h before it starts is marked
`LATE_CONFIRMATION` and gets no reminder (the guest has just seen the confirmation). Cancelled legs and legs that already started are never reminded.

- **Deploy order:** notification-service first (it learns the `order.leg.reminder` route and template), then order-service
  (Flyway `V6` adds `order_legs.reminder_queued_at` and `reminder_skip_reason`).
- **Switch:** `ORDER_REMINDERS_ENABLED` (`order.reminders.enabled`, default `true`); `false` stops the job without a redeploy of other services.
- **Cadence:** `ORDER_REMINDERS_FIXED_DELAY` (`order.reminders.fixed-delay`, default `PT5M`). The Test overlay sets `PT5S`.
- **Link base:** `FRONTEND_BASE_URL` for notification-service (default `http://localhost:3000`) builds the order link in the email.
- **Metric:** `order.leg_reminders{result=queued|skipped_late}`.
- **Skipped legs:**

```sql
SELECT id, order_id, service_starts_at, reminder_skip_reason FROM order_legs
WHERE reminder_queued_at IS NOT NULL AND reminder_skip_reason IS NOT NULL;
```

Check (test overlay only): rebuild and Up notification-service, then order-service (with the throwaway `VNPAY_*` shell variables from the order saga
section), then `python -X utf8 docker/trip-reminder-smoke.py`. It confirms real orders, then edits only the order-service test clone
(confirmation transition moved back 2 days, leg start 23 h ahead) and counts reminder emails in Mailpit: one reminder, none for a late
confirmation, none for a cancelled leg, still one after more job runs.

## Booking resilience (booking-resilience, 11/12/2026)

Circuit breakers (Resilience4j 2.2) protect booking-service calls to hotel-service (`hotel-catalog`, `hotel-inventory`)
and user-service loyalty (`user-loyalty`), the Redis lock store (`hold-admission-store`), and order-service calls to the
leg providers (`leg-hotel`, `leg-bus`, `leg-tour`), the listing catalog (`listing-catalog`) and loyalty (`user-loyalty`).
Only outages count: timeouts, connection errors, 5xx, a service with no instance left in discovery, and gRPC
`UNAVAILABLE`/`DEADLINE_EXCEEDED`/`INTERNAL`/`UNKNOWN`. Every 4xx and business code (sold out, `FAILED_PRECONDITION`,
`ALREADY_EXISTS`, `INVENTORY_BUSY`) is a successful call.

booking-service also takes a Redis lock per room type (`booking:hold-admission:room-type:<roomTypeId>`) around hold
creation on REST `POST /api/bookings`, gRPC `CreateBooking` and LegProvider `Hold`. The lock only queues callers; hotel-service row
locks still decide inventory. If Redis is down or slow the lock fails open and bookings go ahead without it.
Since 02/01/2027, a sold-out answer of hotel-service is also kept for 1 second per stay
(`booking:hold-admission:sold-out:<roomTypeId>:<checkIn>:<checkOut>:<rooms>`), and REST and gRPC `CreateBooking` requests for the same
stay get 409 at once instead of queueing. A freed room can therefore look sold out for up to 1 second.

| API answer | Meaning | Client |
| --- | --- | --- |
| 503 `DEPENDENCY_UNAVAILABLE` + `Retry-After` (seconds) | a breaker is open, or the dependency failed | keep the form and the idempotency key; retry later |
| 429 `INVENTORY_BUSY` + `Retry-After: 1` | another booking holds the room-type lock for longer than the wait | the web app retries once with the same key |
| gRPC `UNAVAILABLE`, description `INVENTORY_BUSY` | same, for order-service | counted as `RETRYABLE_TRANSPORT`, never opens `leg-hotel` |

The gateway exposes `Retry-After` to the browser (`exposedHeaders` in its CORS config).

### Switches and defaults

| Env | Default | Effect |
| --- | --- | --- |
| `CIRCUIT_BREAKERS_ENABLED` (booking, order) | `true` | `false` calls dependencies directly, as before this change |
| `HOLD_ADMISSION_ENABLED` (booking) | `true` | `false` skips the lock |
| `HOLD_ADMISSION_WAIT` / `HOLD_ADMISSION_LEASE` | `2s` / `10s` | how long a caller waits for the lock / when a crashed holder's lock expires |
| `HOLD_ADMISSION_SOLD_OUT_TTL` | `1s` | how long a sold-out answer is reused for the same stay; `0s` turns it off |
| `CB_WINDOW_SIZE`, `CB_MINIMUM_CALLS`, `CB_FAILURE_RATE`, `CB_SLOW_CALL_THRESHOLD`, `CB_SLOW_CALL_RATE`, `CB_OPEN_DURATION`, `CB_HALF_OPEN_CALLS` | 20, 10, 50, 3s, 80, 15s, 3 | breaker thresholds |
| `HOLD_ADMISSION_STORE_SLOW_CALL` | `200ms` | a Redis call slower than this counts as slow |
| `ORDER_LEG_PROVIDER_DEADLINE` (order) | `5s` | also the slow-call threshold of the `leg-*` breakers |

The compose file passes the first three and `HOLD_ADMISSION_SOLD_OUT_TTL` (`CIRCUIT_BREAKERS_ENABLED` for order-service too); set them in `.env` / `.env.test`.

### Reading the state

```powershell
docker compose -p checkinn-test --project-directory docker --env-file docker/.env.test -f docker/docker-compose.yml -f docker/docker-compose.test.yml --profile app exec -T booking-service curl -sS http://localhost:8084/actuator/circuitbreakers
docker compose -p checkinn-test --project-directory docker --env-file docker/.env.test -f docker/docker-compose.yml -f docker/docker-compose.test.yml --profile app exec -T order-service curl -sS http://localhost:8090/actuator/circuitbreakers
docker compose -p checkinn-test --project-directory docker --env-file docker/.env.test -f docker/docker-compose.yml -f docker/docker-compose.test.yml --profile app exec -T redis redis-cli --scan --pattern 'booking:hold-admission:*'
```

Prometheus (`/actuator/prometheus`): `resilience4j_circuitbreaker_state`, `resilience4j_circuitbreaker_calls_seconds_count`,
`booking_hold_admission_total{result="acquired|busy|sold_out|fail_open"}` (registered with the first booking after a start),
`booking_hold_admission_wait_seconds`. State changes
are logged at WARN (`Circuit breaker <name> changed state ...`); a fail-open lock logs a WARN at most once a minute.
A lock key exists only while a booking is being created; if the holder crashes, Redis expires it after the lease.

After a dependency comes back, bookings recover once discovery lists it again (Eureka fetch every 30 s) plus at most
one open period (15 s). On the Test overlay that was 37–54 s after hotel-service reported healthy.

### Rollback

1. `CIRCUIT_BREAKERS_ENABLED=false` and/or `HOLD_ADMISSION_ENABLED=false`, then recreate the service. Nothing is stored
   in the database, so no data needs to change.
2. Or deploy the previous images. The frontend tolerates both answers: without this change it never sees
   `INVENTORY_BUSY`.

### Smoke and load (Test overlay only, hold the stack lease)

```powershell
.\docker\stack.ps1 -Test -Action Build -Scope App -Service booking-service,order-service,api-gateway
.\docker\stack.ps1 -Test -Action Up -Scope App -Service booking-service,order-service,api-gateway
python -X utf8 docker/booking-resilience-smoke.py                  # stops and restarts hotel-service
python -X utf8 docker/booking-resilience-smoke.py --skip-outage    # only the 50-request admission burst
python -X utf8 docker/booking-hold-burst.py                        # k6 burst, lock on then off (needs grafana/k6)
python -X utf8 docker/load-test.py                                 # 50/100/200 users, see performance/README.md
python -X utf8 docker/booking-security-smoke.py
python -X utf8 docker/order-saga-smoke.py
```

`booking-resilience-smoke.py` checks: exactly the free rooms are held in a 50-request burst, the rest are 409 or 429,
no lock key remains, the `hotel-catalog` breaker opens while hotel-service is stopped and then answers 503 with
`Retry-After` in under 200 ms without writing bookings, and bookings succeed again after the restart. Its
payment-during-outage case and most `order-saga-smoke.py` scenarios need `VNPAY_TMN_CODE` / `VNPAY_HASH_SECRET` in
`.env.test` and report `NEEDS_ENVIRONMENT` otherwise. Results are in `performance/README.md`.

## VNPay payment integrity (vnpay-payment-integrity, 12/12/2026)

booking-service now confirms VNPay payments from the IPN as well as the return URL, refuses to start VNPay with too
little hold left, and turns money that cannot be applied into a refund request instead of losing it.

**Operator changes**

- Register the IPN URL with the VNPay merchant portal: `<public gateway URL>/api/payments/vnpay/ipn` (GET, signed).
  A signed success confirms the booking even if the guest never returns to the site.
- `vnpay.min-remaining-hold` (env `VNPAY_MIN_REMAINING_HOLD`, default `PT3M`): VNPay init with less hold left answers
  `HOLD_TOO_SHORT`. The web app mirrors it (`MIN_VNPAY_HOLD_SECONDS=180`) and disables VNPay below 3 minutes.
- New `paidReservationStatus` value `V1_REFUND_PENDING`: a late payment arrived for a cancelled or expired booking and a
  refund request exists. It is set only when the status was null, `V1_RELEASED` or `V1_REFUND_PENDING`; an existing
  `V1_REVIEW_REQUIRED` is never overwritten.
- System-created refund requests have `requested_by = 128cf734-2f0d-3bdb-8d8b-f98a737f81c8` (the name-based UUID of
  `SYSTEM_PAYMENT_RECONCILIATION`) and a reason that starts with `SYSTEM_PAYMENT_RECONCILIATION:` plus a reason code
  (for example `REPLACED_ATTEMPT`). Admins find them by that actor id or reason prefix, then use the existing
  `/api/payments/{paymentId}/refund-request` approve/reject and the manual refund queue.

**Migration and deploy order**

1. Apply booking `V5__payment_refund_pending.sql` (canonical `V3` on canonical/supabase-dev) BEFORE deploying
   booking-service. It adds `payments.unapplied boolean NOT NULL DEFAULT false`; the new entity reads it. Main
   `db/migration` is applied manually, the canonical profile validates against `db/canonical`.
2. Deploy booking-service, then the frontend (it tolerates both orders; an old frontend shows the generic cancelled text).
3. Register the IPN URL.

`payments.unapplied` is set when money is parked without being added to `paidAmount`: duplicate payment, pay-at-hotel,
not-payable booking, or a replaced attempt. Such refund requests can be approved, executed or rejected while the booking
stays CONFIRMED; cancellation refunds the latest applied payment.

**Recorded deviations**

- Duplicate, replaced-attempt and pay-at-hotel money does not change the booking's reservation status; the refund request
  and `payments.unapplied` carry it, so the booking itself shows no refund pending.
- Parking publishes no booking status event, only `payment.completed`.
- A paid attempt that has been replaced is always parked for refund, even if it arrives first; the attempt that replaced
  it stays payable. This is stricter than the spec's "one applied, other refunded".
- A paid duplicate on a CONFIRMED booking shows plain success on the return page.

**Smoke (Test overlay, hold the stack lease)**

```powershell
.\docker\stack.ps1 -Test -Action Build -Scope App -Service booking-service
.\docker\stack.ps1 -Test -Action Up -Scope App -Service booking-service
python -X utf8 docker/booking-security-smoke.py            # unchanged base run
python -X utf8 docker/booking-security-smoke.py --vnpay    # NEEDS_ENVIRONMENT (exit 2) without VNPAY_TMN_CODE/VNPAY_HASH_SECRET in the test environment file
python -X utf8 docker/paid-reservation-smoke.py
```

Smoke result (12/12/2026, integration branch `agent/fix-2026-12-integration` @ 7ac6c6d, Test overlay): PASS.
booking-security-smoke.py 20/20; `--vnpay` 39 assertions (20 baseline + 19 VNPay: IPN-only confirmation, replay,
replacement/refund parking, late payment) with sandbox VNPAY_TMN_CODE/VNPAY_HASH_SECRET in the test env file;
paid-reservation-smoke.py 44/44 with exact cleanup. Logs: `.worktrees/logs/smoke-fix-2026-12-*.log`.

## Stay lifecycle guards (stay-lifecycle-guards, 12/12/2026)

**Operator changes**

- There is no automatic check-in any more. CONFIRMED bookings only become CHECKED_IN through the owner action.
- Scheduled jobs (auto check-out, no-show) and the owner transition guards use the Asia/Ho_Chi_Minh calendar date.
  The `Clock` bean is `Clock.system(Asia/Ho_Chi_Minh)`. Hold expiry still compares in the JVM zone because
  `holdExpiresAt` is written in that zone.
- `booking.scheduler.batch-size` (default `500`): rows per page. Each job re-reads the first page until a page is short
  or makes no progress, so a backlog larger than one batch drains in the same run.
- New 400 `Booking status cannot be changed` with `code` `BEFORE_ARRIVAL` (NO_SHOW or check-in before the arrival date)
  or `AFTER_DEPARTURE`.
- `DELETE /api/bookings/{id}` is allowed only for the booking's guest or ADMIN; a hotel owner now gets 403.
- Booking status events carry `eventAt` in Vietnam local time (was the JVM zone, UTC in containers).

**Deploy order**: no migration. Ship booking-service together with the revenue-service change
(hotel-revenue-report-correctness), which reads `eventAt` as Vietnam local time. Events stored earlier stay in UTC.

**Smoke (Test overlay, after rebuilding booking-service)**

```powershell
python -X utf8 docker/booking-security-smoke.py --stay     # creates and removes its own hotel/room/booking; can be combined with --vnpay
python -X utf8 docker/cancellation-workflow-smoke.py
```

`--stay` checks: owner NO_SHOW before arrival is refused with `BEFORE_ARRIVAL`, owner DELETE returns 403. It returns
exit 2 (NEEDS_ENVIRONMENT) when it cannot create its synthetic booking.

Smoke result (12/12/2026, integration @ 7ac6c6d, Test overlay): PASS. `--stay` 25 assertions (20 baseline + 5 stay:
two BEFORE_ARRIVAL refusals (NO_SHOW and check-in before arrival), two booking-stays-CONFIRMED assertions
(refused NO_SHOW, owner cancel attempt), owner DELETE 403); cancellation-workflow-smoke.py
76 assertions (provider settlement NOT_RUN, onsite fallback passed). The stay/VNPay synthetic rooms now seed an
effective inventory approval (harness fix 94dd447); the product guard is unchanged.

## Hotel approval integrity (hotel-approval-integrity, 12/12/2026)

**Operator changes**

- Every approval-relevant edit (hotel fields, documents, amenities, policies, questions, room types, media) bumps the
  hotel's approval revision under a hotel row lock, so an approve or reject of a stale review fails instead of
  publishing unreviewed content.
- Reject takes `?revision=<n>`. A missing parameter is still accepted with a warning for one release; the frontend must
  send it.
- Legal data (business licence number, tax id, operation licence, owner identity and the four documents) of an APPROVED
  hotel is changed through a request that an admin reviews, so the hotel stays public with the old values until approval:
  - owner: `GET` and multipart `POST /hotels/{id}/legal-changes`;
  - admin: `GET /hotels/legal-changes/pending`, `POST /hotels/legal-changes/{id}/approve`, `POST .../reject` with `{reason}`.
- Direct legal edit or document upload on an APPROVED hotel returns 409 `LEGAL_CHANGE_REVIEW_REQUIRED`. A proposal for
  a non-APPROVED hotel returns 409 (edit directly). Rejecting an APPROVED hotel returns 409.

**Migration and deploy order**: apply hotel `V8__hotel_legal_change_requests.sql` (canonical `V3`) BEFORE deploying
hotel-service. Deploy hotel-service before the frontend. No new config keys.

**Recorded deviations**

- The revision bump uses `PESSIMISTIC_FORCE_INCREMENT`, not the optimistic variant: Hibernate 6.5 silently skips the
  optimistic force-increment after the hotel's `PESSIMISTIC_WRITE`.
- media-service flattens folders, so legal documents are stored as `{uuid}_legal-changes_{requestId}_{kind}.ext` in the
  private bucket instead of under a `legal-changes/{id}/` prefix.
- A single request can raise the revision by 2 (the edit, then the document or child touch), so clients must read the
  revision from the response and not assume +1.

**Smoke (Test overlay, after rebuilding hotel-service)**

```powershell
python -X utf8 docker/hotel-publication-smoke.py
```

New steps: a PENDING hotel's policy edit makes a stale approve fail; rejecting an APPROVED hotel gives 409; a legal
change on an APPROVED hotel keeps the hotel public with the old value until approved, then shows the new one.

Smoke result (12/12/2026, integration @ 7ac6c6d, Test overlay): PASS. hotel-publication-smoke.py 101/101 including
the new revision/legal-change steps (stale approve fails after a PENDING policy edit; reject APPROVED gives 409;
legal change keeps the hotel public until approved) and cleanup.

## Hotel revenue report correctness (hotel-revenue-report-correctness, 12/12/2026)

**Operator changes**

- revenue-service reads the hotel's name, owner and capacity through a new hotel-service internal endpoint
  (`/internal/reports/**`, service-JWT only). An unknown hotel (404) shows as "Khách sạn không xác định" in admin lists;
  an OWNER asking for an unknown or foreign hotel gets 403; an admin `ownerId` that is not a UUID gets 400.
- `reporting.zone` (default `Asia/Ho_Chi_Minh`): zone for report day boundaries; the cancellation window is half-open.
- `occupancyRate` and `growthRate` can now be `null` (admin summary has no platform-wide capacity; no previous period).

**Deploy order**: no migration. Deploy hotel-service BEFORE revenue-service. Do not deploy revenue-service before the
frontend that handles a `null` `growthRate`. Ship booking-service's Vietnam-local `eventAt` (stay-lifecycle-guards)
together with this change.

**Optional historical correction**: status events stored before the booking-service deploy have `eventAt` in UTC local
time, so cancellation-rate day edges for old periods are off by 7 hours. If it matters, run a reviewed manual SQL in
`docker/sql/` on the revenue records with `received_at` before the deploy time (add 7 hours); it is not applied
automatically.

**Smoke (Test overlay, after rebuilding hotel-service, revenue-service and booking-service)**

```powershell
python -X utf8 docker/revenue-history-gap-smoke.py
```

New checks: admin summary without a hotel is 200 with null occupancy; owner report with a foreign unknown hotel id present.

Smoke result (12/12/2026, integration @ 7ac6c6d, Test overlay): PASS. revenue-history-gap-smoke.py 6/6 with cleanup.

## Account security hardening (account-security-hardening, 12/12/2026)

**Operator changes**

- user-service: password-first login with a dummy hash, session rotation on password change and account lock, and OTP
  limits: 60 s cooldown per email, 5 issues per hour, 10 failed verifies per hour (429 `OTP_RATE_LIMITED` with
  `Retry-After`). A daily job prunes the limit tables (`otp.limits.prune-cron`).
  Since 27/12/2026 an email without an account gets the same answer and limits but no code and no mail; a code entered
  for it is refused as invalid (it was a 503 before).
- `/api/otp/**` on user-service accepts only an AUTH_SERVICE service token (sub `auth-service`, aud `user-service`,
  at most 5 min); `/api/user/count` needs ADMIN. Token-less OTP calls now get 401.
- auth-service `auth.register.issue-session` (default `false` since the 13/12/2026 cutover below). With `false`,
  register returns `{email, verificationRequired: true}` with no tokens and the user signs in by verifying the REGISTER
  OTP, which returns the session (token and cookie) only on the call that flips the email from unverified to verified.
  `true` restores the pre-cutover register session for a frontend that still expects it.
- Gateway (api-gateway):
  - `GATEWAY_TRUSTED_PROXIES` (property `gateway.trusted-proxies`): comma-separated exact proxy IPs only, no CIDR;
    default empty = use the socket address and ignore `X-Forwarded-For`. `server.forward-headers-strategy: none` is pinned.
  - Auth rate limit on login, register, register-owner, OTP and password-reset: `AUTH_RATE_LIMIT_TOKENS` (default 6
    tokens per request) and `AUTH_RATE_LIMIT_BURST` (default 60 = 10 requests/min at 1 token/s), keyed per route and
    client IP. The gateway needs Redis for this.
  - Service discovery locator is off (no `/<service-id>/...` routes). Any path segment `internal` or `actuator`
    (decoded, case-insensitive) answers 404 through the gateway; call those ports directly. The gateway's own
    `/actuator/health` is not routed and unaffected.

**Migration and deploy order**

1. Apply user `V10__otp_limits.sql` (Flyway, validated by user-service); on the canonical/supabase-dev profiles apply its mirror `db/canonical/V6__otp_limits.sql` (included in `docker/migrate-test-canonical.py` runs). Canonical `V5__operator_roles.sql` (operator-revenue-reports follow-up, already applied on the Test volume) must be present first; the OTP mirror was renumbered V5→V6 on the integration branch to keep the chain contiguous.
2. Deploy auth-service FIRST (it already sends the service token and tolerates an old user-service).
3. Deploy user-service (starts refusing token-less OTP calls).
4. Deploy api-gateway (Redis must be reachable; set `GATEWAY_TRUSTED_PROXIES` to the real proxy IPs).
5. After the frontend is live, set `auth.register.issue-session=false` and restart auth-service.

**Smoke (Test overlay, Mailpit at localhost:8025, after rebuilding auth-service, user-service and api-gateway)**

```powershell
python -X utf8 docker/user-otp-boundary-smoke.py
python -X utf8 docker/auth-session-smoke.py
python -X utf8 docker/canonical-smoke.py
python -X utf8 docker/publication-completion-smoke.py
```

The smokes age `otp_issue_log` rows with SQL because register already uses the 60 s cooldown. They check: register
returns no tokens with the flag off; verify signs in; the second resend within 60 s gets 429; a locked user's old token
is rejected; REGISTER verify on an already verified account returns no token; a REGISTER-verify token after a reset is
accepted by booking-service. `canonical-smoke.py` and `publication-completion-smoke.py` now expect 404 for `/internal`
calls made through the gateway.

Smoke result (12/12/2026, integration @ 7ac6c6d, Test overlay): PASS. user-otp-boundary-smoke.py 17/17;
auth-session-smoke.py 46/46 (REGISTER replay/reset generation, scoped cleanup; fixture logins paced/direct so the
gateway auth rate limit is respected, harness fix 94dd447); canonical-smoke.py full sequence 140 passed / 0 failed
(chain assertions now derive n/n: user 6/6, hotel 3/3, booking 3/3); publication-completion-smoke.py 526/526.
Canonical migrations applied before the run: booking V3, hotel V3, user V6 (after operator V5). Evidence:
`Docs/evidence/batch-9c-canonical-smoke/results.json`.

## Account register cutover (account-security-hardening task 4.1, 13/12/2026)

Registration no longer signs the user in. `auth.register.issue-session` now defaults to `false` in auth-service
(env `AUTH_REGISTER_ISSUE_SESSION`); no compose file or `.env` sets it, so the running service uses the default.

| Endpoint | Before | After |
|---|---|---|
| `POST /api/auth/register`, `/register-owner` | token, user and refresh cookie | `{email, verificationRequired: true}`, no token, no cookie |
| `POST /api/auth/otp/verify` (purpose `REGISTER`) | verified flag | login-shaped session and refresh cookie, only on the unverified→verified flip |
| Second OTP resend within 60 s | sent | 429 `OTP_RATE_LIMITED` with `Retry-After` |

**Deploy order**

1. Everything in the account security hardening section above (user `V10`, auth-service, user-service, api-gateway).
2. Frontend `agent/fix-2026-12-fe` (cutover link `c52d72b`): register/registerOwner send no credentials and continue to
   the OTP step; the verify response signs the user in.
3. auth-service with the default `auth.register.issue-session=false`. Deploying it before the frontend leaves an old
   frontend without a session after register until the user verifies or logs in; set the flag to `true` to bridge.

Rollback: set `AUTH_REGISTER_ISSUE_SESSION=true` and restart auth-service. No data changes.

**Smoke (Test overlay, Mailpit at localhost:8025, in this order, holding the stack lease)**

```powershell
python -X utf8 docker/user-otp-boundary-smoke.py
python -X utf8 docker/auth-session-smoke.py
python -X utf8 docker/reset-session-smoke.py
python -X utf8 docker/user-rpc-security-smoke.py
python -X utf8 docker/session-refresh-smoke.py
```

Harness notes: response headers are split on `\r?\n\r?\n` because the helper reads curl output in text mode;
`/logout` calls send an `Origin` header; OTP challenges wait out the 60 s resend cooldown on 429; the attempt-budget
cases in `user-rpc-security-smoke.py` use a second account because the 10-failures-per-hour cap spans codes;
`reset-session-smoke.py` probes revenue through `/api/reports/admin/verticals` (the hotel summary answers 503
`REPORT_RECONCILIATION_REQUIRED` on clones with historical cash rows), waits for every service after the Redis
restart, and detects the login lock wait inside one psql session (Hibernate queries `public.users`).

Smoke result (13/12/2026, integration, auth-service image built from `91c3fcf`, Test overlay): PASS.
user-otp-boundary-smoke.py 18/18; auth-session-smoke.py 51/51; reset-session-smoke.py 119/119;
user-rpc-security-smoke.py 46/46; session-refresh-smoke.py 31/31. canonical-smoke.py 140/0 on the same auth-service
build (run of 13/12/2026 01:47).

## Itinerary planning data (add-itinerary-planning-agent, 23/12/2026)

place-service serves `GET /places/planning-candidates` (visit data with opening windows) and `POST /places/travel-matrix`
(travel times between up to 80 points, one OSRM call). Both are public reads.

**Migration and deploy order** (place-service has no Flyway runner; every file can be re-run):

1. On `checkinn_place`: `V3__open_data_catalog.sql` if not applied yet, then `V4__place_theme.sql`, then
   `db/seed/open_data_places.sql`.
2. Delete the Redis keys `nearby:v4:*`.
3. Deploy place-service.

Check: `SELECT theme, count(*) FROM places WHERE NOT hidden GROUP BY theme;` lists 11 themes, plus NULL for dining places.
Rollback: deploy the previous image; the column is nullable and unused by it.

**hotel-service: city coordinates.** The planner needs the centre of the destination, and the catalog had none. Canonical `V4__city_coordinates.sql`
fills 40 cities by name, only where both coordinates are null. Hosted canonical databases get it from Flyway when hotel-service starts; the
Test overlay with `python -X utf8 docker/migrate-test-canonical.py`; a legacy database by applying `db/migration/V9__city_coordinates.sql`.

**Chat.** `CHECKINN_AGENT_ITINERARY_ENABLED` defaults to `true` in Compose and `false` in the code. Set it to `false` and restart
ai-agent-service to switch the chat function off; the plan page keeps working.

**Smoke** (Test overlay): `python -X utf8 docker/itinerary-smoke.py`. Leave `GEMINI_API_KEY` unset: the agent then starts as DETERMINISTIC.
For the OSRM case start `osrm-backend` with the `routing` profile first; without it the script skips the check that travel times are real.
eureka-server, api-gateway, user, hotel, booking, place, transport, tour, order and ai-agent-service are enough.

Status 23/12/2026, after following the migration and seed steps above on the Test overlay: `itinerary-smoke.py` 43/43,
`order-saga-smoke.py` 6/6 scenarios (95 checks, throwaway VNPay secret), `agent-smoke.py --phase9` pass with a synthetic account; the
second-account case was skipped. `agent-smoke.py --phase7` with dates passes too: the agent used to refuse the catalog's name-based
(version 5) UUIDs and answered every hotel search with `INVALID_RESPONSE`; it now accepts all standard UUID versions.

## Demo hotels and reviews (27/12/2026)

`hotel-seed.py` creates 155 public hotels: 25 in each of Hà Nội, Đà Nẵng, Huế, TP. Hồ Chí Minh and Đà Lạt, and 5 in each of Hội An, Nha Trang,
Phú Quốc, Hạ Long, Sa Pa and Vũng Tàu. They come with 393 room types, 1,310 reviews, 15 owners and 60 guests that cannot log in.

```powershell
python -X utf8 docker/hotel-seed.py                          # test stack
python -X utf8 docker/hotel-seed.py --purge                  # removes the seeded hotels and accounts, and everything attached to those hotels
python -X utf8 docker/hotel-seed.py --supabase --documents   # uploads the four sample documents; media-service must be running
python -X utf8 docker/hotel-seed.py --supabase               # hosted databases
```

- **All of it is sample data.** Names and house numbers are invented; streets are real, and a few coordinates are only
  approximate. 561 reviews were written one by one, the other 749 were
  combined from a list of sentences that fit the hotel's amenities. Reviews have no booking id. Say so wherever the data is evaluated.
- The data is in `seed-data/hotels.json`. A second run changes nothing. Editing the JSON does not change rows that already exist: purge first,
  which also deletes real reviews of the seeded hotels. New hotels go at the end of the list, because positions are used by the other seeds.
- Photos are links to Unsplash and Pexels. The four verification documents are drawings marked "MẪU", shared by all seeded hotels.
- The search index picks the hotels up within five minutes. On the test stack that run took about 50 seconds.
- The smoke fixtures (`Test fixture hotel`, `vnpay-smoke-fixture-hotel` and similar) stay on the test database because smoke scripts use
  them. Leave them out when evaluating search.

`search-offers-smoke.py`, `search-pagination-smoke.py` and `location-search-smoke.py` failed on 27/12/2026. The likely cause is that their
fixtures have no approved room inventory, which dated searches have required since 17/11/2026.

## Demo bookings, community, buses and tours (28/12/2026)

Three more seeds fill the reports, the community page and the travel pages. They build on the hotels and guests of `hotel-seed.py`, so run them
in this order. Each one accepts `--purge` and `--supabase`, and a second run changes nothing.

```powershell
python -X utf8 docker/hotel-seed.py
python -X utf8 docker/booking-seed.py
python -X utf8 docker/community-seed.py
python -X utf8 docker/travel-seed.py --start 2026-12-27 --days 52 --weeks 12
```

| Script | Result |
|---|---|
| `booking-seed.py` | 463 bookings in 30 hotels over 12 months (351 checked out, 44 cancelled, 8 no-show, 60 upcoming) and their 367 payments in booking and revenue |
| `community-seed.py` | 141 posts (66 attractions, 35 general, 40 verified stays), 194 comments, about 1,750 likes, 3 open reports |
| `travel-seed.py` | 26 bus routes with 2,704 departures up to 17/02/2027, 26 tours with 312 departures up to 21/03/2027 |

- **All of it is sample data.** Do not present the revenue, the bookings or the posts as real use of the system.
- Attraction posts never carry a star rating, because the places are real. Places and tours get no invented reviews.
- Purge in the reverse order: verified-stay posts point at bookings, and bookings point at hotels.
- `--start` matters when an earlier `travel-seed.py` run is extended. Row ids count days from that date, so another date adds a second set of
  departures. The hosted listings started from 27/12/2026.
- `travel-seed.py` also replaces the stock description and the wrong photos that its first version gave six tours.
- Loaded into the test databases and the hosted ones on 28/12/2026. Checked on both: no guest is in two hotels at once, no room type is oversold, and booking
  and revenue hold the same total.

## Unsettled payment data in admin reports (keep-admin-reports-available, 28/12/2026)

`GET /api/reports/admin/summary` and `/admin/revenue` return the recorded transactions plus
`coverage: {complete, unresolvedBookings, unresolvedHotels}`; the hotel line of `/admin/verticals` carries `incomplete`.
The counts ignore the date range, because unsettled records have no trusted transaction date. Hotel and owner reports,
`/admin/top-hotels`, and `/revenue` and `/summary` without a hotel still answer 503 `REPORT_RECONCILIATION_REQUIRED`.

No migration. Deploy revenue-service first, then the frontend that shows the warning.

### List the affected records

Read-only; run on the revenue database.

```sql
BEGIN READ ONLY;
SELECT 'GAP' AS source, booking_id::text AS record_key, booking_id::text AS booking, hotel_id::text AS hotel,
       reason, detected_at AS noticed_at
  FROM revenue_cashflow_gaps WHERE resolved_at IS NULL
UNION ALL
SELECT 'LEGACY_PAYMENT', p.id::text, p.booking_id::text, p.hotel_id::text, 'NO_EVENT_VERSION', p.created_at
  FROM payment_records p WHERE p.event_version IS NULL AND NOT EXISTS (
       SELECT 1 FROM revenue_cashflow_gaps g
        WHERE lower(g.booking_id::text) = lower(p.booking_id::text) AND lower(g.hotel_id::text) = lower(p.hotel_id::text)
          AND g.resolved_at IS NOT NULL AND NOT EXISTS (
              SELECT 1 FROM revenue_event_receipts a WHERE a.kind = 'PAYMENT' AND a.disposition = 'APPLIED'
                 AND lower(a.booking_id::text) = lower(p.booking_id::text) AND a.received_at > g.resolved_at))
UNION ALL
SELECT 'RECEIPT', id::text, booking_id::text, payload->>'hotelId', reason, received_at
  FROM revenue_event_receipts WHERE kind = 'PAYMENT' AND disposition = 'REVIEW_REQUIRED'
ORDER BY 1, 6;
COMMIT;
```

### Settle a record

This is a reviewed manual step: nothing does it automatically. Check the booking and payment evidence first, have a
second person review the statement, and run it for one record at a time. Each statement must report `UPDATE 1`.

Resolve a gap only if no money moved for the booking, or if its payment and refund are fully in
`revenue_cash_transactions`. Otherwise leave it open: the total would be called complete while money is missing.
SQL cannot check this.

Before reading any evidence, run this and keep the value as `evidence_read_at`:

```sql
SELECT now();
```

A gap needs `resolved_at`, `resolved_by` (the reviewer's user id) and non-empty `resolution_evidence`. `resolved_at` is
`evidence_read_at`, not the time of the update, so that a payment applied during the review does not count as reviewed:

```sql
UPDATE revenue_cashflow_gaps
   SET resolved_at = :'evidence_read_at', resolved_by = :'reviewer_id', resolution_evidence = :'evidence'
 WHERE booking_id = :'booking_id' AND resolved_at IS NULL;
```

A `REVIEW_REQUIRED` receipt becomes `IGNORED` with a reason (at most 64 characters), only for an event proven to be
test data. A `REVIEW_REQUIRED` receipt for a genuine payment has no settling step yet; it stays counted.

Run this statement as the table owner (the migrator role): `runtime-grants.sql` revokes `UPDATE` on the receipts from
the runtime role. Do not widen the runtime grants.

```sql
UPDATE revenue_event_receipts
   SET disposition = 'IGNORED', reason = :'reason'
 WHERE id = :'receipt_id' AND kind = 'PAYMENT' AND disposition = 'REVIEW_REQUIRED';
```

A `LEGACY_PAYMENT` row (a payment row without `event_version`) is settled when the gap of the same booking and hotel
is resolved, and no `APPLIED` payment receipt for the booking was received after `resolved_at`. Resolve its gap with the
statement above, under the same condition. A row with no gap record for its booking and hotel stays counted;
`docker/sql/revenue-history-gaps-v1-20261107.sql` creates the missing gap records for all old rows, not for one booking,
and must run as the table owner (the migrator role). It does not move the gap of another hotel. Never set `event_version` by hand: the row would look like a verified source event.

A payment event without a version that is applied after the review makes the row count again. Review the booking once
more, starting with a new `evidence_read_at`, then set the new review on the same gap and append the evidence, keeping
the earlier text:

```sql
UPDATE revenue_cashflow_gaps
   SET resolved_at = :'evidence_read_at', resolved_by = :'reviewer_id', resolution_evidence = resolution_evidence || E'\n' || :'evidence'
 WHERE booking_id = :'booking_id' AND resolved_at IS NOT NULL;
```

A versioned event replaces the row only if it is `COMPLETED` or `REFUNDED` with full transaction facts; any other
versioned event becomes a `REVIEW_REQUIRED` receipt. The gap of a replaced row stays open and must then be resolved.

After settling, run the listing query again and compare the payment row with the reviewed evidence:

```sql
SELECT * FROM payment_records WHERE lower(booking_id::text) = lower(:'booking_id');
```
