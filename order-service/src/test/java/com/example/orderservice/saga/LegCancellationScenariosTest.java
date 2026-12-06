package com.example.orderservice.saga;

import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.example.orderservice.admin.AdminViews;
import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.CancelInitiator;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.ProcessedEvent;
import com.example.orderservice.domain.ProcessedEventStatus;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.event.LegCancellationListener;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.event.ProviderCancellationIntake;
import com.example.orderservice.event.ProviderCancellationIntake.LegCancelledByProvider;
import com.example.orderservice.event.ProviderCancellationIntake.Result;
import com.example.orderservice.grpc.LegCallFailure;
import com.example.orderservice.order.OrderViews;
import com.example.orderservice.support.FakeLegProviders;
import com.example.orderservice.support.SagaHarness;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.example.orderservice.domain.LegType.BUS;
import static com.example.orderservice.domain.LegType.HOTEL;
import static com.example.orderservice.domain.LegType.TOUR;
import static com.example.orderservice.support.SagaHarness.optional;
import static com.example.orderservice.support.SagaHarness.required;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Guest cancels after confirmation (O11-O14) and provider cancellation intake (api-contract 8.1). */
class LegCancellationScenariosTest {

    private final SagaHarness h = new SagaHarness();

    private static SagaHarness.Item[] trip() {
        return new SagaHarness.Item[]{required(BUS), required(HOTEL), optional(TOUR)};
    }

    private static String code(Throwable thrown) {
        return ((ApiException) thrown).getCode();
    }

    private UUID confirmed() {
        UUID orderId = h.paid(trip());
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        return orderId;
    }

    /** 1 000 000 VND of points over a 5 000 000 gross, spread over the legs before payment. */
    private UUID confirmedWithDiscount() {
        UUID orderId = h.awaitingPayment(trip());
        Order order = h.order(orderId);
        order.setPointsState(PointsState.HELD);
        order.setPointsReservationId(UUID.randomUUID());
        order.setPointsUsed(10_000);
        order.setDiscountAmount(1_000_000);
        new AllocationLedger(h.allocations, h.loyalty, new SagaTransitions(h.transitions, h.clock)).reprice(h.locks.require(orderId));
        OrderPayment payment = h.startPayment(orderId);
        h.ipnSuccess(payment, "14000101");
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        return orderId;
    }

    private Allocation allocation(UUID orderId, LegType type) {
        UUID legId = h.leg(orderId, type).getId();
        return h.allocations.findByOrderId(orderId).stream().filter(a -> a.getLegId().equals(legId)).findFirst().orElseThrow();
    }

    private OrderViews.RefundQuoteLeg line(OrderViews.RefundQuote quote, UUID orderId, LegType type) {
        UUID legId = h.leg(orderId, type).getId();
        return quote.legs().stream().filter(l -> l.legId().equals(legId)).findFirst().orElseThrow();
    }

    private OrderViews.LegView view(OrderViews.OrderDetail detail, UUID legId) {
        return detail.legs().stream().filter(l -> l.id().equals(legId)).findFirst().orElseThrow();
    }

    private void at(String instant) {
        h.clock.advance(Duration.between(h.clock.instant(), Instant.parse(instant)));
    }

    private LegCancelledByProvider providerEvent(String eventId, OrderLeg leg, String provider) {
        return new LegCancelledByProvider(eventId, ProviderCancellationIntake.EVENT_TYPE, provider, leg.getId().toString(),
                leg.getLegRef() == null ? "hold-" + leg.getId() : leg.getLegRef(), "MIN_GROUP_NOT_MET");
    }

    private List<OrderEventOutboxEntry> providerCancelEmails() {
        return h.events().stream().filter(e -> e.getRoutingKey().equals(OrderEvents.ORDER_LEG_CANCELLED_BY_PROVIDER)).toList();
    }

    private List<String> orderReasons(UUID orderId) {
        return h.transitions(orderId).stream().filter(t -> t.getLegId() == null).map(OrderTransition::getReason).toList();
    }

    // ------------------------------------------------------------------ quotes

    @Test
    void theQuoteCapsTheRefundAtTheNetAllocationAndTheCancelRefundsThatNet() {
        UUID orderId = confirmedWithDiscount();
        Allocation tourAllocation = allocation(orderId, TOUR);
        assertThat(tourAllocation.getNetAmount()).isLessThan(800_000);

        UUID tourId = h.leg(orderId, TOUR).getId();
        OrderViews.RefundQuote quote = h.refundQuotes.legQuote(orderId, tourId, h.owner);
        OrderViews.RefundQuoteLeg tour = quote.legs().get(0);
        assertThat(tour.providerRefundable()).isEqualTo(800_000);
        assertThat(tour.refundableAmount()).isEqualTo(tourAllocation.getNetAmount());
        assertThat(tour.pointsToReturn()).isEqualTo(tourAllocation.getPointsAllocated());
        assertThat(tour.policyCode()).isEqualTo("TOUR_FLEX");
        assertThat(tour.cancellable()).isTrue();
        assertThat(quote.totalRefundable()).isEqualTo(tourAllocation.getNetAmount());

        OrderViews.OrderDetail accepted = h.commands.cancelLeg(orderId, tourId, tour.refundableAmount(), h.owner);
        assertThat(view(accepted, tourId).pendingAction()).isEqualTo(SagaStep.CANCEL);
        h.commands.cancelLeg(orderId, tourId, tour.refundableAmount(), h.owner);
        assertThat(h.providers.calls(SagaStep.CANCEL)).isEmpty();
        h.settle();

        OrderLeg cancelled = h.leg(orderId, TOUR);
        assertThat(cancelled.getState()).isEqualTo(LegState.CANCELLED);
        assertThat(cancelled.getCancelInitiator()).isEqualTo(CancelInitiator.GUEST);
        assertThat(h.providers.calls(TOUR, SagaStep.CANCEL)).hasSize(1);
        Refund refund = h.refunds(orderId).get(0);
        assertThat(h.refunds(orderId)).hasSize(1);
        assertThat(refund.getReason()).isEqualTo(RefundReason.GUEST_CANCEL);
        assertThat(refund.getAmount()).isEqualTo(tourAllocation.getNetAmount());
        assertThat(refund.getPointsReturned()).isEqualTo(tourAllocation.getPointsAllocated());
        assertThat(h.leg(orderId, BUS).getState()).isEqualTo(LegState.CONFIRMED);
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.CONFIRMED);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);

        h.commands.cancelLeg(orderId, tourId, 1L, h.owner);
        assertThat(h.providers.calls(TOUR, SagaStep.CANCEL)).hasSize(1);
    }

    @Test
    void theQuoteFollowsEachPolicyBandAndCountsWhatWasAlreadyRefunded() {
        UUID orderId = confirmed();
        allocation(orderId, BUS).setRefundedAmount(700_000);
        // 17:00 in Vietnam on 9 January: the bus leaves in 15 h, the tour starts in 2 days, hotel check-in is tomorrow 14:00.
        at("2027-01-09T10:00:00Z");

        OrderViews.RefundQuote quote = h.refundQuotes.orderQuote(orderId, h.owner);
        OrderViews.RefundQuoteLeg bus = line(quote, orderId, BUS);
        assertThat(bus.alreadyRefunded()).isEqualTo(700_000);
        assertThat(bus.providerRefundable()).isEqualTo(600_000);
        assertThat(bus.refundableAmount()).isEqualTo(500_000);
        OrderViews.RefundQuoteLeg tour = line(quote, orderId, TOUR);
        assertThat(tour.providerRefundable()).isEqualTo(400_000);
        assertThat(tour.refundableAmount()).isEqualTo(400_000);
        OrderViews.RefundQuoteLeg hotel = line(quote, orderId, HOTEL);
        assertThat(hotel.cancellable()).isFalse();
        assertThat(hotel.reason()).isEqualTo("NOT_CANCELLABLE");
        assertThat(hotel.refundableAmount()).isZero();
        assertThat(quote.totalRefundable()).isEqualTo(900_000);

        assertThatThrownBy(() -> h.commands.cancelLeg(orderId, h.leg(orderId, HOTEL).getId(), null, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("LEG_NOT_CANCELLABLE"));
    }

    @Test
    void aChangedQuoteLeavesTheLegUntouchedAndALowerProviderAmountIsAccepted() {
        UUID orderId = confirmed();
        UUID tourId = h.leg(orderId, TOUR).getId();
        at("2027-01-06T00:00:00Z");

        assertThatThrownBy(() -> h.commands.cancelLeg(orderId, tourId, 800_000L, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("REFUND_QUOTE_CHANGED"));
        assertThat(h.outbox(orderId).stream().filter(e -> e.getStep() == SagaStep.CANCEL)).isEmpty();
        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.CONFIRMED);

        h.providers.then(TOUR, SagaStep.CANCEL, CancelResponse.newBuilder()
                .setOutcome(CancelOutcome.CANCEL_OUTCOME_CANCELLED).setRefundableAmount(300_000).build());
        h.commands.cancelLeg(orderId, tourId, 400_000L, h.owner);
        h.settle();

        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.CANCELLED);
        assertThat(h.refunds(orderId)).singleElement().satisfies(r -> assertThat(r.getAmount()).isEqualTo(300_000));
    }

    @Test
    void aLegWhoseServiceStartedCannotBeCancelled() {
        UUID orderId = confirmed();
        at("2027-01-10T02:00:00Z");
        UUID busId = h.leg(orderId, BUS).getId();

        assertThat(h.refundQuotes.legQuote(orderId, busId, h.owner).legs().get(0).reason()).isEqualTo("SERVICE_STARTED");
        assertThatThrownBy(() -> h.commands.cancelLeg(orderId, busId, null, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("LEG_NOT_CANCELLABLE"));
        assertThat(h.outbox(orderId).stream().filter(e -> e.getStep() == SagaStep.CANCEL)).isEmpty();
    }

    @Test
    void ordersThatAreNotSettledHaveNothingToQuoteOrCancelPerLeg() {
        UUID orderId = h.awaitingPayment(trip());
        UUID tourId = h.leg(orderId, TOUR).getId();

        assertThatThrownBy(() -> h.refundQuotes.orderQuote(orderId, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("ORDER_NOT_CANCELLABLE"));
        assertThatThrownBy(() -> h.refundQuotes.legQuote(orderId, tourId, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("LEG_NOT_CANCELLABLE"));
        assertThatThrownBy(() -> h.commands.cancelLeg(orderId, tourId, null, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("ORDER_NOT_CANCELLABLE"));
        assertThatThrownBy(() -> h.refundQuotes.orderQuote(orderId, h.admin))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    // ------------------------------------------------------------------ whole-order cancel

    @Test
    void cancellingEveryConfirmedLegCancelsTheOrder() {
        UUID orderId = confirmed();
        OrderViews.RefundQuote quote = h.refundQuotes.orderQuote(orderId, h.owner);
        assertThat(quote.totalRefundable()).isEqualTo(5_000_000);

        assertThatThrownBy(() -> h.commands.cancel(orderId, 4_000_000L, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("REFUND_QUOTE_CHANGED"));
        OrderViews.OrderDetail accepted = h.commands.cancel(orderId, 5_000_000L, h.owner);
        assertThat(accepted.state()).isEqualTo(OrderState.CONFIRMED);
        assertThat(accepted.legs()).allSatisfy(l -> assertThat(l.pendingAction()).isEqualTo(SagaStep.CANCEL));
        h.commands.cancel(orderId, 5_000_000L, h.owner);
        h.settle();

        assertThat(h.providers.calls(SagaStep.CANCEL)).hasSize(3);
        assertThat(h.legs(orderId)).allSatisfy(l -> assertThat(l.getState()).isEqualTo(LegState.CANCELLED));
        assertThat(h.refunds(orderId)).hasSize(3).allSatisfy(r -> assertThat(r.getReason()).isEqualTo(RefundReason.GUEST_CANCEL));
        assertThat(h.refunds(orderId).stream().mapToLong(Refund::getAmount).sum()).isEqualTo(5_000_000);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(orderReasons(orderId)).contains("GUEST_CANCELLED");

        h.commands.cancel(orderId, null, h.owner);
        assertThat(h.providers.calls(SagaStep.CANCEL)).hasSize(3);
    }

    @Test
    void aPartiallyConfirmedOrderIsCancelledWhenItsLastConfirmedLegIs() {
        h.providers.then(TOUR, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT));
        UUID orderId = h.paid(trip());
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.PARTIALLY_CONFIRMED);

        h.commands.cancelLeg(orderId, h.leg(orderId, BUS).getId(), null, h.owner);
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.PARTIALLY_CONFIRMED);
        h.commands.cancelLeg(orderId, h.leg(orderId, HOTEL).getId(), null, h.owner);
        h.settle();

        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(h.refunds(orderId)).extracting(Refund::getReason)
                .containsExactlyInAnyOrder(RefundReason.CONFIRM_FAILED, RefundReason.GUEST_CANCEL, RefundReason.GUEST_CANCEL);
    }

    @Test
    void aWholeOrderCancelWithNoCancellableLegIsRefused() {
        UUID orderId = confirmed();
        at("2027-01-12T00:00:00Z");
        assertThatThrownBy(() -> h.commands.cancel(orderId, null, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("ORDER_NOT_CANCELLABLE"));
    }

    @Test
    void aWholeOrderCancelReplayAfterTheGuestCancelledWhatItCouldIsAccepted() {
        UUID orderId = confirmed();
        h.commands.cancelLeg(orderId, h.leg(orderId, TOUR).getId(), null, h.owner);
        h.settle();
        at("2027-01-10T02:00:00Z");

        OrderViews.OrderDetail replay = h.commands.cancel(orderId, null, h.owner);

        assertThat(replay.state()).isEqualTo(OrderState.CONFIRMED);
        assertThat(h.providers.calls(SagaStep.CANCEL)).hasSize(1);
        assertThat(h.leg(orderId, BUS).getState()).isEqualTo(LegState.CONFIRMED);
    }

    @Test
    void aGuestCancelTheProviderRefusesLeavesTheLegConfirmedWithAVisibleNote() {
        UUID orderId = confirmed();
        UUID tourId = h.leg(orderId, TOUR).getId();
        h.providers.then(TOUR, SagaStep.CANCEL, CancelResponse.newBuilder()
                .setOutcome(CancelOutcome.CANCEL_OUTCOME_NOT_CANCELLABLE).build());
        h.commands.cancelLeg(orderId, tourId, null, h.owner);
        h.settle();

        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.CONFIRMED);
        assertThat(h.refunds(orderId)).isEmpty();
        assertThat(h.order(orderId).isNeedsReview()).isFalse();
        assertThat(h.queries.detail(orderId, h.owner).transitions())
                .anySatisfy(t -> {
                    assertThat(t.legId()).isEqualTo(tourId);
                    assertThat(t.reason()).isEqualTo(SagaEngine.GUEST_CANCEL_REFUSED);
                });
    }

    // ------------------------------------------------------------------ provider cancellation intake

    @Test
    void aProviderCancellationRefundsTheFullNetOnceAndEmailsTheOwner() {
        UUID orderId = confirmedWithDiscount();
        OrderLeg tour = h.leg(orderId, TOUR);
        Allocation allocation = allocation(orderId, TOUR);
        LegCancelledByProvider event = providerEvent(UUID.randomUUID().toString(), tour, "TOUR");

        assertThat(h.providerCancellations.handle(event)).isEqualTo(Result.CANCELLED);
        assertThat(h.providerCancellations.handle(event)).isEqualTo(Result.DUPLICATE);

        OrderLeg cancelled = h.leg(orderId, TOUR);
        assertThat(cancelled.getState()).isEqualTo(LegState.CANCELLED);
        assertThat(cancelled.getCancelInitiator()).isEqualTo(CancelInitiator.PROVIDER);
        assertThat(cancelled.getCancelReason()).isEqualTo("MIN_GROUP_NOT_MET");
        assertThat(h.refunds(orderId)).singleElement().satisfies(r -> {
            assertThat(r.getReason()).isEqualTo(RefundReason.PROVIDER_CANCELLED);
            assertThat(r.getAmount()).isEqualTo(allocation.getNetAmount());
            assertThat(r.getPointsReturned()).isEqualTo(allocation.getPointsAllocated());
        });
        assertThat(providerCancelEmails()).singleElement().satisfies(e -> {
            assertThat(e.getPayload().get("reasonCode").asText()).isEqualTo("MIN_GROUP_NOT_MET");
            assertThat(e.getPayload().get("refundAmount").asLong()).isEqualTo(allocation.getNetAmount());
        });
        assertThat(h.leg(orderId, BUS).getState()).isEqualTo(LegState.CONFIRMED);
        assertThat(h.leg(orderId, HOTEL).getState()).isEqualTo(LegState.CONFIRMED);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        assertThat(h.db.all(ProcessedEvent.class)).singleElement()
                .satisfies(p -> assertThat(p.getStatus()).isEqualTo(ProcessedEventStatus.PROCESSED));
    }

    @Test
    void aProviderCancellationWinsOverAGuestCancelStillInFlight() {
        UUID orderId = confirmed();
        OrderLeg tour = h.leg(orderId, TOUR);
        h.commands.cancelLeg(orderId, tour.getId(), null, h.owner);

        h.providerCancellations.handle(providerEvent(UUID.randomUUID().toString(), tour, "TOUR"));
        h.settle();

        assertThat(h.leg(orderId, TOUR).getCancelInitiator()).isEqualTo(CancelInitiator.PROVIDER);
        assertThat(h.refunds(orderId)).singleElement().satisfies(r -> {
            assertThat(r.getReason()).isEqualTo(RefundReason.PROVIDER_CANCELLED);
            assertThat(r.getAmount()).isEqualTo(800_000);
        });
    }

    @Test
    void theLastLegCancelledByItsProviderCancelsTheOrder() {
        h.providers.then(TOUR, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT));
        UUID orderId = h.paid(required(BUS), optional(TOUR));
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.PARTIALLY_CONFIRMED);

        h.providerCancellations.handle(providerEvent(UUID.randomUUID().toString(), h.leg(orderId, BUS), "TRANSPORT"));

        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(orderReasons(orderId)).contains("PROVIDER_CANCELLED");
    }

    @Test
    void aProviderCancellationWhileTheConfirmIsUnansweredFlagsTheOrderForAnAdmin() {
        h.providers.then(TOUR, SagaStep.CONFIRM, LegCallFailure.RETRYABLE_TRANSPORT);
        UUID orderId = h.paid(trip());
        h.dispatcher.dispatchDue();
        OrderLeg tour = h.leg(orderId, TOUR);
        assertThat(tour.getState()).isEqualTo(LegState.HELD);

        assertThat(h.providerCancellations.handle(providerEvent("e-confirming", tour, "TOUR"))).isEqualTo(Result.IGNORED);
        assertThat(h.order(orderId).isNeedsReview()).isTrue();
        assertThat(h.order(orderId).getReviewReason()).isEqualTo(SagaEngine.PROVIDER_CANCELLED_WHILE_CONFIRMING);
        h.settle();

        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.CONFIRMED);
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        assertThat(h.refunds(orderId)).isEmpty();
        assertThat(h.db.all(ProcessedEvent.class)).singleElement()
                .satisfies(p -> assertThat(p.getStatus()).isEqualTo(ProcessedEventStatus.IGNORED));
        assertThat(h.adminQueries.attention(0, 20).items()).singleElement().satisfies(a -> {
            assertThat(a.orderId()).isEqualTo(orderId);
            assertThat(a.reviewReason()).isEqualTo(SagaEngine.PROVIDER_CANCELLED_WHILE_CONFIRMING);
            assertThat(a.state()).isEqualTo(OrderState.CONFIRMED);
            assertThat(a.reasons()).containsExactly(AdminViews.AttentionReason.CONFIRM_STUCK);
        });
    }

    @Test
    void eventsThatMatchNoConfirmedLegAreRecordedAsIgnored() {
        UUID holding = h.checkout(trip());
        OrderLeg pending = h.leg(holding, TOUR);
        assertThat(h.order(holding).getState()).isEqualTo(OrderState.HOLDING);
        assertThat(h.providerCancellations.handle(providerEvent("e-holding", pending, "TOUR"))).isEqualTo(Result.IGNORED);
        assertThat(h.leg(holding, TOUR).getState()).isEqualTo(LegState.PENDING);
        assertThat(h.order(holding).isNeedsReview()).isFalse();

        UUID orderId = confirmed();
        OrderLeg tour = h.leg(orderId, TOUR);
        assertThat(h.providerCancellations.handle(new LegCancelledByProvider("e-ref", ProviderCancellationIntake.EVENT_TYPE,
                "TOUR", tour.getId().toString(), "someone-else", "DEPARTURE_CANCELLED"))).isEqualTo(Result.IGNORED);
        assertThat(h.providerCancellations.handle(providerEvent("e-provider", tour, "TRANSPORT"))).isEqualTo(Result.IGNORED);
        assertThat(h.providerCancellations.handle(new LegCancelledByProvider("e-unknown", ProviderCancellationIntake.EVENT_TYPE,
                "TOUR", UUID.randomUUID().toString(), "x", "DEPARTURE_CANCELLED"))).isEqualTo(Result.IGNORED);
        assertThat(h.providerCancellations.handle(new LegCancelledByProvider("e-unknown", ProviderCancellationIntake.EVENT_TYPE,
                "TOUR", UUID.randomUUID().toString(), "x", "DEPARTURE_CANCELLED"))).isEqualTo(Result.DUPLICATE);

        assertThat(h.leg(orderId, TOUR).getState()).isEqualTo(LegState.CONFIRMED);
        assertThat(h.refunds(orderId)).isEmpty();
        assertThat(providerCancelEmails()).isEmpty();
        assertThat(h.db.all(ProcessedEvent.class)).hasSize(4)
                .allSatisfy(p -> assertThat(p.getStatus()).isEqualTo(ProcessedEventStatus.IGNORED));
    }

    @Test
    void theListenerRejectsMessagesItCannotDeduplicateWithoutRequeue() {
        LegCancellationListener listener = new LegCancellationListener(h.providerCancellations, new ObjectMapper());
        assertThatThrownBy(() -> listener.onMessage(message("not json")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> listener.onMessage(message("{\"orderLegId\":\"" + UUID.randomUUID() + "\"}")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);

        listener.onMessage(message("{\"eventId\":\"e-1\",\"eventType\":\"LegCancelledByProvider\",\"provider\":\"TOUR\","
                + "\"orderLegId\":\"" + UUID.randomUUID() + "\",\"providerRef\":\"x\",\"reasonCode\":\"DEPARTURE_CANCELLED\","
                + "\"refundEntitlement\":\"FULL\",\"extra\":1}"));
        assertThat(h.processedEvents.existsById("e-1")).isTrue();
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }
}
