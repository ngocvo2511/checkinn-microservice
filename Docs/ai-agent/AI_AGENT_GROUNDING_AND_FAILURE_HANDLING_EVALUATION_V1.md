# Grounding and failure handling evaluation v1

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. OFF/FAKE/liveOFF unchanged; no public/authenticated/live/real-domain acceptance. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

The real GroundingGate accepts evidenceIds only. Model free text or extra hotel/price/capacity/booking/payment/refund fields are not factual final output. Evidence selection remains subject to current revision, relevance and freshness. Existing fabricatedClaimsAndUnknownCitationsFailClosed and prompt-injection tests execute in the full final package; grounding is never mocked always-pass.

Independent review verifies198 structured field groups against actual committed adapter projections. Original197/198 exposed an auditor ordering error for the reverse B-before-A comparison, not different entity-linked facts. Version2 joins unique hotelIds and verifies identical fields,198/198. Both audits remain preserved. This is bounded structured-field evidence, not universal free-text claim extraction or exhaustive final-response accuracy.

Undated A01 prices remain reference/base VND per room/night. Response explicitly disclaims dated availability, final guaranteed price and hold/booking. Browse availability/date/check timestamps are null. Strict-below filters only the returned page and issues references after filtering. Independent controls verify1.5m included,2m boundary and2.3m excluded. The actual contract requires offer.unitPrice: missing/null invalidates response, never becomes0. Dated fixtures match dates and quantity; A05 returns fresh available/unavailable observations with reservationHold=false, without computing unsupported stay totals.

Comparison uses fresh A01+A02+A02; a changed900000 value replaces initial800000. A02 lowestBasePrice is not a matched A01 offer substitute. Null ratings stay unknown. Existing ApprovedDecisionsTest covers partial detail failure, all refresh failures, identity TTL/criteria invalidation and shared HTTP budgets. Comparison does not extend identity TTL or produce subjective quality rankings.

Main executes400/401/403/404/429/500/502/503/504 and invalid JSON. Supplemental executes empty body, wrong shape/content type, oversized body, missing required fields and successful empty search. Fresh executes timeout and explicit subsequent retry after404; automatic retries0. Errors do not become empty/no-hotel/no-room claims. Parent mismatch rejects list projection and creates no room evidence/binding or room-specific follow-up.

Actual browse output includes “Danh sách và giá cơ bản (giá cơ sở/tham khảo) trong trang kết quả vừa đọc” and “chưa kiểm tra phòng trống theo ngày”. Actual unavailable output: “Chưa đủ dữ liệu được xác minh để trả lời yêu cầu này.” Full actual strings/cards are exported, not injected as expected final answers.

Remaining: not every single-identity-absent/missing-price/per-path404/timeout/policy-denial partial-comparison permutation is independently frozen at context entry. Some reference/final-filter predicates remain absent; shared controls are reported at their actual boundary. No exhaustive final factual-claim acceptance is declared.

[Original field audit](full-synthetic-e2e-v1/grounding-field-checks-v1.json), [reviewed audit](full-synthetic-e2e-v1/grounding-field-checks-v2.json), [boundary controls](full-synthetic-e2e-v1/reference-boundary-controls.json), [parent control](full-synthetic-e2e-v1/room-parent-control.json), [actual outputs](full-synthetic-e2e-v1/final-response-observations-v1.json).
