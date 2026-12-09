-- When the 24 h trip reminder for a confirmed leg was queued, or decided against (reminder_skip_reason, e.g. a leg
-- confirmed less than 24 h before it starts). Set once; a set value means the job never looks at the leg again.
ALTER TABLE order_legs ADD COLUMN reminder_queued_at timestamptz;
ALTER TABLE order_legs ADD COLUMN reminder_skip_reason varchar(32);
CREATE INDEX ix_order_legs_reminder_due ON order_legs (service_starts_at) WHERE state = 'CONFIRMED' AND reminder_queued_at IS NULL;
