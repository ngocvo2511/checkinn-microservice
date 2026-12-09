package com.example.orderservice.saga;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.repository.OrderTransitionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;

/** Every state change goes through here so it is checked against the table and audited in the same transaction. */
@Component
@RequiredArgsConstructor
public class SagaTransitions {

    private final OrderTransitionRepository transitions;
    private final Clock clock;

    public void created(Order order, String reason) {
        transitions.save(OrderTransition.ofOrder(order.getId(), null, order.getState(), reason, clock.instant()));
    }

    public void created(OrderLeg leg, String reason) {
        transitions.save(OrderTransition.ofLeg(leg.getOrderId(), leg.getId(), null, leg.getState(), reason, clock.instant()));
    }

    /** An audited event that does not change the order's state, such as a discount being withdrawn. */
    public void note(Order order, String reason) {
        transitions.save(OrderTransition.ofOrder(order.getId(), order.getState(), order.getState(), reason, clock.instant()));
    }

    public void note(OrderLeg leg, String reason) {
        transitions.save(OrderTransition.ofLeg(leg.getOrderId(), leg.getId(), leg.getState(), leg.getState(), reason, clock.instant()));
    }

    public void move(Order order, OrderState to, String reason) {
        OrderState from = order.getState();
        OrderStateMachine.check(from, to);
        order.setState(to);
        transitions.save(OrderTransition.ofOrder(order.getId(), from, to, reason, clock.instant()));
    }

    public void move(OrderLeg leg, LegState to, String reason) {
        LegState from = leg.getState();
        OrderStateMachine.check(from, to);
        leg.setState(to);
        transitions.save(OrderTransition.ofLeg(leg.getOrderId(), leg.getId(), from, to, reason, clock.instant()));
    }
}
