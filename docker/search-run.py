"""Runs a file of queries through every text-search variant and writes the ranked hotels as JSON.

Run from the backend root:
    python -X utf8 docker/search-run.py docker/search-queries-dev.jsonl --out result.json [--repeat 2] [--param cityName=...]

- Input: one query per line, as plain text or as {"id", "query", "relevant": [hotel names or ids]}.
- Uses only the public API, one request at a time.
- With "relevant" labels it also prints MRR and nDCG@5 per variant.
- --repeat fails when a repeated run gives another order or score.
- search-queries-dev.jsonl is for tuning. Never tune on the queries of the final evaluation.
"""
import argparse
import json
import math
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

VARIANTS = {
    'KEYWORD': {'mode': 'KEYWORD'},
    'SEMANTIC': {'mode': 'SEMANTIC'},
    'HYBRID': {'mode': 'HYBRID', 'rerank': 'false'},
    'HYBRID_RERANK': {'mode': 'HYBRID', 'rerank': 'true'},
}


def read_queries(path):
    queries = []
    for number, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
        if not line.strip():
            continue
        row = json.loads(line) if line.lstrip().startswith('{') else {'query': line.strip()}
        queries.append({'id': row.get('id', f'q{number:02d}'), 'query': row['query'], 'relevant': row.get('relevant', [])})
    return queries


def fetch(base, params):
    for attempt in range(5):
        try:
            with urllib.request.urlopen(f'{base}/hotels/offers/page?{urllib.parse.urlencode(params)}', timeout=30) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            body = error.read().decode('utf-8', 'replace')
            if 'SEARCH_BUSY' not in body or attempt == 4:
                raise SystemExit(f'HTTP {error.code}: {body[:300]}')
            time.sleep(1)


def search(base, query, variant, extra):
    hotels, page, elapsed = [], 0, 0.0
    while True:
        started = time.perf_counter()
        result = fetch(base, {**extra, 'q': query, **VARIANTS[variant], 'size': 50, 'page': page})
        elapsed += time.perf_counter() - started
        hotels += [{'id': row['hotel']['id'], 'name': row['hotel']['name'], **row['match']} for row in result['content']]
        page += 1
        if page >= result['totalPages']:
            return {'search': result['search'], 'milliseconds': round(elapsed * 1000, 1), 'hotels': hotels}


def quality(hotels, relevant):
    hits = [hotel['name'] in relevant or hotel['id'] in relevant for hotel in hotels]
    reciprocal = next((1 / (i + 1) for i, hit in enumerate(hits) if hit), 0)
    gain = sum(1 / math.log2(i + 2) for i, hit in enumerate(hits[:5]) if hit)
    return reciprocal, gain / sum(1 / math.log2(i + 2) for i in range(min(5, len(relevant))))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('queries', type=Path)
    parser.add_argument('--out', type=Path)
    parser.add_argument('--url', default='http://localhost:8080/api/hotel')
    parser.add_argument('--repeat', type=int, default=1)
    parser.add_argument('--param', action='append', default=[], help='extra search filter, name=value')
    options = parser.parse_args()
    extra = dict(item.split('=', 1) for item in options.param)
    queries = read_queries(options.queries)

    results, index = [], set()
    for query in queries:
        runs = {}
        for variant in VARIANTS:
            runs[variant] = first = search(options.url, query['query'], variant, extra)
            index.add(first['search']['indexRevision'])
            for _ in range(options.repeat - 1):
                if search(options.url, query['query'], variant, extra)['hotels'] != first['hotels']:
                    raise SystemExit(f'{query["id"]} {variant}: a repeated run gave another result')
        results.append({**query, 'variants': runs})
    if len(index) > 1:
        raise SystemExit('The index changed during the run; run again for comparable results')

    if options.out:
        options.out.write_text(json.dumps(results, ensure_ascii=False, indent=1), encoding='utf-8')
    labelled = [result for result in results if result['relevant']]
    print(f'queries={len(results)} labelled={len(labelled)} indexRevision={index.pop() if index else None} '
          f'model={results[0]["variants"]["SEMANTIC"]["search"]["modelVersion"] if results else None}')
    print(f'{"variant":<14}{"MRR":>7}{"nDCG@5":>9}{"median ms":>11}')
    for variant in VARIANTS:
        times = sorted(result['variants'][variant]['milliseconds'] for result in results)
        scores = [quality(result['variants'][variant]['hotels'], result['relevant']) for result in labelled]
        columns = [sum(score[i] for score in scores) / len(scores) for i in range(2)] if scores else [float('nan')] * 2
        print(f'{variant:<14}{columns[0]:>7.3f}{columns[1]:>9.3f}{times[len(times) // 2]:>11.1f}')


if __name__ == '__main__':
    sys.exit(main())
