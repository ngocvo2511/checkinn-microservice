package com.example.notificationservice.model.order;

/**
 * Wire names of the order emails published by order-service. Messages are JSON without a type header, so the
 * listener picks the payload class by received routing key.
 */
public final class OrderNotificationRoutes {
    private OrderNotificationRoutes() {}

    public static final String EXCHANGE = "order.events";
    public static final String QUEUE = "notification.order.queue";
    public static final String DLQ = "notification.order.dlq";
    public static final String DEAD_LETTER_ROUTING_KEY = "notification.order.dead";

    public static final String ORDER_CONFIRMED = "order.confirmed";
    public static final String LEG_CANCELLED_BY_PROVIDER = "order.leg.cancelled_by_provider";
    public static final String REFUND_COMPLETED = "order.refund.completed";
    public static final String LEG_REMINDER = "order.leg.reminder";
}
