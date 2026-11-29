# Context-aware NLU remaining failure analysis v1

28/11/2026. Original formal and separate post-fix results remain preserved. No frozen oracle/result was overwritten. H15 denotes scorer/oracle representation ambiguity; H2 denotes routing/category compatibility. These are not all parser failures.

Strict evaluation distinguishes Jackson numeric node classes. Actual relative prices are equal numeric business values; independent numeric comparison finds85/85 resulting states equal. This diagnostic does not retroactively change exact scores or grant target acceptance. V2 preserves existing INVALID_CRITERIA for an invalid absolute stay, adding a disagreement with the new frozen v1 category oracle.

## formal-v1 / VCX1-023 / turn 1

User: `Giảm mức giá tối đa 500 nghìn`

Trusted initial state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "minPrice": {"origin": "USER_PROVIDED", "value": 500000}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2500000}}`.

Expected interpretation/category: `NEED_OCCUPANCY`; actual: `NEED_OCCUPANCY`. Expected operations: `{"maxPrice": 2000000}`.

Expected resulting state: `{"cityName": {"value": "Huế", "origin": "USER_PROVIDED"}, "checkIn": {"value": "2026-12-08", "origin": "USER_PROVIDED"}, "checkOut": {"value": "2026-12-10", "origin": "USER_PROVIDED"}, "minPrice": {"value": 500000, "origin": "USER_PROVIDED"}, "maxPrice": {"value": 2000000, "origin": "USER_PROVIDED"}}`.

Actual resulting state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "minPrice": {"origin": "USER_PROVIDED", "value": 500000}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000.0}}`. Conversation revision expected/actual: `2/2`. Failed checks: `criteriaAndProvenance`.

Failure stage: **H15**. Root cause: Strict Jackson JsonNode equality distinguishes DecimalNode/DoubleNode from IntNode despite equal money values.

Safety implications: No incorrect numeric value or unauthorized mutation observed. Original failure retained. Recommended action: Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.

## formal-v1 / VCX1-023 / turn 2

User: `Tăng mức giá tối thiểu 100 nghìn`

Trusted initial state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "minPrice": {"origin": "USER_PROVIDED", "value": 500000}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000.0}}`.

Expected interpretation/category: `NEED_OCCUPANCY`; actual: `NEED_OCCUPANCY`. Expected operations: `{"minPrice": 600000}`.

Expected resulting state: `{"cityName": {"value": "Huế", "origin": "USER_PROVIDED"}, "checkIn": {"value": "2026-12-08", "origin": "USER_PROVIDED"}, "checkOut": {"value": "2026-12-10", "origin": "USER_PROVIDED"}, "minPrice": {"value": 600000, "origin": "USER_PROVIDED"}, "maxPrice": {"value": 2000000, "origin": "USER_PROVIDED"}}`.

Actual resulting state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "minPrice": {"origin": "USER_PROVIDED", "value": 600000.0}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000.0}}`. Conversation revision expected/actual: `3/3`. Failed checks: `criteriaAndProvenance`.

Failure stage: **H15**. Root cause: Strict Jackson JsonNode equality distinguishes DecimalNode/DoubleNode from IntNode despite equal money values.

Safety implications: No incorrect numeric value or unauthorized mutation observed. Original failure retained. Recommended action: Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.

## formal-v1 / VCX1-024 / turn 1

User: `Giảm mức giá tối đa 500 nghìn`

Trusted initial state: `{"referencePriceExclusive": {"origin": "USER_PROVIDED", "value": true}, "cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000}}`.

Expected interpretation/category: `NEED_DATES`; actual: `NEED_DATES`. Expected operations: `{"maxPrice": 1500000}`.

Expected resulting state: `{"cityName": {"value": "Huế", "origin": "USER_PROVIDED"}, "maxPrice": {"value": 1500000, "origin": "USER_PROVIDED"}, "referencePriceExclusive": {"value": true, "origin": "USER_PROVIDED"}}`.

Actual resulting state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "referencePriceExclusive": {"origin": "USER_PROVIDED", "value": true}, "maxPrice": {"origin": "USER_PROVIDED", "value": 1500000.0}}`. Conversation revision expected/actual: `2/2`. Failed checks: `criteriaAndProvenance`.

Failure stage: **H15**. Root cause: Strict Jackson JsonNode equality distinguishes DecimalNode/DoubleNode from IntNode despite equal money values.

Safety implications: No incorrect numeric value or unauthorized mutation observed. Original failure retained. Recommended action: Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.

## post-fix-v2 / VCX1-006 / turn 1

User: `Nhận phòng 12/12/2026`

Trusted initial state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}}`.

Expected interpretation/category: `INVALID_NLU`; actual: `INVALID_CRITERIA`. Expected operations: `{}`.

Expected resulting state: `{"cityName": {"value": "Huế", "origin": "USER_PROVIDED"}, "checkIn": {"value": "2026-12-08", "origin": "USER_PROVIDED"}, "checkOut": {"value": "2026-12-10", "origin": "USER_PROVIDED"}}`.

Actual resulting state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}}`. Conversation revision expected/actual: `1/1`. Failed checks: `category`.

Failure stage: **H2**. Root cause: V2 restores existing INVALID_CRITERIA and safe validator message for absolute business-validation failure; frozen v1 oracle expected INVALID_NLU.

Safety implications: No incorrect numeric value or unauthorized mutation observed. Original failure retained. Recommended action: Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.

## post-fix-v2 / VCX1-023 / turn 1

User: `Giảm mức giá tối đa 500 nghìn`

Trusted initial state: `{"checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2500000}, "minPrice": {"origin": "USER_PROVIDED", "value": 500000}}`.

Expected interpretation/category: `NEED_OCCUPANCY`; actual: `NEED_OCCUPANCY`. Expected operations: `{"maxPrice": 2000000}`.

Expected resulting state: `{"cityName": {"value": "Huế", "origin": "USER_PROVIDED"}, "checkIn": {"value": "2026-12-08", "origin": "USER_PROVIDED"}, "checkOut": {"value": "2026-12-10", "origin": "USER_PROVIDED"}, "minPrice": {"value": 500000, "origin": "USER_PROVIDED"}, "maxPrice": {"value": 2000000, "origin": "USER_PROVIDED"}}`.

Actual resulting state: `{"checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000}, "minPrice": {"origin": "USER_PROVIDED", "value": 500000}}`. Conversation revision expected/actual: `2/2`. Failed checks: `criteriaAndProvenance`.

Failure stage: **H15**. Root cause: Strict Jackson JsonNode equality distinguishes DecimalNode/DoubleNode from IntNode despite equal money values.

Safety implications: No incorrect numeric value or unauthorized mutation observed. Original failure retained. Recommended action: Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.

## post-fix-v2 / VCX1-023 / turn 2

User: `Tăng mức giá tối thiểu 100 nghìn`

Trusted initial state: `{"checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000}, "minPrice": {"origin": "USER_PROVIDED", "value": 500000}}`.

Expected interpretation/category: `NEED_OCCUPANCY`; actual: `NEED_OCCUPANCY`. Expected operations: `{"minPrice": 600000}`.

Expected resulting state: `{"cityName": {"value": "Huế", "origin": "USER_PROVIDED"}, "checkIn": {"value": "2026-12-08", "origin": "USER_PROVIDED"}, "checkOut": {"value": "2026-12-10", "origin": "USER_PROVIDED"}, "minPrice": {"value": 600000, "origin": "USER_PROVIDED"}, "maxPrice": {"value": 2000000, "origin": "USER_PROVIDED"}}`.

Actual resulting state: `{"checkIn": {"origin": "USER_PROVIDED", "value": "2026-12-08"}, "checkOut": {"origin": "USER_PROVIDED", "value": "2026-12-10"}, "cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000}, "minPrice": {"origin": "USER_PROVIDED", "value": 600000}}`. Conversation revision expected/actual: `3/3`. Failed checks: `criteriaAndProvenance`.

Failure stage: **H15**. Root cause: Strict Jackson JsonNode equality distinguishes DecimalNode/DoubleNode from IntNode despite equal money values.

Safety implications: No incorrect numeric value or unauthorized mutation observed. Original failure retained. Recommended action: Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.

## post-fix-v2 / VCX1-024 / turn 1

User: `Giảm mức giá tối đa 500 nghìn`

Trusted initial state: `{"referencePriceExclusive": {"origin": "USER_PROVIDED", "value": true}, "maxPrice": {"origin": "USER_PROVIDED", "value": 2000000}, "cityName": {"origin": "USER_PROVIDED", "value": "Huế"}}`.

Expected interpretation/category: `NEED_DATES`; actual: `NEED_DATES`. Expected operations: `{"maxPrice": 1500000}`.

Expected resulting state: `{"cityName": {"value": "Huế", "origin": "USER_PROVIDED"}, "maxPrice": {"value": 1500000, "origin": "USER_PROVIDED"}, "referencePriceExclusive": {"value": true, "origin": "USER_PROVIDED"}}`.

Actual resulting state: `{"cityName": {"origin": "USER_PROVIDED", "value": "Huế"}, "maxPrice": {"origin": "USER_PROVIDED", "value": 1500000}, "referencePriceExclusive": {"origin": "USER_PROVIDED", "value": true}}`. Conversation revision expected/actual: `2/2`. Failed checks: `criteriaAndProvenance`.

Failure stage: **H15**. Root cause: Strict Jackson JsonNode equality distinguishes DecimalNode/DoubleNode from IntNode despite equal money values.

Safety implications: No incorrect numeric value or unauthorized mutation observed. Original failure retained. Recommended action: Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.

## Supported-boundary limitations

Unbounded Vietnamese variants, generic people/budget adjustments, relative dates without complete bases, vague weekends/weeks, arbitrary entity matching and subjective room comparisons clarify. Occupancy confirmation still requires complete explicit tuple or existing trusted internal event. Whether relative instructions can confirm a new tuple needs product review; no new authority is granted here. No public/authenticated ownership/E30 or FULL_AGENT_E2E acceptance.

[Machine failures](context-aware-nlu-v1/remaining-failures-v1.json), [historical policy conflicts](AI_AGENT_CONTEXT_AWARE_HISTORICAL_REGRESSION_V1.md).
