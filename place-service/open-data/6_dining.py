"""Collects dining details from Wikivoyage listings and from each restaurant's own website. Resumable.

Websites: robots.txt is obeyed, one page per URL is read, and only a short excerpt plus the preview image's address are kept.
"""
import csv, html, io, ipaddress, json, os, re, socket, time, urllib.error, urllib.parse, urllib.request, urllib.robotparser
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from PIL import Image
from match import DINING, NOT_OWN_SITE, clean_url, excerpt
D = os.path.dirname(os.path.abspath(__file__)); RAW = os.environ.get('OPEN_DATA_RAW', D + '/raw')
CSV = os.environ.get('OPEN_DATA_CSV', D + '/places_clean.csv')
UA = 'itinerary-research/0.1 (student project)'
PARKED = re.compile(r'domain (is )?for sale|buy this domain|parked|hosting|coming soon|under construction|just another wordpress|404|not found|casino|nhà cái|cá cược|slot|bet\b|tên miền|wix\.com', re.I)

def public_host(url):
    parts = urllib.parse.urlsplit(url)
    if parts.scheme not in ('http', 'https') or not parts.hostname: return False
    try: return all(ipaddress.ip_address(a[4][0]).is_global for a in socket.getaddrinfo(parts.hostname, None))
    except (OSError, ValueError): return False
class PublicRedirects(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not public_host(newurl): raise urllib.error.URLError('redirect to a non-public address')
        return super().redirect_request(req, fp, code, msg, headers, newurl)
opener = urllib.request.build_opener(PublicRedirects)
def get(url, limit):
    if not public_host(url): raise urllib.error.URLError('not a public address')
    with opener.open(urllib.request.Request(url, headers={'User-Agent': UA}), timeout=8) as r:
        return r.read(limit), r.geturl(), r.headers

# --- Wikivoyage ---------------------------------------------------------------------------------------------------
def wikivoyage(**params):
    url = 'https://en.wikivoyage.org/w/api.php?' + urllib.parse.urlencode({'action': 'query', 'format': 'json', 'formatversion': 2, **params})
    for _ in range(6):
        try: body = json.loads(get(url, 20_000_000)[0]); time.sleep(1); return body
        except urllib.error.HTTPError as e:
            if e.code not in (429, 503): raise
            time.sleep(int(e.headers.get('Retry-After') or 30) + 2)
    raise SystemExit('Wikivoyage keeps refusing; run again later')
def vietnam_pages():
    seen, queue, pages = set(), ['Category:Vietnam'], set()
    while queue:
        cat = queue.pop()
        if cat in seen: continue
        seen.add(cat); more = {}
        while more is not None:
            r = wikivoyage(list='categorymembers', cmtitle=cat, cmlimit=500, cmnamespace='0|14', **more); more = r.get('continue')
            for m in r['query']['categorymembers']: (queue.append if m['ns'] == 14 else pages.add)(m['title'])
    return sorted(pages)
def templates(text):
    for m in re.finditer(r'\{\{\s*(eat|drink)\b', text, re.I):
        depth, i = 0, m.start()
        while i < len(text):
            if text.startswith('{{', i): depth += 1; i += 2
            elif text.startswith('}}', i):
                depth -= 1; i += 2
                if depth == 0: break
            else: i += 1
        yield m[1].lower(), text[m.end():i - 2]
def plain(t):
    t = re.sub(r'<!--.*?-->|<ref.*?</ref>', '', t, flags=re.S); t = re.sub(r'\{\{\s*VND\s*\|([^}|]*)[^}]*\}\}', r'\1 VND', t, flags=re.I)
    t = re.sub(r'\{\{[^{}]*\}\}', '', t); t = re.sub(r'\[\[(?:[^\]|]*\|)?([^\]]*)\]\]', r'\1', t); t = re.sub(r'\[https?://\S+\s*([^\]]*)\]', r'\1', t)
    return re.sub(r'\s+', ' ', html.unescape(re.sub(r"<[^>]+>|'{2,}", '', t))).strip()
def listings():
    path = RAW + '/wikivoyage.json'
    if os.path.exists(path): return json.load(open(path))
    out, pages = [], vietnam_pages()
    for i in range(0, len(pages), 40):
        for p in wikivoyage(prop='revisions', rvprop='content', rvslots='main', titles='|'.join(pages[i:i+40]))['query']['pages']:
            for kind, body in templates(p.get('revisions', [{}])[0].get('slots', {}).get('main', {}).get('content', '')):
                fields = {k.strip().lower(): v.strip() for k, _, v in (x.partition('=') for x in re.split(r'\|(?![^\[]*\]\])(?![^{]*\}\})', body)) if v.strip()}
                out.append(dict(kind=kind, page=p['title'], **{k: plain(fields.get(k, '')) for k in ('name', 'alt', 'lat', 'long', 'address', 'phone', 'hours', 'content', 'url', 'image', 'lastedit')}))
    json.dump(out, open(path, 'w'), ensure_ascii=False); print('wikivoyage pages', len(pages), 'listings', len(out), flush=True)
    return out

# --- Restaurant websites ------------------------------------------------------------------------------------------
def meta(page, *names):
    tags = [dict((k.lower(), html.unescape(a or b)) for k, a, b in re.findall(r'([\w:-]+)\s*=\s*(?:"([^"]*)"|\'([^\']*)\')', t)) for t in re.findall(r'<meta\b[^>]*>', page, re.I)]
    for n in names:
        for t in tags:
            if (t.get('property') or t.get('name') or '').lower() == n and t.get('content', '').strip(): return t['content'].strip()
def usable_image(url):
    if not url.startswith('https://') or re.search(r'logo|favicon|icon|placeholder|default|banner-?sale', url, re.I): return False
    body, _, headers = get(url, 6_000_000)
    if not headers.get('Content-Type', '').startswith('image/'): return False
    w, h = Image.open(io.BytesIO(body)).size
    return w >= 500 and h >= 300 and .6 <= w / h <= 2.6
def website(url):
    try:
        parts = urllib.parse.urlsplit(url); robots = urllib.robotparser.RobotFileParser()
        try: text = get(f'{parts.scheme}://{parts.netloc}/robots.txt', 200_000)[0].decode('utf8', 'ignore')
        except urllib.error.HTTPError as e:
            if e.code in (401, 403) or e.code >= 500: return dict(status='robots refused')
            text = ''
        robots.parse(text.splitlines())
        if not robots.can_fetch(UA, url): return dict(status='disallowed')
        time.sleep(max(1, min(int(robots.crawl_delay(UA) or 1), 10)))
        body, final, headers = get(url, 600_000)
        if NOT_OWN_SITE.search(urllib.parse.urlsplit(final).netloc): return dict(status='moved to a platform')
        charset = headers.get_content_charset() or 'utf8'; page = body.decode(charset if charset.isascii() else 'utf8', 'ignore')
        title = plain((re.search(r'<title[^>]*>(.*?)</title>', page, re.S | re.I) or ['', ''])[1])
        text = plain(meta(page, 'og:description', 'description', 'twitter:description') or '')
        if PARKED.search(title + ' ' + text): return dict(status='parked')
        out = dict(status='ok', url=final, title=title[:200], text=excerpt(text) if len(text) >= 40 else None, image=None)
        image = meta(page, 'og:image:secure_url', 'og:image', 'twitter:image')
        if image:
            image = urllib.parse.urljoin(final, image).replace('http://', 'https://', 1)
            image = urllib.parse.quote(image, safe=":/?&=%#+,;@!$'()*~[]")
            try:
                host = urllib.parse.urlsplit(image).netloc
                if (host != urllib.parse.urlsplit(final).netloc or robots.can_fetch(UA, image)) and usable_image(image): out['image'] = image
            except Exception: pass
        return out
    except Exception as e: return dict(status=type(e).__name__)
def websites(urls):
    path = RAW + '/websites.jsonl'; done = dict(map(json.loads, open(path))) if os.path.exists(path) else {}
    hosts = defaultdict(list)
    for u in urls:
        if u not in done: hosts[urllib.parse.urlsplit(u).netloc.lower()].append(u)
    with open(path, 'a') as f, ThreadPoolExecutor(8) as pool:
        for pairs in pool.map(lambda us: [(u, website(u)) for u in us], hosts.values()):
            for u, r in pairs: done[u] = r; f.write(json.dumps([u, r], ensure_ascii=False) + '\n')
            f.flush()
    return done

if __name__ == '__main__':
    socket.setdefaulttimeout(8)
    dining = [p for p in csv.DictReader(open(CSV)) if p['category'] in DINING]
    voyage = listings()
    urls = sorted({u for u in [clean_url(p['website']) for p in dining] + [clean_url(l['url']) for l in voyage] if u})
    result = websites(urls)
    print('urls', len(urls), Counter(result[u]['status'] for u in urls).most_common(), 'images', sum(bool(result[u].get('image')) for u in urls), 'texts', sum(bool(result[u].get('text')) for u in urls))
