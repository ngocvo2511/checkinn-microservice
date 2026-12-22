import math, re, unicodedata
DINING = ('RESTAURANT', 'CAFE')
GENERIC = r'^(chua|den|dinh|nha tho|chinh toa|bao tang|cau|ho|cho|nui|thac|bai bien|bai tam|bai|bien|hon|dao|dong|hang|cong vien|vuon quoc gia|khu du lich|khu di tich|lang|thap|quang truong|nha hat|thien vien|dinh thu|pho|vinh|deo|mui)\s+'

def nz(s):
    s = unicodedata.normalize('NFD', (s or '').lower().replace('đ', 'd'))
    return re.sub(r'[^a-z0-9]+', ' ', ''.join(c for c in s if not unicodedata.combining(c))).strip()
def km(a, b):
    la, lo, lb, lp = map(math.radians, (*a, *b))
    return 12742 * math.asin(math.sqrt(math.sin((lb-la)/2)**2 + math.cos(la)*math.cos(lb)*math.sin((lp-lo)/2)**2))
def pos(p): return float(p['latitude']), float(p['longitude'])
def place_words(places):
    return {nz(p['province']) for p in places} | {'viet nam', 'vietnam', 'hoi an', 'da lat', 'dalat', 'nha trang', 'saigon', 'sai gon', 'hanoi', 'hue', 'danang'}
def phrases(p, too_broad):
    """Names specific enough that a photo title containing one shows this place, not just its city."""
    out = set()
    for n in (p['name'], p['name_en']):
        full = nz(re.sub(r'\(.*?\)', '', n or '')); core = re.sub(GENERIC, '', full)
        if len(core) >= 5 and core not in too_broad: out.add(core)
        elif len(full) >= 8 and full != core: out.add(full)
    return out
def title_matches(title, names):
    t = f' {nz(title)} '
    return any(f' {n} ' in t for n in names) and not re.search(r'\b(map|logo|plan|ban do|so do)\b', t)
# These are usually named after their town, so the town name alone in a title proves nothing.
TOWN_NAMED = {'cho': 'cho|market', 'nha tho': 'nha tho|church|cathedral', 'bien': 'bien|bai|beach', 'bai bien': 'bien|bai|beach', 'bai tam': 'bien|bai|beach'}
def type_matches(name, title):
    k = nz(name)
    return all(re.search(rf'\b({words})\b', nz(title)) for prefix, words in TOWN_NAMED.items() if k.startswith(prefix + ' '))
