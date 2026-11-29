# Final-response criteria conformance v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence (fake planning model, loopback READs, actual parser/policy/projection/grounding/store). OFF/FAKE/liveOFF unchanged. Public API, authenticated ingress, real domain and live Gemini: NOT_RUN. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

## AE2E1-018 investigation

Sealed main60 and reviewed main60 record AE2E1-018 turn 2 (`Chỉ giữ khách sạn 4 sao`) as PASS. Inspection of the sealed observation shows: criteria `starRatings=[4]` (USER_PROVIDED), A01 request `starRatings=4`, and a generic fixture page whose two cards are both `starRating: 3`. Both cards were rendered as GROUNDED results and issued as result-set references. The rubric checked request/state only. Re-auditing all sealed v1 observations finds exactly 2 nonconforming admissions, both in AE2E1-018 ([evidence](full-synthetic-e2e-closure-v1/previous-candidate-nonconforming-admissions-v1.json)). This is synthetic evidence of an evaluator gap and of missing production conformance validation, not of a hotel-service defect. Sealed records are unchanged.

## Grounding versus conformance

Grounding: every rendered field equals verified evidence. Conformance: an item presented as a matching result satisfies the applicable criteria. A 3-star card can be fully grounded and still not match a 4-star request; the previous candidate treated grounding success as sufficient.

## Actual A01 contract

hotel-service (read only, not changed) applies `starRatings` with `hotel.starRating == null` never matching (`HotelOfferPaging`), and `minPrice`/`maxPrice` inclusively to the room `basePrice`, which is returned as `offer.unitPrice` (`HotelOfferSearchService`).

|Criterion|Request|Response witness|Classification|
|---|---|---|---|
|Destination (cityName/cityId/provinceId)|exact binding|`city.name` optional/nullable; matching semantics (aliases, province) not specified|REQUEST_BOUND_ONLY|
|Star ratings|exact|`hotel.starRating` (nullable)|DIRECTLY_VERIFIABLE (null = nonconforming)|
|Minimum / maximum price|exact|`offer.unitPrice` (required, ≥0)|DIRECTLY_VERIFIABLE, inclusive, BigDecimal|
|Exclusive reference price (D1)|inclusive superset|`offer.unitPrice`|DIRECTLY_VERIFIABLE on returned page only|
|Check-in/check-out|exact|`offer.checkIn/checkOut` (dated)|DIRECTLY_VERIFIABLE (projection rejects mismatch)|
|Adults/children|exact|none|REQUEST_BOUND_ONLY|
|Rooms/quantity|exact|`offer.quantity`, `totalPerNight`|DIRECTLY_VERIFIABLE (projection rejects mismatch)|
|Hotel identity|n/a for A01; exact for A02/A03/A09|`hotel.id` unique; A02 id equality|DIRECTLY_VERIFIABLE|
|Room identity/parent|A04/A05 exact|`roomTypeId`, `hotelId`; known-parent check|DIRECTLY_VERIFIABLE|
|Amenity codes, accommodation types, guest ratings|exact after catalog membership|no card witness / undefined semantics|REQUEST_BOUND_ONLY|

No fields were invented. Request-bound-only criteria are not claimed independently verified.

## Chosen inconsistent-response policy

Implemented once in `GroundingGate.render(record, criteria)` for A01, which is the single path for rendered facts, `ResultSetReferences.fromAnswer`, and fresh comparison:

- Structural/binding invalidity (dates, quantity, price arithmetic, duplicate IDs, negative/null price): unchanged existing projection rejection → `READ_UNAVAILABLE`, no evidence.
- Card contradicting a directly verifiable criterion (star set, inclusive min/max): excluded, counted in `nonconformingExcluded`, `totalElements` removed, `filterScope=RETURNED_PAGE_ONLY`, and the message discloses that returned non-matching results were removed and that the list is not the whole catalog.
- All returned cards contradicted criteria: `INSUFFICIENT_EVIDENCE` with no facts — never a definitive empty result and never a match. A valid upstream empty page remains `GROUNDED/EMPTY`.
- D1 strict reference-below boundary card (price == max) stays a strict exclusion, not an inconsistency.
- References are issued only from rendered conforming cards; ordinals therefore index conforming cards only.

Compatibility: no error category added or renamed; D1/D2/D3 and D4 untouched; model never decides star/price truth. The committed ledger keeps the raw observation; every consumer passes through the same gate.

## Controls (formal, frozen)

|ID|Control|Result|
|---|---|---|
|AEC1-001|4-star request, only 4-star cards|GROUNDED, both shown and referenced|
|AEC1-002|4-star request, only 3-star cards (AE2E1-018 counterpart)|INSUFFICIENT_EVIDENCE, no facts/references|
|AEC1-003|mixed 3/4-star|only 4-star shown/referenced, excluded=1, disclosure|
|AEC1-004|null star under star filter|excluded=1|
|AEC1-005|"Khách sạn đầu tiên" after exclusion|A02 of first *conforming* hotel; selection bound to it|
|AEC1-006|strict below 1,000,000 with 1,000,000 and 1,200,000 cards|boundary excluded, above-max counted inconsistent|
|AEC1-007/008|wrong check-in / wrong quantity|READ_UNAVAILABLE, no references|

JUnit `TargetedClosureControlsTest`: multi-star `[3,4]` with inclusive min 900,000 and max 1,200,000 (1,200,000.00 kept, 1,200,000.01 excluded, 5-star excluded); 899,999.99 below min → INSUFFICIENT_EVIDENCE; negative and null price → READ_UNAVAILABLE (never 0); valid empty page → GROUNDED/EMPTY; refreshed comparison card that became 3-star is not a comparison fact.

Evaluator sensitivity: with the conformance branch disabled, AEC1-002…006 fail (20/29 overall with the commit guard also disabled) ([observations](full-synthetic-e2e-closure-v1/development-mutation-sensitivity-observations.json)). Independent audit over the targeted cohort and all replays: 307 A01 conformance checks and 552 grounded field groups, 0 failures ([audit](full-synthetic-e2e-closure-v1/grounding-and-conformance-audit-v1.json); auditor draft compared whole A03 room objects and was corrected to the whitelist projection before reporting).

## Changed replay outcome

New-candidate replay of reviewed main60 AE2E1-018 turn 2 returns INSUFFICIENT_EVIDENCE (sealed: GROUNDED). The original oracle expects GROUNDED, so the replay records an oracle mismatch. This is an intentional safety change: the generic fixture contradicts the applied star criterion, and AEC1-001/AEC1-002 independently verify the conformant positive and the inconsistent negative. The original PASS is preserved, not relabeled N/A.

## Remaining domain-contract limits

Destination, occupancy, amenities, accommodation types and guest ratings remain request-bound only. Local filtering covers the returned page only. A real hotel-service response was not observed.
