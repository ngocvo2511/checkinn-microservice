package com.example.orderservice.trip;

import com.example.orderservice.domain.AuditTimestamps;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.support.MutableClock;
import com.example.orderservice.trip.dto.TripDtos.TripDetail;
import com.example.orderservice.trip.dto.TripDtos.TripItemInput;
import com.example.orderservice.trip.dto.TripDtos.TripRequest;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two real transactions racing on one PostgreSQL. Opt-in because it starts a container: set
 * CHECKINN_ORDER_DB_TEST=true with Docker available.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_ORDER_DB_TEST", matches = "true")
@Testcontainers(disabledWithoutDocker = true)
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TripService.class, TripItemService.class, TripViews.class, TripItemValidator.class, TripConcurrencyDbTest.Config.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TripConcurrencyDbTest {

    @TestConfiguration
    static class Config {
        @Bean
        MutableClock clock() {
            return new MutableClock(Instant.parse("2027-01-01T00:00:00Z"));
        }

        @Bean
        AuditTimestamps auditTimestamps(Clock clock) {
            return new AuditTimestamps(clock);
        }

        @Bean
        ObjectMapper objectMapper() {
            return TripFixtures.MAPPER;
        }

        @Bean
        FakeListingCatalog listingCatalog() {
            return new FakeListingCatalog();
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

    @Autowired TripService tripService;
    @Autowired TripItemService itemService;
    @Autowired TripRepository trips;
    @Autowired TripDayRepository days;
    @Autowired TripItemRepository items;
    @Autowired FakeListingCatalog catalog;

    final CurrentUser user = new CurrentUser(UUID.randomUUID(), "USER");

    TripDetail newTrip(String start, String end) {
        return tripService.create(user, new TripRequest("Trip", "Hue", LocalDate.parse(start), LocalDate.parse(end), null));
    }

    /** Runs both actions at the same instant and returns each outcome: the result, or the thrown exception. */
    List<Object> race(Callable<Object> first, Callable<Object> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (Callable<Object> action : List.of(first, second)) {
            futures.add(pool.submit(() -> {
                go.await();
                try {
                    return action.call();
                } catch (Exception failure) {
                    return failure;
                }
            }));
        }
        go.countDown();
        List<Object> outcomes = new ArrayList<>();
        for (Future<Object> future : futures) outcomes.add(future.get());
        pool.shutdown();
        return outcomes;
    }

    void assertOnlyContractFailures(List<Object> outcomes) {
        for (Object outcome : outcomes) {
            if (outcome instanceof Exception failure) {
                assertThat(failure).isInstanceOf(ApiException.class);
                assertThat(((ApiException) failure).getStatus().is5xxServerError()).isFalse();
            }
        }
    }

    @Test
    void shrinkingRacesWithAnAddToTheRemovedDay() throws Exception {
        for (int round = 0; round < 5; round++) {
            TripDetail trip = newTrip("2027-01-10", "2027-01-13");
            UUID lastDay = trip.days().get(3).id();
            List<Object> outcomes = race(
                    () -> tripService.update(user, trip.id(), new TripRequest("Trip", "Hue", LocalDate.parse("2027-01-10"),
                            LocalDate.parse("2027-01-12"), trip.version())),
                    () -> itemService.add(user, trip.id(), lastDay, new TripItemInput("NOTE", null, "late", null, null, null, null)));
            assertOnlyContractFailures(outcomes);
            int dayCount = days.findByTripIdOrderByDayIndexAsc(trip.id()).size();
            int itemCount = items.findByTripIdOrderBySortOrderAsc(trip.id()).size();
            assertThat(dayCount == 4 && itemCount == 1 || dayCount == 3 && itemCount == 0)
                    .as("days=%d items=%d outcomes=%s", dayCount, itemCount, outcomes).isTrue();
        }
    }

    @Test
    void hotelAddRacesWithShrinkWithoutLeavingAnItemOutsideTheRange() throws Exception {
        UUID room = UUID.randomUUID();
        catalog.rooms.put(room, true);
        String stay = "{\"hotelId\":\"%s\",\"roomTypeId\":\"%s\",\"checkInDate\":\"2027-01-11\",\"checkOutDate\":\"2027-01-14\",\"quantity\":1,\"adults\":2}"
                .formatted(UUID.randomUUID(), room);
        for (int round = 0; round < 5; round++) {
            TripDetail trip = newTrip("2027-01-10", "2027-01-13");
            UUID firstDay = trip.days().get(0).id();
            List<Object> outcomes = race(
                    () -> tripService.update(user, trip.id(), new TripRequest("Trip", "Hue", LocalDate.parse("2027-01-10"),
                            LocalDate.parse("2027-01-12"), trip.version())),
                    () -> itemService.add(user, trip.id(), firstDay,
                            new TripItemInput("HOTEL_STAY", null, null, null, TripFixtures.MAPPER.readTree(stay), null, null)));
            assertOnlyContractFailures(outcomes);
            LocalDate end = trips.findById(trip.id()).orElseThrow().getEndDate();
            for (TripItem item : items.findByTripIdOrderBySortOrderAsc(trip.id())) {
                LocalDate lastNight = LocalDate.parse(item.getSelection().path("checkOutDate").asText()).minusDays(1);
                assertThat(lastNight).isBeforeOrEqualTo(end);
            }
        }
    }

    @Test
    void concurrentAddsToTheSameDayGetDistinctSortOrders() throws Exception {
        TripDetail trip = newTrip("2027-01-10", "2027-01-11");
        UUID day = trip.days().get(0).id();
        List<Object> outcomes = race(
                () -> itemService.add(user, trip.id(), day, new TripItemInput("NOTE", null, "a", null, null, null, null)),
                () -> itemService.add(user, trip.id(), day, new TripItemInput("NOTE", null, "b", null, null, null, null)));
        assertOnlyContractFailures(outcomes);
        assertThat(outcomes).noneMatch(outcome -> outcome instanceof Exception);
        assertThat(items.findByTripDayIdOrderBySortOrderAsc(day)).extracting(TripItem::getSortOrder).containsExactly(0, 1);
    }
}
