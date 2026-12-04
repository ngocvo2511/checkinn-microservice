package com.example.hotelservice.Review.reward;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReviewRewardTaskRepository extends JpaRepository<ReviewRewardTask, UUID> {

    /** SKIP LOCKED keeps concurrent instances from blocking on, or claiming, the same row. */
    @Query(value = """
            SELECT * FROM review_reward_tasks
            WHERE status = 'PENDING' AND next_attempt_at <= :now
            ORDER BY next_attempt_at
            LIMIT :batch
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<ReviewRewardTask> claimDue(@Param("now") Instant now, @Param("batch") int batch);

    @Modifying
    @Query("DELETE FROM ReviewRewardTask t WHERE t.status = com.example.hotelservice.Review.reward.ReviewRewardStatus.DONE AND t.updatedAt < :cutoff")
    int purgeDoneBefore(@Param("cutoff") Instant cutoff);

    @Query("SELECT COUNT(t) FROM ReviewRewardTask t WHERE t.status = com.example.hotelservice.Review.reward.ReviewRewardStatus.PENDING AND t.createdAt < :cutoff")
    long countPendingCreatedBefore(@Param("cutoff") Instant cutoff);
}
