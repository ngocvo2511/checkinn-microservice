package com.example.hotelservice.Review.reward;

import com.checkinn.user.grpc.ReviewRewardResult;
import com.example.hotelservice.Hotel.service.UserGrpcClient;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

/**
 * Each task is claimed in its own transaction that pushes next_attempt_at forward, so the lease starts right
 * before its RPC, other instances skip the task, and a crashed worker's task is due again when the lease ends.
 * The lease value doubles as the owner token for every state change; replays are safe because user-service is
 * idempotent per booking.
 */
@Component
@Slf4j
@ConditionalOnProperty(name = "review-rewards.worker.enabled", havingValue = "true", matchIfMissing = true)
public class ReviewRewardWorker {
    static final Duration MAX_BACKOFF = Duration.ofHours(1);
    static final Duration PURGE_AFTER = Duration.ofDays(90);
    static final int LEASE_DEADLINE_MARGIN = 3;
    // Only ledger conflicts and malformed ids are permanent; auth errors are deployment/config gaps that heal.
    private static final Set<Status.Code> PARK_CODES = Set.of(Status.Code.FAILED_PRECONDITION, Status.Code.INVALID_ARGUMENT);

    private final ReviewRewardTaskRepository tasks;
    private final UserGrpcClient users;
    private final ReviewRewardMetrics metrics;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int batchSize;
    private final Duration lease;
    private final Duration baseBackoff;

    @Autowired
    public ReviewRewardWorker(ReviewRewardTaskRepository tasks, UserGrpcClient users, ReviewRewardMetrics metrics,
                              PlatformTransactionManager txManager,
                              @Value("${review-rewards.worker.batch-size:20}") int batchSize,
                              @Value("${review-rewards.worker.lease-seconds:120}") long leaseSeconds,
                              @Value("${review-rewards.worker.base-backoff-seconds:30}") long baseBackoffSeconds,
                              @Value("${clients.user-grpc-deadline-ms:5000}") long rpcDeadlineMs) {
        this(tasks, users, metrics, txManager, Clock.systemUTC(), batchSize,
                Duration.ofSeconds(leaseSeconds), Duration.ofSeconds(baseBackoffSeconds), Duration.ofMillis(rpcDeadlineMs));
    }

    ReviewRewardWorker(ReviewRewardTaskRepository tasks, UserGrpcClient users, ReviewRewardMetrics metrics,
                       PlatformTransactionManager txManager, Clock clock, int batchSize, Duration lease,
                       Duration baseBackoff, Duration rpcDeadline) {
        if (batchSize <= 0 || baseBackoff.isNegative() || baseBackoff.isZero()) {
            throw new IllegalStateException("review-rewards.worker batch-size and base-backoff-seconds must be positive");
        }
        if (lease.compareTo(rpcDeadline.multipliedBy(LEASE_DEADLINE_MARGIN)) <= 0) {
            throw new IllegalStateException("review-rewards.worker.lease-seconds (" + lease.toSeconds()
                    + ") must exceed " + LEASE_DEADLINE_MARGIN + " times the user RPC deadline ("
                    + rpcDeadline.toMillis() + " ms, clients.user-grpc-deadline-ms)");
        }
        this.tasks = tasks;
        this.users = users;
        this.metrics = metrics;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.batchSize = batchSize;
        this.lease = lease;
        this.baseBackoff = baseBackoff;
    }

    @Scheduled(fixedDelayString = "${review-rewards.worker.interval-ms:5000}", initialDelayString = "${review-rewards.worker.initial-delay-ms:15000}")
    public void run() {
        try {
            for (int i = 0; i < batchSize; i++) {
                ReviewRewardTask task = claimOne();
                if (task == null) {
                    return;
                }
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

    ReviewRewardTask claimOne() {
        return tx.execute(status -> {
            Instant now = clock.instant();
            var due = tasks.claimDue(now, 1);
            if (due.isEmpty()) {
                return null;
            }
            ReviewRewardTask task = due.get(0);
            // PostgreSQL stores microseconds; the lease must round-trip exactly to act as the owner token.
            task.setNextAttemptAt(now.plus(lease).truncatedTo(ChronoUnit.MICROS));
            task.setUpdatedAt(now);
            return task;
        });
    }

    void process(ReviewRewardTask claimed) {
        UUID id = claimed.getId();
        ReviewRewardKind kind = claimed.getKind();
        Instant leaseUntil = claimed.getNextAttemptAt();
        try {
            ReviewRewardResult result = kind == ReviewRewardKind.GRANT
                    ? users.grantReviewReward(claimed.getBookingId(), claimed.getGuestId(), claimed.getReviewId())
                    : users.revokeReviewReward(claimed.getBookingId(), claimed.getGuestId(), claimed.getReviewId());
            String outcome = result.getOutcome();
            Set<String> expected = kind == ReviewRewardKind.GRANT
                    ? ReviewRewardOutcome.GRANT_OUTCOMES : ReviewRewardOutcome.REVOKE_OUTCOMES;
            if (!expected.contains(outcome)) {
                park(id, kind, leaseUntil, "UNEXPECTED_OUTCOME");
                return;
            }
            if (update(() -> tasks.markDone(id, leaseUntil, outcome, clock.instant()))) {
                metrics.record(kind, "done");
                log.info("Review reward task done (task={}, kind={}, outcome={})", id, kind, outcome);
            }
        } catch (StatusRuntimeException ex) {
            Status.Code code = ex.getStatus().getCode();
            String reason = "GRPC_" + code.name();
            if (PARK_CODES.contains(code)) {
                park(id, kind, leaseUntil, reason);
            } else {
                retry(claimed, reason);
            }
        } catch (RuntimeException ex) {
            retry(claimed, "ERROR_" + ex.getClass().getSimpleName());
        }
    }

    private void park(UUID id, ReviewRewardKind kind, Instant leaseUntil, String reason) {
        if (update(() -> tasks.markReviewRequired(id, leaseUntil, reason, clock.instant()))) {
            metrics.record(kind, "review_required");
            log.warn("Review reward task needs review (task={}, kind={}, reason={})", id, kind, reason);
        }
    }

    private void retry(ReviewRewardTask claimed, String reason) {
        Instant now = clock.instant();
        Instant next = now.plus(backoff(claimed.getAttempts() + 1));
        String truncated = reason.length() <= 64 ? reason : reason.substring(0, 64);
        if (update(() -> tasks.markRetry(claimed.getId(), claimed.getNextAttemptAt(), next, truncated, now))) {
            metrics.record(claimed.getKind(), "retry");
            log.warn("Review reward task will retry (task={}, kind={}, reason={})", claimed.getId(), claimed.getKind(), truncated);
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

    private boolean update(java.util.function.IntSupplier statement) {
        Integer changed = tx.execute(status -> statement.getAsInt());
        return changed != null && changed > 0;
    }
}
