package com.example.orderservice.event;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "order.saga.schedulers-enabled", havingValue = "true", matchIfMissing = true)
public class OrderEventScheduler {

    private final OrderEventPublisher publisher;

    @Scheduled(fixedDelayString = "${events.outbox.publish-interval:2000}")
    public void publish() {
        publisher.publishDue(20);
    }
}
