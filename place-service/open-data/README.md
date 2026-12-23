# Open place catalog

Builds `src/main/resources/db/seed/open_data_places.sql` from OpenStreetMap, Wikidata and Wikimedia Commons.
Raw downloads (`raw/`) and `places_clean.csv` are not committed.

| Step | Script | Needs |
|---|---|---|
| 1 | `1_extract_osm.py node` and `1_extract_osm.py area` | `osmium`, `shapely`, `docker/osrm-data/vietnam-latest.osm.pbf` |
| 2 | `2_provinces.py` | same |
| 3 | `3_build.py` | `raw/wd.csv` (result of `wikidata.rq` on query.wikidata.org) and `raw/types.csv` (type labels) |
| 4 | `4_photos.py` | network; resumable, sequential, honours `Retry-After` |
| 5 | `5_descriptions.py` | network; resumable; Wikipedia introductions |
| 6 | `6_dining.py` | network, `Pillow`; resumable; Wikivoyage listings and restaurants' own websites |
| 7 | `7_seed.py` | outputs of the steps above |

`OPEN_DATA_RAW` and `OPEN_DATA_CSV` override the default input locations of steps 4 to 7.

## Applying

place-service has no Flyway runner, so the files are applied by hand, in this order:

1. `src/main/resources/db/migration/V3__open_data_catalog.sql`
2. `src/main/resources/db/migration/V4__place_theme.sql`
3. `src/main/resources/db/seed/open_data_places.sql`

All can be re-run. The seed hides `TRIPADVISOR_SCRAPED` places instead of deleting them, because posts and trips
reference places by id. Undo with `UPDATE places SET hidden = (data_source <> 'TRIPADVISOR_SCRAPED');`.
Nearby results are cached in Redis for up to 24 hours under `nearby:v4:*`; clear those keys after a re-seed.

## What is included

Sights need a photo or a description; those with neither are left out. Dining places need a photo,
a description, or at least a street, cuisine or real opening hours in OSM. In the last case `summary.py` writes a short
Vietnamese description from those tags alone. Only a photo or a sourced description raises the rank.

## What the values mean

- `priority` (1-5) comes from Wikimedia page counts and OSM tag completeness. It is not a user rating.
- `hours_source = CATEGORY_DEFAULT` means the hours are assumed from the category. Only `OSM` hours are real data.
- `hours_source = REVIEWED` means someone checked the hours against the source recorded in `hours_review.json`
  (`{"<source_ref>": {"hours": "Tu-Su 08:00-17:00", "source": "https://…", "checked": "2026-12-23"}}`); step 7 applies it.
- `theme` is the fine-grained type of a sight (`BEACH`, `MUSEUM`, `RELIGIOUS`, …). `category` stays coarse for the existing filters.
- `visit_minutes` is always a category default.

## Licences

Places: © OpenStreetMap contributors, ODbL 1.0; Wikidata, CC0. The UI must keep the OpenStreetMap notice, and a
redistributed copy of this dataset must stay under ODbL. Photos keep their own licence; author, licence and source are
stored on each `place_photos` row and shown under the photo. Descriptions are shortened Wikipedia introductions,
CC BY-SA 4.0, and must be shown with the link in `description_url`.

Dining descriptions come from Wikivoyage (CC BY-SA 4.0) or are excerpts of up to 300 characters from the restaurant's own
website. The remaining ones link to openstreetmap.org and are generated from OSM tags (ODbL 1.0). Website photos stay the property of the restaurant: only the address of its preview image is stored, always shown
with a link to the site. Remove a restaurant's row from `place_photos` if it asks.

`dining_review.json` holds the manual review of website content: OSM entries that are adverts rather than places to eat,
sites whose description is unusable, and preview images that are logos, promotions, stock pictures
or blocked from being embedded. Review new images
after each crawl; the script cannot tell them apart.
