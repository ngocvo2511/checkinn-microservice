-- Review reward receipts share the per-booking key with booking commands. No existing row is rewritten.
-- The V3 constraint is named loyalty_commands_type, but canonical schemas carry a generated name, so drop by definition.
DO $$
DECLARE c record;
BEGIN
    FOR c IN
        SELECT con.conname
        FROM pg_constraint con
        JOIN pg_class rel ON rel.oid = con.conrelid
        WHERE rel.relname = 'loyalty_commands' AND con.contype = 'c'
          AND pg_get_constraintdef(con.oid) ILIKE '%command_type%'
    LOOP
        EXECUTE format('ALTER TABLE loyalty_commands DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;

ALTER TABLE loyalty_commands ADD CONSTRAINT loyalty_commands_type
    CHECK (command_type IN ('EARN', 'USE', 'CANCEL', 'REVIEW', 'REVIEW_REVOKE'));

-- Legacy baselines declared transaction_type as varchar(16); REVERSE_REVIEW_REWARD needs 21. Widening never rewrites rows.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = current_schema() AND table_name = 'points_transactions'
          AND column_name = 'transaction_type' AND character_maximum_length < 32
    ) THEN
        ALTER TABLE points_transactions ALTER COLUMN transaction_type TYPE varchar(32);
    END IF;
END $$;
