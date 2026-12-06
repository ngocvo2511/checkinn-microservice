package com.example.orderservice.saga;

import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.SagaOutboxRepository;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Saga entry points that do not come from a guest request: expiry, refund settlement and the admin re-drive. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderSagaService {

    private final OrderRepository orders;
    private final OrderLocks locks;
    private final SagaEngine engine;
    private final SagaOutboxRepository entries;
    private final Clock clock;

    public List<UUID> dueForExpiry(int limit) {
        return orders.findExpiredIds(SagaEngine.PRE_PAYMENT, clock.instant(), PageRequest.of(0, limit));
    }

    /**
     * Re-checks the deadline under the lock: a payment callback that won the lock first has already moved the order
     * on, and then there is nothing to expire. An order holding a captured payment under review is left for the
     * admin: expiring it would release its holds while the guest's money is kept.
     */
    @Transactional
    public boolean expire(UUID orderId) {
        LockedOrder locked = locks.lock(orderId).orElse(null);
        if (locked == null || !expired(locked.order(), clock.instant())) return false;
        if (locked.hasCapturedPaymentUnderReview()) return false;
        engine.abandon(locked, OrderState.EXPIRED, "EXPIRED");
        log.info("[ORDER_EXPIRED] order {}", orderId);
        return true;
    }

    public static boolean expired(Order order, Instant now) {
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

    /**
     * A2-redrive: puts every REVIEW_REQUIRED command of the order back in the queue under its own command id, so
     * the provider deduplicates it. Attempts are kept: they also record that the command may have reached the
     * provider, which abandon and compensation rely on. The review flag stays until an admin resolves the order.
     */
    @Transactional
    public List<SagaOutboxEntry> redrive(UUID orderId) {
        locks.lock(orderId).orElseThrow(ApiException::notFound);
        List<SagaOutboxEntry> parked = entries.findByOrderIdAndStatus(orderId, OutboxStatus.REVIEW_REQUIRED);
        Instant now = clock.instant();
        for (SagaOutboxEntry entry : parked) {
            entry.setStatus(OutboxStatus.PENDING);
            entry.setNextAttemptAt(now);
            entry.setCompletedAt(null);
            entries.save(entry);
        }
        return parked;
    }
}
