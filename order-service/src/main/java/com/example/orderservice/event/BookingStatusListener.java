package com.example.orderservice.event;

import com.example.orderservice.loyalty.LegCompletionService;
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
 * Consumer of {@code order.booking-status} (api-contract 8.2). Unusable messages go to the queue's dead-letter
 * exchange; database failures propagate and the message is redelivered.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BookingStatusListener {

    private static final int MAX_EVENT_ID = 100;

    private final LegCompletionService completions;
    private final ObjectMapper json;

    @RabbitListener(queues = "${events.booking-status-queue}")
    public void onMessage(Message message) {
        LegCompletionService.BookingStatusChanged event = parse(message);
        if (event != null) completions.bookingStatusChanged(event);
    }

    /** Null for statuses other than CHECKED_OUT, which need no eventId check because they are never recorded. */
    LegCompletionService.BookingStatusChanged parse(Message message) {
        JsonNode body;
        try {
            body = json.readTree(message.getBody());
        } catch (IOException malformed) {
            throw reject(message, "body is not JSON");
        }
        String status = text(body, "bookingStatus");
        if (!"CHECKED_OUT".equals(status)) return null;
        String eventId = text(body, "eventId");
        if (eventId == null || eventId.isBlank() || eventId.length() > MAX_EVENT_ID) throw reject(message, "missing or invalid eventId");
        return new LegCompletionService.BookingStatusChanged(eventId, text(body, "bookingId"), status);
    }

    private static AmqpRejectAndDontRequeueException reject(Message message, String why) {
        log.warn("[BOOKING_STATUS_REJECTED] message {}: {}", message.getMessageProperties().getMessageId(), why);
        return new AmqpRejectAndDontRequeueException(why);
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }
}
