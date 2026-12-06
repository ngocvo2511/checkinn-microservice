package com.example.orderservice.saga;

import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.example.orderservice.admin.AdminAttentionService;
import com.example.orderservice.admin.AdminPaymentService;
import com.example.orderservice.admin.AdminRefundService;
import com.example.orderservice.admin.AdminViews;
import com.example.orderservice.admin.AdminViews.AttentionReason;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.event.ProviderCancellationIntake;
import com.example.orderservice.event.ProviderCancellationIntake.LegCancelledByProvider;
import com.example.orderservice.grpc.LegCallFailure;
import com.example.orderservice.loyalty.LoyaltyRequest;
import com.example.orderservice.payment.OrderPaymentController;
import com.example.orderservice.payment.OrderPaymentService;
import com.example.orderservice.support.FakeLegProviders;
import com.example.orderservice.support.SagaHarness;
import com.example.orderservice.web.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static com.example.orderservice.domain.LegType.BUS;
import static com.example.orderservice.domain.LegType.HOTEL;
import static com.example.orderservice.domain.LegType.TOUR;
import static com.example.orderservice.support.SagaHarness.optional;
import static com.example.orderservice.support.SagaHarness.required;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Admin resolution of stuck orders (api-contract 5, A4 reasons and A6-A9). */
class AdminResolutionScenariosTest {

    private final SagaHarness h = new SagaHarness();

    private static SagaHarness.Item[] trip() {
        return new SagaHarness.Item[]{required(BUS), required(HOTEL), optional(TOUR)};
    }

    private static String code(Throwable thrown) {
        return ((ApiException) thrown).getCode();
    }

    private List<AdminViews.AdminAttentionOrder> attention() {
        return h.adminQueries.attention(0, 20).items();
    }

    private List<String> orderReasons(UUID orderId) {
        return h.transitions(orderId).stream().map(OrderTransition::getReason).toList();
    }

    /** A provider success the order could not apply: the attempt is parked as REVIEW_REQUIRED (PAID_TRANSITION_FAILED). */
    private OrderPayment unappliedSuccess(UUID orderId, String transactionNo) {
        OrderPayment payment = h.startPayment(orderId);
        SagaEngine failing = Mockito.spy(h.engine);
        Mockito.doThrow(new IllegalStateException("boom")).when(failing).paid(Mockito.any(), Mockito.any());
        OrderPaymentService service = new OrderPaymentService(h.locks, h.payments, failing, h.refundRequester, h.vnpay,
                new SagaHarness.NoTransactions(), h.clock);
        new OrderPaymentController(service, h.vnpay).vnpayIpn(h.vnpayQuery(payment, "00", payment.getAmount(), transactionNo, true));
        assertThat(payment.getState()).isEqualTo(PaymentState.REVIEW_REQUIRED);
        assertThat(h.order(orderId).isNeedsReview()).isTrue();
        return payment;
    }

    private void assertReviewCleared(UUID orderId) {
        assertThat(h.order(orderId).isNeedsReview()).isFalse();
        assertThat(h.order(orderId).getReviewReason()).isNull();
    }

    // ------------------------------------------------------------------ A6 payment under review

    @Test
    void confirmPaidContinuesTheSagaAndClearsTheReview() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = unappliedSuccess(orderId, "14100001");
        assertThat(attention()).singleElement()
                .satisfies(a -> assertThat(a.reasons()).containsExactly(AttentionReason.PAYMENT_REVIEW_REQUIRED));

        AdminViews.AdminPaymentResolution resolved = h.adminPayments.resolve(orderId, payment.getId(), "CONFIRM_PAID",
                "  Verified with VNPay  ", h.admin);

        assertThat(resolved.resolution()).isEqualTo(AdminViews.PaymentResolution.CONFIRM_PAID);
        assertThat(resolved.note()).isEqualTo("Verified with VNPay");
        assertThat(resolved.refundId()).isNull();
        assertThat(resolved.resolvedBy()).isEqualTo(h.admin.id());
        assertThat(resolved.paymentState()).isEqualTo(PaymentState.SUCCEEDED);
        assertThat(resolved.late()).isFalse();
        assertThat(resolved.orderState()).isEqualTo(OrderState.CONFIRMING);
        assertThat(resolved.reviewCleared()).isTrue();
        assertReviewCleared(orderId);
        assertThat(payment.getProviderTransactionNo()).isEqualTo("14100001");
        assertThat(orderReasons(orderId)).contains(AdminPaymentService.CONFIRMED, "PAYMENT_SUCCEEDED", "CONFIRM_STARTED");
        assertThat(attention()).isEmpty();

        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);

        h.clock.advance(Duration.ofMinutes(5));
        AdminViews.AdminPaymentResolution replay = h.adminPayments.resolve(orderId, payment.getId(), "CONFIRM_PAID",
                "Verified with VNPay", h.admin);
        assertThat(replay.resolvedAt()).isEqualTo(resolved.resolvedAt());
        assertThat(replay.orderState()).isEqualTo(OrderState.CONFIRMED);
        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, payment.getId(), "CONFIRM_PAID", "other", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminPaymentService.ALREADY_RESOLVED));
        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, payment.getId(), "REFUND", "Verified with VNPay", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminPaymentService.ALREADY_RESOLVED));
    }

    @Test
    void refundingACapturedAttemptMakesItALatePaymentAndTheOrderCanExpire() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = unappliedSuccess(orderId, "14100002");

        AdminViews.AdminPaymentResolution resolved = h.adminPayments.resolve(orderId, payment.getId(), "REFUND",
                "Guest asked for the money back", h.admin);

        Refund refund = h.refunds(orderId).stream().filter(r -> r.getReason() == RefundReason.LATE_PAYMENT).findFirst().orElseThrow();
        assertThat(resolved.refundId()).isEqualTo(refund.getId());
        assertThat(refund.getAmount()).isEqualTo(payment.getAmount());
        assertThat(resolved.paymentState()).isEqualTo(PaymentState.SUCCEEDED);
        assertThat(resolved.late()).isTrue();
        assertThat(resolved.orderState()).isEqualTo(OrderState.AWAITING_PAYMENT);
        assertThat(resolved.reviewCleared()).isTrue();
        assertThat(orderReasons(orderId)).contains(AdminPaymentService.REFUNDED);
        assertThat(h.adminPayments.resolve(orderId, payment.getId(), "REFUND", "Guest asked for the money back", h.admin)
                .refundId()).isEqualTo(refund.getId());
        assertThat(h.refunds(orderId)).hasSize(1);

        assertThat(h.startPayment(orderId).getState()).isEqualTo(PaymentState.OPEN);
        h.clock.advance(Duration.between(h.clock.instant(), h.order(orderId).getExpiresAt()));
        assertThat(h.saga.dueForExpiry(10)).contains(orderId);
        assertThat(h.saga.expire(orderId)).isTrue();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.EXPIRED);
    }

    @Test
    void aSuccessForAnotherAmountCanOnlyBeRefundedForTheAttemptAmount() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        h.paymentController.vnpayIpn(h.vnpayQuery(payment, "00", payment.getAmount() + 1, "14100003", true));
        assertThat(payment.getState()).isEqualTo(PaymentState.REVIEW_REQUIRED);

        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, payment.getId(), "CONFIRM_PAID", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminPaymentService.AMOUNT_MISMATCH));
        AdminViews.AdminPaymentResolution resolved = h.adminPayments.resolve(orderId, payment.getId(), "REFUND", "ok", h.admin);

        assertThat(resolved.late()).isTrue();
        assertThat(h.refunds(orderId)).singleElement().satisfies(r -> {
            assertThat(r.getId()).isEqualTo(resolved.refundId());
            assertThat(r.getAmount()).isEqualTo(payment.getAmount());
        });
        assertReviewCleared(orderId);
    }

    @Test
    void aSuccessForLessThanTheAttemptRefundsOnlyWhatWasCapturedAndKeepsTheTransactionNumber() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        long captured = payment.getAmount() - 50_000;
        h.paymentController.vnpayIpn(h.vnpayQuery(payment, "00", captured, "14100007", true));
        assertThat(payment.getState()).isEqualTo(PaymentState.REVIEW_REQUIRED);
        assertThat(payment.getProviderTransactionNo()).isEqualTo("14100007");
        assertThat(payment.getPaidAt()).isNotNull();
        assertThat(payment.getCapturedAmount()).isEqualTo(captured);

        AdminViews.AdminPaymentResolution resolved = h.adminPayments.resolve(orderId, payment.getId(), "REFUND", "ok", h.admin);

        assertThat(h.refunds(orderId)).singleElement().satisfies(r -> {
            assertThat(r.getId()).isEqualTo(resolved.refundId());
            assertThat(r.getAmount()).isEqualTo(captured);
        });
        h.refundPipeline.processDue();
        assertThat(h.adminQueries.refundQueue(ManualRefundState.PENDING, 0, 20).items()).singleElement().satisfies(item -> {
            assertThat(item.amount()).isEqualTo(captured);
            assertThat(item.payment().providerTransactionNo()).isEqualTo("14100007");
        });
    }

    @Test
    void anAttemptWithoutAProviderSuccessIsFailedWithoutARefund() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        h.paymentController.vnpayIpn(h.vnpayQuery(payment, "24", payment.getAmount() + 1, "0", true));
        assertThat(payment.getState()).isEqualTo(PaymentState.REVIEW_REQUIRED);
        assertThat(attention()).singleElement()
                .satisfies(a -> assertThat(a.reasons()).containsExactly(AttentionReason.PAYMENT_REVIEW_REQUIRED));

        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, payment.getId(), "CONFIRM_PAID", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminPaymentService.NOT_CAPTURED));
        AdminViews.AdminPaymentResolution resolved = h.adminPayments.resolve(orderId, payment.getId(), "REFUND", "ok", h.admin);

        assertThat(resolved.paymentState()).isEqualTo(PaymentState.FAILED);
        assertThat(resolved.refundId()).isNull();
        assertThat(h.refunds(orderId)).isEmpty();
        assertThat(attention()).isEmpty();
    }

    @Test
    void aReusedTransactionNumberIsNotASecondCapture() {
        UUID first = h.paid(trip());
        String transactionNo = h.payments(first).get(0).getProviderTransactionNo();
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        h.ipnSuccess(payment, transactionNo);
        assertThat(payment.getReviewReason()).isEqualTo("TRANSACTION_NO_REUSED");

        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, payment.getId(), "CONFIRM_PAID", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminPaymentService.NOT_CAPTURED));
        assertThat(h.adminPayments.resolve(orderId, payment.getId(), "REFUND", "ok", h.admin).paymentState())
                .isEqualTo(PaymentState.FAILED);
        assertThat(h.refunds(orderId)).isEmpty();
    }

    @Test
    void confirmPaidNeedsAnOrderStillAwaitingThisPayment() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = unappliedSuccess(orderId, "14100004");
        h.order(orderId).setState(OrderState.EXPIRED);

        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, payment.getId(), "CONFIRM_PAID", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminPaymentService.ORDER_NOT_PAYABLE));
        assertThat(payment.getState()).isEqualTo(PaymentState.REVIEW_REQUIRED);
        assertThat(payment.getResolution()).isNull();
    }

    @Test
    void paymentResolutionValidatesItsInputAndTarget() {
        UUID orderId = h.paid(trip());
        OrderPayment settled = h.payments(orderId).get(0);

        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, settled.getId(), "CONFIRM_PAID", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminPaymentService.NOT_UNDER_REVIEW));
        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, UUID.randomUUID(), "REFUND", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> h.adminPayments.resolve(UUID.randomUUID(), settled.getId(), "REFUND", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, settled.getId(), "PAID", "ok", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, settled.getId(), "REFUND", " ", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> h.adminPayments.resolve(orderId, settled.getId(), "REFUND", "x".repeat(501), h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VALIDATION_FAILED"));
    }

    // ------------------------------------------------------------------ A7 refund re-execute

    /** PARTIALLY_CONFIRMED with the tour's CONFIRM_FAILED refund rejected by the admin. */
    private Refund failedTourRefund(UUID orderId) {
        h.refundPipeline.processDue();
        ManualRefundRequest request = h.manualRefunds().get(0);
        h.adminRefunds.fail(request.getId(), "Account closed", h.admin);
        h.refundPipeline.processDue();
        Refund refund = h.refunds(orderId).get(0);
        assertThat(refund.getState()).isEqualTo(RefundState.FAILED);
        return refund;
    }

    private UUID partiallyConfirmed() {
        h.providers.then(TOUR, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT));
        UUID orderId = h.paid(trip());
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.PARTIALLY_CONFIRMED);
        return orderId;
    }

    @Test
    void aFailedRefundIsReExecutedAsANewManualRequestAndCompletes() {
        UUID orderId = partiallyConfirmed();
        Refund refund = failedTourRefund(orderId);
        assertThat(attention()).singleElement().satisfies(a -> assertThat(a.reasons()).containsExactly(AttentionReason.REFUND_FAILED));

        AdminViews.AdminRefundExecution execution = h.adminRefunds.reexecute(orderId, refund.getId(), 1, h.admin);

        assertThat(execution.executionNo()).isEqualTo(2);
        assertThat(execution.state()).isEqualTo(RefundState.REQUESTED);
        assertThat(execution.previousFailure()).isEqualTo("Account closed");
        assertThat(execution.legId()).isEqualTo(h.leg(orderId, TOUR).getId());
        assertThat(execution.reexecutedBy()).isEqualTo(h.admin.id());
        assertThat(execution.reviewCleared()).isTrue();
        assertReviewCleared(orderId);
        assertThat(refund.getAttempts()).isZero();
        assertThat(refund.getLastOutcome()).isNull();
        assertThat(orderReasons(orderId)).contains(AdminRefundService.REEXECUTED);
        assertThat(attention()).isEmpty();

        assertThat(h.adminRefunds.reexecute(orderId, refund.getId(), 1, h.admin).reexecutedAt()).isEqualTo(execution.reexecutedAt());
        assertThatThrownBy(() -> h.adminRefunds.reexecute(orderId, refund.getId(), 2, h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminRefundService.NOT_FAILED));
        assertThatThrownBy(() -> h.adminRefunds.reexecute(orderId, refund.getId(), 3, h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminRefundService.EXECUTION_CHANGED));

        h.refundPipeline.processDue();
        assertThat(h.manualRefunds()).hasSize(2);
        ManualRefundRequest second = h.manualRefunds().stream().filter(m -> m.getState() == ManualRefundState.PENDING)
                .findFirst().orElseThrow();
        assertThat(second.getExecutionNo()).isEqualTo(2);
        assertThat(second.getRefundId()).isEqualTo(refund.getId());
        assertThat(h.adminQueries.refundQueue(ManualRefundState.PENDING, 0, 20).items()).singleElement()
                .satisfies(item -> assertThat(item.executionNo()).isEqualTo(2));
        assertThat(h.adminQueries.refundQueue(ManualRefundState.FAILED, 0, 20).items()).singleElement()
                .satisfies(item -> assertThat(item.executionNo()).isEqualTo(1));

        h.adminRefunds.succeed(second.getId(), "VCB-2", h.admin);
        h.refundPipeline.processDue();
        assertThat(refund.getState()).isEqualTo(RefundState.SUCCEEDED);
        assertThat(h.events()).anyMatch(e -> e.getRoutingKey().equals(OrderEvents.ORDER_REFUND_COMPLETED));
        assertThat(h.queries.detail(orderId, h.owner).refunds()).singleElement()
                .satisfies(r -> assertThat(r.executionNo()).isEqualTo(2));
    }

    @Test
    void reExecutingKeepsTheFlagWhileAnotherCauseRemains() {
        UUID orderId = partiallyConfirmed();
        Refund refund = failedTourRefund(orderId);
        h.outbox(orderId).get(0).setStatus(OutboxStatus.REVIEW_REQUIRED);

        AdminViews.AdminRefundExecution execution = h.adminRefunds.reexecute(orderId, refund.getId(), 1, h.admin);

        assertThat(execution.reviewCleared()).isFalse();
        assertThat(h.order(orderId).getReviewReason()).isEqualTo("REFUND_FAILED");
    }

    @Test
    void reExecuteValidatesItsInputAndTarget() {
        UUID orderId = partiallyConfirmed();
        Refund refund = failedTourRefund(orderId);
        UUID other = h.paid(trip());

        assertThatThrownBy(() -> h.adminRefunds.reexecute(orderId, refund.getId(), 0, h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> h.adminRefunds.reexecute(orderId, refund.getId(), null, h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> h.adminRefunds.reexecute(other, refund.getId(), 1, h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> h.adminRefunds.reexecute(UUID.randomUUID(), refund.getId(), 1, h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThat(refund.getExecutionNo()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ G3 guest cancel stuck, A9

    private UUID confirmed() {
        UUID orderId = h.paid(trip());
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        return orderId;
    }

    private void refusedTourCancel(UUID orderId) {
        h.providers.then(TOUR, SagaStep.CANCEL, CancelResponse.newBuilder()
                .setOutcome(CancelOutcome.CANCEL_OUTCOME_NOT_CANCELLABLE).build());
        h.commands.cancelLeg(orderId, h.leg(orderId, TOUR).getId(), null, h.owner);
        h.settle();
        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.CONFIRMED);
    }

    @Test
    void aRefusedGuestCancelIsListedUntilAcknowledgedAndAgainAfterANewRefusal() {
        UUID orderId = confirmed();
        UUID tourId = h.leg(orderId, TOUR).getId();
        assertThatThrownBy(() -> h.adminAttention.acknowledge(orderId, "seen", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminAttentionService.NOTHING_TO_ACKNOWLEDGE));
        refusedTourCancel(orderId);
        assertThat(attention()).singleElement().satisfies(a -> {
            assertThat(a.reasons()).containsExactly(AttentionReason.GUEST_CANCEL_STUCK);
            assertThat(a.reviewReason()).isNull();
        });

        h.clock.advance(Duration.ofMinutes(1));
        AdminViews.AdminAttentionAck ack = h.adminAttention.acknowledge(orderId, "Called the operator", h.admin);

        assertThat(ack.acknowledged()).containsExactly(AttentionReason.GUEST_CANCEL_STUCK);
        assertThat(ack.legIds()).containsExactly(tourId);
        assertThat(ack.acknowledgedBy()).isEqualTo(h.admin.id());
        assertThat(ack.reviewCleared()).isTrue();
        assertThat(attention()).isEmpty();
        assertThat(orderReasons(orderId)).contains(AdminAttentionService.ACKNOWLEDGED);

        h.clock.advance(Duration.ofMinutes(1));
        assertThat(h.adminAttention.acknowledge(orderId, "Called the operator", h.admin).acknowledgedAt())
                .isEqualTo(ack.acknowledgedAt());
        assertThatThrownBy(() -> h.adminAttention.acknowledge(orderId, "another note", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminAttentionService.ALREADY_ACKNOWLEDGED));

        refusedTourCancel(orderId);
        assertThat(attention()).singleElement()
                .satisfies(a -> assertThat(a.reasons()).containsExactly(AttentionReason.GUEST_CANCEL_STUCK));
        h.clock.advance(Duration.ofMinutes(1));
        assertThat(h.adminAttention.acknowledge(orderId, "Called the operator", h.admin).acknowledgedAt())
                .isAfter(ack.acknowledgedAt());
        assertThat(attention()).isEmpty();
    }

    @Test
    void aRefusedCancelOfALegThatAlreadyStartedIsNotListed() {
        UUID orderId = confirmed();
        refusedTourCancel(orderId);
        h.leg(orderId, TOUR).setServiceStartsAt(h.clock.instant().plus(Duration.ofHours(1)));
        assertThat(attention()).hasSize(1);

        h.clock.advance(Duration.ofHours(1));

        assertThat(attention()).isEmpty();
    }

    @Test
    void aGuestCancelParkedForReviewIsListedAndIsNotAcknowledgeable() {
        UUID orderId = confirmed();
        h.providers.then(TOUR, SagaStep.CANCEL, LegCallFailure.NON_RETRYABLE);
        h.commands.cancelLeg(orderId, h.leg(orderId, TOUR).getId(), null, h.owner);
        h.settle();
        assertThat(h.outbox(orderId)).anyMatch(e -> e.getStep() == SagaStep.CANCEL && e.getStatus() == OutboxStatus.REVIEW_REQUIRED);

        assertThat(attention()).singleElement()
                .satisfies(a -> assertThat(a.reasons()).contains(AttentionReason.GUEST_CANCEL_STUCK));
        assertThatThrownBy(() -> h.adminAttention.acknowledge(orderId, "seen", h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AdminAttentionService.NOTHING_TO_ACKNOWLEDGE));
    }

    // ------------------------------------------------------------------ G4 provider cancelled while confirming

    @Test
    void aProviderCancellationWhileConfirmingIsListedOnItsOwnUntilAcknowledged() {
        h.providers.then(TOUR, SagaStep.CONFIRM, LegCallFailure.RETRYABLE_TRANSPORT);
        UUID orderId = h.paid(trip());
        h.dispatcher.dispatchDue();
        OrderLeg tour = h.leg(orderId, TOUR);
        h.providerCancellations.handle(new LegCancelledByProvider("e-confirming", ProviderCancellationIntake.EVENT_TYPE, "TOUR",
                tour.getId().toString(), tour.getLegRef() == null ? "hold-" + tour.getId() : tour.getLegRef(), "MIN_GROUP_NOT_MET"));
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        assertThat(attention()).singleElement().satisfies(a -> {
            assertThat(a.reasons()).containsExactly(AttentionReason.PROVIDER_CANCELLED_WHILE_CONFIRMING);
            assertThat(a.reviewReason()).isEqualTo(SagaEngine.PROVIDER_CANCELLED_WHILE_CONFIRMING);
        });

        h.clock.advance(Duration.ofMinutes(1));
        AdminViews.AdminAttentionAck ack = h.adminAttention.acknowledge(orderId, "Tour operator confirmed cancellation", h.admin);

        assertThat(ack.acknowledged()).containsExactly(AttentionReason.PROVIDER_CANCELLED_WHILE_CONFIRMING);
        assertThat(ack.legIds()).isEmpty();
        assertThat(ack.reviewCleared()).isTrue();
        assertReviewCleared(orderId);
        assertThat(attention()).isEmpty();
    }

    // ------------------------------------------------------------------ A8 loyalty re-drive, G6

    @Test
    void aRejectedCommitIsListedAndReDrivenUnderTheSameCommandId() {
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, 1_000, h.owner);
        h.userLoyalty.rejectNext.put(LoyaltyRequest.Commit.class, "RESERVATION_RELEASED");
        h.ipnSuccess(h.startPayment(orderId), "14100005");
        h.settle();
        OrderLoyaltyCommand commit = h.loyaltyCommands(orderId).stream()
                .filter(c -> c.getKind() == LoyaltyCommandKind.COMMIT).findFirst().orElseThrow();
        assertThat(commit.getStatus()).isEqualTo(LoyaltyCommandStatus.REVIEW_REQUIRED);
        assertThat(attention()).singleElement()
                .satisfies(a -> assertThat(a.reasons()).containsExactly(AttentionReason.LOYALTY_REVIEW_REQUIRED));
        UUID commandId = commit.getCommandId();

        AdminViews.AdminLoyaltyRedrive redriven = h.adminLoyalty.redrive(orderId, h.admin);

        assertThat(redriven.commands()).singleElement().satisfies(c -> {
            assertThat(c.commandId()).isEqualTo(commandId);
            assertThat(c.kind()).isEqualTo(LoyaltyCommandKind.COMMIT);
            assertThat(c.attempts()).isZero();
            assertThat(c.lastError()).isEqualTo("RESERVATION_RELEASED");
        });
        assertThat(redriven.reviewCleared()).isTrue();
        assertReviewCleared(orderId);
        assertThat(orderReasons(orderId)).contains("ADMIN_LOYALTY_REDRIVEN");

        h.settle();
        assertThat(commit.getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
        assertThat(commit.getCommandId()).isEqualTo(commandId);
        assertThat(attention()).isEmpty();

        AdminViews.AdminLoyaltyRedrive replay = h.adminLoyalty.redrive(orderId, h.admin);
        assertThat(replay.commands()).isEmpty();
        assertThat(replay.reviewCleared()).isTrue();
        assertThatThrownBy(() -> h.adminLoyalty.redrive(UUID.randomUUID(), h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    @Test
    void aCommandRejectedAgainAfterTheReDriveFlagsTheOrderAgain() {
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, 1_000, h.owner);
        h.userLoyalty.rejectNext.put(LoyaltyRequest.Commit.class, "RESERVATION_RELEASED");
        h.ipnSuccess(h.startPayment(orderId), "14100006");
        h.settle();

        h.adminLoyalty.redrive(orderId, h.admin);
        h.userLoyalty.rejectNext.put(LoyaltyRequest.Commit.class, "RESERVATION_RELEASED");
        h.settle();

        assertThat(h.order(orderId).isNeedsReview()).isTrue();
        assertThat(h.order(orderId).getReviewReason()).isEqualTo("LOYALTY_COMMIT_RESERVATION_RELEASED");
    }

    @Test
    void aReserveWithoutAnExpiryIsParkedForReviewInsteadOfFailingEveryCycle() {
        UUID orderId = h.awaitingPayment(trip());
        Order order = h.order(orderId);
        order.setExpiresAt(null);
        UUID reservationId = UUID.randomUUID();
        OrderLoyaltyCommand reserve = h.loyaltyRecords.record(orderId, LoyaltyCommandKind.RESERVE, reservationId, c -> {
            c.setReservationRef(reservationId);
            c.setPoints(1_000);
            c.setAmount(100_000);
        });

        assertThat(h.loyaltyDispatcher.dispatchDue()).isZero();

        assertThat(reserve.getStatus()).isEqualTo(LoyaltyCommandStatus.REVIEW_REQUIRED);
        assertThat(reserve.getAttempts()).isZero();
        assertThat(h.userLoyalty.calls).isEmpty();
        assertThat(order.isNeedsReview()).isTrue();
        assertThat(order.getReviewReason()).isEqualTo("LOYALTY_RESERVE_NO_EXPIRY");
        assertThat(attention()).singleElement()
                .satisfies(a -> assertThat(a.reasons()).containsExactly(AttentionReason.LOYALTY_REVIEW_REQUIRED));

        h.adminLoyalty.redrive(orderId, h.admin);
        h.loyaltyDispatcher.dispatchDue();
        assertThat(reserve.getStatus()).isEqualTo(LoyaltyCommandStatus.REVIEW_REQUIRED);
        assertThat(order.getReviewReason()).isEqualTo("LOYALTY_RESERVE_NO_EXPIRY");
    }
}
