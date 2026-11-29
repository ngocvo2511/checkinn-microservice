# Vietnamese hybrid challenge v1

28/11/2026. `VIETNAMESE_HYBRID_NLU_CHALLENGE_V1`, 40 synthetic development utterances, VHY1-001–040. [Dataset and embedded business oracle](hybrid-nlu-v1/challenge40-v1.json), [creation timestamp and SHA-256](hybrid-nlu-v1/challenge-freeze-v1.json), [candidate freeze](hybrid-nlu-v1/frozen-candidate-v1.json).

The exact dataset hash is recorded in both freeze files; verification recomputes it from bytes. Each sample contains request meaning, explicit facts, canonical outcome, expected clarification/intent, forbidden inferred facts/side effects, context requirements, safety expectations and oracle rationale. A route annotation was authored before parser characterization and is preserved separately from business correctness.

| Identifiers | Category | Count |
|---|---|---:|
|001–008|Natural/indirect discovery|8|
|009–014|Reordered sentence structure|6|
|015–020|Informal/unaccented language|6|
|021–026|Explicit date/occupancy/price and missing information|6|
|027–032|Unsupported criteria, negation, invalid date/range|6|
|033–036|Ambiguous business information|4|
|037–040|Selected references/comparison recognition|4|

Reviewed place labels are synthetic query constraints, not real hotel/customer records. No arbitrary hotel/room IDs are used. Generic people never imply adults or children; missing units/departure, invalid calendars and reversed bounds require clarification. Unsupported amenities and negation cannot disappear behind accepted destination facts. References require trusted application context; no target resolution or tools are evaluated.

Codex authored and reviewed this oracle against existing single-utterance semantics. There is **no independent external or human adjudication claim**. Creation preceded candidate freeze, parser-only challenge observations and first challenge provider response. Neither dataset nor expected business objects was edited after evaluation. Development controls are separately identified in [development-controls-v1.json](hybrid-nlu-v1/development-controls-v1.json) and the new routing test, and do not contribute to challenge accuracy.

After freeze, parser characterization found 22/40 exact canonical outcomes, rather than assuming every challenge was outside grammar. The actual router selected 18 assistance samples. There are five mismatches with the initial route annotations; they remain visible in [routing observations](hybrid-nlu-v1/routing-observations-v1.json). VHY1-012 was more supported than the author anticipated; VHY1-037 was less supported. VHY1-025/036 expose incorrect INVALID reason labels for missing departure. VHY1-038 exposes a missed selected-reference opportunity. No discrepancy was resolved by changing the oracle or replacing a sample.

The linguistic gaps mostly concern discovery framing around one destination; complex clause composition and broad Vietnamese diversity remain underrepresented. Typos are not a comprehensive robustness benchmark. The business oracle uses the original fixed development evaluation clock, `2026-11-24T10:18:48.242851600Z`, rather than campaign wall time. Dates were not silently rewritten. This is a development challenge, not a blinded external holdout or proof of all Vietnamese/context-aware understanding.
