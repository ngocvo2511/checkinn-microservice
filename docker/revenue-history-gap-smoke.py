"""A versioned overwrite must never erase known missing cash history; exact clone fixtures only."""
import importlib.util,json,uuid
from pathlib import Path
ROOT=Path(__file__).resolve().parent
s=importlib.util.spec_from_file_location('h',ROOT/'booking-security-smoke.py');h=importlib.util.module_from_spec(s);s.loader.exec_module(h)
def main():
 h.verify_running_clone('revenue-service');h.verify_running_clone('hotel-service')
 config=json.loads(h.run(h.COMPOSE+['config','--format','json']));key=config['services']['revenue-service']['environment']['SECRET_KEY']
 booking,hotel,owner,record,foreign_hotel,foreign_record,receipt=[str(uuid.uuid4()) for _ in range(7)]
 def db(sql):return h.sql('checkinn_revenue',sql)
 def get(path,role):
  raw=h.run(h.COMPOSE+['exec','-T','revenue-service','curl','-sS','--max-time','20','-H','@-','-w','\n%{http_code}',
    'http://localhost:8088/api/reports/'+path],'Authorization: Bearer '+h.token(key,owner,role)+'\n')
  body,_,code=raw.rpartition('\n');return int(code),json.loads(body)
 def read():return get('revenue?hotelId='+hotel+'&from=2027-01-01&to=2027-12-31','OWNER')
 def check(ok,name):
  print(json.dumps({'case':name,'result':'PASS' if ok else 'FAIL'}),flush=True)
  if not ok:raise AssertionError(name)
 try:
  h.sql('checkinn_hotel',"INSERT INTO hotels SELECT (jsonb_populate_record(NULL::hotels,to_jsonb(h)||jsonb_build_object('id','"+hotel+"','owner_id','"+owner+"','name','Synthetic history coverage hotel'))).* FROM hotels h LIMIT 1")
  db("INSERT INTO payment_records SELECT (jsonb_populate_record(NULL::payment_records,to_jsonb(p)||jsonb_build_object('id','"+foreign_record+"','booking_id','"+str(uuid.uuid4())+"','hotel_id','"+foreign_hotel+"','event_version',1,'last_event_id','"+str(uuid.uuid4())+"'))).* FROM payment_records p LIMIT 1")
  # Test databases may hold unsettled payments from earlier runs; the global summary refuses them, the admin one reports them.
  unsettled=db("SELECT EXISTS(SELECT 1 FROM revenue_cashflow_gaps WHERE resolved_at IS NULL) OR EXISTS(SELECT 1 FROM payment_records WHERE event_version IS NULL) OR EXISTS(SELECT 1 FROM revenue_event_receipts WHERE kind='PAYMENT' AND disposition='REVIEW_REQUIRED')")=='t'
  status,body=get('summary?from=2027-01-01&to=2027-12-31','ADMIN')
  if unsettled:check(status==503 and body.get('code')=='REPORT_RECONCILIATION_REQUIRED','summary without a hotel refuses existing unsettled payments')
  else:check(status==200 and 'occupancyRate' in body and body['occupancyRate'] is None,'summary without a hotel is 200 with null occupancy')
  status,body=get('admin/summary?from=2027-01-01&to=2027-12-31','ADMIN')
  check(status==200 and body['coverage']['complete'] is not unsettled,'admin platform summary is available and states its coverage')
  status,body=get('owner/revenue?ownerId='+owner+'&from=2027-01-01&to=2027-12-31','OWNER')
  check(status==200,'owner report ignores a foreign hotel id unknown to hotel-service')
  db("INSERT INTO payment_records SELECT (jsonb_populate_record(NULL::payment_records,to_jsonb(p)||jsonb_build_object('id','"+record+"','booking_id','"+booking+"','hotel_id','"+hotel+"','event_version',NULL,'last_event_id',NULL))).* FROM payment_records p LIMIT 1")
  sql=(ROOT/'sql/revenue-history-gaps-v1-20261107.sql').read_text()
  db(sql);db(sql)
  check(read()[0]==503,'legacy history requires explicit reconciliation')
  db("UPDATE payment_records SET event_version=1,last_event_id='"+str(uuid.uuid4())+"' WHERE id='"+record+"'")
  status,body=read()
  check(status==503 and body.get('code')=='REPORT_RECONCILIATION_REQUIRED','new source position cannot wash out an existing history gap')
  check(db("SELECT count(*) FROM revenue_cash_transactions WHERE booking_id='"+booking+"'")=='0','coverage audit never fabricates historical cash movements')
  rejected=False
  try:db("UPDATE revenue_cashflow_gaps SET resolved_at=now(),resolved_by='"+owner+"' WHERE booking_id='"+booking+"'")
  except RuntimeError:rejected=True
  check(rejected and db("SELECT resolved_at IS NULL FROM revenue_cashflow_gaps WHERE booking_id='"+booking+"'")=='t','gap resolution requires explicit nonempty review evidence')
  db("UPDATE payment_records SET event_version=NULL,last_event_id=NULL WHERE id='"+record+"'")
  db("UPDATE revenue_cashflow_gaps SET resolved_at=now(),resolved_by='"+owner+"',resolution_evidence='Synthetic review' WHERE booking_id='"+booking+"'")
  check(read()[0]==200,'reviewed old payment opens the hotel report')
  db("INSERT INTO revenue_event_receipts(id,kind,booking_id,event_hash,disposition,reason,payload) VALUES ('"+receipt+"','PAYMENT','"+booking+"','"+uuid.UUID(receipt).hex+"','APPLIED','SYNTHETIC','{}')")
  status,body=read()
  check(status==503 and body.get('code')=='REPORT_RECONCILIATION_REQUIRED','payment applied after the review closes the hotel report again')
 finally:
  db("DELETE FROM revenue_event_receipts WHERE id='"+receipt+"'; DELETE FROM revenue_cashflow_gaps WHERE booking_id='"+booking+"'; DELETE FROM payment_records WHERE id IN ('"+record+"','"+foreign_record+"')")
  h.sql('checkinn_hotel',"DELETE FROM hotels WHERE id='"+hotel+"' AND owner_id='"+owner+"'")
 print(json.dumps({'verified_cases':9,'synthetic_resources_cleaned':True}),flush=True)
if __name__=='__main__':
 try:main()
 except Exception as error:print(json.dumps({'result':'FAIL','error_type':type(error).__name__}),flush=True);raise SystemExit(1)
