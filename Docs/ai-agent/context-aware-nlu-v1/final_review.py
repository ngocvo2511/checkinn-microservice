from pathlib import Path
import json,re,hashlib,subprocess,xml.etree.ElementTree as ET,datetime
D=Path('Docs/ai-agent/context-aware-nlu-v1'); R=Path('Docs/ai-agent')
def h(p):return hashlib.sha256(Path(p).read_bytes()).hexdigest()
def write(name,x):
 with (D/name).open('x',encoding='utf8') as f:json.dump(x,f,indent=2,ensure_ascii=False)
pre=json.loads((D/'preflight.json').read_text(encoding='utf8'));freeze=json.loads((D/'candidate-freeze-v3.json').read_text(encoding='utf8'))
log=(D/'final-maven-v3.log').read_text(encoding='utf8')
assert 'BUILD SUCCESS' in log,'Final Maven package not yet complete'
counts=list(map(int,re.findall(r'Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)',log)[-1]));assert counts==[1343,0,0,0]
reports=['BATCH10B4E_TRUSTED_CONTEXT_AWARE_VIETNAMESE_NLU_REPORT.md','VIETNAMESE_TRUSTED_CONTEXT_AWARE_NLU_DESIGN_V1.md','VIETNAMESE_MULTI_TURN_CRITERIA_OPERATIONS_V1.md','AI_AGENT_TRUSTED_CONTEXT_AND_REFERENCE_RESOLUTION_V1.md','VIETNAMESE_CONTEXT_AWARE_CONVERSATION_EVALUATION_V1.md','AI_AGENT_CONTEXT_AWARE_HISTORICAL_REGRESSION_V1.md','VIETNAMESE_CONTEXT_AWARE_NLU_REMAINING_FAILURE_ANALYSIS_V1.md']
missing=[]
for p in [R/n for n in reports]+[Path('ai-agent-service/README.md')]:
 for target in re.findall(r'\]\(([^)]+)\)',p.read_text(encoding='utf8')):
  if '://' not in target and not target.startswith('#'):
   resolved=p.parent/target.split('#')[0]
   if not resolved.exists() and resolved.name!='final-verification-v3.json':missing.append(str(resolved))
oldDocs=[p for p in pre['hashes'] if p.startswith('Docs/ai-agent/')]
priorEvidenceModified=[p for p in oldDocs if h(p)!=pre['hashes'][p]]
sourceMismatch=[p for p,v in freeze['hashes'].items() if h(p)!=v]
changed=[p for p,v in pre['hashes'].items() if h(p)!=v]
untracked=subprocess.check_output(['git','ls-files','--others','--exclude-standard'],text=True).splitlines()
new=[p for p in untracked if p not in pre['hashes']]
readme=Path('ai-agent-service/README.md').read_bytes();original=readme[readme.index(b'## Current: Batch 10B.4D-HYBRID'):]
secretFindings=[]
for p in set(changed+new):
 if Path(p).is_file() and Path(p).suffix in ['.java','.json','.md','.py','.yml','.txt']:
  text=Path(p).read_text(encoding='utf8',errors='replace')
  if re.search(r'AIza[0-9A-Za-z_-]{35}|\bsk-[0-9A-Za-z]{32,}',text):secretFindings.append(p)
processes=subprocess.check_output(['powershell','-NoProfile','-Command',"@(Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^java(w)?\\.exe$' -and $_.CommandLine -match 'Gemini.*(Evaluation|Operator|Smoke)' }).Count"],text=True).strip()
x={'at':datetime.datetime.now(datetime.timezone.utc).isoformat(),'finalStatus':'CONTEXT_AWARE_NLU_IMPLEMENTED_TARGET_NOT_MET','branch':subprocess.check_output(['git','branch','--show-current'],text=True).strip(),'head':subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),'java':'Liberica21.0.9, process-local JAVA_HOME/PATH','baselineTests':1313,'finalPackage':{'command':'mvn -o -B -ntp -pl ai-agent-service package','tests':counts[0],'failures':counts[1],'errors':counts[2],'skipped':counts[3],'buildSuccess':True,'log':'final-maven-v3.log','sha256':h(D/'final-maven-v3.log')},'newTests':30,'finalCandidate':'candidate-freeze-v3.json','candidateSourceMismatches':sourceMismatch,'sealedPriorEvidenceModified':priorEvidenceModified,'READMEOriginalBytesPreserved':hashlib.sha256(original).hexdigest()==pre['hashes']['ai-agent-service/README.md'],'IDEChangesPreserved':all(h(p)==pre['hashes'][p] for p in ['.idea/compiler.xml','.idea/encodings.xml']),'preexistingFallbackWorkPreserved':h('ai-agent-service/src/main/java/com/example/aiagent/model/GeminiLocalFallbackEvaluation.java')==pre['hashes']['ai-agent-service/src/main/java/com/example/aiagent/model/GeminiLocalFallbackEvaluation.java'],'modifiedExistingPathsByThisBatch':changed,'newPathsByThisBatch':new,'missingReportLinks':missing,'credentialPatternFindings':secretFindings,'activeLiveEvaluationProcesses':int(processes),'sourceScopeViolations':[p for p in changed+new if not(p.startswith('ai-agent-service/') or p.startswith('Docs/ai-agent/'))],'ordinaryRuntime':'OFF/FAKE/liveOFF','scope':{'liveGeminiAttempts':0,'actualAPIKeyAccess':0,'realGatewayCalls':0,'realDomainCalls':0,'hostedSupabaseCalls':0,'writeTools':0,'unexpectedRuntimeActivation':0,'dependencyUpgrades':0},'frozenFormal':{'scenarios':'38/40','turns':'82/85'},'finalKnownDatasetRegression':{'scenarios':'37/40','turns':'81/85','strictRelativeTurns':'23/26','referenceTurns':'9/9','sameChecksAsV2':True},'historicalOriginalAndFinalContext':{'PASS':23,'FAIL':16,'NOT_APPLICABLE':0,'NOT_RUN':1,'newRegressions':0},'supported60':'60/60, NLU model calls0','D4':'UNRESOLVED','D07D08':'NOT_ACCEPTED','E30':'NOT_RUN','FULL_AGENT_E2E':'NOT_RUN','reviewLimit':'Scoped source/diff/hash/pattern/process checks and synthetic tests; not universal safety/authentication proof. Separate final context checkpoint and full package overlapped briefly in independent JVMs; final package ran all1343 cases without exclusion and completed successfully.'}
assert not missing and not sourceMismatch and not priorEvidenceModified and not secretFindings and not x['sourceScopeViolations']
assert x['IDEChangesPreserved'] and x['READMEOriginalBytesPreserved'] and x['preexistingFallbackWorkPreserved']
write('final-verification-v3.json',x)
write('changed-new-files-v3.json',{'modifiedExisting':changed,'new':new})
write('artifact-hashes-v3.json',{p.as_posix():h(p) for p in sorted(D.iterdir()) if p.is_file()})
print(json.dumps({k:x[k] for k in ['finalStatus','finalPackage','candidateSourceMismatches','sealedPriorEvidenceModified','missingReportLinks','sourceScopeViolations','activeLiveEvaluationProcesses']},ensure_ascii=True))
