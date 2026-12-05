package com.example.orderservice.order;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.saga.LegRequests;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Owner actions on an order (O4, O5, O11 before payment). Each one takes the order lock first. */
@Service
@RequiredArgsConstructor
public class OrderCommandService {

    /** Times and prices of the failed departure; the replacement's own values arrive with its quote. */
    private static final List<String> STALE_DISPLAY_FIELDS = List.of("departureAt", "arrivalAt", "seatPrice", "startDate",
            "unitPrice", "durationDays");

    private final OrderLocks locks;
    private final SagaEngine engine;
    private final OrderQueryService queries;
    private final Clock clock;

    @Transactional
    public OrderViews.OrderDetail replace(UUID orderId, UUID legId, JsonNode selection, CurrentUser user) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        OrderLeg failed = locked.findLeg(legId).orElseThrow(ApiException::notFound);
        Optional<OrderLeg> existing = locked.replacementOf(failed);
        if (existing.isPresent() && existing.get().getProviderItem().equals(selection)) return queries.detail(order);
        requireNotExpired(order);
        if (order.getState() != OrderState.NEEDS_REPLACEMENT || failed.getState() != LegState.HOLD_FAILED || existing.isPresent()) {
            throw ApiException.conflict("LEG_NOT_REPLACEABLE", "Only a failed leg of an order waiting for a replacement can be replaced");
        }
        if (order.getReplacementsUsed() >= Order.MAX_REPLACEMENTS) {
            throw ApiException.conflict("REPLACEMENT_LIMIT_REACHED", "This order has used all its replacements");
        }
        try {
            LegRequests.item(failed.getLegType(), selection);
        } catch (IllegalArgumentException invalid) {
            throw ApiException.invalid("selection", invalid.getMessage());
        }
        ObjectNode display = failed.getDisplay().deepCopy();
        display.remove(STALE_DISPLAY_FIELDS);
        engine.replace(locked, failed, selection.deepCopy(), display);
        return queries.detail(order);
    }

    @Transactional
    public OrderViews.OrderDetail drop(UUID orderId, UUID legId, CurrentUser user) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        OrderLeg leg = locked.findLeg(legId).orElseThrow(ApiException::notFound);
        if (leg.getState() == LegState.DROPPED) return queries.detail(order);
        requireNotExpired(order);
        if (order.getState() != OrderState.NEEDS_REPLACEMENT || leg.getState() != LegState.HOLD_FAILED
                || locked.replacementOf(leg).isPresent()) {
            throw ApiException.conflict("LEG_NOT_DROPPABLE", "Only a failed leg of an order waiting for a replacement can be dropped");
        }
        if (leg.isRequired()) throw ApiException.conflict("LEG_REQUIRED", "A required leg cannot be dropped; replace it or cancel the order");
        if (locked.currentLegs().size() <= 1) throw ApiException.conflict("NO_LEGS_LEFT", "Dropping this leg would leave no leg; cancel instead");
        engine.drop(locked, leg);
        return queries.detail(order);
    }

    /** Before payment only; cancelling confirmed legs is the per-leg cancellation flow. */
    @Transactional
    public OrderViews.OrderDetail cancel(UUID orderId, CurrentUser user) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        if (order.getState() == OrderState.CANCELLED) return queries.detail(order);
        if (!SagaEngine.PRE_PAYMENT.contains(order.getState())) {
            throw ApiException.conflict("ORDER_NOT_CANCELLABLE", "The order cannot be cancelled in its current state");
        }
        engine.abandon(locked, OrderState.CANCELLED, "OWNER_CANCELLED");
        return queries.detail(order);
    }

    private void requireNotExpired(Order order) {
        if (order.getState() == OrderState.EXPIRED
                || (order.getExpiresAt() != null && !order.getExpiresAt().isAfter(clock.instant()))) {
            throw ApiException.conflict("ORDER_EXPIRED", "The order has expired");
        }
    }
}
