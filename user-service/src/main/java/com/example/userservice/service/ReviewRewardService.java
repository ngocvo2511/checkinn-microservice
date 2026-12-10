package com.example.userservice.service;

import com.example.userservice.model.ReviewRewardSubject;
import com.example.userservice.regulations.RegulationClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.UUID;

/** Deliberately not transactional: the regulations HTTP call must run while no connection or lock is held. */
@Service
@RequiredArgsConstructor
public class ReviewRewardService {
    private final LoyaltyPointsService loyalty;
    private final RegulationClient regulations;

    public ReviewRewardOutcome grantReviewReward(UUID userId, UUID bookingId, ReviewRewardSubject subject) {
        Long amount = loyalty.reviewRewardDecided(bookingId) ? null : regulations.getReviewRewardPoints();
        return loyalty.grantReviewReward(userId, bookingId, subject, amount);
    }

    public ReviewRewardOutcome revokeReviewReward(UUID userId, UUID bookingId, ReviewRewardSubject subject) {
        return loyalty.revokeReviewReward(userId, bookingId, subject);
    }
}
