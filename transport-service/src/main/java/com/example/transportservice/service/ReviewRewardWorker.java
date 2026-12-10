package com.example.transportservice.service;

import com.checkinn.user.grpc.ReviewRewardResult;
import com.example.transportservice.client.UserGrpcClient;
import com.example.transportservice.service.ReviewRewardTasks.Kind;
import com.example.transportservice.service.ReviewRewardTasks.Task;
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
import java.util.function.BooleanSupplier;

/**
 * Each task is claimed in its own transaction that pushes next_attempt_at forward, so the lease starts right
 * before its RPC, other instances skip the task, and a crashed worker's task is due again when the lease ends.
 * The lease value doubles as the owner token for every state change; replays are safe because user-service is
 * idempotent per order leg.
 */
@Component
@Slf4j
@ConditionalOnProperty(name = "review-rewards.worker.enabled", havingValue = "true", matchIfMissing = true)
public class ReviewRewardWorker {
    static final Duration MAX_BACKOFF = Duration.ofHours(1);
    static final Duration PURGE_AFTER = Duration.ofDays(90);
    static final int LEASE_DEADLINE_MARGIN = 3;
    // Only ledger conflicts and malformed ids are permanent; auth errors are rollout gaps that heal.
    private static final Set<Status.Code> PARK_CODES = Set.of(Status.Code.FAILED_PRECONDITION, Status.Code.INVALID_ARGUMENT);
    private static final Set<String> GRANT_OUTCOMES = Set.of("GRANTED", "ALREADY_GRANTED", "BLOCKED_BY_REVOCATION");
    private static final Set<String> REVOKE_OUTCOMES = Set.of("REVOKED", "ALREADY_REVOKED", "NOTHING_TO_REVOKE");

    private final ReviewRewardTasks tasks;
    private final UserGrpcClient users;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int batchSize;
    private final Duration lease;
    private final Duration baseBackoff;

    @Autowired
    public ReviewRewardWorker(ReviewRewardTasks tasks, UserGrpcClient users, PlatformTransactionManager txManager, Clock clock,
                              @Value("${review-rewards.worker.batch-size:20}") int batchSize,
                              @Value("${review-rewards.worker.lease-seconds:120}") long leaseSeconds,
                              @Value("${review-rewards.worker.base-backoff-seconds:30}") long baseBackoffSeconds,
                              @Value("${clients.user-grpc-deadline-ms:5000}") long rpcDeadlineMs) {
        this(tasks, users, txManager, clock, batchSize, Duration.ofSeconds(leaseSeconds),
                Duration.ofSeconds(baseBackoffSeconds), Duration.ofMillis(rpcDeadlineMs));
    }

    ReviewRewardWorker(ReviewRewardTasks tasks, UserGrpcClient users, PlatformTransactionManager txManager, Clock clock,
                       int batchSize, Duration lease, Duration baseBackoff, Duration rpcDeadline) {
        if (batchSize <= 0 || baseBackoff.isNegative() || baseBackoff.isZero()) {
            throw new IllegalStateException("review-rewards.worker batch-size and base-backoff-seconds must be positive");
        }
        if (lease.compareTo(rpcDeadline.multipliedBy(LEASE_DEADLINE_MARGIN)) <= 0) {
            throw new IllegalStateException("review-rewards.worker.lease-seconds must exceed " + LEASE_DEADLINE_MARGIN
                    + " times the user RPC deadline (clients.user-grpc-deadline-ms)");
        }
        this.tasks = tasks;
        this.users = users;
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
                Task task = claimOne();
                if (task == null) return;
                process(task);
            }
        } catch (RuntimeException ex) {
            log.warn("[REVIEW_REWARD] Worker pass failed (type={})", ex.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelayString = "${review-rewards.worker.purge-interval-ms:3600000}", initialDelayString = "${review-rewards.worker.purge-initial-delay-ms:60000}")
    public void purgeScheduled() {
        try {
            purge();
        } catch (RuntimeException ex) {
            log.warn("[REVIEW_REWARD] Purge failed (type={})", ex.getClass().getSimpleName());
        }
    }

    Task claimOne() {
        return tx.execute(status -> {
            Instant now = clock.instant();
            // PostgreSQL stores microseconds; the lease must round-trip exactly to act as the owner token.
            return tasks.claimOne(now, now.plus(lease).truncatedTo(ChronoUnit.MICROS));
        });
    }

    void process(Task claimed) {
        Instant leaseUntil = claimed.nextAttemptAt();
        try {
            ReviewRewardResult result = claimed.kind() == Kind.GRANT
                    ? users.grantReviewReward(claimed.orderLegId(), claimed.userId(), claimed.reviewId())
                    : users.revokeReviewReward(claimed.orderLegId(), claimed.userId(), claimed.reviewId());
            String outcome = result.getOutcome();
            Set<String> expected = claimed.kind() == Kind.GRANT ? GRANT_OUTCOMES : REVOKE_OUTCOMES;
            if (!expected.contains(outcome)) {
                park(claimed, "UNEXPECTED_OUTCOME");
                return;
            }
            if (update(() -> tasks.markDone(claimed.id(), leaseUntil, outcome, clock.instant()))) {
                log.info("[REVIEW_REWARD] done task={} kind={} outcome={}", claimed.id(), claimed.kind(), outcome);
            }
        } catch (StatusRuntimeException ex) {
            Status.Code code = ex.getStatus().getCode();
            String reason = "GRPC_" + code.name();
            if (PARK_CODES.contains(code)) park(claimed, reason);
            else retry(claimed, reason);
        } catch (RuntimeException ex) {
            retry(claimed, "ERROR_" + ex.getClass().getSimpleName());
        }
    }

    private void park(Task claimed, String reason) {
        if (update(() -> tasks.markReviewRequired(claimed.id(), claimed.nextAttemptAt(), reason, clock.instant()))) {
            log.warn("[REVIEW_REWARD] needs review task={} kind={} reason={}", claimed.id(), claimed.kind(), reason);
        }
    }

    private void retry(Task claimed, String reason) {
        Instant now = clock.instant();
        Instant next = now.plus(backoff(claimed.attempts() + 1));
        String truncated = reason.length() <= 64 ? reason : reason.substring(0, 64);
        if (update(() -> tasks.markRetry(claimed.id(), claimed.nextAttemptAt(), next, truncated, now))) {
            log.warn("[REVIEW_REWARD] retry task={} kind={} reason={}", claimed.id(), claimed.kind(), truncated);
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

    private boolean update(BooleanSupplier statement) {
        Boolean changed = tx.execute(status -> statement.getAsBoolean());
        return Boolean.TRUE.equals(changed);
    }
}
