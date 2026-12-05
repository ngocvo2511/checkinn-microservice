-- Test-only stand-in for the Hibernate-generated schema that legacy databases were baselined at (V1).
-- It has only what V2..V8 build on: users before V2's columns, and points_transactions with the short
-- transaction_type that V7 widens.
CREATE TABLE users (
    id uuid PRIMARY KEY,
    username varchar(50) NOT NULL UNIQUE,
    email varchar(254) NOT NULL UNIQUE,
    password varchar(100) NOT NULL,
    role varchar(20) NOT NULL CHECK (role IN ('ADMIN','STAFF','CUSTOMER','OWNER')),
    is_email_verified boolean NOT NULL
);

CREATE TABLE loyalty_points (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    total_points bigint NOT NULL,
    used_points bigint NOT NULL,
    available_points bigint NOT NULL,
    created_at timestamp(6) NOT NULL,
    updated_at timestamp(6) NOT NULL
);

CREATE TABLE otps (
    id uuid PRIMARY KEY,
    email varchar(255) NOT NULL,
    otp_code varchar(255) NOT NULL,
    created_at timestamp(6) NOT NULL,
    expiry_time timestamp(6) NOT NULL,
    is_verified boolean NOT NULL,
    attempt_count integer NOT NULL
);

CREATE TABLE points_transactions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    transaction_type varchar(16) NOT NULL,
    points bigint NOT NULL,
    booking_id uuid,
    description varchar(500) NOT NULL,
    created_at timestamp(6) NOT NULL
);

CREATE TABLE user_profiles (
    id uuid PRIMARY KEY,
    full_name varchar(100) NOT NULL,
    gender varchar(255),
    birth_date date,
    phone varchar(255),
    address varchar(255),
    country varchar(255),
    user_id uuid NOT NULL UNIQUE REFERENCES users(id),
    loyalty_points_id uuid UNIQUE REFERENCES loyalty_points(id)
);
