-- Migration: Fine-grained theme of a sight
-- place-service has no Flyway runner: apply manually after V3 and before db/seed/open_data_places.sql.

ALTER TABLE places ADD COLUMN IF NOT EXISTS theme VARCHAR(30);

COMMENT ON COLUMN places.theme IS 'Sight theme (MUSEUM, BEACH, NATURE, ...); NULL for dining places and places outside the open catalog';
COMMENT ON COLUMN places.hours_source IS 'OSM, REVIEWED (checked by hand, see open-data/hours_review.json) or CATEGORY_DEFAULT (assumed, not verified)';
