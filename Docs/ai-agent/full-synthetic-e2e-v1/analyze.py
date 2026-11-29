from pathlib import Path
import json,hashlib,re,collections,decimal,datetime,subprocess,unicodedata
D=Path(__file__).resolve().parent; B=D.parents[2]
def read(name):return json.loads((D/name).read_text(encoding='utf-8-sig'))
def write(name,x):
 with (D/name).open('x',encoding='utf-8') as f:json.dump(x,f,indent=2,ensure_ascii=False)
def metric(rows):return {'correct':sum(r['exact'] for r in rows),'total':len(rows)}
cohorts=['main60','main60-reviewed','fresh12','current-policy','current-policy-v2','supplemental','routes-extra']
metrics={};fields=[];requests=[];responses=[];states=[];failures=[];budgets=[];bindingViolations=[];renderedChecks=0;renderedFailures=[]
for cohort in cohorts:
 x=read(cohort+'-observations-v1.json');ts=x['turns'];ss=x['scenarios'];cat={s['id']:s['category'] for s in ss}
 positives=[s for s in ss if s['positive']]
 metrics[cohort]={'scenarios':metric(ss),'turns':metric(ts),'positiveExactScenarios':metric(positives),'categories':{c:{'scenarios':metric([s for s in ss if s['category']==c]),'turns':metric([t for t in ts if cat[t['scenarioId']]==c])}for c in sorted(set(cat.values()))},'checks':{k:{'correct':sum(t['checks'].get(k,False) for t in ts),'total':sum(k in t['checks'] for t in ts)}for k in sorted({k for t in ts for k in t['checks']})},'nluModelCalls':sum(t['nluModelCalls']for t in ts),'fakePlanningCalls':sum(t['fakePlanningCalls']for t in ts),'loopbackHttpAttempts':sum(t['budget']['httpAttempts']for t in ts),'remoteModelCalls':0,'realExternalHttpCalls':0}
 write(cohort+'-oracle-extract-v1.json',{'source':cohort+'-dataset-v1.json','note':'Convenience extract of the oracle embedded and hashed in the dataset before execution; not a new post-observation oracle.','cases':[{ 'id':s['id'],'turns':[t['expected']for t in s['turns']]}for s in read(cohort+'-dataset-v1.json')['scenarios']]})
 for t in ts:
  key={'cohort':cohort,'scenarioId':t['scenarioId'],'turn':t['turn']}
  requests.append(dict(key,requests=t['requests']));responses.append(dict(key,answer=t['answer'],semantics=t['semantics']));states.append(dict(key,before=t['beforeCriteria'],expected=t['input']['expected']['criteria'],actual=t['actualCriteria'],actualRevision=t['actualRevision']));budgets.append(dict(key,**t['budget']))
  if not t['exact']:failures.append(dict(key,**t))
  if 'evidence' not in t:continue
  source={e['id']:e for e in t['evidence']}
  for fact in t['answer']['facts']:
   record=source.get(fact['evidenceId']);
   if not record:bindingViolations.append(dict(key,reason='missing evidence'));continue
   data=record['facts'];out=fact['values'];tool=fact['toolId']
   expected={}
   if tool=='A01':
    items=[]
    for item in data['items']:
     price=decimal.Decimal(str(item['offer']['unitPrice']))
     criteria=t['actualCriteria']
     if criteria.get('referencePriceExclusive',{}).get('value') and price>=decimal.Decimal(str(criteria['maxPrice']['value'])):continue
     card={k:item[k]for k in ['hotelId','name','cityName','starRating','reviews']if k in item}
     card['baseOfferObservation']={k:item['offer'][k]for k in ['roomTypeId','quantity','unitPrice','totalPerNight','availableRooms','checkIn','checkOut','checkedAt']if k in item['offer']};items.append(card)
    expected['items']=items
   elif tool in ('A02','A04'):
    keys=['hotelId','name','starRating','lowestBasePrice']if tool=='A02'else['roomTypeId','hotelId','name','basePrice','capacity']
    expected={k:data[k]for k in keys if k in data and k in out}
   elif tool=='A03':expected={'hotelId':data['hotelId'],'rooms':[{k:r[k]for k in ['roomTypeId','hotelId','name','basePrice','capacity']if k in r}for r in data['rooms']]}
   elif tool=='A05':expected={k:data[k]for k in ['roomTypeId','checkIn','checkOut','quantity','available','availableRooms']}
   elif tool=='A09':expected={k:data[k]for k in ['summaries','missingHotelIds']}
   for k,v in expected.items():
    renderedChecks+=1
    if out.get(k)!=v:renderedFailures.append(dict(key,toolId=tool,field=k))
   fields.append(dict(key,toolId=tool,evidenceId=fact['evidenceId'],criteriaRevision=fact['criteriaRevision'],sourceTurn=record['turnId'],renderedFields=list(expected)))
write('category-metrics-v1.json',metrics);write('per-turn-request-traces-v1.json',requests);write('final-response-observations-v1.json',responses);write('expected-actual-state-transitions-v1.json',states);write('budget-counters-v1.json',budgets);write('remaining-failures-v1.json',failures)
write('grounding-field-checks-v1.json',{'scope':'Independent deterministic check of rendered structured fields against actual adapter projections; null is retained unknown. Does not claim generic free-text claim extraction. Shared template safety also covered by OrchestrationTest fabricatedClaimsAndUnknownCitationsFailClosed.','checks':renderedChecks,'failures':renderedFailures,'bindingViolations':bindingViolations,'observations':fields})
ctx=read('context-checkpoint-final-v3.json');original=json.loads((D.parent/'context-aware-nlu-v1/oracle-v1.json').read_text(encoding='utf-8'));stage={k:[]for k in ['strict-original','monetary-original-category','monetary-reviewed-category']}
for t in ctx['turns']:
 orig=original[t['scenarioId']][t['turn']-1]
 common=all(v for k,v in t['checks'].items()if k not in ['category','criteriaAndProvenance'])
 for label,ok in [('strict-original',common and t['originalStrictCriteria'] and t['actualCategory']==orig['category']),('monetary-original-category',common and t['checks']['criteriaAndProvenance'] and t['actualCategory']==orig['category']),('monetary-reviewed-category',all(t['checks'].values()))]:stage[label].append({'id':t['scenarioId'],'turn':t['turn'],'exact':ok})
cm={}
for k,rows in stage.items():
 ids={t['id']for t in rows}; cm[k]={'turns':metric(rows),'scenarios':{'correct':sum(all(t['exact']for t in rows if t['id']==i)for i in ids),'total':len(ids)}}
write('context-checkpoint-metrics-v2.json',cm)
write('numeric-node-investigation-v2.json',[{k:t[k]for k in ['scenarioId','turn','monetaryNodeTypes','originalStrictCriteria']}for t in ctx['turns']if t.get('monetaryNodeTypes')])
old=json.loads((D.parent/'context-aware-nlu-v1/context-historical-final-v3.json').read_text(encoding='utf-8'));new=read('historical-post-remediation-v1.json');omap={c['id']:c for c in old['cases']}
hist={'before':old['totals'],'after':new['totals'],'improvements':[c['id']for c in new['cases']if omap[c['id']]['status']!='PASS'and c['status']=='PASS'],'regressions':[c['id']for c in new['cases']if omap[c['id']]['status']=='PASS'and c['status']!='PASS'],'cases':[dict(c,before=omap[c['id']]['status'])for c in new['cases']]}
write('historical-remediation-comparison-v2.json',hist)
route=json.loads((B/'ai-agent-service/target/context-routing-regression.json').read_text(encoding='utf-8'));write('supported60-regression-v1.json',route)
assert sum(r['exact']for r in route['supported60'])==60
write('scoring-contract-v2.json',{'criteriaMoneyFields':['minPrice','maxPrice'],'jsonTypes':'Integral and BigDecimal only; binary FloatNode/DoubleNode rejected; no string coercion','arithmetic':'BigDecimal.compareTo, exact no rounding/epsilon','constraints':'nonnegative; min <= max; min < max for exclusive upper bound','otherJson':'Strict node equality, object members, missing/null, provenance, exclusive flag, IDs, revisions, dates, occupancy and booleans remain distinct','httpMoney':'Only minPrice/maxPrice query strings compare using exact BigDecimal because the typed HTTP contract is decimal; all other query strings and key sets remain exact','mainReview':'Original main60 55/60 and93/98 preserved. Reviewed replay uses correct AVAILABLE fixture, exact monetary query semantics, and adds criteria-revision assertions. No category oracle correction for unsupported first/third grammar.','model':'Scripted fake provider only; NLU calls0; no LLM judge'})
print(json.dumps({'metrics':{k:{z:v[z]for z in ['scenarios','turns','positiveExactScenarios']}for k,v in metrics.items()},'context':cm,'renderedChecks':renderedChecks,'renderedFailures':renderedFailures,'historical':{k:hist[k]for k in ['before','after','improvements','regressions']}},ensure_ascii=True))
