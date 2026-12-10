package com.example.transportservice.service;

import com.example.transportservice.config.TransportProperties;
import com.example.transportservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SalesReportService {

    static final long MAX_RANGE_DAYS = 366;

    public record Row(String listingId, String listingTitle, LocalDate serviceDate,
                      long confirmedUnits, long confirmedAmount,
                      long guestCancelledUnits, long guestCancelledAmount, long guestRefundedAmount,
                      long providerCancelledUnits, long providerCancelledAmount) {}

    public record OperatorSales(String operatorId, LocalDate from, LocalDate to, List<Row> rows) {}

    public record Summary(LocalDate from, LocalDate to, long confirmedUnits, long confirmedAmount,
                          long guestCancelledUnits, long guestCancelledAmount, long guestRefundedAmount,
                          long providerCancelledUnits, long providerCancelledAmount) {}

    // Provider and compensation cancellations are both provider-side facts; the revenue rule is applied by revenue-service.
    private static final String MEASURES = """
            COALESCE(SUM(h.seat_count) FILTER (WHERE h.status = 'CONFIRMED'), 0) AS confirmed_units,
            COALESCE(SUM(h.total_price) FILTER (WHERE h.status = 'CONFIRMED'), 0) AS confirmed_amount,
            COALESCE(SUM(h.seat_count) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator = 'GUEST'), 0) AS guest_units,
            COALESCE(SUM(h.total_price) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator = 'GUEST'), 0) AS guest_amount,
            COALESCE(SUM(COALESCE(h.refundable_amount, 0)) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator = 'GUEST'), 0) AS guest_refunded,
            COALESCE(SUM(h.seat_count) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator IN ('PROVIDER','COMPENSATION')), 0) AS provider_units,
            COALESCE(SUM(h.total_price) FILTER (WHERE h.status = 'CANCELLED' AND h.cancel_initiator IN ('PROVIDER','COMPENSATION')), 0) AS provider_amount
            """;

    private static final String SOURCE = """
            FROM seat_holds h
            JOIN departures d ON d.id = h.departure_id
            JOIN routes r ON r.id = d.route_id
            WHERE h.status IN ('CONFIRMED','CANCELLED')
              AND d.departure_at >= ? AND d.departure_at < ?
            """;

    private final JdbcTemplate jdbc;
    private final TransportProperties properties;

    public OperatorSales operatorSales(UUID operatorId, LocalDate from, LocalDate to) {
        Timestamp[] window = window(from, to);
        String zone = properties.zone().getId();
        List<Row> rows = jdbc.query("""
                SELECT r.id AS listing_id, r.origin_city_name, r.destination_city_name,
                       (d.departure_at AT TIME ZONE ?)::date AS service_date,
                """ + MEASURES + SOURCE + """
                  AND r.operator_id = ?
                GROUP BY 1, 2, 3, 4
                ORDER BY service_date, r.origin_city_name, r.destination_city_name, r.id
                """, (rs, i) -> new Row(rs.getString("listing_id"),
                rs.getString("origin_city_name") + " → " + rs.getString("destination_city_name"),
                rs.getObject("service_date", LocalDate.class),
                rs.getLong("confirmed_units"), rs.getLong("confirmed_amount"),
                rs.getLong("guest_units"), rs.getLong("guest_amount"), rs.getLong("guest_refunded"),
                rs.getLong("provider_units"), rs.getLong("provider_amount")),
                zone, window[0], window[1], operatorId);
        return new OperatorSales(operatorId.toString(), from, to, rows);
    }

    public Summary summary(LocalDate from, LocalDate to) {
        Timestamp[] window = window(from, to);
        return jdbc.queryForObject("SELECT " + MEASURES + SOURCE, (rs, i) -> new Summary(from, to,
                rs.getLong("confirmed_units"), rs.getLong("confirmed_amount"),
                rs.getLong("guest_units"), rs.getLong("guest_amount"), rs.getLong("guest_refunded"),
                rs.getLong("provider_units"), rs.getLong("provider_amount")), window[0], window[1]);
    }

    private Timestamp[] window(LocalDate from, LocalDate to) {
        if (from == null || to == null) throw ApiException.badRequest("from and to are required");
        if (from.isAfter(to)) throw ApiException.invalid("from", "from must not be after to");
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_RANGE_DAYS) throw ApiException.invalid("to", "The range must not exceed 366 days");
        return new Timestamp[]{Timestamp.from(from.atStartOfDay(properties.zone()).toInstant()),
                Timestamp.from(to.plusDays(1).atStartOfDay(properties.zone()).toInstant())};
    }
}
