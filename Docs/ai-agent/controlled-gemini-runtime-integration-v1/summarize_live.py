"""Export sanitized accounting/business evidence. Run after test-owned Agent stops.
Seals the SAME campaign journal after proving all attempts have known usage.
No credentials/raw model bodies are exported; no budget is reset.
"""
from collections import Counter
from datetime import datetime
import hashlib
import json
import os
from pathlib import Path
from urllib.parse import urlparse, parse_qs

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
LIVE = ROOT / '.local/evidence/batch-10b6b'


def instant(text): return datetime.fromisoformat(text.replace('Z', '+00:00')).timestamp()


if __name__ == '__main__':
    assert json.loads((ROOT / '.local/evidence/batch-10b6a/pids.json').read_text()) == {}, 'stop Agent/runtime first'
    journal = LIVE / 'campaign.journal'; lines = journal.read_text().splitlines()
    reserved = [line.split('|') for line in lines if line.startswith('RESERVED|')]
    usage = [line.split('|') for line in lines if line.startswith('USAGE|')]
    assert len(reserved) == len(usage) == 42
    assert [int(x[1]) for x in reserved] == [int(x[1]) for x in usage] == list(range(1, 43))
    at = [instant(x[2]) for x in reserved]
    proposals = Counter(); attempts = []
    for reservation, receipt in zip(reserved, usage):
        number = int(reservation[1]); raw = LIVE / f'campaign.journal.response-{number}.json'
        data = json.loads(raw.read_text(encoding='utf-8')); candidate = data['candidates'][0]
        assert candidate['finishReason'] == 'STOP'
        actual = data['usageMetadata']
        assert [int(x) for x in receipt[2:]] == [actual[k] for k in ('promptTokenCount', 'candidatesTokenCount', 'totalTokenCount')]
        names = [part['functionCall']['name'] for part in candidate['content']['parts'] if 'functionCall' in part]
        proposals.update(names)
        attempts.append({'attempt': number, 'reservedAtUtc': reservation[2], 'inputTokens': int(receipt[2]),
                         'outputTokens': int(receipt[3]), 'totalTokens': int(receipt[4]), 'finishReason': 'STOP',
                         'proposedTools': names, 'responseLatencyMillis': round((raw.stat().st_mtime - instant(reservation[2])) * 1000)})
    minimum = min(b-a for a, b in zip(at, at[1:]))
    rolling = max(sum(t-60 < other <= t for other in at) for t in at)
    elapsed = at[-1]-at[0] + attempts[-1]['responseLatencyMillis']/1000
    assert minimum >= 5 and rolling <= 11 and rolling * 17408 <= 200000 and elapsed < 3600
    if not any(line.startswith('STOP|') for line in lines):
        with journal.open('a') as output:
            output.write('STOP|42\n'); output.flush(); os.fsync(output.fileno())
    reads = [json.loads(line) for line in (LIVE / 'reads.jsonl').read_text().splitlines()]
    assert len(reads) == 21 and all(x['method'] == 'GET' for x in reads)
    availability = []
    for read in reads:
        if 'availability/check' in read['path']:
            args = parse_qs(urlparse(read['path']).query)
            availability.append({key: args[key][0] for key in ('checkIn', 'checkOut', 'quantity')})
    assert len(availability) == 2 and {x['checkIn'] for x in availability} == {'2026-12-02', '2026-12-05'}
    result = {
        'status': 'CLOSED_KNOWN_USAGE', 'attempts': len(reserved), 'remaining': 18,
        'firstDispatchUtc': reserved[0][2], 'lastDispatchUtc': reserved[-1][2], 'elapsedSeconds': elapsed,
        'inputTokens': sum(int(x[2]) for x in usage), 'outputTokens': sum(int(x[3]) for x in usage), 'totalTokens': sum(int(x[4]) for x in usage),
        'minimumSpacingSeconds': minimum, 'maximumRollingAttempts': rolling, 'maximumRollingTokenReservation': rolling * 17408,
        'maximumInputTokensPerCall': max(int(x[2]) for x in usage), 'maximumOutputTokensPerCall': max(int(x[3]) for x in usage),
        'maximumResponseLatencyMillis': max(x['responseLatencyMillis'] for x in attempts),
        'toolProposals': dict(proposals), 'totalToolProposals': sum(proposals.values()),
        'domainReadAttempts': len(reads), 'domainRead200': sum(x['status'] == 200 for x in reads),
        'domainReadCancelled': sum(x['status'] == -1 for x in reads), 'availabilityReads': availability,
        'resumePoints': [int(x.split('|')[1]) for x in lines if x.startswith('RESUMED|')],
        'ledgerSha256': hashlib.sha256(journal.read_bytes()).hexdigest(), 'perAttempt': attempts,
    }
    (HERE / 'live-accounting-v1.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    (HERE / 'actual-read-summary-v1.json').write_text(json.dumps({'reads': reads, 'availability': availability}, indent=2), encoding='utf-8')
    print(json.dumps({k: v for k, v in result.items() if k != 'perAttempt'}, indent=2))
