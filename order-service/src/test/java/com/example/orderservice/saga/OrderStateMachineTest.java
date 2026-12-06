package com.example.orderservice.saga;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.support.InMemoryDb;
import com.example.orderservice.support.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;

import static com.example.orderservice.domain.OrderState.AWAITING_PAYMENT;
import static com.example.orderservice.domain.OrderState.CANCELLED;
import static com.example.orderservice.domain.OrderState.COMPENSATING;
import static com.example.orderservice.domain.OrderState.CONFIRMED;
import static com.example.orderservice.domain.OrderState.CONFIRMING;
import static com.example.orderservice.domain.OrderState.EXPIRED;
import static com.example.orderservice.domain.OrderState.HOLDING;
import static com.example.orderservice.domain.OrderState.NEEDS_REPLACEMENT;
import static com.example.orderservice.domain.OrderState.PAID;
import static com.example.orderservice.domain.OrderState.PARTIALLY_CONFIRMED;
import static com.example.orderservice.domain.OrderState.REFUNDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateMachineTest {

    @Test
    void orderTableMatchesDesignD3() {
        assertThat(OrderStateMachine.targets(HOLDING)).containsExactlyInAnyOrder(NEEDS_REPLACEMENT, AWAITING_PAYMENT, EXPIRED, CANCELLED);
        assertThat(OrderStateMachine.targets(NEEDS_REPLACEMENT)).containsExactlyInAnyOrder(HOLDING, AWAITING_PAYMENT, EXPIRED, CANCELLED);
        assertThat(OrderStateMachine.targets(AWAITING_PAYMENT)).containsExactlyInAnyOrder(PAID, EXPIRED, CANCELLED);
        assertThat(OrderStateMachine.targets(PAID)).containsExactly(CONFIRMING);
        assertThat(OrderStateMachine.targets(CONFIRMING)).containsExactlyInAnyOrder(CONFIRMED, PARTIALLY_CONFIRMED, COMPENSATING);
        assertThat(OrderStateMachine.targets(COMPENSATING)).containsExactly(REFUNDED);
        assertThat(OrderStateMachine.targets(CONFIRMED)).containsExactly(CANCELLED);
        assertThat(OrderStateMachine.targets(PARTIALLY_CONFIRMED)).containsExactly(CANCELLED);
        for (OrderState state : OrderState.FINAL) assertThat(OrderStateMachine.targets(state)).as(state.name()).isEmpty();
    }

    @Test
    void legTableMatchesDesignD3() {
        assertThat(OrderStateMachine.targets(LegState.PENDING)).containsExactlyInAnyOrder(LegState.HELD, LegState.HOLD_FAILED);
        assertThat(OrderStateMachine.targets(LegState.HELD))
                .containsExactlyInAnyOrder(LegState.CONFIRMED, LegState.CONFIRM_FAILED, LegState.RELEASED);
        assertThat(OrderStateMachine.targets(LegState.HOLD_FAILED)).containsExactly(LegState.DROPPED);
        assertThat(OrderStateMachine.targets(LegState.CONFIRMED)).containsExactly(LegState.CANCELLED);
        for (LegState terminal : EnumSet.of(LegState.DROPPED, LegState.RELEASED, LegState.CONFIRM_FAILED, LegState.CANCELLED)) {
            assertThat(OrderStateMachine.targets(terminal)).as(terminal.name()).isEmpty();
        }
    }

    @Test
    void noStateCanReachPaidExceptAwaitingPaymentAndNothingSkipsThePivot() {
        for (OrderState from : OrderState.values()) {
            assertThat(OrderStateMachine.allowed(from, PAID)).isEqualTo(from == AWAITING_PAYMENT);
            assertThat(OrderStateMachine.allowed(from, CONFIRMING)).isEqualTo(from == PAID);
        }
    }

    @Test
    void transitionsAreAuditedAndIllegalOnesRejectedWithoutChange() {
        MutableClock clock = new MutableClock(Instant.parse("2027-01-01T00:00:00Z"));
        InMemoryDb db = new InMemoryDb(clock);
        SagaTransitions transitions = new SagaTransitions(db.repository(OrderTransitionRepository.class, OrderTransition.class, Map.of()), clock);
        Order order = new Order();
        order.setState(EXPIRED);

        assertThatThrownBy(() -> transitions.move(order, CONFIRMING, "CONFIRM_STARTED"))
                .isInstanceOf(IllegalTransitionException.class).hasMessageContaining("EXPIRED -> CONFIRMING");
        assertThat(order.getState()).isEqualTo(EXPIRED);
        assertThat(db.all(OrderTransition.class)).isEmpty();

        order.setState(AWAITING_PAYMENT);
        transitions.move(order, PAID, "PAYMENT_SUCCEEDED");
        OrderLeg leg = new OrderLeg();
        leg.setOrderId(order.getId());
        leg.setState(LegState.HELD);
        transitions.move(leg, LegState.CONFIRMED, "CONFIRMED");
        assertThatThrownBy(() -> transitions.move(leg, LegState.RELEASED, "RELEASED")).isInstanceOf(IllegalTransitionException.class);

        assertThat(db.all(OrderTransition.class)).extracting(OrderTransition::getFromState, OrderTransition::getToState,
                        OrderTransition::getReason, OrderTransition::getOccurredAt)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("AWAITING_PAYMENT", "PAID", "PAYMENT_SUCCEEDED", clock.instant()),
                        org.assertj.core.groups.Tuple.tuple("HELD", "CONFIRMED", "CONFIRMED", clock.instant()));
        assertThat(db.all(OrderTransition.class).get(1).getLegId()).isEqualTo(leg.getId());
    }
}
