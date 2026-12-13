CREATE TABLE IF NOT EXISTS hotel_legal_change_requests (
    id                          UUID         PRIMARY KEY,
    hotel_id                    UUID         NOT NULL REFERENCES hotels(id),
    owner_id                    UUID         NOT NULL,
    business_license_number     VARCHAR(50),
    tax_id                      VARCHAR(50),
    operation_license_number    VARCHAR(50),
    owner_identity_number       VARCHAR(50),
    business_license_file_path  VARCHAR(255),
    operation_license_file_path VARCHAR(255),
    owner_identity_front_path   VARCHAR(255),
    owner_identity_back_path    VARCHAR(255),
    status                      VARCHAR(20)  NOT NULL
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'SUPERSEDED')),
    reason                      VARCHAR(1000),
    base_revision               BIGINT       NOT NULL,
    created_at                  TIMESTAMPTZ  NOT NULL,
    decided_at                  TIMESTAMPTZ,
    decided_by                  UUID
);

CREATE INDEX IF NOT EXISTS hotel_legal_change_hotel_created
    ON hotel_legal_change_requests (hotel_id, created_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS hotel_legal_change_one_pending
    ON hotel_legal_change_requests (hotel_id) WHERE status = 'PENDING';
