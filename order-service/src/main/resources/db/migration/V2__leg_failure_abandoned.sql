-- A leg whose order expired or was cancelled before any Hold was sent ends HOLD_FAILED with failure code ABANDONED.
ALTER TABLE order_legs DROP CONSTRAINT ck_order_legs_failure;
ALTER TABLE order_legs ADD CONSTRAINT ck_order_legs_failure CHECK (failure_code IS NULL
    OR failure_code IN ('CONFLICT', 'NOT_SELLABLE', 'PRICE_CHANGED', 'HOLD_EXPIRED', 'PROVIDER_ERROR', 'ABANDONED'));
