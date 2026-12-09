-- What VNPay reported as captured (VND) when a signed success arrived for another amount than the attempt's; null
-- means the attempt amount. A6 refunds at most this much.
ALTER TABLE order_payments ADD COLUMN captured_amount bigint;
ALTER TABLE order_payments ADD CONSTRAINT ck_order_payments_captured_amount CHECK (captured_amount IS NULL OR captured_amount >= 0);
