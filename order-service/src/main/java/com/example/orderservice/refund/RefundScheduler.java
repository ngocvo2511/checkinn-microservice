package com.example.orderservice.refund;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "order.saga.schedulers-enabled", havingValue = "true", matchIfMissing = true)
public class RefundScheduler {

    private final RefundPipeline pipeline;

    @Scheduled(fixedDelayString = "${order.refund.interval:2000}")
    public void process() {
        pipeline.processDue();
    }
}
