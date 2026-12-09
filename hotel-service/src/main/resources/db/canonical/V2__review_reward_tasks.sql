CREATE TABLE review_reward_tasks (
    id uuid NOT NULL,
    kind varchar(8) NOT NULL,
    review_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    guest_id uuid NOT NULL,
    status varchar(16) NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamp(6) with time zone NOT NULL,
    last_error varchar(64),
    outcome varchar(24),
    created_at timestamp(6) with time zone NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_review_reward_tasks_review_kind UNIQUE (review_id, kind),
    CHECK (kind IN ('GRANT','REVOKE')),
    CHECK (status IN ('PENDING','DONE','REVIEW_REQUIRED'))
);

CREATE INDEX idx_review_reward_tasks_pending ON review_reward_tasks (status, next_attempt_at) WHERE status = 'PENDING';

CREATE INDEX idx_review_reward_tasks_done_purge ON review_reward_tasks (updated_at) WHERE status = 'DONE';
