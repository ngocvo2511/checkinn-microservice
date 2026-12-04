package com.example.hotelservice.Review.reward;

import com.checkinn.user.grpc.ReviewRewardResult;
import com.example.hotelservice.Hotel.service.UserGrpcClient;
import io.grpc.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewRewardWorkerTest {
    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");

    private ReviewRewardTaskRepository tasks;
    private UserGrpcClient users;
    private SimpleMeterRegistry registry;
    private ReviewRewardWorker worker;

    @BeforeEach
    void setUp() {
        tasks = mock(ReviewRewardTaskRepository.class);
        users = mock(UserGrpcClient.class);
        registry = new SimpleMeterRegistry();
        worker = new ReviewRewardWorker(tasks, users, new ReviewRewardMetrics(registry, tasks),
                mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC), 10,
                Duration.ofMinutes(2), Duration.ofSeconds(30));
    }

    private ReviewRewardTask task(ReviewRewardKind kind) {
        var task = ReviewRewardTask.pending(kind, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW.minusSeconds(60));
        when(tasks.findById(task.getId())).thenReturn(Optional.of(task));
        return task;
    }

    private double count(ReviewRewardKind kind, String result) {
        var counter = registry.find(ReviewRewardMetrics.COUNTER).tag("kind", kind.name()).tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    @ParameterizedTest
    @ValueSource(strings = {ReviewRewardOutcome.GRANTED, ReviewRewardOutcome.ALREADY_GRANTED, ReviewRewardOutcome.BLOCKED_BY_REVOCATION})
    void grantSuccessStoresTheOutcome(String outcome) {
        var task = task(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(task.getBookingId(), task.getGuestId(), task.getReviewId()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(outcome).setPoints(20).build());
        worker.process(task);
        assertThat(task.getStatus()).isEqualTo(ReviewRewardStatus.DONE);
        assertThat(task.getOutcome()).isEqualTo(outcome);
        assertThat(count(ReviewRewardKind.GRANT, "done")).isEqualTo(1);
    }

    @Test
    void revokeCallsTheRevokeRpc() {
        var task = task(ReviewRewardKind.REVOKE);
        when(users.revokeReviewReward(task.getBookingId(), task.getGuestId(), task.getReviewId()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(ReviewRewardOutcome.REVOKED).build());
        worker.process(task);
        assertThat(task.getStatus()).isEqualTo(ReviewRewardStatus.DONE);
        assertThat(task.getOutcome()).isEqualTo(ReviewRewardOutcome.REVOKED);
        verify(users, never()).grantReviewReward(any(), any(), any());
        assertThat(count(ReviewRewardKind.REVOKE, "done")).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(value = Status.Code.class, names = {"UNAVAILABLE", "DEADLINE_EXCEEDED", "UNIMPLEMENTED", "INTERNAL", "UNKNOWN"})
    void transientAndOldServerErrorsStayPendingWithBackoff(Status.Code code) {
        var task = task(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.fromCode(code)));
        worker.process(task);
        assertThat(task.getStatus()).isEqualTo(ReviewRewardStatus.PENDING);
        assertThat(task.getAttempts()).isEqualTo(1);
        assertThat(task.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(task.getLastError()).isEqualTo("GRPC_" + code.name());
        assertThat(count(ReviewRewardKind.GRANT, "retry")).isEqualTo(1);
    }

    @Test
    void transportFailureWithoutAStatusAlsoRetries() {
        var task = task(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new IllegalStateException("private detail"));
        worker.process(task);
        assertThat(task.getStatus()).isEqualTo(ReviewRewardStatus.PENDING);
        assertThat(task.getLastError()).isEqualTo("ERROR_IllegalStateException").doesNotContain("private");
    }

    @Test
    void backoffDoublesAndIsCappedAtOneHourWithoutAnAttemptLimit() {
        assertThat(worker.backoff(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(worker.backoff(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(worker.backoff(3)).isEqualTo(Duration.ofSeconds(120));
        assertThat(worker.backoff(8)).isEqualTo(Duration.ofSeconds(3600));
        assertThat(worker.backoff(9)).isEqualTo(Duration.ofHours(1));
        assertThat(worker.backoff(10_000)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void repeatedFailuresKeepIncreasingTheDelay() {
        var task = task(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.UNAVAILABLE));
        worker.process(task);
        worker.process(task);
        worker.process(task);
        assertThat(task.getAttempts()).isEqualTo(3);
        assertThat(task.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(120));
        assertThat(task.getStatus()).isEqualTo(ReviewRewardStatus.PENDING);
    }

    @ParameterizedTest
    @EnumSource(value = Status.Code.class, names = {"FAILED_PRECONDITION", "INVALID_ARGUMENT", "PERMISSION_DENIED", "UNAUTHENTICATED"})
    void permanentErrorsParkTheTaskForReview(Status.Code code) {
        var task = task(ReviewRewardKind.REVOKE);
        when(users.revokeReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.fromCode(code)));
        worker.process(task);
        assertThat(task.getStatus()).isEqualTo(ReviewRewardStatus.REVIEW_REQUIRED);
        assertThat(task.getLastError()).isEqualTo("GRPC_" + code.name());
        assertThat(task.getAttempts()).isZero();
        assertThat(count(ReviewRewardKind.REVOKE, "review_required")).isEqualTo(1);
    }

    @Test
    void aTaskResolvedElsewhereIsNotOverwritten() {
        var task = task(ReviewRewardKind.GRANT);
        task.setStatus(ReviewRewardStatus.DONE);
        task.setOutcome(ReviewRewardOutcome.GRANTED);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.FAILED_PRECONDITION));
        worker.process(task);
        assertThat(task.getStatus()).isEqualTo(ReviewRewardStatus.DONE);
    }

    @Test
    void claimLeasesTheTasksSoOtherInstancesAndLaterPassesSkipThem() {
        var due = task(ReviewRewardKind.GRANT);
        when(tasks.claimDue(NOW, 10)).thenReturn(List.of(due));
        var claimed = worker.claim();
        assertThat(claimed).containsExactly(due);
        assertThat(due.getNextAttemptAt()).isEqualTo(NOW.plus(Duration.ofMinutes(2)));
        assertThat(due.getStatus()).isEqualTo(ReviewRewardStatus.PENDING);
    }

    @Test
    void runProcessesClaimedTasksAndPurgesOldDoneTasks() {
        var due = task(ReviewRewardKind.GRANT);
        when(tasks.claimDue(eq(NOW), anyInt())).thenReturn(List.of(due));
        when(users.grantReviewReward(any(), any(), any()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(ReviewRewardOutcome.GRANTED).build());
        worker.run();
        assertThat(due.getStatus()).isEqualTo(ReviewRewardStatus.DONE);
        verify(tasks).purgeDoneBefore(NOW.minus(Duration.ofDays(90)));
    }

    @Test
    void aFailingPassDoesNotEscapeTheScheduler() {
        when(tasks.claimDue(any(), anyInt())).thenThrow(new IllegalStateException("database down"));
        worker.run();
        verify(users, never()).grantReviewReward(any(), any(), any());
    }

    @Test
    void staleGaugeCountsPendingTasksOlderThanOneHour() {
        when(tasks.countPendingCreatedBefore(any())).thenReturn(3L);
        assertThat(registry.get(ReviewRewardMetrics.STALE_GAUGE).gauge().value()).isEqualTo(3.0);
    }

    @Test
    void workerBeanIsPresentByDefaultAndSwitchedOffByProperty() {
        var runner = new ApplicationContextRunner()
                .withBean(ReviewRewardTaskRepository.class, () -> tasks)
                .withBean(UserGrpcClient.class, () -> users)
                .withBean(ReviewRewardMetrics.class, () -> new ReviewRewardMetrics(registry, tasks))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withUserConfiguration(ReviewRewardWorker.class);
        runner.run(context -> assertThat(context).hasSingleBean(ReviewRewardWorker.class));
        runner.withPropertyValues("review-rewards.worker.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(ReviewRewardWorker.class));
        runner.withPropertyValues("review-rewards.worker.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ReviewRewardWorker.class));
    }
}
