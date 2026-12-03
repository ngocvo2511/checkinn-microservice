package com.example.tourservice.repository;

import com.example.tourservice.domain.TourDepartureStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * Read side of slot inventory. The held counter can still include holds that expired before the sweeper
 * ran, so reads count only unexpired holds.
 */
@Repository
public class SlotQueries {

    public record Counts(int capacity, int held, int sold, TourDepartureStatus status) {
        public int available() {
            return Math.max(0, capacity - held - sold);
        }
    }

    private final JdbcTemplate jdbc;

    public SlotQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Counts counts(UUID departureId, Instant now) {
        return jdbc.queryForObject("""
                SELECT d.capacity,
                       coalesce((SELECT sum(h.slots) FROM tour_holds h
                                 WHERE h.departure_id = d.id AND h.status = 'HELD' AND h.expires_at > ?), 0),
                       d.sold, d.status
                FROM tour_departures d WHERE d.id = ?
                """, (rs, i) -> new Counts(rs.getInt(1), rs.getInt(2), rs.getInt(3), TourDepartureStatus.valueOf(rs.getString(4))),
                Timestamp.from(now), departureId);
    }
}
