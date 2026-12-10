package com.example.revenueservice.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.revenueservice.messaging.event.PaymentEvent;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

class PaymentEventWireTest {
    @Test
    void transactionTimeSurvivesTheBrokerEnvelope() {
        String json = "{\"bookingId\":\"b\",\"nights\":1,\"rooms\":1,\"numberOfGuests\":1,\"amount\":1000000,"
                + "\"paymentStatus\":\"COMPLETED\",\"paymentMethod\":\"VNPAY\",\"eventVersion\":5,"
                + "\"transactionId\":\"123\",\"transactionAt\":\"2026-12-08T15:05:40.123456Z\"}";
        MessageProperties props = new MessageProperties();
        props.setContentType("application/json");
        props.setHeader("__TypeId__", PaymentEvent.class.getName());
        var converter = new Jackson2JsonMessageConverter();
        PaymentEvent event = (PaymentEvent) converter.fromMessage(MessageBuilder.withBody(json.getBytes()).andProperties(props).build(), org.springframework.core.ParameterizedTypeReference.forType(PaymentEvent.class));
        assertThat(event.transactionAt()).isEqualTo(java.time.Instant.parse("2026-12-08T15:05:40.123456Z"));
    }
}
