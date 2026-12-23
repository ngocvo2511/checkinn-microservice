"""Gộp OSM + Wikidata thành danh mục địa điểm; giờ/thời lượng thiếu được suy theo loại và gắn cờ nguồn."""
import json,csv,re,os,math,unicodedata
from collections import Counter,defaultdict
from shapely import wkt,Point,STRtree
D=os.path.dirname(os.path.abspath(__file__))+'/'
nz=lambda s:re.sub(r'[^a-z0-9]+',' ',''.join(c for c in unicodedata.normalize('NFD',(s or '').lower().replace('đ','d')) if not unicodedata.combining(c))).strip()
def hv(a,b,c,d):
    r=math.radians;x=math.sin(r(c-a)/2)**2+math.cos(r(a))*math.cos(r(c))*math.sin(r(d-b)/2)**2
    return 12742*math.asin(math.sqrt(x))
# loại -> (phút tham quan, giờ mặc định)
C={'MUSEUM':(90,'08:00-17:00'),'HISTORICAL':(60,'07:30-17:30'),'RELIGIOUS':(45,'06:00-18:00'),'BEACH':(120,'05:00-19:00'),'NATURE':(120,'07:00-17:30'),'VIEWPOINT':(45,'05:30-19:00'),'PARK':(60,'05:00-22:00'),'LANDMARK':(45,'00:00-24:00'),'MARKET':(60,'06:00-18:00'),'ENTERTAINMENT':(180,'08:30-21:00'),'ATTRACTION':(60,'08:00-17:30'),'RESTAURANT':(75,'10:00-22:00'),'CAFE':(60,'07:00-22:00')}
def cat_osm(k,n):
    v=k.split('=')[1];m=nz(n)
    if re.match(r'(chua|den|nha tho|thien vien|tinh xa|dinh (?!\d)|mieu|to dinh|giao xu)\b',m):return 'RELIGIOUS'
    if v=='marketplace' or re.match(r'cho\b',m):return 'MARKET'
    return {'museum':'MUSEUM','gallery':'MUSEUM','viewpoint':'VIEWPOINT','theme_park':'ENTERTAINMENT','water_park':'ENTERTAINMENT','zoo':'ENTERTAINMENT','aquarium':'ENTERTAINMENT','theatre':'ENTERTAINMENT','place_of_worship':'RELIGIOUS','park':'PARK','nature_reserve':'NATURE','beach':'BEACH','cave_entrance':'NATURE','peak':'NATURE','waterfall':'NATURE','restaurant':'RESTAURANT','cafe':'CAFE','attraction':'ATTRACTION'}.get(v,'HISTORICAL')
TY=[('MUSEUM',r'\bmuseum'),('RELIGIOUS',r'buddhist temple|^temple$|hindu temple|cham tower|pagoda|church building|cathedral|basilica|mosque|chinese temple|monastery|temple of confucius|new religious|structure of worship'),('BEACH',r'^beach$'),('MARKET',r'^market$|marketplace'),('ENTERTAINMENT',r'amusement park|theme park|^zoo$|opera house|theatre building|gondola lift'),('HISTORICAL',r'ruins|archaeological site|citadel|historic site|^palace$|presidential palace|prison$|tomb|mausoleum|ancient city|fortress|^fort$|communal house|architectural ensemble|tunnel network|world heritage|memorial|monument|villa|^gate$|guild house'),('NATURE',r'national park|nature reserve|waterfall|\bcave\b|^bay$|mountain pass|biosphere|volcano|botanical|archipelago|island group'),('PARK',r'^park$|urban park|exhibition park'),('LANDMARK',r'^square$|bridge$|^lake$|lighthouse|flagpole|^tower$|post office|tourist destination|waterfront|tourist attraction|skyscraper'),('NATURE',r'^(mountain|island|hill|summit|islet)$')]
BAD=re.compile(r'commune|ward of|district|province|railway|hydro|power|dam$|school|universit|hospital|airport|station|battle|massacre|siege|military|diocese|border|interchange|stadium|organi[sz]ation|hotel|proposed|province|overpass|roundabout',re.I)
lab={r['t'].rsplit('/',1)[-1]:r['l'] for r in csv.DictReader(open(D+'raw/types.csv'))}
wd=[]
for r in csv.DictReader(open(D+'raw/wd.csv')):
    ls=[lab.get(t.rsplit('/',1)[-1],'') for t in r['types'].split(',') if t]
    c=next((c for c,p in TY if any(re.search(p,l,re.I) for l in ls)),None)
    if not c or any(BAD.search(l) for l in ls):continue
    s=int(r['s']);plain=any(l in('mountain','island','hill','summit','islet','mountain pass','archipelago','island group') for l in ls)
    if plain and s<8 or any('bridge' in l for l in ls) and s<3 or 'skyscraper' in ls and s<6:continue
    x,y=map(float,re.findall(r'-?\d+\.?\d*(?:E-?\d+)?',r['c']));n=r['nvi'] or r['nen']
    if n:wd.append(dict(q=r['i'].rsplit('/',1)[-1],name=n,en=r['nen'],lat=y,lon=x,s=s,img=r['img'],cat=c))
osm=json.load(open(D+'raw/osm2_node.json'))+json.load(open(D+'raw/osm2_area.json'))
GEN=re.compile(r'^(nha hang|quan an|quan|cafe|ca phe|coffee|cho|chua|den|dinh|mieu|nha tho|cong vien|bien|bai bien|viewpoint|view|cave|waterfall|thac|hang|restaurant|bao tang|tuong dai|bia|san choi|com|pho|quan com|toilet|nghia trang.*|nha van hoa.*|tru so.*|cong an.*|ubnd.*|cua hang.*|khu pho.*|bai do xe.*)$')
SKIP={'historic=boundary_stone','historic=yes','historic=wreck','historic=aircraft','historic=milestone','historic=wayside_shrine','historic=district','historic=tank','historic=cannon','historic=vehicle'}
rows=[]
for o in osm:
    n=(o['name_vi'] or o['name']).strip();k=nz(n)
    if o['kind'] in SKIP or len(k)<4 or GEN.match(k):continue
    c=cat_osm(o['kind'],n);food=c in('RESTAURANT','CAFE')
    sig=sum(bool(o[x]) for x in('website','opening_hours','phone','cuisine')) if food else sum(bool(o[x]) for x in('wikidata','wikipedia','website','opening_hours','fee','description','name_en'))
    rows.append(dict(name=n,name_en=o['name_en'],cat=c,lat=o['lat'],lon=o['lon'],osm=o['osm'],kind=o['kind'],q=o['wikidata'],s=0,img='',hours=o['opening_hours'],sig=sig,website=o['website'],phone=o['phone'],cuisine=o['cuisine'],key=k,src='OSM'))
grid=defaultdict(list)
for r in rows:grid[(round(r['lat']*20),round(r['lon']*20))].append(r)
byq=defaultdict(list)
for r in rows:
    if r['q']:byq[r['q']].append(r)
dist=[];added=0
for w in wd:
    ks={nz(w['name']),nz(w['en'])}-{''};hit=byq.get(w['q'],[])
    if not hit:
        R=5 if w['cat']in('NATURE','BEACH') else 1.5;g=(round(w['lat']*20),round(w['lon']*20));cand=[]
        for i in(-1,0,1):
            for j in(-1,0,1):
                for r in grid[(g[0]+i,g[1]+j)]:
                    if r['cat'] not in('RESTAURANT','CAFE') and ({r['key'],nz(r['name_en'])}&ks):
                        d=hv(w['lat'],w['lon'],r['lat'],r['lon'])
                        if d<R:cand.append((d,r))
        if cand:d,b=min(cand,key=lambda x:x[0]);hit=[b];dist.append(d)
    if hit:
        for r in hit[:1]:r.update(q=w['q'],s=max(r['s'],w['s']),img=w['img'],src='OSM+WIKIDATA',cat=w['cat'] if r['cat'] in('ATTRACTION','HISTORICAL') else r['cat'])
    else:
        added+=1;rows.append(dict(name=w['name'],name_en=w['en'],cat=w['cat'],lat=w['lat'],lon=w['lon'],osm='',kind='',q=w['q'],s=w['s'],img=w['img'],hours=None,sig=1,website=None,phone=None,cuisine=None,key=nz(w['name']),src='WIKIDATA'))
def keep(r):
    if r['cat'] in('RESTAURANT','CAFE'):return r['sig']>=1
    k=r['kind']
    if r['s']:return True
    if k in('tourism=attraction','tourism=museum','tourism=theme_park','tourism=zoo','tourism=aquarium','leisure=water_park','leisure=nature_reserve','waterway=waterfall','natural=waterfall','natural=beach'):return True
    if k=='natural=peak':return False
    return r['sig']>=(1 if k.startswith(('tourism','historic','natural')) else 2)
rows=[r for r in rows if keep(r)]
G={n:wkt.loads(w) for n,w in json.load(open(D+'raw/provinces.json')).items()};N=list(G);T=STRtree([G[n] for n in N])
KH=(11.3,12.95,108.4,109.6);out=[];drop=0
for r in rows:
    i=T.query(Point(r['lon'],r['lat']),predicate='within')
    if len(i):r['prov']=N[i[0]]
    elif KH[0]<r['lat']<KH[1] and KH[2]<r['lon']<KH[3]:r['prov']='Khánh Hòa'
    else:
        j=T.nearest(Point(r['lon'],r['lat']));
        if T.geometries[j].distance(Point(r['lon'],r['lat']))<.03 and r['src']!='OSM':r['prov']=N[j]
        else:drop+=1;continue
    out.append(r)
def prio(r):
    if r['cat'] in('RESTAURANT','CAFE'):return min(4,1+r['sig'])
    s=r['s'];b=5 if s>=12 else 4 if s>=5 else 3 if s>=1 else 1
    return min(5,max(b,1+(r['kind'].startswith('tourism')and r['sig']>0)+(r['sig']>=2)+(r['sig']>=4)))
for r in out:r['prio']=prio(r)
out.sort(key=lambda r:(-r['prio'],-r['s'],-r['sig'],r['name']));final=[];g=defaultdict(list);dup=0
for r in out:
    a=(round(r['lat']*100),round(r['lon']*100));food=r['cat'] in('RESTAURANT','CAFE');bad=False
    for i in(-1,0,1):
        for j in(-1,0,1):
            for q in g[(a[0]+i,a[1]+j)]:
                if (q['cat'] in('RESTAURANT','CAFE'))!=food:continue
                d=hv(r['lat'],r['lon'],q['lat'],q['lon']);same=r['key']==q['key'] or bool(nz(r['name_en']) and nz(r['name_en'])==nz(q['name_en']))
                if same and d<(.1 if food else .8) or not food and d<.12 and (r['key'] in q['key'] or q['key'] in r['key']):bad=True
    if bad:dup+=1;continue
    g[a].append(r);final.append(r)
with open(D+'places_clean.csv','w',newline='') as f:
    w=csv.writer(f);w.writerow('source_ref,name,name_en,category,province,latitude,longitude,priority,visit_minutes,duration_source,opening_hours,hours_source,wikidata_id,wikipedia_langs,image_url,website,phone,cuisine,source'.split(','))
    for r in final:w.writerow([r['osm'] or r['q'],r['name'],r['name_en'] or '',r['cat'],r['prov'],r['lat'],r['lon'],r['prio'],C[r['cat']][0],'CATEGORY_DEFAULT',r['hours'] or C[r['cat']][1],'OSM' if r['hours'] else 'CATEGORY_DEFAULT',r['q'] or '',r['s'],r['img'],r['website'] or '',r['phone'] or '',r['cuisine'] or '',r['src']])
F=lambda r:r['cat'] in('RESTAURANT','CAFE')
print('wikidata điểm phù hợp',len(wd),'| khớp tên',len(dist),'trung vị km',round(sorted(dist)[len(dist)//2],2),'| thêm mới',added,'| ngoài VN bỏ',drop,'| trùng bỏ',dup)
print('TỔNG',len(final),'tham quan',sum(not F(r) for r in final),'ăn uống',sum(map(F,final)),Counter(r['cat'] for r in final))
print('giờ thật: tham quan',sum(bool(r['hours']) for r in final if not F(r)),'ăn uống',sum(bool(r['hours']) for r in final if F(r)),'| ưu tiên TQ',sorted(Counter(r['prio'] for r in final if not F(r)).items()),'| ảnh',sum(bool(r['img']) for r in final))
