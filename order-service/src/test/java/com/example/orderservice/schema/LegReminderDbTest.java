package com.example.orderservice.schema;

import com.example.orderservice.domain.AuditTimestamps;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.reminder.LegReminderService;
import com.example.orderservice.reminder.LegReminderService.Result;
import com.example.orderservice.repository.OrderEventOutboxRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.saga.CommandIds;
import com.example.orderservice.support.MutableClock;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V6 and the reminder claim on PostgreSQL: two instances racing on one due leg queue one reminder. Opt-in like
 * OrderSchemaValidationTest: CHECKINN_ORDER_DB_TEST=true with Docker available.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_ORDER_DB_TEST", matches = "true")
@Testcontainers(disabledWithoutDocker = true)
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({LegReminderDbTest.Wiring.class, OrderEvents.class, LegReminderService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LegReminderDbTest {

    static final Instant NOW = Instant.parse("2027-01-10T01:00:00Z");

    @TestConfiguration
    static class Wiring {
        @Bean
        MutableClock clock() {
            return new MutableClock(NOW);
        }

        @Bean
        AuditTimestamps auditTimestamps(Clock clock) {
            return new AuditTimestamps(clock);
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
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
    @Autowired OrderTransitionRepository transitions;
    @Autowired OrderEventOutboxRepository outbox;
    @Autowired LegReminderService reminders;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private final ObjectMapper json = new ObjectMapper();

    private OrderLeg confirmedLeg(Duration startsIn, Duration confirmedBeforeStart) {
        Order order = new Order();
        order.setOwnerUserId(UUID.randomUUID());
        order.setTitle("Sa Pa");
        order.setState(OrderState.CONFIRMED);
        order.setIdempotencyKey("reminder-" + UUID.randomUUID());
        order.setRequestHash("h");
        order.setContactName("Guest");
        order.setContactEmail("guest@example.test");
        order.setContactPhone("0900000000");
        order.setGrossAmount(1_000_000);
        order.setNetAmount(1_000_000);
        order.setHoldingDeadline(NOW.minus(Duration.ofDays(5)));
        orders.saveAndFlush(order);
        Instant start = NOW.plus(startsIn);
        transitions.saveAndFlush(OrderTransition.ofOrder(order.getId(), OrderState.CONFIRMING, OrderState.CONFIRMED,
                "ALL_LEGS_CONFIRMED", start.minus(confirmedBeforeStart)));
        OrderLeg leg = new OrderLeg();
        leg.setOrderId(order.getId());
        leg.setLegType(LegType.BUS);
        leg.setState(LegState.CONFIRMED);
        leg.setRequired(true);
        leg.setProviderItem(json.createObjectNode().put("departureId", UUID.randomUUID().toString()));
        leg.setDisplay(json.createObjectNode().put("originCityName", "Hà Nội").put("destinationCityName", "Sa Pa"));
        leg.setServiceStartsAt(start);
        return legs.saveAndFlush(leg);
    }

    @Test
    void theMigrationAddsTheColumnsAndThePartialIndex() {
        String index = jdbc.queryForObject(
                "select indexdef from pg_indexes where tablename = 'order_legs' and indexname = 'ix_order_legs_reminder_due'", String.class);
        assertThat(index).contains("service_starts_at").contains("reminder_queued_at IS NULL");
    }

    @Test
    void dueLegsAreQueuedOrSkippedAndMarked() {
        OrderLeg due = confirmedLeg(Duration.ofHours(6), Duration.ofDays(3));
        OrderLeg late = confirmedLeg(Duration.ofHours(7), Duration.ofHours(10));
        OrderLeg notYet = confirmedLeg(Duration.ofHours(30), Duration.ofDays(3));

        List<UUID> found = reminders.dueLegs(500);
        assertThat(found).contains(due.getId(), late.getId()).doesNotContain(notYet.getId());

        assertThat(reminders.remind(due.getId())).isEqualTo(Result.QUEUED);
        assertThat(reminders.remind(late.getId())).isEqualTo(Result.SKIPPED_LATE);
        assertThat(reminders.remind(notYet.getId())).isEqualTo(Result.NOT_CLAIMED);

        assertThat(legs.findById(due.getId()).orElseThrow().getReminderQueuedAt()).isEqualTo(NOW);
        OrderLeg skipped = legs.findById(late.getId()).orElseThrow();
        assertThat(skipped.getReminderQueuedAt()).isEqualTo(NOW);
        assertThat(skipped.getReminderSkipReason()).isEqualTo(LegReminderService.SKIP_LATE_CONFIRMATION);
        assertThat(outbox.existsById(CommandIds.event(due.getId(), OrderEvents.ORDER_LEG_REMINDER))).isTrue();
        assertThat(outbox.existsById(CommandIds.event(late.getId(), OrderEvents.ORDER_LEG_REMINDER))).isFalse();
        assertThat(reminders.dueLegs(500)).doesNotContain(due.getId(), late.getId());
    }

    @Test
    void twoConcurrentClaimsQueueOneReminder() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 20; i++) {
                UUID legId = confirmedLeg(Duration.ofHours(6), Duration.ofDays(3)).getId();
                CyclicBarrier start = new CyclicBarrier(2);
                Future<Result> first = pool.submit(() -> {
                    start.await();
                    return reminders.remind(legId);
                });
                Future<Result> second = pool.submit(() -> {
                    start.await();
                    return reminders.remind(legId);
                });
                List<Result> results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

                assertThat(results).containsExactlyInAnyOrder(Result.QUEUED, Result.NOT_CLAIMED);
                Integer rows = jdbc.queryForObject("select count(*) from order_event_outbox where id = ?", Integer.class,
                        CommandIds.event(legId, OrderEvents.ORDER_LEG_REMINDER));
                assertThat(rows).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aLegWhoseOrderIsLockedIsLeftForTheNextRunWithoutWaiting() throws Exception {
        OrderLeg leg = confirmedLeg(Duration.ofHours(6), Duration.ofDays(3));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> saga = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                assertThat(orders.findByIdForUpdate(leg.getOrderId())).isPresent();
                locked.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

            Future<Result> reminder = pool.submit(() -> reminders.remind(leg.getId()));
            assertThat(reminder.get(10, TimeUnit.SECONDS)).isEqualTo(Result.NOT_CLAIMED);
            assertThat(outbox.existsById(CommandIds.event(leg.getId(), OrderEvents.ORDER_LEG_REMINDER))).isFalse();

            release.countDown();
            saga.get(30, TimeUnit.SECONDS);
            assertThat(reminders.remind(leg.getId())).isEqualTo(Result.QUEUED);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
