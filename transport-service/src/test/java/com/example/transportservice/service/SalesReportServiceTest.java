package com.example.transportservice.service;

import com.example.transportservice.service.SalesReportService.OperatorSales;
import com.example.transportservice.service.SalesReportService.Row;
import com.example.transportservice.service.SalesReportService.Summary;
import com.example.transportservice.support.TransportDatabase;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class SalesReportServiceTest {

    private static final LocalDate FROM = LocalDate.parse("2027-03-01"), TO = LocalDate.parse("2027-03-31");

    private TransportDatabase db;
    private SalesReportService reports;
    private UUID operator, route, otherOperator;

    @BeforeEach
    void setUp() throws Exception {
        db = new TransportDatabase();
        reports = new SalesReportService(db.jdbc, db.properties);
        TransportDatabase.Fixture f = db.departure("APPROVED", 400_000, java.time.Duration.ofDays(1));
        operator = f.operatorId();
        route = f.routeId();
        db.jdbc.update("DELETE FROM departures WHERE id = ?", f.departureId());
        otherOperator = db.departure("APPROVED", 100_000, java.time.Duration.ofDays(1)).operatorId();
    }

    private UUID departure(UUID routeId, UUID operatorId, String at) {
        UUID id = UUID.randomUUID();
        UUID vehicle = db.jdbc.queryForObject("SELECT id FROM vehicles WHERE operator_id = ?", UUID.class, operatorId);
        Instant start = Instant.parse(at);
        db.jdbc.update("""
                INSERT INTO departures (id, route_id, vehicle_id, operator_id, layout_code, seat_capacity, departure_at, arrival_at,
                                        seat_price, policy_code, policy_version, status)
                VALUES (?, ?, ?, ?, 'SLEEPER_34_V1', 34, ?, ?, 400000, 'BUS_STANDARD', 1, 'SCHEDULED')
                """, id, routeId, vehicle, operatorId, Timestamp.from(start), Timestamp.from(start.plusSeconds(21600)));
        return id;
    }

    private void hold(UUID departure, String status, String initiator, int seats, long total, Long refundable) {
        db.jdbc.update("""
                INSERT INTO seat_holds (id, departure_id, order_leg_id, owner_user_id, seat_codes, seat_count, unit_price, total_price,
                                        policy_code, policy_version, status, expires_at, cancel_initiator, refundable_amount)
                VALUES (?, ?, ?, ?, 'A01', ?, ?, ?, 'BUS_STANDARD', 1, ?, now(), ?, ?)
                """, UUID.randomUUID(), departure, UUID.randomUUID(), UUID.randomUUID(), seats, total / seats, total, status, initiator, refundable);
    }

    @Test
    void groupsByRouteAndServiceDateInTheServiceZone() {
        // 2027-03-05T18:30Z is 2027-03-06 01:30 in Asia/Ho_Chi_Minh.
        UUID lateEvening = departure(route, operator, "2027-03-05T18:30:00Z");
        UUID morning = departure(route, operator, "2027-03-05T02:00:00Z");
        hold(lateEvening, "CONFIRMED", null, 2, 800_000, null);
        hold(morning, "CONFIRMED", null, 1, 400_000, null);
        hold(morning, "CANCELLED", "GUEST", 1, 400_000, 300_000L);
        hold(morning, "CANCELLED", "PROVIDER", 2, 800_000, 800_000L);
        hold(morning, "CANCELLED", "COMPENSATION", 1, 400_000, null);
        hold(morning, "HELD", null, 3, 1_200_000, null);
        hold(morning, "EXPIRED", null, 3, 1_200_000, null);
        hold(morning, "RELEASED", null, 3, 1_200_000, null);

        OperatorSales sales = reports.operatorSales(operator, FROM, TO);

        assertThat(sales.rows()).hasSize(2);
        Row first = sales.rows().get(0), second = sales.rows().get(1);
        assertThat(first.serviceDate()).isEqualTo(LocalDate.parse("2027-03-05"));
        assertThat(first.listingId()).isEqualTo(route.toString());
        assertThat(first.listingTitle()).isEqualTo("Hà Nội → Sa Pa");
        assertThat(first).extracting(Row::confirmedUnits, Row::confirmedAmount, Row::guestCancelledUnits, Row::guestCancelledAmount,
                        Row::guestRefundedAmount, Row::providerCancelledUnits, Row::providerCancelledAmount)
                .containsExactly(1L, 400_000L, 1L, 400_000L, 300_000L, 3L, 1_200_000L);
        assertThat(second.serviceDate()).isEqualTo(LocalDate.parse("2027-03-06"));
        assertThat(second.confirmedUnits()).isEqualTo(2);
    }

    @Test
    void scopesToOperatorAndDateRangeAndSummaryCoversEveryone() {
        UUID mine = departure(route, operator, "2027-03-10T02:00:00Z");
        UUID outOfRange = departure(route, operator, "2027-04-01T02:00:00Z");
        UUID otherRoute = db.jdbc.queryForObject("SELECT id FROM routes WHERE operator_id = ?", UUID.class, otherOperator);
        UUID theirs = departure(otherRoute, otherOperator, "2027-03-10T02:00:00Z");
        hold(mine, "CONFIRMED", null, 1, 400_000, null);
        hold(outOfRange, "CONFIRMED", null, 1, 400_000, null);
        hold(theirs, "CONFIRMED", null, 2, 200_000, null);

        assertThat(reports.operatorSales(operator, FROM, TO).rows()).hasSize(1);
        assertThat(reports.operatorSales(UUID.randomUUID(), FROM, TO).rows()).isEmpty();
        Summary summary = reports.summary(FROM, TO);
        assertThat(summary.confirmedUnits()).isEqualTo(3);
        assertThat(summary.confirmedAmount()).isEqualTo(600_000);
        assertThat(reports.summary(LocalDate.parse("2027-06-01"), LocalDate.parse("2027-06-02")).confirmedUnits()).isZero();
    }

    @Test
    void payloadCarriesNoGuestSeatOrOrderIdentifiers() throws Exception {
        hold(departure(route, operator, "2027-03-10T02:00:00Z"), "CONFIRMED", null, 1, 400_000, null);
        JsonNode json = db.json.valueToTree(reports.operatorSales(operator, FROM, TO));
        JsonNode row = json.get("rows").get(0);
        assertThat(row.fieldNames()).toIterable().containsExactlyInAnyOrder("listingId", "listingTitle", "serviceDate",
                "confirmedUnits", "confirmedAmount", "guestCancelledUnits", "guestCancelledAmount", "guestRefundedAmount",
                "providerCancelledUnits", "providerCancelledAmount");
        assertThat(json.toString()).doesNotContain("owner", "seatCodes", "orderLeg", "holdId");
        assertThat(db.json.valueToTree(reports.summary(FROM, TO)).has("rows")).isFalse();
    }

    @Test
    void rejectsInvertedOrOversizedRanges() {
        assertThatThrownBy(() -> reports.summary(TO, FROM)).isInstanceOf(com.example.transportservice.web.ApiException.class);
        assertThatThrownBy(() -> reports.summary(LocalDate.parse("2027-01-01"), LocalDate.parse("2028-01-02")))
                .isInstanceOf(com.example.transportservice.web.ApiException.class);
        reports.summary(LocalDate.parse("2027-01-01"), LocalDate.parse("2028-01-01"));
    }
}
