-- Rate-limit ledgers for OTP issue and failed verification. They are keyed by a hash of the normalized email so a
-- resend (which replaces the otps row and its per-code attempt counter) cannot reset the limits.

SET search_path TO public;

CREATE TABLE otp_issue_log (
    id BIGSERIAL PRIMARY KEY,
    email_hash VARCHAR(64) NOT NULL,
    issued_at TIMESTAMP NOT NULL
);
CREATE INDEX idx_otp_issue_log_email_time ON otp_issue_log (email_hash, issued_at);
CREATE INDEX idx_otp_issue_log_time ON otp_issue_log (issued_at);

CREATE TABLE otp_failure_log (
    id BIGSERIAL PRIMARY KEY,
    email_hash VARCHAR(64) NOT NULL,
    failed_at TIMESTAMP NOT NULL
);
CREATE INDEX idx_otp_failure_log_email_time ON otp_failure_log (email_hash, failed_at);
CREATE INDEX idx_otp_failure_log_time ON otp_failure_log (failed_at);
