"""Writes the idempotent seed SQL from places_clean.csv and the Wikimedia Commons photo candidates."""
import csv, hashlib, html, json, os, re, uuid
from collections import Counter, defaultdict
from urllib.parse import unquote
from urllib.parse import urlsplit
from match import DINING, clean_url, excerpt, km, language, nz, pos, readable, same_dining, site_is_about, type_matches
from summary import dining_summary
D = os.path.dirname(os.path.abspath(__file__)); RAW = os.environ.get('OPEN_DATA_RAW', D + '/raw')
CSV = os.environ.get('OPEN_DATA_CSV', D + '/places_clean.csv')
OUT = D + '/../src/main/resources/db/seed/open_data_places.sql'
NS = uuid.UUID('b7f0d2c4-55c1-4d0e-8d53-0b6f5a1f7e21')
CATEGORY = {'RESTAURANT': 'RESTAURANT', 'CAFE': 'CAFE', 'HISTORICAL': 'HISTORICAL', 'ENTERTAINMENT': 'ENTERTAINMENT'}
FAMOUS_BRIDGES = ('cau rong', 'cau song han', 'cau long bien', 'cau the huc', 'cau trang tien', 'cau truong tien', 'cau vang', 'cau hien luong', 'cau ngoi', 'cau thi nai', 'cau thuan phuoc', 'cau tran thi ly')
FAMOUS_TOWERS = ('bitexco', 'landmark 81', 'lotte')
JUNK = re.compile(r'^(dai truyen hinh|cua khau|da dieu|benh vien|truong|toa nha|chung cu|ga metro|tram)\b|\b(co ltd|cong ty)\b')

# Tagged in OSM with the Wikidata id of a namesake: the Linh Phuoc pagoda of Da Lat.
WRONG_WIKIDATA = {'way/503561771'}
# Phu Quoc itself: the island is a destination, not a stop on a trip there.
DESTINATIONS = {'Q146695'}

def q(v):
    return 'NULL' if v in (None, '') else str(v) if isinstance(v, (int, float)) else "'" + str(v).replace("'", "''") + "'"

def wanted(p):
    if p['source_ref'] in DESTINATIONS: return False
    k = nz(p['name'])
    if p['category'] in DINING: return True
    if int(p['priority']) < 2 or JUNK.search(k): return False
    if p['source'] != 'OSM' and p['category'] == 'LANDMARK':
        if re.search(r'^cau\b|bridge', k): return k.startswith(FAMOUS_BRIDGES)
        if re.search(r'tower|complex|plaza|center|centre|building|city|cao oc|landmark', k): return any(t in k for t in FAMOUS_TOWERS)
    return True

def photo(f):
    m = f['meta']; lic = m.get('LicenseShortName', '')
    if not re.match(r'CC|Public domain', lic) or f['mime'] not in ('image/jpeg', 'image/png') or f['w'] < 800 or not f['thumb']: return None
    author = re.sub(r'\s+', ' ', html.unescape(re.sub(r'<[^>]+>', '', m.get('Artist', '')))).strip()[:200] or 'Không rõ tác giả'
    return dict(url=f['thumb'].split('?')[0], author=author, lic=lic, lic_url=m.get('LicenseUrl', ''), page=f['page'], wide=f['w'] >= f['h'])

rows = [p for p in csv.DictReader(open(CSV)) if wanted(p)]
everything = list(csv.DictReader(open(CSV)))
dropped = [p['name'] for p in everything if p['category'] not in DINING and int(p['priority']) >= 3 and not wanted(p)]
by_name = defaultdict(list); unique = []; refs = set()
for p in rows:
    # A Wikidata item can carry several coordinates and so appear more than once.
    if p['source_ref'] in refs: continue
    refs.add(p['source_ref'])
    near = 3 if p['category'] not in DINING else .1
    if any(km(pos(p), pos(o)) < near for o in by_name[nz(p['name'])]): continue
    by_name[nz(p['name'])].append(p); unique.append(p)
street = {}
for f in ('osm2_node.json', 'osm2_area.json'):
    street.update({o['osm']: o['addr:street'] for o in json.load(open(f'{RAW}/{f}')) if o['addr:street']})
files = json.load(open(RAW + '/files.json')); found = json.load(open(RAW + '/scan.json'))['found']
about = json.load(open(RAW + '/descriptions.json'))

sites = dict(map(json.loads, open(RAW + '/websites.jsonl')))
def site_of(url):
    r = sites.get(clean_url(url), {})
    return r if r.get('status') == 'ok' else {}
def voyage_url(l): return 'https://en.wikivoyage.org/wiki/' + l['page'].replace(' ', '_')
def coordinates(l):
    try: at = float(l['lat']), float(l['long'])
    except ValueError: return None
    return at if 8 < at[0] < 23.5 and 102 < at[1] < 110 else None
dining_photo, voyage_of, added = {}, {}, 0
review = json.load(open(D + '/dining_review.json'))
unique = [p for p in unique if p['source_ref'] not in review['not_dining']]
cells = defaultdict(list)
for p in unique: cells[tuple(round(v * 50) for v in pos(p))].append(p)
def around(at, reach):
    c = [round(v * 50) for v in at]
    return sorted(((km(at, pos(p)), p) for i in range(-reach, reach + 1) for j in range(-reach, reach + 1) for p in cells[(c[0] + i, c[1] + j)]), key=lambda x: x[0])
for l in json.load(open(RAW + '/wikivoyage.json')):
    at = coordinates(l)
    if not at or not l['name'] or len(l['content']) < 40: continue
    near = around(at, 1)
    twin = next((p for d, p in near if d < .15 and p['category'] in DINING and (same_dining(p['name'], l['name']) or l['alt'] and same_dining(p['name'], l['alt']))), None)
    if twin: voyage_of.setdefault(twin['source_ref'], l); continue
    cafe = re.search(r'\b(cafe|café|coffee|tea house|cà phê)\b', l['name'] + ' ' + l['content'], re.I)
    host = near or around(at, 10)
    if l['kind'] == 'drink' and not cafe or not host: continue
    ref = 'voyage/' + hashlib.sha1(f"{l['page']}|{l['name']}".encode()).hexdigest()[:16]
    if ref in refs: continue
    cat = 'CAFE' if l['kind'] == 'drink' else 'RESTAURANT'
    p = dict(source_ref=ref, name=l['name'], name_en=l['name'], category=cat, province=host[0][1]['province'], latitude=at[0], longitude=at[1], priority=2,
             visit_minutes=60 if cat == 'CAFE' else 75, opening_hours='07:00-22:00' if cat == 'CAFE' else '10:00-22:00', hours_source='CATEGORY_DEFAULT',
             wikidata_id='', image_url='', website=l['url'], source='WIKIVOYAGE')
    refs.add(ref); unique.append(p); cells[tuple(round(v * 50) for v in at)].append(p); voyage_of[ref] = l; street[ref] = l['address'][:120]; added += 1
for p in unique:
    if p['category'] not in DINING: continue
    ref, site, l = p['source_ref'], site_of(p['website']), voyage_of.get(p['source_ref'])
    if not site and l: site = site_of(l['url'])
    if site and not site_is_about(p['name'], site): site = {}
    host = urlsplit(site['url']).netloc.removeprefix('www.') if site else ''
    if site.get('text') and (host in review['unusable_text_hosts'] or not readable(site['text'])): site = {**site, 'text': None}
    options = [dict(text=site['text'], lang=language(site['text']), url=site['url'])] if site.get('text') else []
    if l: options.insert(1 if options and options[0]['lang'] == 'vi' else 0, dict(text=excerpt(l['content'], 500), lang='en', url=voyage_url(l)))
    if options: about[ref] = options[0]
    if site.get('image') in review['unusable_photos']: site = {**site, 'image': None}
    if site.get('image'):
        dining_photo[ref] = dict(url=site['image'], author=host, lic='© ' + host, lic_url='', page=site['url'], wide=True)
    if options or site.get('image'): p['priority'] = min(5, int(p['priority']) + 1)

reviewed_hours = json.load(open(D + '/hours_review.json'))
for p in unique:
    if p['source_ref'] in reviewed_hours:
        p['opening_hours'], p['hours_source'] = reviewed_hours[p['source_ref']]['hours'], 'REVIEWED'

lines, plines, stats = [], [], Counter(); photos_n = bare = empty = summarised = 0
for p in unique:
    pid = uuid.uuid5(NS, p['source_ref']); shots = []
    if p['image_url'] and p['source_ref'] not in WRONG_WIKIDATA:
        f = files.get(nz('File:' + unquote(p['image_url'].split('FilePath/')[1])))
        if f and (x := photo(f)): shots.append(x)
    extra = [x for t in found.get(p['source_ref'], []) if type_matches(p['name'], t) and (f := files.get(nz(t))) and (x := photo(f))] if p['category'] not in DINING else []
    for x in sorted(extra, key=lambda x: not x['wide']):
        if len(shots) < 5 and all(x['url'] != s['url'] for s in shots): shots.append(x)
    if p['category'] not in DINING and not shots and p['source_ref'] not in about:
        bare += 1; continue
    if p['source_ref'] in dining_photo: shots = [dining_photo[p['source_ref']]]
    if p['category'] in DINING and p['source_ref'] not in about:
        text = dining_summary(p, street.get(p['source_ref']))
        if text: about[p['source_ref']] = dict(text=text, lang='vi', url='https://www.openstreetmap.org/' + p['source_ref']); summarised += 1
        elif not shots: empty += 1; continue
    cat = CATEGORY.get(p['category'], 'ATTRACTION'); dining = cat in DINING
    stats[('dining' if dining else 'sight', 'photo' if shots else 'none')] += 1; photos_n += len(shots)
    src = {'OSM': 'OSM', 'WIKIDATA': 'WIKIDATA', 'OSM+WIKIDATA': 'OSM_WIKIDATA', 'WIKIVOYAGE': 'WIKIVOYAGE'}[p['source']]
    address = ', '.join(x for x in (street.get(p['source_ref']), p['province']) if x)
    lines.append('(' + ','.join(map(q, (str(pid), p['source_ref'], src, p['name'][:255], cat, address, float(p['latitude']), float(p['longitude']),
        shots[0]['url'] if shots else None, p['province'], int(p['priority']), int(p['visit_minutes']), p['opening_hours'], p['hours_source'],
        None if dining else p['category'], *(about.get(p['source_ref'], {}).get(x) for x in ('text', 'lang', 'url'))))) + ')')
    for i, s in enumerate(shots):
        plines.append('(' + ','.join(map(q, (str(uuid.uuid5(pid, s['url'])), str(pid), s['url'], i, s['author'], s['lic'][:100], s['lic_url'], s['page']))) + ')')

def chunks(x, n=500): return (x[i:i+n] for i in range(0, len(x), n))
cols = 'id,source_ref,data_source,name,category,address,latitude,longitude,cover_image_url,province_name,priority,visit_minutes,opening_hours,hours_source,theme,description,description_lang,description_url'
upd = ','.join(f'{c}=EXCLUDED.{c}' for c in cols.split(',')[2:])
with open(OUT, 'w') as f:
    f.write('-- Generated by place-service/open-data/7_seed.py; do not edit by hand. Requires V4__place_theme.sql.\n'
            '-- Places: (c) OpenStreetMap contributors, ODbL 1.0, and Wikidata, CC0. Photos: Wikimedia Commons, credited per row.\n'
            '-- Descriptions: Wikipedia and Wikivoyage excerpts, CC BY-SA 4.0, or short excerpts of a restaurant website; linked per row.\n'
            '-- Descriptions linking to openstreetmap.org are generated from OSM tags, ODbL 1.0.\n'
            '-- Photos credited with (c) belong to that restaurant: its own preview image, linked and not copied.\n'
            "-- Undo the TripAdvisor switch with: UPDATE places SET hidden = (data_source <> 'TRIPADVISOR_SCRAPED');\n"
            'BEGIN;\n'
            '-- Places dropped from this version stay resolvable by id but leave discovery.\n'
            'UPDATE places SET hidden = TRUE WHERE source_ref IS NOT NULL;\n')
    for c in chunks(lines): f.write(f'INSERT INTO places ({cols}) VALUES\n' + ',\n'.join(c) + f'\nON CONFLICT (source_ref) DO UPDATE SET {upd},hidden=FALSE,updated_at=CURRENT_TIMESTAMP;\n')
    f.write("DELETE FROM place_photos USING places WHERE places.id = place_photos.place_id AND places.source_ref IS NOT NULL;\n")
    for c in chunks(plines): f.write('INSERT INTO place_photos (id,place_id,photo_url,display_order,author,license,license_url,source_url) VALUES\n' + ',\n'.join(c) + ';\n')
    f.write("UPDATE places SET hidden = TRUE WHERE data_source = 'TRIPADVISOR_SCRAPED';\nCOMMIT;\n")
print('places', len(lines), dict(stats), 'photos', photos_n, 'descriptions', sum(p['source_ref'] in about for p in unique), 'sights without photo and description left out', bare, 'bytes', os.path.getsize(OUT))
print('dining: summarised from OSM', summarised, 'left out without any detail', empty, 'website photos', len(dining_photo), 'wikivoyage matched', len(voyage_of) - added, 'added', added)
print('dropped:', len(dropped), dropped)
