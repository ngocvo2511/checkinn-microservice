package com.example.orderservice.saga;

import com.checkinn.leg.v1.ConfirmOutcome;
import com.example.orderservice.admin.AdminRefundService;
import com.example.orderservice.admin.AdminViews;
import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundOutcome;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.order.OrderViews;
import com.example.orderservice.refund.RefundPipeline;
import com.example.orderservice.refund.RefundProvider;
import com.example.orderservice.support.FakeLegProviders;
import com.example.orderservice.support.SagaHarness;
import com.example.orderservice.web.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static com.example.orderservice.domain.LegType.BUS;
import static com.example.orderservice.domain.LegType.HOTEL;
import static com.example.orderservice.domain.LegType.TOUR;
import static com.example.orderservice.support.SagaHarness.optional;
import static com.example.orderservice.support.SagaHarness.required;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefundScenariosTest {

    private final SagaHarness h = new SagaHarness();

    /** PARTIALLY_CONFIRMED with one CONFIRM_FAILED refund of the optional tour (800 000). */
    private UUID orderWithTourRefund() {
        h.providers.then(TOUR, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT));
        UUID orderId = h.paid(required(BUS), required(HOTEL), optional(TOUR));
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.PARTIALLY_CONFIRMED);
        return orderId;
    }

    private Refund onlyRefund(UUID orderId) {
        assertThat(h.refunds(orderId)).hasSize(1);
        return h.refunds(orderId).get(0);
    }

    /** Moves the clock to the next due refund and runs the pipeline once. */
    private void pollRefunds() {
        h.db.all(Refund.class).stream()
                .filter(r -> r.getState() == RefundState.REQUESTED || r.getState() == RefundState.REVIEW_REQUIRED)
                .map(Refund::getNextAttemptAt).filter(java.util.Objects::nonNull).min(Comparator.naturalOrder())
                .filter(next -> next.isAfter(h.clock.instant()))
                .ifPresent(next -> h.clock.advance(Duration.between(h.clock.instant(), next)));
        h.refundPipeline.processDue();
    }

    private ManualRefundRequest onlyRequest() {
        assertThat(h.manualRefunds()).hasSize(1);
        return h.manualRefunds().get(0);
    }

    private Allocation allocationOf(Refund refund) {
        return h.allocations.findById(refund.getAllocationId()).orElseThrow();
    }

    private List<OrderEventOutboxEntry> refundEvents() {
        return h.events().stream().filter(e -> e.getRoutingKey().equals(OrderEvents.ORDER_REFUND_COMPLETED)).toList();
    }

    private static String code(Throwable thrown) {
        return ((ApiException) thrown).getCode();
    }

    @Test
    void anUnknownExecuteIsQueriedUntilTheAdminSucceedsThenTheRefundCompletesAndTheOwnerIsEmailed() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);

        h.refundPipeline.processDue();
        ManualRefundRequest request = onlyRequest();
        assertThat(request.getState()).isEqualTo(ManualRefundState.PENDING);
        assertThat(request.getAmount()).isEqualTo(800_000);
        assertThat(refund.getLastOutcome()).isEqualTo(RefundOutcome.UNKNOWN);
        assertThat(refund.getState()).isEqualTo(RefundState.REQUESTED);

        pollRefunds();
        pollRefunds();
        assertThat(h.refundProvider.count("execute")).isEqualTo(1);
        assertThat(h.refundProvider.count("query")).isEqualTo(2);
        assertThat(h.refundProvider.calls).extracting(c -> c.substring(c.indexOf(':') + 1)).containsOnly(request.getCommandId().toString());

        OrderViews.Page<AdminViews.AdminRefundItem> queue = h.adminQueries.refundQueue(ManualRefundState.PENDING, 0, 20);
        assertThat(queue.totalItems()).isEqualTo(1);
        assertThat(queue.items()).singleElement().satisfies(item -> {
            assertThat(item.requestId()).isEqualTo(request.getId());
            assertThat(item.refundId()).isEqualTo(refund.getId());
            assertThat(item.legId()).isEqualTo(h.leg(orderId, TOUR).getId());
            assertThat(item.ownerUserId()).isEqualTo(h.owner.id());
            assertThat(item.reason()).isEqualTo(RefundReason.CONFIRM_FAILED);
            assertThat(item.refundState()).isEqualTo(RefundState.REQUESTED);
            assertThat(item.payment().paymentId()).isEqualTo(refund.getPaymentId());
            assertThat(item.payment().amount()).isEqualTo(h.order(orderId).getNetAmount());
        });

        h.clock.advance(Duration.ofSeconds(1));
        AdminViews.AdminRefundItem decided = h.adminRefunds.succeed(request.getId(), " VCB-0001 ", h.admin);
        assertThat(decided.state()).isEqualTo(ManualRefundState.SUCCEEDED);
        assertThat(decided.refundState()).isEqualTo(RefundState.REQUESTED);
        assertThat(decided.externalRef()).isEqualTo("VCB-0001");
        assertThat(decided.decidedBy()).isEqualTo(h.admin.id());
        assertThat(h.adminRefunds.succeed(request.getId(), "VCB-0001", h.admin).decidedAt()).isEqualTo(decided.decidedAt());
        assertThatThrownBy(() -> h.adminRefunds.succeed(request.getId(), "VCB-0002", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminRefundService.ALREADY_DECIDED));
        assertThatThrownBy(() -> h.adminRefunds.fail(request.getId(), "bank rejected", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminRefundService.ALREADY_DECIDED));
        assertThat(refund.getNextAttemptAt()).isEqualTo(h.clock.instant());

        h.refundPipeline.processDue();
        assertThat(refund.getState()).isEqualTo(RefundState.SUCCEEDED);
        assertThat(refund.getExternalRef()).isEqualTo("VCB-0001");
        assertThat(refund.getCompletedAt()).isNotNull();
        assertThat(h.refundProvider.count("execute")).isEqualTo(1);
        Allocation allocation = allocationOf(refund);
        assertThat(allocation.getRefundedAmount()).isEqualTo(800_000);
        assertThat(allocation.getReservedAmount()).isZero();
        assertThat(refundEvents()).singleElement().satisfies(e -> {
            assertThat(e.getPayload().get("eventType").asText()).isEqualTo("OrderRefundCompleted");
            assertThat(e.getPayload().get("refundId").asText()).isEqualTo(refund.getId().toString());
            assertThat(e.getPayload().get("amount").asLong()).isEqualTo(800_000);
            assertThat(e.getPayload().get("externalRef").asText()).isEqualTo("VCB-0001");
            assertThat(e.getPayload().get("reason").asText()).isEqualTo("CONFIRM_FAILED");
            assertThat(e.getPayload().get("userEmail").asText()).isEqualTo("guest@example.test");
            assertThat(e.getPayload().get("leg").get("legId").asText()).isEqualTo(h.leg(orderId, TOUR).getId().toString());
        });
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.PARTIALLY_CONFIRMED);
        assertThat(h.adminQueries.refundQueue(ManualRefundState.PENDING, 0, 20).totalItems()).isZero();

        h.clock.advance(Duration.ofHours(1));
        assertThat(h.refundPipeline.processDue()).isZero();
        assertThat(refundEvents()).hasSize(1);
    }

    @Test
    void theLastRefundOfACompensatingOrderMovesItToRefunded() {
        h.providers.then(BUS, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED));
        UUID orderId = h.paid(required(BUS), required(HOTEL));
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.COMPENSATING);
        assertThat(h.refunds(orderId)).hasSize(2);

        h.refundPipeline.processDue();
        List<ManualRefundRequest> requests = h.manualRefunds();
        assertThat(requests).hasSize(2);

        h.adminRefunds.succeed(requests.get(0).getId(), "REF-1", h.admin);
        h.refundPipeline.processDue();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.COMPENSATING);

        h.adminRefunds.succeed(requests.get(1).getId(), "REF-2", h.admin);
        h.refundPipeline.processDue();
        assertThat(h.refunds(orderId)).allMatch(r -> r.getState() == RefundState.SUCCEEDED);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.REFUNDED);
        assertThat(refundEvents()).hasSize(2);
        assertThat(h.allocations.findByOrderId(orderId))
                .allMatch(a -> a.getRefundedAmount() == a.getNetAmount() && a.getReservedAmount() == 0);
    }

    @Test
    void anAdminFailureIsFinalAndTheOrderAppearsInTheAttentionList() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);
        h.refundPipeline.processDue();
        ManualRefundRequest request = onlyRequest();

        AdminViews.AdminRefundItem failed = h.adminRefunds.fail(request.getId(), "Account closed", h.admin);
        assertThat(failed.state()).isEqualTo(ManualRefundState.FAILED);
        assertThat(failed.failureReason()).isEqualTo("Account closed");
        assertThat(h.adminRefunds.fail(request.getId(), "Account closed", h.admin).state()).isEqualTo(ManualRefundState.FAILED);
        assertThatThrownBy(() -> h.adminRefunds.succeed(request.getId(), "VCB-1", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminRefundService.ALREADY_DECIDED));

        h.refundPipeline.processDue();
        assertThat(refund.getState()).isEqualTo(RefundState.FAILED);
        assertThat(refund.getLastError()).isEqualTo("Account closed");
        assertThat(allocationOf(refund).getReservedAmount()).isEqualTo(800_000);
        assertThat(refundEvents()).isEmpty();
        assertThat(h.order(orderId).isNeedsReview()).isTrue();
        assertThat(h.order(orderId).getReviewReason()).isEqualTo("REFUND_FAILED");

        h.clock.advance(Duration.ofHours(1));
        assertThat(h.refundPipeline.processDue()).isZero();
        assertThat(h.refundProvider.count("execute")).isEqualTo(1);
        assertThat(h.manualRefunds()).hasSize(1);

        OrderViews.Page<AdminViews.AdminAttentionOrder> attention = h.adminQueries.attention(0, 20);
        assertThat(attention.items()).singleElement().satisfies(o -> {
            assertThat(o.orderId()).isEqualTo(orderId);
            assertThat(o.reasons()).containsExactly(AdminViews.AttentionReason.REFUND_FAILED);
            assertThat(o.reviewReason()).isEqualTo("REFUND_FAILED");
            assertThat(o.refundedAmount()).isZero();
            assertThat(o.openRefundAmount()).isEqualTo(800_000);
            assertThat(o.netAmount()).isEqualTo(h.order(orderId).getNetAmount());
        });
        assertThat(h.adminQueries.refundQueue(ManualRefundState.FAILED, 0, 20).items()).singleElement()
                .satisfies(item -> assertThat(item.refundState()).isEqualTo(RefundState.FAILED));
    }

    @Test
    void anExecuteRepeatedAfterALostAnswerDoesNotQueueASecondManualRefund() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);

        h.refundProvider.loseNext = 1;
        h.refundPipeline.processDue();
        assertThat(h.manualRefunds()).hasSize(1);
        assertThat(refund.getLastOutcome()).isNull();
        assertThat(refund.getLastError()).isEqualTo("EXECUTE_CALL_FAILED");

        pollRefunds();
        assertThat(h.refundProvider.count("execute")).isEqualTo(2);
        assertThat(h.refundProvider.calls).extracting(c -> c.substring(c.indexOf(':') + 1)).containsOnly(
                onlyRequest().getCommandId().toString());
        assertThat(refund.getLastOutcome()).isEqualTo(RefundOutcome.UNKNOWN);

        pollRefunds();
        assertThat(h.refundProvider.count("execute")).isEqualTo(2);
        assertThat(h.refundProvider.count("query")).isEqualTo(1);
        assertThat(h.manualRefunds()).hasSize(1);
    }

    @Test
    void aClaimWhoseLeaseLapsedIsClaimedAgainWithTheSameProviderCommand() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);
        refund.setAttempts(1);
        refund.setNextAttemptAt(h.clock.instant().plus(h.properties.lease()));

        assertThat(h.refundPipeline.processDue()).isZero();
        h.clock.advance(h.properties.lease());
        h.refundPipeline.processDue();
        assertThat(refund.getAttempts()).isEqualTo(2);
        assertThat(h.manualRefunds()).hasSize(1);
    }

    @Test
    void queriesThatKeepFailingGoToReviewAtTheLimitAndAnAdminDecisionStillCompletesIt() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);
        h.refundPipeline.processDue();
        assertThat(refund.getLastOutcome()).isEqualTo(RefundOutcome.UNKNOWN);
        h.refundProvider.failNext = h.properties.maxAttempts();

        for (int i = 0; i < h.properties.maxAttempts(); i++) pollRefunds();
        assertThat(h.refundProvider.count("query")).isEqualTo(h.properties.maxAttempts());
        assertThat(refund.getRetryAttempts()).isEqualTo(h.properties.maxAttempts());
        assertThat(refund.getState()).isEqualTo(RefundState.REVIEW_REQUIRED);
        assertThat(refund.getLastError()).isEqualTo("QUERY_CALL_FAILED");
        assertThat(h.order(orderId).isNeedsReview()).isTrue();
        assertThat(h.order(orderId).getReviewReason()).isEqualTo("REFUND_RETRY_LIMIT");
        assertThat(refund.getNextAttemptAt()).isEqualTo(h.clock.instant().plus(h.properties.retryMax()));
        assertThat(h.adminQueries.attention(0, 20).items()).singleElement()
                .satisfies(o -> assertThat(o.reasons()).containsExactly(AdminViews.AttentionReason.REFUND_REVIEW_REQUIRED));

        h.adminRefunds.succeed(onlyRequest().getId(), "VCB-9", h.admin);
        h.refundPipeline.processDue();
        assertThat(refund.getState()).isEqualTo(RefundState.SUCCEEDED);
        assertThat(h.refundProvider.count("execute")).isEqualTo(1);
        assertThat(refundEvents()).hasSize(1);
        assertThat(h.adminQueries.attention(0, 20).items()).isEmpty();
    }

    @Test
    void aManualRefundAwaitingTheAdminStaysRequestedPastTheLimitWithoutFlaggingTheOrder() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);

        for (int i = 0; i < h.properties.maxAttempts() * 3; i++) pollRefunds();
        assertThat(h.refundProvider.count("execute")).isEqualTo(1);
        assertThat(h.refundProvider.count("query")).isEqualTo(h.properties.maxAttempts() * 3 - 1);
        assertThat(refund.getState()).isEqualTo(RefundState.REQUESTED);
        assertThat(refund.getRetryAttempts()).isZero();
        assertThat(refund.getLastError()).isNull();
        assertThat(Duration.between(h.clock.instant(), refund.getNextAttemptAt())).isEqualTo(h.properties.retryMax());
        assertThat(h.order(orderId).isNeedsReview()).isFalse();
        assertThat(h.order(orderId).getReviewReason()).isNull();
        assertThat(h.adminQueries.attention(0, 20).items()).isEmpty();
    }

    @Test
    void aDecisionDuringAnActiveLeaseLeavesTheRefundScheduleAlone() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);
        h.refundPipeline.processDue();
        Instant leaseEnd = h.clock.instant().plus(h.properties.lease());
        refund.setLeaseUntil(leaseEnd);
        refund.setNextAttemptAt(leaseEnd);

        h.adminRefunds.succeed(onlyRequest().getId(), "VCB-7", h.admin);
        assertThat(refund.getNextAttemptAt()).isEqualTo(leaseEnd);
        assertThat(h.refundPipeline.processDue()).isZero();

        h.clock.advance(h.properties.lease());
        h.refundPipeline.processDue();
        assertThat(refund.getState()).isEqualTo(RefundState.SUCCEEDED);
        assertThat(refund.getLeaseUntil()).isNull();
    }

    @Test
    void aFailedRefundsPointsStillCountSoALaterRefundNeverReturnsMoreThanAllocated() {
        UUID orderId = orderWithTourRefund();
        UUID hotelLeg = h.leg(orderId, HOTEL).getId();
        Allocation hotel = h.allocations.findByOrderId(orderId).stream().filter(a -> a.getLegId().equals(hotelLeg)).findFirst().orElseThrow();
        hotel.setPointsAllocated(10);

        Refund first = h.refundRequester.requestLegRefund(h.locks.require(orderId), hotel, hotel.getNetAmount() / 2,
                RefundReason.GUEST_CANCEL).orElseThrow();
        assertThat(first.getPointsReturned()).isEqualTo(5);
        first.setState(RefundState.FAILED);

        Refund second = h.refundRequester.requestLegRefund(h.locks.require(orderId), hotel, hotel.getNetAmount(),
                RefundReason.PROVIDER_CANCELLED).orElseThrow();
        assertThat(AllocationLedger.remaining(hotel)).isZero();
        assertThat(second.getPointsReturned()).isEqualTo(5);
        assertThat(first.getPointsReturned() + second.getPointsReturned()).isEqualTo(hotel.getPointsAllocated());
    }

    @Test
    void transportFailuresPastTheLimitAlsoGoToReview() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);
        h.refundProvider.failNext = h.properties.maxAttempts();

        for (int i = 0; i < h.properties.maxAttempts(); i++) pollRefunds();
        assertThat(refund.getState()).isEqualTo(RefundState.REVIEW_REQUIRED);
        assertThat(refund.getLastOutcome()).isNull();
        assertThat(h.manualRefunds()).isEmpty();

        pollRefunds();
        assertThat(h.manualRefunds()).hasSize(1);
        assertThat(refund.getLastOutcome()).isEqualTo(RefundOutcome.UNKNOWN);
    }

    @Test
    void aRetryableProviderFailureExecutesAgainUntilTheLimitThenFails() {
        UUID orderId = orderWithTourRefund();
        Refund refund = onlyRefund(orderId);
        List<String> calls = new java.util.ArrayList<>();
        RefundProvider declining = new RefundProvider() {
            @Override
            public Result execute(Command command) {
                calls.add("execute");
                return Result.failure("BANK_TIMEOUT_DECLINED", true);
            }

            @Override
            public Result query(Command command) {
                calls.add("query");
                return Result.unknown(null);
            }
        };
        RefundPipeline pipeline = new RefundPipeline(h.refunds, h.allocations, h.locks, h.engine,
                new OrderEvents(h.events, h.clock), declining, h.loyalty, new SagaHarness.NoTransactions(), h.properties, h.clock);

        pipeline.processDue();
        assertThat(refund.getState()).isEqualTo(RefundState.REQUESTED);
        assertThat(refund.getLastOutcome()).isEqualTo(RefundOutcome.FAILURE);
        assertThat(refund.getNextAttemptAt()).isEqualTo(h.clock.instant().plus(h.properties.backoff(1)));
        for (int i = 1; i < h.properties.maxAttempts(); i++) {
            h.clock.advance(Duration.between(h.clock.instant(), refund.getNextAttemptAt()));
            pipeline.processDue();
        }
        assertThat(calls).hasSize(h.properties.maxAttempts()).containsOnly("execute");
        assertThat(refund.getState()).isEqualTo(RefundState.FAILED);
        assertThat(refund.getLastError()).isEqualTo("BANK_TIMEOUT_DECLINED");
        assertThat(h.order(orderId).getReviewReason()).isEqualTo("REFUND_FAILED");
    }

    @Test
    void decisionsOnAnUnknownRequestAreNotFoundAndInputIsValidated() {
        UUID orderId = orderWithTourRefund();
        h.refundPipeline.processDue();
        UUID requestId = onlyRequest().getId();

        assertThatThrownBy(() -> h.adminRefunds.succeed(UUID.randomUUID(), "X", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> h.adminRefunds.succeed(requestId, "  ", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> h.adminRefunds.fail(requestId, "x".repeat(501), h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VALIDATION_FAILED"));
        assertThat(onlyRequest().getState()).isEqualTo(ManualRefundState.PENDING);
        assertThat(h.order(orderId).isNeedsReview()).isFalse();
    }

    @Test
    void attentionListsStuckCompensationAndPaymentsUnderReviewOldestFirst() {
        h.providers.then(BUS, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED));
        h.providers.then(HOTEL, SagaStep.CANCEL, com.example.orderservice.grpc.LegCallFailure.NON_RETRYABLE);
        UUID stuck = h.paid(required(BUS), required(HOTEL));
        h.dispatcher.dispatch(h.outbox(stuck).stream()
                .filter(e -> e.getLegId().equals(h.leg(stuck, HOTEL).getId()) && e.getStep() == SagaStep.CONFIRM)
                .findFirst().orElseThrow().getId());
        h.settle();
        assertThat(h.order(stuck).getState()).isEqualTo(OrderState.COMPENSATING);
        assertThat(h.order(stuck).isNeedsReview()).isTrue();

        h.clock.advance(Duration.ofMinutes(1));
        UUID mismatched = h.awaitingPayment(required(HOTEL));
        OrderPayment payment = h.startPayment(mismatched);
        h.paymentController.vnpayIpn(h.vnpayQuery(payment, "00", payment.getAmount() + 1, "14000077", true));

        OrderViews.Page<AdminViews.AdminAttentionOrder> attention = h.adminQueries.attention(0, 20);
        assertThat(attention.totalItems()).isEqualTo(2);
        assertThat(attention.items()).extracting(AdminViews.AdminAttentionOrder::orderId).containsExactly(stuck, mismatched);
        assertThat(attention.items().get(0).reasons()).containsExactly(AdminViews.AttentionReason.COMPENSATION_STUCK);
        assertThat(attention.items().get(0).openRefundAmount()).isEqualTo(h.refunds(stuck).stream().mapToLong(Refund::getAmount).sum());
        assertThat(attention.items().get(1).reasons()).containsExactly(AdminViews.AttentionReason.PAYMENT_REVIEW_REQUIRED);
        Instant first = attention.items().get(0).updatedAt();
        assertThat(attention.items().get(1).updatedAt()).isAfterOrEqualTo(first);
    }
}
