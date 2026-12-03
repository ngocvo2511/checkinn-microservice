package com.example.transportservice.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read side of seat inventory. A held seat whose hold expired counts as free even before the sweeper runs. */
@Repository
public class SeatQueries {

    public enum SeatState { HELD, SOLD }

    public record Counts(int held, int sold) {}

    private final JdbcTemplate jdbc;

    public SeatQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, SeatState> activeSeats(UUID departureId, Instant now) {
        Map<String, SeatState> seats = new HashMap<>();
        jdbc.query("""
                SELECT seat_code, state FROM seat_allocations
                WHERE departure_id = ? AND (state = 'SOLD' OR (state = 'HELD' AND expires_at > ?))
                """, rs -> {
            seats.put(rs.getString(1), SeatState.valueOf(rs.getString(2)));
        }, departureId, Timestamp.from(now));
        return seats;
    }

    public Counts counts(UUID departureId, Instant now) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE state = 'HELD' AND expires_at > ?),
                       count(*) FILTER (WHERE state = 'SOLD')
                FROM seat_allocations WHERE departure_id = ? AND state IN ('HELD','SOLD')
                """, (rs, i) -> new Counts(rs.getInt(1), rs.getInt(2)), Timestamp.from(now), departureId);
    }

    public Map<UUID, Integer> unavailable(Collection<UUID> departureIds, Instant now) {
        Map<UUID, Integer> result = new HashMap<>();
        if (departureIds.isEmpty()) return result;
        List<UUID> ids = List.copyOf(departureIds);
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT departure_id, count(*) FROM seat_allocations
                    WHERE departure_id = ANY (?) AND (state = 'SOLD' OR (state = 'HELD' AND expires_at > ?))
                    GROUP BY departure_id
                    """);
            ps.setArray(1, con.createArrayOf("uuid", ids.toArray()));
            ps.setTimestamp(2, Timestamp.from(now));
            return ps;
        }, rs -> {
            result.put(rs.getObject(1, UUID.class), rs.getInt(2));
        });
        return result;
    }
}
