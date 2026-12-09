package com.example.notificationservice.listener;

import com.example.notificationservice.model.order.OrderConfirmedNotification;
import com.example.notificationservice.model.order.OrderLegCancelledNotification;
import com.example.notificationservice.model.order.OrderLegReminderNotification;
import com.example.notificationservice.model.order.OrderNotificationRoutes;
import com.example.notificationservice.model.order.OrderRefundCompletedNotification;
import com.example.notificationservice.service.EmailNotificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class OrderEventListener {

    private static final Logger logger = LoggerFactory.getLogger(OrderEventListener.class);

    private final EmailNotificationService emailNotificationService;
    private final ObjectMapper objectMapper;

    public OrderEventListener(EmailNotificationService emailNotificationService, ObjectMapper objectMapper) {
        this.emailNotificationService = emailNotificationService;
        this.objectMapper = objectMapper;
    }

    // order-service publishes no type header, so the payload class comes from the received routing key.
    @RabbitListener(queues = OrderNotificationRoutes.QUEUE)
    public void handleOrderEvent(Message message) {
        logger.info("[NOTIFICATION_ORDER_EVENT_RECEIVED]");
        String routingKey = message.getMessageProperties().getReceivedRoutingKey();
        Object event = parse(routingKey, message.getBody());
        try {
            switch (event) {
                case OrderConfirmedNotification e -> emailNotificationService.sendOrderConfirmed(e);
                case OrderLegCancelledNotification e -> emailNotificationService.sendOrderLegCancelled(e);
                case OrderRefundCompletedNotification e -> emailNotificationService.sendOrderRefundCompleted(e);
                case OrderLegReminderNotification e -> emailNotificationService.sendOrderLegReminder(e);
                default -> throw new IllegalStateException("Unsupported order event");
            }
            logger.info("[NOTIFICATION_ORDER_EVENT_PROCESSED]");
        } catch (Exception e) {
            logger.error("[NOTIFICATION_ORDER_EVENT_ERROR]");
            throw new IllegalStateException("Order notification processing failed");
        }
    }

    private Object parse(String routingKey, byte[] body) {
        Class<?> type = typeFor(routingKey);
        if (type == null) {
            logger.warn("[NOTIFICATION_ORDER_EVENT_REJECTED] Unknown routing key");
            throw new AmqpRejectAndDontRequeueException("Unknown order event routing key");
        }
        try {
            Object event = objectMapper.readValue(body, type);
            if (event == null || recipient(event) == null || recipient(event).isBlank()) {
                throw new IllegalArgumentException("missing recipient");
            }
            return event;
        } catch (Exception e) {
            logger.warn("[NOTIFICATION_ORDER_EVENT_REJECTED] Malformed payload");
            throw new AmqpRejectAndDontRequeueException("Malformed order event payload");
        }
    }

    private static Class<?> typeFor(String routingKey) {
        if (routingKey == null) return null;
        return switch (routingKey) {
            case OrderNotificationRoutes.ORDER_CONFIRMED -> OrderConfirmedNotification.class;
            case OrderNotificationRoutes.LEG_CANCELLED_BY_PROVIDER -> OrderLegCancelledNotification.class;
            case OrderNotificationRoutes.REFUND_COMPLETED -> OrderRefundCompletedNotification.class;
            case OrderNotificationRoutes.LEG_REMINDER -> OrderLegReminderNotification.class;
            default -> null;
        };
    }

    private static String recipient(Object event) {
        return switch (event) {
            case OrderConfirmedNotification e -> e.userEmail();
            case OrderLegCancelledNotification e -> e.userEmail();
            case OrderRefundCompletedNotification e -> e.userEmail();
            case OrderLegReminderNotification e -> e.userEmail();
            default -> null;
        };
    }
}
