-- Additive only. Every existing row is a standalone booking, the only mode that existed before orders.
-- Re-runnable: apply before starting the booking binary that maps these columns.
ALTER TABLE bookings ADD COLUMN IF NOT EXISTS booking_mode varchar(16) NOT NULL DEFAULT 'STANDALONE';
ALTER TABLE bookings ADD COLUMN IF NOT EXISTS order_id uuid;
ALTER TABLE bookings ADD COLUMN IF NOT EXISTS order_leg_id uuid;
ALTER TABLE bookings ADD COLUMN IF NOT EXISTS order_leg_closed_at timestamp(6) with time zone;
ALTER TABLE bookings ADD COLUMN IF NOT EXISTS order_refundable_amount numeric(38,2);

-- NOT VALID then VALIDATE: the scan of existing rows takes only a SHARE UPDATE EXCLUSIVE lock, not one that blocks writes.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'bookings_booking_mode_check') THEN
        ALTER TABLE bookings ADD CONSTRAINT bookings_booking_mode_check
            CHECK (booking_mode IN ('STANDALONE', 'ORDER_BACKED')) NOT VALID;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'bookings_order_leg_required') THEN
        ALTER TABLE bookings ADD CONSTRAINT bookings_order_leg_required
            CHECK (booking_mode = 'STANDALONE' OR order_leg_id IS NOT NULL) NOT VALID;
    END IF;
END $$;
ALTER TABLE bookings VALIDATE CONSTRAINT bookings_booking_mode_check;
ALTER TABLE bookings VALIDATE CONSTRAINT bookings_order_leg_required;

-- Plain, not CONCURRENTLY: this file runs in one transaction. order_leg_id is NULL on every existing row, so the
-- build is short; use CREATE UNIQUE INDEX CONCURRENTLY separately beforehand if the table is large.
CREATE UNIQUE INDEX IF NOT EXISTS bookings_order_leg_id_unique ON bookings (order_leg_id);

CREATE TABLE IF NOT EXISTS leg_command_receipts (
    command_id uuid PRIMARY KEY,
    operation varchar(16) NOT NULL CHECK (operation IN ('HOLD', 'CONFIRM', 'RELEASE', 'CANCEL')),
    request_hash varchar(64) NOT NULL,
    response bytea NOT NULL,
    created_at timestamp(6) with time zone NOT NULL DEFAULT now()
);

-- No foreign key: rows are written while the Confirm transaction holds the booking row FOR UPDATE, and the
-- FK check's KEY SHARE lock would wait on it.
CREATE TABLE IF NOT EXISTS leg_pending_holds (
    hold_id uuid PRIMARY KEY,
    booking_id uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS leg_pending_holds_booking ON leg_pending_holds (booking_id);
