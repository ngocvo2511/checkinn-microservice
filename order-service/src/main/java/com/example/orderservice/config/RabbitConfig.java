package com.example.orderservice.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String LEG_CANCELLED_ROUTING_KEY = "leg.cancelled_by_provider";
    public static final String BOOKING_STATUS_ROUTING_KEY = "booking.status.changed";

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        if (connectionFactory instanceof CachingConnectionFactory caching) {
            caching.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
            caching.setPublisherReturns(true);
        }
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        return template;
    }

    @Bean
    public TopicExchange legEventsExchange(@Value("${events.exchange}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    /**
     * transport-service and tour-service declare this queue too. It must keep exactly their arguments (none):
     * adding a DLX or TTL here makes every later declaration fail with PRECONDITION_FAILED.
     */
    @Bean
    public Queue orderLegCancellations(@Value("${events.order-queue}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    @Bean
    public Binding orderLegCancellationsBinding(Queue orderLegCancellations, TopicExchange legEventsExchange) {
        return BindingBuilder.bind(orderLegCancellations).to(legEventsExchange).with(LEG_CANCELLED_ROUTING_KEY);
    }

    @Bean
    public TopicExchange hotelEventsExchange(@Value("${events.hotel-exchange}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    @Bean
    public TopicExchange orderDeadLetterExchange(@Value("${events.dead-letter-exchange}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    @Bean
    public Queue orderBookingStatus(@Value("${events.booking-status-queue}") String queue,
                                    @Value("${events.dead-letter-exchange}") String deadLetterExchange,
                                    @Value("${events.booking-status-dead-routing-key}") String deadRoutingKey) {
        return QueueBuilder.durable(queue)
                .deadLetterExchange(deadLetterExchange)
                .deadLetterRoutingKey(deadRoutingKey)
                .build();
    }

    @Bean
    public Binding orderBookingStatusBinding(Queue orderBookingStatus, TopicExchange hotelEventsExchange) {
        return BindingBuilder.bind(orderBookingStatus).to(hotelEventsExchange).with(BOOKING_STATUS_ROUTING_KEY);
    }

    @Bean
    public Queue orderBookingStatusDeadLetters(@Value("${events.booking-status-dlq}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    @Bean
    public Binding orderBookingStatusDeadLettersBinding(Queue orderBookingStatusDeadLetters, TopicExchange orderDeadLetterExchange,
                                                        @Value("${events.booking-status-dead-routing-key}") String deadRoutingKey) {
        return BindingBuilder.bind(orderBookingStatusDeadLetters).to(orderDeadLetterExchange).with(deadRoutingKey);
    }

    /** notification-service declares the same exchange with identical arguments. */
    @Bean
    public TopicExchange orderEventsExchange(@Value("${events.order-exchange}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }
}
