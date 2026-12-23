-- Planned visit times are a display hint of a saved itinerary; they never take part in checkout.
ALTER TABLE trip_items ADD COLUMN planned_start time;
ALTER TABLE trip_items ADD COLUMN planned_end time;
ALTER TABLE trip_items ADD CONSTRAINT ck_trip_items_planned CHECK (
    (planned_start IS NULL AND planned_end IS NULL)
    OR (planned_start IS NOT NULL AND planned_end IS NOT NULL AND planned_end > planned_start AND item_type = 'PLACE'));

-- The client's request id makes saving an itinerary repeatable; the hash tells a repeat from a different request.
ALTER TABLE trips ADD COLUMN source_request_id uuid;
ALTER TABLE trips ADD COLUMN source_request_hash varchar(64);
ALTER TABLE trips ADD CONSTRAINT ck_trips_source_request CHECK ((source_request_id IS NULL) = (source_request_hash IS NULL));
CREATE UNIQUE INDEX uq_trips_owner_source_request ON trips (owner_user_id, source_request_id) WHERE source_request_id IS NOT NULL;
