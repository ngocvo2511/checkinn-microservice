package com.example.tourservice.service;

import com.example.tourservice.repository.TourRepository;
import com.example.tourservice.service.SlotInventoryService.HoldCommand;
import com.example.tourservice.service.SlotInventoryService.Quote;
import com.example.tourservice.support.TourDatabase;
import com.example.tourservice.support.TourDatabase.Fixture;
import com.example.tourservice.web.ApiException;
import com.example.tourservice.web.dto.TourDtos.TourDepartureListing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@Testcontainers(disabledWithoutDocker = true)
class TourDepartureListingIntegrationTest {

    private TourDatabase db;
    private PublicTourService service;
    private Fixture tour;

    @BeforeEach
    void setUp() {
        db = new TourDatabase();
        service = new PublicTourService(db.jdbc, mock(TourRepository.class), db.properties, db.clock);
        tour = db.departure("APPROVED", "TOUR_FLEX", 1_200_000, 5, 3, 20, 10);
        db.jdbc.update("UPDATE tours SET image_urls = ? WHERE id = ?", "https://img.example/1.jpg\nhttps://img.example/2.jpg", tour.tourId());
        db.jdbc.update("INSERT INTO operator_profiles (operator_id, display_name, hotline) VALUES (?, 'Sapa Trek', '0900000000')",
                tour.operatorId());
    }

    private TourDepartureListing read(UUID departureId) {
        return db.inTx(() -> service.departure(departureId));
    }

    private void assertNotFound(UUID departureId) {
        assertThatThrownBy(() -> read(departureId)).isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(404));
    }

    @Test
    void sellableDepartureCarriesTheCatalogFieldsAndLiveRemainingSeats() {
        SlotInventoryService inventory = db.inventory();
        Quote quote = db.inTx(() -> inventory.quote(tour.departureId(), 2)).orElseThrow();
        db.inTx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), tour.departureId(), 2, quote)));

        TourDepartureListing departure = read(tour.departureId());

        assertThat(departure.departureId()).isEqualTo(tour.departureId());
        assertThat(departure.tourId()).isEqualTo(tour.tourId());
        assertThat(departure.title()).isEqualTo("Chinh phục Fansipan");
        assertThat(departure.operatorName()).isEqualTo("Sapa Trek");
        assertThat(departure.startDate()).isEqualTo(db.today().plusDays(20));
        assertThat(departure.durationDays()).isEqualTo(2);
        assertThat(departure.price()).isEqualTo(1_200_000);
        assertThat(departure.currency()).isEqualTo("VND");
        assertThat(departure.remainingSeats()).isEqualTo(3);
        assertThat(departure.imageUrls()).isEqualTo(List.of("https://img.example/1.jpg", "https://img.example/2.jpg"));

        db.clock.advance(Duration.ofMinutes(13));
        assertThat(read(tour.departureId()).remainingSeats()).isEqualTo(5);
    }

    @Test
    void unpublishedInactiveClosedPastCutoffAndUnknownDeparturesAreNotFound() {
        assertNotFound(db.departure("DRAFT", "TOUR_FLEX", 900_000, 10, 1, 20, 10).departureId());
        assertNotFound(db.departure("PENDING_APPROVAL", "TOUR_FLEX", 900_000, 10, 1, 20, 10).departureId());
        assertNotFound(UUID.randomUUID());

        Fixture inactive = db.departure("APPROVED", "TOUR_FLEX", 900_000, 10, 1, 20, 10);
        db.jdbc.update("UPDATE tours SET active = false WHERE id = ?", inactive.tourId());
        assertNotFound(inactive.departureId());

        Fixture cancelled = db.departure("APPROVED", "TOUR_FLEX", 900_000, 10, 1, 20, 10);
        db.jdbc.update("UPDATE tour_departures SET status = 'CANCELLED' WHERE id = ?", cancelled.departureId());
        assertNotFound(cancelled.departureId());

        db.clock.advance(Duration.ofDays(10));
        assertThat(read(tour.departureId())).isNotNull();
        db.clock.advance(Duration.ofDays(1));
        assertNotFound(tour.departureId());
    }

    @Test
    void readAgreesWithTheQuoteSellableRule() {
        Fixture draft = db.departure("DRAFT", "TOUR_FLEX", 900_000, 10, 1, 20, 10);
        SlotInventoryService inventory = db.inventory();
        for (UUID id : List.of(tour.departureId(), draft.departureId())) {
            boolean quotable = db.inTx(() -> inventory.quote(id, 1)).isPresent();
            boolean readable;
            try {
                read(id);
                readable = true;
            } catch (ApiException notFound) {
                readable = false;
            }
            assertThat(readable).isEqualTo(quotable);
        }
    }
}
