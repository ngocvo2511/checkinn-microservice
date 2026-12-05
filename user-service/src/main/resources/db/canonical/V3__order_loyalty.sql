-- Order-service loyalty commands reuse the receipt and reservation tables with a discriminator. Additive only.
-- V2 named the type check loyalty_commands_command_type_check; a plain DROP fails loudly if that ever differs.

SET search_path TO public;

ALTER TABLE loyalty_commands DROP CONSTRAINT loyalty_commands_command_type_check;

ALTER TABLE loyalty_commands ADD CONSTRAINT loyalty_commands_command_type_check
    CHECK (command_type::text = ANY (ARRAY['EARN'::character varying, 'USE'::character varying, 'CANCEL'::character varying,
        'REVIEW'::character varying, 'REVIEW_REVOKE'::character varying,
        'ORDER_RESERVE'::character varying, 'ORDER_COMMIT'::character varying, 'ORDER_RELEASE'::character varying,
        'ORDER_EARN'::character varying, 'ORDER_RETURN'::character varying]::text[]));

ALTER TABLE loyalty_commands ADD COLUMN parent_ref varchar(128);

ALTER TABLE points_reservations ADD COLUMN correlation_type varchar(16) NOT NULL DEFAULT 'BOOKING';
ALTER TABLE points_reservations ADD COLUMN order_id uuid;
ALTER TABLE points_reservations ADD COLUMN returned_points bigint NOT NULL DEFAULT 0;

ALTER TABLE points_reservations ADD CONSTRAINT points_reservations_correlation
    CHECK (correlation_type IN ('BOOKING','ORDER') AND ((correlation_type = 'ORDER') = (order_id IS NOT NULL)));
ALTER TABLE points_reservations ADD CONSTRAINT points_reservations_returned
    CHECK (returned_points >= 0 AND returned_points <= points);

CREATE UNIQUE INDEX points_reservations_order_held ON public.points_reservations USING btree (order_id) WHERE ((state)::text = 'HELD'::text);
