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

NOT_OWN_SITE = re.compile(r'facebook|instagram|fb\.|tripadvisor|google|goo\.gl|foody|zalo|shopeefood|grab\.|pasgo|booking\.com|agoda|youtube|tiktok|linktr|foursquare', re.I)
def clean_url(raw):
    u = (raw or '').split(';')[0].strip(); u = u if re.match(r'https?://', u) else 'http://' + u if u else ''
    return '' if not u or NOT_OWN_SITE.search(u) else u
def excerpt(text, limit=300):
    text = re.sub(r'\s+', ' ', text).strip()
    if len(text) <= limit: return text
    cut = text[:limit]; end = cut.rfind('. ')
    return cut[:end + 1] if end > 120 else cut[:cut.rfind(' ')] + '…'
def language(text): return 'vi' if len(re.findall(r'[ăâđêôơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]', text.lower())) >= 3 else 'en'

def same_dining(a, b):
    """Name comparison for two dining records already known to be close together."""
    x, y = nz(a), nz(b)
    if min(len(x), len(y)) < 4: return x == y
    if f' {x} ' in f' {y} ' or f' {y} ' in f' {x} ': return True
    common = {'restaurant', 'cafe', 'coffee', 'nha', 'hang', 'quan', 'the', 'bar', 'and'}
    s, t = set(x.split()) - common, set(y.split()) - common
    return bool(s and t) and len(s & t) / len(s | t) >= .6

def site_is_about(name, site):
    """Domains change hands, so the page has to mention the venue before anything is taken from it."""
    skip = {'restaurant', 'cafe', 'coffee', 'nha', 'hang', 'quan', 'the', 'bar', 'and', 'ca', 'phe', 'am', 'thuc', 'food', 'house', 'an', 'com', 'pho'}
    host = nz(re.sub(r'^https?://(www\.)?|/.*$', '', site['url']))
    words = [w for w in nz(name).split() if w not in skip and len(w) > 1]
    text = set(nz(f"{site['title']} {site.get('text') or ''}").split())
    if not words: return nz(name).replace(' ', '') in host.replace(' ', '')
    return sum(w in text or len(w) > 2 and w in host.replace(' ', '') for w in words) / len(words) >= .6
def readable(text):
    """Rejects keyword lists and languages the site does not offer."""
    if re.search(r'[\u0400-\u04ff\u0e00-\u0e7f\u3040-\u30ff\u4e00-\u9fff\uac00-\ud7af]', text): return False
    parts = text.count(',') + text.count('|') + text.count(';')
    return len(text.split()) / (parts + 1) >= 4 and not text.startswith(('...', '[', '{'))
