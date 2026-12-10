-- The canonical chain predates the operator roles that legacy V6 added, so promoting a user to an operator
-- failed the role check on canonical databases. Dropped by definition because the constraint name is generated.

SET search_path TO public;

DO $$
DECLARE c record;
BEGIN
    FOR c IN
        SELECT con.conname
        FROM pg_constraint con
        JOIN pg_class rel ON rel.oid = con.conrelid
        JOIN pg_namespace ns ON ns.oid = rel.relnamespace
        WHERE ns.nspname = 'public' AND rel.relname = 'users' AND con.contype = 'c'
          AND pg_get_constraintdef(con.oid) ILIKE '%role%'
    LOOP
        EXECUTE format('ALTER TABLE users DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;

ALTER TABLE users ADD CONSTRAINT users_role_check
    CHECK (role IN ('ADMIN','STAFF','CUSTOMER','OWNER','TRANSPORT_OPERATOR','TOUR_OPERATOR'));
