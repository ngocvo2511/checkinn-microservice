package com.example.tourservice.support;

import com.example.tourservice.config.TourProperties;
import com.example.tourservice.messaging.LegEventOutbox;
import com.example.tourservice.service.SlotInventoryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.sql.Date;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.function.Supplier;

/** A disposable PostgreSQL with the real Flyway schema; never points at a shared database. */
public final class TourDatabase {

    @SuppressWarnings("resource")
    public static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "tour_test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    static {
        // Started once per JVM: re-checking isRunning() per test can re-trigger a start when Docker answers slowly.
        POSTGRES.start();
    }

    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public final JdbcTemplate jdbc;
    public final TransactionTemplate tx;
    public final MutableClock clock = new MutableClock(Instant.parse("2027-01-10T03:00:00Z"));
    public final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    public final TourProperties properties = new TourProperties("http://unused", "http://unused", ZONE, Duration.ofMinutes(12),
            Duration.ofMinutes(15), 20, 50, new TourProperties.Client(Duration.ofSeconds(1), Duration.ofSeconds(1)));

    public TourDatabase() {
        String url = "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/tour_test";
        var dataSource = new DriverManagerDataSource(url, "postgres", "test-only");
        Flyway flyway = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").cleanDisabled(false).load();
        flyway.clean();
        flyway.migrate();
        jdbc = new JdbcTemplate(dataSource);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    public SlotInventoryService inventory() {
        return new SlotInventoryService(jdbc, properties, new LegEventOutbox(jdbc, json, "leg.events"), clock);
    }

    public <T> T inTx(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }

    public record Fixture(UUID operatorId, UUID tourId, UUID departureId) {}

    public Fixture departure(String tourStatus, String policyCode, long price, int capacity, int minGroup, int startInDays, int cutoffInDays) {
        UUID operator = UUID.randomUUID(), tour = UUID.randomUUID(), departure = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO tours (id, operator_id, title, destination_city_id, destination_city_name, duration_days,
                                   policy_code, policy_version, status, active)
                VALUES (?, ?, 'Chinh phục Fansipan', ?, 'Lào Cai', 2, ?, 1, ?, true)
                """, tour, operator, UUID.randomUUID(), policyCode, tourStatus);
        jdbc.update("""
                INSERT INTO tour_departures (id, tour_id, operator_id, start_date, cutoff_date, price, capacity, min_group_size, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'OPEN')
                """, departure, tour, operator, Date.valueOf(today().plusDays(startInDays)), Date.valueOf(today().plusDays(cutoffInDays)),
                price, capacity, minGroup);
        return new Fixture(operator, tour, departure);
    }

    public int[] counters(UUID departureId) {
        return jdbc.queryForObject("SELECT held, sold FROM tour_departures WHERE id = ?",
                (rs, i) -> new int[]{rs.getInt(1), rs.getInt(2)}, departureId);
    }
}
