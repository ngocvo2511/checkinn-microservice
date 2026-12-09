-- Money is whole VND in bigint. Lock order in every mutation: orders -> order_legs -> order_payments/allocations/refunds.

CREATE TABLE trips (
    id              uuid PRIMARY KEY,
    owner_user_id   uuid         NOT NULL,
    title           varchar(200) NOT NULL,
    destination     varchar(200) NOT NULL,
    start_date      date         NOT NULL,
    end_date        date         NOT NULL,
    version         bigint       NOT NULL DEFAULT 0,
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL,
    CONSTRAINT ck_trips_dates CHECK (end_date >= start_date)
);
CREATE INDEX ix_trips_owner ON trips (owner_user_id, start_date DESC);

CREATE TABLE trip_days (
    id          uuid PRIMARY KEY,
    trip_id     uuid    NOT NULL REFERENCES trips (id) ON DELETE CASCADE,
    day_index   integer NOT NULL,
    day_date    date    NOT NULL,
    version     bigint  NOT NULL DEFAULT 0,
    CONSTRAINT uq_trip_days_index UNIQUE (trip_id, day_index),
    CONSTRAINT uq_trip_days_date UNIQUE (trip_id, day_date),
    CONSTRAINT uq_trip_days_id_trip UNIQUE (id, trip_id),
    CONSTRAINT ck_trip_days_index CHECK (day_index >= 0)
);

-- listing_id is the item's primary reference (place, hotel room type, bus or tour departure); the full
-- selection needed to quote the item lives in selection.
CREATE TABLE trip_items (
    id            uuid PRIMARY KEY,
    trip_id       uuid         NOT NULL REFERENCES trips (id) ON DELETE CASCADE,
    trip_day_id   uuid         NOT NULL,
    item_type     varchar(32)  NOT NULL,
    sort_order    integer      NOT NULL,
    title         varchar(200),
    note          text,
    listing_id    uuid,
    required      boolean,
    selection     jsonb        NOT NULL DEFAULT '{}'::jsonb,
    display       jsonb        NOT NULL DEFAULT '{}'::jsonb,
    version       bigint       NOT NULL DEFAULT 0,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    CONSTRAINT ck_trip_items_type CHECK (item_type IN ('PLACE', 'HOTEL_STAY', 'BUS_DEPARTURE', 'TOUR_DEPARTURE', 'NOTE')),
    CONSTRAINT ck_trip_items_required CHECK (
        (item_type IN ('HOTEL_STAY', 'BUS_DEPARTURE', 'TOUR_DEPARTURE') AND required IS NOT NULL AND listing_id IS NOT NULL)
        OR (item_type IN ('PLACE', 'NOTE') AND required IS NULL)),
    CONSTRAINT ck_trip_items_sort CHECK (sort_order >= 0),
    -- The day must belong to the same trip as the item.
    CONSTRAINT fk_trip_items_day FOREIGN KEY (trip_day_id, trip_id) REFERENCES trip_days (id, trip_id) ON DELETE CASCADE
);
CREATE INDEX ix_trip_items_day ON trip_items (trip_day_id, sort_order);
CREATE INDEX ix_trip_items_trip ON trip_items (trip_id);

-- trip_id is intentionally not a foreign key: editing or deleting a trip must never change an order.
CREATE TABLE orders (
    id                       uuid PRIMARY KEY,
    owner_user_id            uuid         NOT NULL,
    trip_id                  uuid,
    title                    varchar(200) NOT NULL,
    state                    varchar(32)  NOT NULL,
    idempotency_key          varchar(100) NOT NULL,
    request_hash             varchar(64)  NOT NULL,
    currency                 varchar(3)   NOT NULL DEFAULT 'VND',
    gross_amount             bigint       NOT NULL DEFAULT 0,
    discount_amount          bigint       NOT NULL DEFAULT 0,
    net_amount               bigint       NOT NULL DEFAULT 0,
    contact_name             varchar(255) NOT NULL,
    contact_email            varchar(255) NOT NULL,
    contact_phone            varchar(20)  NOT NULL,
    points_used              bigint       NOT NULL DEFAULT 0,
    points_reservation_id    uuid,
    points_state             varchar(16),
    points_generation        integer      NOT NULL DEFAULT 0,
    expires_at               timestamptz,
    holding_deadline         timestamptz  NOT NULL,
    replacements_used        integer      NOT NULL DEFAULT 0,
    paid_at                  timestamptz,
    completed_at             timestamptz,
    needs_review             boolean      NOT NULL DEFAULT false,
    review_reason            varchar(200),
    version                  bigint       NOT NULL DEFAULT 0,
    created_at               timestamptz  NOT NULL,
    updated_at               timestamptz  NOT NULL,
    CONSTRAINT uq_orders_owner_idempotency UNIQUE (owner_user_id, idempotency_key),
    CONSTRAINT ck_orders_state CHECK (state IN ('HOLDING', 'NEEDS_REPLACEMENT', 'AWAITING_PAYMENT', 'PAID', 'CONFIRMING',
        'CONFIRMED', 'PARTIALLY_CONFIRMED', 'COMPENSATING', 'EXPIRED', 'FAILED', 'CANCELLED', 'REFUNDED')),
    CONSTRAINT ck_orders_amounts CHECK (gross_amount >= 0 AND discount_amount >= 0 AND net_amount >= 0
        AND discount_amount <= gross_amount AND net_amount = gross_amount - discount_amount),
    CONSTRAINT ck_orders_points CHECK (points_used >= 0 AND points_generation >= 0),
    CONSTRAINT ck_orders_points_state CHECK (points_state IS NULL OR points_state IN ('HELD', 'COMMITTED', 'RELEASED')),
    CONSTRAINT ck_orders_points_reservation CHECK ((points_state IS NULL) = (points_reservation_id IS NULL)),
    CONSTRAINT ck_orders_replacements CHECK (replacements_used BETWEEN 0 AND 2)
);
CREATE INDEX ix_orders_owner ON orders (owner_user_id, created_at DESC);
CREATE INDEX ix_orders_trip ON orders (trip_id);
-- expires_at is unknown until every hold answered; holding_deadline bounds a HOLDING order whose hold outcomes stay
-- unknown, so the expiry scheduler still finds it.
CREATE INDEX ix_orders_expiry ON orders (expires_at, holding_deadline) WHERE state IN ('HOLDING', 'NEEDS_REPLACEMENT', 'AWAITING_PAYMENT');
CREATE INDEX ix_orders_attention ON orders (updated_at) WHERE needs_review OR state = 'COMPENSATING';

-- A replacement is a new leg row (replaces_leg_id) so command IDs never repeat and history stays auditable.
-- generation increases only when the business intent changes, never on a transport retry.
CREATE TABLE order_legs (
    id                          uuid PRIMARY KEY,
    order_id                    uuid         NOT NULL REFERENCES orders (id),
    leg_type                    varchar(16)  NOT NULL,
    state                       varchar(32)  NOT NULL,
    required                    boolean      NOT NULL,
    replaces_leg_id             uuid REFERENCES order_legs (id),
    generation                  integer      NOT NULL DEFAULT 1,
    trip_item_id                uuid,
    provider_item               jsonb        NOT NULL,
    display                     jsonb        NOT NULL DEFAULT '{}'::jsonb,
    unit_price                  bigint,
    total_price                 bigint,
    currency                    varchar(3),
    quote_expires_at            timestamptz,
    policy_code                 varchar(64),
    policy_version              integer,
    hold_ref                    varchar(100),
    hold_expires_at             timestamptz,
    leg_ref                     varchar(100),
    failure_code                varchar(32),
    cancel_initiator            varchar(16),
    cancel_reason               varchar(64),
    provider_refundable_amount  bigint,
    service_starts_at           timestamptz,
    service_ends_at             timestamptz,
    completed_at                timestamptz,
    version                     bigint       NOT NULL DEFAULT 0,
    created_at                  timestamptz  NOT NULL,
    updated_at                  timestamptz  NOT NULL,
    CONSTRAINT ck_order_legs_type CHECK (leg_type IN ('HOTEL', 'BUS', 'TOUR')),
    CONSTRAINT ck_order_legs_state CHECK (state IN ('PENDING', 'HELD', 'HOLD_FAILED', 'DROPPED', 'RELEASED', 'CONFIRMED',
        'CONFIRM_FAILED', 'CANCELLED')),
    CONSTRAINT ck_order_legs_failure CHECK (failure_code IS NULL
        OR failure_code IN ('CONFLICT', 'NOT_SELLABLE', 'PRICE_CHANGED', 'HOLD_EXPIRED', 'PROVIDER_ERROR')),
    CONSTRAINT ck_order_legs_initiator CHECK (cancel_initiator IS NULL OR cancel_initiator IN ('GUEST', 'COMPENSATION', 'PROVIDER')),
    CONSTRAINT ck_order_legs_prices CHECK ((unit_price IS NULL OR unit_price >= 0) AND (total_price IS NULL OR total_price >= 0)
        AND (provider_refundable_amount IS NULL OR provider_refundable_amount >= 0)),
    CONSTRAINT ck_order_legs_generation CHECK (generation >= 1)
);
CREATE INDEX ix_order_legs_order ON order_legs (order_id, id);
CREATE INDEX ix_order_legs_trip_item ON order_legs (trip_item_id) WHERE trip_item_id IS NOT NULL;
CREATE UNIQUE INDEX uq_order_legs_replaces ON order_legs (replaces_leg_id) WHERE replaces_leg_id IS NOT NULL;
CREATE INDEX ix_order_legs_leg_ref ON order_legs (leg_type, leg_ref) WHERE leg_ref IS NOT NULL;
-- Bus legs earn after departure and tour legs after start; hotel legs complete on the CHECKED_OUT booking event.
CREATE INDEX ix_order_legs_completion ON order_legs (leg_type, service_starts_at) WHERE state = 'CONFIRMED' AND completed_at IS NULL;

CREATE TABLE order_transitions (
    id           bigserial PRIMARY KEY,
    order_id     uuid         NOT NULL REFERENCES orders (id),
    leg_id       uuid REFERENCES order_legs (id),
    entity       varchar(8)   NOT NULL,
    from_state   varchar(32),
    to_state     varchar(32)  NOT NULL,
    reason       varchar(64)  NOT NULL,
    occurred_at  timestamptz  NOT NULL,
    CONSTRAINT ck_order_transitions_entity CHECK ((entity = 'ORDER' AND leg_id IS NULL) OR (entity = 'LEG' AND leg_id IS NOT NULL))
);
CREATE INDEX ix_order_transitions_order ON order_transitions (order_id, id);

-- Allocations are frozen at PAID; Σ net = orders.net_amount is enforced in code. A refund reserves its amount in
-- reserved_amount when REQUESTED, moves it to refunded_amount on SUCCEEDED and releases it on FAILED, so concurrent
-- refunds can never exceed the net amount.
CREATE TABLE allocations (
    id                uuid PRIMARY KEY,
    order_id          uuid        NOT NULL REFERENCES orders (id),
    leg_id            uuid        NOT NULL REFERENCES order_legs (id),
    gross_amount      bigint      NOT NULL,
    discount_amount   bigint      NOT NULL DEFAULT 0,
    net_amount        bigint      NOT NULL,
    refunded_amount   bigint      NOT NULL DEFAULT 0,
    reserved_amount   bigint      NOT NULL DEFAULT 0,
    points_allocated  bigint      NOT NULL DEFAULT 0,
    version           bigint      NOT NULL DEFAULT 0,
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,
    CONSTRAINT uq_allocations_leg UNIQUE (leg_id),
    CONSTRAINT ck_allocations_non_negative CHECK (gross_amount >= 0 AND discount_amount >= 0 AND net_amount >= 0
        AND refunded_amount >= 0 AND reserved_amount >= 0 AND points_allocated >= 0),
    CONSTRAINT ck_allocations_net CHECK (net_amount = gross_amount - discount_amount),
    CONSTRAINT ck_allocations_refunded CHECK (refunded_amount + reserved_amount <= net_amount)
);
CREATE INDEX ix_allocations_order ON allocations (order_id);

CREATE TABLE order_payments (
    id                        uuid PRIMARY KEY,
    order_id                  uuid         NOT NULL REFERENCES orders (id),
    txn_ref                   varchar(64)  NOT NULL,
    amount                    bigint       NOT NULL,
    state                     varchar(32)  NOT NULL,
    expires_at                timestamptz  NOT NULL,
    provider_transaction_no   varchar(64),
    response_code             varchar(16),
    transaction_status        varchar(16),
    bank_code                 varchar(32),
    paid_at                   timestamptz,
    late                      boolean      NOT NULL DEFAULT false,
    review_reason             varchar(200),
    version                   bigint       NOT NULL DEFAULT 0,
    created_at                timestamptz  NOT NULL,
    updated_at                timestamptz  NOT NULL,
    CONSTRAINT uq_order_payments_txn_ref UNIQUE (txn_ref),
    CONSTRAINT ck_order_payments_state CHECK (state IN ('OPEN', 'SUCCEEDED', 'FAILED', 'EXPIRED', 'REVIEW_REQUIRED')),
    CONSTRAINT ck_order_payments_amount CHECK (amount > 0)
);
CREATE UNIQUE INDEX uq_order_payments_one_open ON order_payments (order_id) WHERE state = 'OPEN';
-- VNPay reports transaction number "0" for failed payments, so only successful ones must be unique.
CREATE UNIQUE INDEX uq_order_payments_provider_txn ON order_payments (provider_transaction_no) WHERE state = 'SUCCEEDED';
CREATE INDEX ix_order_payments_order ON order_payments (order_id, created_at);
CREATE INDEX ix_order_payments_open_expiry ON order_payments (expires_at) WHERE state = 'OPEN';

-- Every refund returns money from a payment; allocation_id is set for leg refunds and null for a LATE_PAYMENT
-- refund of the whole payment. last_outcome UNKNOWN means the next step is RefundProvider.query with the same
-- provider command, never execute. The provider command id is UUIDv5(command_id, execution_no); execution_no grows
-- only when an admin deliberately re-executes a FAILED refund.
CREATE TABLE refunds (
    id               uuid PRIMARY KEY,
    command_id       uuid         NOT NULL,
    order_id         uuid         NOT NULL REFERENCES orders (id),
    allocation_id    uuid REFERENCES allocations (id),
    payment_id       uuid         NOT NULL REFERENCES order_payments (id),
    execution_no     integer      NOT NULL DEFAULT 1,
    amount           bigint       NOT NULL,
    points_returned  bigint       NOT NULL DEFAULT 0,
    reason           varchar(32)  NOT NULL,
    state            varchar(32)  NOT NULL,
    last_outcome     varchar(16),
    external_ref     varchar(200),
    attempts         integer      NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz,
    last_error       varchar(500),
    completed_at     timestamptz,
    version          bigint       NOT NULL DEFAULT 0,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    CONSTRAINT uq_refunds_command UNIQUE (command_id),
    CONSTRAINT ck_refunds_target CHECK (payment_id IS NOT NULL AND ((reason = 'LATE_PAYMENT') = (allocation_id IS NULL))),
    CONSTRAINT ck_refunds_amount CHECK (amount > 0 AND points_returned >= 0),
    CONSTRAINT ck_refunds_reason CHECK (reason IN ('GUEST_CANCEL', 'PROVIDER_CANCELLED', 'COMPENSATION', 'CONFIRM_FAILED', 'LATE_PAYMENT')),
    CONSTRAINT ck_refunds_state CHECK (state IN ('REQUESTED', 'SUCCEEDED', 'FAILED', 'REVIEW_REQUIRED')),
    CONSTRAINT ck_refunds_outcome CHECK (last_outcome IS NULL OR last_outcome IN ('SUCCESS', 'FAILURE', 'UNKNOWN')),
    CONSTRAINT ck_refunds_attempts CHECK (attempts >= 0 AND execution_no >= 1)
);
CREATE UNIQUE INDEX uq_refunds_late_payment ON refunds (payment_id) WHERE reason = 'LATE_PAYMENT';
CREATE INDEX ix_refunds_due ON refunds (state, next_attempt_at);
CREATE INDEX ix_refunds_order ON refunds (order_id);
CREATE INDEX ix_refunds_allocation ON refunds (allocation_id);

-- Backing store of ManualRefundProvider: the admin queue it answers execute/query from. command_id is the provider
-- command id of one execution.
CREATE TABLE manual_refund_requests (
    id            uuid PRIMARY KEY,
    command_id    uuid         NOT NULL,
    refund_id     uuid         NOT NULL REFERENCES refunds (id),
    execution_no  integer      NOT NULL,
    order_id      uuid         NOT NULL,
    amount        bigint       NOT NULL,
    state         varchar(16)  NOT NULL,
    external_ref  varchar(200),
    failure_reason varchar(500),
    decided_by    uuid,
    decided_at    timestamptz,
    version       bigint       NOT NULL DEFAULT 0,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    CONSTRAINT uq_manual_refund_requests_command UNIQUE (command_id),
    CONSTRAINT uq_manual_refund_requests_refund UNIQUE (refund_id, execution_no),
    CONSTRAINT ck_manual_refund_requests_state CHECK (state IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT ck_manual_refund_requests_amount CHECK (amount > 0),
    CONSTRAINT ck_manual_refund_requests_decision CHECK (
        (state = 'PENDING' AND decided_at IS NULL)
        OR (state = 'SUCCEEDED' AND decided_at IS NOT NULL AND external_ref IS NOT NULL)
        OR (state = 'FAILED' AND decided_at IS NOT NULL AND failure_reason IS NOT NULL))
);
CREATE INDEX ix_manual_refund_requests_state ON manual_refund_requests (state, created_at);

-- command_id = UUIDv5(leg_id, step, generation). Rows are written in the same transaction as the state change.
CREATE TABLE saga_outbox (
    id               uuid PRIMARY KEY,
    command_id       uuid         NOT NULL,
    order_id         uuid         NOT NULL REFERENCES orders (id),
    leg_id           uuid         NOT NULL REFERENCES order_legs (id),
    step             varchar(16)  NOT NULL,
    generation       integer      NOT NULL DEFAULT 1,
    payload          jsonb        NOT NULL,
    status           varchar(32)  NOT NULL,
    attempts         integer      NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz  NOT NULL,
    last_error       varchar(500),
    outcome          varchar(64),
    outcome_payload  jsonb,
    completed_at     timestamptz,
    version          bigint       NOT NULL DEFAULT 0,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    CONSTRAINT uq_saga_outbox_command UNIQUE (command_id),
    CONSTRAINT ck_saga_outbox_step CHECK (step IN ('QUOTE', 'HOLD', 'CONFIRM', 'RELEASE', 'CANCEL')),
    CONSTRAINT ck_saga_outbox_status CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'REVIEW_REQUIRED')),
    CONSTRAINT ck_saga_outbox_attempts CHECK (attempts >= 0)
);
CREATE INDEX ix_saga_outbox_due ON saga_outbox (status, next_attempt_at);
CREATE INDEX ix_saga_outbox_order ON saga_outbox (order_id);
CREATE INDEX ix_saga_outbox_leg ON saga_outbox (leg_id);

-- Inbox for consumed events (leg.cancelled_by_provider, booking.status.changed); inserted in the same transaction
-- as the effect it deduplicates. Unknown legs/bookings are recorded IGNORED and acknowledged.
CREATE TABLE processed_events (
    event_id      varchar(100) PRIMARY KEY,
    event_type    varchar(64)  NOT NULL,
    source        varchar(32)  NOT NULL,
    status        varchar(16)  NOT NULL,
    processed_at  timestamptz  NOT NULL,
    CONSTRAINT ck_processed_events_status CHECK (status IN ('PROCESSED', 'IGNORED'))
);

-- Notification events for exchange order.events, written with the state change and relayed with publisher confirms.
-- id is the published eventId / message_id.
CREATE TABLE order_event_outbox (
    id               uuid PRIMARY KEY,
    order_id         uuid         NOT NULL REFERENCES orders (id),
    routing_key      varchar(100) NOT NULL,
    payload          jsonb        NOT NULL,
    status           varchar(16)  NOT NULL,
    attempts         integer      NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz  NOT NULL,
    last_error       varchar(500),
    created_at       timestamptz  NOT NULL,
    delivered_at     timestamptz,
    CONSTRAINT ck_order_event_outbox_status CHECK (status IN ('PENDING', 'DELIVERED')),
    CONSTRAINT ck_order_event_outbox_attempts CHECK (attempts >= 0)
);
CREATE INDEX ix_order_event_outbox_due ON order_event_outbox (status, next_attempt_at);

-- Commands sent to user-service loyalty, correlated by order (RESERVE/COMMIT/RELEASE) or by leg (EARN, and RETURN
-- for a single refunded leg).
CREATE TABLE order_loyalty_commands (
    id               uuid PRIMARY KEY,
    command_id       uuid         NOT NULL,
    order_id         uuid         NOT NULL REFERENCES orders (id),
    leg_id           uuid REFERENCES order_legs (id),
    refund_id        uuid REFERENCES refunds (id),
    kind             varchar(16)  NOT NULL,
    points           bigint       NOT NULL DEFAULT 0,
    amount           bigint       NOT NULL DEFAULT 0,
    status           varchar(32)  NOT NULL,
    reservation_ref  uuid,
    attempts         integer      NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz  NOT NULL,
    last_error       varchar(500),
    completed_at     timestamptz,
    version          bigint       NOT NULL DEFAULT 0,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    CONSTRAINT uq_order_loyalty_commands_command UNIQUE (command_id),
    CONSTRAINT ck_order_loyalty_commands_kind CHECK (kind IN ('RESERVE', 'COMMIT', 'RELEASE', 'EARN', 'RETURN')),
    CONSTRAINT ck_order_loyalty_commands_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REVIEW_REQUIRED')),
    CONSTRAINT ck_order_loyalty_commands_scope CHECK (kind <> 'EARN' OR leg_id IS NOT NULL),
    CONSTRAINT ck_order_loyalty_commands_return CHECK (kind <> 'RETURN' OR refund_id IS NOT NULL),
    CONSTRAINT ck_order_loyalty_commands_values CHECK (points >= 0 AND amount >= 0 AND attempts >= 0)
);
CREATE UNIQUE INDEX uq_order_loyalty_commands_earn ON order_loyalty_commands (leg_id) WHERE kind = 'EARN';
CREATE INDEX ix_order_loyalty_commands_due ON order_loyalty_commands (status, next_attempt_at);
CREATE INDEX ix_order_loyalty_commands_order ON order_loyalty_commands (order_id);
