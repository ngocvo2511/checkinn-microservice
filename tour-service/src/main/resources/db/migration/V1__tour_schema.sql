CREATE TABLE operator_profiles (
    operator_id uuid PRIMARY KEY,
    display_name varchar(120) NOT NULL CHECK (length(trim(display_name)) > 0),
    hotline varchar(30),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE tours (
    id uuid PRIMARY KEY,
    operator_id uuid NOT NULL,
    title varchar(200) NOT NULL CHECK (length(trim(title)) > 0),
    description varchar(5000),
    destination_city_id uuid NOT NULL,
    destination_city_name varchar(255) NOT NULL,
    duration_days integer NOT NULL CHECK (duration_days BETWEEN 1 AND 30),
    included_items varchar(2000),
    excluded_items varchar(2000),
    place_ids varchar(2000),
    image_urls varchar(4000),
    policy_code varchar(40) NOT NULL,
    policy_version integer NOT NULL,
    status varchar(20) NOT NULL CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','REJECTED')),
    rejection_reason varchar(1000),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0
);
CREATE INDEX tours_operator ON tours (operator_id);
CREATE INDEX tours_public ON tours (destination_city_id) WHERE status = 'APPROVED' AND active;
CREATE INDEX tours_pending ON tours (updated_at) WHERE status = 'PENDING_APPROVAL';

-- held and sold are guarded counters: every change is a conditional UPDATE, so capacity is never exceeded.
CREATE TABLE tour_departures (
    id uuid PRIMARY KEY,
    tour_id uuid NOT NULL REFERENCES tours (id),
    operator_id uuid NOT NULL,
    start_date date NOT NULL,
    cutoff_date date NOT NULL,
    price bigint NOT NULL CHECK (price > 0),
    capacity integer NOT NULL CHECK (capacity BETWEEN 1 AND 500),
    min_group_size integer NOT NULL,
    held integer NOT NULL DEFAULT 0 CHECK (held >= 0),
    sold integer NOT NULL DEFAULT 0 CHECK (sold >= 0),
    status varchar(20) NOT NULL CHECK (status IN ('OPEN','GUARANTEED','CANCELLED')),
    cancel_reason varchar(1000),
    cancelled_at timestamptz,
    finalized_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0,
    CHECK (min_group_size BETWEEN 1 AND capacity),
    CHECK (cutoff_date < start_date),
    CHECK (held + sold <= capacity)
);
CREATE INDEX tour_departures_tour ON tour_departures (tour_id, start_date);
CREATE INDEX tour_departures_cutoff ON tour_departures (cutoff_date) WHERE status = 'OPEN';

-- One row per order leg. The hold id is the hold_ref and, once confirmed, the leg_ref.
CREATE TABLE tour_holds (
    id uuid PRIMARY KEY,
    departure_id uuid NOT NULL REFERENCES tour_departures (id),
    order_leg_id uuid NOT NULL,
    owner_user_id uuid NOT NULL,
    slots integer NOT NULL CHECK (slots > 0),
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
CREATE INDEX tour_holds_departure ON tour_holds (departure_id, status);
CREATE INDEX tour_holds_expiry ON tour_holds (expires_at) WHERE status = 'HELD';
CREATE INDEX tour_holds_leg ON tour_holds (order_leg_id);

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
