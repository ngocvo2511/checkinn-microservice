"""Export synthetic accounting only after stopping and sealing the owned Agent."""
from pathlib import Path
from datetime import datetime, timezone
import json
HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[2]
PRIVATE=ROOT/'.local/evidence/batch-10b8'
lines=(PRIVATE/'campaign.journal').read_text().splitlines()
assert lines[0]=='OPEN|40|16384|1024|3600'
reserved=[x.split('|') for x in lines if x.startswith('RESERVED|')]
usage=[x.split('|') for x in lines if x.startswith('USAGE|')]
assert lines[-1]=='STOP|'+str(len(reserved))
assert len(reserved)==len(usage)<=40
assert [int(x[1]) for x in reserved]==list(range(1,len(reserved)+1))
assert [int(x[1]) for x in usage]==list(range(1,len(usage)+1))
for row in usage:
 meta=json.loads((PRIVATE/('campaign.journal.response-'+row[1]+'.json')).read_text())['usageMetadata']
 assert (meta['promptTokenCount'],meta.get('candidatesTokenCount',0),meta['totalTokenCount'])==tuple(map(int,row[2:]))
times=[datetime.fromisoformat(x[2].replace('Z','+00:00')) for x in reserved]
spacing=min((b-a).total_seconds() for a,b in zip(times,times[1:]))
rolling=max(sum(0<=(at-prev).total_seconds()<60 for prev in times) for at in times)
last_receipt=max((p.stat().st_mtime for p in PRIVATE.glob('campaign.journal.response-*.json')))
elapsed=last_receipt-times[0].timestamp()
assert spacing>=5 and rolling<=11 and rolling*17408<=200000 and elapsed<3600
reads=[json.loads(x) for x in (PRIVATE/'reads.jsonl').read_text().splitlines()]
starts=[json.loads(x) for x in (PRIVATE/'read-starts.jsonl').read_text().splitlines()]
assert len(reads)==len(starts) and all(x['method']=='GET' and x['status']==200 for x in reads)
summary={'attempts':len(reserved),'maximum':40,'remainingUnused':40-len(reserved),'receiptsReconciled':len(usage),'inputTokens':sum(int(x[2]) for x in usage),'outputTokens':sum(int(x[3]) for x in usage),'totalTokens':sum(int(x[4]) for x in usage),'minSpacingSeconds':spacing,'maxRollingCalls60s':rolling,'maxRollingReservationTokens':rolling*17408,'maxInputTokens':max(int(x[2]) for x in usage),'maxOutputTokens':max(int(x[3]) for x in usage),'firstDispatchUTC':times[0].isoformat(),'lastDispatchUTC':times[-1].isoformat(),'lastReceiptUTC':datetime.fromtimestamp(last_receipt,timezone.utc).isoformat(),'aggregateSecondsToLastReceipt':round(elapsed,3),'sealedAtUTC':datetime.fromtimestamp((PRIVATE/'campaign.journal').stat().st_mtime,timezone.utc).isoformat(),'aggregateSecondsToSeal':round((PRIVATE/'campaign.journal').stat().st_mtime-times[0].timestamp(),3),'closure':'CLOSED_KNOWN_USAGE','terminal':lines[-1],'providerRetry':0,'fallback':False,'unknownUsage':0,'model':'gemini-3.5-flash-lite'}
(HERE/'live-accounting-v1.json').write_text(json.dumps(summary,indent=2))
(HERE/'actual-read-summary-v1.json').write_text(json.dumps({'boundary':'Production Agent GET-only transparent recorder -> actual Gateway -> actual hotel-service / isolated synthetic PostgreSQL','attempts':len(reads),'success200':len(reads),'methods':['GET'],'reads':reads},indent=2))
print(json.dumps(summary,indent=2));print('actual domain GETs:',len(reads))
