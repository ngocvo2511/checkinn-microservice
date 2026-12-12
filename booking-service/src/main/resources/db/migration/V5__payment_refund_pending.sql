-- Additive only. V1_REFUND_PENDING needs no constraint change: paid_reservation_status is an unconstrained varchar(24).
ALTER TABLE payments ADD COLUMN IF NOT EXISTS replaced_by uuid;
-- true: captured money parked for refund that was never added to the booking's paid_amount.
ALTER TABLE payments ADD COLUMN IF NOT EXISTS unapplied boolean NOT NULL DEFAULT false;
