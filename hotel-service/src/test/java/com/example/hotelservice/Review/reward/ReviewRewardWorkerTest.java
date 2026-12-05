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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    private static final Duration LEASE = Duration.ofMinutes(2);

    @BeforeEach
    void setUp() {
        tasks = mock(ReviewRewardTaskRepository.class);
        users = mock(UserGrpcClient.class);
        registry = new SimpleMeterRegistry();
        worker = newWorker(LEASE, Duration.ofSeconds(5));
    }

    private ReviewRewardWorker newWorker(Duration lease, Duration deadline) {
        return new ReviewRewardWorker(tasks, users, new ReviewRewardMetrics(registry, tasks),
                mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC), 10, lease, Duration.ofSeconds(30), deadline);
    }

    private ReviewRewardTask leased(ReviewRewardKind kind) {
        var task = ReviewRewardTask.pending(kind, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW.minusSeconds(60));
        task.setNextAttemptAt(NOW.plus(LEASE));
        return task;
    }

    private double count(ReviewRewardKind kind, String result) {
        var counter = registry.find(ReviewRewardMetrics.COUNTER).tag("kind", kind.name()).tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    @ParameterizedTest
    @ValueSource(strings = {ReviewRewardOutcome.GRANTED, ReviewRewardOutcome.ALREADY_GRANTED, ReviewRewardOutcome.BLOCKED_BY_REVOCATION})
    void grantSuccessStoresTheOutcome(String outcome) {
        var task = leased(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(task.getBookingId(), task.getGuestId(), task.getReviewId()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(outcome).setPoints(20).build());
        when(tasks.markDone(task.getId(), task.getNextAttemptAt(), outcome, NOW)).thenReturn(1);
        worker.process(task);
        verify(tasks).markDone(task.getId(), task.getNextAttemptAt(), outcome, NOW);
        assertThat(count(ReviewRewardKind.GRANT, "done")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {ReviewRewardOutcome.REVOKED, ReviewRewardOutcome.ALREADY_REVOKED, ReviewRewardOutcome.NOTHING_TO_REVOKE})
    void revokeCallsTheRevokeRpc(String outcome) {
        var task = leased(ReviewRewardKind.REVOKE);
        when(users.revokeReviewReward(task.getBookingId(), task.getGuestId(), task.getReviewId()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(outcome).build());
        when(tasks.markDone(any(), any(), anyString(), any())).thenReturn(1);
        worker.process(task);
        verify(tasks).markDone(task.getId(), task.getNextAttemptAt(), outcome, NOW);
        verify(users, never()).grantReviewReward(any(), any(), any());
        assertThat(count(ReviewRewardKind.REVOKE, "done")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {ReviewRewardOutcome.REVOKED, "", "SOMETHING_NEW"})
    void anOutcomeThatDoesNotMatchTheKindIsParked(String outcome) {
        var task = leased(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenReturn(ReviewRewardResult.newBuilder().setOutcome(outcome).build());
        when(tasks.markReviewRequired(any(), any(), anyString(), any())).thenReturn(1);
        worker.process(task);
        verify(tasks).markReviewRequired(task.getId(), task.getNextAttemptAt(), "UNEXPECTED_OUTCOME", NOW);
        verify(tasks, never()).markDone(any(), any(), anyString(), any());
    }

    @ParameterizedTest
    @EnumSource(value = Status.Code.class, names = {"UNAVAILABLE", "DEADLINE_EXCEEDED", "UNIMPLEMENTED", "INTERNAL", "UNKNOWN", "PERMISSION_DENIED", "UNAUTHENTICATED"})
    void transientAuthAndOldServerErrorsStayPendingWithBackoff(Status.Code code) {
        var task = leased(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.fromCode(code)));
        when(tasks.markRetry(any(), any(), any(), anyString(), any())).thenReturn(1);
        worker.process(task);
        verify(tasks).markRetry(task.getId(), task.getNextAttemptAt(), NOW.plusSeconds(30), "GRPC_" + code.name(), NOW);
        verify(tasks, never()).markReviewRequired(any(), any(), anyString(), any());
        assertThat(count(ReviewRewardKind.GRANT, "retry")).isEqualTo(1);
    }

    @Test
    void transportFailureWithoutAStatusAlsoRetriesWithoutLeakingDetail() {
        var task = leased(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new IllegalStateException("private detail"));
        when(tasks.markRetry(any(), any(), any(), anyString(), any())).thenReturn(1);
        worker.process(task);
        verify(tasks).markRetry(task.getId(), task.getNextAttemptAt(), NOW.plusSeconds(30), "ERROR_IllegalStateException", NOW);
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
    void laterAttemptsUseALongerDelay() {
        var task = leased(ReviewRewardKind.GRANT);
        task.setAttempts(2);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.UNAVAILABLE));
        when(tasks.markRetry(any(), any(), any(), anyString(), any())).thenReturn(1);
        worker.process(task);
        verify(tasks).markRetry(task.getId(), task.getNextAttemptAt(), NOW.plusSeconds(120), "GRPC_UNAVAILABLE", NOW);
    }

    @ParameterizedTest
    @EnumSource(value = Status.Code.class, names = {"FAILED_PRECONDITION", "INVALID_ARGUMENT"})
    void permanentErrorsParkTheTaskForReview(Status.Code code) {
        var task = leased(ReviewRewardKind.REVOKE);
        when(users.revokeReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.fromCode(code)));
        when(tasks.markReviewRequired(any(), any(), anyString(), any())).thenReturn(1);
        worker.process(task);
        verify(tasks).markReviewRequired(task.getId(), task.getNextAttemptAt(), "GRPC_" + code.name(), NOW);
        assertThat(count(ReviewRewardKind.REVOKE, "review_required")).isEqualTo(1);
    }

    @Test
    void aStaleWorkerThatLostTheLeaseRecordsNoMetric() {
        var task = leased(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(ReviewRewardOutcome.GRANTED).build());
        when(tasks.markDone(any(), any(), anyString(), any())).thenReturn(0);
        worker.process(task);
        assertThat(count(ReviewRewardKind.GRANT, "done")).isZero();
    }

    @Test
    void aStaleWorkerFailureDoesNotCountAsRetryEither() {
        var task = leased(ReviewRewardKind.GRANT);
        when(users.grantReviewReward(any(), any(), any())).thenThrow(new io.grpc.StatusRuntimeException(Status.UNAVAILABLE));
        when(tasks.markRetry(any(), any(), any(), anyString(), any())).thenReturn(0);
        worker.process(task);
        assertThat(count(ReviewRewardKind.GRANT, "retry")).isZero();
    }

    @Test
    void claimLeasesOneTaskAtATimeAndTruncatesToMicroseconds() {
        var due = ReviewRewardTask.pending(ReviewRewardKind.GRANT, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW.minusSeconds(60));
        when(tasks.claimDue(NOW, 1)).thenReturn(List.of(due));
        var claimed = worker.claimOne();
        assertThat(claimed).isSameAs(due);
        assertThat(due.getNextAttemptAt()).isEqualTo(NOW.plus(LEASE));
        assertThat(due.getStatus()).isEqualTo(ReviewRewardStatus.PENDING);
    }

    @Test
    void claimReturnsNullWhenNothingIsDue() {
        when(tasks.claimDue(NOW, 1)).thenReturn(List.of());
        assertThat(worker.claimOne()).isNull();
    }

    @Test
    void runProcessesTasksUntilNoneAreDueWithoutPurging() {
        var first = ReviewRewardTask.pending(ReviewRewardKind.GRANT, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW);
        var second = ReviewRewardTask.pending(ReviewRewardKind.REVOKE, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW);
        when(tasks.claimDue(eq(NOW), eq(1))).thenReturn(List.of(first)).thenReturn(List.of(second)).thenReturn(List.of());
        when(users.grantReviewReward(any(), any(), any()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(ReviewRewardOutcome.GRANTED).build());
        when(users.revokeReviewReward(any(), any(), any()))
                .thenReturn(ReviewRewardResult.newBuilder().setOutcome(ReviewRewardOutcome.REVOKED).build());
        worker.run();
        verify(tasks).markDone(eq(first.getId()), any(), eq(ReviewRewardOutcome.GRANTED), any());
        verify(tasks).markDone(eq(second.getId()), any(), eq(ReviewRewardOutcome.REVOKED), any());
        verify(tasks, never()).purgeDoneBefore(any());
    }

    @Test
    void purgeRunsOnItsOwnScheduleAndRemovesDoneTasksOlderThan90Days() {
        worker.purgeScheduled();
        verify(tasks).purgeDoneBefore(NOW.minus(Duration.ofDays(90)));
    }

    @Test
    void aFailingPassDoesNotEscapeTheScheduler() {
        when(tasks.claimDue(any(), anyInt())).thenThrow(new IllegalStateException("database down"));
        worker.run();
        verify(users, never()).grantReviewReward(any(), any(), any());
    }

    @Test
    void leaseMustExceedTheRpcDeadlineWithAMargin() {
        assertThatThrownBy(() -> newWorker(Duration.ofSeconds(15), Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("lease-seconds");
        assertThat(newWorker(Duration.ofSeconds(16), Duration.ofSeconds(5))).isNotNull();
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
