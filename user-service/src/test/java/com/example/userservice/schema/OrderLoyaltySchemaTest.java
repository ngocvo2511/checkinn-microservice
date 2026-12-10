package com.example.userservice.schema;

import static org.assertj.core.api.Assertions.*;

import com.example.userservice.model.*;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Legacy Flyway chain V1..V9 (V1 is a test stand-in for the baselined schema) and canonical V1..Vn on a disposable
 * PostgreSQL, with the order-loyalty and review-subject constraints on both. Hibernate validate runs on the canonical chain only: the
 * legacy chain's V3/V4 create booking_id as VARCHAR, which never matched the UUID entities. Opt-in because it starts a container:
 * set CHECKINN_USER_DB_TEST=true with Docker available.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_USER_DB_TEST", matches = "true")
@Testcontainers(disabledWithoutDocker = true)
class OrderLoyaltySchemaTest {
    @Container
    @SuppressWarnings("resource")
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_PASSWORD", "test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    private LocalContainerEntityManagerFactoryBean factory;

    @AfterEach void close() { if (factory != null) factory.destroy(); }

    @Test void legacyChainAppliesV9AndEnforcesOrderConstraints() throws Exception {
        DataSource ds = database("legacy_chain");
        var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/legacy-baseline", "classpath:db/migration")
                .cleanDisabled(true).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(9);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        var jdbc = new JdbcTemplate(ds);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='9' AND success", Long.class)).isEqualTo(1L);
        assertOrderConstraints(jdbc);
    }

    @Test void canonicalChainValidatesEntitiesAndEnforcesOrderConstraints() throws Exception {
        DataSource ds = database("canonical_chain");
        var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/canonical").defaultSchema("public")
                .schemas("public").baselineOnMigrate(false).cleanDisabled(true).validateOnMigrate(true).load();
        assertThat(flyway.migrate().migrationsExecuted).isGreaterThanOrEqualTo(4);
        var jdbc = new JdbcTemplate(ds);
        assertOrderConstraints(jdbc);

        factory = validatingFactory(ds);
        var em = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
        var tx = new TransactionTemplate(new JpaTransactionManager(factory.getObject()));
        var reservations = new JpaRepositoryFactory(em).getRepository(com.example.userservice.repository.PointsReservationRepository.class);
        UUID order = UUID.randomUUID();
        tx.executeWithoutResult(status -> reservations.saveAndFlush(orderHold(UUID.randomUUID(), order)));
        var raw = catchThrowable(() -> tx.executeWithoutResult(status -> reservations.saveAndFlush(orderHold(UUID.randomUUID(), order))));
        // Application repositories are proxied with this translation; the bare factory used here is not.
        var duplicate = new org.springframework.orm.jpa.vendor.HibernateJpaDialect().translateExceptionIfPossible((RuntimeException) raw);
        assertThat(duplicate).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(isOrderHeldViolation(duplicate)).as("violation names the order-held index").isTrue();
        tx.executeWithoutResult(status -> assertThat(reservations.existsByOrderIdAndState(order, PointsReservationState.HELD)).isTrue());
    }

    private void assertOrderConstraints(JdbcTemplate jdbc) {
        UUID user = UUID.randomUUID(), order = UUID.randomUUID();
        insertReservation(jdbc, UUID.randomUUID(), user, "ORDER", order, "HELD", 100, 0);
        assertThatThrownBy(() -> insertReservation(jdbc, UUID.randomUUID(), user, "ORDER", order, "HELD", 100, 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("points_reservations_order_held");
        insertReservation(jdbc, UUID.randomUUID(), user, "ORDER", order, "COMMITTED", 100, 100);
        assertThatThrownBy(() -> insertReservation(jdbc, UUID.randomUUID(), user, "ORDER", UUID.randomUUID(), "COMMITTED", 100, 101))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("points_reservations_returned");
        assertThatThrownBy(() -> insertReservation(jdbc, UUID.randomUUID(), user, "ORDER", null, "HELD", 100, 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("points_reservations_correlation");
        assertThatThrownBy(() -> insertReservation(jdbc, UUID.randomUUID(), user, "BOOKING", order, "HELD", 100, 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("points_reservations_correlation");

        UUID booking = UUID.randomUUID();
        jdbc.update("INSERT INTO points_reservations (booking_id,user_id,requested_points,total_amount,points,discount_amount,"
                + "redemption_rate,state,hold_expires_at,next_check_at,created_at,updated_at) VALUES (CAST(? AS uuid),?,1,1,1,0,1,'HELD',now(),now(),now(),now())",
                booking.toString(), user);
        var defaults = jdbc.queryForMap("SELECT correlation_type, order_id, returned_points FROM points_reservations WHERE booking_id::text=?",
                booking.toString());
        assertThat(defaults.get("correlation_type")).isEqualTo("BOOKING");
        assertThat(defaults.get("order_id")).isNull();
        assertThat(defaults.get("returned_points")).isEqualTo(0L);

        for (String type : List.of("EARN", "USE", "CANCEL", "REVIEW", "REVIEW_REVOKE",
                "ORDER_RESERVE", "ORDER_COMMIT", "ORDER_RELEASE", "ORDER_EARN", "ORDER_RETURN")) {
            insertCommand(jdbc, type);
        }
        assertThatThrownBy(() -> insertCommand(jdbc, "BOGUS")).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT character_maximum_length FROM information_schema.columns "
                + "WHERE table_schema=current_schema() AND table_name='loyalty_commands' AND column_name='parent_ref'", Integer.class)).isEqualTo(128);
        assertReviewSubjectConstraint(jdbc);
    }

    private static void assertReviewSubjectConstraint(JdbcTemplate jdbc) {
        for (String subject : List.of("HOTEL_BOOKING", "ORDER_LEG")) {
            insertReviewReceipt(jdbc, "REVIEW", subject);
            insertReviewReceipt(jdbc, "REVIEW_REVOKE", subject);
        }
        insertReviewReceipt(jdbc, "REVIEW", null);
        assertThatThrownBy(() -> insertReviewReceipt(jdbc, "REVIEW", "BOGUS"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("loyalty_commands_review_subject");
        assertThatThrownBy(() -> insertReviewReceipt(jdbc, "EARN", "ORDER_LEG"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("loyalty_commands_review_subject");
    }

    private static void insertReviewReceipt(JdbcTemplate jdbc, String type, String subject) {
        UUID key = UUID.randomUUID();
        jdbc.update("INSERT INTO loyalty_commands (command_key,booking_id,command_type,user_id,review_subject,result_points,created_at) "
                + "VALUES (?,CAST(? AS uuid),?,?,?,0,now())", key + "|" + type, key.toString(), type, UUID.randomUUID(), subject);
    }

    private static void insertReservation(JdbcTemplate jdbc, UUID id, UUID user, String correlation, UUID order, String state,
                                          long points, long returned) {
        jdbc.update("INSERT INTO points_reservations (booking_id,user_id,requested_points,total_amount,points,discount_amount,"
                + "redemption_rate,state,hold_expires_at,next_check_at,created_at,updated_at,correlation_type,order_id,returned_points) "
                + "VALUES (CAST(? AS uuid),?,?,1000000,?,0,100,?,now(),now(),now(),now(),?,?,?)",
                id.toString(), user, points, points, state, correlation, order, returned);
    }

    private static void insertCommand(JdbcTemplate jdbc, String type) {
        UUID correlation = UUID.randomUUID();
        jdbc.update("INSERT INTO loyalty_commands (command_key,booking_id,command_type,user_id,parent_ref,result_points,created_at) "
                + "VALUES (?,CAST(? AS uuid),?,?,?,0,now())", "order:" + UUID.randomUUID(), correlation.toString(), type, UUID.randomUUID(),
                UUID.randomUUID() + "|" + UUID.randomUUID());
    }

    private static PointsReservation orderHold(UUID id, UUID order) {
        return PointsReservation.builder().bookingId(id).userId(UUID.randomUUID()).requestedPoints(10L).totalAmount(BigDecimal.TEN)
                .points(1L).discountAmount(BigDecimal.ONE).redemptionRate(BigDecimal.ONE).state(PointsReservationState.HELD)
                .holdExpiresAt(Instant.now().plusSeconds(600)).nextCheckAt(Instant.now().plusSeconds(600))
                .correlationType(ReservationCorrelation.ORDER).orderId(order).build();
    }

    private static boolean isOrderHeldViolation(Throwable failure) {
        return com.example.userservice.service.OrderLoyaltyLedger.isOrderHeldViolation(failure);
    }

    private static LocalContainerEntityManagerFactoryBean validatingFactory(DataSource ds) {
        var bean = new LocalContainerEntityManagerFactoryBean();
        bean.setDataSource(ds);
        bean.setPackagesToScan("com.example.userservice.model");
        bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        bean.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate", "hibernate.default_schema", "public",
                "hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        bean.afterPropertiesSet();
        return bean;
    }

    private static DataSource database(String name) throws Exception {
        String admin = "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/postgres";
        try (var connection = DriverManager.getConnection(admin, "postgres", "test-only"); var statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + name);
            statement.execute("CREATE DATABASE " + name);
        }
        return new DriverManagerDataSource(admin.replace("/postgres", "/" + name), "postgres", "test-only");
    }
}
