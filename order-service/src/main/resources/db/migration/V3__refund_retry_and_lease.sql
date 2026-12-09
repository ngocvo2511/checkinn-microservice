-- attempts counts every provider call and is the claim token. retry_attempts counts only the calls the attempt limit
-- applies to (unknown outcome, failed call, retryable failure); a manual refund awaiting an admin is a known state and
-- does not count. lease_until is set while a pipeline instance holds the refund for a provider call.
ALTER TABLE refunds ADD COLUMN retry_attempts integer NOT NULL DEFAULT 0;
ALTER TABLE refunds ADD COLUMN lease_until timestamptz;
ALTER TABLE refunds ADD CONSTRAINT ck_refunds_retry_attempts CHECK (retry_attempts >= 0 AND retry_attempts <= attempts);
