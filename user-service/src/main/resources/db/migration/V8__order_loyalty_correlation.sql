-- Order-service loyalty commands reuse the receipt and reservation tables with a discriminator. Additive only:
-- every existing reservation becomes correlation_type 'BOOKING' and no ledger or receipt row is rewritten.
-- The type check is dropped by definition (as in V7), and only on the table in the schema being migrated.
DO $$
DECLARE c record;
BEGIN
    FOR c IN
        SELECT con.conname
        FROM pg_constraint con
        WHERE con.conrelid = to_regclass(quote_ident(current_schema()) || '.loyalty_commands') AND con.contype = 'c'
          AND pg_get_constraintdef(con.oid) LIKE '%command_type%'
          AND pg_get_constraintdef(con.oid) LIKE '%''EARN''%'
          AND pg_get_constraintdef(con.oid) LIKE '%''USE''%'
          AND pg_get_constraintdef(con.oid) LIKE '%''CANCEL''%'
    LOOP
        EXECUTE format('ALTER TABLE loyalty_commands DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;

ALTER TABLE loyalty_commands ADD CONSTRAINT loyalty_commands_type CHECK (command_type IN
    ('EARN', 'USE', 'CANCEL', 'REVIEW', 'REVIEW_REVOKE',
     'ORDER_RESERVE', 'ORDER_COMMIT', 'ORDER_RELEASE', 'ORDER_EARN', 'ORDER_RETURN'));

ALTER TABLE loyalty_commands ADD COLUMN parent_ref VARCHAR(128);

ALTER TABLE points_reservations ADD COLUMN correlation_type VARCHAR(16) NOT NULL DEFAULT 'BOOKING';
ALTER TABLE points_reservations ADD COLUMN order_id UUID;
ALTER TABLE points_reservations ADD COLUMN returned_points BIGINT NOT NULL DEFAULT 0;

ALTER TABLE points_reservations ADD CONSTRAINT points_reservations_correlation CHECK
    (correlation_type IN ('BOOKING', 'ORDER') AND ((correlation_type = 'ORDER') = (order_id IS NOT NULL)));
ALTER TABLE points_reservations ADD CONSTRAINT points_reservations_returned CHECK
    (returned_points >= 0 AND returned_points <= points);

-- Backstop for concurrent reserves with different reservation IDs: an order has at most one HELD reservation.
CREATE UNIQUE INDEX points_reservations_order_held ON points_reservations (order_id) WHERE state = 'HELD';
