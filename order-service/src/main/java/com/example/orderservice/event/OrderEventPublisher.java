package com.example.orderservice.event;

import com.example.orderservice.domain.EventOutboxStatus;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import com.example.orderservice.repository.OrderEventOutboxRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Relays order_event_outbox rows to exchange order.events: mandatory publish with publisher confirms, so a row is
 * DELIVERED only after the broker acked it and routed it to a queue. Anything else retries with backoff. Delivery is
 * at least once; consumers see the outbox id as message_id.
 */
@Slf4j
@Component
public class OrderEventPublisher {

    private static final Duration MAX_BACKOFF = Duration.ofMinutes(5);

    private final OrderEventOutboxRepository outbox;
    private final RabbitTemplate rabbit;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final String exchange;
    private final long confirmMillis;
    private final Duration retryBase;

    public OrderEventPublisher(OrderEventOutboxRepository outbox, RabbitTemplate rabbit, ObjectMapper json,
                               PlatformTransactionManager transactionManager, Clock clock,
                               @Value("${events.order-exchange}") String exchange,
                               @Value("${events.outbox.confirm-timeout-ms:3000}") long confirmMillis,
                               @Value("${events.outbox.retry-base:5s}") Duration retryBase) {
        this.outbox = outbox;
        this.rabbit = rabbit;
        this.json = json;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.exchange = exchange;
        this.confirmMillis = confirmMillis;
        this.retryBase = retryBase;
    }

    public int publishDue(int limit) {
        List<UUID> due = outbox.findDueIds(EventOutboxStatus.PENDING, clock.instant(), PageRequest.of(0, limit));
        int delivered = 0;
        for (UUID id : due) {
            if (Boolean.TRUE.equals(transactions.execute(status -> deliver(id)))) delivered++;
        }
        return delivered;
    }

    private boolean deliver(UUID id) {
        Instant now = clock.instant();
        OrderEventOutboxEntry entry = outbox.claimDue(id, now).orElse(null);
        if (entry == null) return false;
        String failure;
        try {
            MessageProperties properties = new MessageProperties();
            properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
            properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            properties.setMessageId(entry.getId().toString());
            CorrelationData correlation = new CorrelationData(entry.getId().toString());
            rabbit.send(exchange, entry.getRoutingKey(), new Message(json.writeValueAsBytes(entry.getPayload()), properties), correlation);
            CorrelationData.Confirm confirm = correlation.getFuture().get(confirmMillis, TimeUnit.MILLISECONDS);
            if (!confirm.isAck()) failure = "BROKER_NACK";
            else if (correlation.getReturned() != null) failure = "UNROUTABLE_EVENT";
            else failure = null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failure = "DELIVERY_INTERRUPTED";
        } catch (TimeoutException timeout) {
            failure = "CONFIRM_TIMEOUT";
        } catch (Exception unavailable) {
            // The raw broker error may echo the payload, which carries guest contact data.
            failure = "BROKER_UNAVAILABLE";
        }
        entry.setAttempts(entry.getAttempts() + 1);
        if (failure == null) {
            entry.setStatus(EventOutboxStatus.DELIVERED);
            entry.setDeliveredAt(clock.instant());
            entry.setLastError(null);
        } else {
            Duration delay = retryBase.multipliedBy(1L << Math.min(entry.getAttempts() - 1, 10));
            entry.setNextAttemptAt(clock.instant().plus(delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay));
            entry.setLastError(failure);
            log.warn("[ORDER_EVENT_DELIVERY_PENDING] {} {}", entry.getRoutingKey(), failure);
        }
        outbox.save(entry);
        return failure == null;
    }
}
