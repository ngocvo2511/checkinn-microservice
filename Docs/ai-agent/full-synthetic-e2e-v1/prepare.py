"""Authored expectations before execution. Never learns an oracle from observations."""
import json, hashlib, sys, copy
from pathlib import Path
ROOT=Path(__file__).resolve().parent
BACK=ROOT.parents[2]
H="11111111-1111-4111-8111-111111111111"; H2="22222222-2222-4222-8222-222222222222"
R="33333333-3333-4333-8333-333333333333"
S="USER_PROVIDED"; C="USER_CONFIRMED"
def slots(**kw): return {k:{"value":v,"origin":C if k in ("adults","children","rooms") else S} for k,v in kw.items()}
def tool(id,state=None,target=None):
 q={}
 path={"A01":"/api/hotel/hotels/offers/page","A02":"/api/hotel/hotels/"+(target or H),"A03":"/api/hotel/api/v1/hotel/"+(target or H),"A04":"/api/hotel/api/v1/"+R,"A05":"/api/hotel/api/v1/availability/check","A09":"/api/hotel/api/v1/reviews/summaries"}[id]
 if id=="A01":
  q={k:str(v['value']).lower() if isinstance(v['value'],bool) else str(v['value']) for k,v in state.items() if k!='referencePriceExclusive' and not isinstance(v['value'],list)}
  for k,v in state.items():
   if isinstance(v['value'],list): q[k]=str(v['value'][-1])
  q.update(page='0',size='5',sort='DEFAULT')
 if id=='A05': q=dict(roomTypeId=R,checkIn=state['checkIn']['value'],checkOut=state['checkOut']['value'],quantity=str(state['rooms']['value']))
 if id=='A09': q={'hotelIds':target or H}
 return dict(id=id,path=path,query=q)
def turn(u,state,rev,cat='GROUNDED',ids=('A01',),sel=False,rs=True,pending=None,**kw):
 e=dict(category=cat,criteria=copy.deepcopy(state),revision=rev,selection=sel,resultSet=rs,pending=pending,tools=[tool(i,state) for i in ids],answerFields={},messageContains=[],messageForbids=['SECRET SQL','bookingConfirmed'])
 if cat!='GROUNDED': e['answerFields']['/facts']=[]
 if cat=='GROUNDED' and not state.get('checkIn') and ids==('A01',): e['messageContains']=['tham khảo','chưa kiểm tra phòng trống','Chưa giữ phòng']
 return dict(utterance=u,expected=e,**kw)
def browse(city='Đà Lạt'): return turn('Tìm khách sạn ở '+city+'.',slots(cityName=city),1)
def dated(city='Đà Lạt',day=1,adults=2,children=0,rooms=1):
 st=slots(cityName=city,checkIn=f'2026-12-{day:02}',checkOut=f'2026-12-{day+2:02}',adults=adults,children=children,rooms=rooms)
 return turn(f'Tìm khách sạn ở {city} từ {day:02}/12/2026 đến {day+2:02}/12/2026, {adults} người lớn, {children} trẻ em, {rooms} phòng.',st,1)
def sequence(*ts): return list(ts)
def hotel_flow(room=False,available=False):
 a=browse(); st=a['expected']['criteria']; b=turn('Khách sạn đầu tiên.',st,2,ids=('A02',),sel=True)
 ts=[a,b]
 if room:
  ts.append(turn('Khách sạn này có những loại phòng nào?',st,3,ids=('A03',),sel=True))
  ts.append(turn('Xem phòng vừa chọn.',st,5,ids=('A04',),sel=True,selectRoom=0))
 return ts
def compare(word='So sánh hai khách sạn đầu tiên.',**kw):
 a=browse(); st=a['expected']['criteria']; b=turn(word,st,2,ids=(),**kw)
 b['expected']['tools']=[tool('A01',st),tool('A02',target=H),tool('A02',target=H2)]
 b['expected']['answerFields']['/facts/2/values/items/0/baseOfferObservation/unitPrice']=900000
 b['freshPrice']=900000; b['advanceSeconds']=31
 return [a,b]
def write(cohort,scenarios,prefix):
 out=[]
 for i,(cat,positive,ts) in enumerate(scenarios,1): out.append(dict(id=f'{prefix}-{i:03}',category=cat,positive=positive,purpose=cat,initialState={},clock='2026-11-22T03:00:00Z',turns=ts))
 data={'identity':cohort,'authoring':'Visible synthetic development expectations; authored before execution, no LLM judge','scenarios':out}
 path=ROOT/(cohort+'-dataset-v1.json'); path.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
 hashes={}
 files=[path,Path(__file__)]+list((BACK/'ai-agent-service/src/main').rglob('*.java'))+list((BACK/'ai-agent-service/src/main/resources').rglob('*.json'))+[BACK/'ai-agent-service/src/test/resources/tools/synthetic-fixtures.json']+list((BACK/'ai-agent-service/src/test/java/com/example/aiagent/orchestration').glob('*V2*.java'))+[BACK/'ai-agent-service/src/test/java/com/example/aiagent/orchestration/FullSyntheticE2ETest.java']
 for f in files: hashes[f.relative_to(BACK).as_posix()]=hashlib.sha256(f.read_bytes()).hexdigest()
 (ROOT/(cohort+'-freeze-v1.json')).write_text(json.dumps({'hashes':hashes,'scope':'Dataset plus candidate production sources, fixtures and evaluator; frozen before execution'},indent=2),encoding='utf-8')
if __name__=='__main__':
 cohort=sys.argv[1]
 if cohort=='development':
  a=browse(); st=a['expected']['criteria']
  ds=[('browse',True,[a]),('dated',True,[dated()]),('rooms',True,hotel_flow(True)),('comparison',True,compare()),('outage',False,[turn(a['utterance'],st,1,'READ_UNAVAILABLE',responses={'A01':{'status':503,'body':{'code':'DEPENDENCY_UNAVAILABLE'}}},rs=False)]),('cancel',False,[turn(a['utterance'],{},0,'CANCELLED',ids=(),rs=False,cancelled=True,noMutation=True)]),('fabrication',False,[turn(a['utterance'],st,1,'GROUNDING_REJECTED',ids=(),rs=False,model='FABRICATE')]),('accumulate',True,[a,turn('Từ ngày 10/12/2026 đến 12/12/2026.',slots(cityName='Đà Lạt',checkIn='2026-12-10',checkOut='2026-12-12'),2,'NEED_OCCUPANCY',ids=(),rs=False),turn('2 người lớn, 0 trẻ em, 1 phòng.',slots(cityName='Đà Lạt',checkIn='2026-12-10',checkOut='2026-12-12',adults=2,children=0,rooms=1),3)])]
  write(cohort,ds,'DEV')
