package com.example.orderservice.saga;

import com.example.orderservice.domain.Order;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Entry point for every order mutation (callbacks, schedulers, dispatcher, user actions). Callers must not load the
 * order or its children earlier in the same transaction: a row read before the lock would stay stale in the
 * persistence context.
 */
@Component
@RequiredArgsConstructor
public class OrderLocks {

    private final OrderRepository orders;
    private final OrderLegRepository legs;
    private final OrderPaymentRepository payments;
    private final AllocationRepository allocations;
    private final RefundRepository refunds;

    public Optional<LockedOrder> lock(UUID orderId) {
        return orders.findByIdForUpdate(orderId).map(this::lockChildren);
    }

    public LockedOrder require(UUID orderId) {
        return lock(orderId).orElseThrow(() -> new IllegalStateException("Order " + orderId + " does not exist"));
    }

    /** Another user's order answers 404; locking it briefly first reveals nothing. */
    public LockedOrder lockOwned(UUID orderId, CurrentUser user) {
        LockedOrder locked = lock(orderId).orElseThrow(ApiException::notFound);
        if (!locked.order().getOwnerUserId().equals(user.id())) throw ApiException.notFound();
        return locked;
    }

    private LockedOrder lockChildren(Order order) {
        UUID id = order.getId();
        return new LockedOrder(order, legs.findByOrderIdForUpdate(id),
                () -> payments.findByOrderIdForUpdate(id),
                () -> allocations.findByOrderIdForUpdate(id),
                () -> refunds.findByOrderIdForUpdate(id));
    }
}
