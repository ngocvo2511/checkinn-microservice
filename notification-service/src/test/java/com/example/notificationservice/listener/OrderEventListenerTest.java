package com.example.notificationservice.listener;

import com.example.notificationservice.config.JacksonConfig;
import com.example.notificationservice.config.RabbitMQConfig;
import com.example.notificationservice.model.order.OrderConfirmedNotification;
import com.example.notificationservice.model.order.OrderLegCancelledNotification;
import com.example.notificationservice.model.order.OrderRefundCompletedNotification;
import com.example.notificationservice.service.EmailNotificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(OutputCaptureExtension.class)
class OrderEventListenerTest {
    private static final String PRIVATE = "private-marker@example.invalid";
    private final EmailNotificationService service = mock(EmailNotificationService.class);
    private final OrderEventListener listener = new OrderEventListener(service, new JacksonConfig().objectMapper());

    private static Message message(String routingKey, String json) {
        var properties = new MessageProperties();
        properties.setContentType("application/json");
        properties.setReceivedRoutingKey(routingKey);
        return new Message(json.getBytes(StandardCharsets.UTF_8), properties);
    }

    @Test void confirmedRoutesToConfirmedEmailAndIgnoresUnknownFields() {
        listener.handleOrderEvent(message("order.confirmed", """
                {"eventId":"e","userEmail":"%s","userName":"An","orderState":"CONFIRMED","netAmount":10,
                 "legs":[{"legId":"l","legType":"HOTEL","state":"CONFIRMED","netAmount":10,"extra":1}],"future":true}
                """.formatted(PRIVATE)));
        verify(service).sendOrderConfirmed(any(OrderConfirmedNotification.class));
        verify(service, never()).sendOrderLegCancelled(any());
        verify(service, never()).sendOrderRefundCompleted(any());
    }

    @Test void legCancelledAndRefundRouteByKey() {
        listener.handleOrderEvent(message("order.leg.cancelled_by_provider",
                "{\"userEmail\":\"" + PRIVATE + "\",\"reasonCode\":\"DEPARTURE_CANCELLED\",\"refundAmount\":5}"));
        listener.handleOrderEvent(message("order.refund.completed",
                "{\"userEmail\":\"" + PRIVATE + "\",\"amount\":5,\"completedAt\":\"2027-01-01T05:00:00Z\"}"));
        verify(service).sendOrderLegCancelled(any(OrderLegCancelledNotification.class));
        verify(service).sendOrderRefundCompleted(any(OrderRefundCompletedNotification.class));
    }

    @Test void legReminderRoutesByKey() {
        listener.handleOrderEvent(message("order.leg.reminder", "{\"userEmail\":\"" + PRIVATE + "\",\"orderUrlPath\":\"/orders/o1\"}"));
        verify(service).sendOrderLegReminder(any(com.example.notificationservice.model.order.OrderLegReminderNotification.class));
    }

    @Test void malformedUnknownKeyOrMissingRecipientRejectWithoutRequeue(CapturedOutput output) {
        assertThatThrownBy(() -> listener.handleOrderEvent(message("order.confirmed", "{not json " + PRIVATE)))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> listener.handleOrderEvent(message("order.confirmed", "{\"userName\":\"An\"}")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> listener.handleOrderEvent(message("order.unknown", "{\"userEmail\":\"x\"}")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> listener.handleOrderEvent(message(null, "{}")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(service);
        assertThat(output.getAll()).doesNotContain(PRIVATE);
    }

    @Test void deliveryFailurePropagatesForRetryWithoutPrivateLogs(CapturedOutput output) {
        doThrow(new IllegalStateException(PRIVATE)).when(service).sendOrderConfirmed(any());
        assertThatThrownBy(() -> listener.handleOrderEvent(message("order.confirmed", "{\"userEmail\":\"" + PRIVATE + "\"}")))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining(PRIVATE);
        assertThat(output.getAll()).doesNotContain(PRIVATE);
    }

    @Test void topologyBindsFourKeysAndDeadLettersToOrderDlq() {
        var config = new RabbitMQConfig();
        Queue queue = config.orderQueue();
        TopicExchange exchange = config.orderExchange();
        assertThat(exchange.getName()).isEqualTo("order.events");
        assertThat(exchange.isDurable()).isTrue();
        assertThat(queue.getName()).isEqualTo("notification.order.queue");
        assertThat(queue.isDurable()).isTrue();
        assertThat(queue.getArguments()).containsEntry("x-dead-letter-exchange", "notification.dlx")
                .containsEntry("x-dead-letter-routing-key", "notification.order.dead");
        List<String> keys = List.of(config.orderConfirmedBinding(queue, exchange), config.orderLegCancelledBinding(queue, exchange),
                config.orderRefundCompletedBinding(queue, exchange), config.orderLegReminderBinding(queue, exchange)).stream().map(Binding::getRoutingKey).toList();
        assertThat(keys).containsExactlyInAnyOrder("order.confirmed", "order.leg.cancelled_by_provider", "order.refund.completed", "order.leg.reminder");
        Binding dead = config.orderDeadLetterBinding(config.orderDeadLetterQueue(), config.deadLetterExchange());
        assertThat(dead.getDestination()).isEqualTo("notification.order.dlq");
        assertThat(dead.getExchange()).isEqualTo("notification.dlx");
        assertThat(dead.getRoutingKey()).isEqualTo("notification.order.dead");
    }
}
