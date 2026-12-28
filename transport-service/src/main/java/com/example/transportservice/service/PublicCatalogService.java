package com.example.transportservice.service;

import com.example.transportservice.config.TransportProperties;
import com.example.transportservice.domain.Departure;
import com.example.transportservice.layout.SeatLayout;
import com.example.transportservice.layout.SeatLayoutCatalog;
import com.example.transportservice.repository.DepartureRepository;
import com.example.transportservice.repository.SeatQueries;
import com.example.transportservice.web.ApiException;
import com.example.transportservice.web.dto.PageResponse;
import com.example.transportservice.web.dto.TransportDtos.DepartureSummary;
import com.example.transportservice.web.dto.TransportDtos.LayoutView;
import com.example.transportservice.web.dto.TransportDtos.SeatMapView;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Public reads: only scheduled departures still on sale, on active approved routes, exist for anonymous callers. */
@Service
@RequiredArgsConstructor
public class PublicCatalogService {

    private static final String PUBLIC_FROM = """
            FROM departures d
            JOIN routes r ON r.id = d.route_id
            LEFT JOIN operator_profiles p ON p.operator_id = r.operator_id
            WHERE d.status = 'SCHEDULED' AND d.departure_at > ? AND r.status = 'APPROVED' AND r.active
            """;
    private static final String COLUMNS = """
            SELECT d.id, d.route_id, p.display_name, r.origin_city_id, r.origin_city_name, r.destination_city_id,
                   r.destination_city_name, d.departure_at, d.arrival_at, d.seat_price, d.layout_code, d.seat_capacity,
                   d.policy_code
            """;

    private final JdbcTemplate jdbc;
    private final DepartureRepository departures;
    private final SeatQueries seats;
    private final SeatLayoutCatalog layouts;
    private final TransportProperties properties;
    private final Clock clock;

    @Transactional(readOnly = true)
    public PageResponse<DepartureSummary> search(UUID originCityId, UUID destinationCityId, LocalDate date, int page, int size) {
        if (originCityId == null) throw ApiException.invalid("originCityId", "originCityId is required");
        if (destinationCityId == null) throw ApiException.invalid("destinationCityId", "destinationCityId is required");
        if (date == null) throw ApiException.invalid("date", "date is required");
        if (page < 0) throw ApiException.invalid("page", "page must not be negative");
        if (size < 1 || size > properties.searchPageMax()) throw ApiException.invalid("size", "size is out of range");
        Instant now = Instant.now(clock);
        Instant dayStart = date.atStartOfDay(properties.zone()).toInstant();
        Instant dayEnd = date.plusDays(1).atStartOfDay(properties.zone()).toInstant();
        String filter = " AND r.origin_city_id = ? AND r.destination_city_id = ? AND d.departure_at >= ? AND d.departure_at < ?";
        Object[] args = {onSaleAfter(now), originCityId, destinationCityId, Timestamp.from(dayStart), Timestamp.from(dayEnd)};
        Long total = jdbc.queryForObject("SELECT count(*) " + PUBLIC_FROM + filter, Long.class, args);
        List<Object> pageArgs = new ArrayList<>(List.of(args));
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<Row> rows = jdbc.query(COLUMNS + PUBLIC_FROM + filter + " ORDER BY d.departure_at, d.id LIMIT ? OFFSET ?",
                ROW, pageArgs.toArray());
        var unavailable = seats.unavailable(rows.stream().map(Row::id).toList(), now);
        var items = rows.stream().map(row -> row.summary(layouts.require(row.layoutCode()),
                Math.max(0, row.capacity() - unavailable.getOrDefault(row.id(), 0)))).toList();
        return new PageResponse<>(items, page, size, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public DepartureSummary departure(UUID departureId) {
        Row row = publicRow(departureId);
        int taken = seats.unavailable(List.of(departureId), Instant.now(clock)).getOrDefault(departureId, 0);
        return row.summary(layouts.require(row.layoutCode()), Math.max(0, row.capacity() - taken));
    }

    @Transactional(readOnly = true)
    public SeatMapView seatMap(UUID departureId) {
        publicRow(departureId);
        Departure departure = departures.findById(departureId).orElseThrow(ApiException::notFound);
        return SeatMaps.of(departure, layouts.require(departure.getLayoutCode()),
                seats.activeSeats(departureId, Instant.now(clock)), true);
    }

    public List<LayoutView> layouts() {
        return layouts.all().stream().map(SeatMaps::layout).toList();
    }

    private Timestamp onSaleAfter(Instant now) {
        return Timestamp.from(now.plus(properties.salesCutoff()));
    }

    private Row publicRow(UUID departureId) {
        List<Row> rows = jdbc.query(COLUMNS + PUBLIC_FROM + " AND d.id = ?", ROW, onSaleAfter(Instant.now(clock)), departureId);
        if (rows.isEmpty()) throw ApiException.notFound();
        return rows.getFirst();
    }

    private record Row(UUID id, UUID routeId, String operatorName, UUID originCityId, String originCityName,
                       UUID destinationCityId, String destinationCityName, Instant departureAt, Instant arrivalAt,
                       long seatPrice, String layoutCode, int capacity, String policyCode) {
        DepartureSummary summary(SeatLayout layout, int available) {
            return new DepartureSummary(id, routeId, operatorName, originCityId, originCityName, destinationCityId,
                    destinationCityName, departureAt, arrivalAt, seatPrice, "VND", layoutCode, layout.name(), capacity,
                    available, policyCode);
        }
    }

    private static final RowMapper<Row> ROW = (rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
            rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5), rs.getObject(6, UUID.class), rs.getString(7),
            rs.getTimestamp(8).toInstant(), rs.getTimestamp(9).toInstant(), rs.getLong(10), rs.getString(11),
            rs.getInt(12), rs.getString(13));
}
