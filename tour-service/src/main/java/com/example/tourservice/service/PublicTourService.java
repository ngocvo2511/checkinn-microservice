package com.example.tourservice.service;

import com.example.tourservice.config.TourProperties;
import com.example.tourservice.domain.Tour;
import com.example.tourservice.repository.TourRepository;
import com.example.tourservice.web.ApiException;
import com.example.tourservice.web.dto.PageResponse;
import com.example.tourservice.web.dto.TourDtos.PublicDeparture;
import com.example.tourservice.web.dto.TourDtos.PublicTour;
import com.example.tourservice.web.dto.TourDtos.TourDepartureListing;
import com.example.tourservice.web.dto.TourDtos.TourSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Public reads. A tour is visible only while it is active and approved; a departure is listed only while it can
 * still be booked (open, before the end of its cutoff day). Everything else is 404 for anonymous callers.
 */
@Service
@RequiredArgsConstructor
public class PublicTourService {

    private static final String BOOKABLE = "d.status = 'OPEN' AND d.cutoff_date >= ? AND d.start_date > ?";
    private static final String AVAILABLE_SLOTS = """
            d.capacity - d.sold - coalesce((SELECT sum(h.slots) FROM tour_holds h
                                            WHERE h.departure_id = d.id AND h.status = 'HELD' AND h.expires_at > ?), 0)""";

    private final JdbcTemplate jdbc;
    private final TourRepository tours;
    private final TourProperties properties;
    private final Clock clock;

    @Transactional(readOnly = true)
    public PageResponse<TourSummary> search(UUID destinationCityId, LocalDate from, LocalDate to, int page, int size) {
        if (destinationCityId == null) throw ApiException.invalid("destinationCityId", "destinationCityId is required");
        if (page < 0) throw ApiException.invalid("page", "page must not be negative");
        if (size < 1 || size > properties.searchPageMax()) throw ApiException.invalid("size", "size is out of range");
        if (from != null && to != null && to.isBefore(from)) throw ApiException.invalid("to", "to must not be before from");
        LocalDate today = today();
        String range = (from == null ? "" : " AND d.start_date >= ?") + (to == null ? "" : " AND d.start_date <= ?");
        List<Object> args = new ArrayList<>(List.of(Date.valueOf(today), Date.valueOf(today)));
        if (from != null) args.add(Date.valueOf(from));
        if (to != null) args.add(Date.valueOf(to));
        args.add(destinationCityId);
        String grouped = """
                SELECT t.id, t.title, p.display_name, t.destination_city_id, t.destination_city_name, t.duration_days,
                       t.image_urls, min(d.price) AS price_from,
                       (array_agg(d.start_date ORDER BY d.start_date))[1:3] AS next_dates
                FROM tours t
                JOIN tour_departures d ON d.tour_id = t.id AND %s%s
                LEFT JOIN operator_profiles p ON p.operator_id = t.operator_id
                WHERE t.status = 'APPROVED' AND t.active AND t.destination_city_id = ?
                GROUP BY t.id, p.display_name
                """.formatted(BOOKABLE, range);
        Long total = jdbc.queryForObject("SELECT count(*) FROM (" + grouped + ") x", Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<TourSummary> items = jdbc.query(grouped + " ORDER BY min(d.start_date), t.id LIMIT ? OFFSET ?", (rs, i) -> {
            List<String> images = Lists.split(rs.getString(7));
            java.sql.Array dates = rs.getArray(9);
            List<LocalDate> next = dates == null ? List.of()
                    : Arrays.stream((Object[]) dates.getArray()).map(d -> ((Date) d).toLocalDate()).toList();
            return new TourSummary(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, UUID.class),
                    rs.getString(5), rs.getInt(6), images.isEmpty() ? null : images.getFirst(), rs.getLong(8), "VND", next);
        }, pageArgs.toArray());
        return new PageResponse<>(items, page, size, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public PublicTour tour(UUID tourId) {
        Tour tour = tours.findById(tourId).filter(t -> t.getStatus() == com.example.tourservice.domain.TourStatus.APPROVED && t.isActive())
                .orElseThrow(ApiException::notFound);
        LocalDate today = today();
        Instant now = Instant.now(clock);
        List<PublicDeparture> departures = jdbc.query("""
                SELECT d.id, d.start_date, d.cutoff_date, d.price, d.capacity, d.min_group_size, d.sold, %s
                FROM tour_departures d
                WHERE d.tour_id = ? AND %s
                ORDER BY d.start_date
                """.formatted(AVAILABLE_SLOTS, BOOKABLE), (rs, i) -> new PublicDeparture(rs.getObject(1, UUID.class), rs.getDate(2).toLocalDate(),
                rs.getDate(3).toLocalDate(), rs.getLong(4), "VND", rs.getInt(5), Math.max(0, rs.getInt(8)), rs.getInt(6),
                rs.getInt(7) >= rs.getInt(6)), Timestamp.from(now), tourId, Date.valueOf(today), Date.valueOf(today));
        String operatorName = jdbc.query("SELECT display_name FROM operator_profiles WHERE operator_id = ?",
                (rs, i) -> rs.getString(1), tour.getOperatorId()).stream().findFirst().orElse(null);
        return new PublicTour(tour.getId(), tour.getTitle(), tour.getDescription(), operatorName, tour.getDestinationCityId(),
                tour.getDestinationCityName(), tour.getDurationDays(), Lists.split(tour.getIncludedItems()),
                Lists.split(tour.getExcludedItems()), Lists.splitIds(tour.getPlaceIds()), Lists.split(tour.getImageUrls()),
                tour.getPolicyCode(), departures);
    }

    /** Uses the same sellable rule as SlotInventoryService.quote, so a departure shown here can also be quoted. */
    @Transactional(readOnly = true)
    public TourDepartureListing departure(UUID departureId) {
        LocalDate today = today();
        return jdbc.query("""
                SELECT d.id, t.id, t.title, p.display_name, d.start_date, t.duration_days, d.price, t.image_urls, %s
                FROM tour_departures d
                JOIN tours t ON t.id = d.tour_id
                LEFT JOIN operator_profiles p ON p.operator_id = t.operator_id
                WHERE d.id = ? AND t.status = 'APPROVED' AND t.active AND %s
                """.formatted(AVAILABLE_SLOTS, BOOKABLE), (rs, i) -> new TourDepartureListing(rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate(),
                        rs.getInt(6), rs.getLong(7), "VND", Math.max(0, rs.getInt(9)), Lists.split(rs.getString(8))),
                Timestamp.from(Instant.now(clock)), departureId, Date.valueOf(today), Date.valueOf(today))
                .stream().findFirst().orElseThrow(ApiException::notFound);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(Instant.now(clock), properties.zone());
    }
}
