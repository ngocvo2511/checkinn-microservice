package com.example.orderservice.reminder;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.reminder.LegReminderService.Result;
import com.example.orderservice.saga.CommandIds;
import com.example.orderservice.support.SagaHarness;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.example.orderservice.domain.LegType.BUS;
import static com.example.orderservice.domain.LegType.TOUR;
import static com.example.orderservice.support.SagaHarness.required;
import static org.assertj.core.api.Assertions.assertThat;

/** The 24 h trip reminder job over the in-memory saga harness. The bus leg departs 2027-01-10T01:00Z. */
class LegReminderScenariosTest {

    private static final Instant BUS_DEPARTS = Instant.parse("2027-01-10T01:00:00Z");

    private final SagaHarness h = new SagaHarness();

    private UUID confirmed(SagaHarness.Item... items) {
        UUID orderId = h.paid(items);
        h.settle();
        assertThat(h.order(orderId).getState()).isEqualTo(OrderState.CONFIRMED);
        return orderId;
    }

    private void at(Instant instant) {
        h.clock.advance(Duration.between(h.clock.instant(), instant));
    }

    private List<OrderEventOutboxEntry> reminders() {
        return h.events().stream().filter(e -> e.getRoutingKey().equals(OrderEvents.ORDER_LEG_REMINDER)).toList();
    }

    private double metric(String result) {
        var counter = h.meters.find(LegReminderService.METRIC).tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void aConfirmedLegStartingWithin24HoursIsRemindedOnce() {
        UUID orderId = confirmed(required(BUS));
        OrderLeg bus = h.leg(orderId, BUS);
        at(BUS_DEPARTS.minus(Duration.ofHours(23)));

        assertThat(h.reminders.dueLegs(50)).containsExactly(bus.getId());
        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.QUEUED);

        assertThat(reminders()).singleElement().satisfies(e -> {
            assertThat(e.getId()).isEqualTo(CommandIds.event(bus.getId(), OrderEvents.ORDER_LEG_REMINDER));
            assertThat(e.getOrderId()).isEqualTo(orderId);
        });
        assertThat(bus.getReminderQueuedAt()).isEqualTo(h.clock.instant());
        assertThat(bus.getReminderSkipReason()).isNull();
        assertThat(metric("queued")).isEqualTo(1);

        h.clock.advance(Duration.ofMinutes(5));
        assertThat(h.reminders.dueLegs(50)).isEmpty();
        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.NOT_CLAIMED);
        assertThat(reminders()).hasSize(1);
    }

    @Test
    void aLegStartingLaterThan24HoursIsNotDueYet() {
        UUID orderId = confirmed(required(BUS));
        OrderLeg bus = h.leg(orderId, BUS);
        at(BUS_DEPARTS.minus(Duration.ofHours(24)).minusSeconds(1));

        assertThat(h.reminders.dueLegs(50)).isEmpty();
        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.NOT_CLAIMED);
        assertThat(bus.getReminderQueuedAt()).isNull();
        assertThat(reminders()).isEmpty();
    }

    @Test
    void aLegThatAlreadyStartedIsNeverRemindedAndStaysUnmarked() {
        UUID orderId = confirmed(required(BUS));
        OrderLeg bus = h.leg(orderId, BUS);
        at(BUS_DEPARTS);

        assertThat(h.reminders.dueLegs(50)).isEmpty();
        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.NOT_CLAIMED);
        assertThat(bus.getReminderQueuedAt()).isNull();
        assertThat(reminders()).isEmpty();
    }

    @Test
    void aLegConfirmedLessThan24HoursBeforeItStartsIsMarkedWithoutAReminder() {
        at(BUS_DEPARTS.minus(Duration.ofHours(12)));
        UUID orderId = confirmed(required(BUS));
        OrderLeg bus = h.leg(orderId, BUS);
        h.clock.advance(Duration.ofMinutes(5));

        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.SKIPPED_LATE);

        assertThat(reminders()).isEmpty();
        assertThat(bus.getReminderQueuedAt()).isEqualTo(h.clock.instant());
        assertThat(bus.getReminderSkipReason()).isEqualTo(LegReminderService.SKIP_LATE_CONFIRMATION);
        assertThat(metric("skipped_late")).isEqualTo(1);
        assertThat(h.reminders.dueLegs(50)).isEmpty();
    }

    @Test
    void aCancelledLegIsNotReminded() {
        UUID orderId = confirmed(required(BUS), required(TOUR));
        OrderLeg bus = h.leg(orderId, BUS);
        bus.setState(LegState.CANCELLED);
        at(BUS_DEPARTS.minus(Duration.ofHours(23)));

        assertThat(h.reminders.dueLegs(50)).doesNotContain(bus.getId());
        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.NOT_CLAIMED);
        assertThat(bus.getReminderQueuedAt()).isNull();
        assertThat(reminders()).isEmpty();
    }

    @Test
    void aLegOfAnOrderThatIsNotConfirmedIsNotReminded() {
        UUID orderId = confirmed(required(BUS));
        OrderLeg bus = h.leg(orderId, BUS);
        h.order(orderId).setState(OrderState.COMPENSATING);
        at(BUS_DEPARTS.minus(Duration.ofHours(23)));

        assertThat(h.reminders.dueLegs(50)).isEmpty();
        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.NOT_CLAIMED);
        assertThat(reminders()).isEmpty();

        h.order(orderId).setState(OrderState.PARTIALLY_CONFIRMED);
        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.QUEUED);
    }

    @Test
    void anEntryWrittenBeforeACrashIsNotQueuedAgain() {
        UUID orderId = confirmed(required(BUS));
        OrderLeg bus = h.leg(orderId, BUS);
        at(BUS_DEPARTS.minus(Duration.ofHours(23)));
        assertThat(new OrderEvents(h.events, h.clock).legReminder(h.order(orderId), bus)).isTrue();
        assertThat(bus.getReminderQueuedAt()).isNull();

        assertThat(h.reminders.remind(bus.getId())).isEqualTo(Result.QUEUED);

        assertThat(reminders()).hasSize(1);
        assertThat(bus.getReminderQueuedAt()).isNotNull();
    }

    @Test
    void theSchedulerHandlesEveryDueLeg() {
        UUID first = confirmed(required(BUS));
        UUID second = confirmed(required(BUS));
        at(BUS_DEPARTS.minus(Duration.ofHours(23)));

        new LegReminderScheduler(h.reminders, h.properties).remind();

        assertThat(reminders()).extracting(OrderEventOutboxEntry::getOrderId).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void thePayloadMatchesTheContractAndCarriesNoAmountOrProviderReference() {
        UUID orderId = confirmed(required(BUS));
        OrderLeg bus = h.leg(orderId, BUS);
        at(BUS_DEPARTS.minus(Duration.ofHours(23)));
        h.reminders.remind(bus.getId());

        JsonNode payload = reminders().get(0).getPayload();
        assertThat(fieldNames(payload)).containsExactlyInAnyOrder("eventId", "eventType", "occurredAt", "orderId", "userId",
                "userEmail", "userName", "orderTitle", "orderUrlPath", "leg");
        assertThat(fieldNames(payload.get("leg"))).containsExactlyInAnyOrder("legId", "legType", "state", "required", "title",
                "subtitle", "startsAt", "endsAt");
        assertThat(payload.get("eventType").asText()).isEqualTo("OrderLegReminder");
        assertThat(payload.get("orderUrlPath").asText()).isEqualTo("/orders/" + orderId);
        assertThat(payload.get("orderTitle").asText()).isEqualTo(h.order(orderId).getTitle());
        assertThat(payload.get("leg").get("legId").asText()).isEqualTo(bus.getId().toString());
        assertThat(payload.get("leg").get("startsAt").asText()).isEqualTo(BUS_DEPARTS.toString());
        assertThat(payload.toString()).doesNotContain("Amount", "amount", "legRef", "holdRef", "externalRef");
        if (bus.getLegRef() != null) assertThat(payload.toString()).doesNotContain(bus.getLegRef());
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
