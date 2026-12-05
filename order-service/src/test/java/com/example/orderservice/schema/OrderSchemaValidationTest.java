package com.example.orderservice.schema;

import com.example.orderservice.domain.Allocation;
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
class OrderSchemaValidationTest {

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
        assertThat(orders.findByIdForUpdate(order.getId())).isPresent();
        assertThat(legs.findByOrderIdForUpdate(order.getId())).extracting(OrderLeg::getId).containsExactly(leg.getId());
        assertThat(legs.findByIdAndOrderId(leg.getId(), order.getId()).orElseThrow().getProviderItem().get("departureId").asText())
                .isNotBlank();
    }

    @Test
    void refundedCannotExceedNet() {
        Order order = order();
        Allocation allocation = new Allocation();
        allocation.setOrderId(order.getId());
        allocation.setLegId(leg(order).getId());
        allocation.setGrossAmount(100);
        allocation.setNetAmount(100);
        allocation.setRefundedAmount(101);
        assertThatThrownBy(() -> allocations.saveAndFlush(allocation)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void onlyOneOpenPaymentPerOrder() {
        Order order = order();
        payments.saveAndFlush(payment(order, "t1"));
        assertThatThrownBy(() -> payments.saveAndFlush(payment(order, "t2"))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void inboxRejectsARedeliveredEvent() {
        inbox.saveAndFlush(new ProcessedEvent("e1", "LegCancelledByProvider", "TRANSPORT", ProcessedEventStatus.PROCESSED, Instant.now()));
        assertThatThrownBy(() -> inbox.saveAndFlush(new ProcessedEvent("e1", "LegCancelledByProvider", "TRANSPORT",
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
