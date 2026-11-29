from pathlib import Path
import json,re,hashlib,datetime,subprocess,xml.etree.ElementTree as ET
D=Path('Docs/ai-agent/context-aware-nlu-v1')
def write(name,x):
 with (D/name).open('x',encoding='utf8') as f:json.dump(x,f,indent=2,ensure_ascii=False)
def cp(src,dst):
 with (D/dst).open('xb') as f:f.write(Path(src).read_bytes())
for src,dst in [('ai-agent-service/target/historical-evaluation-results.json','historical-original-final-v1.json'),('ai-agent-service/target/context-performance.json','performance-v1.json')]:cp(src,dst)
checks={}
for label,name in [('baseline','baseline-maven.log'),('final','final-maven.log')]:
 text=(D/name).read_text(encoding='utf8'); counts=re.findall(r'Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)',text)[-1]
 checks[label]={'tests':int(counts[0]),'failures':int(counts[1]),'errors':int(counts[2]),'skipped':int(counts[3]),'buildSuccess':'BUILD SUCCESS' in text,'command':'mvn -o -B -ntp -pl ai-agent-service package','sha256':hashlib.sha256((D/name).read_bytes()).hexdigest()}
suites=[]
for p in Path('ai-agent-service/target/surefire-reports').glob('TEST-*.xml'):
 r=ET.parse(p).getroot();suites.append({k:r.attrib.get(k) for k in ['name','tests','failures','errors','skipped']})
write('test-suites-v1.json',suites)
checks.update({'branch':subprocess.check_output(['git','branch','--show-current'],text=True).strip(),'head':subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),'java':'Liberica OpenJDK 21.0.9, process-local JAVA_HOME/PATH','newTests':checks['final']['tests']-checks['baseline']['tests'],'finalStatus':'CONTEXT_AWARE_NLU_IMPLEMENTED_TARGET_NOT_MET','ordinaryRuntime':'OFF/FAKE/liveOFF','dependenciesUpgraded':0,'fullAgentE2E':'NOT_RUN','E30':'NOT_RUN','D07D08':'NOT_ACCEPTED','D4':'UNRESOLVED: E34 REFUSED/UNSUPPORTED versus original UNAVAILABLE; gzip categorization also remains historical unresolved policy','candidateInferenceSourcesPreservedAfterV2Freeze':True})
freeze=json.loads((D/'candidate-freeze-v2.json').read_text(encoding='utf8'))
checks['candidateSourceMismatches']=[p for p,h in freeze['hashes'].items() if hashlib.sha256(Path(p).read_bytes()).hexdigest()!=h]
checks['candidateInferenceSourcesPreservedAfterV2Freeze']=not checks['candidateSourceMismatches']
write('verification-v1.json',checks)
print(json.dumps(checks,ensure_ascii=True))
