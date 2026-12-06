package com.example.orderservice.saga;

import com.example.orderservice.config.OrderSagaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Recovery after restart needs nothing extra: due outbox rows (including ones whose lease lapsed when an instance
 * died mid-call) and past-deadline orders are picked up by these loops.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "order.saga.schedulers-enabled", havingValue = "true", matchIfMissing = true)
public class SagaSchedulers {

    private final SagaDispatcher dispatcher;
    private final OrderSagaService saga;
    private final OrderSagaProperties properties;

    @Scheduled(fixedDelayString = "${order.saga.dispatch-interval:1000}")
    public void dispatch() {
        dispatcher.dispatchDue();
    }

    @Scheduled(fixedDelayString = "${order.saga.expiry-interval:5000}")
    public void expire() {
        for (UUID orderId : saga.dueForExpiry(properties.batchSize())) {
            try {
                saga.expire(orderId);
            } catch (RuntimeException failed) {
                log.error("[ORDER_EXPIRY_FAILED] order {}: {}", orderId, failed.getClass().getSimpleName(), failed);
            }
        }
    }
}
