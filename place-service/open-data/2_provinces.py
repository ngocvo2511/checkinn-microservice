import osmium,json,os,re,shapely,shapely.wkb as W
D=os.path.dirname(os.path.abspath(__file__));PBF=D+'/../../docker/osrm-data/vietnam-latest.osm.pbf'
fab=osmium.geom.WKBFactory();F=osmium.filter.TagFilter(('admin_level','4'));out={}
for o in osmium.FileProcessor(PBF).with_areas(F).with_filter(F):
    if o.is_area() and o.tags.get('boundary')=='administrative' and 'name' in o.tags:
        g=shapely.simplify(W.loads(fab.create_multipolygon(o),hex=True),.001);out[re.sub('^(Tỉnh|Thành phố) ','',o.tags['name'])]=g.wkt
json.dump(out,open(D+'/raw/provinces.json','w'),ensure_ascii=False);print(len(out))
