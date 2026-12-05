package com.example.hotelservice.Review.reward;

import java.util.Set;

/** Outcome strings returned by user-service; they are stored verbatim in review_reward_tasks.outcome. */
public final class ReviewRewardOutcome {
    public static final String GRANTED = "GRANTED";
    public static final String ALREADY_GRANTED = "ALREADY_GRANTED";
    public static final String BLOCKED_BY_REVOCATION = "BLOCKED_BY_REVOCATION";
    public static final String REVOKED = "REVOKED";
    public static final String ALREADY_REVOKED = "ALREADY_REVOKED";
    public static final String NOTHING_TO_REVOKE = "NOTHING_TO_REVOKE";

    public static final Set<String> GRANT_OUTCOMES = Set.of(GRANTED, ALREADY_GRANTED, BLOCKED_BY_REVOCATION);
    public static final Set<String> REVOKE_OUTCOMES = Set.of(REVOKED, ALREADY_REVOKED, NOTHING_TO_REVOKE);

    private ReviewRewardOutcome() {}
}
