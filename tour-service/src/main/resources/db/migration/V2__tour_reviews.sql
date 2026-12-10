CREATE TABLE tour_reviews (
    id uuid PRIMARY KEY,
    order_leg_id uuid NOT NULL,
    hold_id uuid NOT NULL REFERENCES tour_holds (id),
    tour_id uuid NOT NULL REFERENCES tours (id),
    author_user_id uuid NOT NULL,
    rating smallint NOT NULL CHECK (rating BETWEEN 1 AND 10),
    title varchar(120),
    content varchar(2000) NOT NULL CHECK (length(content) >= 10),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_tour_reviews_order_leg UNIQUE (order_leg_id)
);
CREATE INDEX tour_reviews_tour ON tour_reviews (tour_id, created_at DESC);

-- No foreign key to tour_reviews: a REVOKE task must outlive the review it belongs to.
CREATE TABLE review_reward_tasks (
    id uuid PRIMARY KEY,
    kind varchar(8) NOT NULL CHECK (kind IN ('GRANT', 'REVOKE')),
    review_id uuid NOT NULL,
    order_leg_id uuid NOT NULL,
    user_id uuid NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'DONE', 'REVIEW_REQUIRED')),
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    last_error varchar(64),
    outcome varchar(24),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT uq_review_reward_tasks_review_kind UNIQUE (review_id, kind)
);
CREATE INDEX idx_review_reward_tasks_pending ON review_reward_tasks (status, next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX idx_review_reward_tasks_done_purge ON review_reward_tasks (updated_at) WHERE status = 'DONE';
