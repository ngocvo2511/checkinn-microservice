package com.example.tourservice.review;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class ReviewRewardTasks {

    public record Task(UUID id, ReviewRewardKind kind, UUID reviewId, UUID orderLegId, UUID userId, int attempts, Instant lease) {}

    private final JdbcTemplate jdbc;

    public ReviewRewardTasks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void enqueue(ReviewRewardKind kind, UUID reviewId, UUID orderLegId, UUID userId, Instant now) {
        jdbc.update("""
                INSERT INTO review_reward_tasks (id, kind, review_id, order_leg_id, user_id, status, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)
                ON CONFLICT (review_id, kind) DO NOTHING
                """, UUID.randomUUID(), kind.name(), reviewId, orderLegId, userId, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
    }

    /** SKIP LOCKED keeps concurrent instances from blocking on, or claiming, the same row; must run in a transaction. */
    public List<Task> claimDue(Instant now, int batch, Instant lease) {
        List<Task> due = jdbc.query("""
                SELECT id, kind, review_id, order_leg_id, user_id, attempts FROM review_reward_tasks
                WHERE status = 'PENDING' AND next_attempt_at <= ?
                ORDER BY next_attempt_at
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """, (rs, i) -> new Task(rs.getObject(1, UUID.class), ReviewRewardKind.valueOf(rs.getString(2)),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getInt(6), lease),
                Timestamp.from(now), batch);
        for (Task task : due) {
            jdbc.update("UPDATE review_reward_tasks SET next_attempt_at = ?, updated_at = ? WHERE id = ?",
                    Timestamp.from(lease), Timestamp.from(now), task.id());
        }
        return due;
    }

    // The next three updates apply only while the caller still holds the lease (next_attempt_at as written at
    // claim time), so a stale worker cannot overwrite a DONE row or a newer lease.
    public boolean markDone(Task task, String outcome, Instant now) {
        return jdbc.update("""
                UPDATE review_reward_tasks SET status = 'DONE', outcome = ?, last_error = NULL, updated_at = ?
                WHERE id = ? AND status = 'PENDING' AND next_attempt_at = ?
                """, outcome, Timestamp.from(now), task.id(), Timestamp.from(task.lease())) > 0;
    }

    public boolean markReviewRequired(Task task, String reason, Instant now) {
        return jdbc.update("""
                UPDATE review_reward_tasks SET status = 'REVIEW_REQUIRED', last_error = ?, updated_at = ?
                WHERE id = ? AND status = 'PENDING' AND next_attempt_at = ?
                """, reason, Timestamp.from(now), task.id(), Timestamp.from(task.lease())) > 0;
    }

    public boolean markRetry(Task task, Instant next, String reason, Instant now) {
        return jdbc.update("""
                UPDATE review_reward_tasks SET attempts = attempts + 1, next_attempt_at = ?, last_error = ?, updated_at = ?
                WHERE id = ? AND status = 'PENDING' AND next_attempt_at = ?
                """, Timestamp.from(next), reason, Timestamp.from(now), task.id(), Timestamp.from(task.lease())) > 0;
    }

    public int purgeDoneBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM review_reward_tasks WHERE status = 'DONE' AND updated_at < ?", Timestamp.from(cutoff));
    }
}
