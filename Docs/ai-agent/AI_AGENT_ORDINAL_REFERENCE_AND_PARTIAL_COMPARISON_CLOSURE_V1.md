# Ordinal reference and partial comparison closure v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. OFF/FAKE/liveOFF unchanged; no public/authenticated/live/real-domain acceptance. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

## AE2E1-033

Sealed: `So sánh khách sạn thứ nhất và thứ ba.` → NLU_CLARIFICATION, 0 HTTP (expected SELECTION_REQUIRED). Root cause confirmed in source: `ComparisonRouting.parse` accepted only fixed first/second phrases, so clarification happened before `ResultSetReferences.resolve`. Sealed failure retained.

## Bounded grammar change

`ComparisonRouting.parse` adds one pattern: `so sanh [gia va danh gia cua] khach san <ORD> (va|voi) [khach san] <ORD>`, where `<ORD>` ∈ {đầu tiên, thứ nhất, thứ hai, thứ ba, thứ tư, thứ năm, thứ/số 1–9}. Output is two zero-based ordinals in user order; a repeated ordinal returns no parse (not two entities → NLU_CLARIFICATION). Zero, negative, UUIDs, three ordinals, one ordinal and trailing write requests do not parse. No scenario IDs, no LLM, no missing-ordinal inference. Existing forms are unchanged.

Grammar is syntax only. Identity still comes from the backend-issued result set, with existing checks: same conversation, same criteria revision, not expired, ordinal in range, two distinct hotel IDs. Candidate-v3 no-reference fallback is unchanged.

## Results

|ID / control|Input|Result|
|---|---|---|
|AEC1-009|1st+3rd of three|GROUNDED; fresh A01, A02(A), A02(C)|
|AEC1-010|3rd with 1st (reversed)|A02(C) then A02(A); facts joined by identity|
|AEC1-011|số 2 và số 3|A02(B), A02(C)|
|AEC1-012|1st+3rd of two (AE2E1-033 counterpart)|SELECTION_REQUIRED, 0 READ|
|AEC1-013|2nd and 2nd|NLU_CLARIFICATION, 0 READ|
|AEC1-014|duplicate normalized names "Synthetic Twin"|SELECTION_REQUIRED; never first-match|
|JUnit resolution|2nd+4th of four; 1st+6th; foreign conversation; after destination change|GROUNDED A02(B,D); SELECTION_REQUIRED ×3; 0 unauthorized READs|
|Existing|no result set + valid selected room + hotel ordinal (`VietnameseContextDevelopmentTest`)|SELECTION_REQUIRED, 0 HTTP|
|Existing|expired result set (main60 AE2E1-034), expired room (fresh12 AFRESH1-011), wrong parent (room-parent control, scope matrix)|rejected|

Replay of original AE2E1-033 with the new candidate: SELECTION_REQUIRED, 0 READ, revision 2, result set retained, criteria unchanged — the stated hypothesis, with no oracle change.

Identity TTL (result set 300 s, selection 30 s from evidence) is unchanged and not extended by fresh reads. Invalidation on criteria revision change is shown for destination here; dates/occupancy/filters/reset remain covered by the context checkpoint references/revision categories (6/6, 4/4).

## Partial comparison (D2 preserved)

Actual sequence from source: fresh A01 with current criteria, then server-built A02 for each identity through the same policy admission and turn budget. A02 `lowestBasePrice` is removed from comparison facts.

|ID|Fault|Result|
|---|---|---|
|AEC1-015|A: 800,000 → 900,000 in fresh A01|GROUNDED; 900,000 rendered; 800,000 absent anywhere; "Lựa chọn thứ 1 có giá cơ sở thấp hơn"|
|AEC1-016|fresh A01 omits B|COMPARISON_PARTIAL; A01 fact only A; no fabricated/stale B offer|
|AEC1-017|A02(B) 404|COMPARISON_PARTIAL; only A facts; result set invalidated|
|AEC1-018|A02(A) 503|COMPARISON_PARTIAL; only B facts; result set retained|
|AEC1-019|A02(B) malformed JSON|COMPARISON_PARTIAL; only A|
|AEC1-020|A02(B) exceeds tool timeout|COMPARISON_PARTIAL; only A; no retry|

Missing comparable price: the A01 contract makes `unitPrice` required, so a null price rejects the whole response (existing `strictReferenceBoundaryAndMissingPriceNeverBecomeZero`); no schema-invalid fixture was invented. Policy denial: comparison proposals are server-built, so a model proposal cannot be injected at context entry; denial is tested at the nearest actual boundary (`PolicyExecutor`, A02 fabricated identity) and not claimed as context-entry coverage. Grounding audit joins by `hotelId`, so ordering does not affect the 552-group / 307-check audit. Shared versus distinct coverage: each row is a distinct failure mechanism; no Cartesian product was attempted.

[Dataset](full-synthetic-e2e-closure-v1/targeted-dataset-v1.json), [traces](full-synthetic-e2e-closure-v1/targeted-request-traces-v1.json), [controls](full-synthetic-e2e-closure-v1/targeted-closure-controls-v1.json).
