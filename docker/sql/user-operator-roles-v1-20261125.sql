-- USER database only. Additive, replayable. Allows the TRANSPORT_OPERATOR and TOUR_OPERATOR roles.
BEGIN;
SELECT pg_advisory_xact_lock(hashtextextended('checkinn-user-operator-roles-v1-20261125',0));
DO $$
DECLARE c record;
BEGIN
    FOR c IN
        SELECT con.conname
        FROM pg_constraint con
        JOIN pg_class rel ON rel.oid = con.conrelid
        WHERE rel.relname = 'users' AND con.contype = 'c'
          AND pg_get_constraintdef(con.oid) ILIKE '%role%'
    LOOP
        EXECUTE format('ALTER TABLE users DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;
ALTER TABLE users ADD CONSTRAINT users_role_check
    CHECK (role IN ('ADMIN','STAFF','CUSTOMER','OWNER','TRANSPORT_OPERATOR','TOUR_OPERATOR'));
COMMIT;
