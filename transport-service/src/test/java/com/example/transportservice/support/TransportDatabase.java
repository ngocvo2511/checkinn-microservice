package com.example.transportservice.support;

import com.example.transportservice.config.TransportProperties;
import com.example.transportservice.layout.SeatLayoutCatalog;
import com.example.transportservice.messaging.LegEventOutbox;
import com.example.transportservice.service.SeatInventoryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

/** A disposable PostgreSQL with the real Flyway schema; never points at a shared database. */
public final class TransportDatabase {

    @SuppressWarnings("resource")
    public static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "transport_test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    static {
        // Started once per JVM: re-checking isRunning() per test can re-trigger a start when Docker answers slowly.
        POSTGRES.start();
    }

    public final JdbcTemplate jdbc;
    public final TransactionTemplate tx;
    public final MutableClock clock = new MutableClock(Instant.parse("2027-01-10T01:00:00Z"));
    public final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    public final SeatLayoutCatalog layouts;
    public final TransportProperties properties = new TransportProperties("http://unused", ZoneId.of("Asia/Ho_Chi_Minh"),
            Duration.ofMinutes(10), Duration.ofMinutes(15), Duration.ofMinutes(30), 10, 50, new TransportProperties.Client(Duration.ofSeconds(1), Duration.ofSeconds(1)));

    public TransportDatabase() throws Exception {
        String url = "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/transport_test";
        var dataSource = new DriverManagerDataSource(url, "postgres", "test-only");
        Flyway flyway = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").cleanDisabled(false).load();
        flyway.clean();
        flyway.migrate();
        jdbc = new JdbcTemplate(dataSource);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        layouts = new SeatLayoutCatalog(json);
    }

    public SeatInventoryService inventory() {
        return new SeatInventoryService(jdbc, layouts, properties, new LegEventOutbox(jdbc, json, "leg.events"), clock);
    }

    public record Fixture(UUID operatorId, UUID routeId, UUID vehicleId, UUID departureId) {}

    public Fixture departure(String routeStatus, long seatPrice, Duration fromNow) {
        UUID operator = UUID.randomUUID(), route = UUID.randomUUID(), vehicle = UUID.randomUUID(), departure = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO routes (id, operator_id, origin_city_id, origin_city_name, destination_city_id, destination_city_name, status, active)
                VALUES (?, ?, ?, 'Hà Nội', ?, 'Sa Pa', ?, true)
                """, route, operator, UUID.randomUUID(), UUID.randomUUID(), routeStatus);
        jdbc.update("INSERT INTO vehicles (id, operator_id, plate_label, layout_code) VALUES (?, ?, ?, 'SLEEPER_34_V1')",
                vehicle, operator, "29B-" + vehicle.toString().substring(0, 5));
        Instant at = clock.instant().plus(fromNow);
        jdbc.update("""
                INSERT INTO departures (id, route_id, vehicle_id, operator_id, layout_code, seat_capacity, departure_at, arrival_at,
                                        seat_price, policy_code, policy_version, status)
                VALUES (?, ?, ?, ?, 'SLEEPER_34_V1', 34, ?, ?, ?, 'BUS_STANDARD', 1, 'SCHEDULED')
                """, departure, route, vehicle, operator, Timestamp.from(at), Timestamp.from(at.plus(Duration.ofHours(6))), seatPrice);
        return new Fixture(operator, route, vehicle, departure);
    }
}
