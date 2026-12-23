import osmium,json,shapely.wkb as W,time
from collections import Counter
t0=time.time()
PBF=__import__('os').path.dirname(__import__('os').path.abspath(__file__))+'/../../docker/osrm-data/vietnam-latest.osm.pbf';S=__import__('os').path.dirname(__import__('os').path.abspath(__file__))+'/raw/'
K={'tourism':{'attraction','museum','viewpoint','theme_park','zoo','gallery','aquarium'},'historic':None,'amenity':{'restaurant','cafe','place_of_worship','marketplace','theatre'},'leisure':{'park','water_park','nature_reserve'},'natural':{'beach','cave_entrance','peak','waterfall'},'waterway':{'waterfall'}}
fab=osmium.geom.WKBFactory();out=[]
import sys;M=sys.argv[1]
F=osmium.filter.KeyFilter(*K)
FP=osmium.FileProcessor(PBF,osmium.osm.NODE) if M=='node' else osmium.FileProcessor(PBF).with_areas(F)
for o in FP.with_filter(osmium.filter.KeyFilter('name')).with_filter(F):
    t=o.tags;k=next((k for k in K if k in t and (K[k] is None or t[k] in K[k])),None)
    if not k:continue
    if M=='area' and o.is_node():continue
    if o.is_node():la,lo,id=o.location.lat,o.location.lon,f'node/{o.id}'
    elif o.is_area():
        try:g=W.loads(fab.create_multipolygon(o),hex=True).representative_point();la,lo=g.y,g.x
        except Exception:continue
        id=('way/' if o.from_way() else 'relation/')+str(o.orig_id())
    else:continue
    out.append({'osm':id,'name':t['name'],'name_en':t.get('name:en'),'name_vi':t.get('name:vi'),'kind':k+'='+t[k],'lat':round(la,6),'lon':round(lo,6),**{x:t.get(x) for x in('opening_hours','wikidata','wikipedia','website','phone','fee','cuisine','religion','addr:street','description')}})
json.dump(out,open(S+f'osm2_{M}.json','w'),ensure_ascii=False)
print(len(out),Counter(bool(x['wikidata']) for x in out),round(time.time()-t0),'s')
