# Context acceptance checkpoint v2

**CONTEXT_ACCEPTANCE_CHECKPOINT_PASSED**.

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. Real production parser/resolver/criteria/store/policy/adapters/projection/grounding/commit; simulated fake model, loopback domains and evaluation clock. No public API/authenticated ingress/live Gemini/real domain/hosted Supabase/WRITE acceptance. OFF/FAKE/liveOFF unchanged. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

Actual live node inspection confirms relative monetary values are DecimalNode/BigDecimal; original oracle literals are IntNode. Exact decimal text and scale are exported before serialization. The original default evidence reader could deserialize printed decimals differently; its DoubleNode output is not used as proof of original precision.

| Version | Scenarios | Turns | Relative operations |
|---|---|---|---|
| Original strict |37/40|81/85|23/26|
| Monetary / original category |39/40|84/85|26/26|
| Monetary / reviewed category |40/40|85/85|26/26|

Only minPrice/maxPrice receive exact decimal equality. Integral and DecimalNode inputs allowed; binary FloatNode/DoubleNode rejected. Nonnegative values, ordered bounds and nonempty exclusive ranges remain mandatory. No JSON string coercion, double equality, epsilon, rounding or generic normalization. Provenance, referencePriceExclusive, occupancy, dates, IDs, revisions, operation types, bindings, missing/null and extra fields retain strict checks.

Seven scorer test invocations cover exact2000000/2000000.0, unequal values,2^53+1 distinction, negative values, strings/null/missing/binary floats, provenance/exclusivity/nonmoney types, reversed/empty-exclusive ranges. An additional HTTP control verifies exact decimal lexical equivalence only for minPrice/maxPrice query strings; rooms and all other strings/key sets remain exact.

VCX1-006 turn1 parses12/12/2026 correctly against8–10December stay, then existing absolute business validation returns INVALID_CRITERIA without mutation. Versioned oracle changes only that category from INVALID_NLU; every other assertion remains unchanged. Invalid relative composition retains INVALID_NLU. Categories are never globally equivalent.

Original scorer/oracle/frozen source/results remain unchanged. These are known-dataset replays; independent controls do not become fresh conversations. [Node investigation](full-synthetic-e2e-v1/numeric-node-investigation-v2.json), [metrics](full-synthetic-e2e-v1/context-checkpoint-metrics-v2.json), [oracle diff](full-synthetic-e2e-v1/context-oracle-diff-v2.json), [final observations](full-synthetic-e2e-v1/context-checkpoint-final-v3.json).
