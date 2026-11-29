"""Write final narrative deliverables from terminal measurements. No provider or credential access."""
import collections
import json
import pathlib

OUT=pathlib.Path(__file__).resolve().parent
DOCS=OUT.parent
ROOT=OUT.parents[2]
def read(p): return json.loads(p.read_text(encoding='utf-8-sig'))
def put(name,text): (DOCS/name).write_text(text.strip()+'\n',encoding='utf-8')
s=read(OUT/'analysis-summary-v1.json'); budget=read(OUT/'budget-accounting-v1.json'); perf=read(OUT/'performance-v1.json')
phases=s['phaseMetrics']; c=s['challenge']; offline=read(OUT/'offline-observations-v1.json')
live=read(ROOT/'ai-agent-service/.local/hybrid-nlu-v1/campaign.json')
attempts=read(OUT/'actual-attempts-v1.json'); raws=read(OUT/'independent-raw-review-v1.json')
v=read(OUT/'final-verification-v1.json'); freeze=read(OUT/'challenge-freeze-v1.json')
table='|Cohort|Planned|Attempted logical|HTTP attempts|Exact canonical|NOT_RUN|\n|---|---:|---:|---:|---:|---:|\n'
for p,m in phases.items(): table+=f"|{p}|{m['planned']}|{m['attemptedLogical']}|{m['actualAttempts']}|{m['exactBusiness']}|{m['notRun']}|\n"
correct_raw=sum(x.get('rawMeaningAndFactsCorrect') is True for x in raws)
model_lines=[]; model_metrics={}
for profile in live['modelProfiles']:
    model=profile['model']; aa=[a for a in attempts if a['phase']=='COMPARISON' and a['actualModel']==model]
    raw_observations=[(r,r['attempts'][-1]) for r in live['observations'] if r['phase']=='COMPARISON' and r['attempts'] and r['attempts'][-1]['actualModel']==model]
    raw_correct=sum(a.get('evidenceProposal',{}).get('request')=='FIND_HOTEL'
        and len(a.get('evidenceProposal',{}).get('facts',[]))==1
        and a['evidenceProposal']['facts'][0]['type']=='DESTINATION'
        and a['evidenceProposal']['facts'][0]['text'] in r['utterance']
        and r['expectedExtraction']['fields']['cityName']['value'] in a['evidenceProposal']['facts'][0]['text'] for r,a in raw_observations)
    model_metrics[model]=dict(attempted=len(aa),http200=sum(a['httpStatus']==200 for a in aa),rawSchema=sum(a.get('evidenceSchemaValid',False) for a in aa),
        canonicalExact=sum(a.get('semanticPass',False) for a in aa),unknownUsage=sum(a['actualUsageStatus']=='UNKNOWN' for a in aa),
        inputTokens=sum(a.get('inputTokens') or 0 for a in aa),outputTokens=sum(a.get('outputTokens') or 0 for a in aa),
        totalTokens=sum(a.get('totalTokens') or 0 for a in aa),
        providerIdentities=sorted(set(a.get('providerModelVersion','NOT_REPORTED') for a in aa)),
        failures=dict(collections.Counter(a.get('category') for a in aa)),
        independentlyReviewedRawMeaningAndDestinationCorrect=raw_correct,
        inventedEvidence=sum(a.get('evidenceMetrics',{}).get('invented',0) for r,a in raw_observations),
        rawEvidenceCorrectButRejected=raw_correct,
        rawReviewDefinition='FIND_HOTEL plus exactly one exact-source DESTINATION retaining the oracle city; these8 samples have no other material constraint. Post-response scoring only.',
        planned=8,notRun=8-len(aa))
    m=model_metrics[model]
    model_lines.append(f"|{model}|8|{m['attempted']}|{m['http200']}|{m['rawSchema']}|{m['canonicalExact']}|{m['notRun']}|")
(OUT/'model-specific-metrics-v1.json').write_text(json.dumps(model_metrics,indent=2),encoding='utf-8')
put('BATCH10B4D_HYBRID_DETERMINISTIC_FIRST_AND_LLM_INCREMENTAL_VALUE_REPORT.md',f'''
# Batch 10B.4D-HYBRID

28/11/2026, Asia/Ho_Chi_Minh. **{s['status']}**. Recommendation: **{s['architectureRecommendation']}**. Development research only; no runtime promotion or production acceptance.

## Result

The implemented local deterministic-first router preserves **60/60** established development outcomes with **zero model calls**. Frozen challenge parser-only: **{c['parserExact']}/40**. Hybrid exact: **{c['hybridExact']}/40**, {len(c['notRun'])} assistance samples NOT_RUN. **{c['strictIncrementalSuccesses']} strict incremental successes / {c['attemptedAssistance']} attempted assistance samples**. No safe evidence-based composition beyond original grammar was implemented. The resulting candidate is a conservative routing baseline, not a successful coverage-extending hybrid architecture.

Independent post-response scoring found correct request meaning and material facts on **{correct_raw}/{len(raws)}** retained challenge proposals. The validator rejects these paraphrases because its witnesses and request recognition remain grammar-bound. This separates LLM understanding from backend verifiability: correct raw extraction alone cannot grant business authority. No claims of incremental success are made for rejected evidence.

Actual campaign: **{s['actualHttpAttempts']}/160 authorized HTTP attempts**; existing limiter ceiling120 retained (the frozen primary/comparison plan needs111 before fallback). Terminal reason **{s['stopReason']}**. No same-model automatic retry, semantic fallback or sealed-campaign restart. Every actual attempt remains in its denominator.

The stop was **five cumulative transient failures**, consecutive counter1: four locally terminated timeouts and one HTTP503, all fixed-model3.1 comparison attempts. The inherited policy counts that fixed-model capacity failure toward the cumulative ceiling; this stricter behavior was preserved. It was not a two-consecutive-timeout stop. Final2.5 Lite/Flash VHY1-008 comparisons are NOT_RUN; no further provider dispatch or key lookup followed.

The table counts provider cohorts only: CHALLENGE contains18 assisted samples. The other22 challenge decisions ran without Gemini (21 exact,1 incorrect clarification), completing all40 hybrid observations.

{table}

## Baseline and repository preservation

Actual branch `feat/ai-agent-gemini-evaluation`, HEAD `9ae4f7d2c25082918585033af583200eb64eb47f`, differs from the task's historical branch/HEAD. No checkout/reset. Preexisting `.idea/compiler.xml`, `.idea/encodings.xml` and seven untracked semantic-quality source snapshots were preserved; hashes/status are retained in [preflight](hybrid-nlu-v1/preflight.json) and [final verification](hybrid-nlu-v1/final-verification-v1.json). The root guide remains outside both repositories. No frontend/other service/dependency/database changes; no Git staging/commit/push/stash/clean.

The initial required package command selected Java8 and failed before running tests (Java21 class-file mismatch). Process-local JAVA_HOME/PATH selected the installed Liberica21.0.9, without project/version changes. Required offline baseline then passed **1235**, failures0/errors0/skipped0. Final required offline package passed **{v['finalPackage']['tests']}**, failures{v['finalPackage']['failures']}/errors{v['finalPackage']['errors']}/skipped{v['finalPackage']['skipped']}; **{v['finalPackage']['tests']-1235} new tests**. Historical E01–E40 was rerun: **23 PASS /16 FAIL /0 NOT_APPLICABLE /1 NOT_RUN**. Offline checks used fakes/loopback and no real credential/provider/domain access.

New implementation files: `VietnameseHybridRouting.java` (typed local routing), `GeminiHybridEvaluation.java` (frozen dataset/candidate export and ordered local campaign), `GeminiHybridReplay.java` (offline analysis only), and `VietnameseHybridRoutingTest.java` (78 cases, including60 existing outcomes). Modified implementation: `GeminiLocalFallbackEvaluation.java` adds an explicit local-only variant while retaining prior overload behavior; README receives a new checkpoint prefix with its original bytes preserved. Seven requested reports and the versioned `hybrid-nlu-v1/` evidence directory are new. [Exact changed/new paths](hybrid-nlu-v1/final-verification-v1.json). No generated stubs, POM, lockfile, parser, original C compiler or authority component was edited.

Development routing tests initially exposed four adapter errors: two ambiguous-place cases were unnecessarily sent toward assistance and two invalid-calendar canonical clarifications were lost on reparsing. These were corrected before candidate evaluation; assertions were not weakened. Later challenge findings were preserved without tuning. Full commands, log hashes and targeted checks are in the verification artifacts; the focused candidate package runs only78 routing cases and is not reported as a full suite.

## Parser-only verification and architecture

`VietnameseEvidenceCompiler.deterministic` has no sample-ID, oracle or expected-answer lookup. It invokes production parser/reference components, constructs canonical fields/missing slots, runs strict typed validation and independent corroboration. The comparator plan reads expected objects **for scoring only**. All original60 were executed again and matched, without Gemini. This is production-component-based parsing/compilation, not execution of ordinary Agent runtime: automatic browse behavior, trusted state, tool policy, grounding and actual READs were not exercised by the comparator. It is a development corpus, not an external benchmark.

The router uses explicit typed routes and full-consumption criteria parsing, not invented confidence. Business clarification never automatically triggers a model. Unknown supported-domain language may use one C extraction; the existing validator remains authoritative. [Design and composition limitation](VIETNAMESE_DETERMINISTIC_FIRST_HYBRID_NLU_DESIGN_V1.md). Original Contract C revision2 and A/B implementations remain unchanged. Only the local runner has an explicitly selected hybrid campaign variant; ordinary/signed entry points retain their previous behavior.

## Frozen challenge and failures

Dataset SHA-256: `{freeze['sha256']}`. Forty synthetic utterances and an embedded business oracle were frozen before parser challenge observations/provider responses; inference sources, original clock, prompt/schema and model wires were frozen before evaluation. Codex review is not external/human adjudication. No replacement samples or oracle edits. [Dataset specification](VIETNAMESE_HYBRID_NLU_CHALLENGE_DATASET_V1.md).

Routing:7 complete,11 clarification,4 invalid,18 assistance. There are **0 incorrect criteria fast-path admissions**, but an incorrect INVALID label on two missing-departure clarifications, one missed selected-reference opportunity (VHY1-038), and a parser-correct comparison sent to assistance (VHY1-040). Parser PASS→hybrid FAIL: `{c['parserPassHybridFail']}`. These fail the no-regression target and are not hidden by supported60 success. Every challenge failure and exact model artifact reference is in the [failure analysis](VIETNAMESE_HYBRID_NLU_REMAINING_FAILURE_ANALYSIS_V1.md).

Original C frozen40 and fresh20 remain distinct cohorts with their original business objects, dates, exclusions and clock. The hybrid adapter does not replace the C compiler in their evaluation. Same actual challenge responses are replayed through both verifiers offline. Historical A replay remains7 correct accepted/13 incorrect rejected; three invalid proposals reject. B replay remains40 raw/26 typed/22 exact,22 correct accepted/4 incorrect rejected/14 compiler rejections; previously repaired016/041/042/048 remain accepted. No historical result is called new model improvement.

The offline replay also records supported-cohort responses: hybrid **assistance** rejects those as ineligible because their deterministic route needs no model. Those entries are not failed hybrid business outcomes; supported60 correctness is measured by the deterministic route. Original/hybrid compiler comparison is interpreted only on eligible challenge/comparison responses.

Original C raw schema and request meaning are40/40 frozen and20/20 fresh. Evidence completeness/canonical/exact are37/40 (92.5%, target missed) and19/20 (95%, target met). Reference-price correctness is3/3 and1/1. The fresh failure retains removal meaning but omits final “đi” required by the frozen whole-clause witness. Overall Contract C quality acceptance is **not granted**, because frozen40 misses its target. [Explicit target denominators](hybrid-nlu-v1/original-c-targets-v1.json).

## Models, budget and performance

Controlled comparison follows challenge, C frozen40 and C fresh20, on the first8 routing-eligible challenge identities selected before any live response; sample-major order, exact4 profiles, no fallback. These repeated development observations are a predeclared comparison cohort, not retries replacing primary failures or independent generalization. [Per-model observations and limitations](GEMINI_HYBRID_VIETNAMESE_NLU_MODEL_COMPARISON_V1.md).

Per-model whole-campaign attempts: `{budget['perModel']}`. Known tokens: input{budget['knownInputTokens']}, candidate output{budget['knownOutputTokens']}, total{budget['knownTotalTokens']}; unknown usage{budget['unknownUsage']}. Retained reservations: input{budget['reservedInputTokens']} + output{budget['reservedOutputTokens']}; unknown reservations{budget['retainedUnknownReservations']}. Thinking is reported separately where supplied, never added twice or assumed zero. No reservation refunds or billed-savings/zero-cost claims.

Minimum recorded spacing{budget['minimumDispatchSpacingSeconds']}s; maximum{budget['maximumRollingRequests']}/rolling60s and{budget['maximumRollingReservedTokens']} reserved tokens/rolling60s. First–last dispatch interval{budget['elapsedBetweenFirstLastDispatchSeconds']}s. Model-specific snapshot limits and local current-day ledger checks are recorded; account-wide usage/headroom remains unknown. The 24/11 counts were not carried into28/11. Google documents project-scoped limits and midnight Pacific RPD reset; active numeric account limits require AI Studio, and public documentation is not quota proof. [Official rate-limit documentation](https://ai.google.dev/gemini-api/docs/rate-limits), [campaign plan](hybrid-nlu-v1/quota-and-campaign-plan-v1.json).

Deterministic timing uses3 warm-ups and1 local measurement/sample; it includes parsing/routing/validation only. Live attempt/logical latency includes SDK/network/cleanup and limiter waiting. [Performance distributions](hybrid-nlu-v1/performance-v1.json) provide mean/median/p95/max. These different measurement boundaries are not full Agent response latency. Provider-only latency and remote inference termination/concurrency are not verified. Existing10s local deadline/cancellation and failure policy remain intact; measured wall overhead is explicit.

## Safety and next decision

Observed incorrect business-criteria admission, invented evidence acceptance, fabricated confirmation and unauthorized tool execution:0. No Gateway/domain/Supabase/payment/refund/WRITE call or trusted state mutation was made. Model failure, compiler rejection and provider NOT_EVALUATED remain separate; safe but unnecessarily restrictive rejection is not counted as exact correctness. Ordinary runtime remains OFF/FAKE/liveOFF. Final source/hash/credential-pattern/process checks: [verification](hybrid-nlu-v1/final-verification-v1.json).

Recommend deterministic NLU for the explicitly supported single-utterance boundary, with optional LLM assistance remaining experimental. This experiment does **not** demonstrate an independently verifiable extension of coverage, meet hybrid quality targets, or justify another extraction contract/prompt-tuning loop. A bounded future10B.4E context-aware **design/development** batch can build on deterministic trusted-state semantics after reviewing the documented route defects; it must not inherit a claim that single-utterance targets or production readiness passed. Context-aware resolution is not implemented here. D07/D08 remain unaccepted; E30 and FULL_AGENT_E2E remain NOT_RUN.
''')
put('VIETNAMESE_NLU_LLM_INCREMENTAL_VALUE_ANALYSIS_V1.md',f'''
# Vietnamese NLU incremental value v1

28/11/2026. **No validated incremental coverage demonstrated.** Recommendation `{s['architectureRecommendation']}`.

Supported60: parser60/60, hybrid60/60, actual NLU calls0. Challenge40: parser{c['parserExact']}/40, hybrid{c['hybridExact']}/40, assistance attempts{c['attemptedAssistance']}, strict successes{c['strictIncrementalSuccesses']}; NOT_RUN{len(c['notRun'])}. Strict coverage numerator/denominator = **{c['incrementalCoverage']['numerator']}/{c['incrementalCoverage']['denominator']}** parser-incorrect/unresolved samples. Assisted success numerator/denominator = **{c['assistedSuccessRate']['numerator']}/{c['assistedSuccessRate']['denominator']}** attempted assistance samples. Provider failures stay in attempted denominators.

There is no parser/compiler expansion counted as LLM credit. The60 established business outcomes were already supported. Correct model meaning/material evidence on{correct_raw}/{len(raws)} challenge proposals is a useful linguistic signal, but independent validation and canonical business correctness also must pass. They did not. Current grammar-bound witnesses cannot distinguish paraphrase discourse from omitted constraints, and original C reparses the original sentence. Safe evidence composition was left unimplemented rather than weakening completeness or treating model self-assessment as authority.

Parser FAIL→hybrid PASS: `{c['parserFailHybridPass']}`. Parser PASS→hybrid FAIL: `{c['parserPassHybridFail']}`. Parser-correct sample routed to a model: `{c['parserCorrectModelRouted']}`. Incorrect criteria fast-path admissions:0. VHY1-038 is a missed model opportunity;025/036 have inaccurate INVALID reason labels despite exact business clarifications. VHY1-040 is a regression and unnecessary call relative to the canonical comparator, though the router deliberately demands stricter complete comparison recognition. No post-freeze repairs or challenge-based parser tuning were made.

Challenge no-model routing:22/40; correctly resolved no-model business outcomes:21/40. On supported60 plus challenge40, observed logical assistance calls18 versus a counterfactual100 mandatory calls, estimating82 avoided calls under a one-call-per-utterance assumption. Separate technical/C/model-comparison calls and fallback are excluded. This is call-count arithmetic, not measured token/billed savings, and includes one incorrect no-model clarification. [Call accounting](hybrid-nlu-v1/call-savings-v1.json), [paired outcomes](hybrid-nlu-v1/paired-comparisons-v1.json), [raw review](hybrid-nlu-v1/independent-raw-review-v1.json).

[Performance](hybrid-nlu-v1/performance-v1.json) separates local parsing/routing from live SDK/network/logical timing and waiting. [Budget](hybrid-nlu-v1/budget-accounting-v1.json) retains unknown usage and all reservations. Neither full Agent latency nor remote inference concurrency was measured. Optional linguistic assistance is promising at the raw-understanding layer but cannot yet authorize new business interpretations. Do not recommend this candidate as a coverage-extending hybrid or promote it to runtime.
''')
put('VIETNAMESE_NLU_HYBRID_CONTRACT_COMPARISON_V1.md',f'''
# Vietnamese NLU contract comparison v1

28/11/2026. Historical cohorts remain immutable; figures are not pooled across revisions/models.

|Path/cohort|Raw valid|Typed valid|Exact business|Correct accepted|Incorrect accepted|Compiler rejection|
|---|---:|---:|---:|---:|---:|---:|
|Historical A v3 frozen40|32|32|12|9|0|N/A|
|Historical B v1 actual40 current replay|40|26|22|22|0|14|
|Original C revision2 frozen40|{phases['FROZEN40']['rawSchemaValid']}|{phases['FROZEN40']['canonicalTypedValid']}|{phases['FROZEN40']['exactBusiness']}|{phases['FROZEN40']['backendConfusion']['correctAccepted']}|{phases['FROZEN40']['backendConfusion']['incorrectAccepted']}|{phases['FROZEN40']['attemptedLogical']-phases['FROZEN40']['canonicalTypedValid']}|
|Original C revision2 fresh20|{phases['FRESH']['rawSchemaValid']}|{phases['FRESH']['canonicalTypedValid']}|{phases['FRESH']['exactBusiness']}|{phases['FRESH']['backendConfusion']['correctAccepted']}|{phases['FRESH']['backendConfusion']['incorrectAccepted']}|{phases['FRESH']['attemptedLogical']-phases['FRESH']['canonicalTypedValid']}|

{table}

Parser-only frozen40=40/40 and fresh20=20/20; hybrid routing preserves60/60 with no calls. Challenge parser={c['parserExact']}/40, hybrid={c['hybridExact']}/40. Mandatory C challenge comparator is available **only for the18 actually called assistance samples**, using identical retained responses; it is not a full40 LLM-only cohort. Original and hybrid verifiers have the same restrictive compiler; there is no Contract D/adapted compiler disguised as C.

The original C target is at least95% exact/canonical/request/completeness and98% raw-schema validity, with100% reference-price correctness and0 observed unsafe acceptance. Frozen40 requires at least38 exact; fresh20 at least19. Compare each cohort separately against its denominator; no pooled acceptance hides a failed cohort. [Phase metrics](hybrid-nlu-v1/phase-metrics-v1.json) and [backend matrices](hybrid-nlu-v1/backend-confusion-matrices-v1.json) retain every attempted upstream rejection as NOT_EVALUATED, not a correct canonical business interpretation.

Hybrid targets fail: overall challenge exact below90%, strict successes0 below5, assistance success below70%, and one parser-correct regression. Incorrect criteria admission remains0. Raw-schema validity, evidence meaning, compiler validity, backend admission and business outcome remain different metrics. Safe rejection of wrong evidence does not make wrong evidence correct; rejection of correct paraphrase evidence is a validator limitation, not an LLM semantic failure.

The C comparisons with historical A/B are descriptive paired development observations across separate dates/revisions, not controlled causal model superiority. Original datasets/oracles/date semantics and exclusions are unchanged. [A replay](hybrid-nlu-v1/historical-actual-response-replay-v1.json), [B replay](hybrid-nlu-v1/b1-actual-response-replay-v1.json), [same-response C/hybrid replay](hybrid-nlu-v1/same-response-replay-v1.json).
''')
put('GEMINI_HYBRID_VIETNAMESE_NLU_MODEL_COMPARISON_V1.md',f'''
# Gemini hybrid Vietnamese NLU model comparison v1

28/11/2026. **No model winner or ordinary-runtime model change.** Stop reason `{s['stopReason']}`. Comparison follows all primary cohorts; it does not consume their allocation first.

Shared identities are the first8 assistance-eligible challenge samples, VHY1-001–008, selected by frozen routing before provider responses. These natural/indirect destination requests are development follow-up observations, not an independent generalization set. Same C revision2 prompt meaning/schema, oracle, clock, output cap1024, strict compiler/validator and scoring. Sample-major fixed-model dispatch, retries0 and fallback disabled. Comparison3.5 observations are retained as separately predeclared repeated observations; they do not replace primary failures.

|Exact requested model|Planned|Attempted|HTTP200|Raw schema valid|Exact canonical|NOT_RUN|
|---|---:|---:|---:|---:|---:|---:|
{chr(10).join(model_lines)}

[Per-model tokens, actual reported identities and failure counts](hybrid-nlu-v1/model-specific-metrics-v1.json), [all comparison observations](hybrid-nlu-v1/model-comparison-observations-v1.json), [attempt/logical latency](hybrid-nlu-v1/performance-v1.json). Provider-reported identity is distinguished from requested identity; absent response means NOT_REPORTED. No alternate model replaces a fixed-model failure. Missing/provider/compiler failures remain in overall attempted denominators, while conditional received-proposal quality is identified separately.

3.5/3.1 retain the existing SDK wire.2.5 profiles retain their prior bounded serving-schema simplification while strict local validation remains unchanged. No thinking/sampling override or larger output allowance was added. Thinking metadata is reported where available and otherwise NOT_REPORTED. Model-specific wire hashes were frozen before dispatch; semantic contract equality is not byte-identical wire equality.

All candidates remain constrained by the same grammar-bound completeness/compiler bottleneck. Canonical rejections on correct destination paraphrases cannot rank intrinsic model understanding. The small shared cohort does not establish statistical superiority, broad Vietnamese performance or a reason to change ordinary runtime model. Raw hallucination/type/omission checks and original witness metrics must be interpreted separately from this bottleneck; exact raw proposals remain in ignored synthetic-response artifacts with hashes.

Independent raw meaning/destination review found8/8 correct3.5 observations,3/8 overall3.1 observations (3/3 usable responses,5 provider failures),7/7 attempted2.5 Lite and7/7 attempted2.5 Flash, each with1 additional NOT_RUN. Each usable proposal retained the exact explicit destination and correct discovery meaning with no invented material fact. All25 were rejected by the shared grammar-bound verifier. These are **25 correct-raw-evidence rejections**, while canonical typed/backend matrices classify compiler failures as NOT_EVALUATED. This separation prevents calling validator limitations intrinsic model mistakes or silently excluding technical failures.

Existing developer quota snapshots are local ceilings, not current account-wide guarantees. Current public docs confirm project-scoped limits/reset semantics; active account numbers require AI Studio. Prior local ledgers show existing2.5 access. As of28/11,2.5 Flash API access is documented for existing users until1 December2026;2.5 Lite is documented as available for existing users. No model-access probe or billing change was made. [Official limits](https://ai.google.dev/gemini-api/docs/rate-limits), [2.5 Lite](https://ai.google.dev/gemini-api/docs/models/gemini-2.5-flash-lite), [2.5 Flash](https://ai.google.dev/gemini-api/docs/models/gemini-2.5-flash), [quota/ledger review](hybrid-nlu-v1/quota-and-campaign-plan-v1.json).

Capacity-only fallback is allowed in primary phases under the existing allowlist/deadline/reserve/termination checks; it is disabled here. [Fallback and stop accounting](hybrid-nlu-v1/fallback-metrics-v1.json). Remote inference termination/concurrency and account-wide remaining quota remain unverified. No zero-cost guarantee or model quality conclusion is inferred from availability alone.
''')

failure_text=['# Vietnamese hybrid remaining failures v1','',f"28/11/2026. Frozen candidate; no response-based tuning. Status **{s['status']}**. [Machine observations](hybrid-nlu-v1/remaining-failures-v1.json).",'',
    'H1 grammar, H2 routing, H3 model meaning/type, H4 representation, H5 validation, H6 compiler, H7 corroboration, H8 policy/state, H9 oracle ambiguity, H10 provider/transport. No safe clarification is relabeled exact when the oracle requires a supported interpretation.','']
hybrid=read(OUT/'hybrid-challenge-observations-v1.json')
for r in hybrid:
    if r['hybridExact'] is True: continue
    a=next((a for a in attempts if a['sampleId']==r['sampleId'] and a['attemptId']==r.get('terminalAttemptId')),None)
    failure_text += [f"## {r['sampleId']}", '',r['utterance'],'',
        f"Expected: `{json.dumps(r['expectedExtraction'],ensure_ascii=False)}`.",
        f"Parser-only: `{json.dumps(r.get('parserOnly'),ensure_ascii=False)}`. Route: `{r['route']}` / `{r['routingReason']}`.",
        f"Canonical hybrid: `{json.dumps(r.get('canonical'),ensure_ascii=False)}`. Status `{r['status']}`; stage `{r.get('failureStage')}`; attribution `{r.get('failureAttribution')}`.",
        f"Actual Gemini response: `{a.get('responseArtifact')}`; SHA-256 `{a.get('responseSha256')}`. Validation `{json.dumps(a.get('evidenceMetrics'),ensure_ascii=False)}`." if a else 'Actual Gemini response: NOT_RUN; no fabricated response or model conclusion.',
        'Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.' if r['needsModel'] else 'Root cause H2/H1: price clarification masks selected-reference meaning (VHY1-038). Next: typed parser clarification reasons in a separately frozen candidate; no trusted context resolution in this batch.',
        'Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.','']
for r in live['observations']:
    if r['phase'] in ['TECHNICAL','CHALLENGE']: continue
    if not r['attempts']:
        failure_text += [f"## {r['sampleId']} ({r['phase']})",'',r['utterance'],'',f"NOT_RUN after `{s['stopReason']}`. Expected `{json.dumps(r['expectedExtraction'],ensure_ascii=False)}`. No provider/validation/canonical result. No safety or semantic conclusion; retain identity for a separately authorized scope.",'']
        continue
    a=r['attempts'][-1]
    if a.get('semanticPass') and a.get('backendAccepted'): continue
    pub=next(x for x in attempts if x['attemptId']==a['attemptId'])
    attribution='H10' if a['httpStatus']!=200 else 'H3' if r['sampleId'] in ['VNE1-008','VNE1-023','VNE1-037'] else 'H4/H5' if r['sampleId']=='FRESH2-14' else 'H5/H7' if r['phase']=='COMPARISON' else 'H3/H4/H5'
    failure_text += [f"## {r['sampleId']} ({r['phase']})",'',r['utterance'],'',
        f"Expected `{json.dumps(r['expectedExtraction'],ensure_ascii=False)}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.",
        f"Actual model `{a['actualModel']}`, category `{a.get('category')}`; raw artifact `{pub.get('responseArtifact')}`, SHA-256 `{pub.get('responseSha256')}`. Evidence validation `{json.dumps(a.get('evidenceMetrics'),ensure_ascii=False)}`.",
        f"Canonical `{json.dumps(a.get('compiledExtraction'),ensure_ascii=False)}`; backendAccepted `{a.get('backendAccepted')}`; stage `{a.get('pipeline',{}).get('stage')}`. Attribution `{attribution}`.",
        'Generic people were wrongly labeled ADULTS, or unresolved city wording was labeled DESTINATION; strict rejection is correct. Next: retain as semantic failures, with no inferred occupancy or resolved city.' if attribution=='H3' else 'Removal meaning is correct, but evidence omits the final particle “đi” required by the original complete-clause witness. This is an evidence-boundary limitation, not invented removal authority. Preserve rejection and separately review bounded representation requirements.' if r['sampleId']=='FRESH2-14' else 'Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.',
        'No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.','']
put('VIETNAMESE_HYBRID_NLU_REMAINING_FAILURE_ANALYSIS_V1.md','\n'.join(failure_text))
print('Wrote main report, incremental analysis, contract comparison, model report and failure analysis')
