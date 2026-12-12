CREATE TABLE hotel_legal_change_requests (
    id uuid NOT NULL,
    hotel_id uuid NOT NULL,
    owner_id uuid NOT NULL,
    business_license_number varchar(50),
    tax_id varchar(50),
    operation_license_number varchar(50),
    owner_identity_number varchar(50),
    business_license_file_path varchar(255),
    operation_license_file_path varchar(255),
    owner_identity_front_path varchar(255),
    owner_identity_back_path varchar(255),
    status varchar(20) NOT NULL,
    reason varchar(1000),
    base_revision bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    decided_at timestamp(6) with time zone,
    decided_by uuid,
    PRIMARY KEY (id),
    FOREIGN KEY (hotel_id) REFERENCES hotels(id),
    CHECK (status IN ('PENDING','APPROVED','REJECTED','SUPERSEDED'))
);

CREATE INDEX hotel_legal_change_hotel_created ON hotel_legal_change_requests (hotel_id, created_at DESC);

CREATE UNIQUE INDEX hotel_legal_change_one_pending ON hotel_legal_change_requests (hotel_id) WHERE status = 'PENDING';
