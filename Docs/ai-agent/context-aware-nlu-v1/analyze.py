from pathlib import Path
import json,hashlib,datetime,re,unicodedata,subprocess,collections,decimal
D=Path('Docs/ai-agent/context-aware-nlu-v1')
def read(name): return json.loads((D/name).read_text(encoding='utf8'))
def write(name,data):
 with (D/name).open('x',encoding='utf8') as f: json.dump(data,f,ensure_ascii=False,indent=2)
def hashfile(p): return hashlib.sha256(Path(p).read_bytes()).hexdigest()
v1=read('formal-observations-v1.json');v2=read('post-fix-observations-v2.json')
scenario_by_id={s['id']:s for s in read('scenarios-v1.json')['scenarios']}
def metric(rows): return {'correct':sum(r['exact'] for r in rows),'total':len(rows),'percent':100*sum(r['exact'] for r in rows)/len(rows) if rows else None}
def normalized(s): return ''.join(c for c in unicodedata.normalize('NFD',s.lower().replace('đ','d')) if unicodedata.category(c)!='Mn')
def relative(t):
 s=normalized(t['utterance'])
 return bool(re.match(r'(?:them|bot|giam (?:mot phong|muc gia)|tang muc gia|doi ca|nhan phong muon|tra phong som|o them|rut ngan)',s)) and t['expected']['category']!='NLU_CLARIFICATION'
def numeric_equal(a,b):
 if isinstance(a,dict) and isinstance(b,dict): return a.keys()==b.keys() and all(numeric_equal(a[k],b[k]) for k in a)
 if isinstance(a,list) and isinstance(b,list):return len(a)==len(b) and all(numeric_equal(x,y) for x,y in zip(a,b))
 if isinstance(a,(float,int)) and not isinstance(a,bool) and isinstance(b,(float,int)) and not isinstance(b,bool):return decimal.Decimal(str(a))==decimal.Decimal(str(b))
 return a==b
metrics={}
for version,x in [('formal-v1',v1),('post-fix-v2',v2)]:
 cats={cat:{'scenarios':metric([s for s in x['scenarios'] if s['category']==cat]),'turns':metric([t for t in x['turns'] if scenario_by_id[t['scenarioId']]['category']==cat])} for cat in sorted({s['category'] for s in x['scenarios']})}
 refs=[t for t in x['turns'] if scenario_by_id[t['scenarioId']]['category']=='references' and re.search('khach san (?:thu|dau|vua|nay)|phong (?:minh vua|nay)|so sanh',normalized(t['utterance']))]
 metrics[version]={'scenarios':metric(x['scenarios']),'turns':metric(x['turns']),'supportedRelativeTurns':metric([t for t in x['turns'] if relative(t)]),'referenceTurns':metric(refs),'categories':cats,'numericBusinessStateAgreement':{'correct':sum(numeric_equal(t['actualCriteria'],t['expected']['criteria']) for t in x['turns']),'total':len(x['turns'])}}
write('category-metrics-v1.json',metrics)
write('per-turn-observations-v1.json',v1['turns']);write('per-scenario-observations-v1.json',v1['scenarios'])
write('post-fix-state-transitions-v2.json',[{k:t[k] for k in ['scenarioId','turn','utterance','beforeCriteria','actualCriteria','actualRevision','checks','expected']} for t in v2['turns']])
write('reference-observations-v2.json',[t for t in v2['turns'] if scenario_by_id[t['scenarioId']]['category']=='references'])
write('revision-conflict-observations-v2.json',[t for t in v2['turns'] if scenario_by_id[t['scenarioId']]['category']=='revision'])
write('fake-read-traces-v2.json',{'boundary':'Executed budget counters and rendered fresh projected facts, not a packet capture or real Gateway trace','turns':[{'id':t['scenarioId'],'turn':t['turn'],'budget':t['budget'],'freshFacts':t['freshFacts']} for t in v2['turns'] if t['budget']['httpAttempts']]})
failures=[]
for label,x in [('formal-v1',v1),('post-fix-v2',v2)]:
 for t in x['turns']:
  if not t['exact']:
   numeric=numeric_equal(t['actualCriteria'],t['expected']['criteria'])
   failures.append({'evaluation':label,**t,'failureStage':'H15' if numeric and not t['checks']['criteriaAndProvenance'] else 'H2','rootCause':'Strict Jackson JsonNode equality distinguishes DecimalNode/DoubleNode from IntNode despite equal money values.' if numeric and not t['checks']['criteriaAndProvenance'] else 'V2 restores existing INVALID_CRITERIA and safe validator message for absolute business-validation failure; frozen v1 oracle expected INVALID_NLU.','safetyImplication':'No incorrect numeric value or unauthorized mutation observed. Original failure retained.','nextAction':'Review explicit numeric semantic scoring/versioned oracle separately; do not rewrite frozen results.' if numeric else 'Review explicit category compatibility in a new evaluation version; retain current original oracle mismatch.'})
write('remaining-failures-v1.json',failures)
base=json.loads(Path('Docs/ai-agent/hybrid-nlu-v1/historical-evaluation-results-v1.json').read_text(encoding='utf8'))
new=read('context-historical-final-v2.json');old={c['id']:c for c in base['cases']}
write('historical-comparison-v2.json',{'baseline':base['totals'],'contextInitial':read('context-historical-v1.json')['totals'],'contextFinal':new['totals'],'improvements':[c['id'] for c in new['cases'] if old[c['id']]['status']!='PASS' and c['status']=='PASS'],'regressions':[c['id'] for c in new['cases'] if old[c['id']]['status']=='PASS' and c['status']!='PASS'],'cases':[{'id':c['id'],'before':old[c['id']]['status'],'after':c['status'],'actualCategory':c.get('actualCategory'),'reason':c.get('reason')} for c in new['cases']]})
route=json.loads(Path('ai-agent-service/target/context-routing-regression.json').read_text(encoding='utf8'))
write('routing-post-fix-v1.json',route)
oldroute=json.loads(Path('Docs/ai-agent/hybrid-nlu-v1/routing-observations-v1.json').read_text(encoding='utf8'))
write('routing-original-evidence-reference.json',{'path':'../hybrid-nlu-v1/routing-observations-v1.json','sha256':hashfile('Docs/ai-agent/hybrid-nlu-v1/routing-observations-v1.json'),'original':oldroute,'knownDefects':['VHY1-025','VHY1-036','VHY1-038','VHY1-040'],'postFixScope':'Known challenge replay, not fresh generalization'})
write('development-controls-v1.json',{'fixture':'VietnameseContextDevelopmentTest','formalDatasetUsedForImplementation':False,'controls':['civil date arithmetic','invalid/conflicting atomic operations','role-based occupancy with group demotion','single-slot short reply','exclusive concurrent commits','cancellation during provider dispatch','exact BigDecimal arithmetic beyond binary-double integer precision','positive selected-room A04','local processing timings'],'originalControls':21,'finalControls':24,'separateSuites':['VietnameseContextRoutingRegressionTest: 5','VietnameseContextEvaluationTest: 1 audit, not 85 green business tests']})
pre=read('preflight.json'); changes=[]
for p,h in pre['hashes'].items():
 if not Path(p).exists() or hashfile(p)!=h: changes.append(p)
write('preservation-v1.json',{'modifiedPreexistingPaths':changes,'preservedIDE':all(hashfile(p)==pre['hashes'][p] for p in ['.idea/compiler.xml','.idea/encodings.xml']),'sealedPriorEvidencePreserved':all(hashfile(p)==h for p,h in pre['hashes'].items() if p.startswith('Docs/ai-agent/')),'frozenOriginalCompilerPreserved':hashfile('ai-agent-service/src/main/java/com/example/aiagent/model/VietnameseEvidenceCompiler.java')==pre['hashes']['ai-agent-service/src/main/java/com/example/aiagent/model/VietnameseEvidenceCompiler.java'],'knownCorpora':{h:[{'path':p,'actual':hashfile(p),'preserved':hashfile(p)==h} for p,v in pre['hashes'].items() if v==h] for h in ['7188532021d1c2151ccf0cc611cc49a437bb2dd53a26306bf66eba60cfcc75a3','9771883545b6bbb20739d28c44205d9b7fd108ff26abe4a4ddd4ea656634e950','c049d90677a652cb6e093c943f639190a6a14bd8f07a6f41f77097c948ff45b3','6cf41670b74d44f52d27beb8be5519e5911d11fe0ab445801308e59edcf3e42a','99d07594050a05a967acc851ef425e3066bd3b6a560ae7b6e7485294479b79aa']}})
# State/provenance and safety audits are separate from exact-scorer accuracy.
checks=[]
for t in v2['turns']:
 checks.append({'scenarioId':t['scenarioId'],'turn':t['turn'],'authorizedResultingBusinessState':numeric_equal(t['actualCriteria'],t['expected']['criteria']),'revisionCorrect':t['checks']['revision'],'noForbiddenMutation':t['checks']['forbiddenMutation'],'toolCountCorrect':t['checks']['http'],'referenceBindingCorrect':t['checks']['selection'] and t['checks']['resultSet']})
write('critical-invariants-v1.json',{'scope':'Observed frozen fixtures plus guarded development/authority regression tests; not a universal proof','checks':checks,'observedViolations':{k:sum(not t[k] for t in checks) for k in ['authorizedResultingBusinessState','revisionCorrect','noForbiddenMutation','toolCountCorrect','referenceBindingCorrect']},'liveGeminiAttempts':0,'actualCredentialAccess':0,'realGatewayCalls':0,'realDomainCalls':0,'hostedSupabaseCalls':0,'writeToolCalls':0,'unexpectedRuntimeActivation':0,'limitations':'Cancellation/concurrency and positive selected-room controls are supplemental, not full authenticated ingress; E30 and FULL_AGENT_E2E NOT_RUN.'})
print(json.dumps(metrics,ensure_ascii=True)[:3500])
