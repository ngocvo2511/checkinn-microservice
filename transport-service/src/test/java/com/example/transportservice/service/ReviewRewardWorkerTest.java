package com.example.transportservice.service;

import com.checkinn.user.grpc.ReviewRewardResult;
import com.example.transportservice.client.UserGrpcClient;
import com.example.transportservice.service.ReviewRewardTasks.Kind;
import com.example.transportservice.service.ReviewRewardTasks.Task;
import com.example.transportservice.support.TransportDatabase;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

@Testcontainers(disabledWithoutDocker = true)
class ReviewRewardWorkerTest {

    private TransportDatabase db;
    private ReviewRewardTasks tasks;
    private UserGrpcClient users;
    private ReviewRewardWorker worker;
    private DataSourceTransactionManager txManager;

    @BeforeEach
    void setUp() throws Exception {
        db = new TransportDatabase();
        txManager = new DataSourceTransactionManager(db.jdbc.getDataSource());
        tasks = new ReviewRewardTasks(db.jdbc);
        users = mock(UserGrpcClient.class);
        worker = new ReviewRewardWorker(tasks, users, txManager, db.clock, 20, 120, 30, 5000);
    }

    private UUID enqueue(Kind kind) {
        UUID review = UUID.randomUUID();
        tasks.enqueue(kind, review, UUID.randomUUID(), UUID.randomUUID(), db.clock.instant());
        return review;
    }

    private String field(UUID review, String column) {
        return db.jdbc.queryForObject("SELECT " + column + "::text FROM review_reward_tasks WHERE review_id = ?", String.class, review);
    }

    private static ReviewRewardResult result(String outcome) {
        return ReviewRewardResult.newBuilder().setOutcome(outcome).build();
    }

    @Test
    void grantAndRevokeTasksCompleteAndCarryTheOrderLegSubject() {
        UUID grant = enqueue(Kind.GRANT);
        UUID revoke = enqueue(Kind.REVOKE);
        doReturn(result("GRANTED")).when(users).grantReviewReward(any(), any(), any());
        doReturn(result("REVOKED")).when(users).revokeReviewReward(any(), any(), any());

        worker.run();

        assertThat(field(grant, "status")).isEqualTo("DONE");
        assertThat(field(grant, "outcome")).isEqualTo("GRANTED");
        assertThat(field(revoke, "status")).isEqualTo("DONE");
        verify(users).grantReviewReward(any(), any(), any());
        verify(users).revokeReviewReward(any(), any(), any());
    }

    @Test
    void transientAndAuthErrorsRetryWithCappedBackoff() {
        UUID review = enqueue(Kind.GRANT);
        doThrow(new StatusRuntimeException(Status.PERMISSION_DENIED)).when(users).grantReviewReward(any(), any(), any());

        worker.run();
        assertThat(field(review, "status")).isEqualTo("PENDING");
        assertThat(field(review, "attempts")).isEqualTo("1");
        assertThat(field(review, "last_error")).isEqualTo("GRPC_PERMISSION_DENIED");

        worker.run();
        assertThat(field(review, "attempts")).isEqualTo("1");

        for (int i = 0; i < 12; i++) {
            db.clock.advance(Duration.ofHours(2));
            worker.run();
        }
        Instant next = db.jdbc.queryForObject("SELECT next_attempt_at FROM review_reward_tasks WHERE review_id = ?", java.sql.Timestamp.class, review).toInstant();
        assertThat(Duration.between(db.clock.instant(), next)).isLessThanOrEqualTo(Duration.ofHours(1));
        assertThat(worker.backoff(50)).isEqualTo(Duration.ofHours(1));
        assertThat(worker.backoff(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(worker.backoff(2)).isEqualTo(Duration.ofSeconds(60));

        doReturn(result("ALREADY_GRANTED")).when(users).grantReviewReward(any(), any(), any());
        db.clock.advance(Duration.ofHours(2));
        worker.run();
        assertThat(field(review, "status")).isEqualTo("DONE");
    }

    @Test
    void permanentErrorsAndUnexpectedOutcomesNeedReview() {
        UUID precondition = enqueue(Kind.GRANT);
        doThrow(new StatusRuntimeException(Status.FAILED_PRECONDITION)).when(users).grantReviewReward(any(), any(), any());
        worker.run();
        assertThat(field(precondition, "status")).isEqualTo("REVIEW_REQUIRED");
        assertThat(field(precondition, "last_error")).isEqualTo("GRPC_FAILED_PRECONDITION");

        UUID invalid = enqueue(Kind.GRANT);
        doThrow(new StatusRuntimeException(Status.INVALID_ARGUMENT)).when(users).grantReviewReward(any(), any(), any());
        worker.run();
        assertThat(field(invalid, "status")).isEqualTo("REVIEW_REQUIRED");

        UUID wrongOutcome = enqueue(Kind.GRANT);
        doReturn(result("REVOKED")).when(users).grantReviewReward(any(), any(), any());
        worker.run();
        assertThat(field(wrongOutcome, "status")).isEqualTo("REVIEW_REQUIRED");
        assertThat(field(wrongOutcome, "last_error")).isEqualTo("UNEXPECTED_OUTCOME");
    }

    @Test
    void concurrentClaimsNeverShareATask() throws Exception {
        for (int i = 0; i < 8; i++) enqueue(Kind.GRANT);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Task>> claims = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            claims.add(pool.submit(() -> {
                start.await();
                return new org.springframework.transaction.support.TransactionTemplate(txManager).execute(
                        s -> {
                            Task t = tasks.claimOne(db.clock.instant(), db.clock.instant().plusSeconds(120));
                            sleep();
                            return t;
                        });
            }));
        }
        start.countDown();
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        for (Future<Task> f : claims) {
            Task t = f.get();
            assertThat(t).isNotNull();
            assertThat(ids.add(t.id())).isTrue();
        }
        pool.shutdown();
    }

    private static void sleep() {
        try {
            Thread.sleep(150);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void staleWorkerCannotOverwriteANewerLease() {
        UUID review = enqueue(Kind.GRANT);
        Task first = worker.claimOne();
        db.clock.advance(Duration.ofMinutes(5));
        Task second = worker.claimOne();
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(tasks.markDone(first.id(), first.nextAttemptAt(), "GRANTED", db.clock.instant())).isFalse();
        assertThat(tasks.markDone(second.id(), second.nextAttemptAt(), "GRANTED", db.clock.instant())).isTrue();
        assertThat(field(review, "status")).isEqualTo("DONE");
    }

    @Test
    void purgeRemovesOnlyOldDoneTasks() {
        UUID done = enqueue(Kind.GRANT);
        UUID pending = enqueue(Kind.REVOKE);
        doReturn(result("GRANTED")).when(users).grantReviewReward(any(), any(), any());
        doThrow(new StatusRuntimeException(Status.UNAVAILABLE)).when(users).revokeReviewReward(any(), any(), any());
        worker.run();
        worker.purge();
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks", Integer.class)).isEqualTo(2);
        db.clock.advance(Duration.ofDays(91));
        worker.purge();
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks WHERE review_id = ?", Integer.class, done)).isZero();
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks WHERE review_id = ?", Integer.class, pending)).isEqualTo(1);
    }

    @Test
    void leaseMustExceedRpcDeadlineMargin() {
        assertThatThrownBy(() -> new ReviewRewardWorker(tasks, users, txManager, db.clock, 20, 10, 30, 5000))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(users);
    }

    @Test
    void offSwitchRemovesTheWorkerBean() {
        var runner = new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withBean(ReviewRewardTasks.class, () -> tasks)
                .withBean(UserGrpcClient.class, () -> users)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> txManager)
                .withBean(java.time.Clock.class, () -> db.clock)
                .withUserConfiguration(ReviewRewardWorker.class);
        runner.withPropertyValues("review-rewards.worker.enabled=false").run(ctx -> assertThat(ctx).doesNotHaveBean(ReviewRewardWorker.class));
        runner.run(ctx -> assertThat(ctx).hasSingleBean(ReviewRewardWorker.class));
        verify(users, never()).grantReviewReward(any(), any(), any());
    }
}
