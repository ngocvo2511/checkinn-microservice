package com.example.transportservice.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class ReviewRewardTasks {

    public enum Kind { GRANT, REVOKE }

    public record Task(UUID id, Kind kind, UUID reviewId, UUID orderLegId, UUID userId, int attempts, Instant nextAttemptAt) {}

    private static final RowMapper<Task> MAPPER = (rs, n) -> new Task(rs.getObject("id", UUID.class), Kind.valueOf(rs.getString("kind")),
            rs.getObject("review_id", UUID.class), rs.getObject("order_leg_id", UUID.class), rs.getObject("user_id", UUID.class),
            rs.getInt("attempts"), rs.getTimestamp("next_attempt_at").toInstant());

    private final JdbcTemplate jdbc;

    public void enqueue(Kind kind, UUID reviewId, UUID orderLegId, UUID userId, Instant now) {
        jdbc.update("""
                INSERT INTO review_reward_tasks (id, kind, review_id, order_leg_id, user_id, status, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?) ON CONFLICT (review_id, kind) DO NOTHING
                """, UUID.randomUUID(), kind.name(), reviewId, orderLegId, userId, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
    }

    /** SKIP LOCKED keeps concurrent instances from blocking on, or claiming, the same row; must run inside a transaction. */
    public Task claimOne(Instant now, Instant lease) {
        List<Task> due = jdbc.query("""
                SELECT id, kind, review_id, order_leg_id, user_id, attempts, next_attempt_at FROM review_reward_tasks
                WHERE status = 'PENDING' AND next_attempt_at <= ? ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED
                """, MAPPER, Timestamp.from(now));
        if (due.isEmpty()) return null;
        Task task = due.get(0);
        jdbc.update("UPDATE review_reward_tasks SET next_attempt_at = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(lease), Timestamp.from(now), task.id());
        return new Task(task.id(), task.kind(), task.reviewId(), task.orderLegId(), task.userId(), task.attempts(), lease);
    }

    /** The lease written at claim time is the owner token, so a stale worker cannot overwrite a newer state. */
    public boolean markDone(UUID id, Instant lease, String outcome, Instant now) {
        return jdbc.update("""
                UPDATE review_reward_tasks SET status = 'DONE', outcome = ?, last_error = NULL, updated_at = ?
                WHERE id = ? AND status = 'PENDING' AND next_attempt_at = ?
                """, outcome, Timestamp.from(now), id, Timestamp.from(lease)) > 0;
    }

    public boolean markReviewRequired(UUID id, Instant lease, String reason, Instant now) {
        return jdbc.update("""
                UPDATE review_reward_tasks SET status = 'REVIEW_REQUIRED', last_error = ?, updated_at = ?
                WHERE id = ? AND status = 'PENDING' AND next_attempt_at = ?
                """, reason, Timestamp.from(now), id, Timestamp.from(lease)) > 0;
    }

    public boolean markRetry(UUID id, Instant lease, Instant next, String reason, Instant now) {
        return jdbc.update("""
                UPDATE review_reward_tasks SET attempts = attempts + 1, next_attempt_at = ?, last_error = ?, updated_at = ?
                WHERE id = ? AND status = 'PENDING' AND next_attempt_at = ?
                """, Timestamp.from(next), reason, Timestamp.from(now), id, Timestamp.from(lease)) > 0;
    }

    public int purgeDoneBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM review_reward_tasks WHERE status = 'DONE' AND updated_at < ?", Timestamp.from(cutoff));
    }
}
