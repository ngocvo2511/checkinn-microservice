package com.example.orderservice.saga;

import com.checkinn.leg.v1.ConfirmOutcome;
import com.checkinn.leg.v1.HoldOutcome;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteResponse;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.CancelInitiator;
import com.example.orderservice.domain.LegFailureCode;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.grpc.LegCallFailure;
import com.example.orderservice.support.FakeLegProviders;
import com.example.orderservice.support.FakeLegProviders.Call;
import com.example.orderservice.support.SagaHarness;
import com.example.orderservice.web.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.example.orderservice.domain.LegType.BUS;
import static com.example.orderservice.domain.LegType.HOTEL;
import static com.example.orderservice.domain.LegType.TOUR;
import static com.example.orderservice.grpc.LegCallFailure.RETRYABLE_TRANSPORT;
import static com.example.orderservice.grpc.LegCallFailure.UNKNOWN_OUTCOME;
import static com.example.orderservice.support.SagaHarness.optional;
import static com.example.orderservice.support.SagaHarness.required;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaScenariosTest {

    private final SagaHarness h = new SagaHarness();

    private static SagaHarness.Item[] trip() {
        return new SagaHarness.Item[]{required(BUS), required(HOTEL), optional(TOUR)};
    }

    private static String code(Throwable thrown) {
        return ((ApiException) thrown).getCode();
    }

    private List<String> reasons(UUID orderId) {
        return h.transitions(orderId).stream().filter(t -> t.getLegId() == null).map(OrderTransition::getReason).toList();
    }

    // ------------------------------------------------------------------ hold phase

    @Test
    void allHoldsSucceedThenPaymentConfirmsEveryLeg() {
        UUID orderId = h.awaitingPayment(trip());
        Order order = h.order(orderId);
        assertThat(order.getGrossAmount()).isEqualTo(5_000_000);
        assertThat(order.getNetAmount()).isEqualTo(5_000_000);
        assertThat(order.getExpiresAt()).isEqualTo(SagaHarness.START.plus(Duration.ofMinutes(13)));
        assertThat(h.allocations.findByOrderId(orderId)).hasSize(3).extracting(Allocation::getNetAmount)
                .containsExactlyInAnyOrder(1_200_000L, 3_000_000L, 800_000L);

        OrderPayment payment = h.startPayment(orderId);
        assertThat(h.ipnSuccess(payment, "14000001")).containsEntry("RspCode", "00");
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMING);
        h.settle();

        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        assertThat(h.legs(orderId)).allMatch(l -> l.getState() == LegState.CONFIRMED && l.getLegRef() != null);
        assertThat(h.providers.calls(SagaStep.CONFIRM)).hasSize(3);
        assertThat(h.providers.calls(SagaStep.RELEASE)).isEmpty();
        assertThat(h.events()).singleElement().satisfies(e -> {
            assertThat(e.getRoutingKey()).isEqualTo("order.confirmed");
            assertThat(e.getPayload().get("orderState").asText()).isEqualTo("CONFIRMED");
            assertThat(e.getPayload().get("legs")).hasSize(3);
            assertThat(e.getPayload().get("userEmail").asText()).isEqualTo("guest@example.test");
        });
        assertThat(reasons(orderId)).containsExactly("CHECKOUT", "ALL_HELD", "PAYMENT_SUCCEEDED", "CONFIRM_STARTED", "ALL_CONFIRMED");
    }

    @Test
    void confirmCarriesTheLegsNetAllocation() throws Exception {
        UUID orderId = h.awaitingPayment(required(BUS), required(HOTEL));
        OrderLeg hotel = h.leg(orderId, HOTEL);
        h.ipnSuccess(h.startPayment(orderId), "14000002");
        SagaOutboxEntry confirm = h.outbox.findByCommandId(SagaOutbox.commandId(hotel, SagaStep.CONFIRM)).orElseThrow();
        assertThat(com.checkinn.leg.v1.ConfirmRequest.parseFrom(SagaOutbox.request(confirm)).getPaidAmount())
                .isEqualTo(3_000_000L);
    }

    @Test
    void holdConflictKeepsOtherHoldsAndAReplacementReturnsTheOrderToAwaitingPayment() {
        h.providers.then(TOUR, SagaStep.HOLD, FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_CONFLICT));
        UUID orderId = h.checkout(trip());
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.NEEDS_REPLACEMENT);
        OrderLeg failed = h.leg(orderId, TOUR);
        assertThat(failed.getState()).isEqualTo(LegState.HOLD_FAILED);
        assertThat(failed.getFailureCode()).isEqualTo(LegFailureCode.CONFLICT);
        assertThat(h.leg(orderId, BUS).getState()).isEqualTo(LegState.HELD);
        assertThat(h.providers.calls(SagaStep.RELEASE)).isEmpty();

        h.clock.advance(Duration.ofMinutes(3));
        h.commands.replace(orderId, failed.getId(), h.selection(TOUR), h.owner);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.HOLDING);
        assertThat(h.order(orderId).getHoldingDeadline()).isEqualTo(h.clock.instant().plus(Duration.ofMinutes(10)));
        h.settle();

        Order order = h.order(orderId);
        assertThat(order.getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
        assertThat(order.getReplacementsUsed()).isEqualTo(1);
        OrderLeg replacement = h.leg(orderId, TOUR);
        assertThat(replacement.getReplacesLegId()).isEqualTo(failed.getId());
        assertThat(replacement.getGeneration()).isEqualTo(2);
        assertThat(h.providers.calls(BUS, SagaStep.HOLD)).hasSize(1);
        assertThat(h.providers.calls(HOTEL, SagaStep.HOLD)).hasSize(1);
        // Replacement never extends holds: expiry still follows the earliest, original holds.
        assertThat(order.getExpiresAt()).isEqualTo(SagaHarness.START.plus(Duration.ofMinutes(13)));
        assertThat(h.allocations.findByOrderId(orderId)).extracting(Allocation::getLegId)
                .doesNotContain(failed.getId()).contains(replacement.getId());
        assertThat(reasons(orderId)).containsSubsequence("HOLD_FAILED", "REPLACED", "ALL_HELD");
    }

    @Test
    void replayedReplacementCreatesNoSecondLeg() {
        h.providers.then(TOUR, SagaStep.HOLD, FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_CONFLICT));
        UUID orderId = h.checkout(trip());
        h.settle();
        OrderLeg failed = h.leg(orderId, TOUR);
        var selection = h.selection(TOUR);
        h.commands.replace(orderId, failed.getId(), selection, h.owner);
        h.commands.replace(orderId, failed.getId(), selection, h.owner);
        assertThat(h.legs(orderId)).hasSize(4);
        assertThat(h.order(orderId).getReplacementsUsed()).isEqualTo(1);
    }

    @Test
    void aThirdReplacementIsRejectedButAnOptionalLegCanStillBeDropped() {
        h.providers.then(TOUR, SagaStep.HOLD, FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_CONFLICT),
                FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_NOT_SELLABLE),
                FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_PRICE_CHANGED));
        UUID orderId = h.checkout(trip());
        h.settle();
        for (int i = 0; i < 2; i++) {
            h.commands.replace(orderId, h.leg(orderId, TOUR).getId(), h.selection(TOUR), h.owner);
            h.settle();
            assertThat(h.order(orderId).getState()).isEqualTo(OrderState.NEEDS_REPLACEMENT);
        }
        assertThat(h.leg(orderId, TOUR).getFailureCode()).isEqualTo(LegFailureCode.PRICE_CHANGED);
        UUID lastFailed = h.leg(orderId, TOUR).getId();
        assertThatThrownBy(() -> h.commands.replace(orderId, lastFailed, h.selection(TOUR), h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("REPLACEMENT_LIMIT_REACHED"));

        h.commands.drop(orderId, lastFailed, h.owner);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
    }

    @Test
    void droppingAnOptionalLegRepricesTheOrder() {
        h.providers.then(TOUR, SagaStep.HOLD, FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_CONFLICT));
        UUID orderId = h.checkout(trip());
        h.settle();
        OrderLeg tour = h.leg(orderId, TOUR);
        assertThat(h.order(orderId).getGrossAmount()).isEqualTo(5_000_000);

        h.commands.drop(orderId, tour.getId(), h.owner);
        h.commands.drop(orderId, tour.getId(), h.owner);

        Order order = h.order(orderId);
        assertThat(order.getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.DROPPED);
        assertThat(order.getGrossAmount()).isEqualTo(4_200_000);
        assertThat(h.allocations.findByOrderId(orderId)).hasSize(2)
                .extracting(Allocation::getNetAmount).containsExactlyInAnyOrder(1_200_000L, 3_000_000L);
    }

    @Test
    void aRequiredLegCannotBeDropped() {
        h.providers.then(BUS, SagaStep.HOLD, FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_CONFLICT));
        UUID orderId = h.checkout(trip());
        h.settle();
        UUID bus = h.leg(orderId, BUS).getId();
        assertThatThrownBy(() -> h.commands.drop(orderId, bus, h.owner)).satisfies(e -> assertThat(code(e)).isEqualTo("LEG_REQUIRED"));
        assertThat(h.leg(orderId, BUS).getState()).isEqualTo(LegState.HOLD_FAILED);
    }

    @Test
    void notSellableQuoteFailsTheLegWithoutHolding() {
        h.providers.then(TOUR, SagaStep.QUOTE, QuoteResponse.newBuilder().setOutcome(QuoteOutcome.QUOTE_OUTCOME_NOT_SELLABLE).build());
        UUID orderId = h.checkout(trip());
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.NEEDS_REPLACEMENT);
        assertThat(h.providers.calls(TOUR, SagaStep.HOLD)).isEmpty();
        assertThat(h.leg(orderId, TOUR).getFailureCode()).isEqualTo(LegFailureCode.NOT_SELLABLE);
    }

    @Test
    void paymentIsRefusedWhileALegNeedsReplacement() {
        h.providers.then(TOUR, SagaStep.HOLD, FakeLegProviders.holdOutcome(HoldOutcome.HOLD_OUTCOME_CONFLICT));
        UUID orderId = h.checkout(trip());
        h.settle();
        assertThatThrownBy(() -> h.startPayment(orderId)).satisfies(e -> assertThat(code(e)).isEqualTo("ORDER_NOT_PAYABLE"));
    }

    // ------------------------------------------------------------------ expiry and cancel before payment

    @Test
    void expiryReleasesEveryHoldAndThePointsReservation() {
        UUID orderId = h.awaitingPayment(trip());
        Order order = h.order(orderId);
        order.setPointsState(PointsState.HELD);
        order.setPointsReservationId(UUID.randomUUID());
        OrderPayment payment = h.startPayment(orderId);

        h.clock.advance(Duration.ofMinutes(12));
        assertThat(h.saga.dueForExpiry(10)).isEmpty();
        h.clock.advance(Duration.ofMinutes(1));
        assertThat(h.saga.dueForExpiry(10)).containsExactly(orderId);
        assertThat(h.saga.expire(orderId)).isTrue();
        assertThat(h.saga.expire(orderId)).isFalse();
        h.settle();

        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.EXPIRED);
        assertThat(h.order(orderId).getPointsState()).isEqualTo(PointsState.RELEASED);
        assertThat(h.loyalty.calls).containsExactly("release:" + orderId);
        assertThat(payment.getState()).isEqualTo(PaymentState.EXPIRED);
        assertThat(h.providers.calls(SagaStep.RELEASE)).hasSize(3);
        assertThat(h.legs(orderId)).allMatch(l -> l.getState() == LegState.RELEASED);
    }

    @Test
    void ownerCancelBeforePaymentReleasesEveryHold() {
        UUID orderId = h.awaitingPayment(trip());
        h.commands.cancel(orderId, h.owner);
        h.commands.cancel(orderId, h.owner);
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(h.providers.calls(SagaStep.RELEASE)).hasSize(3);
        assertThat(reasons(orderId)).endsWith("OWNER_CANCELLED");
    }

    @Test
    void anotherUsersOrderIsNotFound() {
        UUID orderId = h.awaitingPayment(trip());
        var stranger = new com.example.orderservice.security.CurrentUser(UUID.randomUUID(), "CUSTOMER");
        assertThatThrownBy(() -> h.commands.cancel(orderId, stranger)).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
    }

    @Test
    void holdingOrderWithAnUnansweredHoldExpiresAtItsDeadlineAndReleasesOnlyOnceTheHoldAnswers() {
        h.providers.then(BUS, SagaStep.HOLD, UNKNOWN_OUTCOME);
        UUID orderId = h.checkout(required(BUS), required(HOTEL));
        h.dispatcher.dispatchDue();
        h.dispatcher.dispatchDue();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.HOLDING);
        assertThat(h.leg(orderId, BUS).getState()).isEqualTo(LegState.PENDING);

        h.clock.advance(Duration.ofMinutes(10));
        assertThat(h.saga.expire(orderId)).isTrue();
        // The bus hold may exist at the provider, but it is never cancelled or released blindly (D14).
        assertThat(h.providers.calls(BUS, SagaStep.RELEASE)).isEmpty();
        assertThat(h.outbox(orderId)).noneMatch(e -> e.getLegId().equals(h.leg(orderId, BUS).getId()) && e.getStep() == SagaStep.RELEASE);
        h.settle();

        List<Call> busCalls = h.providers.calls.stream().filter(c -> c.type() == BUS).toList();
        assertThat(busCalls).extracting(Call::step).containsExactly(SagaStep.QUOTE, SagaStep.HOLD, SagaStep.HOLD, SagaStep.RELEASE);
        assertThat(busCalls.get(1).commandId()).isEqualTo(busCalls.get(2).commandId());
        assertThat(h.legs(orderId)).allMatch(l -> l.getState() == LegState.RELEASED);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.EXPIRED);
    }

    // ------------------------------------------------------------------ unknown outcomes (D14)

    @Test
    void unknownHoldOutcomesAreRetriedWithTheSameCommandAndHoldOnce() {
        h.providers.then(HOTEL, SagaStep.HOLD, UNKNOWN_OUTCOME, RETRYABLE_TRANSPORT);
        UUID orderId = h.awaitingPayment(required(BUS), required(HOTEL));
        List<Call> holds = h.providers.calls(HOTEL, SagaStep.HOLD);
        assertThat(holds).hasSize(3).extracting(Call::commandId).containsOnly(holds.get(0).commandId());
        assertThat(h.providers.effects.stream().filter(e -> e.startsWith("HOLD:" + holds.get(0).commandId()))).hasSize(1);
        assertThat(h.providers.calls(SagaStep.RELEASE)).isEmpty();
        SagaOutboxEntry entry = h.outbox.findByCommandId(UUID.fromString(holds.get(0).commandId())).orElseThrow();
        assertThat(entry.getAttempts()).isEqualTo(3);
        assertThat(entry.getStatus()).isEqualTo(OutboxStatus.COMPLETED);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
    }

    @Test
    void transientConfirmFailuresAreRetriedAndConfirmOnce() {
        h.providers.then(HOTEL, SagaStep.CONFIRM, RETRYABLE_TRANSPORT, UNKNOWN_OUTCOME);
        UUID orderId = h.paid(trip());
        h.settle();
        List<Call> confirms = h.providers.calls(HOTEL, SagaStep.CONFIRM);
        assertThat(confirms).hasSize(3).extracting(Call::commandId).containsOnly(confirms.get(0).commandId());
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        assertThat(h.providers.calls(SagaStep.RELEASE)).isEmpty();
        assertThat(h.providers.calls(SagaStep.CANCEL)).isEmpty();
    }

    @Test
    void anUnresolvedConfirmIsFlaggedForReviewAndNeverReleased() {
        h.providers.then(HOTEL, SagaStep.CONFIRM, UNKNOWN_OUTCOME, UNKNOWN_OUTCOME, RETRYABLE_TRANSPORT, UNKNOWN_OUTCOME);
        UUID orderId = h.paid(trip());
        h.settle();
        Order order = h.order(orderId);
        assertThat(order.getState()).isEqualTo(OrderState.CONFIRMING);
        assertThat(order.isNeedsReview()).isTrue();
        assertThat(order.getReviewReason()).isEqualTo("CONFIRM_RETRY_LIMIT");
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.HELD);
        assertThat(h.providers.calls(SagaStep.RELEASE)).isEmpty();
        assertThat(h.providers.calls(SagaStep.CANCEL)).isEmpty();
        assertThat(h.outbox(orderId)).filteredOn(e -> e.getStatus() == OutboxStatus.REVIEW_REQUIRED).singleElement()
                .satisfies(e -> assertThat(e.getStep()).isEqualTo(SagaStep.CONFIRM));
    }

    @Test
    void rejectedCommandsGoToReviewWithoutAnyRetry() {
        h.providers.then(HOTEL, SagaStep.HOLD, LegCallFailure.IDEMPOTENCY_CONFLICT);
        UUID orderId = h.checkout(required(HOTEL));
        h.settle();
        assertThat(h.providers.calls(HOTEL, SagaStep.HOLD)).hasSize(1);
        assertThat(h.order(orderId).isNeedsReview()).isTrue();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.HOLDING);
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.PENDING);
    }

    // ------------------------------------------------------------------ confirm phase and compensation

    @Test
    void aRequiredConfirmFailureCompensatesEveryLegAndRefundsTheFullAmount() {
        h.providers.then(BUS, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED));
        UUID orderId = h.paid(trip());
        h.settle();

        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.COMPENSATING);
        assertThat(h.leg(orderId, BUS).getState()).isEqualTo(LegState.CONFIRM_FAILED);
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.CANCELLED);
        assertThat(h.leg(orderId, HOTEL).getCancelInitiator()).isEqualTo(CancelInitiator.COMPENSATION);
        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.CANCELLED);
        assertThat(h.providers.calls(SagaStep.CANCEL)).hasSize(2);
        assertThat(h.providers.calls(SagaStep.RELEASE)).isEmpty();
        List<Refund> refunds = h.refunds(orderId);
        assertThat(refunds).extracting(Refund::getReason).containsExactlyInAnyOrder(RefundReason.CONFIRM_FAILED,
                RefundReason.COMPENSATION, RefundReason.COMPENSATION);
        assertThat(refunds.stream().mapToLong(Refund::getAmount).sum()).isEqualTo(h.order(orderId).getNetAmount());
        assertThat(h.allocations.findByOrderId(orderId)).allMatch(a -> a.getReservedAmount() == a.getNetAmount());
        assertThat(h.events()).isEmpty();

        h.succeedRefunds(orderId);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.REFUNDED);
        assertThat(reasons(orderId)).endsWith("REQUIRED_CONFIRM_FAILED", "REFUNDS_COMPLETED");
    }

    @Test
    void anOptionalConfirmFailureRefundsOnlyThatLeg() {
        h.providers.then(TOUR, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT));
        UUID orderId = h.paid(trip());
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.PARTIALLY_CONFIRMED);
        assertThat(h.refunds(orderId)).singleElement().satisfies(r -> {
            assertThat(r.getReason()).isEqualTo(RefundReason.CONFIRM_FAILED);
            assertThat(r.getAmount()).isEqualTo(800_000);
        });
        assertThat(h.providers.calls(SagaStep.CANCEL)).isEmpty();
        assertThat(h.events()).singleElement().satisfies(e -> {
            assertThat(e.getPayload().get("orderState").asText()).isEqualTo("PARTIALLY_CONFIRMED");
            assertThat(e.getPayload().get("refundAmount").asLong()).isEqualTo(800_000);
        });
    }

    @Test
    void aConfirmThatAnswersLateDuringCompensationIsCancelledNotReleased() {
        h.providers.then(BUS, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED));
        h.providers.then(HOTEL, SagaStep.CONFIRM, UNKNOWN_OUTCOME);
        UUID orderId = h.paid(required(BUS), required(HOTEL));
        h.settle();
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.CANCELLED);
        assertThat(h.providers.calls(HOTEL, SagaStep.CONFIRM)).hasSize(2);
        assertThat(h.providers.calls(SagaStep.RELEASE)).isEmpty();
        assertThat(h.providers.calls(HOTEL, SagaStep.CANCEL)).hasSize(1);
    }

    @Test
    void compensationCancelIsRetriedThenFlaggedForReviewAndTheOrderStaysCompensating() {
        h.providers.then(BUS, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED));
        h.providers.then(HOTEL, SagaStep.CANCEL, RETRYABLE_TRANSPORT, RETRYABLE_TRANSPORT, RETRYABLE_TRANSPORT, RETRYABLE_TRANSPORT);
        UUID orderId = h.paid(required(BUS), required(HOTEL));
        h.settle();
        Order order = h.order(orderId);
        assertThat(order.getState()).isEqualTo(OrderState.COMPENSATING);
        assertThat(order.isNeedsReview()).isTrue();
        assertThat(order.getReviewReason()).isEqualTo("CANCEL_RETRY_LIMIT");
        List<Call> cancels = h.providers.calls(HOTEL, SagaStep.CANCEL);
        assertThat(cancels).hasSize(4).extracting(Call::commandId).containsOnly(cancels.get(0).commandId());
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.CONFIRMED);

        h.succeedRefunds(orderId);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.COMPENSATING);
    }

    @Test
    void compensationCancelSucceedsAfterTransientFailures() {
        h.providers.then(BUS, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED));
        h.providers.then(HOTEL, SagaStep.CANCEL, RETRYABLE_TRANSPORT, UNKNOWN_OUTCOME);
        UUID orderId = h.paid(required(BUS), required(HOTEL));
        h.settle();
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.CANCELLED);
        assertThat(h.order(orderId).isNeedsReview()).isFalse();
        h.succeedRefunds(orderId);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.REFUNDED);
    }

    // ------------------------------------------------------------------ recovery

    @Test
    void confirmCommandsCommittedWithPaidAreSentAfterARestart() {
        UUID orderId = h.awaitingPayment(trip());
        h.ipnSuccess(h.startPayment(orderId), "14000003");
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMING);
        assertThat(h.providers.calls(SagaStep.CONFIRM)).isEmpty();
        // One command was claimed by an instance that died before calling the provider.
        SagaOutboxEntry claimedByDeadInstance = h.outbox(orderId).stream().filter(e -> e.getStep() == SagaStep.CONFIRM).findFirst().orElseThrow();
        claimedByDeadInstance.setAttempts(1);
        claimedByDeadInstance.setNextAttemptAt(h.clock.instant().plus(h.properties.lease()));

        SagaDispatcher restarted = new SagaDispatcher(h.outbox, h.locks, h.engine, h.providers,
                new SagaHarness.NoTransactions(), h.properties, h.clock);
        assertThat(restarted.dispatchDue()).isEqualTo(2);
        h.clock.advance(h.properties.lease());
        assertThat(restarted.dispatchDue()).isEqualTo(1);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        assertThat(claimedByDeadInstance.getAttempts()).isEqualTo(2);
    }

    @Test
    void aRowWhoseLeaseLapsedIsClaimedAgain() {
        UUID orderId = h.checkout(required(HOTEL));
        SagaOutboxEntry quote = h.outbox(orderId).get(0);
        quote.setAttempts(1);
        quote.setNextAttemptAt(h.clock.instant());
        h.settle();
        assertThat(quote.getAttempts()).isEqualTo(2);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
    }

    // ------------------------------------------------------------------ payment callbacks

    @Test
    void aDuplicateIpnHasNoSecondEffect() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        assertThat(h.ipnSuccess(payment, "14000004")).containsEntry("RspCode", "00");
        assertThat(h.ipnSuccess(payment, "14000004")).containsEntry("RspCode", "02");
        h.settle();
        assertThat(h.providers.calls(SagaStep.CONFIRM)).hasSize(3);
        assertThat(reasons(orderId).stream().filter("PAYMENT_SUCCEEDED"::equals)).hasSize(1);
        var returned = h.paymentController.vnpayReturn(h.vnpayQuery(payment, "00", payment.getAmount(), "14000004", true));
        assertThat(returned.outcome()).isEqualTo("SUCCEEDED");
        assertThat(returned.orderState()).isEqualTo(OrderState.CONFIRMED);
    }

    @Test
    void aBadSignatureIsRejectedAndChangesNothing() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        Map<String, String> forged = h.vnpayQuery(payment, "00", payment.getAmount(), "14000005", false);
        assertThat(h.paymentController.vnpayIpn(forged)).containsEntry("RspCode", "97");
        assertThatThrownBy(() -> h.paymentController.vnpayReturn(forged)).satisfies(e -> assertThat(code(e)).isEqualTo("INVALID_CALLBACK"));
        Map<String, String> tampered = h.vnpayQuery(payment, "00", payment.getAmount(), "14000005", true);
        tampered.put("vnp_Amount", "100");
        assertThat(h.paymentController.vnpayIpn(tampered)).containsEntry("RspCode", "97");
        assertThat(payment.getState()).isEqualTo(PaymentState.OPEN);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
    }

    @Test
    void aSignedAmountMismatchFlagsTheAttemptAndLeavesTheOrder() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        assertThat(h.paymentController.vnpayIpn(h.vnpayQuery(payment, "00", payment.getAmount() - 1, "14000006", true)))
                .containsEntry("RspCode", "04");
        assertThat(payment.getState()).isEqualTo(PaymentState.REVIEW_REQUIRED);
        assertThat(payment.getProviderTransactionNo()).isNull();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
    }

    @Test
    void anUnknownTxnRefIsNotFound() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        Map<String, String> query = h.vnpayQuery(payment, "00", payment.getAmount(), "14000007", true);
        query.put("vnp_TxnRef", "unknown");
        query.put("vnp_SecureHash", com.example.orderservice.payment.VnPayUtil.hmacSHA512(SagaHarness.SECRET,
                com.example.orderservice.payment.VnPayUtil.buildQuery(withoutHash(query))));
        assertThat(h.paymentController.vnpayIpn(query)).containsEntry("RspCode", "01");
    }

    private static Map<String, String> withoutHash(Map<String, String> query) {
        Map<String, String> copy = new java.util.HashMap<>(query);
        copy.remove("vnp_SecureHash");
        return copy;
    }

    @Test
    void aFailedPaymentLeavesTheOrderPayableAndANewAttemptCanStart() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment first = h.startPayment(orderId);
        assertThat(h.paymentController.vnpayIpn(h.vnpayQuery(first, "24", first.getAmount(), "0", true))).containsEntry("RspCode", "00");
        assertThat(first.getState()).isEqualTo(PaymentState.FAILED);
        assertThat(first.getProviderTransactionNo()).isNull();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);

        var second = h.paymentService.createVnPay(orderId, h.owner, null);
        assertThat(second.created()).isTrue();
        assertThat(second.paymentId()).isNotEqualTo(first.getId());
    }

    @Test
    void thePaymentLinkNeverOutlivesTheOrderAndOnlyOneAttemptIsOpen() {
        UUID orderId = h.awaitingPayment(trip());
        h.clock.advance(Duration.ofMinutes(5));
        var link = h.paymentService.createVnPay(orderId, h.owner, "203.0.113.7");
        assertThat(link.created()).isTrue();
        assertThat(link.expiresAt()).isEqualTo(h.order(orderId).getExpiresAt());
        assertThat(link.paymentUrl()).contains("vnp_ExpireDate=20270101071300").contains("vnp_Amount=500000000")
                .contains("vnp_SecureHash=");
        var again = h.paymentService.createVnPay(orderId, h.owner, "203.0.113.7");
        assertThat(again.created()).isFalse();
        assertThat(again.paymentId()).isEqualTo(link.paymentId());
        assertThat(h.payments(orderId)).filteredOn(p -> p.getState() == PaymentState.OPEN).hasSize(1);

        h.clock.advance(Duration.ofSeconds(7 * 60 + 30));
        assertThatThrownBy(() -> h.paymentService.createVnPay(orderId, h.owner, null))
                .satisfies(e -> assertThat(code(e)).isEqualTo("ORDER_EXPIRED"));
    }

    @Test
    void successAfterExpiryIsRefundedInFullAndNeverConfirmed() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        h.clock.advance(Duration.ofMinutes(13));
        h.saga.expire(orderId);
        assertThat(h.ipnSuccess(payment, "14000008")).containsEntry("RspCode", "00");
        h.settle();

        assertThat(payment.getState()).isEqualTo(PaymentState.SUCCEEDED);
        assertThat(payment.isLate()).isTrue();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.EXPIRED);
        assertThat(h.refunds(orderId)).singleElement().satisfies(r -> {
            assertThat(r.getReason()).isEqualTo(RefundReason.LATE_PAYMENT);
            assertThat(r.getAmount()).isEqualTo(payment.getAmount());
            assertThat(r.getAllocationId()).isNull();
        });
        assertThat(h.providers.calls(SagaStep.CONFIRM)).isEmpty();
        assertThat(h.ipnSuccess(payment, "14000008")).containsEntry("RspCode", "02");
        assertThat(h.refunds(orderId)).hasSize(1);
    }

    @Test
    void successForASupersededAttemptIsRefundedEvenWhileTheOrderAwaitsPayment() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment old = h.startPayment(orderId);
        old.setExpiresAt(h.clock.instant());
        h.clock.advance(Duration.ofSeconds(1));
        h.startPayment(orderId);
        assertThat(old.getState()).isEqualTo(PaymentState.EXPIRED);
        h.ipnSuccess(old, "14000009");
        assertThat(old.isLate()).isTrue();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
        assertThat(h.refunds(orderId)).extracting(Refund::getReason).containsExactly(RefundReason.LATE_PAYMENT);
    }

    @Test
    void aTransactionNumberPaysOnlyOneAttempt() {
        UUID first = h.awaitingPayment(trip());
        UUID second = h.awaitingPayment(required(BUS));
        h.ipnSuccess(h.startPayment(first), "14000010");
        OrderPayment reused = h.startPayment(second);
        assertThat(h.ipnSuccess(reused, "14000010")).containsEntry("RspCode", "99");
        assertThat(reused.getState()).isEqualTo(PaymentState.REVIEW_REQUIRED);
        assertThat(h.order(second).getState()).isEqualTo(OrderState.AWAITING_PAYMENT);
    }

    @Test
    void paymentCallbacksLockTheOrderBeforeItsLegsAndPayments() {
        UUID orderId = h.awaitingPayment(trip());
        OrderPayment payment = h.startPayment(orderId);
        h.db.lockLog.clear();
        h.ipnSuccess(payment, "14000011");
        assertThat(h.db.lockLog).containsExactly("order", "legs", "payments", "allocations");

        h.db.lockLog.clear();
        h.settle();
        List<String> log = List.copyOf(h.db.lockLog);
        for (int i = 0; i < log.size(); i++) {
            if (!log.get(i).equals("order")) {
                assertThat(log.subList(0, i)).as("every lock follows an order lock").contains("order");
            }
            if (log.get(i).equals("legs")) assertThat(log.get(i - 1)).isEqualTo("order");
        }
    }

    // ------------------------------------------------------------------ checkout

    @Test
    void checkoutIsIdempotentPerKeyAndRejectsAChangedRequest() {
        UUID orderId = h.checkout(required(HOTEL));
        Order order = h.order(orderId);
        List<UUID> items = List.of(h.leg(orderId, HOTEL).getTripItemId());
        var replay = h.checkout(order.getTripId(), items, order.getIdempotencyKey());
        assertThat(replay.created()).isFalse();
        assertThat(replay.order().id()).isEqualTo(orderId);

        var changed = new com.example.orderservice.order.OrderCheckoutService.CheckoutRequest(order.getTripId(), items,
                new com.example.orderservice.order.OrderCheckoutService.ContactInput("Other", "guest@example.test", "+84900000000"));
        assertThatThrownBy(() -> h.checkout.replay(h.owner, order.getIdempotencyKey(), changed))
                .satisfies(e -> assertThat(code(e)).isEqualTo("IDEMPOTENCY_CONFLICT"));
        assertThatThrownBy(() -> h.checkout(order.getTripId(), items, "another-key-1"))
                .satisfies(e -> {
                    assertThat(code(e)).isEqualTo("ITEM_IN_ACTIVE_ORDER");
                    assertThat(((ApiException) e).getFields()).containsKey(items.get(0).toString());
                });

        h.commands.cancel(orderId, h.owner);
        assertThat(h.checkout(order.getTripId(), items, "another-key-2").created()).isTrue();
    }

    @Test
    void checkoutSnapshotsLegsAndStartsWithQuotes() {
        UUID orderId = h.checkout(trip());
        Order order = h.order(orderId);
        assertThat(order.getState()).isEqualTo(OrderState.HOLDING);
        assertThat(order.getTitle()).isEqualTo("Sa Pa");
        assertThat(order.getHoldingDeadline()).isEqualTo(SagaHarness.START.plus(Duration.ofMinutes(10)));
        assertThat(h.legs(orderId)).extracting(OrderLeg::getLegType).containsExactly(BUS, HOTEL, TOUR);
        assertThat(h.legs(orderId)).extracting(OrderLeg::isRequired).containsExactly(true, true, false);
        assertThat(h.legs(orderId)).allMatch(l -> l.getGeneration() == 1 && l.getState() == LegState.PENDING);
        assertThat(h.outbox(orderId)).hasSize(3).allMatch(e -> e.getStep() == SagaStep.QUOTE);
        assertThat(h.leg(orderId, BUS).getServiceStartsAt()).isEqualTo(java.time.Instant.parse("2027-01-10T01:00:00Z"));
    }

    @Test
    void ownerViewShowsPendingWorkButNoProviderReferences() throws Exception {
        UUID orderId = h.checkout(required(BUS), required(HOTEL));
        var pending = h.queries.detail(orderId, h.owner);
        assertThat(pending.legs()).allMatch(l -> l.pendingAction() == SagaStep.QUOTE);
        h.settle();
        OrderPayment payment = h.startPayment(orderId);
        h.ipnSuccess(payment, "14000012");
        h.settle();
        var detail = h.queries.detail(orderId, h.owner);
        assertThat(detail.legs()).allMatch(l -> l.pendingAction() == null && l.allocation() != null);
        assertThat(detail.transitions()).isNotEmpty();
        String body = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsString(detail);
        assertThat(body).doesNotContain("hold-").doesNotContain("ref-").doesNotContain(payment.getTxnRef())
                .doesNotContain("14000012").doesNotContain("commandId");
        var stranger = new com.example.orderservice.security.CurrentUser(UUID.randomUUID(), "CUSTOMER");
        assertThatThrownBy(() -> h.queries.detail(orderId, stranger)).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        var admin = new com.example.orderservice.security.CurrentUser(UUID.randomUUID(), "ADMIN");
        assertThat(h.queries.detail(orderId, admin).id()).isEqualTo(orderId);
        assertThat(h.queries.list(h.owner, List.of(OrderState.CONFIRMED), 0, 20).items()).singleElement()
                .satisfies(s -> assertThat(s.legTypes()).containsExactly(LegType.HOTEL, LegType.BUS));
    }
}
