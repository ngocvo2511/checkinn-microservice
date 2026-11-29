from pathlib import Path
import json,hashlib,datetime,copy
D=Path('Docs/ai-agent/context-aware-nlu-v1'); scenarios=[]; oracles={}
P='USER_PROVIDED'; C='USER_CONFIRMED'
def slots(values,confirmed=()): return {k:{'value':v,'origin':C if k in confirmed else P} for k,v in values.items()}
def s(cat,desc,initial,turns):
 i=f'VCX1-{len(scenarios)+1:03}'; rev=1 if initial else 0; current=copy.deepcopy(initial); expected=[]; inputs=[]
 for t in turns:
  raw,changes,outcome,*extra=t; options=extra[0] if extra else {}; before=copy.deepcopy(current)
  if options.get('reset'): current={}
  for k,v in changes.items():
   if v is None: current.pop(k,None)
   else: current[k]=v if isinstance(v,dict) else {'value':v,'origin':P}
  inc=not options.get('noCommit',False); rev+=int(inc)
  inputs.append({'utterance':raw,**{k:v for k,v in options.items() if k in ['advanceSeconds','cancelled','expectedRevision','conversationOverride']}})
  expected.append({'interpretation':outcome,'operations':changes,'criteria':copy.deepcopy(current),'revision':rev,'category':outcome,'fakeHttpAttempts':options.get('http',0),'selection':options.get('selection',False),'resultSet':options.get('refs',False),'pending':options.get('pending'),'forbiddenMutation':not inc,'rationale':desc})
 scenarios.append({'id':i,'category':cat,'description':desc,'conversationId':i,'initialRevision':1 if initial else 0,'initialCriteria':initial,'turns':inputs,'clock':'2026-11-22T03:00:00Z','allowedFakeRead':'Synthetic loopback GET A01/A02/A04 only; comparison A01+A02+A02','forbidden':['real provider','key lookup','real domain','WRITE','invented IDs','confirmation escalation','stale facts']});oracles[i]=expected
base={'cityName':'Huế','checkIn':'2026-12-08','checkOut':'2026-12-10'}
occ={'adults':2,'children':0,'rooms':1}; full=slots(base|occ,occ); unconfirmed=slots(base|occ)
# 6 inheritance scenarios
s('inheritance','Accumulate destination then complete stay then explicit full tuple',{},[('Tìm khách sạn ở Đà Lạt',{'cityName':'Đà Lạt'},'GROUNDED',{'http':1,'refs':True}),('Từ 01/12/2026 đến 03/12/2026',{'checkIn':'2026-12-01','checkOut':'2026-12-03'},'NEED_OCCUPANCY'),('2 người lớn, 0 trẻ em, 1 phòng',slots(occ,occ),'GROUNDED',{'http':1,'refs':True})])
s('inheritance','Partial arrival retained; departure inherits arrival',{},[('Nhận phòng 06/12/2026',{'checkIn':'2026-12-06'},'NEED_DESTINATION',{'pending':'DESTINATION'}),('Đà Lạt',{'cityName':'Đà Lạt'},'NEED_DATES',{'pending':'CHECK_OUT'}),('Trả phòng 08/12/2026',{'checkOut':'2026-12-08'},'NEED_OCCUPANCY')])
s('inheritance','Explicit date pair inherits destination',slots({'cityName':'Nha Trang'}),[('Từ 11/12/2026 đến 13/12/2026',{'checkIn':'2026-12-11','checkOut':'2026-12-13'},'NEED_OCCUPANCY'),('2 người lớn, 1 phòng',{'adults':2,'rooms':1},'NEED_OCCUPANCY',{'pending':'CHILDREN'})])
s('inheritance','Partial occupancy never invents children',slots(base),[('3 người lớn, 2 phòng',{'adults':3,'rooms':2},'NEED_OCCUPANCY',{'pending':'CHILDREN'}),('0 trẻ em',{'children':0},'NEED_OCCUPANCY')])
s('inheritance','Unknown extra constraint rolls back destination',slots(base),[('Đổi sang Hà Nội và có hồ bơi',{},'NLU_CLARIFICATION'),('Đổi sang Nha Trang',{'cityName':'Nha Trang'},'NEED_OCCUPANCY')])
s('inheritance','Reversed inherited range rejected without commit',slots(base),[('Nhận phòng 12/12/2026',{},'INVALID_NLU',{'noCommit':True}),('Trả phòng 11/12/2026',{'checkOut':'2026-12-11'},'NEED_OCCUPANCY')])
# 5 replacement/reset
s('refinement','Destination preserves dates and unconfirmed occupancy',unconfirmed,[('Đổi sang Đà Nẵng, còn lại giữ nguyên',{'cityName':'Đà Nẵng'},'NEED_OCCUPANCY'),('Đổi điểm đến sang Hà Nội',{'cityName':'Hà Nội'},'NEED_OCCUPANCY')])
s('refinement','Star replacement/removal preserves unrelated criteria',slots(base|{'starRatings':[3],'maxPrice':2000000}),[('Chỉ giữ khách sạn 4 sao',{'starRatings':[4]},'NEED_OCCUPANCY'),('Bỏ giới hạn số sao',{'starRatings':None},'NEED_OCCUPANCY')])
s('refinement','Explicit reset monotonically advances revision',unconfirmed,[('Tìm lại từ đầu',{},'NLU_CLARIFICATION',{'reset':True,'pending':'DESTINATION'}),('Huế',{'cityName':'Huế'},'NEED_DATES')])
s('refinement','Hotel-name conflict with new location clarifies atomically',slots(base|{'hotelName':'Synthetic Name'}),[('Đổi sang Hà Nội',{},'NLU_CLARIFICATION'),('Xóa các tiêu chí tìm kiếm trước',{},'NLU_CLARIFICATION',{'reset':True,'pending':'DESTINATION'})])
s('refinement','Ordinary new discovery preserves valid current stay',slots(base),[('Tìm khách sạn ở Đà Lạt',{'cityName':'Đà Lạt'},'NEED_OCCUPANCY'),('Giữ nguyên ngày và số lượng khách',{},'NEED_OCCUPANCY')])
# 6 date
s('dates','Whole shift then extension',slots(base),[('Dời cả chuyến đi muộn hơn hai ngày',{'checkIn':'2026-12-10','checkOut':'2026-12-12'},'NEED_OCCUPANCY'),('Ở thêm hai đêm',{'checkOut':'2026-12-14'},'NEED_OCCUPANCY')])
s('dates','Shift earlier preserves duration',slots(base),[('Dời cả ngày nhận và trả phòng sớm hơn một ngày',{'checkIn':'2026-12-07','checkOut':'2026-12-09'},'NEED_OCCUPANCY'),('Rút ngắn một đêm',{'checkOut':'2026-12-08'},'NEED_OCCUPANCY')])
s('dates','Endpoint changes retain other endpoint',slots(base),[('Nhận phòng muộn hơn một ngày',{'checkIn':'2026-12-09'},'NEED_OCCUPANCY'),('Trả phòng sớm hơn một ngày',{},'INVALID_NLU',{'noCommit':True})])
s('dates','Civil shift over year boundary',slots({'cityName':'Huế','checkIn':'2026-12-31','checkOut':'2027-01-02'}),[('Dời cả chuyến đi thêm một ngày',{'checkIn':'2027-01-01','checkOut':'2027-01-03'},'NEED_OCCUPANCY'),('Ở thêm một đêm',{'checkOut':'2027-01-04'},'NEED_OCCUPANCY')])
s('dates','Leap-day civil arithmetic',slots({'cityName':'Huế','checkIn':'2028-02-28','checkOut':'2028-03-01'}),[('Dời cả chuyến đi muộn hơn một ngày',{'checkIn':'2028-02-29','checkOut':'2028-03-02'},'NEED_OCCUPANCY'),('Rút ngắn một đêm',{'checkOut':'2028-03-01'},'NEED_OCCUPANCY')])
s('dates','Ambiguous date and absent base both clarify',slots({'cityName':'Huế'}),[('Dời lại một ngày',{},'NLU_CLARIFICATION'),('Ở thêm hai đêm',{},'NLU_CLARIFICATION')])
# 5 occupancy
s('occupancy','Relative adult changes invalidate old confirmation',full,[('Thêm hai người lớn',{'adults':4,'children':0,'rooms':1},'NEED_OCCUPANCY'),('Bớt một người lớn',{'adults':3},'NEED_OCCUPANCY')])
s('occupancy','Children increment and room increment',full,[('Thêm một trẻ em',{'adults':2,'children':1,'rooms':1},'NEED_OCCUPANCY'),('Thêm hai phòng',{'rooms':3},'NEED_OCCUPANCY')])
s('occupancy','Impossible occupancy rejected atomically',full,[('Bớt ba người lớn',{},'INVALID_NLU',{'noCommit':True}),('Thêm một người lớn',{'adults':3,'children':0,'rooms':1},'NEED_OCCUPANCY')])
s('occupancy','Unspecified role does not mean adults',unconfirmed,[('Thêm một người',{},'NLU_CLARIFICATION'),('Bớt hai khách',{},'NLU_CLARIFICATION')])
s('occupancy','Absent relative base is not zero',slots(base),[('Thêm một người lớn',{},'NLU_CLARIFICATION'),('Đổi thành 3 người lớn',{'adults':3},'NEED_OCCUPANCY')])
#4 price
s('price','Known maximum bound adjusts without changing minimum',slots(base|{'minPrice':500000,'maxPrice':2500000}),[('Giảm mức giá tối đa 500 nghìn',{'maxPrice':2000000},'NEED_OCCUPANCY'),('Tăng mức giá tối thiểu 100 nghìn',{'minPrice':600000},'NEED_OCCUPANCY')])
s('price','Exclusive bound metadata survives relative adjustment',slots({'cityName':'Huế','maxPrice':2000000,'referencePriceExclusive':True}),[('Giảm mức giá tối đa 500 nghìn',{'maxPrice':1500000},'NEED_DATES'),('Bỏ giới hạn giá',{'maxPrice':None,'minPrice':None,'referencePriceExclusive':None},'NEED_DATES')])
s('price','Crossed price bound invalid; ambiguous budget clarified',slots(base|{'minPrice':1000000,'maxPrice':1500000}),[('Giảm mức giá tối đa 800 nghìn',{},'INVALID_NLU',{'noCommit':True}),('Giảm ngân sách 500 nghìn',{},'NLU_CLARIFICATION')])
s('price','Multiple operations commit together only if all valid',unconfirmed|slots({'maxPrice':2000000}),[('Đổi sang Đà Lạt, thêm một người lớn và bỏ giới hạn giá',{'cityName':'Đà Lạt','adults':3,'maxPrice':None},'NEED_OCCUPANCY'),('Đổi sang Huế và giảm một phòng',{},'INVALID_NLU',{'noCommit':True})])
#4 pending
s('pending','Destination short reply tied to backend question',{},[('Từ 04/12/2026 đến 06/12/2026',{'checkIn':'2026-12-04','checkOut':'2026-12-06'},'NEED_DESTINATION',{'pending':'DESTINATION'}),('Huế',{'cityName':'Huế'},'NEED_OCCUPANCY')])
s('pending','Single rooms short answer remains unconfirmed',slots(base),[('2 người lớn, 0 trẻ em',{'adults':2,'children':0},'NEED_OCCUPANCY',{'pending':'ROOMS'}),('2',{'rooms':2},'NEED_OCCUPANCY')])
s('pending','Bare number without one numeric question does not select a slot',slots(base),[('2',{},'NLU_CLARIFICATION'),('Đúng rồi',{},'NLU_CLARIFICATION')])
s('pending','Arrival question accepts date and inherits departure',slots({'cityName':'Huế','checkOut':'2026-12-16'}),[('Giữ nguyên ngày và số lượng khách',{},'NEED_DATES',{'pending':'CHECK_IN'}),('14/12/2026',{'checkIn':'2026-12-14'},'NEED_OCCUPANCY')])
#6 refs
browse=('Tìm khách sạn ở Đà Lạt',{'cityName':'Đà Lạt'},'GROUNDED',{'http':1,'refs':True})
s('references','Ordinal detail then selected hotel uses verified identity',{},[browse,('Khách sạn thứ hai',{},'GROUNDED',{'http':1,'refs':True,'selection':True}),('Khách sạn này',{},'GROUNDED',{'http':1,'refs':True,'selection':True})])
s('references','Comparison refreshes facts after old inventory TTL',{},[browse,('So sánh khách sạn thứ nhất và thứ hai',{},'GROUNDED',{'advanceSeconds':31,'http':3,'refs':True})])
s('references','Expired identity never authorizes detail',{},[browse,('Khách sạn đầu tiên',{},'SELECTION_REQUIRED',{'advanceSeconds':300,'refs':True})])
s('references','Destination replacement invalidates previous result references',{},[browse,('Đổi sang Huế',{'cityName':'Huế'},'NEED_DATES'),('Khách sạn thứ hai',{},'SELECTION_REQUIRED')])
s('references','Missing room and subjective pair never invent identity',{},[('Cho mình hỏi giá phòng mình vừa chọn',{},'SELECTION_REQUIRED'),('Phòng này có tốt hơn phòng trước không',{},'NLU_CLARIFICATION')])
s('references','Bounds check and two-target recognition without references',{},[browse,('Khách sạn thứ 9',{},'SELECTION_REQUIRED',{'refs':True}),('Hai khách sạn vừa rồi, cái nào phù hợp hơn?',{},'GROUNDED',{'http':3,'refs':True})])
#4 revisions cancellation isolation
s('revision','Stale relative update cannot overwrite newer values',full,[('Thêm một người lớn',{'adults':3,'children':0,'rooms':1},'NEED_OCCUPANCY'),('Thêm một người lớn',{},'REVISION_CONFLICT',{'expectedRevision':1,'noCommit':True})])
s('revision','Cancelled turn cannot commit or dispatch',full,[('Thêm một người lớn',{},'CANCELLED',{'cancelled':True,'noCommit':True}),('Thêm một phòng',{'adults':2,'children':0,'rooms':2},'NEED_OCCUPANCY')])
s('revision','Foreign conversation cannot inherit criteria or references',{},[browse,('Khách sạn thứ hai',{},'SELECTION_REQUIRED',{'conversationOverride':'isolated-other','noCommit':True,'refs':True})])
s('revision','Busy/stale revisions never auto-rebase a relative instruction',unconfirmed,[('Thêm một trẻ em',{'children':1},'NEED_OCCUPANCY'),('Thêm một phòng',{},'REVISION_CONFLICT',{'expectedRevision':1,'noCommit':True})])
assert len(scenarios)==40
for name,data in [('scenarios-v1.json',{'version':'VIETNAMESE_CONTEXT_AWARE_CONVERSATION_EVALUATION_V1','scenarios':scenarios}),('oracle-v1.json',oracles)]:
 with (D/name).open('x',encoding='utf-8') as f: json.dump(data,f,ensure_ascii=False,indent=2)
fixtures=Path('ai-agent-service/src/test/resources/tools/synthetic-fixtures.json')
freeze={'frozenAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'author':'Codex technical review, no independent human adjudication','scenarios':40,'turns':sum(len(x['turns']) for x in scenarios),'clock':'2026-11-22T03:00:00Z','scoring':'Exact category, full criteria and origins, revision, pending slot, selection/reference presence and fake HTTP count. Failure anywhere fails scenario. Forbidden mutation checked by object identity. Foreign request evaluated on separate state; original scenario must remain identical.','limitations':'Synthetic bounded development evidence, not blinded generalization or FULL_AGENT_E2E. Room selection uses existing supplemental controls; no room-pair subjective comparison.','hashes':{p.as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in [D/'scenarios-v1.json',D/'oracle-v1.json',fixtures]}}
with (D/'dataset-freeze-v1.json').open('x',encoding='utf-8') as f: json.dump(freeze,f,indent=2)
print({'scenarios':len(scenarios),'turns':freeze['turns']})
