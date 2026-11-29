"""Read-only verification and new-batch manifests. Never reads credentials or alters historical evidence."""
import hashlib
import json
import pathlib
import re
import subprocess
import xml.etree.ElementTree as ET

OUT=pathlib.Path(__file__).resolve().parent
ROOT=OUT.parents[2]
def read(p): return json.loads(p.read_text(encoding='utf-8-sig'))
def digest(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def write(name,value): (OUT/name).write_text(json.dumps(value,ensure_ascii=False,indent=2),encoding='utf-8')
def git(*args): return subprocess.check_output(['git',*args],cwd=ROOT).decode('utf-8').strip()

initial=read(OUT/'preflight.json')
allowed={'ai-agent-service/src/main/java/com/example/aiagent/model/GeminiLocalFallbackEvaluation.java','ai-agent-service/README.md',
    'ai-agent-service/src/main/java/com/example/aiagent/model/VietnameseHybridRouting.java'}
changed=[p for p,h in initial['hashes'].items() if not (ROOT/p).exists() or digest(ROOT/p)!=h]
unexpected=sorted(set(changed)-allowed)
frozen=read(OUT/'frozen-candidate-v1.json')
source_checks={p:dict(expected=h,actual=digest(ROOT/p),preserved=digest(ROOT/p)==h) for p,h in frozen['sources'].items()}
preserved={p:dict(expected=row['expected'],actual=digest(ROOT/p),preserved=digest(ROOT/p)==row['expected'])
    for p,row in read(ROOT/'Docs/ai-agent/evidence-extraction-v1/preserved-frozen-hashes-final-v1.json').items()}
write('preservation-v1.json',dict(frozenSources=source_checks,originalDatasets=preserved,unexpectedPreexistingChanges=unexpected,
    preexistingIDEUnchanged=all(digest(ROOT/p)==initial['hashes'][p] for p in ['.idea/compiler.xml','.idea/encodings.xml']),
    preflightNote='Hash snapshot was captured after the first local router prototype was added; that new file is explicitly excluded from preexisting-change preservation, not treated as historical work. Initial chat preflight had only two IDE modifications and seven untracked source snapshots.'))
log=ROOT/'ai-agent-service/.local/hybrid-final-package.log'
text=log.read_text(encoding='utf-8-sig')
counts=re.findall(r'Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)',text)[-1]
final=dict(zip(['tests','failures','errors','skipped'],map(int,counts)),buildSuccess='BUILD SUCCESS' in text,logSha256=digest(log),
    command='mvn -o -B -ntp -pl ai-agent-service package')
suites={}
for p in (ROOT/'ai-agent-service/target/surefire-reports').glob('TEST-*.xml'):
    root=ET.parse(p).getroot()
    suites[root.attrib['name']]={k:int(root.attrib[k]) for k in ['tests','failures','errors','skipped']}
write('test-suites-v1.json',suites)
assert {k:sum(s[k] for s in suites.values()) for k in ['tests','failures','errors','skipped']} == {k:final[k] for k in ['tests','failures','errors','skipped']}

status=git('status','--porcelain=v1','--untracked-files=all')
new=git('ls-files','--others','--exclude-standard').splitlines()
preexisting_untracked=set(p for p in initial['hashes'] if p.startswith('Docs/ai-agent/semantic-quality-v2/source-'))
outside=[p for p in new if p not in preexisting_untracked and not p.startswith(('ai-agent-service/','Docs/ai-agent/'))]
files={p for p in (OUT).rglob('*') if p.is_file()} | {ROOT/p for p in new if p.startswith(('ai-agent-service/','Docs/ai-agent/')) and (ROOT/p).is_file()}
files|={ROOT/'ai-agent-service/src/main/java/com/example/aiagent/model/GeminiLocalFallbackEvaluation.java',ROOT/'ai-agent-service/README.md'}
files|={p for p in (OUT.parent).glob('*HYBRID*.md')}
patterns=[r'AIza[0-9A-Za-z_-]{30,}',r'Bearer\s+[A-Za-z0-9._-]{20,}',r'eyJ[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}']
findings=[]
for p in files:
    if p.suffix not in ['.json','.md','.java','.py','.txt','.csv']: continue
    content=p.read_text(encoding='utf-8-sig')
    if any(re.search(pattern,content) for pattern in patterns): findings.append(p.relative_to(ROOT).as_posix())

active=int(subprocess.check_output(['powershell','-NoProfile','-Command',
    "@(Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { $_.CommandLine -like '*GeminiHybridEvaluation*' }).Count"],cwd=ROOT).decode().strip())
campaign=read(ROOT/'ai-agent-service/.local/hybrid-nlu-v1/campaign.json')
budget=read(OUT/'budget-accounting-v1.json')
summary=read(OUT/'analysis-summary-v1.json')
links=[]
for p in list((OUT.parent).glob('*HYBRID*.md'))+[OUT.parent/'VIETNAMESE_NLU_LLM_INCREMENTAL_VALUE_ANALYSIS_V1.md']:
    if not p.exists(): continue
    for link in re.findall(r'\]\(([^)]+)\)',p.read_text(encoding='utf-8')):
        if '://' in link or link.startswith('#'): continue
        if not (p.parent/link.split('#')[0]).exists(): links.append(dict(report=p.name,target=link))
record=dict(finalStatus=summary['status'],architectureRecommendation=summary['architectureRecommendation'],finalPackage=final,newTests=final['tests']-1235,
    baseline=read(OUT/'baseline-verification-v1.json'),gitHead=git('rev-parse','HEAD'),gitBranch=git('branch','--show-current'),gitStatus=status,
    sourceHashesPreserved=all(x['preserved'] for x in source_checks.values()),historicalHashesPreserved=all(x['preserved'] for x in preserved.values()),
    unexpectedPreexistingChanges=unexpected,newFilesOutsideScope=outside,secretPatternFindings=findings,missingReportLinks=links,
    activeLocalLiveProcesses=active,terminalReason=campaign['stopReason'],actualHttpAttempts=campaign['actualHttpAttempts'],
    conservativeReservations=budget['reservedInputTokens']+budget['reservedOutputTokens'],unknownUsage=budget['unknownUsage'],
    observedRateLimitCompliance=budget['maximumRollingRequests']<=12 and budget['maximumRollingReservedTokens']<=200000 and (budget['minimumDispatchSpacingSeconds'] is None or budget['minimumDispatchSpacingSeconds']>=5),
    modelSnapshotCompliance=all(x['localWithinSnapshot'] for x in budget['modelLimits'].values()),
    aggregateDispatchDeadlineCompliance=budget['elapsedBetweenFirstLastDispatchSeconds']<3600,
    configuredPerCallDeadlineSeconds=10,wallDeadlineExcess='See performance-v1.json; SDK/cleanup wall overhead is not hidden',
    remoteInferenceTermination='NOT_VERIFIED',accountWideUsage='UNKNOWN',historical=read(ROOT/'ai-agent-service/target/historical-evaluation-results.json')['totals'],
    authorityFilesUnchanged=all(digest(ROOT/p)==h for p,h in initial['hashes'].items() if '/orchestration/' in p and '/src/main/' in p),
    scope=dict(gatewayCalls=0,domainCalls=0,supabaseCalls=0,paymentRefundCalls=0,writeTools=0,stateUpdates=0,dependencyUpgrades=0,ordinaryRuntime='OFF/FAKE/liveOFF'),
    reviewLimit='Pattern scan plus diff/source review; not a universal secret/data detection proof',
    finalStopPolicy='One campaign process and fixed CREATE_NEW campaign record; no later dispatch or credential lookup after terminal stop')
write('final-verification-v1.json',record)
write('acceptance-v1.json',dict(status=summary['status'],architectureRecommendation=summary['architectureRecommendation'],challenge=summary['challenge'],
    contractC=summary['phaseMetrics'],D07='NOT_ACCEPTED',D08='NOT_ACCEPTED',E30='NOT_RUN',FULL_AGENT_E2E='NOT_RUN',productionReadiness='NOT_CLAIMED'))
files|={OUT/'final-verification-v1.json',OUT/'acceptance-v1.json'}
hashpaths=sorted(p for p in files if p.is_file() and p.name!='artifact-hashes-v1.json')
write('artifact-hashes-v1.json',{p.relative_to(ROOT).as_posix():digest(p) for p in hashpaths})
assert final['buildSuccess'] and final['tests']==1313 and not any(final[k] for k in ['failures','errors','skipped'])
assert record['sourceHashesPreserved'] and record['historicalHashesPreserved'] and record['authorityFilesUnchanged']
assert not unexpected and not outside and not findings and not links and active==0
assert record['observedRateLimitCompliance'] and record['modelSnapshotCompliance'] and record['aggregateDispatchDeadlineCompliance']
print(json.dumps({k:record[k] for k in ['finalStatus','finalPackage','actualHttpAttempts','terminalReason','activeLocalLiveProcesses','sourceHashesPreserved','historicalHashesPreserved','secretPatternFindings','missingReportLinks']},indent=2))
