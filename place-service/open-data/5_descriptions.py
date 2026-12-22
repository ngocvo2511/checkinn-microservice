"""Collects Wikipedia introductions (resumable): by Wikidata id first, then by exact title when the article's coordinates agree.

Run before 6_seed.py. Vietnamese is preferred, English is the fallback.
"""
import csv, json, os, re, time, urllib.error, urllib.parse, urllib.request
from match import DINING, GENERIC, km, nz, pos
D = os.path.dirname(os.path.abspath(__file__)); RAW = os.environ.get('OPEN_DATA_RAW', D + '/raw')
CSV = os.environ.get('OPEN_DATA_CSV', D + '/places_clean.csv')
# Reviewed by hand: same place under another name, and subjects that are not places.
SAME_PLACE = {'Thành Cổ Loa', 'Chùa Hương', 'Đền Bà Ấn (Thành phố Hồ Chí Minh)', 'Khối núi Ngọc Linh', 'Khu chứng tích Sơn Mỹ', 'Vịnh Bái Tử Long',
              'Thánh đường Mubarak', 'Nhà tù Phú Quốc', 'Văn miếu (Huế)', 'Chùa Từ Đàm', 'Công viên Rồng Hạ Long', 'Thành cổ Quảng Ngãi',
              'Biệt điện Trần Lệ Xuân', 'B-52 Victory Museum, Hanoi', 'Hang Lùng Khúy', 'Chùa Cổ Thạch', 'Thác Yang Bay', 'Trận Đồi Thịt Băm'}
NOT_PLACES = {'Đạo Cao Đài', 'Phật giáo Hòa Hảo'}
MAX_CHARS, MIN_CHARS, TITLE_MATCH_KM = 700, 60, 2

CACHE = RAW + '/wiki_cache.jsonl'
cache = dict(map(json.loads, open(CACHE))) if os.path.exists(CACHE) else {}

def call(host, **params):
    key = json.dumps([host, params], sort_keys=True)
    if key not in cache:
        cache[key] = fetch(host, params)
        with open(CACHE, 'a') as f: f.write(json.dumps([key, cache[key]], ensure_ascii=False) + '\n')
    return cache[key]

def fetch(host, params):
    request = urllib.request.Request(f'https://{host}/w/api.php?' + urllib.parse.urlencode({'action': 'query', 'format': 'json', 'formatversion': 2, **params}),
                                     headers={'User-Agent': 'itinerary-research/0.1 (student project)'})
    for _ in range(6):
        try:
            with urllib.request.urlopen(request, timeout=30) as response: result = json.load(response)
            time.sleep(1); return result
        except urllib.error.HTTPError as e:
            if e.code not in (429, 503): raise
            print(host, e.code, 'retry after', e.headers.get('Retry-After'), flush=True)
            time.sleep(int(e.headers.get('Retry-After') or 30) + 2)
    raise SystemExit(f'{host} keeps refusing; run again later')

def chunks(x, n): return (x[i:i+n] for i in range(0, len(x), n))

def shorten(text):
    text = re.sub(r'\(\s*[,;:]?\s*\)', '', text or ''); text = re.sub(r'\s+([,.;:])', r'\1', re.sub(r'\s+', ' ', text)).strip()
    if len(text) <= MAX_CHARS: return text
    cut = text[:MAX_CHARS]; end = max(cut.rfind('. '), cut.rfind('! '), cut.rfind('? '))
    return cut[:end + 1] if end > 200 else cut[:cut.rfind(' ')] + '…'

def articles(lang, titles):
    """Requested title -> page; follows normalisation and redirects."""
    out = {}
    for part in chunks(sorted(set(titles)), 20):
        q = call(f'{lang}.wikipedia.org', titles='|'.join(part), prop='extracts|coordinates|info|pageprops', exintro=1, explaintext=1,
                 exlimit=20, colimit=50, inprop='url', ppprop='disambiguation', redirects=1)['query']
        alias = {x['from']: x['to'] for key in ('normalized', 'redirects') for x in q.get(key, [])}
        pages = {p['title']: p for p in q['pages'] if not p.get('missing') and not p.get('invalid') and 'disambiguation' not in p.get('pageprops', {})}
        for t in part:
            to = t
            for _ in range(3): to = alias.get(to, to)
            if to in pages: out[t] = pages[to]
    return out

sights = [p for p in csv.DictReader(open(CSV)) if p['category'] not in DINING and int(p['priority']) >= 2]
links = {}
for part in chunks(sorted({p['wikidata_id'] for p in sights if re.fullmatch(r'Q\d+', p['wikidata_id'])}), 50):
    for q, e in call('www.wikidata.org', action='wbgetentities', ids='|'.join(part), props='sitelinks', sitefilter='viwiki|enwiki')['entities'].items():
        links[q] = {s[:2]: v['title'] for s, v in e.get('sitelinks', {}).items()}
result = {}
def store(p, lang, page, how):
    text = shorten(page.get('extract'))
    if len(text) >= MIN_CHARS: result[p['source_ref']] = dict(text=text, lang=lang, url=page['fullurl'], title=page['title'], how=how, at=page.get('coordinates'))
for lang in ('vi', 'en'):
    todo = [p for p in sights if p['source_ref'] not in result]
    pages = articles(lang, [links[p['wikidata_id']][lang] for p in todo if lang in links.get(p['wikidata_id'], {})])
    for p in todo:
        page = pages.get(links.get(p['wikidata_id'], {}).get(lang))
        if page: store(p, lang, page, 'wikidata')
    field = 'name' if lang == 'vi' else 'name_en'
    todo = [p for p in sights if p['source_ref'] not in result and len(nz(p[field])) >= 5 and '|' not in p[field]]
    pages = articles(lang, [p[field] for p in todo])
    for p in todo:
        page = pages.get(p[field]); c = (page or {}).get('coordinates')
        if c and km(pos(p), (c[0]['lat'], c[0]['lon'])) <= TITLE_MATCH_KM: store(p, lang, page, 'title')
def about_place(p, d):
    """Redirects and loose OSM tags can lead to a broader subject, e.g. a temple tagged with its religion."""
    limit = 60 if p['category'] == 'NATURE' else 10
    if d['title'] in NOT_PLACES or d['at'] and km(pos(p), (d['at'][0]['lat'], d['at'][0]['lon'])) > limit: return False
    if d['title'] in SAME_PLACE: return True
    known = set(nz(d['title'] + ' ' + d['text'][:200]).split())
    for name in (p['name'], p['name_en']):
        words = re.sub(GENERIC, '', nz(re.sub(r'\(.*?\)', '', name or ''))).split()
        if words and sum(w in known for w in words) / len(words) >= .7: return True
    return False
rejected = [(p['name'], result.pop(p['source_ref'])['title']) for p in sights if p['source_ref'] in result and not about_place(p, result[p['source_ref']])]
print('rejected', len(rejected), rejected)
result = {k: d for k, d in result.items() if '{\\' not in d['text']}
with open(RAW + '/descriptions.json', 'w') as f: json.dump(result, f, ensure_ascii=False)
from collections import Counter
print(len(result), '/', len(sights), Counter((d['lang'], d['how']) for d in result.values()))
