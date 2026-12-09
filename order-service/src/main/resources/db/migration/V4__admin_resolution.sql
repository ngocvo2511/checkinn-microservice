-- A6: an admin's decision on a payment under review is stored with the attempt so a replay returns it unchanged.
ALTER TABLE order_payments ADD COLUMN resolution varchar(16);
ALTER TABLE order_payments ADD COLUMN resolution_note varchar(500);
ALTER TABLE order_payments ADD COLUMN resolution_refund_id uuid;
ALTER TABLE order_payments ADD COLUMN resolved_at timestamptz;
ALTER TABLE order_payments ADD COLUMN resolved_by uuid;
ALTER TABLE order_payments ADD CONSTRAINT ck_order_payments_resolution CHECK (
    (resolution IS NULL AND resolution_note IS NULL AND resolution_refund_id IS NULL AND resolved_at IS NULL AND resolved_by IS NULL)
    OR (resolution IN ('CONFIRM_PAID', 'REFUND') AND resolution_note IS NOT NULL AND resolved_at IS NOT NULL AND resolved_by IS NOT NULL));

-- A7: who started the current execution of a refund and why the previous one failed.
ALTER TABLE refunds ADD COLUMN previous_failure varchar(500);
ALTER TABLE refunds ADD COLUMN reexecuted_at timestamptz;
ALTER TABLE refunds ADD COLUMN reexecuted_by uuid;
ALTER TABLE refunds ADD CONSTRAINT ck_refunds_reexecution CHECK ((execution_no = 1) = (reexecuted_at IS NULL)
    AND (reexecuted_at IS NULL) = (reexecuted_by IS NULL));

-- A9: attention causes without another admin action are computed on read and suppressed by time: a cause is listed
-- only while its transition is newer than the order's latest acknowledged_at.
CREATE TABLE order_attention_acks (
    id               uuid PRIMARY KEY,
    order_id         uuid         NOT NULL REFERENCES orders (id),
    reasons          varchar(200) NOT NULL,
    leg_ids          jsonb        NOT NULL,
    note             varchar(500) NOT NULL,
    acknowledged_at  timestamptz  NOT NULL,
    acknowledged_by  uuid         NOT NULL,
    version          bigint       NOT NULL DEFAULT 0,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL
);
CREATE INDEX ix_order_attention_acks_order ON order_attention_acks (order_id, acknowledged_at);
CREATE INDEX ix_order_transitions_reason ON order_transitions (reason, order_id) WHERE reason IN ('PROVIDER_CANCELLED_WHILE_CONFIRMING', 'GUEST_CANCEL_REFUSED');
