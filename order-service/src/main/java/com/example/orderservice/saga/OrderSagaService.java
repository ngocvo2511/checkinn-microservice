package com.example.orderservice.saga;

import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Saga entry points that do not come from a user request: expiry, and refund settlement from the refund pipeline. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderSagaService {

    private final OrderRepository orders;
    private final OrderLocks locks;
    private final SagaEngine engine;
    private final Clock clock;

    public List<UUID> dueForExpiry(int limit) {
        return orders.findExpiredIds(SagaEngine.PRE_PAYMENT, clock.instant(), PageRequest.of(0, limit));
    }

    /**
     * Re-checks the deadline under the lock: a payment callback that won the lock first has already moved the order
     * on, and then there is nothing to expire.
     */
    @Transactional
    public boolean expire(UUID orderId) {
        LockedOrder locked = locks.lock(orderId).orElse(null);
        if (locked == null || !expired(locked.order(), clock.instant())) return false;
        engine.abandon(locked, OrderState.EXPIRED, "EXPIRED");
        log.info("[ORDER_EXPIRED] order {}", orderId);
        return true;
    }

    static boolean expired(Order order, Instant now) {
        if (!SagaEngine.PRE_PAYMENT.contains(order.getState())) return false;
        if (order.getExpiresAt() != null && !order.getExpiresAt().isAfter(now)) return true;
        boolean pastHoldingDeadline = !order.getHoldingDeadline().isAfter(now);
        return switch (order.getState()) {
            case HOLDING -> pastHoldingDeadline;
            case NEEDS_REPLACEMENT -> order.getExpiresAt() == null && pastHoldingDeadline;
            default -> false;
        };
    }

    /** Called by the refund pipeline after a refund of this order changed state. */
    @Transactional
    public void refundSettled(UUID orderId) {
        locks.lock(orderId).ifPresent(engine::reconcile);
    }
}
