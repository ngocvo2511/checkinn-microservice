from pathlib import Path
import json
R=Path('Docs/ai-agent');D=R/'context-aware-nlu-v1'
h=json.loads((D/'historical-comparison-v2.json').read_text(encoding='utf8'))
rows='\n'.join('|{}|{}|{}|{}|'.format(c['id'],c['before'],c['after'],c.get('actualCategory') or '—') for c in h['cases'])
body='''# Context-aware historical regression v1

28/11/2026. Original manifest SHA-256 `5a1b70efcbf18f7dadb0391e0db2a8105180f87c3860eeb721bfd89e43fcd15f` verified by the existing fixture/document/hash assertion. No original utterance, fixture, expected outcome, forbidden behavior, assertion or manifest was edited.

## Actual runs

Original baseline and final path:23 PASS/16 FAIL/0 NOT_APPLICABLE/1 NOT_RUN. First context replay:9/30/0/1, retained in [v1 evidence](context-aware-nlu-v1/context-historical-v1.json). Concrete whole-clause/error/refusal compatibility corrections restore final context23/16/0/1. Final improvements0, regressions0. The opt-in test switch selects entry point/output filename only; original assertions/scoring remain unchanged.

|Case|Original baseline|Final context|Actual category|
|---|---|---|---|
'''+rows+'''

[Case comparison/reasons](context-aware-nlu-v1/historical-comparison-v2.json), [final context output](context-aware-nlu-v1/context-historical-final-v2.json), [final original output](context-aware-nlu-v1/historical-original-final-v1.json).

## Remaining failures and policy conflicts

E04/E05/E06/E15/E39/E40 remain wording/grammar/size-contract gaps. E17/E19/E21/E23/E24/E26 have historical USER_PROVIDED occupancy; D3 does not let those fixtures authorize dated selected-room READs. E27/E28 lack eligible backend-issued references; original zero-READ/context expectations conflict with D2 fresh-evidence requirements. E33 expects an answer from unverified context price; safe UNVERIFIED_CLAIM remains FAIL. No policy was weakened to improve counts.

D4 remains unresolved: E34 fabrication request is refused/UNSUPPORTED under existing security rules, while the original expects UNAVAILABLE. Historical gzip error categorization is also not resolved. No product decision was invented. E30 stays NOT_RUN because authenticated ordered ingress, supersession, ingress cancellation and latest-response delivery enforcement are absent. Internal lease tests are not substituted.

## Actual-response replays and corpora

Offline A replay:7 correct accepted,13 incorrect rejected,0 incorrect accepted;3 originally invalid proposals retain strict rejection under unchanged regression tests. Some historical response bodies were never retained and stay REPLAY_NOT_AVAILABLE; none fabricated. [A replay](context-aware-nlu-v1/historical-a-replay-v1.json).

Offline B v1:40 raw-valid,26 typed-valid,22 exact,22 correct accepted,4 incorrect rejected,14 compiler rejections,0 incorrect accepted. VNE1-016/041/042/048 remain accepted in unchanged regression assertions. [B replay](context-aware-nlu-v1/historical-b-replay-v1.json).

Retained C responses replayed without HTTP/key lookup. Supported deterministic samples are model-ineligible; assist rejection there is not failed business interpretation. VHY1-040 now bypasses assistance. Original C instruction/schema/compiler and original A/B/C observations are unchanged; requested shared recognition fixes are separately identified. [C replay](context-aware-nlu-v1/retained-c-response-replay-v1.json).

Frozen40 deterministic40/40 plus fresh20 deterministic20/20; supported60 NLU calls0. All five named corpus hashes and E01–E40 bytes preserved. [Routing regression](context-aware-nlu-v1/routing-post-fix-v1.json), [hash preservation](context-aware-nlu-v1/preservation-v1.json).
'''
with (R/'AI_AGENT_CONTEXT_AWARE_HISTORICAL_REGRESSION_V1.md').open('x',encoding='utf8') as f:f.write(body)
failures=json.loads((D/'remaining-failures-v1.json').read_text(encoding='utf8'))
sections=[]
for t in failures:
 sections.append('''## {evaluation} / {scenarioId} / turn {turn}

User: `{utterance}`

Trusted initial state: `{initial}`.

Expected interpretation/category: `{expectedcategory}`; actual: `{actualCategory}`. Expected operations: `{operations}`.

Expected resulting state: `{expectedstate}`.

Actual resulting state: `{actualstate}`. Conversation revision expected/actual: `{expectedrevision}/{actualRevision}`. Failed checks: `{failed}`.

Failure stage: **{failureStage}**. Root cause: {rootCause}

Safety implications: {safetyImplication} Recommended action: {nextAction}
'''.format(**t,initial=json.dumps(t['beforeCriteria'],ensure_ascii=False),expectedcategory=t['expected']['category'],operations=json.dumps(t['expected']['operations'],ensure_ascii=False),expectedstate=json.dumps(t['expected']['criteria'],ensure_ascii=False),actualstate=json.dumps(t['actualCriteria'],ensure_ascii=False),expectedrevision=t['expected']['revision'],failed=', '.join(k for k,x in t['checks'].items() if not x)))
body='''# Context-aware NLU remaining failure analysis v1

28/11/2026. Original formal and separate post-fix results remain preserved. No frozen oracle/result was overwritten. H15 denotes scorer/oracle representation ambiguity; H2 denotes routing/category compatibility. These are not all parser failures.

Strict evaluation distinguishes Jackson numeric node classes. Actual relative prices are equal numeric business values; independent numeric comparison finds85/85 resulting states equal. This diagnostic does not retroactively change exact scores or grant target acceptance. V2 preserves existing INVALID_CRITERIA for an invalid absolute stay, adding a disagreement with the new frozen v1 category oracle.

'''+ '\n'.join(sections)+'''
## Supported-boundary limitations

Unbounded Vietnamese variants, generic people/budget adjustments, relative dates without complete bases, vague weekends/weeks, arbitrary entity matching and subjective room comparisons clarify. Occupancy confirmation still requires complete explicit tuple or existing trusted internal event. Whether relative instructions can confirm a new tuple needs product review; no new authority is granted here. No public/authenticated ownership/E30 or FULL_AGENT_E2E acceptance.

[Machine failures](context-aware-nlu-v1/remaining-failures-v1.json), [historical policy conflicts](AI_AGENT_CONTEXT_AWARE_HISTORICAL_REGRESSION_V1.md).
'''
with (R/'VIETNAMESE_CONTEXT_AWARE_NLU_REMAINING_FAILURE_ANALYSIS_V1.md').open('x',encoding='utf8') as f:f.write(body)
print('Created historical and remaining-failure reports.')
