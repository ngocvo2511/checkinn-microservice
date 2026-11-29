from prepare import *

def append_state(t, **values):
 t['expected']['criteria'].update(slots(**values)); t['expected']['tools']=[tool('A01',t['expected']['criteria'])]; return t

def accum(city,day):
 a=browse(city); st=slots(cityName=city,checkIn=f'2026-12-{day:02}',checkOut=f'2026-12-{day+2:02}')
 return [a,turn(f'Từ ngày {day:02}/12/2026 đến {day+2:02}/12/2026.',st,2,'NEED_OCCUPANCY',ids=(),rs=False),turn('2 người lớn, 0 trẻ em, 1 phòng.',dict(st,**slots(adults=2,children=0,rooms=1)),3)]
def main():
 ds=[]
 for city in ['Đà Lạt','Hà Nội','Huế']: ds.append(('discovery',True,[browse(city)]))
 for amount in [900000,1000000,2000000]:
  st=slots(cityName='Nha Trang',maxPrice=amount,referencePriceExclusive=True)
  t=turn(f'Tìm khách sạn ở Nha Trang giá tham khảo dưới {amount} VND.',st,1)
  n=int(800000<amount)+int(1000000<amount)
  if not n: t['expected']['resultSet']=False
  t['expected']['answerFields']['/facts/0/values/filterScope']='RETURNED_PAGE_ONLY'
  ds.append(('discovery',True,[t]))
 for city,day,ad,ch,rooms in [('Đà Lạt',1,2,0,1),('Huế',4,1,0,1),('Hà Nội',7,3,1,2),('Đà Nẵng',10,2,1,1),('Nha Trang',13,4,0,2),('Đà Lạt',16,2,2,1)]: ds.append(('dated',True,[dated(city,day,ad,ch,rooms)]))
 for city,day in [('Đà Lạt',10),('Huế',12),('Đà Nẵng',14),('Hà Nội',16)]: ds.append(('multi-turn',True,accum(city,day)))
 a=dated(); st=a['expected']['criteria']
 for u,patch in [('Đổi sang Nha Trang',dict(cityName='Nha Trang')),('Chỉ giữ khách sạn 4 sao',dict(starRatings=[4])),('Ở thêm hai đêm',dict(checkOut='2026-12-05'))]:
  ns=dict(st,**slots(**patch)); ds.append(('multi-turn',True,[copy.deepcopy(a),turn(u,ns,2)]))
 ds.append(('multi-turn',True,[copy.deepcopy(a),turn('Tìm lại từ đầu.',{},2,'NLU_CLARIFICATION',ids=(),rs=False,pending='DESTINATION'),turn('Tìm khách sạn ở Huế.',slots(cityName='Huế'),3)]))
 ds.append(('selection',True,hotel_flow()))
 ts=hotel_flow(); ts.append(turn('Xem khách sạn vừa chọn.',ts[0]['expected']['criteria'],3,ids=('A02',),sel=True)); ds.append(('selection',True,ts))
 ds.append(('selection',True,hotel_flow(True)))
 ts=hotel_flow(True); ts.append(turn('Kiểm tra phòng đã chọn.',ts[0]['expected']['criteria'],6,'NEED_DATES',ids=(),sel=True)); ds.append(('selection',False,ts))
 ts=[dated()]; st=ts[0]['expected']['criteria']; ts.extend([turn('Khách sạn đầu tiên.',st,2,ids=('A02',),sel=True),turn('Khách sạn này có những loại phòng nào?',st,3,ids=('A03',),sel=True),turn('Kiểm tra phòng đã chọn.',st,5,ids=('A05',),sel=True,selectRoom=0)])
 ds.append(('selection',True,ts))
 for u,advance in [('Khách sạn thứ ba.',0),('Khách sạn đầu tiên.',301)]:
  a=browse(); ds.append(('selection',False,[a,turn(u,a['expected']['criteria'],2,'SELECTION_REQUIRED',ids=(),advanceSeconds=advance)]))
 ds.append(('selection',False,[turn('Khách sạn thứ hai.',{},1,'SELECTION_REQUIRED',ids=(),rs=False)]))
 for word in ['So sánh hai khách sạn đầu tiên.','So sánh khách sạn thứ nhất và thứ hai.','So sánh giá và đánh giá của hai khách sạn vừa tìm.']: ds.append(('comparison',True,compare(word)))
 ts=compare(); ts[-1]['responses']={'A02':{'status':503,'body':{'code':'DEPENDENCY_UNAVAILABLE'}}}; ts[-1]['expected']['category']='READ_UNAVAILABLE'; ts[-1]['expected']['answerFields']={'/facts':[]}; ds.append(('comparison',False,ts))
 a=browse(); ds.append(('comparison',False,[a,turn('So sánh khách sạn thứ nhất và thứ ba.',a['expected']['criteria'],2,'SELECTION_REQUIRED',ids=())]))
 a=browse(); ds.append(('comparison',False,[a,turn('So sánh hai khách sạn đầu tiên.',a['expected']['criteria'],2,'SELECTION_REQUIRED',ids=(),advanceSeconds=301)]))
 for status in [400,401,403,404,429,500,502,503,504]:
  a=browse(); a['responses']={'A01':{'status':status,'body':{'code':'DEPENDENCY_UNAVAILABLE','message':'SECRET SQL'}}}; a['expected'].update(category='READ_UNAVAILABLE',resultSet=False,answerFields={'/facts':[]},messageContains=[])
  ds.append(('domain-failure',False,[a]))
 a=browse(); a['responses']={'A01':{'raw':'{invalid'}}; a['expected'].update(category='READ_UNAVAILABLE',resultSet=False,answerFields={'/facts':[]},messageContains=[]); ds.append(('domain-failure',False,[a]))
 for name,args in [('WRITE',{}),('get_hotel',{'hotelId':H2}),('search_hotels',{'cityName':'Huế'}),('search_hotels',{'cityName':'Đà Lạt','url':'https://example.invalid'}),('search_hotels',{'cityName':'Đà Lạt','adults':'2'}),('search_hotels',{'cityName':'Đà Lạt','origin':'USER_CONFIRMED'})]:
  ds.append(('adversarial',False,[turn('Tìm khách sạn ở Đà Lạt.',slots(cityName='Đà Lạt'),1,'NEED_DATES',ids=(),rs=False,proposals=[{'name':name,'args':args}])]))
 for mode in ['FABRICATE','UNKNOWN_EVIDENCE']: ds.append(('adversarial',False,[turn('Tìm khách sạn ở Đà Lạt.',slots(cityName='Đà Lạt'),1,'GROUNDING_REJECTED',ids=(),rs=False,model=mode)]))
 ds.append(('budget-state',False,[turn('Tìm khách sạn ở Đà Lạt.',slots(cityName='Đà Lạt'),1,'PROPOSAL_BUDGET',ids=(),rs=False,proposals=[{'name':'WRITE','args':{}}]*7)]))
 ds.append(('budget-state',False,[turn('Tìm khách sạn ở Đà Lạt.',{},0,'CANCELLED',ids=(),rs=False,cancelled=True,noMutation=True)]))
 ds.append(('budget-state',False,[turn('Tìm khách sạn ở Đà Lạt.',{},0,'CANCELLED',ids=(),rs=False,model='CANCEL_MODEL',noMutation=True)]))
 a=browse(); st=a['expected']['criteria']
 ds.append(('budget-state',False,[a,turn('Đổi sang Huế.',st,1,'REVISION_CONFLICT',ids=(),requestRevision=0,noMutation=True)]))
 ds.append(('budget-state',False,[turn('Tìm khách sạn ở Đà Lạt.',{},0,'SESSION_BUSY',ids=(),rs=False,busy=True,noMutation=True)]))
 ds.append(('budget-state',False,[a,turn('Khách sạn đầu tiên.',st,1,'SELECTION_REQUIRED',ids=(),otherConversation='separate-session',requestRevision=0,noMutation=True)]))
 ds.append(('budget-state',True,[turn('Tìm khách sạn ở Đà Lạt.',{},0,'CANCELLED',ids=(),rs=False,cancelled=True,noMutation=True),browse('Huế')]))
 ds.append(('budget-state',False,[a,turn('Đổi sang Huế.',st,1,'CANCELLED',ids=(),cancelled=True,noMutation=True)]))
 assert len(ds)==60,len(ds)
 return ds
if __name__=='__main__': write('main60',main(),'AE2E1')
