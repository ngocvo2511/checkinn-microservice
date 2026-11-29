# READ tool unauthorized-scope matrix v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. OFF/FAKE/liveOFF unchanged. No public/authenticated/live/real-domain acceptance. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

Inventory is `ToolRegistry.definitions()` / `ToolId` (unchanged): A01 search_hotels, A02 get_hotel, A03 list_public_rooms, A04 get_public_room, A05 check_availability, A06 resolve_locations, A07 list_accommodation_types, A08 list_amenity_catalog, A09 get_review_summaries, A10 get_cancellation_policy. All GET on fixed paths; no WRITE tool exists.

Boundary: actual `PolicyExecutor.executeRound` with the real `ToolRegistry` and loopback server. Every case passes `offered = all tools`, so per-scope exposure, schema validation and argument binding make the decision. Each case checks decision category, loopback dispatch count, absence of evidence and the denial counter.

|Tool|Applicable prerequisite (actual source)|Unauthorized controls (decision)|
|---|---|---|
|A01|destination; dated ⇒ dates + USER_CONFIRMED occupancy; args == criteria; catalog filters need fresh A07/A08|missing destination, unconfirmed occupancy (TOOL_NOT_ALLOWED); conflicting city, dropped stay under browse (MISMATCH); amenity filter without A08 (TOOL_NOT_ALLOWED)|
|A02|trusted hotel scope|fabricated ID (MISMATCH); no scope (TOOL_NOT_ALLOWED)|
|A03|trusted hotel scope|foreign hotel (MISMATCH); no scope|
|A04|trusted room scope|fabricated room (MISMATCH); no room scope|
|A05|room scope + dates + confirmed occupancy + verified parent evidence + quantity == rooms|missing dates; unconfirmed occupancy; no parent evidence (TOOL_NOT_ALLOWED); wrong quantity (INVALID_PROPOSAL); wrong dates, wrong parent scope (MISMATCH) — the last three after a real A04 parent read|
|A06|confirmed cityName; query == cityName|other city (MISMATCH); no destination|
|A07/A08|only when a needed catalog filter lacks fresh membership|outside needed filter; under DETAIL; model-supplied arguments (INVALID_PROPOSAL)|
|A09|one trusted hotel ID|foreign ID; two IDs (MISMATCH)|
|A10|general policy only, empty arguments|bookingId argument (INVALID_PROPOSAL); outside CANCELLATION intent|
|Shared|—|unknown/refund tool, arbitrary URL, Authorization, Cookie, userId override, criteriaRevision override, fabricated USER_CONFIRMED, wrong type, malformed JSON|

Result: 37/37 denied (15 TOOL_NOT_ALLOWED, 12 INVALID_PROPOSAL, 10 CRITERIA_OR_EVIDENCE_MISMATCH), 0 loopback dispatches, 0 evidence ([rows](full-synthetic-e2e-closure-v1/unauthorized-scope-matrix-v1.json)). The A10 general-policy rule was not given an artificial selected-hotel prerequisite.

Authorized counterparts at the same boundary: A01, A02, A03, A04, A09, A10 each VERIFIED with exactly 1 dispatch. A05–A08 authorized success is the existing actual-policy evidence in `AdditionalReadCoverageTest` and `ReadToolsTest` (all 10 adapters), plus context cohorts for A05. Context-entry flows add model-proposal denials (main60 adversarial, AEC1-027/028).

Vietnamese route limitation: A06/A07/A08/A10 remain `AGENT_ROUTE_NOT_SUPPORTED` at Vietnamese context entry; their coverage is scoped internal policy, not Vietnamese E2E. No route was added. Shared controls were not repeated per tool when the same schema/`additionalProperties` boundary already decides.
