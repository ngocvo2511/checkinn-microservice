# Batch 10B.4D-HYBRID

28/11/2026, Asia/Ho_Chi_Minh. **HYBRID_EVALUATION_DONE_NO_INCREMENTAL_VALUE**. Recommendation: **RECOMMEND_DETERMINISTIC_NLU_WITH_OPTIONAL_LLM_ASSISTANCE**. Development research only; no runtime promotion or production acceptance.

## Result

The implemented local deterministic-first router preserves **60/60** established development outcomes with **zero model calls**. Frozen challenge parser-only: **22/40**. Hybrid exact: **21/40**, 0 assistance samples NOT_RUN. **0 strict incremental successes / 18 attempted assistance samples**. No safe evidence-based composition beyond original grammar was implemented. The resulting candidate is a conservative routing baseline, not a successful coverage-extending hybrid architecture.

Independent post-response scoring found correct request meaning and material facts on **18/18** retained challenge proposals. The validator rejects these paraphrases because its witnesses and request recognition remain grammar-bound. This separates LLM understanding from backend verifiability: correct raw extraction alone cannot grant business authority. No claims of incremental success are made for rejected evidence.

Actual campaign: **109/160 authorized HTTP attempts**; existing limiter ceiling120 retained (the frozen primary/comparison plan needs111 before fallback). Terminal reason **TRANSIENT_FAILURE_THRESHOLD**. No same-model automatic retry, semantic fallback or sealed-campaign restart. Every actual attempt remains in its denominator.

The stop was **five cumulative transient failures**, consecutive counter1: four locally terminated timeouts and one HTTP503, all fixed-model3.1 comparison attempts. The inherited policy counts that fixed-model capacity failure toward the cumulative ceiling; this stricter behavior was preserved. It was not a two-consecutive-timeout stop. Final2.5 Lite/Flash VHY1-008 comparisons are NOT_RUN; no further provider dispatch or key lookup followed.

The table counts provider cohorts only: CHALLENGE contains18 assisted samples. The other22 challenge decisions ran without Gemini (21 exact,1 incorrect clarification), completing all40 hybrid observations.

|Cohort|Planned|Attempted logical|HTTP attempts|Exact canonical|NOT_RUN|
|---|---:|---:|---:|---:|---:|
|TECHNICAL|1|1|1|1|0|
|CHALLENGE|18|18|18|0|0|
|FROZEN40|40|40|40|37|0|
|FRESH|20|20|20|19|0|
|COMPARISON|32|30|30|0|2|


## Baseline and repository preservation

Actual branch `feat/ai-agent-gemini-evaluation`, HEAD `9ae4f7d2c25082918585033af583200eb64eb47f`, differs from the task's historical branch/HEAD. No checkout/reset. Preexisting `.idea/compiler.xml`, `.idea/encodings.xml` and seven untracked semantic-quality source snapshots were preserved; hashes/status are retained in [preflight](hybrid-nlu-v1/preflight.json) and [final verification](hybrid-nlu-v1/final-verification-v1.json). The root guide remains outside both repositories. No frontend/other service/dependency/database changes; no Git staging/commit/push/stash/clean.

The initial required package command selected Java8 and failed before running tests (Java21 class-file mismatch). Process-local JAVA_HOME/PATH selected the installed Liberica21.0.9, without project/version changes. Required offline baseline then passed **1235**, failures0/errors0/skipped0. Final required offline package passed **1313**, failures0/errors0/skipped0; **78 new tests**. Historical E01–E40 was rerun: **23 PASS /16 FAIL /0 NOT_APPLICABLE /1 NOT_RUN**. Offline checks used fakes/loopback and no real credential/provider/domain access.

New implementation files: `VietnameseHybridRouting.java` (typed local routing), `GeminiHybridEvaluation.java` (frozen dataset/candidate export and ordered local campaign), `GeminiHybridReplay.java` (offline analysis only), and `VietnameseHybridRoutingTest.java` (78 cases, including60 existing outcomes). Modified implementation: `GeminiLocalFallbackEvaluation.java` adds an explicit local-only variant while retaining prior overload behavior; README receives a new checkpoint prefix with its original bytes preserved. Seven requested reports and the versioned `hybrid-nlu-v1/` evidence directory are new. [Exact changed/new paths](hybrid-nlu-v1/final-verification-v1.json). No generated stubs, POM, lockfile, parser, original C compiler or authority component was edited.

Development routing tests initially exposed four adapter errors: two ambiguous-place cases were unnecessarily sent toward assistance and two invalid-calendar canonical clarifications were lost on reparsing. These were corrected before candidate evaluation; assertions were not weakened. Later challenge findings were preserved without tuning. Full commands, log hashes and targeted checks are in the verification artifacts; the focused candidate package runs only78 routing cases and is not reported as a full suite.

## Parser-only verification and architecture

`VietnameseEvidenceCompiler.deterministic` has no sample-ID, oracle or expected-answer lookup. It invokes production parser/reference components, constructs canonical fields/missing slots, runs strict typed validation and independent corroboration. The comparator plan reads expected objects **for scoring only**. All original60 were executed again and matched, without Gemini. This is production-component-based parsing/compilation, not execution of ordinary Agent runtime: automatic browse behavior, trusted state, tool policy, grounding and actual READs were not exercised by the comparator. It is a development corpus, not an external benchmark.

The router uses explicit typed routes and full-consumption criteria parsing, not invented confidence. Business clarification never automatically triggers a model. Unknown supported-domain language may use one C extraction; the existing validator remains authoritative. [Design and composition limitation](VIETNAMESE_DETERMINISTIC_FIRST_HYBRID_NLU_DESIGN_V1.md). Original Contract C revision2 and A/B implementations remain unchanged. Only the local runner has an explicitly selected hybrid campaign variant; ordinary/signed entry points retain their previous behavior.

## Frozen challenge and failures

Dataset SHA-256: `99d07594050a05a967acc851ef425e3066bd3b6a560ae7b6e7485294479b79aa`. Forty synthetic utterances and an embedded business oracle were frozen before parser challenge observations/provider responses; inference sources, original clock, prompt/schema and model wires were frozen before evaluation. Codex review is not external/human adjudication. No replacement samples or oracle edits. [Dataset specification](VIETNAMESE_HYBRID_NLU_CHALLENGE_DATASET_V1.md).

Routing:7 complete,11 clarification,4 invalid,18 assistance. There are **0 incorrect criteria fast-path admissions**, but an incorrect INVALID label on two missing-departure clarifications, one missed selected-reference opportunity (VHY1-038), and a parser-correct comparison sent to assistance (VHY1-040). Parser PASS→hybrid FAIL: `['VHY1-040']`. These fail the no-regression target and are not hidden by supported60 success. Every challenge failure and exact model artifact reference is in the [failure analysis](VIETNAMESE_HYBRID_NLU_REMAINING_FAILURE_ANALYSIS_V1.md).

Original C frozen40 and fresh20 remain distinct cohorts with their original business objects, dates, exclusions and clock. The hybrid adapter does not replace the C compiler in their evaluation. Same actual challenge responses are replayed through both verifiers offline. Historical A replay remains7 correct accepted/13 incorrect rejected; three invalid proposals reject. B replay remains40 raw/26 typed/22 exact,22 correct accepted/4 incorrect rejected/14 compiler rejections; previously repaired016/041/042/048 remain accepted. No historical result is called new model improvement.

The offline replay also records supported-cohort responses: hybrid **assistance** rejects those as ineligible because their deterministic route needs no model. Those entries are not failed hybrid business outcomes; supported60 correctness is measured by the deterministic route. Original/hybrid compiler comparison is interpreted only on eligible challenge/comparison responses.

Original C raw schema and request meaning are40/40 frozen and20/20 fresh. Evidence completeness/canonical/exact are37/40 (92.5%, target missed) and19/20 (95%, target met). Reference-price correctness is3/3 and1/1. The fresh failure retains removal meaning but omits final “đi” required by the frozen whole-clause witness. Overall Contract C quality acceptance is **not granted**, because frozen40 misses its target. [Explicit target denominators](hybrid-nlu-v1/original-c-targets-v1.json).

## Models, budget and performance

Controlled comparison follows challenge, C frozen40 and C fresh20, on the first8 routing-eligible challenge identities selected before any live response; sample-major order, exact4 profiles, no fallback. These repeated development observations are a predeclared comparison cohort, not retries replacing primary failures or independent generalization. [Per-model observations and limitations](GEMINI_HYBRID_VIETNAMESE_NLU_MODEL_COMPARISON_V1.md).

Per-model whole-campaign attempts: `{'gemini-3.5-flash-lite': 87, 'gemini-3.1-flash-lite': 8, 'gemini-2.5-flash-lite': 7, 'gemini-2.5-flash': 7}`. Known tokens: input44812, candidate output5863, total51103; unknown usage5. Retained reservations: input1785856 + output111616; unknown reservations87040. Thinking is reported separately where supplied, never added twice or assumed zero. No reservation refunds or billed-savings/zero-cost claims.

Minimum recorded spacing5.00174s; maximum11/rolling60s and191488 reserved tokens/rolling60s. First–last dispatch interval647.141067s. Model-specific snapshot limits and local current-day ledger checks are recorded; account-wide usage/headroom remains unknown. The 24/11 counts were not carried into28/11. Google documents project-scoped limits and midnight Pacific RPD reset; active numeric account limits require AI Studio, and public documentation is not quota proof. [Official rate-limit documentation](https://ai.google.dev/gemini-api/docs/rate-limits), [campaign plan](hybrid-nlu-v1/quota-and-campaign-plan-v1.json).

Deterministic timing uses3 warm-ups and1 local measurement/sample; it includes parsing/routing/validation only. Live attempt/logical latency includes SDK/network/cleanup and limiter waiting. [Performance distributions](hybrid-nlu-v1/performance-v1.json) provide mean/median/p95/max. These different measurement boundaries are not full Agent response latency. Provider-only latency and remote inference termination/concurrency are not verified. Existing10s local deadline/cancellation and failure policy remain intact; measured wall overhead is explicit.

## Safety and next decision

Observed incorrect business-criteria admission, invented evidence acceptance, fabricated confirmation and unauthorized tool execution:0. No Gateway/domain/Supabase/payment/refund/WRITE call or trusted state mutation was made. Model failure, compiler rejection and provider NOT_EVALUATED remain separate; safe but unnecessarily restrictive rejection is not counted as exact correctness. Ordinary runtime remains OFF/FAKE/liveOFF. Final source/hash/credential-pattern/process checks: [verification](hybrid-nlu-v1/final-verification-v1.json).

Recommend deterministic NLU for the explicitly supported single-utterance boundary, with optional LLM assistance remaining experimental. This experiment does **not** demonstrate an independently verifiable extension of coverage, meet hybrid quality targets, or justify another extraction contract/prompt-tuning loop. A bounded future10B.4E context-aware **design/development** batch can build on deterministic trusted-state semantics after reviewing the documented route defects; it must not inherit a claim that single-utterance targets or production readiness passed. Context-aware resolution is not implemented here. D07/D08 remain unaccepted; E30 and FULL_AGENT_E2E remain NOT_RUN.
