package com.example.hotelservice.Review.reward;

import com.example.hotelservice.Hotel.service.UserGrpcClient;
import com.checkinn.user.grpc.ReviewRewardResult;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Claiming takes a lease instead of holding the row lock across the RPC: the claim transaction pushes
 * next_attempt_at forward, so other instances skip the task and a crashed worker's task becomes due again
 * when the lease runs out. Replays are safe because user-service is idempotent per booking.
 */
@Component
@Slf4j
@ConditionalOnProperty(name = "review-rewards.worker.enabled", havingValue = "true", matchIfMissing = true)
public class ReviewRewardWorker {
    static final Duration MAX_BACKOFF = Duration.ofHours(1);
    static final Duration PURGE_AFTER = Duration.ofDays(90);
    private static final Set<Status.Code> PARK_CODES = Set.of(Status.Code.FAILED_PRECONDITION,
            Status.Code.INVALID_ARGUMENT, Status.Code.PERMISSION_DENIED, Status.Code.UNAUTHENTICATED);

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
                              @Value("${review-rewards.worker.base-backoff-seconds:30}") long baseBackoffSeconds) {
        this(tasks, users, metrics, txManager, Clock.systemUTC(), batchSize,
                Duration.ofSeconds(leaseSeconds), Duration.ofSeconds(baseBackoffSeconds));
    }

    ReviewRewardWorker(ReviewRewardTaskRepository tasks, UserGrpcClient users, ReviewRewardMetrics metrics,
                       PlatformTransactionManager txManager, Clock clock, int batchSize, Duration lease, Duration baseBackoff) {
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
            for (ReviewRewardTask task : claim()) {
                process(task);
            }
            purge();
        } catch (RuntimeException ex) {
            log.warn("Review reward worker pass failed (type={})", ex.getClass().getSimpleName());
        }
    }

    List<ReviewRewardTask> claim() {
        return tx.execute(status -> {
            Instant now = clock.instant();
            List<ReviewRewardTask> due = tasks.claimDue(now, batchSize);
            due.forEach(task -> {
                task.setNextAttemptAt(now.plus(lease));
                task.setUpdatedAt(now);
            });
            return due;
        });
    }

    void process(ReviewRewardTask claimed) {
        UUID id = claimed.getId();
        ReviewRewardKind kind = claimed.getKind();
        try {
            ReviewRewardResult result = kind == ReviewRewardKind.GRANT
                    ? users.grantReviewReward(claimed.getBookingId(), claimed.getGuestId(), claimed.getReviewId())
                    : users.revokeReviewReward(claimed.getBookingId(), claimed.getGuestId(), claimed.getReviewId());
            complete(id, task -> {
                task.setStatus(ReviewRewardStatus.DONE);
                task.setOutcome(result.getOutcome());
                task.setLastError(null);
            });
            metrics.record(kind, "done");
            log.info("Review reward task done (task={}, kind={}, outcome={})", id, kind, result.getOutcome());
        } catch (StatusRuntimeException ex) {
            Status.Code code = ex.getStatus().getCode();
            if (PARK_CODES.contains(code)) {
                park(id, kind, "GRPC_" + code.name());
            } else {
                retry(id, kind, "GRPC_" + code.name());
            }
        } catch (RuntimeException ex) {
            retry(id, kind, "ERROR_" + ex.getClass().getSimpleName());
        }
    }

    private void park(UUID id, ReviewRewardKind kind, String reason) {
        complete(id, task -> {
            task.setStatus(ReviewRewardStatus.REVIEW_REQUIRED);
            task.setLastError(truncate(reason));
        });
        metrics.record(kind, "review_required");
        log.warn("Review reward task needs review (task={}, kind={}, reason={})", id, kind, reason);
    }

    private void retry(UUID id, ReviewRewardKind kind, String reason) {
        Instant now = clock.instant();
        complete(id, task -> {
            task.setAttempts(task.getAttempts() + 1);
            task.setNextAttemptAt(now.plus(backoff(task.getAttempts())));
            task.setLastError(truncate(reason));
        });
        metrics.record(kind, "retry");
        log.warn("Review reward task will retry (task={}, kind={}, reason={})", id, kind, reason);
    }

    Duration backoff(int attempts) {
        long factor = 1L << Math.min(Math.max(attempts - 1, 0), 20);
        Duration delay = baseBackoff.multipliedBy(factor);
        return delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay;
    }

    void purge() {
        tx.executeWithoutResult(status -> tasks.purgeDoneBefore(clock.instant().minus(PURGE_AFTER)));
    }

    private void complete(UUID id, java.util.function.Consumer<ReviewRewardTask> change) {
        tx.executeWithoutResult(status -> tasks.findById(id)
                .filter(task -> task.getStatus() == ReviewRewardStatus.PENDING)
                .ifPresent(task -> {
                    change.accept(task);
                    task.setUpdatedAt(clock.instant());
                }));
    }

    private static String truncate(String value) {
        return value.length() <= 64 ? value : value.substring(0, 64);
    }
}
