SET search_path TO public;

ALTER TABLE payments ADD COLUMN replaced_by uuid;
ALTER TABLE payments ADD COLUMN unapplied boolean NOT NULL DEFAULT false;
