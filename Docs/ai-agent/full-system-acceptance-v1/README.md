# Local chatbot with live Gemini

Reuse the retained synthetic 10B.6A fixture cluster and production jars. This runner never provisions, seeds or migrates a database. Missing fixtures are a stop condition. Do not substitute Main/Supabase databases. See the 10B.6A report for fixture prerequisites.

## Start

From `checkinn/`, with Java 21, Maven, Python and Docker available. Verify loopback ports 55496, 6390, 8761, 8080/81/82/83, 8092 and 18080 are free. Verify retained cluster ownership and datasource URLs point only to `127.0.0.1:55496`. Redis is the stopped `b10b6a-redis` container, retaining its original `checkinn.batch=10b6b` label.

```powershell
mvn -o -B -ntp -pl ai-agent-service,api-gateway package
python Docs/ai-agent/local-backend-runtime-integration-v1/local_cluster.py start
docker start b10b6a-redis
python Docs/ai-agent/full-system-acceptance-v1/runtime_batch.py domain-up
# Verify current project eligibility, quota and synthetic-data terms first.
$env:CHECKINN_GEMINI_OPERATOR_VERIFIED='true'
python Docs/ai-agent/full-system-acceptance-v1/runtime_batch.py agent-up
```

`GEMINI_API_KEY` must be available privately in the current process environment. Do not print it or copy it to source/browser configuration. The default journal directory belongs to 10B.8 and is sealed at completion. For an independently authorized future session, set `CHECKINN_GEMINI_RUNTIME_DIR` to one fresh directory below `.local/`. Never change it within a session to reset accounting. An unsealed restart uses the same journal and preserves counts, rolling history and original deadline; STOP, corruption and unknown usage cannot resume.

One journal covers all messages, smoke, debugging and verification: maximum 40 attempts, concurrency 1, spacing at least 5s, at most 11 full-cap reservations/60s (191488 tokens, stricter than 12 RPM/200000), input/output 16384/1024, aggregate 60 minutes, retry 0, no fallback. Existing turn 30s and model/tool 10s budgets remain. No approval file or separate campaign is required per message. Defaults remain OFF/FAKE/live OFF; activation is process-local. Any provider/accounting failure stops the session.

From `checkinn-frontend/`, build with the existing API base configuration (default `http://localhost:8080`), supply the existing private NextAuth configuration, then start the production frontend:

```powershell
npm run build
$env:API_INTERNAL_URL='http://127.0.0.1:8080'
$env:NEXTAUTH_URL='http://127.0.0.1:3000'
npm run start -- --hostname 127.0.0.1 --port 3000
```

Log in using the retained synthetic CUSTOMER and open Trợ lý CheckInn. No frontend Gemini configuration. Agent READs pass through a GET-only recorder on 18080 to the actual Gateway/domain.

Alternatively, the frozen actual browser runner starts the production standalone frontend itself:

```powershell
$env:CHECKINN_AGENT_LIVE_BROWSER='true'
npx playwright test --config=playwright.agent-live.config.ts
```

The formal runner is single-use, retries 0, stops on first failure. Do not overwrite observations to hide a failure. Further verification phases need distinct evidence names and the same journal.

## Stop and seal

Stop the frontend with Ctrl+C, then from `checkinn/`:

```powershell
python Docs/ai-agent/full-system-acceptance-v1/runtime_batch.py stop
python Docs/ai-agent/full-system-acceptance-v1/runtime_batch.py seal
```

Stop verifies PID command ownership, stops owned processes, the test cluster and Redis. Seal appends terminal STOP after the Agent stops. Storage, credentials and previous journals are retained. Partial/unknown journals need inspection; never manufacture receipts.

## Troubleshooting

- Missing process key: reopen the terminal after configuring ACER user environment, or load it privately into this process.
- Gate rejection: verify the actual project, pinned model and caps. Do not bypass gates or change billing.
- STOP, unknown usage, quota/auth/safety error: end the session and retain exact evidence. No retry or fallback.
- Room reference expiry: 30s from original READ, not from selection click. Request a fresh room list and select again. Hotel result identity retains its existing 300s limit and fresh detail READ. Waiting/selecting does not refresh price or availability.
- Timeout: frontend 50s surrounds Gateway 45s (authentication/handoff plus bounded turn). Recovery GET reconciles state without POST replay; draft remains available for deliberate action.
- READ_UNAVAILABLE: inspect private owned-process logs and loopback listeners. Keep Hibernate validate, SQL init/Flyway OFF, authentication and datasource guards.
- RabbitMQ health 503 on the user fixture is retained. OTP/reset-password rotation, booking/payment/refund and unsupported chat routes are outside this READ-only scope.
