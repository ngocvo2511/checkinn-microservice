package com.example.tourservice.service;

import com.example.tourservice.repository.SalesReportQueries;
import com.example.tourservice.repository.SalesReportQueries.Row;
import com.example.tourservice.support.TourDatabase;
import com.example.tourservice.support.TourDatabase.Fixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class SalesReportQueriesIntegrationTest {

    private TourDatabase db;
    private SalesReportQueries queries;
    private Fixture tour;
    private LocalDate start;

    @BeforeEach
    void setUp() {
        db = new TourDatabase();
        queries = new SalesReportQueries(db.jdbc);
        tour = db.departure("APPROVED", "TOUR_FLEX", 1_000_000, 50, 1, 20, 10);
        start = db.today().plusDays(20);
    }

    private void hold(String status, String initiator, int slots, long total, Long refundable) {
        db.jdbc.update("""
                INSERT INTO tour_holds (id, departure_id, order_leg_id, owner_user_id, slots, unit_price, total_price, policy_code,
                                        policy_version, status, expires_at, cancel_initiator, refundable_amount)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'TOUR_FLEX', 1, ?, ?, ?, ?)
                """, UUID.randomUUID(), tour.departureId(), UUID.randomUUID(), UUID.randomUUID(), slots, total / slots, total,
                status, Timestamp.from(java.time.Instant.now()), initiator, refundable);
    }

    @Test
    void groupsConfirmedAndCancelledHoldsAndIgnoresOthers() {
        hold("CONFIRMED", null, 2, 2_000_000, null);
        hold("CONFIRMED", null, 1, 1_000_000, null);
        hold("CANCELLED", "GUEST", 1, 1_000_000, 700_000L);
        hold("CANCELLED", "GUEST", 1, 1_000_000, null);
        hold("CANCELLED", "PROVIDER", 3, 3_000_000, 3_000_000L);
        hold("CANCELLED", "COMPENSATION", 2, 2_000_000, 2_000_000L);
        hold("HELD", null, 4, 4_000_000, null);
        hold("EXPIRED", null, 4, 4_000_000, null);
        hold("RELEASED", null, 4, 4_000_000, null);

        List<Row> rows = queries.byOperator(tour.operatorId(), start, start);

        assertThat(rows).hasSize(1);
        Row row = rows.get(0);
        assertThat(row.listingId()).isEqualTo(tour.tourId());
        assertThat(row.serviceDate()).isEqualTo(start);
        assertThat(row).extracting(Row::confirmedUnits, Row::confirmedAmount, Row::guestCancelledUnits, Row::guestCancelledAmount,
                Row::guestRefundedAmount, Row::providerCancelledUnits, Row::providerCancelledAmount)
                .containsExactly(3L, 3_000_000L, 2L, 2_000_000L, 700_000L, 5L, 5_000_000L);
        var totals = queries.summary(start, start);
        assertThat(totals.confirmedUnits()).isEqualTo(3);
        assertThat(totals.providerCancelledAmount()).isEqualTo(5_000_000L);
    }

    @Test
    void filtersByOperatorAndDateRange() {
        hold("CONFIRMED", null, 1, 1_000_000, null);
        assertThat(queries.byOperator(UUID.randomUUID(), start, start)).isEmpty();
        assertThat(queries.byOperator(tour.operatorId(), start.plusDays(1), start.plusDays(5))).isEmpty();
        assertThat(queries.summary(start.plusDays(1), start.plusDays(5)).confirmedUnits()).isZero();
    }
}
