# Vietnamese deterministic-first NLU experiment v1

28/11/2026, Asia/Ho_Chi_Minh. Local experiment `deterministic-first-local-v1`; no ordinary Agent integration. [Frozen candidate](hybrid-nlu-v1/frozen-candidate-v1.json), [source observations](hybrid-nlu-v1/offline-observations-v1.json).

The implemented candidate is a conservative routing and fail-closed baseline. It **does not implement a new evidence composition compiler** and cannot establish independent coverage beyond Contract C. This limitation is an experimental result, not a completed solution to circular validation.

## Responsibilities and routes

Java retains literal parsing, reviewed destination normalization, civil dates, quantities, occupancy roles, price operators/units, removals, canonical validation and business prerequisites. Gemini can propose original Contract C request meaning and exact-substring typed evidence only. Neither routing nor a compiled extraction grants tool permission, trusted state, confirmations, IDs or inventory evidence.

`VietnameseHybridRouting.Decision` has explicit routes: DETERMINISTIC_COMPLETE, DETERMINISTIC_CLARIFICATION, DETERMINISTIC_UNSUPPORTED, DETERMINISTIC_INVALID, LINGUISTIC_GAP and SECURITY_REJECTED. There is no confidence score or threshold. Input validation and the existing privileged-request preflight precede parsing. Prohibited/WRITE/mixed requests do not become model prompts.

The existing full-consumption parser and canonical validator supply the criteria fast path. Completed supported criteria use zero model calls. Known business clarification, invalid calendars/ranges/counts and missing slots use Java outcomes. Full selected/reference expressions require trusted context and remain recognition only. Broad comparison candidacy is additionally checked against the existing complete comparison grammar before selecting a deterministic route.

The adapter recognizes the parser's existing unknown-remainder diagnostic. Unknown domain language becomes assistance-eligible; unrelated unknown language is unsupported. This diagnostic is currently a Vietnamese message string, not a stable typed parser reason: a known coupling that should be addressed only in a separately reviewed candidate. Unknown language is not silently admitted as partial search criteria. Selection/comparison recognition is never target resolution.

## Evidence verification and composition investigation

Assistance uses frozen `vietnamese-evidence-v1`, revision `candidate-r2-reference-phrase`, unchanged instruction/schema, exact source membership, strict JSON/type/overlap checks, witness completeness, canonical compilation and independent quality corroboration. No Contract D, rewritten user input, new semantic cache or generic rule engine is introduced.

Contract C's witnesses and request recognizer depend on bounded grammar; its final compiler invokes the original parser. Clause-level dates, numbers and reviewed aliases are individually tractable, but proving **all** original meaningful constraints accounted for remains unresolved. The witness extractor treats unknown discourse words as unsupported; substring membership cannot distinguish harmless paraphrase from omitted negation, unsupported amenities or relational occupancy. Simply composing recognized clauses would remove that protection. Broadening a filler list would be Java grammar expansion, not independently demonstrated LLM value.

Therefore the experimental `assist` method retains original C unchanged. It rejects incomplete, invented, wrongly typed or unverified proposals. It does not repair model output, invent children=0, rewrite dates, swap bounds, normalize unknown places, create IDs, or promote model-proposed occupancy. Correct raw model understanding can still be rejected. The retained responses are replayed through original C and the hybrid adapter without additional HTTP calls; this is a same-verifier baseline, not a claim of a new compiler.

## Failure behavior and authority

Malformed/omitted/unverifiable evidence produces a contained rejection; provider failures preserve their distinct category and unknown usage. The existing transport, cancellation metadata, limiter, failure thresholds and capacity-only fallback are reused. All phases share one fixed directory and terminal campaign record; the old sealed campaigns remain untouched. Automatic retries are zero; comparison uses fixed models without fallback.

No Spring bean/public endpoint/runtime route, READ tool, domain adapter or state patch is added. PolicyExecutor, GroundingGate, SearchCriteriaState, trusted selection/result-set handling, trusted occupancy events, A01–A10, feature flags and ordinary limits remain unchanged. Canonical extraction accuracy is not full business workflow or Agent E2E acceptance.

## Freeze and known defects

The 40-sample business oracle was authored and frozen before challenge evaluation. Source/prompt/schema/wire/clock/scoring identities were frozen before observations and live calls. No parser/prompt/compiler tuning followed challenge results. The later `GeminiHybridReplay` is an offline analysis utility and does not change frozen inference behavior.

Observed defects are retained: missing-departure requests receive an INVALID routing label despite the correct clarification canonical outcome; one selected-room paraphrase is mistaken for price-unit clarification; a parser-correct broad comparison is routed to Gemini and regresses when evidence verification rejects it. The typed routes thus need a bounded correction before runtime migration. These are not hidden behind 60/60 supported-corpus results.

Runtime migration is **not authorized by this result**. Any later migration needs typed parser diagnostics, explicit supported-language boundaries and evidence of incremental coverage under a separately frozen candidate. Context-aware state resolution, relative refinements, authenticated ingress and fresh inventory are future work. D07/D08 remain unaccepted; E30 and FULL_AGENT_E2E remain NOT_RUN. No production readiness claim.
