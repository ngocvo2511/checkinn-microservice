package com.example.tourservice.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Raw sales facts per (tour, start date). Only CONFIRMED and CANCELLED holds count; COMPENSATION and PROVIDER
 * cancellations are both provider-side. No guest, order or hold identifiers leave this class.
 */
@Repository
public class SalesReportQueries {

    public record Row(UUID listingId, String listingTitle, LocalDate serviceDate, long confirmedUnits, long confirmedAmount,
                      long guestCancelledUnits, long guestCancelledAmount, long guestRefundedAmount,
                      long providerCancelledUnits, long providerCancelledAmount) {}

    public record Totals(long confirmedUnits, long confirmedAmount, long guestCancelledUnits, long guestCancelledAmount,
                         long guestRefundedAmount, long providerCancelledUnits, long providerCancelledAmount) {}

    private static final String MEASURES = """
            coalesce(sum(h.slots) FILTER (WHERE h.status = 'CONFIRMED'), 0),
            coalesce(sum(h.total_price) FILTER (WHERE h.status = 'CONFIRMED'), 0),
            coalesce(sum(h.slots) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator = 'GUEST'), 0),
            coalesce(sum(h.total_price) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator = 'GUEST'), 0),
            coalesce(sum(coalesce(h.refundable_amount, 0)) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator = 'GUEST'), 0),
            coalesce(sum(h.slots) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator IN ('PROVIDER', 'COMPENSATION')), 0),
            coalesce(sum(h.total_price) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator IN ('PROVIDER', 'COMPENSATION')), 0)
            """;

    private static final String FROM_WHERE = """
            FROM tour_holds h
            JOIN tour_departures d ON d.id = h.departure_id
            JOIN tours t ON t.id = d.tour_id
            WHERE h.status IN ('CONFIRMED', 'CANCELLED') AND d.start_date BETWEEN ? AND ?
            """;

    private final JdbcTemplate jdbc;

    public SalesReportQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Row> byOperator(UUID operatorId, LocalDate from, LocalDate to) {
        return jdbc.query("SELECT t.id, t.title, d.start_date, " + MEASURES + FROM_WHERE
                        + " AND t.operator_id = ? GROUP BY t.id, t.title, d.start_date ORDER BY d.start_date, t.title, t.id",
                (rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getLong(4),
                        rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8), rs.getLong(9), rs.getLong(10)),
                Date.valueOf(from), Date.valueOf(to), operatorId);
    }

    public Totals summary(LocalDate from, LocalDate to) {
        return jdbc.queryForObject("SELECT " + MEASURES + FROM_WHERE,
                (rs, i) -> new Totals(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                        rs.getLong(6), rs.getLong(7)),
                Date.valueOf(from), Date.valueOf(to));
    }
}
