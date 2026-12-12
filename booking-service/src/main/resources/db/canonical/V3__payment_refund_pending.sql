SET search_path TO public;

ALTER TABLE payments ADD COLUMN replaced_by uuid;
