package com.example.orderservice.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Consumer of {@code order.leg-cancellations}. A message that cannot be deduplicated (no usable eventId) is rejected
 * without requeue; the shared queue has no dead-letter exchange, so it is dropped after being logged. Database
 * failures propagate and the message is redelivered.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LegCancellationListener {

    private static final int MAX_EVENT_ID = 100;

    private final ProviderCancellationIntake intake;
    private final ObjectMapper json;

    @RabbitListener(queues = "${events.order-queue}")
    public void onMessage(Message message) {
        intake.handle(parse(message));
    }

    ProviderCancellationIntake.LegCancelledByProvider parse(Message message) {
        JsonNode body;
        try {
            body = json.readTree(message.getBody());
        } catch (IOException malformed) {
            throw reject(message, "body is not JSON");
        }
        String eventId = text(body, "eventId");
        if (eventId == null || eventId.isBlank() || eventId.length() > MAX_EVENT_ID) throw reject(message, "missing or invalid eventId");
        return new ProviderCancellationIntake.LegCancelledByProvider(eventId, text(body, "eventType"), text(body, "provider"),
                text(body, "orderLegId"), text(body, "providerRef"), text(body, "reasonCode"));
    }

    private static AmqpRejectAndDontRequeueException reject(Message message, String why) {
        log.warn("[LEG_CANCELLED_BY_PROVIDER_REJECTED] message {}: {}", message.getMessageProperties().getMessageId(), why);
        return new AmqpRejectAndDontRequeueException(why);
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }
}
