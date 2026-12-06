package com.example.orderservice.schema;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.AuditTimestamps;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.domain.TripItemType;
import com.example.orderservice.domain.OrderAttentionAck;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.repository.OrderAttentionAckRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.support.MutableClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import java.time.Clock;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDate;
import java.util.List;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.ProcessedEvent;
import com.example.orderservice.domain.ProcessedEventStatus;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.ProcessedEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Flyway V1 plus Hibernate {@code ddl-auto=validate} on a disposable PostgreSQL. Opt-in because it starts a
 * container: set CHECKINN_ORDER_DB_TEST=true with Docker available.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_ORDER_DB_TEST", matches = "true")
@Testcontainers(disabledWithoutDocker = true)
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(OrderSchemaValidationTest.ClockConfig.class)
// Each statement commits on its own: a constraint violation aborts the whole PostgreSQL transaction.
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OrderSchemaValidationTest {

    static final Instant NOW = Instant.parse("2027-01-10T01:00:00Z");

    @TestConfiguration
    static class ClockConfig {
        @Bean
        MutableClock clock() {
            return new MutableClock(NOW);
        }

        @Bean
        AuditTimestamps auditTimestamps(Clock clock) {
            return new AuditTimestamps(clock);
        }
    }

    @Container
    @SuppressWarnings("resource")
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "order_test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/order_test");
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "test-only");
    }

    @Autowired OrderRepository orders;
    @Autowired OrderLegRepository legs;
    @Autowired AllocationRepository allocations;
    @Autowired OrderPaymentRepository payments;
    @Autowired ProcessedEventRepository inbox;
    @Autowired RefundRepository refunds;
    @Autowired TripRepository trips;
    @Autowired TripDayRepository days;
    @Autowired TripItemRepository items;
    @Autowired OrderTransitionRepository transitions;
    @Autowired OrderAttentionAckRepository acks;
    @Autowired MutableClock clock;
    @Autowired PlatformTransactionManager transactions;

    private final ObjectMapper json = new ObjectMapper();

    private Order order() {
        Order order = new Order();
        order.setOwnerUserId(UUID.randomUUID());
        order.setTitle("Sa Pa");
        order.setState(OrderState.HOLDING);
        order.setIdempotencyKey("key-" + UUID.randomUUID());
        order.setRequestHash("h");
        order.setContactName("Guest");
        order.setContactEmail("guest@example.test");
        order.setContactPhone("0900000000");
        order.setHoldingDeadline(NOW.plus(Duration.ofMinutes(10)));
        return orders.saveAndFlush(order);
    }

    private OrderLeg leg(Order order) {
        OrderLeg leg = new OrderLeg();
        leg.setOrderId(order.getId());
        leg.setLegType(LegType.BUS);
        leg.setState(LegState.PENDING);
        leg.setRequired(true);
        leg.setProviderItem(json.createObjectNode().put("departureId", UUID.randomUUID().toString()));
        leg.setDisplay(json.createObjectNode());
        return legs.saveAndFlush(leg);
    }

    @Test
    void entitiesMatchTheMigratedSchemaAndLockQueriesRun() {
        Order order = order();
        OrderLeg leg = leg(order);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            assertThat(orders.findByIdForUpdate(order.getId())).isPresent();
            assertThat(legs.findByOrderIdForUpdate(order.getId())).extracting(OrderLeg::getId).containsExactly(leg.getId());
            assertThat(allocations.findByOrderIdForUpdate(order.getId())).isEmpty();
            assertThat(payments.findByOrderIdForUpdate(order.getId())).isEmpty();
            assertThat(refunds.findByOrderIdForUpdate(order.getId())).isEmpty();
        });
        assertThat(legs.findByIdAndOrderId(leg.getId(), order.getId()).orElseThrow().getProviderItem().get("departureId").asText())
                .isNotBlank();
    }

    private Allocation allocation(Order order, long refunded, long reserved) {
        Allocation allocation = new Allocation();
        allocation.setOrderId(order.getId());
        allocation.setLegId(leg(order).getId());
        allocation.setGrossAmount(100);
        allocation.setNetAmount(100);
        allocation.setRefundedAmount(refunded);
        allocation.setReservedAmount(reserved);
        return allocation;
    }

    @Test
    void refundedPlusReservedCannotExceedNet() {
        Order order = order();
        allocations.saveAndFlush(allocation(order, 40, 60));
        assertThatThrownBy(() -> allocations.saveAndFlush(allocation(order, 101, 0))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> allocations.saveAndFlush(allocation(order, 50, 51))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void auditTimestampsComeFromTheApplicationClock() {
        Order order = order();
        assertThat(order.getCreatedAt()).isEqualTo(NOW);
        clock.advance(Duration.ofMinutes(3));
        order.setState(OrderState.AWAITING_PAYMENT);
        Order updated = orders.saveAndFlush(order);
        assertThat(updated.getUpdatedAt()).isEqualTo(NOW.plus(Duration.ofMinutes(3)));
        assertThat(updated.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void holdingOrdersPastTheirHoldingDeadlineAreFoundWithoutAnExpiry() {
        Order order = order();
        List<OrderState> open = List.of(OrderState.HOLDING, OrderState.NEEDS_REPLACEMENT, OrderState.AWAITING_PAYMENT);
        assertThat(orders.findExpiredIds(open, NOW.plus(Duration.ofMinutes(5)), org.springframework.data.domain.PageRequest.of(0, 50)))
                .doesNotContain(order.getId());
        assertThat(orders.findExpiredIds(open, NOW.plus(Duration.ofMinutes(10)), org.springframework.data.domain.PageRequest.of(0, 50)))
                .contains(order.getId());
    }

    @Test
    void legRefsAreLookedUpPerProvider() {
        OrderLeg leg = leg(order());
        leg.setLegRef("ref-1");
        legs.saveAndFlush(leg);
        assertThat(legs.findByLegTypeAndLegRef(LegType.BUS, "ref-1")).isPresent();
        assertThat(legs.findByLegTypeAndLegRef(LegType.TOUR, "ref-1")).isEmpty();
    }

    @Test
    void failedPaymentsMayShareTheProviderTransactionNumber() {
        Order first = order(), second = order();
        OrderPayment a = payment(first, "t-a"), b = payment(second, "t-b");
        a.setState(PaymentState.FAILED);
        a.setProviderTransactionNo("0");
        b.setState(PaymentState.FAILED);
        b.setProviderTransactionNo("0");
        payments.saveAndFlush(a);
        payments.saveAndFlush(b);

        OrderPayment c = payment(first, "t-c"), d = payment(second, "t-d");
        c.setState(PaymentState.SUCCEEDED);
        c.setProviderTransactionNo("14000001");
        d.setState(PaymentState.SUCCEEDED);
        d.setProviderTransactionNo("14000001");
        payments.saveAndFlush(c);
        assertThatThrownBy(() -> payments.saveAndFlush(d)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aRefusedGuestCancelIsListedUntilAnAcknowledgementNewerThanIt() {
        Order order = order();
        order.setState(OrderState.CONFIRMED);
        orders.saveAndFlush(order);
        OrderLeg leg = leg(order);
        leg.setState(LegState.CONFIRMED);
        legs.saveAndFlush(leg);
        transitions.saveAndFlush(OrderTransition.ofLeg(order.getId(), leg.getId(), LegState.CONFIRMED, LegState.CONFIRMED,
                "GUEST_CANCEL_REFUSED", NOW));
        org.springframework.data.domain.PageRequest page = org.springframework.data.domain.PageRequest.of(0, 50);
        assertThat(orders.findAttentionIds(NOW, 10, page).getContent()).contains(order.getId());
        assertThat(transitions.findByOrderIdInAndReasonIn(List.of(order.getId()), List.of("GUEST_CANCEL_REFUSED"))).hasSize(1);

        OrderAttentionAck ack = new OrderAttentionAck();
        ack.setOrderId(order.getId());
        ack.setReasons("GUEST_CANCEL_STUCK");
        ack.setLegIds(json.createArrayNode().add(leg.getId().toString()));
        ack.setNote("seen");
        ack.setAcknowledgedAt(NOW.plus(Duration.ofMinutes(1)));
        ack.setAcknowledgedBy(UUID.randomUUID());
        acks.saveAndFlush(ack);

        assertThat(orders.findAttentionIds(NOW, 10, page).getContent()).doesNotContain(order.getId());
        assertThat(acks.findByOrderIdIn(List.of(order.getId()))).singleElement()
                .satisfies(a -> assertThat(a.getLegIds().get(0).asText()).isEqualTo(leg.getId().toString()));
    }

    @Test
    void aResolutionIsStoredWholeOrNotAtAll() {
        Order order = order();
        OrderPayment payment = payments.saveAndFlush(payment(order, "t-resolved"));
        payment.setResolution("REFUND");
        assertThatThrownBy(() -> payments.saveAndFlush(payment)).isInstanceOf(DataIntegrityViolationException.class);

        OrderPayment resolved = payments.findById(payment.getId()).orElseThrow();
        resolved.setState(PaymentState.FAILED);
        resolved.setResolution("REFUND");
        resolved.setResolutionNote("note");
        resolved.setResolvedAt(NOW);
        resolved.setResolvedBy(UUID.randomUUID());
        payments.saveAndFlush(resolved);
    }

    private Refund refund(Order order, OrderPayment payment, UUID allocationId, RefundReason reason) {
        Refund refund = new Refund();
        refund.setCommandId(UUID.randomUUID());
        refund.setOrderId(order.getId());
        refund.setPaymentId(payment.getId());
        refund.setAllocationId(allocationId);
        refund.setAmount(100);
        refund.setReason(reason);
        refund.setState(RefundState.REQUESTED);
        return refund;
    }

    @Test
    void refundsNeedAPaymentAndOnlyOneLatePaymentRefundExistsPerPayment() {
        Order order = order();
        OrderPayment payment = payments.saveAndFlush(payment(order, "t-late"));
        Allocation allocation = allocations.saveAndFlush(allocation(order, 0, 0));
        refunds.saveAndFlush(refund(order, payment, null, RefundReason.LATE_PAYMENT));
        assertThatThrownBy(() -> refunds.saveAndFlush(refund(order, payment, null, RefundReason.LATE_PAYMENT)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> refunds.saveAndFlush(refund(order, payment, null, RefundReason.GUEST_CANCEL)))
                .isInstanceOf(DataIntegrityViolationException.class);
        refunds.saveAndFlush(refund(order, payment, allocation.getId(), RefundReason.GUEST_CANCEL));
    }

    @Test
    void tripItemDayMustBelongToTheSameTrip() {
        Trip one = trip(), other = trip();
        TripDay day = day(other);
        TripItem item = new TripItem();
        item.setTripId(one.getId());
        item.setTripDayId(day.getId());
        item.setItemType(TripItemType.NOTE);
        item.setNote("x");
        item.setSelection(json.createObjectNode());
        item.setDisplay(json.createObjectNode());
        assertThatThrownBy(() -> items.saveAndFlush(item)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private Trip trip() {
        Trip trip = new Trip();
        trip.setOwnerUserId(UUID.randomUUID());
        trip.setTitle("Sa Pa");
        trip.setDestination("Lào Cai");
        trip.setStartDate(LocalDate.of(2027, 1, 10));
        trip.setEndDate(LocalDate.of(2027, 1, 13));
        return trips.saveAndFlush(trip);
    }

    private TripDay day(Trip trip) {
        TripDay day = new TripDay();
        day.setTripId(trip.getId());
        day.setDayIndex(0);
        day.setDayDate(trip.getStartDate());
        return days.saveAndFlush(day);
    }

    @Test
    void onlyOneOpenPaymentPerOrder() {
        Order order = order();
        payments.saveAndFlush(payment(order, "t1"));
        assertThatThrownBy(() -> payments.saveAndFlush(payment(order, "t2"))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void inboxRejectsARedeliveredEvent() {
        String eventId = UUID.randomUUID().toString();
        inbox.saveAndFlush(new ProcessedEvent(eventId, "LegCancelledByProvider", "TRANSPORT", ProcessedEventStatus.PROCESSED, Instant.now()));
        assertThatThrownBy(() -> inbox.saveAndFlush(new ProcessedEvent(eventId, "LegCancelledByProvider", "TRANSPORT",
                ProcessedEventStatus.IGNORED, Instant.now()))).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static OrderPayment payment(Order order, String txnRef) {
        OrderPayment payment = new OrderPayment();
        payment.setOrderId(order.getId());
        payment.setTxnRef(txnRef);
        payment.setAmount(1000);
        payment.setState(PaymentState.OPEN);
        payment.setExpiresAt(Instant.now().plusSeconds(600));
        return payment;
    }
}
