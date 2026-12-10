-- Review reward receipts record which kind of review earned them, for audit and metrics only; the key stays the
-- booking or order-leg ID. Additive: receipts written before this column stay NULL, which means a hotel booking.

SET search_path TO public;

ALTER TABLE loyalty_commands ADD COLUMN review_subject varchar(16);

ALTER TABLE loyalty_commands ADD CONSTRAINT loyalty_commands_review_subject
    CHECK (review_subject IS NULL OR (review_subject IN ('HOTEL_BOOKING', 'ORDER_LEG') AND command_type IN ('REVIEW', 'REVIEW_REVOKE')));
