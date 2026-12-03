package com.example.transportservice.config;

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
     * Declared by providers too, so cancellations are retained even before order-service has started.
     * order-service declares the same durable queue with identical arguments.
     */
    @Bean
    public Queue orderLegCancellations(@Value("${events.order-queue}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    @Bean
    public Binding orderLegCancellationsBinding(Queue orderLegCancellations, TopicExchange legEventsExchange) {
        return BindingBuilder.bind(orderLegCancellations).to(legEventsExchange).with("leg.cancelled_by_provider");
    }
}
