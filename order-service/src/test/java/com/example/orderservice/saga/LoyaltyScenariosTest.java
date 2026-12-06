package com.example.orderservice.saga;

import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.example.orderservice.domain.Allocation;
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
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.loyalty.LegCompletionService;
import com.example.orderservice.loyalty.LoyaltyRequest;
import com.example.orderservice.order.OrderViews;
import com.example.orderservice.support.FakeLegProviders;
import com.example.orderservice.support.FakeUserLoyalty;
import com.example.orderservice.support.SagaHarness;
import com.example.orderservice.web.ApiException;
import org.junit.jupiter.api.Test;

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

/** Points redemption, return and earning for orders (spec order-loyalty, api-contract O6/O7 and section 6). */
class LoyaltyScenariosTest {

    private final SagaHarness h = new SagaHarness();

    private static SagaHarness.Item[] trip() {
        return new SagaHarness.Item[]{required(BUS), required(HOTEL), optional(TOUR)};
    }

    private static String code(Throwable thrown) {
        return ((ApiException) thrown).getCode();
    }

    private List<OrderLoyaltyCommand> commands(UUID orderId, LoyaltyCommandKind kind) {
        return h.loyaltyCommands(orderId).stream().filter(c -> c.getKind() == kind).toList();
    }

    private OrderLoyaltyCommand only(UUID orderId, LoyaltyCommandKind kind) {
        assertThat(commands(orderId, kind)).hasSize(1);
        return commands(orderId, kind).get(0);
    }

    private void at(String instant) {
        h.clock.advance(Duration.between(h.clock.instant(), Instant.parse(instant)));
    }

    /** Applies points before payment, pays and confirms every leg. */
    private UUID confirmedWithPoints(long points) {
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, points, h.owner);
        OrderPayment payment = h.startPayment(orderId);
        h.ipnSuccess(payment, "14000777");
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        return orderId;
    }

    /** Runs the refund pipeline, lets an admin settle every manual refund, and runs it again. */
    private void completeRefunds() {
        h.refundPipeline.processDue();
        for (ManualRefundRequest request : h.manualRefunds()) {
            if (request.getState() == ManualRefundState.PENDING) h.adminRefunds.succeed(request.getId(), "REF-" + request.getId(), h.admin);
        }
        h.clock.advance(Duration.ofMinutes(10));
        h.refundPipeline.processDue();
    }

    private long refundEvents() {
        return h.events().stream().filter(e -> e.getRoutingKey().equals(OrderEvents.ORDER_REFUND_COMPLETED)).count();
    }

    // ------------------------------------------------------------------ O6 / O7

    @Test
    void applyingPointsReservesThemAndSpreadsTheDiscountOverTheLegs() {
        UUID orderId = h.awaitingPayment(trip());
        long gross = h.order(orderId).getGrossAmount();

        OrderViews.OrderDetail detail = h.points.apply(orderId, 1_000, h.owner);

        assertThat(detail.points()).isEqualTo(new OrderViews.Points(1_000, 100_000, PointsState.HELD));
        assertThat(detail.netAmount()).isEqualTo(gross - 100_000);
        Order order = h.order(orderId);
        assertThat(h.userLoyalty.reservations.get(order.getPointsReservationId()).state).isEqualTo("HELD");
        List<Allocation> allocations = h.allocations.findByOrderId(orderId);
        assertThat(allocations.stream().mapToLong(Allocation::getDiscountAmount).sum()).isEqualTo(100_000);
        assertThat(allocations.stream().mapToLong(Allocation::getPointsAllocated).sum()).isEqualTo(1_000);
        assertThat(only(orderId, LoyaltyCommandKind.RESERVE).getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
    }

    @Test
    void theSameValueIsANoOpAndADifferentValueReleasesBeforeReservingAnew() {
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, 1_000, h.owner);
        UUID first = h.order(orderId).getPointsReservationId();

        h.points.apply(orderId, 1_000, h.owner);
        assertThat(h.userLoyalty.count("RESERVE")).isEqualTo(1);

        OrderViews.OrderDetail detail = h.points.apply(orderId, 2_000, h.owner);
        UUID second = h.order(orderId).getPointsReservationId();
        assertThat(second).isNotEqualTo(first);
        assertThat(detail.points()).isEqualTo(new OrderViews.Points(2_000, 200_000, PointsState.HELD));
        assertThat(h.userLoyalty.calls).extracting(c -> c.substring(0, c.indexOf(':')))
                .containsExactly("RESERVE", "RELEASE", "RESERVE");
        assertThat(h.userLoyalty.reservations.get(first).state).isEqualTo("CANCELLED");
        assertThat(h.userLoyalty.reservations.get(second).state).isEqualTo("HELD");
    }

    @Test
    void reApplyingAfterRemovalUsesANewReservation() {
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, 1_000, h.owner);
        UUID first = h.order(orderId).getPointsReservationId();
        long gross = h.order(orderId).getGrossAmount();

        OrderViews.OrderDetail removed = h.points.remove(orderId, h.owner);
        assertThat(removed.points()).isNull();
        assertThat(removed.netAmount()).isEqualTo(gross);
        assertThat(h.userLoyalty.reservations.get(first).state).isEqualTo("CANCELLED");
        assertThat(h.points.remove(orderId, h.owner).points()).isNull();

        h.points.apply(orderId, 1_000, h.owner);
        assertThat(h.order(orderId).getPointsReservationId()).isNotEqualTo(first);
        assertThat(h.order(orderId).getPointsState()).isEqualTo(PointsState.HELD);
        assertThat(commands(orderId, LoyaltyCommandKind.RESERVE)).hasSize(2)
                .extracting(OrderLoyaltyCommand::getCommandId).doesNotHaveDuplicates();
    }

    @Test
    void insufficientPointsLeaveTheAmountUnchanged() {
        UUID orderId = h.awaitingPayment(trip());
        long net = h.order(orderId).getNetAmount();

        assertThatThrownBy(() -> h.points.apply(orderId, 60_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("INSUFFICIENT_POINTS"));

        assertThat(h.order(orderId).getNetAmount()).isEqualTo(net);
        assertThat(h.queries.detail(orderId, h.owner).points()).isNull();
        assertThat(only(orderId, LoyaltyCommandKind.RESERVE).getStatus()).isEqualTo(LoyaltyCommandStatus.FAILED);
    }

    @Test
    void pointsCannotChangeWhileAPaymentIsOpenOrOutsideAwaitingPayment() {
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, 1_000, h.owner);
        h.startPayment(orderId);

        assertThatThrownBy(() -> h.points.apply(orderId, 2_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("PAYMENT_IN_PROGRESS"));
        assertThatThrownBy(() -> h.points.remove(orderId, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("PAYMENT_IN_PROGRESS"));
        assertThat(h.order(orderId).getPointsUsed()).isEqualTo(1_000);

        UUID holding = h.checkout(trip());
        assertThatThrownBy(() -> h.points.apply(holding, 1_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("ORDER_NOT_AWAITING_PAYMENT"));
    }

    @Test
    void anUnavailableUserServiceAnswers503AndTheSameCommandIsRetriedUntilApplied() {
        UUID orderId = h.awaitingPayment(trip());
        h.userLoyalty.unavailable = 2;

        assertThatThrownBy(() -> h.points.apply(orderId, 1_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        OrderLoyaltyCommand reserve = only(orderId, LoyaltyCommandKind.RESERVE);
        assertThat(reserve.getStatus()).isEqualTo(LoyaltyCommandStatus.PENDING);
        assertThat(h.queries.detail(orderId, h.owner).points()).isNull();

        h.settle();

        assertThat(reserve.getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
        assertThat(h.userLoyalty.calls).hasSize(3).allMatch(c -> c.equals("RESERVE:" + reserve.getCommandId()));
        assertThat(h.order(orderId).getPointsState()).isEqualTo(PointsState.HELD);
        assertThat(h.order(orderId).getDiscountAmount()).isEqualTo(100_000);
    }

    @Test
    void retryingTheSameValueAfterA503ResendsThePendingCommand() {
        UUID orderId = h.awaitingPayment(trip());
        h.userLoyalty.loseAnswer = 1;
        assertThatThrownBy(() -> h.points.apply(orderId, 1_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPENDENCY_UNAVAILABLE"));

        OrderViews.OrderDetail detail = h.points.apply(orderId, 1_000, h.owner);

        assertThat(detail.points().state()).isEqualTo(PointsState.HELD);
        assertThat(commands(orderId, LoyaltyCommandKind.RESERVE)).hasSize(1);
        assertThat(h.userLoyalty.count("RESERVE")).isEqualTo(2);
        assertThat(h.userLoyalty.reservations).hasSize(1);
    }

    @Test
    void aReserveThatAnswersAfterTheOrderExpiredIsReleased() {
        UUID orderId = h.awaitingPayment(trip());
        h.userLoyalty.unavailable = 1;
        assertThatThrownBy(() -> h.points.apply(orderId, 1_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPENDENCY_UNAVAILABLE"));

        h.clock.advance(Duration.ofMinutes(14));
        assertThat(h.saga.expire(orderId)).isTrue();
        h.settle();

        UUID reservation = only(orderId, LoyaltyCommandKind.RESERVE).getReservationRef();
        assertThat(h.userLoyalty.reservations.get(reservation).state).isEqualTo("CANCELLED");
        assertThat(only(orderId, LoyaltyCommandKind.RELEASE).getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
        assertThat(h.order(orderId).getDiscountAmount()).isZero();
        assertThat(h.userLoyalty.spendable).isEqualTo(50_000);
    }

    // ------------------------------------------------------------------ commit / release

    @Test
    void heldPointsAreCommittedWhenTheOrderIsPaid() {
        UUID orderId = confirmedWithPoints(1_000);

        OrderLoyaltyCommand commit = only(orderId, LoyaltyCommandKind.COMMIT);
        assertThat(commit.getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
        assertThat(commit.getPoints()).isEqualTo(1_000);
        assertThat(commit.getAmount()).isEqualTo(100_000);
        assertThat(h.order(orderId).getPointsState()).isEqualTo(PointsState.COMMITTED);
        assertThat(h.userLoyalty.reservations.get(h.order(orderId).getPointsReservationId()).state).isEqualTo("COMMITTED");
    }

    @Test
    void heldPointsAreReleasedWhenTheOrderExpiresOrIsCancelledBeforePayment() {
        UUID expiring = h.awaitingPayment(trip());
        h.points.apply(expiring, 1_000, h.owner);
        h.clock.advance(Duration.ofMinutes(14));
        assertThat(h.saga.expire(expiring)).isTrue();

        UUID cancelled = h.awaitingPayment(trip());
        h.points.apply(cancelled, 2_000, h.owner);
        h.commands.cancel(cancelled, null, h.owner);
        h.settle();

        for (UUID orderId : List.of(expiring, cancelled)) {
            assertThat(h.order(orderId).getPointsState()).isEqualTo(PointsState.RELEASED);
            assertThat(only(orderId, LoyaltyCommandKind.RELEASE).getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
            assertThat(h.userLoyalty.reservations.get(h.order(orderId).getPointsReservationId()).state).isEqualTo("CANCELLED");
        }
        assertThat(h.userLoyalty.spendable).isEqualTo(50_000);
    }

    // ------------------------------------------------------------------ returns

    @Test
    void aPartialRefundReturnsProportionalPointsBeforeTheOwnerIsTold() {
        UUID orderId = confirmedWithPoints(2_000);
        OrderLeg tour = h.leg(orderId, TOUR);
        Allocation allocation = h.allocations.findByOrderId(orderId).stream()
                .filter(a -> a.getLegId().equals(tour.getId())).findFirst().orElseThrow();
        at("2027-01-06T00:00:00Z");
        h.providers.then(TOUR, SagaStep.CANCEL, CancelResponse.newBuilder()
                .setOutcome(CancelOutcome.CANCEL_OUTCOME_CANCELLED).setRefundableAmount(300_000).build());
        h.commands.cancelLeg(orderId, tour.getId(), null, h.owner);
        h.settle();
        Refund refund = h.refunds(orderId).get(0);
        long expected = allocation.getPointsAllocated() * 300_000 / allocation.getNetAmount();
        assertThat(refund.getPointsReturned()).isEqualTo(expected).isPositive().isLessThan(allocation.getPointsAllocated());

        h.userLoyalty.unavailable = 1;
        completeRefunds();
        assertThat(refund.getState()).isEqualTo(RefundState.SUCCEEDED);
        OrderLoyaltyCommand ret = only(orderId, LoyaltyCommandKind.RETURN);
        assertThat(ret.getPoints()).isEqualTo(expected);
        assertThat(ret.getStatus()).isEqualTo(LoyaltyCommandStatus.PENDING);
        assertThat(refundEvents()).isZero();

        h.settle();
        assertThat(ret.getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
        assertThat(h.userLoyalty.reservations.get(h.order(orderId).getPointsReservationId()).returned).isEqualTo(expected);
        assertThat(refundEvents()).isEqualTo(1);
    }

    @Test
    void compensatingTheWholeOrderReturnsEveryRedeemedPoint() {
        h.providers.then(HOTEL, SagaStep.CONFIRM, FakeLegProviders.confirmOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT));
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, 2_345, h.owner);
        OrderPayment payment = h.startPayment(orderId);
        h.ipnSuccess(payment, "14000888");
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.COMPENSATING);

        completeRefunds();
        h.settle();

        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.REFUNDED);
        assertThat(commands(orderId, LoyaltyCommandKind.RETURN)).allMatch(c -> c.getStatus() == LoyaltyCommandStatus.SUCCEEDED)
                .extracting(OrderLoyaltyCommand::getPoints).containsOnly(h.refunds(orderId).stream()
                        .map(Refund::getPointsReturned).toArray(Long[]::new));
        assertThat(h.userLoyalty.reservations.get(h.order(orderId).getPointsReservationId()).returned).isEqualTo(2_345);
        assertThat(refundEvents()).isEqualTo(h.refunds(orderId).size());
    }

    // ------------------------------------------------------------------ earning

    @Test
    void eachCompletedLegEarnsOnceAndACancelledLegEarnsNothing() {
        UUID orderId = confirmedWithPoints(1_000);
        OrderLeg hotel = h.leg(orderId, HOTEL);
        OrderLeg bus = h.leg(orderId, BUS);
        OrderLeg tour = h.leg(orderId, TOUR);
        at("2027-01-06T00:00:00Z");
        h.commands.cancelLeg(orderId, tour.getId(), null, h.owner);
        h.settle();
        assertThat(tour.getState()).isEqualTo(LegState.CANCELLED);

        at("2027-01-10T00:30:00Z");
        assertThat(h.completions.dueLegs(10)).isEmpty();
        at("2027-01-11T12:00:00Z");
        assertThat(h.completions.dueLegs(10)).containsExactly(bus.getId());
        h.completions.dueLegs(10).forEach(h.completions::completeTimed);
        assertThat(h.completions.dueLegs(10)).isEmpty();
        assertThat(h.completions.completeTimed(bus.getId())).isFalse();
        assertThat(h.completions.completeTimed(tour.getId())).isFalse();

        UUID bookingId = UUID.randomUUID();
        hotel.setLegRef(bookingId.toString());
        LegCompletionService.BookingStatusChanged checkedOut =
                new LegCompletionService.BookingStatusChanged("evt-1", bookingId.toString().toUpperCase(), "CHECKED_OUT");
        assertThat(h.completions.bookingStatusChanged(checkedOut)).isEqualTo(LegCompletionService.Result.COMPLETED);
        assertThat(h.completions.bookingStatusChanged(checkedOut)).isEqualTo(LegCompletionService.Result.DUPLICATE);
        assertThat(h.completions.bookingStatusChanged(new LegCompletionService.BookingStatusChanged("evt-2",
                bookingId.toString(), "CHECKED_OUT"))).isEqualTo(LegCompletionService.Result.IGNORED);
        h.settle();

        assertThat(commands(orderId, LoyaltyCommandKind.EARN)).extracting(OrderLoyaltyCommand::getLegId)
                .containsExactlyInAnyOrder(bus.getId(), hotel.getId());
        assertThat(commands(orderId, LoyaltyCommandKind.EARN)).allMatch(c -> c.getStatus() == LoyaltyCommandStatus.SUCCEEDED);
        Allocation hotelAllocation = h.allocations.findByOrderId(orderId).stream()
                .filter(a -> a.getLegId().equals(hotel.getId())).findFirst().orElseThrow();
        assertThat(h.userLoyalty.earned.get(hotel.getId())).isEqualTo(hotelAllocation.getNetAmount() / 10_000);
        assertThat(h.userLoyalty.earned).doesNotContainKey(tour.getId());
        assertThat(h.userLoyalty.count("EARN")).isEqualTo(2);
        assertThat(hotel.getCompletedAt()).isNotNull();
        assertThat(h.processedEvents.count()).isEqualTo(2);
    }

    @Test
    void bookingEventsForUnknownBookingsOrOtherStatusesLeaveNoTrace() {
        UUID orderId = confirmedWithPoints(1_000);
        UUID bookingId = UUID.randomUUID();
        h.leg(orderId, HOTEL).setLegRef(bookingId.toString());

        assertThat(h.completions.bookingStatusChanged(new LegCompletionService.BookingStatusChanged("evt-a",
                UUID.randomUUID().toString(), "CHECKED_OUT"))).isEqualTo(LegCompletionService.Result.UNKNOWN_BOOKING);
        assertThat(h.completions.bookingStatusChanged(new LegCompletionService.BookingStatusChanged("evt-b",
                bookingId.toString(), "NO_SHOW"))).isEqualTo(LegCompletionService.Result.IGNORED);

        assertThat(h.processedEvents.count()).isZero();
        assertThat(commands(orderId, LoyaltyCommandKind.EARN)).isEmpty();
    }

    @Test
    void anEarnThatGotNoAnswerIsRetriedWithTheSameIdAndEarnsOnce() {
        UUID orderId = confirmedWithPoints(1_000);
        OrderLeg bus = h.leg(orderId, BUS);
        at("2027-01-10T02:00:00Z");
        h.userLoyalty.loseAnswer = 1;
        h.userLoyalty.unavailable = 0;

        h.completions.completeTimed(bus.getId());
        h.loyaltyDispatcher.dispatchDue();
        OrderLoyaltyCommand earn = only(orderId, LoyaltyCommandKind.EARN);
        assertThat(earn.getStatus()).isEqualTo(LoyaltyCommandStatus.PENDING);

        h.settle();

        assertThat(earn.getStatus()).isEqualTo(LoyaltyCommandStatus.SUCCEEDED);
        assertThat(h.userLoyalty.calls).filteredOn(c -> c.startsWith("EARN:")).hasSize(2)
                .allMatch(c -> c.equals("EARN:" + earn.getCommandId()));
        assertThat(h.userLoyalty.earned).containsOnlyKeys(bus.getId());
    }

    @Test
    void aRejectedCommitIsParkedForReview() {
        UUID orderId = h.awaitingPayment(trip());
        h.points.apply(orderId, 1_000, h.owner);
        h.userLoyalty.rejectNext.put(LoyaltyRequest.Commit.class, "RESERVATION_RELEASED");
        OrderPayment payment = h.startPayment(orderId);
        h.ipnSuccess(payment, "14000999");
        h.settle();

        assertThat(only(orderId, LoyaltyCommandKind.COMMIT).getStatus()).isEqualTo(LoyaltyCommandStatus.REVIEW_REQUIRED);
        assertThat(h.order(orderId).isNeedsReview()).isTrue();
        assertThat(h.order(orderId).getReviewReason()).isEqualTo("LOYALTY_COMMIT_RESERVATION_RELEASED");
    }

    @Test
    void dependentCommandsWaitForTheReserveTheyFollow() {
        UUID orderId = h.awaitingPayment(trip());
        h.userLoyalty.unavailable = 1;
        assertThatThrownBy(() -> h.points.apply(orderId, 1_000, h.owner)).isInstanceOf(ApiException.class);
        h.userLoyalty.unavailable = 10;
        assertThatThrownBy(() -> h.points.apply(orderId, 2_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        // Only the first RESERVE was tried: its RELEASE and the second RESERVE wait for it.
        assertThat(h.userLoyalty.calls).filteredOn(c -> c.startsWith("RESERVE:")).extracting(c -> c.substring(8)).containsOnly(
                commands(orderId, LoyaltyCommandKind.RESERVE).get(0).getCommandId().toString());
        assertThat(h.userLoyalty.count("RELEASE")).isZero();

        h.userLoyalty.unavailable = 0;
        h.settle();

        Order order = h.order(orderId);
        assertThat(order.getPointsState()).isEqualTo(PointsState.HELD);
        assertThat(order.getPointsUsed()).isEqualTo(2_000);
        assertThat(h.userLoyalty.reservations.values()).extracting(r -> r.state).containsExactlyInAnyOrder("CANCELLED", "HELD");
        assertThat(FakeUserLoyalty.RATE * order.getPointsUsed()).isEqualTo(order.getDiscountAmount());
    }

    @Test
    void successiveChangesWhileUserServiceIsDownAllSettleWithoutLeavingPointsHeld() {
        UUID orderId = h.awaitingPayment(trip());
        h.userLoyalty.loseAnswer = 1;
        assertThatThrownBy(() -> h.points.apply(orderId, 1_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        h.userLoyalty.unavailable = 100;
        assertThatThrownBy(() -> h.points.apply(orderId, 2_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        assertThatThrownBy(() -> h.points.apply(orderId, 3_000, h.owner))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        h.points.remove(orderId, h.owner);

        h.userLoyalty.unavailable = 0;
        h.settle();

        assertThat(h.loyaltyCommands(orderId)).allMatch(c -> c.getStatus() == LoyaltyCommandStatus.SUCCEEDED);
        assertThat(h.userLoyalty.reservations.values()).noneMatch(r -> "HELD".equals(r.state));
        assertThat(h.userLoyalty.spendable).isEqualTo(50_000);
        assertThat(h.queries.detail(orderId, h.owner).points()).isNull();

        h.points.apply(orderId, 1_500, h.owner);
        assertThat(h.order(orderId).getPointsState()).isEqualTo(PointsState.HELD);
    }
}
