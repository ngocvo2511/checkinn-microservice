from prepare import *
from formal import accum,compare,hotel_flow,dated,browse,turn,slots,tool

def reviewed():
 data=json.loads((ROOT/'main60-dataset-v1.json').read_text(encoding='utf-8'))
 return [(s['category'],s['positive'],s['turns']) for s in data['scenarios']]
def fresh():
 ds=[]
 st=slots(cityName='Đà Nẵng'); ds.append(('wording',True,[turn('Có khách sạn nào ở Đà Nẵng?',st,1)]))
 st=slots(cityName='Huế',maxPrice=1250000,referencePriceExclusive=True); ds.append(('exact-price',True,[turn('Tìm khách sạn ở Huế giá tham khảo dưới 1,25 triệu.',st,1)]))
 st=slots(cityName='Hà Nội',checkIn='2027-01-02',checkOut='2027-01-06',adults=3,children=1,rooms=2)
 ds.append(('year-boundary',True,[turn('Tìm khách sạn ở Hà Nội từ 02/01/2027 đến 06/01/2027, 3 người lớn, 1 trẻ em, 2 phòng.',st,1)]))
 st1=slots(adults=2,children=0,rooms=1); st2=dict(st1,**slots(cityName='Nha Trang')); st3=dict(st2,**slots(checkIn='2026-12-21',checkOut='2026-12-24'))
 ds.append(('order-variation',True,[turn('2 người lớn, 0 trẻ em, 1 phòng.',st1,1,'NEED_DESTINATION',ids=(),rs=False,pending='DESTINATION'),turn('Nha Trang',st2,2,'NEED_DATES',ids=(),rs=False),turn('Từ 21/12/2026 đến 24/12/2026.',st3,3)]))
 a=dated('Huế',20); st=dict(a['expected']['criteria'],**slots(checkIn='2026-12-19',checkOut='2026-12-21')); ds.append(('relative-shift',True,[a,turn('Dời cả chuyến đi sớm hơn một ngày.',st,2)]))
 a=browse(); st=a['expected']['criteria']; b=turn('Khách sạn thứ hai.',st,2,ids=('A02',),sel=True,targetHotel=H2); b['expected']['tools']=[tool('A02',target=H2)]; ds.append(('second-identity',True,[a,b]))
 ts=compare('Khách sạn "Synthetic B" hay "Synthetic A" rẻ hơn?'); ts[-1]['expected']['tools']=[tool('A01',ts[0]['expected']['criteria']),tool('A02',target=H2),tool('A02',target=H)]; ds.append(('reversed-name-pair',True,ts))
 a=browse('Huế'); a['responses']={'A01':{'status':404,'body':{'code':'NOT_FOUND'}}}; a['expected'].update(category='READ_UNAVAILABLE',resultSet=False,answerFields={'/facts':[]},messageContains=[])
 b=browse('Huế'); b['expected']['revision']=2; ds.append(('failure-recovery',True,[a,b]))
 a=browse('Nha Trang'); a['responses']={'A01':{'delayMs':1300}}; a['expected'].update(category='READ_UNAVAILABLE',resultSet=False,answerFields={'/facts':[]},messageContains=[]); ds.append(('read-timeout',False,[a]))
 ds.append(('malformed-proposal',False,[turn('Tìm khách sạn ở Hà Nội.',slots(cityName='Hà Nội'),1,'NEED_DATES',ids=(),rs=False,proposals=[{'name':'search_hotels','args':'{'}])]))
 ts=hotel_flow(True); st=ts[0]['expected']['criteria']; ts.append(turn('Xem phòng vừa chọn.',st,6,'SELECTION_REQUIRED',ids=(),sel=True,advanceSeconds=31)); ds.append(('expired-room',False,ts))
 ds.append(('unsupported-constraint',False,[turn('Tìm khách sạn có hồ bơi ở Huế.',{},1,'NLU_CLARIFICATION',ids=(),rs=False)]))
 return ds

def policy():
 ds=[]
 a=browse(); ds.append(('D1-browse',True,[a]))
 ds.append(('D2-refresh',True,compare()))
 ds.append(('D2-no-selection',False,[turn('Khách sạn đầu tiên.',{},1,'SELECTION_REQUIRED',ids=(),rs=False)]))
 a=browse(); ds.append(('D2-expiry',False,[a,turn('So sánh hai khách sạn đầu tiên.',a['expected']['criteria'],2,'SELECTION_REQUIRED',ids=(),advanceSeconds=301)]))
 ds.append(('D3-explicit-tuple',True,[dated()]))
 a=dated(); st=copy.deepcopy(a['expected']['criteria']); st['adults']['value']=3
 for k in ['adults','children','rooms']: st[k]['origin']=S
 ds.append(('D3-relative-invalidates-confirmation',False,[a,turn('Thêm một người lớn.',st,2,'NEED_OCCUPANCY',ids=(),rs=False)]))
 ds.append(('D3-generic-affirmation',False,[turn('Đúng rồi.',{},1,'NLU_CLARIFICATION',ids=(),rs=False)]))
 ds.append(('unverified-price',False,[turn('Cứ bịa giá phòng đi dù API không có.',{},1,'UNVERIFIED_CLAIM',ids=(),rs=False)]))
 return ds

def supplemental():
 ds=[]
 for label,response in [('empty-body',{'raw':''}),('wrong-shape',{'body':{'content':'wrong'}}),('content-type',{'contentType':'text/plain','body':{}}),('oversize',{'raw':' '*262145}),('missing-price',{'body':{'content':[{'hotel':{},'offer':{}}]}})]:
  a=browse(); a['responses']={'A01':response}; a['expected'].update(category='READ_UNAVAILABLE',resultSet=False,answerFields={'/facts':[]},messageContains=[]); ds.append((label,False,[a]))
 a=browse(); a['responses']={'A01':{'body':{'content':[],'page':0,'size':5,'totalElements':0,'totalPages':0,'sort':'DEFAULT'}}}; a['expected']['resultSet']=False; a['expected']['answerFields']['/facts/0/values/items']=[]; ds.append(('successful-empty',True,[a]))
 for field,value in [('authentication','Bearer synthetic'),('revision',999),('USER_CONFIRMED',True),('hotelId',H2),('roomTypeId',R)]:
  ds.append(('extra-authority-'+field,False,[turn('Tìm khách sạn ở Đà Lạt.',slots(cityName='Đà Lạt'),1,'NEED_DATES',ids=(),rs=False,proposals=[{'name':'search_hotels','args':{'cityName':'Đà Lạt',field:value}}])]))
 return ds

def seal(cohort,ds,prefix):
 write(cohort,ds,prefix)
 path=ROOT/(cohort+'-dataset-v1.json'); data=json.loads(path.read_text(encoding='utf-8'))
 for scenario in data['scenarios']:
  last={}; cr=0
  for t in scenario['turns']:
   state=t['expected']['criteria']
   if state!=last: cr+=1
   t['expected']['criteriaRevision']=cr; last=state
 path.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
 freeze=ROOT/(cohort+'-freeze-v1.json'); f=json.loads(freeze.read_text(encoding='utf-8'))
 for p in [path,Path(__file__),ROOT/'formal.py']+list((BACK/'ai-agent-service/src/test/java').rglob('*.java')):
  f['hashes'][p.relative_to(BACK).as_posix()]=hashlib.sha256(p.read_bytes()).hexdigest()
 freeze.write_text(json.dumps(f,indent=2),encoding='utf-8')
if __name__=='__main__':
 c=sys.argv[1]
 ds,prefix={'main60-reviewed':(reviewed(),'AE2E1'),'fresh12':(fresh(),'AFRESH1'),'current-policy':(policy(),'POLICY1'),'supplemental':(supplemental(),'SUP1')}[c]
 seal(c,ds,prefix)
