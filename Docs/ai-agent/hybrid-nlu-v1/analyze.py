"""Derive this batch's evidence from frozen inputs and terminal local records; no credentials/network."""
import collections
import datetime as dt
import hashlib
import json
import math
import pathlib
import statistics
import unicodedata

ROOT = pathlib.Path(__file__).resolve().parents[3]
OUT = pathlib.Path(__file__).resolve().parent
LOCAL = ROOT / 'ai-agent-service/.local/hybrid-nlu-v1'


def read(p):
    return json.loads(p.read_text(encoding='utf-8-sig'))


def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


def write(name, value):
    path = OUT / name
    with path.open('x', encoding='utf-8') as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2)


def norm(s):
    return ''.join(c for c in unicodedata.normalize('NFD', s.lower().replace('đ', 'd')) if not unicodedata.combining(c)).strip()


def semantic(x):
    return dict(action=x.get('action'), intent=x.get('intent'), criteria=x.get('fields', x.get('criteria', {})),
                reference=x.get('reference', ''), missingSlots=sorted(x.get('missingSlots', [])), inferredFields=x.get('inferredFields', []))


def distribution(values):
    values = sorted(values)
    return dict(count=len(values), mean=statistics.mean(values), median=statistics.median(values),
                p95=values[math.ceil(.95 * len(values)) - 1], maximum=max(values)) if values else dict(count=0, status='NOT_APPLICABLE')


def redact_raw(value):
    if isinstance(value, list):
        return [redact_raw(v) for v in value]
    if isinstance(value, dict):
        return {k: redact_raw(v) for k,v in value.items() if k not in ['actualExtractionText','semanticProposal','evidenceProposal','providerErrorBody']}
    return value


campaign = read(LOCAL / 'campaign.json')
assert campaign['stopReason'] not in ['RUNNING', 'OFFLINE_PREFLIGHT']
offline = read(OUT / 'offline-observations-v1.json')
source_rows = campaign['observations']
by_id = {x['sampleId']: x for x in source_rows}
attempts = [dict(a, sampleId=r['sampleId'], phase=r['phase']) for r in source_rows for a in r['attempts'] if a['status'] == 'ATTEMPTED']
assert len(attempts) == campaign['actualHttpAttempts']

# Retain raw synthetic envelopes/text exclusively in ignored .local; public evidence contains structured decisions and hashes.
public_attempts = []
for a in attempts:
    public = {k: v for k, v in a.items() if k not in ['actualExtractionText', 'evidenceProposal', 'providerErrorBody']}
    if a.get('actualExtractionText'):
        public['actualExtractionTextSha256'] = hashlib.sha256(a['actualExtractionText'].encode()).hexdigest()
    if a.get('responseArtifact'):
        p = ROOT / a['responseArtifact']
        public['responseSha256'] = digest(p)
        envelope = read(p)
        public['thinkingTokens'] = envelope.get('usageMetadata', {}).get('thoughtsTokenCount', 'NOT_REPORTED')
        public['finishReason'] = envelope.get('candidates', [{}])[0].get('finishReason', 'NOT_REPORTED')
    else:
        public['thinkingTokens'] = 'NOT_REPORTED'
    if a.get('providerErrorBody'):
        public['sanitizedProviderErrorSha256'] = hashlib.sha256(a['providerErrorBody'].encode()).hexdigest()
    public_attempts.append(public)
write('actual-attempts-v1.json', public_attempts)

phase_metrics = {}
for phase in ['TECHNICAL', 'CHALLENGE', 'FROZEN40', 'FRESH', 'COMPARISON']:
    rows = [r for r in source_rows if r['phase'] == phase]
    aa = [a for a in attempts if a['phase'] == phase]
    terminal = [r['attempts'][-1] for r in rows if r['attempts'] and r['attempts'][-1]['status'] == 'ATTEMPTED']
    matrix = collections.Counter()
    for a in terminal:
        if not a.get('schemaValid'):
            matrix['NOT_EVALUATED'] += 1
        else:
            matrix[('correct' if a.get('semanticPass') else 'incorrect') + ('Accepted' if a.get('backendAccepted') else 'Rejected')] += 1
    metrics = dict(planned=len(rows), attemptedLogical=len(terminal), actualAttempts=len(aa), notRun=len(rows)-len(terminal),
                   http200=sum(a['httpStatus'] == 200 for a in aa), rawSchemaValid=sum(a.get('evidenceSchemaValid', False) for a in terminal),
                   legacyWitnessComplete=sum(a.get('rawEvidenceExact', False) for a in terminal),
                   canonicalTypedValid=sum(a.get('schemaValid', False) for a in terminal), exactBusiness=sum(a.get('semanticPass', False) for a in terminal),
                   backendConfusion={k: matrix[k] for k in ['correctAccepted', 'correctRejected', 'incorrectAccepted', 'incorrectRejected', 'NOT_EVALUATED']},
                   latencyMillis=distribution([a['latencyMillis'] for a in aa]),
                   knownInputTokens=sum(a.get('inputTokens') or 0 for a in aa), knownOutputTokens=sum(a.get('outputTokens') or 0 for a in aa),
                   knownTotalTokens=sum(a.get('totalTokens') or 0 for a in aa), unknownUsage=sum(a['actualUsageStatus'] == 'UNKNOWN' for a in aa))
    phase_metrics[phase] = metrics
write('phase-metrics-v1.json', phase_metrics)
targets={}
for phase in ['FROZEN40','FRESH']:
    rows=[r for r in source_rows if r['phase']==phase]
    terminal=[r['attempts'][-1] for r in rows if r['attempts'] and r['attempts'][-1]['status']=='ATTEMPTED']
    refs=[r for r in rows if r['expectedExtraction'].get('fields',{}).get('referencePriceExclusive',{}).get('value') is True]
    metrics=phase_metrics[phase]
    targets[phase]=dict(planned=len(rows),attempted=len(terminal),rawSchema=dict(correct=metrics['rawSchemaValid'],denominator=len(terminal),target=.98),
        evidenceComplete=dict(correct=metrics['legacyWitnessComplete'],denominator=len(terminal),target=.95),
        requestMeaning=dict(correct=sum(a.get('evidenceMetrics',{}).get('requestCorrect',False) for a in terminal),denominator=len(terminal),target=.95),
        canonicalTyped=dict(correct=metrics['canonicalTypedValid'],denominator=len(terminal),target=.95),
        exactBusiness=dict(correct=metrics['exactBusiness'],denominator=len(terminal),target=.95),
        referencePrice=dict(correct=sum(r.get('semanticPass',False) for r in refs),denominator=len(refs),target=1),
        observedIncorrectAccepted=metrics['backendConfusion']['incorrectAccepted'])
write('original-c-targets-v1.json',targets)

hybrid = []
raw_review = []
reference_reviews={r['sampleId']:r for r in read(OUT/'reference-raw-review-v1.json')}
for row in offline['challenge40']:
    r = dict(row)
    live = by_id.get(row['sampleId'])
    terminal = live['attempts'][-1] if live and live['attempts'] and live['attempts'][-1]['status'] == 'ATTEMPTED' else None
    r['actualAttempts'] = len(live['attempts']) if live else 0
    r['status'] = 'ATTEMPTED' if terminal else 'NOT_RUN' if row['needsModel'] else 'DETERMINISTIC_EVALUATED'
    r['hybridExact'] = bool(terminal.get('semanticPass') and terminal.get('backendAccepted')) if terminal else row['hybridDeterministicExact'] if not row['needsModel'] else None
    r['strictIncrementalSuccess'] = not row['parserExact'] and r['hybridExact'] is True and bool(terminal and terminal.get('rawEvidenceExact'))
    r['canonical'] = terminal.get('compiledExtraction') if terminal else row['hybridDeterministic']
    r['failureStage'] = terminal.get('pipeline', {}).get('stage') if terminal else 'ROUTING' if not r['hybridExact'] else None
    if terminal:
        r['terminalAttemptId'] = terminal['attemptId']
        r['originalCComparator'] = 'See same-response-replay-v1.json; no additional HTTP'
        proposal = terminal.get('evidenceProposal')
        review = dict(sampleId=row['sampleId'], proposalAvailable=proposal is not None, method='Oracle-based post-response scoring, not runtime validation')
        if proposal:
            expected = row['oracle']
            review['requestMeaningCorrect'] = proposal['request'] == expected['expectedRequestMeaning']
            city = expected['expectedExplicitFacts'].get('cityName')
            if city:
                review['rawMeaningAndFactsCorrect'] = (review['requestMeaningCorrect'] and len(proposal['facts']) == 1
                    and proposal['facts'][0]['type'] == 'DESTINATION' and proposal['facts'][0]['text'] in row['utterance']
                    and norm(city) in norm(proposal['facts'][0]['text']))
                review['rationale'] = 'Oracle has one explicit destination and discovery meaning; no other material constraint. Unconsumed discourse words are not missing business facts.'
            else:
                manual=reference_reviews.get(row['sampleId'])
                review['rawMeaningAndFactsCorrect'] = manual['rawMeaningAndFactsCorrect'] if manual else 'MANUAL_REVIEW_REQUIRED'
                review['rationale'] = 'Separate recorded post-response reference review; never use the parser-bound request/witness score as independent model truth.'
            review['legacyWitnessExact'] = terminal.get('rawEvidenceExact')
        raw_review.append(review)
        r['failureAttribution'] = 'H10' if terminal['httpStatus'] != 200 else 'H5/H7' if proposal else 'H3/H4'
    elif not r['hybridExact']:
        r['failureAttribution'] = 'H2/H1' if not row['needsModel'] else 'NOT_RUN'
    hybrid.append(r)
write('hybrid-challenge-observations-v1.json', hybrid)
write('independent-raw-review-v1.json', raw_review)
write('parser-only-observations-v1.json', [dict(sampleId=x['sampleId'], utterance=x['utterance'], expected=x['expectedExtraction'],
    actual=x.get('parserOnly'), exact=x['parserExact'], classification='CORRECT_BUSINESS_OUTCOME' if x['parserExact'] else 'UNRESOLVED_OR_INCORRECT') for x in offline['challenge40']])
write('routing-observations-v1.json', [{k: x[k] for k in ['sampleId','route','routingReason','needsModel','routeMatchesAuthoredExpectation','oracle']} for x in offline['challenge40']])

gaps = [r for r in hybrid if r['needsModel']]
attempted_gaps = [r for r in gaps if r['status'] == 'ATTEMPTED']
successes = sum(r['strictIncrementalSuccess'] for r in hybrid)
parser_incorrect = sum(not r['parserExact'] for r in hybrid)
not_run = [r['sampleId'] for r in gaps if r['status'] == 'NOT_RUN']
summary = dict(status='HYBRID_EVALUATION_PARTIAL' if not_run else 'HYBRID_EVALUATION_DONE_NO_INCREMENTAL_VALUE',
    architectureRecommendation='RECOMMEND_DETERMINISTIC_NLU_WITH_OPTIONAL_LLM_ASSISTANCE',
    challenge=dict(planned=40,parserExact=sum(r['parserExact'] for r in hybrid),hybridExact=sum(r['hybridExact'] is True for r in hybrid),
        notRun=not_run,eligibleGaps=len(gaps),attemptedAssistance=len(attempted_gaps),strictIncrementalSuccesses=successes,
        incrementalCoverage=dict(numerator=successes,denominator=parser_incorrect),assistedSuccessRate=dict(numerator=successes,denominator=len(attempted_gaps)),
        parserFailHybridPass=[r['sampleId'] for r in hybrid if not r['parserExact'] and r['hybridExact'] is True],
        parserPassHybridFail=[r['sampleId'] for r in hybrid if r['parserExact'] and r['hybridExact'] is False],
        parserCorrectModelRouted=[r['sampleId'] for r in hybrid if r['parserExact'] and r['needsModel']],
        incorrectFastPathAdmissions=[r['sampleId'] for r in hybrid if r['route']=='DETERMINISTIC_COMPLETE' and not r['hybridExact']],
        modelCallAvoidance=dict(numerator=40-len(attempted_gaps),denominator=40,notRunNotCountedAsAvoidance=len(not_run))),
    supported60=dict(parserExact=sum(r['parserExact'] for r in offline['supported60']),hybridExact=sum(r['hybridDeterministicExact'] for r in offline['supported60']),actualModelCalls=0),
    actualHttpAttempts=len(attempts),stopReason=campaign['stopReason'],phaseMetrics=phase_metrics,
    noComposition='Safe evidence composition beyond full grammar was not implemented; current experiment is a routing/fail-closed baseline, not successful coverage extension.')
assert successes == 0, 'Review status/report decision if actual incremental success appears'
write('analysis-summary-v1.json', summary)
write('incremental-coverage-metrics-v1.json', summary['challenge'])
write('backend-confusion-matrices-v1.json', {p:m['backendConfusion'] for p,m in phase_metrics.items()})
write('paired-comparisons-v1.json', [dict(sampleId=r['sampleId'],parserExact=r['parserExact'],hybridExact=r['hybridExact'],strictIncrementalSuccess=r['strictIncrementalSuccess']) for r in hybrid])
write('routing-confusion-v1.json', dict(routes=dict(collections.Counter(r['route'] for r in hybrid)),
    authoredRouteMismatches=[r['sampleId'] for r in hybrid if not r['routeMatchesAuthoredExpectation']],
    review='Authored route annotations are preserved; parser coverage was characterized after freeze. VHY1-012 is a correct complete interpretation despite its expected gap annotation. VHY1-037 was an optimistic grammar-coverage annotation. Neither changes the business oracle.',
    incorrectBusinessReasonLabels=['VHY1-025','VHY1-036'],missedLlmOpportunity=['VHY1-038'],
    parserCorrectModelRouted=summary['challenge']['parserCorrectModelRouted'],unsafeRouting=0,
    unsupportedSecurityLiveTests='Security controls offline only; no live injection-resistance claim'))

dispatches = sorted(dt.datetime.fromisoformat(a['dispatchAt']) for a in attempts)
rolling_max=max((sum(0 <= (b-a).total_seconds()<60 for b in dispatches) for a in dispatches), default=0)
budget=dict(actualHttpAttempts=len(attempts),authorizedCeiling=160,effectiveExistingLimiterCeiling=120,
    perModel=dict(collections.Counter(a['actualModel'] for a in attempts)),knownInputTokens=sum(a.get('inputTokens') or 0 for a in attempts),
    knownOutputTokens=sum(a.get('outputTokens') or 0 for a in attempts),knownTotalTokens=sum(a.get('totalTokens') or 0 for a in attempts),
    unknownUsage=sum(a['actualUsageStatus']=='UNKNOWN' for a in attempts),reservedInputTokens=16384*len(attempts),reservedOutputTokens=1024*len(attempts),
    retainedUnknownReservations=17408*sum(a['actualUsageStatus']=='UNKNOWN' for a in attempts),reservationRefunds=0,
    minimumDispatchSpacingSeconds=min(((b-a).total_seconds() for a,b in zip(dispatches,dispatches[1:])), default=None),
    maximumRollingRequests=rolling_max,maximumRollingReservedTokens=17408*rolling_max,
    elapsedBetweenFirstLastDispatchSeconds=(dispatches[-1]-dispatches[0]).total_seconds() if dispatches else 0,
    rateLimitWaitMillis=campaign.get('rateLimitWaitMillis'),localConcurrency=1,remoteConcurrency='NOT_VERIFIED',
    limiterCeilings='12/rolling60s, >=5s spacing, <=200000 reserved tokens/rolling60s; tighter model profiles preserved',
    accountWideQuotaHeadroom='UNKNOWN; local observations and developer snapshot only',thinkingTokens=[a['thinkingTokens'] for a in public_attempts],
    ordinaryRuntime='OFF/FAKE/liveOFF',gatewayCalls=0,domainCalls=0,supabaseCalls=0,writeTools=0)
budget['modelLimits']={}
for model in campaign['modelProfiles']:
    times=sorted(dt.datetime.fromisoformat(a['dispatchAt']) for a in attempts if a['actualModel']==model['model'])
    peak=max((sum(0 <= (b-a).total_seconds()<60 for b in times) for a in times), default=0)
    budget['modelLimits'][model['model']]=dict(actual=len(times),peakRPM=peak,rpm=model['rpm'],rpd=model['rpd'],tpm=model['tpm'],localWithinSnapshot=len(times)<=model['rpd'] and peak<=model['rpm'])
write('budget-accounting-v1.json', budget)
write('performance-v1.json',dict(deterministicRoutingNanos=distribution([r['routingNanos'] for r in offline['supported60']+offline['challenge40']]),
    measurementBoundary='Three warm-ups and one local measurement per heterogeneous utterance, parsing/routing/validation only. No tools or network; not full Agent latency or a calibrated benchmark.',
    attemptMillis=distribution([a['latencyMillis'] for a in attempts]),logicalMillis=distribution([r['logicalLatencyMillis'] for r in source_rows if 'logicalLatencyMillis' in r]),
    limiterWaitMillis=campaign.get('rateLimitWaitMillis'),providerOnlyLatency='NOT_SEPARATELY_MEASURED',toolLatency='NOT_RUN',
    configuredCallDeadlineMillis=10000,wallDeadlineExcessMillis=max([a['latencyMillis']-10000 for a in attempts]+[0])))
write('fallback-metrics-v1.json',dict(transitions=[a for a in public_attempts if a.get('previousAttemptId')],
    capacityHttp503=sum(a['httpStatus']==503 for a in attempts),sameModelAutomaticRetries=0,
    fallbackCooldownSeconds=sum(a.get('cooldownSeconds',0) for a in attempts if a.get('continuationReason')=='PROVIDER_CAPACITY_FALLBACK'),
    continuationCooldownSeconds=sum(a.get('cooldownSeconds',0) for a in attempts if a.get('continuationReason')=='TRANSIENT_NEXT_DISTINCT_SAMPLE'),
    stopReason=campaign['stopReason'],cumulative=campaign.get('cumulativeTransientFailures'),consecutive=campaign.get('consecutiveTransientFailures')))
write('call-savings-v1.json',dict(challenge=dict(counterfactualMandatoryCalls=40,observedLogicalModelCalls=len(attempted_gaps),avoided=40-len(gaps)),
    supported60=dict(counterfactualMandatoryCalls=60,observedCalls=0,avoided=60),
    assumption='One mandatory extraction call per utterance; fallback attempts and separate C/comparison/technical cohorts are excluded. NOT_RUN is not avoidance.',
    billedSavings='NOT_MEASURED',tokenSavings='NOT_ESTIMATED',zeroCostGuarantee=False))

for phase,name in [('FROZEN40','original-c-frozen40-observations-v1.json'),('FRESH','original-c-fresh20-observations-v1.json'),('COMPARISON','model-comparison-observations-v1.json')]:
    rows=[]
    for r in source_rows:
        if r['phase']==phase:
            rows.append({k:v for k,v in r.items() if k!='attempts'} | dict(attempts=[a for a in public_attempts if a['sampleId']==r['sampleId']]))
    write(name,rows)
write('remaining-failures-v1.json',[r for r in hybrid if r['hybridExact'] is not True])
write('campaign-record-v1.json',dict(source= 'ai-agent-service/.local/hybrid-nlu-v1/campaign.json',sha256=digest(LOCAL/'campaign.json'),
    terminalReason=campaign['stopReason'],actualHttpAttempts=len(attempts),notRun=[r['sampleId'] for r in source_rows if not r['attempts']],
    noFurtherDispatch='Single terminal campaign record; never restarted',frozenCandidateSha256=digest(OUT/'frozen-candidate-v1.json')))
for name in ['historical-actual-response-replay-v1.json','b1-actual-response-replay-v1.json']:
    replay=read(LOCAL/name)
    write(name,dict(retainedReplaySha256=digest(LOCAL/name),rawResponses='Ignored .local only',result=redact_raw(replay)))
print(json.dumps({k:summary[k] for k in ['status','actualHttpAttempts','stopReason','challenge','supported60']},indent=2))
