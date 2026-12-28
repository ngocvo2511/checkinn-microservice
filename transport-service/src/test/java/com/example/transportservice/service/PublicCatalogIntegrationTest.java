package com.example.transportservice.service;

import com.example.transportservice.repository.SeatQueries;
import com.example.transportservice.support.TransportDatabase;
import com.example.transportservice.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicCatalogIntegrationTest {

    private TransportDatabase db;
    private PublicCatalogService catalog;

    @BeforeEach
    void setUp() throws Exception {
        db = new TransportDatabase();
        catalog = new PublicCatalogService(db.jdbc, null, new SeatQueries(db.jdbc), db.layouts, db.properties, db.clock);
    }

    @Test
    void aDepartureLeavesPublicReadsThirtyMinutesBeforeItGoes() {
        var trip = db.departure("APPROVED", 350_000, Duration.ofHours(2));
        UUID origin = city(trip, "origin_city_id"), destination = city(trip, "destination_city_id");
        LocalDate day = LocalDate.ofInstant(db.clock.instant().plus(Duration.ofHours(2)), db.properties.zone());

        db.clock.advance(Duration.ofMinutes(89));
        assertThat(catalog.search(origin, destination, day, 0, 10).items()).hasSize(1);
        assertThat(catalog.departure(trip.departureId()).id()).isEqualTo(trip.departureId());

        db.clock.advance(Duration.ofMinutes(1));
        assertThat(catalog.search(origin, destination, day, 0, 10).totalItems()).isZero();
        assertThatThrownBy(() -> catalog.departure(trip.departureId())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> catalog.seatMap(trip.departureId())).isInstanceOf(ApiException.class);
    }

    private UUID city(TransportDatabase.Fixture trip, String column) {
        return db.jdbc.queryForObject("SELECT " + column + " FROM routes WHERE id = ?", UUID.class, trip.routeId());
    }
}
