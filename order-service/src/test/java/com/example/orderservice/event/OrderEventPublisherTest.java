package com.example.orderservice.event;

import com.example.orderservice.domain.EventOutboxStatus;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import com.example.orderservice.repository.OrderEventOutboxRepository;
import com.example.orderservice.support.InMemoryDb;
import com.example.orderservice.support.MutableClock;
import com.example.orderservice.support.SagaHarness;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OrderEventPublisherTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2027-01-01T00:00:00Z"));
    private final InMemoryDb db = new InMemoryDb(clock);
    private final OrderEventOutboxRepository outbox = db.repository(OrderEventOutboxRepository.class, OrderEventOutboxEntry.class, Map.of(
            "findDueIds", a -> db.all(OrderEventOutboxEntry.class).stream()
                    .filter(e -> e.getStatus() == a[0] && !e.getNextAttemptAt().isAfter((Instant) a[1])).map(OrderEventOutboxEntry::getId).toList(),
            "claimDue", a -> db.all(OrderEventOutboxEntry.class).stream()
                    .filter(e -> e.getId().equals(a[0]) && e.getStatus() == EventOutboxStatus.PENDING && !e.getNextAttemptAt().isAfter((Instant) a[1]))
                    .findFirst(),
            "findByIdForUpdate", a -> db.all(OrderEventOutboxEntry.class).stream().filter(e -> e.getId().equals(a[0])).findFirst()));
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final OrderEventPublisher publisher = new OrderEventPublisher(outbox, rabbit, new ObjectMapper(),
            new SagaHarness.NoTransactions(), clock, "order.events", 100, Duration.ofSeconds(5), Duration.ofSeconds(60));

    private OrderEventOutboxEntry pending() {
        OrderEventOutboxEntry entry = new OrderEventOutboxEntry();
        entry.setId(UUID.randomUUID());
        entry.setOrderId(UUID.randomUUID());
        entry.setRoutingKey("order.confirmed");
        entry.setPayload(new ObjectMapper().createObjectNode().put("eventType", "OrderConfirmed"));
        entry.setStatus(EventOutboxStatus.PENDING);
        entry.setNextAttemptAt(clock.instant());
        entry.setCreatedAt(clock.instant());
        return db.store(entry);
    }

    private void broker(boolean ack, boolean returned) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            if (returned) correlation.setReturned(new ReturnedMessage(invocation.getArgument(2), 312, "NO_ROUTE", "order.events", "order.confirmed"));
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, null));
            return null;
        }).when(rabbit).send(eq("order.events"), eq("order.confirmed"), any(Message.class), any(CorrelationData.class));
    }

    @Test
    void anAckedRoutedEventIsDeliveredAsPersistentJsonWithTheEventIdAsMessageId() {
        OrderEventOutboxEntry entry = pending();
        broker(true, false);
        assertThat(publisher.publishDue(10)).isEqualTo(1);
        ArgumentCaptor<Message> message = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq("order.events"), eq("order.confirmed"), message.capture(), any(CorrelationData.class));
        assertThat(message.getValue().getMessageProperties().getMessageId()).isEqualTo(entry.getId().toString());
        assertThat(message.getValue().getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(message.getValue().getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(message.getValue().getMessageProperties().getHeaders()).doesNotContainKey("__TypeId__");
        assertThat(entry.getStatus()).isEqualTo(EventOutboxStatus.DELIVERED);
        assertThat(publisher.publishDue(10)).isZero();
    }

    @Test
    void unroutableNackedOrUnconfirmedEventsStayPendingWithBackoff() {
        OrderEventOutboxEntry entry = pending();
        broker(true, true);
        assertThat(publisher.publishDue(10)).isZero();
        assertThat(entry.getStatus()).isEqualTo(EventOutboxStatus.PENDING);
        assertThat(entry.getLastError()).isEqualTo("UNROUTABLE_EVENT");
        assertThat(entry.getNextAttemptAt()).isEqualTo(clock.instant().plusSeconds(5));

        clock.advance(Duration.ofSeconds(5));
        broker(false, false);
        publisher.publishDue(10);
        assertThat(entry.getLastError()).isEqualTo("BROKER_NACK");
        assertThat(entry.getNextAttemptAt()).isEqualTo(clock.instant().plusSeconds(10));

        clock.advance(Duration.ofSeconds(10));
        doAnswer(invocation -> null).when(rabbit).send(any(String.class), any(String.class), any(Message.class), any(CorrelationData.class));
        publisher.publishDue(10);
        assertThat(entry.getLastError()).isEqualTo("CONFIRM_TIMEOUT");
        assertThat(entry.getAttempts()).isEqualTo(3);
        assertThat(Optional.of(entry.getStatus())).contains(EventOutboxStatus.PENDING);
    }

    @Test
    void aPublisherWhoseLeaseLapsedDoesNotOverwriteTheRowAnotherOneClaimed() {
        OrderEventOutboxEntry entry = pending();
        boolean[] slowFirst = {true};
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            if (slowFirst[0]) {
                slowFirst[0] = false;
                clock.advance(Duration.ofSeconds(61));
                assertThat(publisher.publishDue(10)).isEqualTo(1);
                correlation.getFuture().complete(new CorrelationData.Confirm(false, "late nack"));
            } else {
                correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            }
            return null;
        }).when(rabbit).send(eq("order.events"), eq("order.confirmed"), any(Message.class), any(CorrelationData.class));

        assertThat(publisher.publishDue(10)).isZero();
        assertThat(entry.getStatus()).isEqualTo(EventOutboxStatus.DELIVERED);
        assertThat(entry.getAttempts()).isEqualTo(2);
        assertThat(entry.getLastError()).isNull();
    }

    @Test
    void aClaimedRowIsLeasedSoAConcurrentPassSkipsIt() {
        OrderEventOutboxEntry entry = pending();
        doAnswer(invocation -> {
            assertThat(entry.getAttempts()).isEqualTo(1);
            assertThat(entry.getNextAttemptAt()).isEqualTo(clock.instant().plusSeconds(60));
            assertThat(publisher.publishDue(10)).isZero();
            ((CorrelationData) invocation.getArgument(3)).getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(eq("order.events"), eq("order.confirmed"), any(Message.class), any(CorrelationData.class));
        assertThat(publisher.publishDue(10)).isEqualTo(1);
        assertThat(entry.getStatus()).isEqualTo(EventOutboxStatus.DELIVERED);
    }
}
