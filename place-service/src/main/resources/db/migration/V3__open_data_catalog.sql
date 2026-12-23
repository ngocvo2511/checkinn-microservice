-- Migration: Open-data catalog fields
-- place-service has no Flyway runner: apply manually, before db/seed/open_data_places.sql.

ALTER TABLE places
    ADD COLUMN IF NOT EXISTS source_ref VARCHAR(64),
    ADD COLUMN IF NOT EXISTS hidden BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS priority INTEGER,
    ADD COLUMN IF NOT EXISTS visit_minutes INTEGER,
    ADD COLUMN IF NOT EXISTS opening_hours TEXT,
    ADD COLUMN IF NOT EXISTS hours_source VARCHAR(30),
    ADD COLUMN IF NOT EXISTS description TEXT,
    ADD COLUMN IF NOT EXISTS description_lang VARCHAR(10),
    ADD COLUMN IF NOT EXISTS description_url TEXT;

ALTER TABLE place_photos
    ADD COLUMN IF NOT EXISTS author TEXT,
    ADD COLUMN IF NOT EXISTS license VARCHAR(100),
    ADD COLUMN IF NOT EXISTS license_url TEXT,
    ADD COLUMN IF NOT EXISTS source_url TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS idx_places_source_ref ON places (source_ref);

COMMENT ON COLUMN places.source_ref IS 'OpenStreetMap element (node/1, way/1, relation/1) or Wikidata id';
COMMENT ON COLUMN places.hidden IS 'Excluded from discovery; still resolvable by id for existing posts and trips';
COMMENT ON COLUMN places.priority IS '1-5 prominence used for ranking; not a user rating';
COMMENT ON COLUMN places.description IS 'Wikipedia excerpt, CC BY-SA 4.0; show it with a link to description_url';
COMMENT ON COLUMN places.hours_source IS 'OSM or CATEGORY_DEFAULT (assumed from the category, not verified)';
