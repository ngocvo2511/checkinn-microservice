# READ tool end-to-end coverage v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. OFF/FAKE/liveOFF unchanged; no public/authenticated/live/real-domain acceptance. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

|ID|Actual purpose/name|Fixed endpoint|Adapter|Internal scoped Agent|Vietnamese context entry|
|---|---|---|---|---|---|
|A01|search_hotels|GET /api/hotel/hotels/offers/page|PASS|PASS|Observed|
|A02|get_hotel|GET /api/hotel/hotels/{hotelId}|PASS|PASS|Observed|
|A03|list_public_rooms|GET /api/hotel/api/v1/hotel/{hotelId}|PASS|PASS|Observed|
|A04|get_public_room|GET /api/hotel/api/v1/{roomTypeId}|PASS|PASS|Observed|
|A05|check_availability|GET /api/hotel/api/v1/availability/check|PASS|PASS|Observed|
|A06|resolve_locations|GET /api/hotel/cities/search/locations|PASS|PASS|AGENT_ROUTE_NOT_SUPPORTED|
|A07|list_accommodation_types|GET /api/hotel/hotels/accommodation-types|PASS|PASS|AGENT_ROUTE_NOT_SUPPORTED|
|A08|list_amenity_catalog|GET /api/hotel/amenity-catalog|PASS|PASS|AGENT_ROUTE_NOT_SUPPORTED|
|A09|get_review_summaries|GET /api/hotel/api/v1/reviews/summaries|PASS|PASS|Observed|
|A10|get_cancellation_policy|GET /api/bookings/cancellation-policy|PASS|PASS|AGENT_ROUTE_NOT_SUPPORTED|

Inventory is exported from ToolRegistry.definitions(), not inferred numbering. Full typed input/output schemas,1000ms test registry timeout,262144-byte response and12288-byte projected output caps/error mapping are in read-tool-inventory.json. Production cap remains≤10s.

A01 requires destination and, when dated, complete dates/confirmed occupancy; filter catalogs require fresh A07/A08 membership. Undated browse has no dates/occupancy or availability authority. A02/A03 require hotel scope. A04 requires room identity. A05 additionally requires confirmed stay/quantity and known room-parent evidence. A06 requires cityName and matching query. A07/A08 are exposed for needed catalog-constrained filters. A09 requires scoped hotelIds and avoids redundant review reads where eligible A01 summaries suffice. A10 is general cancellation policy, never booking-specific refund eligibility.

Actual context cohorts execute A01–A05/A09. A06/A07/A08/A10 are not established Vietnamese routes; AdditionalReadCoverageTest uses existing internal scoped Request, actual policy, adapters and grounding. No authority or route was invented to obtain10/10. Catalog-only grounded output is not claimed a completed Vietnamese search.

ReadToolsTest covers all10 successful fixed-route anonymous projections, all10 wrong-type/required-field rejection, all10 extra-field rejection and all10 empty/not-found/upstream failure. Shared transport controls cover status/code mapping, malformed JSON, shape/content type/encoding, deadline including headers/body, cancellation, response/output caps, network failure, no redirects/retries. Tool-specific controls cover occupancy, catalogs, published/approved state, null fields and parent consistency. These adapter tests are not standalone Agent E2E evidence.

Captured loopback requests check method/path/query keys and values, URL encoding and absent Authorization/Cookie; existing adapter tests also inspect absent X-Role/X-User-Id. Model-supplied URL/authentication/revision/confirmation/foreign IDs are denied before dispatch. No arbitrary endpoint or WRITE tool exists. Successful scoped coverage is distinct from a complete per-tool unauthorized-scope matrix, which remains unfinished.

[Inventory/schemas](full-synthetic-e2e-v1/read-tool-inventory.json), [additional scoped executions](full-synthetic-e2e-v1/additional-read-coverage.json), [actual requests](full-synthetic-e2e-v1/per-turn-request-traces-v1.json).
