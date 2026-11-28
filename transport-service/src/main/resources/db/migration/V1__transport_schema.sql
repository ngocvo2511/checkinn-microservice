CREATE TABLE operator_profiles (
    operator_id uuid PRIMARY KEY,
    display_name varchar(120) NOT NULL CHECK (length(trim(display_name)) > 0),
    hotline varchar(30),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE routes (
    id uuid PRIMARY KEY,
    operator_id uuid NOT NULL,
    origin_city_id uuid NOT NULL,
    origin_city_name varchar(255) NOT NULL,
    destination_city_id uuid NOT NULL,
    destination_city_name varchar(255) NOT NULL,
    description varchar(2000),
    status varchar(20) NOT NULL CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','REJECTED')),
    rejection_reason varchar(1000),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0,
    CHECK (origin_city_id <> destination_city_id)
);
CREATE INDEX routes_operator ON routes (operator_id);
CREATE INDEX routes_public ON routes (origin_city_id, destination_city_id) WHERE status = 'APPROVED' AND active;
CREATE INDEX routes_pending ON routes (updated_at) WHERE status = 'PENDING_APPROVAL';

CREATE TABLE vehicles (
    id uuid PRIMARY KEY,
    operator_id uuid NOT NULL,
    plate_label varchar(30) NOT NULL CHECK (length(trim(plate_label)) > 0),
    layout_code varchar(40) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0,
    UNIQUE (operator_id, plate_label)
);

CREATE TABLE departures (
    id uuid PRIMARY KEY,
    route_id uuid NOT NULL REFERENCES routes (id),
    vehicle_id uuid NOT NULL REFERENCES vehicles (id),
    operator_id uuid NOT NULL,
    layout_code varchar(40) NOT NULL,
    seat_capacity integer NOT NULL CHECK (seat_capacity > 0),
    departure_at timestamptz NOT NULL,
    arrival_at timestamptz NOT NULL,
    seat_price bigint NOT NULL CHECK (seat_price > 0),
    policy_code varchar(40) NOT NULL,
    policy_version integer NOT NULL,
    status varchar(20) NOT NULL CHECK (status IN ('SCHEDULED','CANCELLED')),
    cancel_reason varchar(1000),
    cancelled_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0,
    CHECK (arrival_at > departure_at)
);
CREATE INDEX departures_route_time ON departures (route_id, departure_at) WHERE status = 'SCHEDULED';
CREATE INDEX departures_vehicle_time ON departures (vehicle_id, departure_at) WHERE status = 'SCHEDULED';

-- One row per order leg. The hold id is the hold_ref and, once confirmed, the leg_ref.
CREATE TABLE seat_holds (
    id uuid PRIMARY KEY,
    departure_id uuid NOT NULL REFERENCES departures (id),
    order_leg_id uuid NOT NULL,
    owner_user_id uuid NOT NULL,
    seat_codes varchar(400) NOT NULL,
    seat_count integer NOT NULL CHECK (seat_count > 0),
    unit_price bigint NOT NULL,
    total_price bigint NOT NULL,
    policy_code varchar(40) NOT NULL,
    policy_version integer NOT NULL,
    status varchar(20) NOT NULL CHECK (status IN ('HELD','EXPIRED','RELEASED','CONFIRMED','CANCELLED')),
    expires_at timestamptz NOT NULL,
    confirmed_at timestamptz,
    cancelled_at timestamptz,
    cancel_initiator varchar(20) CHECK (cancel_initiator IN ('GUEST','COMPENSATION','PROVIDER')),
    refundable_amount bigint,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX seat_holds_departure ON seat_holds (departure_id, status);
CREATE INDEX seat_holds_expiry ON seat_holds (expires_at) WHERE status = 'HELD';
CREATE INDEX seat_holds_leg ON seat_holds (order_leg_id);

CREATE TABLE seat_allocations (
    id bigserial PRIMARY KEY,
    departure_id uuid NOT NULL REFERENCES departures (id),
    seat_code varchar(10) NOT NULL,
    hold_id uuid NOT NULL REFERENCES seat_holds (id),
    state varchar(10) NOT NULL CHECK (state IN ('HELD','SOLD','FREED')),
    expires_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((state = 'HELD') = (expires_at IS NOT NULL) OR state = 'FREED')
);
-- The database, not application checks, guarantees a seat is never held or sold twice.
CREATE UNIQUE INDEX seat_allocations_one_active
    ON seat_allocations (departure_id, seat_code) WHERE state IN ('HELD','SOLD');
CREATE INDEX seat_allocations_hold ON seat_allocations (hold_id);

CREATE TABLE command_receipts (
    command_id uuid PRIMARY KEY,
    operation varchar(20) NOT NULL,
    request_hash varchar(64) NOT NULL,
    response bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE event_outbox (
    id uuid PRIMARY KEY,
    exchange_name varchar(100) NOT NULL,
    routing_key varchar(100) NOT NULL,
    payload jsonb NOT NULL,
    state varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','DELIVERED')),
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_error varchar(40),
    created_at timestamptz NOT NULL DEFAULT now(),
    delivered_at timestamptz
);
CREATE INDEX event_outbox_pending ON event_outbox (next_attempt_at) WHERE state = 'PENDING';
