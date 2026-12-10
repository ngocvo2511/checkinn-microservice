package com.example.tourservice.review;

import com.checkinn.user.grpc.ReviewRewardResult;
import com.example.tourservice.client.UserGrpcClient;
import com.example.tourservice.review.ReviewRewardTasks.Task;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

/**
 * Each task is claimed in its own transaction that pushes next_attempt_at forward, so the lease starts right
 * before its RPC, other instances skip the task, and a crashed worker's task is due again when the lease ends.
 * Replays are safe because user-service keys the ledger on the order leg.
 */
@Component
@Slf4j
@ConditionalOnProperty(name = "review-rewards.worker.enabled", havingValue = "true", matchIfMissing = true)
public class ReviewRewardWorker {
    static final Duration MAX_BACKOFF = Duration.ofHours(1);
    static final Duration PURGE_AFTER = Duration.ofDays(90);
    static final int LEASE_DEADLINE_MARGIN = 3;
    static final String COUNTER = "tour.review_rewards";

    private static final Set<String> GRANT_OUTCOMES = Set.of("GRANTED", "ALREADY_GRANTED", "BLOCKED_BY_REVOCATION");
    private static final Set<String> REVOKE_OUTCOMES = Set.of("REVOKED", "ALREADY_REVOKED", "NOTHING_TO_REVOKE");
    // PERMISSION_DENIED/UNAUTHENTICATED are a rollout gap (user-service not upgraded yet) and heal, so they retry.
    private static final Set<Status.Code> PARK_CODES = Set.of(Status.Code.FAILED_PRECONDITION, Status.Code.INVALID_ARGUMENT);

    private final ReviewRewardTasks tasks;
    private final UserGrpcClient users;
    private final MeterRegistry metrics;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int batchSize;
    private final Duration lease;
    private final Duration baseBackoff;

    @Autowired
    public ReviewRewardWorker(ReviewRewardTasks tasks, UserGrpcClient users, MeterRegistry metrics, TransactionTemplate tx, Clock clock,
                              @Value("${review-rewards.worker.batch-size:20}") int batchSize,
                              @Value("${review-rewards.worker.lease-seconds:120}") long leaseSeconds,
                              @Value("${review-rewards.worker.base-backoff-seconds:30}") long baseBackoffSeconds,
                              @Value("${clients.user-grpc-deadline-ms:5000}") long rpcDeadlineMs) {
        this(tasks, users, metrics, tx, clock, batchSize, Duration.ofSeconds(leaseSeconds),
                Duration.ofSeconds(baseBackoffSeconds), Duration.ofMillis(rpcDeadlineMs));
    }

    ReviewRewardWorker(ReviewRewardTasks tasks, UserGrpcClient users, MeterRegistry metrics, TransactionTemplate tx, Clock clock,
                       int batchSize, Duration lease, Duration baseBackoff, Duration rpcDeadline) {
        if (batchSize <= 0 || baseBackoff.isNegative() || baseBackoff.isZero()) {
            throw new IllegalStateException("review-rewards.worker batch-size and base-backoff-seconds must be positive");
        }
        if (lease.compareTo(rpcDeadline.multipliedBy(LEASE_DEADLINE_MARGIN)) <= 0) {
            throw new IllegalStateException("review-rewards.worker.lease-seconds (" + lease.toSeconds() + ") must exceed "
                    + LEASE_DEADLINE_MARGIN + " times the user RPC deadline (" + rpcDeadline.toMillis() + " ms)");
        }
        this.tasks = tasks;
        this.users = users;
        this.metrics = metrics;
        this.tx = tx;
        this.clock = clock;
        this.batchSize = batchSize;
        this.lease = lease;
        this.baseBackoff = baseBackoff;
    }

    @Scheduled(fixedDelayString = "${review-rewards.worker.interval-ms:5000}", initialDelayString = "${review-rewards.worker.initial-delay-ms:15000}")
    public void run() {
        try {
            for (int i = 0; i < batchSize; i++) {
                Task task = claimOne();
                if (task == null) return;
                process(task);
            }
        } catch (RuntimeException ex) {
            log.warn("Review reward worker pass failed (type={})", ex.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelayString = "${review-rewards.worker.purge-interval-ms:3600000}", initialDelayString = "${review-rewards.worker.purge-initial-delay-ms:60000}")
    public void purgeScheduled() {
        try {
            purge();
        } catch (RuntimeException ex) {
            log.warn("Review reward purge failed (type={})", ex.getClass().getSimpleName());
        }
    }

    Task claimOne() {
        List<Task> claimed = tx.execute(status -> {
            Instant now = clock.instant();
            // PostgreSQL stores microseconds; the lease must round-trip exactly to act as the owner token.
            return tasks.claimDue(now, 1, now.plus(lease).truncatedTo(ChronoUnit.MICROS));
        });
        return claimed == null || claimed.isEmpty() ? null : claimed.getFirst();
    }

    void process(Task task) {
        try {
            ReviewRewardResult result = task.kind() == ReviewRewardKind.GRANT
                    ? users.grantReviewReward(task.orderLegId(), task.userId(), task.reviewId())
                    : users.revokeReviewReward(task.orderLegId(), task.userId(), task.reviewId());
            String outcome = result.getOutcome();
            Set<String> expected = task.kind() == ReviewRewardKind.GRANT ? GRANT_OUTCOMES : REVOKE_OUTCOMES;
            if (!expected.contains(outcome)) {
                park(task, "UNEXPECTED_OUTCOME");
            } else if (update(() -> tasks.markDone(task, outcome, clock.instant()))) {
                count(task, "done");
                log.info("Review reward task done (task={}, kind={}, outcome={})", task.id(), task.kind(), outcome);
            }
        } catch (StatusRuntimeException ex) {
            Status.Code code = ex.getStatus().getCode();
            String reason = "GRPC_" + code.name();
            if (PARK_CODES.contains(code)) park(task, reason);
            else retry(task, reason);
        } catch (RuntimeException ex) {
            retry(task, "ERROR_" + ex.getClass().getSimpleName());
        }
    }

    private void park(Task task, String reason) {
        if (update(() -> tasks.markReviewRequired(task, reason, clock.instant()))) {
            count(task, "review_required");
            log.warn("Review reward task needs review (task={}, kind={}, reason={})", task.id(), task.kind(), reason);
        }
    }

    private void retry(Task task, String reason) {
        Instant now = clock.instant();
        Instant next = now.plus(backoff(task.attempts() + 1));
        String truncated = reason.length() <= 64 ? reason : reason.substring(0, 64);
        if (update(() -> tasks.markRetry(task, next, truncated, now))) {
            count(task, "retry");
            log.warn("Review reward task will retry (task={}, kind={}, reason={})", task.id(), task.kind(), truncated);
        }
    }

    Duration backoff(int attempts) {
        long factor = 1L << Math.min(Math.max(attempts - 1, 0), 20);
        Duration delay = baseBackoff.multipliedBy(factor);
        return delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay;
    }

    void purge() {
        tx.executeWithoutResult(status -> tasks.purgeDoneBefore(clock.instant().minus(PURGE_AFTER)));
    }

    private void count(Task task, String result) {
        metrics.counter(COUNTER, "kind", task.kind().name(), "result", result).increment();
    }

    private boolean update(java.util.function.BooleanSupplier statement) {
        Boolean changed = tx.execute(status -> statement.getAsBoolean());
        return Boolean.TRUE.equals(changed);
    }
}
