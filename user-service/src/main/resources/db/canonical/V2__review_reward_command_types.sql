-- Review reward receipts share the per-booking key with booking commands. No existing row is rewritten.
-- V1 left this check unnamed, so PostgreSQL named it loyalty_commands_command_type_check; a plain DROP fails loudly if that ever differs.
-- points_transactions.transaction_type is already varchar(255) here and has no type check.

SET search_path TO public;

ALTER TABLE loyalty_commands DROP CONSTRAINT loyalty_commands_command_type_check;

ALTER TABLE loyalty_commands ADD CONSTRAINT loyalty_commands_command_type_check
    CHECK (command_type::text = ANY (ARRAY['EARN'::character varying, 'USE'::character varying, 'CANCEL'::character varying,
        'REVIEW'::character varying, 'REVIEW_REVOKE'::character varying]::text[]));
