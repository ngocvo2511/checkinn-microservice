-- Separate Flyway history from db/canonical: a database without pgvector must not stop hotel-service.
DO $$
DECLARE extension_schema text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector') THEN
        IF to_regnamespace('extensions') IS NULL THEN
            CREATE SCHEMA extensions;
        END IF;
        CREATE EXTENSION vector WITH SCHEMA extensions;
    END IF;
    SELECT n.nspname INTO extension_schema
    FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace WHERE e.extname = 'vector';
    PERFORM set_config('search_path', 'search, ' || quote_ident(extension_schema), true);
END $$;

-- No foreign key to public.hotels: the index is derived data and must never block a hotel change.
CREATE TABLE search.chunks (
    hotel_id      uuid          NOT NULL,
    source_type   varchar(16)   NOT NULL,
    source_id     uuid          NOT NULL,
    position      integer       NOT NULL,
    content       text          NOT NULL,
    content_hash  char(64)      NOT NULL,
    model_version varchar(100),
    embedding     vector(384),
    indexed_at    timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (hotel_id, source_type, source_id, position),
    CONSTRAINT chunks_source_type CHECK (source_type IN ('HOTEL','AMENITY','ROOM','POLICY','REVIEW','NEARBY')),
    CONSTRAINT chunks_position CHECK (position >= 0),
    -- Keyword search works on rows that have no vector yet.
    CONSTRAINT chunks_embedding_model CHECK ((embedding IS NULL) = (model_version IS NULL))
);

CREATE TABLE search.index_state (
    id            smallint      PRIMARY KEY DEFAULT 1,
    revision      bigint        NOT NULL DEFAULT 0,
    model_version varchar(100),
    completed_at  timestamptz,
    CONSTRAINT index_state_single_row CHECK (id = 1)
);
INSERT INTO search.index_state (id) VALUES (1);

CREATE TABLE search.index_runs (
    id            bigint        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind          varchar(16)   NOT NULL,
    status        varchar(16)   NOT NULL,
    started_at    timestamptz   NOT NULL DEFAULT now(),
    finished_at   timestamptz,
    hotels        integer       NOT NULL DEFAULT 0,
    chunks        integer       NOT NULL DEFAULT 0,
    embedded      integer       NOT NULL DEFAULT 0,
    removed       integer       NOT NULL DEFAULT 0,
    error_code    varchar(64),
    CONSTRAINT index_runs_kind CHECK (kind IN ('REFRESH','REBUILD')),
    CONSTRAINT index_runs_status CHECK (status IN ('RUNNING','SUCCEEDED','FAILED'))
);

DO $$
DECLARE extension_schema text;
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'checkinn_hotel_app') THEN
        GRANT USAGE ON SCHEMA search TO checkinn_hotel_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON search.chunks, search.index_runs TO checkinn_hotel_app;
        GRANT SELECT, UPDATE ON search.index_state TO checkinn_hotel_app;
        SELECT n.nspname INTO extension_schema
        FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace WHERE e.extname = 'vector';
        -- On a hosted database the extension schema can belong to another role; its owner then grants this once.
        IF has_schema_privilege(current_user, extension_schema, 'USAGE WITH GRANT OPTION') THEN
            EXECUTE format('GRANT USAGE ON SCHEMA %I TO checkinn_hotel_app', extension_schema);
        END IF;
    END IF;
END $$;
