SET search_path TO public;

ALTER TABLE bookings ADD COLUMN booking_mode varchar(16) NOT NULL DEFAULT 'STANDALONE';
ALTER TABLE bookings ADD COLUMN order_id uuid;
ALTER TABLE bookings ADD COLUMN order_leg_id uuid;
ALTER TABLE bookings ADD COLUMN order_leg_closed_at timestamp(6) with time zone;
ALTER TABLE bookings ADD COLUMN order_refundable_amount numeric(38,2);
ALTER TABLE bookings ADD CONSTRAINT bookings_booking_mode_check CHECK (booking_mode IN ('STANDALONE', 'ORDER_BACKED'));
ALTER TABLE bookings ADD CONSTRAINT bookings_order_leg_required CHECK (booking_mode = 'STANDALONE' OR order_leg_id IS NOT NULL);

CREATE UNIQUE INDEX bookings_order_leg_id_unique ON public.bookings (order_leg_id);

CREATE TABLE leg_command_receipts (
    command_id uuid NOT NULL,
    operation varchar(16) NOT NULL,
    request_hash varchar(64) NOT NULL,
    response bytea NOT NULL,
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    PRIMARY KEY (command_id),
    CHECK (operation IN ('HOLD', 'CONFIRM', 'RELEASE', 'CANCEL'))
);

CREATE TABLE leg_pending_holds (
    hold_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    PRIMARY KEY (hold_id)
);

CREATE INDEX leg_pending_holds_booking ON public.leg_pending_holds (booking_id);
