package com.example.notificationservice.listener;

import com.example.notificationservice.config.JacksonConfig;
import com.example.notificationservice.model.order.OrderLegReminderNotification;
import com.example.notificationservice.model.order.OrderNotificationRoutes;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class OrderLegReminderContractTest {
    private final ObjectMapper mapper = new JacksonConfig().objectMapper();

    @Test void routingKeyMatchesProducer() {
        assertThat(OrderNotificationRoutes.LEG_REMINDER).isEqualTo("order.leg.reminder");
    }

    @Test void fixtureParses() throws Exception {
        OrderLegReminderNotification event;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/order/order-leg-reminder.json")) {
            event = mapper.readValue(in, OrderLegReminderNotification.class);
        }
        assertThat(event.eventType()).isEqualTo("OrderLegReminder");
        assertThat(event.userEmail()).isEqualTo("guest@example.invalid");
        assertThat(event.orderUrlPath()).isEqualTo("/orders/" + event.orderId());
        assertThat(event.leg().legType()).isEqualTo("BUS");
        assertThat(event.leg().required()).isTrue();
        assertThat(event.leg().startsAt()).isEqualTo(Instant.parse("2027-03-10T01:00:00Z"));
        assertThat(event.leg().endsAt()).isNull();
    }

    @Test void legLineWithAmountStillParsesAndMissingLegIsTolerated() throws Exception {
        var withAmount = mapper.readValue("""
                {"userEmail":"x@example.invalid","leg":{"legId":"l","legType":"HOTEL","netAmount":10,"future":1}}
                """, OrderLegReminderNotification.class);
        assertThat(withAmount.leg().legType()).isEqualTo("HOTEL");
        var noLeg = mapper.readValue("{\"userEmail\":\"x@example.invalid\"}", OrderLegReminderNotification.class);
        assertThat(noLeg.leg()).isNull();
    }
}
