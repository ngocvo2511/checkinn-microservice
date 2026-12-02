# Controlled Gemini runtime integration v1

This directory contains Batch 10B.6B evidence and the frozen live scenarios.
It does not grant model eligibility, free-tier, privacy or quota verification.

## Runtime wiring

The existing `ProviderConfiguration` selects the existing `GeminiLlmProviderAdapter`.
An explicit additional `checkinn.gemini-runtime.enabled=true` switches its admission
from historical fixture grants to the controlled runtime budget. It does not add a
controller, tool executor, NLU extractor or alternative orchestration path.
`checkinn.gemini-runtime.journal` must be below the runtime working directory's
`.local/` directory; the parent directory must already exist. The journal is
exclusively locked, append-only and forced to disk before dispatch. Resume of the
same journal is permitted only when every reservation has known usage and no
STOP/unknown/partial record exists. It preserves counters, rolling timestamps and
the original aggregate deadline. Never change the path to reset a batch.
The completed batch's journal is sealed at STOP|42 and cannot resume.

All existing `checkinn.gemini` verification gates still apply. Runtime requires the
exact pinned `gemini-3.5-flash-lite`, input/output caps 16384/1024, one concurrent
request, at most 60 process requests and the existing per-turn limits. The exposure
ceiling can further reduce the effective request budget. It reserves full token
caps per attempt: 11 requests/rolling 60s = 191488 tokens; this is stricter than the
approved 12 requests/200000 token envelope. Minimum spacing is 5s. Waiting shares
the existing 10s model and 30s turn deadlines. No retry, fallback or implicit
CountTokens request is made. Any provider/accounting error seals the campaign.

Only after current project eligibility, free-tier/data terms and quota have been
verified may an operator supply process-local enabled/provider/model/live flags,
verification values and budgets. Do not infer verification from the presence of
`GEMINI_API_KEY` or from public model documentation. Do not enable billing.
Keep defaults OFF/FAKE/live OFF; application YAML is unchanged.

Reuse the isolated topology described in
[`../local-backend-runtime-integration-v1/runtime.py`](../local-backend-runtime-integration-v1/runtime.py)
and its fresh disposable cluster/seed. Its `agent` launcher deliberately selects
FAKE and removes Gemini variables: it cannot be used unchanged as proof of live
Gemini. Start the production Agent jar separately with the verified process-local
configuration and the same synthetic JWT/Redis settings. Do not use the 10B.6A
scripted-planner Spring test as live-provider evidence. Never run against a hosted
or shared database. The old cluster and its credentials were removed in 10B.6A.

Gemini receives only resolved criteria, deterministic intent, scoped hotel/room
identity and evidence IDs/types/minimal identity fields. Raw conversation text,
user identity, JWT, request headers and domain prose/payloads are not sent. Facts
continue to be rendered by `GroundingGate` from backend-verified evidence.

## Verification

From `checkinn/`:

```powershell
mvn -o -B -ntp -pl ai-agent-service '-Dtest=GeminiRuntimeIntegrationTest,GeminiRuntimePolicyTest' test
mvn -o -B -ntp -pl ai-agent-service package
mvn -o -B -ntp -pl api-gateway package
python Docs/ai-agent/controlled-gemini-runtime-integration-v1/run_regression.py
```

The offline tests use real SDK serialization/deserialization with synthetic transport
responses, plus production orchestration/loopback domain adapters. They are **not**
live Gemini or actual domain database acceptance. Full-suite fault, session,
supersession and commit-race tests remain separate evidence.

`run_regression.py` executes accepted cohorts sequentially and writes fresh logs,
`regression-results.json` and Gateway observations here. The original E30 oracle
remains unchanged. Logs are gitignored; portable summaries are JSON. Do not rerun
historical scripts that would overwrite previous batch evidence.

## Executed live evidence

`live-formal-results.json` (2 PASS/3 FAIL), `live-supported-results-v1.json`
(13 PASS/3 FAIL) and `live-closure-results-v1.json` (4 PASS/0 FAIL) retain every
observation. `core-outcomes-v1.json` maps the supported business behaviors to their
successful evidence across the frozen phases; it does not rewrite initial scores.
`live-accounting-v1.json` reconciles all 42 attempts/15741 tokens and the 9/39 resume
points. Raw synthetic responses remain gitignored; diagnostics are opt-in through
`checkinn.gemini-runtime.synthetic-diagnostics` (default false).

The runtime clients are one-batch scripts, not recurring jobs or new authorization.
Do not rerun them to start another campaign. All test-owned runtime processes and
Redis/cluster are stopped. Automatic approval review blocked physical fixture and
Redis-storage deletion ("blocked by policy"); `.local/evidence/batch-10b6a/` and the
stopped container/storage remain retained. No user infrastructure was stopped/deleted.
