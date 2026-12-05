CREATE TABLE IF NOT EXISTS review_reward_tasks (
    id              UUID PRIMARY KEY,
    kind            VARCHAR(8)  NOT NULL CHECK (kind IN ('GRANT', 'REVOKE')),
    review_id       UUID        NOT NULL,
    booking_id      UUID        NOT NULL,
    guest_id        UUID        NOT NULL,
    status          VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'DONE', 'REVIEW_REQUIRED')),
    attempts        INT         NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error      VARCHAR(64),
    outcome         VARCHAR(24),
    created_at      TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_review_reward_tasks_review_kind UNIQUE (review_id, kind)
);

CREATE INDEX IF NOT EXISTS idx_review_reward_tasks_pending
    ON review_reward_tasks (status, next_attempt_at) WHERE status = 'PENDING';

CREATE INDEX IF NOT EXISTS idx_review_reward_tasks_done_purge
    ON review_reward_tasks (updated_at) WHERE status = 'DONE';
