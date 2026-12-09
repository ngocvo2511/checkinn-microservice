package com.example.orderservice.schema;

import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.AuditTimestamps;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.loyalty.LoyaltyConfig;
import com.example.orderservice.payment.OrderPaymentService;
import com.example.orderservice.payment.OrderVnPayProperties;
import com.example.orderservice.payment.VnPayCallback;
import com.example.orderservice.refund.LedgerRefundRequester;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.repository.SagaOutboxRepository;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.OrderSagaService;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.saga.SagaOutbox;
import com.example.orderservice.saga.SagaTransitions;
import com.example.orderservice.support.MutableClock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real lock queries on PostgreSQL: a success IPN racing the expiry job on one order must serialize on the order
 * row, so the order is either paid (and confirming) or expired with the payment refunded as late, never both.
 * Opt-in like OrderSchemaValidationTest: CHECKINN_ORDER_DB_TEST=true with Docker available.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_ORDER_DB_TEST", matches = "true")
@Testcontainers(disabledWithoutDocker = true)
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({OrderSagaConcurrencyDbTest.Wiring.class, SagaTransitions.class, SagaOutbox.class, AllocationLedger.class,
        LedgerRefundRequester.class, OrderEvents.class, SagaEngine.class, OrderLocks.class, OrderSagaService.class,
        OrderPaymentService.class, LoyaltyConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OrderSagaConcurrencyDbTest {

    static final Instant NOW = Instant.parse("2027-01-10T01:00:00Z");

    @TestConfiguration
    @EnableConfigurationProperties({OrderSagaProperties.class, OrderVnPayProperties.class})
    static class Wiring {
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
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "8");
    }

    @Autowired OrderRepository orders;
    @Autowired OrderLegRepository legs;
    @Autowired AllocationRepository allocations;
    @Autowired OrderPaymentRepository payments;
    @Autowired RefundRepository refunds;
    @Autowired SagaOutboxRepository outbox;
    @Autowired OrderTransitionRepository transitions;
    @Autowired OrderSagaService saga;
    @Autowired OrderPaymentService paymentService;

    private final ObjectMapper json = new ObjectMapper();

    /** An order awaiting payment whose payment deadline has just passed, with one open attempt. */
    private OrderPayment awaitingPaymentPastDeadline(int index) {
        Order order = new Order();
        order.setOwnerUserId(UUID.randomUUID());
        order.setTitle("Sa Pa");
        order.setState(OrderState.AWAITING_PAYMENT);
        order.setIdempotencyKey("race-" + UUID.randomUUID());
        order.setRequestHash("h");
        order.setContactName("Guest");
        order.setContactEmail("guest@example.test");
        order.setContactPhone("0900000000");
        order.setGrossAmount(1_000_000);
        order.setNetAmount(1_000_000);
        order.setHoldingDeadline(NOW.minus(Duration.ofMinutes(5)));
        order.setExpiresAt(NOW.minusSeconds(1));
        orders.saveAndFlush(order);
        OrderLeg leg = new OrderLeg();
        leg.setOrderId(order.getId());
        leg.setLegType(LegType.BUS);
        leg.setState(LegState.HELD);
        leg.setRequired(true);
        leg.setProviderItem(json.createObjectNode().put("departureId", UUID.randomUUID().toString()));
        leg.setDisplay(json.createObjectNode());
        leg.setUnitPrice(1_000_000L);
        leg.setTotalPrice(1_000_000L);
        leg.setHoldRef("hold-" + index);
        leg.setHoldExpiresAt(NOW.plus(Duration.ofMinutes(1)));
        legs.saveAndFlush(leg);
        Allocation allocation = new Allocation();
        allocation.setOrderId(order.getId());
        allocation.setLegId(leg.getId());
        allocation.setGrossAmount(1_000_000);
        allocation.setNetAmount(1_000_000);
        allocations.saveAndFlush(allocation);
        OrderPayment payment = new OrderPayment();
        payment.setOrderId(order.getId());
        payment.setTxnRef(payment.getId().toString().replace("-", ""));
        payment.setAmount(1_000_000);
        payment.setState(PaymentState.OPEN);
        payment.setExpiresAt(NOW.minusSeconds(1));
        return payments.saveAndFlush(payment);
    }

    @Test
    void successIpnAndExpiryOnTheSameOrderSerializeOnTheOrderLock() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int paidFirst = 0, expiredFirst = 0;
        try {
            for (int i = 0; i < 20; i++) {
                OrderPayment payment = awaitingPaymentPastDeadline(i);
                UUID orderId = payment.getOrderId();
                VnPayCallback success = new VnPayCallback(payment.getTxnRef(), "00", "00", 100_000_000L,
                        Long.toString(15_000_000L + i), "NCB", NOW);
                CyclicBarrier start = new CyclicBarrier(2);
                Future<OrderPaymentService.CallbackResult> ipn = pool.submit(() -> {
                    start.await();
                    return paymentService.handle(success);
                });
                Future<Boolean> expiry = pool.submit(() -> {
                    start.await();
                    return saga.expire(orderId);
                });
                assertThat(ipn.get(30, TimeUnit.SECONDS).rspCode()).isEqualTo(OrderPaymentService.CONFIRMED);
                boolean expired = expiry.get(30, TimeUnit.SECONDS);

                Order order = orders.findById(orderId).orElseThrow();
                OrderPayment stored = payments.findById(payment.getId()).orElseThrow();
                List<String> orderMoves = transitions.findByOrderIdOrderByIdDesc(orderId, PageRequest.of(0, 50)).stream()
                        .filter(t -> t.getLegId() == null).map(OrderTransition::getToState).toList();
                List<Refund> orderRefunds = refunds.findByOrderIdOrderByCreatedAtDesc(orderId);
                boolean confirmQueued = outbox.findByLegIdOrderByCreatedAtAsc(legs.findByOrderIdOrderByCreatedAtAsc(orderId).get(0).getId())
                        .stream().anyMatch(e -> e.getStep() == SagaStep.CONFIRM);
                assertThat(stored.getState()).isEqualTo(PaymentState.SUCCEEDED);

                if (expired) {
                    expiredFirst++;
                    assertThat(order.getState()).isEqualTo(OrderState.EXPIRED);
                    assertThat(stored.isLate()).isTrue();
                    assertThat(orderRefunds).singleElement().satisfies(r -> {
                        assertThat(r.getReason()).isEqualTo(RefundReason.LATE_PAYMENT);
                        assertThat(r.getAmount()).isEqualTo(1_000_000);
                    });
                    assertThat(orderMoves).containsExactly("EXPIRED");
                    assertThat(confirmQueued).isFalse();
                } else {
                    paidFirst++;
                    assertThat(order.getState()).isEqualTo(OrderState.CONFIRMING);
                    assertThat(stored.isLate()).isFalse();
                    assertThat(orderRefunds).isEmpty();
                    assertThat(orderMoves).containsExactly("CONFIRMING", "PAID");
                    assertThat(confirmQueued).isTrue();
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(paidFirst + expiredFirst).isEqualTo(20);
    }

    @Test
    void theDueQueryFindsOrdersPastTheirPaymentDeadline() {
        OrderPayment payment = awaitingPaymentPastDeadline(99);
        assertThat(saga.dueForExpiry(500)).contains(payment.getOrderId());
    }
}
