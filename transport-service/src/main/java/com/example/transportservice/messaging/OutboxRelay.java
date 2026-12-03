package com.example.transportservice.messaging;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** At-least-once delivery with publisher confirms: a row is marked delivered only after the broker acked it. */
@Slf4j
@Component
public class OutboxRelay {

    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate tx;
    private final long confirmMillis;
    private final int retrySeconds;
    private final int batchSize;

    public OutboxRelay(JdbcTemplate jdbc, RabbitTemplate rabbit, TransactionTemplate tx,
                       @Value("${events.outbox.confirm-timeout-ms}") long confirmMillis,
                       @Value("${events.outbox.retry-seconds}") int retrySeconds,
                       @Value("${events.outbox.batch-size}") int batchSize) {
        if (confirmMillis <= 0 || retrySeconds <= 0 || batchSize <= 0) throw new IllegalArgumentException("Positive outbox settings required");
        this.jdbc = jdbc;
        this.rabbit = rabbit;
        this.tx = tx;
        this.confirmMillis = confirmMillis;
        this.retrySeconds = retrySeconds;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${events.outbox.relay-delay-ms}")
    public void relay() {
        for (UUID id : jdbc.queryForList("SELECT id FROM event_outbox WHERE state = 'PENDING' AND next_attempt_at <= now() ORDER BY created_at LIMIT ?",
                UUID.class, batchSize)) {
            tx.executeWithoutResult(status -> deliver(id));
        }
    }

    void deliver(UUID id) {
        var rows = jdbc.queryForList("SELECT * FROM event_outbox WHERE id = ? AND state = 'PENDING' FOR UPDATE SKIP LOCKED", id);
        if (rows.isEmpty()) return;
        var row = rows.getFirst();
        String failure = "BROKER_UNAVAILABLE";
        boolean delivered = false;
        try {
            var properties = new MessageProperties();
            properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
            properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            properties.setMessageId(id.toString());
            var message = new Message(row.get("payload").toString().getBytes(StandardCharsets.UTF_8), properties);
            var correlation = new CorrelationData(id.toString());
            rabbit.send((String) row.get("exchange_name"), (String) row.get("routing_key"), message, correlation);
            var confirm = correlation.getFuture().get(confirmMillis, TimeUnit.MILLISECONDS);
            if (!confirm.isAck()) failure = "BROKER_NACK";
            else if (correlation.getReturned() != null) failure = "UNROUTABLE_EVENT";
            else delivered = true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failure = "DELIVERY_INTERRUPTED";
        } catch (TimeoutException timeout) {
            failure = "CONFIRM_TIMEOUT";
        } catch (Exception unavailable) {
            // Never persist or log raw transport errors or payloads.
        }
        if (delivered) {
            jdbc.update("UPDATE event_outbox SET state = 'DELIVERED', delivered_at = now(), attempts = attempts + 1, last_error = NULL WHERE id = ?", id);
        } else {
            jdbc.update("UPDATE event_outbox SET attempts = attempts + 1, next_attempt_at = now() + (? * interval '1 second'), last_error = ? WHERE id = ?",
                    retrySeconds, failure, id);
            log.warn("[LEG_EVENT_DELIVERY_PENDING] {}", failure);
        }
    }
}
