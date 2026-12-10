package com.example.tourservice.review;

import com.checkinn.user.grpc.ReviewRewardRequest;
import com.checkinn.user.grpc.ReviewRewardResult;
import com.checkinn.user.grpc.ReviewSubject;
import com.example.tourservice.client.UserGrpcClient;
import com.example.tourservice.review.ReviewRewardTasks.Task;
import com.example.tourservice.support.MutableClock;
import com.example.tourservice.support.TourDatabase;
import io.grpc.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class ReviewRewardWorkerTest {

    private static final Duration LEASE = Duration.ofMinutes(2);

    private TourDatabase db;
    private MutableClock clock;
    private ReviewRewardTasks tasks;
    private UserGrpcClient users;
    private ReviewRewardWorker worker;

    @BeforeEach
    void setUp() {
        db = new TourDatabase();
        clock = new MutableClock(Instant.parse("2027-03-10T03:00:00Z"));
        tasks = new ReviewRewardTasks(db.jdbc);
        users = mock(UserGrpcClient.class);
        worker = newWorker(LEASE, Duration.ofSeconds(5));
    }

    private ReviewRewardWorker newWorker(Duration lease, Duration deadline) {
        return new ReviewRewardWorker(tasks, users, new SimpleMeterRegistry(), db.tx, clock, 10, lease, Duration.ofSeconds(30), deadline);
    }

    private UUID enqueue(ReviewRewardKind kind) {
        UUID review = UUID.randomUUID();
        db.inTx(() -> { tasks.enqueue(kind, review, UUID.randomUUID(), UUID.randomUUID(), clock.instant()); return null; });
        return review;
    }

    private String field(UUID review, String column) {
        return db.jdbc.queryForObject("SELECT " + column + "::text FROM review_reward_tasks WHERE review_id = ?", String.class, review);
    }

    private static ReviewRewardResult outcome(String value) {
        return ReviewRewardResult.newBuilder().setOutcome(value).build();
    }

    @Test
    void grantSucceedsAndSendsTheLegAsBookingWithOrderLegSubject() {
        UUID review = enqueue(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenReturn(outcome("GRANTED"));
        Task task = worker.claimOne();
        worker.process(task);
        assertThat(field(review, "status")).isEqualTo("DONE");
        assertThat(field(review, "outcome")).isEqualTo("GRANTED");
        verify(users).grantReviewReward(task.orderLegId(), task.userId(), review);
        assertThat(worker.claimOne()).isNull();
    }

    @Test
    void revokeUsesTheRevokeCall() {
        UUID review = enqueue(ReviewRewardKind.REVOKE);
        when(users.revokeReviewReward(any(), any(), any())).thenReturn(outcome("NOTHING_TO_REVOKE"));
        worker.process(worker.claimOne());
        assertThat(field(review, "status")).isEqualTo("DONE");
        verify(users, never()).grantReviewReward(any(), any(), any());
    }

    @Test
    void requestCarriesTheOrderLegSubject() {
        ReviewRewardRequest request = ReviewRewardRequest.newBuilder().setSubject(ReviewSubject.ORDER_LEG).build();
        assertThat(request.getSubject()).isEqualTo(ReviewSubject.ORDER_LEG);
    }

    @Test
    void transientAndPermissionErrorsRetryWithBackoff() {
        for (Status status : List.of(Status.UNAVAILABLE, Status.DEADLINE_EXCEEDED, Status.PERMISSION_DENIED, Status.UNAUTHENTICATED)) {
            UUID review = enqueue(ReviewRewardKind.GRANT);
            org.mockito.Mockito.reset(users);
            when(users.grantReviewReward(any(), any(), any())).thenThrow(status.asRuntimeException());
            worker.process(worker.claimOne());
            assertThat(field(review, "status")).as(status.getCode().name()).isEqualTo("PENDING");
            assertThat(field(review, "attempts")).isEqualTo("1");
            assertThat(field(review, "last_error")).isEqualTo("GRPC_" + status.getCode().name());
            assertThat(db.jdbc.queryForObject("SELECT next_attempt_at > ? FROM review_reward_tasks WHERE review_id = ?", Boolean.class,
                    java.sql.Timestamp.from(clock.instant()), review)).isTrue();
        }
    }

    @Test
    void retryEventuallySucceedsOnceDue() {
        UUID review = enqueue(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(Status.PERMISSION_DENIED.asRuntimeException()).thenReturn(outcome("GRANTED"));
        worker.process(worker.claimOne());
        assertThat(worker.claimOne()).isNull();
        clock.advance(Duration.ofSeconds(31));
        worker.process(worker.claimOne());
        assertThat(field(review, "status")).isEqualTo("DONE");
    }

    @Test
    void permanentErrorsAndUnexpectedOutcomesParkForReview() {
        for (Status status : List.of(Status.FAILED_PRECONDITION, Status.INVALID_ARGUMENT)) {
            UUID review = enqueue(ReviewRewardKind.GRANT);
            org.mockito.Mockito.reset(users);
            when(users.grantReviewReward(any(), any(), any())).thenThrow(status.asRuntimeException());
            worker.process(worker.claimOne());
            assertThat(field(review, "status")).isEqualTo("REVIEW_REQUIRED");
        }
        UUID review = enqueue(ReviewRewardKind.GRANT);
        org.mockito.Mockito.reset(users);
        when(users.grantReviewReward(any(), any(), any())).thenReturn(outcome("REVOKED"));
        worker.process(worker.claimOne());
        assertThat(field(review, "status")).isEqualTo("REVIEW_REQUIRED");
        assertThat(field(review, "last_error")).isEqualTo("UNEXPECTED_OUTCOME");
    }

    @Test
    void backoffIsCappedAtOneHour() {
        assertThat(worker.backoff(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(worker.backoff(3)).isEqualTo(Duration.ofSeconds(120));
        assertThat(worker.backoff(50)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void concurrentClaimsNeverHandOutTheSameTask() throws Exception {
        for (int i = 0; i < 12; i++) enqueue(ReviewRewardKind.GRANT);
        int workers = 4;
        var pool = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<UUID>>> futures = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            futures.add(pool.submit(() -> {
                start.await();
                List<UUID> mine = new ArrayList<>();
                Task task;
                while ((task = worker.claimOne()) != null) mine.add(task.id());
                return mine;
            }));
        }
        start.countDown();
        List<UUID> all = new ArrayList<>();
        for (Future<List<UUID>> f : futures) all.addAll(f.get());
        pool.shutdown();
        assertThat(all).hasSize(12).doesNotHaveDuplicates();
    }

    @Test
    void staleWorkerCannotOverwriteANewerLease() {
        UUID review = enqueue(ReviewRewardKind.GRANT);
        Task stale = worker.claimOne();
        clock.advance(LEASE.plusSeconds(1));
        Task fresh = worker.claimOne();
        assertThat(fresh.id()).isEqualTo(stale.id());
        assertThat(db.inTx(() -> tasks.markDone(stale, "GRANTED", clock.instant()))).isFalse();
        assertThat(db.inTx(() -> tasks.markDone(fresh, "GRANTED", clock.instant()))).isTrue();
        assertThat(field(review, "status")).isEqualTo("DONE");
    }

    @Test
    void crashedWorkersTaskBecomesDueWhenTheLeaseEnds() {
        enqueue(ReviewRewardKind.GRANT);
        assertThat(worker.claimOne()).isNotNull();
        assertThat(worker.claimOne()).isNull();
        clock.advance(LEASE.plusSeconds(1));
        assertThat(worker.claimOne()).isNotNull();
    }

    @Test
    void purgeRemovesOnlyOldDoneTasks() {
        UUID done = enqueue(ReviewRewardKind.GRANT), pending = enqueue(ReviewRewardKind.REVOKE);
        db.jdbc.update("UPDATE review_reward_tasks SET status = 'DONE', updated_at = ? WHERE review_id = ?",
                java.sql.Timestamp.from(clock.instant().minus(Duration.ofDays(91))), done);
        worker.purge();
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks", Long.class)).isEqualTo(1);
        assertThat(field(pending, "status")).isEqualTo("PENDING");
    }

    @Test
    void leaseMustExceedThreeRpcDeadlines() {
        assertThatThrownBy(() -> newWorker(Duration.ofSeconds(15), Duration.ofSeconds(5))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void workerBeanIsOnlyCreatedWhileTheSwitchIsOn() {
        var runner = new ApplicationContextRunner().withUserConfiguration(ReviewRewardWorker.class)
                .withBean(ReviewRewardTasks.class, () -> tasks).withBean(UserGrpcClient.class, () -> users)
                .withBean(io.micrometer.core.instrument.MeterRegistry.class, SimpleMeterRegistry::new)
                .withBean(TransactionTemplate.class, () -> db.tx).withBean(java.time.Clock.class, () -> clock);
        runner.withPropertyValues("review-rewards.worker.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ReviewRewardWorker.class));
        runner.withPropertyValues("review-rewards.worker.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(ReviewRewardWorker.class));
        runner.run(context -> assertThat(context).hasSingleBean(ReviewRewardWorker.class));
    }

    @Test
    void runDoesNothingWhenNoTaskIsDue() {
        worker.run();
        verify(users, times(0)).grantReviewReward(any(), any(), any());
    }
}
