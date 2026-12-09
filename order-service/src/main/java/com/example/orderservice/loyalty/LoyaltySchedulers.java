package com.example.orderservice.loyalty;

import com.example.orderservice.config.OrderSagaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "order.saga.schedulers-enabled", havingValue = "true", matchIfMissing = true)
public class LoyaltySchedulers {

    private final LoyaltyDispatcher dispatcher;
    private final LegCompletionService completions;
    private final OrderSagaProperties properties;

    @Scheduled(fixedDelayString = "${order.loyalty.dispatch-interval:2000}")
    public void dispatch() {
        dispatcher.dispatchDue();
    }

    @Scheduled(fixedDelayString = "${order.loyalty.completion-interval:60000}")
    public void completeLegs() {
        for (UUID legId : completions.dueLegs(properties.batchSize())) {
            try {
                completions.completeTimed(legId);
            } catch (RuntimeException failed) {
                log.error("[ORDER_LEG_COMPLETION_FAILED] leg {}: {}", legId, failed.getClass().getSimpleName(), failed);
            }
        }
    }
}
