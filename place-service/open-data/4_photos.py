"""Collects Wikimedia Commons photo candidates: area scans first, then metadata only for files whose title names a place.

Resumable. Requests are sequential and wait for Retry-After, as Wikimedia asks of automated clients.
"""
import csv, json, math, os, time, urllib.error, urllib.parse, urllib.request
from collections import defaultdict
from match import nz, phrases, title_matches, type_matches, place_words, DINING, km, pos
D = os.path.dirname(os.path.abspath(__file__)); RAW = os.environ.get('OPEN_DATA_RAW', D + '/raw')
CSV = os.environ.get('OPEN_DATA_CSV', D + '/places_clean.csv')
API = 'https://commons.wikimedia.org/w/api.php?'
SCAN_M, MATCH_KM = 10000, .3

def call(**params):
    request = urllib.request.Request(API + urllib.parse.urlencode({'action': 'query', 'format': 'json', **params}),
                                     headers={'User-Agent': 'itinerary-research/0.1 (student project)'})
    for _ in range(8):
        try:
            with urllib.request.urlopen(request, timeout=30) as response: result = json.load(response)
            time.sleep(1.5); return result
        except urllib.error.HTTPError as e:
            if e.code not in (429, 503): raise
            time.sleep(int(e.headers.get('Retry-After') or 60) + 2)
    raise SystemExit('Commons keeps refusing; run again later to resume')

def load(name, default):
    path = f'{RAW}/{name}'
    return json.load(open(path)) if os.path.exists(path) else default
def save(name, value):
    with open(f'{RAW}/{name}.tmp', 'w') as f: json.dump(value, f, ensure_ascii=False)
    os.replace(f'{RAW}/{name}.tmp', f'{RAW}/{name}')

everything = list(csv.DictReader(open(CSV))); words = place_words(everything)
sights = sorted((p for p in everything if p['category'] not in DINING and int(p['priority']) >= 2), key=lambda p: -int(p['priority']))
state = load('scan.json', {'covered': [], 'found': {}}); covered = set(state['covered']); found = state['found']; n = 0
for p in sights:
    if p['source_ref'] in covered: continue
    hits = call(list='geosearch', gsprimary='all', gsnamespace=6, gsradius=SCAN_M, gslimit=500, gscoord=f"{p['latitude']}|{p['longitude']}")['query']['geosearch']
    reach = SCAN_M / 1000 if len(hits) < 500 else max(h['dist'] for h in hits) / 1000
    for s in sights:
        if s['source_ref'] in covered or (s is not p and km(pos(p), pos(s)) > reach - MATCH_KM): continue
        names = phrases(s, words)
        titles = [h['title'] for h in hits if km(pos(s), (h['lat'], h['lon'])) <= MATCH_KM and title_matches(h['title'], names) and type_matches(s['name'], h['title'])]
        if titles: found[s['source_ref']] = titles[:12]
        covered.add(s['source_ref'])
    n += 1
    save('scan.json', {'covered': sorted(covered), 'found': found})
    if n % 25 == 0: print('scans', n, 'covered', len(covered), '/', len(sights), 'matched', len(found), flush=True)
files = load('files.json', {})
wanted = {'File:' + urllib.parse.unquote(p['image_url'].split('FilePath/')[1]) for p in sights if p['image_url']} | {t for ts in found.values() for t in ts}
todo = sorted(t for t in wanted if nz(t) not in files)
for i in range(0, len(todo), 50):
    pages = call(titles='|'.join(todo[i:i+50]), prop='imageinfo', iiprop='url|extmetadata|mime|size', iiurlwidth=960,
                 iiextmetadatafilter='LicenseShortName|LicenseUrl|Artist')['query']['pages'].values()
    for x in pages:
        if x.get('imageinfo'):
            info = x['imageinfo'][0]
            files[nz(x['title'])] = dict(title=x['title'], thumb=info.get('thumburl'), page=info.get('descriptionurl'), mime=info['mime'],
                                         w=info['width'], h=info['height'], meta={k: v['value'] for k, v in info['extmetadata'].items()})
    save('files.json', files)
print('done: scans', n, 'matched places', len(found), 'files', len(files))
