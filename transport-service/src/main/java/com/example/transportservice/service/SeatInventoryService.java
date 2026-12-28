package com.example.transportservice.service;

import com.example.transportservice.config.TransportProperties;
import com.example.transportservice.domain.DepartureStatus;
import com.example.transportservice.layout.SeatLayout;
import com.example.transportservice.layout.SeatLayoutCatalog;
import com.example.transportservice.messaging.LegEventOutbox;
import com.example.transportservice.security.Actor;
import com.example.transportservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Seat holds, confirmations and cancellations. All-or-nothing behavior and "never sold twice" rest on the
 * partial unique index over active allocations: inserts use ON CONFLICT DO NOTHING, and a short insert count
 * means another leg owns a seat, so this hold undoes its own rows in the same transaction.
 *
 * <p>Every write path locks in one order, departure, then seat_holds, then seat_allocations, so concurrent
 * holds, confirmations, releases, sweeps and departure cancellations cannot deadlock each other.
 */
@Service
@RequiredArgsConstructor
public class SeatInventoryService {

    public enum HoldOutcome { HELD, CONFLICT, NOT_SELLABLE, PRICE_CHANGED }

    public enum ConfirmOutcome { CONFIRMED, HOLD_EXPIRED, CONFLICT }

    public enum ReleaseOutcome { RELEASED, ALREADY_CONFIRMED }

    public enum CancelOutcome { CANCELLED, NOT_CANCELLABLE }

    public enum Initiator { GUEST, COMPENSATION }

    public record Quote(long unitPrice, long totalPrice, String currency, String policyCode, int policyVersion,
                        Instant expiresAt) {}

    public record HoldCommand(UUID orderLegId, UUID ownerUserId, UUID departureId, List<String> seatCodes, Quote quote) {}

    public record HoldResult(HoldOutcome outcome, UUID holdRef, Instant expiresAt, Quote currentQuote) {}

    public record CancelResult(CancelOutcome outcome, long refundable) {}

    public static final class InvalidCommand extends RuntimeException {
        public InvalidCommand(String message) {
            super(message);
        }
    }

    public static final class UnknownHold extends RuntimeException {
        public UnknownHold() {
            super("Unknown hold reference");
        }
    }

    private record Hold(UUID id, UUID departureId, UUID orderLegId, List<String> seats, long totalPrice, String status,
                        Instant expiresAt, Long refundable) {}

    private record SellableDeparture(UUID id, String status, Instant departureAt, long seatPrice, String layoutCode,
                                     String policyCode, int policyVersion, boolean routePublic) {}

    private final JdbcTemplate jdbc;
    private final SeatLayoutCatalog layouts;
    private final TransportProperties properties;
    private final LegEventOutbox outbox;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Optional<Quote> quote(UUID departureId, List<String> seatCodes) {
        Instant now = Instant.now(clock);
        Optional<SellableDeparture> departure = sellable(departureId, now, false);
        if (departure.isEmpty()) return Optional.empty();
        List<String> seats = seats(seatCodes, layouts.require(departure.get().layoutCode()));
        return Optional.of(currentQuote(departure.get(), seats.size(), now));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public HoldResult hold(HoldCommand command) {
        if (command.orderLegId() == null || command.ownerUserId() == null || command.departureId() == null)
            throw new InvalidCommand("orderLegId, ownerUserId and departureId are required");
        if (command.quote() == null) throw new InvalidCommand("quote is required");
        Instant now = Instant.now(clock);
        // FOR SHARE lets holds on one departure run in parallel while blocking a concurrent departure cancellation.
        Optional<SellableDeparture> found = sellable(command.departureId(), now, true);
        if (found.isEmpty()) return new HoldResult(HoldOutcome.NOT_SELLABLE, null, null, null);
        SellableDeparture departure = found.get();
        List<String> seats = seats(command.seatCodes(), layouts.require(departure.layoutCode()));
        Quote current = currentQuote(departure, seats.size(), now);
        if (!matches(command.quote(), current, now)) return new HoldResult(HoldOutcome.PRICE_CHANGED, null, null, current);

        expireStaleHolds(departure.id(), seats, now);
        UUID holdId = UUID.randomUUID();
        Instant expiresAt = now.plus(properties.holdTtl());
        jdbc.update("""
                INSERT INTO seat_holds (id, departure_id, order_leg_id, owner_user_id, seat_codes, seat_count, unit_price,
                                        total_price, policy_code, policy_version, status, expires_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'HELD', ?, ?, ?)
                """, holdId, departure.id(), command.orderLegId(), command.ownerUserId(), String.join(",", seats), seats.size(),
                current.unitPrice(), current.totalPrice(), current.policyCode(), current.policyVersion(),
                Timestamp.from(expiresAt), Timestamp.from(now), Timestamp.from(now));
        int inserted = insertAllocations(departure.id(), seats, holdId, "HELD", expiresAt).size();
        if (inserted < seats.size()) {
            jdbc.update("DELETE FROM seat_allocations WHERE hold_id = ?", holdId);
            jdbc.update("DELETE FROM seat_holds WHERE id = ?", holdId);
            return new HoldResult(HoldOutcome.CONFLICT, null, null, null);
        }
        return new HoldResult(HoldOutcome.HELD, holdId, expiresAt, current);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ConfirmOutcome confirm(UUID holdRef) {
        Hold hold = lockDepartureThenHold(holdRef).orElseThrow(UnknownHold::new);
        switch (hold.status()) {
            case "CONFIRMED":
                return ConfirmOutcome.CONFIRMED;
            case "RELEASED", "CANCELLED":
                return ConfirmOutcome.CONFLICT;
            default:
                break;
        }
        Instant now = Instant.now(clock);
        // Publication state is deliberately not checked: the guest may already have paid for this hold, so
        // hiding the route afterwards must not turn the confirm into a refund.
        if (!departureStillRuns(hold.departureId(), now)) {
            free(hold.id());
            setStatus(hold.id(), "EXPIRED", now);
            return ConfirmOutcome.CONFLICT;
        }
        // Free this hold's own rows first, then re-take every seat as SOLD. If the hold had expired and another
        // leg took a seat meanwhile, the insert comes up short and the seats this hold still owned stay free.
        free(hold.id());
        List<Long> sold = insertAllocations(hold.departureId(), hold.seats(), hold.id(), "SOLD", null);
        if (sold.size() < hold.seats().size()) {
            deleteAllocations(sold);
            setStatus(hold.id(), "EXPIRED", now);
            return ConfirmOutcome.HOLD_EXPIRED;
        }
        jdbc.update("UPDATE seat_holds SET status = 'CONFIRMED', confirmed_at = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(now), Timestamp.from(now), hold.id());
        return ConfirmOutcome.CONFIRMED;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ReleaseOutcome release(UUID holdRef) {
        Optional<Hold> found = lockDepartureThenHold(holdRef);
        if (found.isEmpty()) return ReleaseOutcome.RELEASED;
        Hold hold = found.get();
        switch (hold.status()) {
            case "HELD", "EXPIRED" -> {
                free(hold.id());
                setStatus(hold.id(), "RELEASED", Instant.now(clock));
            }
            case "CONFIRMED", "CANCELLED" -> {
                return ReleaseOutcome.ALREADY_CONFIRMED;
            }
            default -> { }
        }
        return ReleaseOutcome.RELEASED;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public CancelResult cancel(UUID legRef, Initiator initiator) {
        if (initiator == null) throw new InvalidCommand("initiator is required");
        Hold hold = lockDepartureThenHold(legRef).orElseThrow(UnknownHold::new);
        if ("CANCELLED".equals(hold.status())) return new CancelResult(CancelOutcome.CANCELLED, hold.refundable() == null ? 0 : hold.refundable());
        if (!"CONFIRMED".equals(hold.status())) return new CancelResult(CancelOutcome.NOT_CANCELLABLE, 0);
        Instant now = Instant.now(clock);
        Instant departureAt = jdbc.queryForObject("SELECT departure_at FROM departures WHERE id = ?",
                (rs, i) -> rs.getTimestamp(1).toInstant(), hold.departureId());
        long refundable;
        if (initiator == Initiator.COMPENSATION) {
            refundable = hold.totalPrice();
        } else {
            if (!departureAt.isAfter(now)) return new CancelResult(CancelOutcome.NOT_CANCELLABLE, 0);
            CancellationPolicy policy = policyOf(hold.id());
            refundable = policy.guestRefundable(hold.totalPrice(), departureAt, now);
        }
        free(hold.id());
        jdbc.update("""
                UPDATE seat_holds SET status = 'CANCELLED', cancelled_at = ?, cancel_initiator = ?, refundable_amount = ?, updated_at = ?
                WHERE id = ?
                """, Timestamp.from(now), initiator.name(), refundable, Timestamp.from(now), hold.id());
        return new CancelResult(CancelOutcome.CANCELLED, refundable);
    }

    /** Operator or admin cancellation: releases open holds and refunds every confirmed leg in full. */
    @Transactional
    public void cancelDeparture(Actor actor, UUID departureId, String reason) {
        String text = Text.required(reason, "reason", 1000);
        record Locked(UUID operatorId, String status, Instant departureAt) {}
        Locked departure = jdbc.query("SELECT operator_id, status, departure_at FROM departures WHERE id = ? FOR UPDATE",
                (rs, i) -> new Locked(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant()), departureId)
                .stream().findFirst().orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(departure.operatorId());
        Instant now = Instant.now(clock);
        if (DepartureStatus.CANCELLED.name().equals(departure.status())) return;
        if (!departure.departureAt().isAfter(now))
            throw ApiException.conflict("DEPARTURE_STARTED", "A departure that has already left cannot be cancelled");
        jdbc.update("""
                UPDATE departures SET status = 'CANCELLED', cancel_reason = ?, cancelled_at = ?, updated_at = ?, version = version + 1
                WHERE id = ?
                """, text, Timestamp.from(now), Timestamp.from(now), departureId);

        jdbc.update("UPDATE seat_holds SET status = 'RELEASED', updated_at = ? WHERE departure_id = ? AND status IN ('HELD','EXPIRED')",
                Timestamp.from(now), departureId);
        List<Hold> confirmed = jdbc.query("""
                UPDATE seat_holds SET status = 'CANCELLED', cancelled_at = ?, cancel_initiator = 'PROVIDER',
                       refundable_amount = total_price, updated_at = ?
                WHERE departure_id = ? AND status = 'CONFIRMED'
                RETURNING id, departure_id, order_leg_id, seat_codes, total_price, status, expires_at, refundable_amount
                """, HOLD, Timestamp.from(now), Timestamp.from(now), departureId);
        jdbc.update("UPDATE seat_allocations SET state = 'FREED', expires_at = NULL WHERE departure_id = ? AND state IN ('HELD','SOLD')", departureId);
        confirmed.forEach(hold -> outbox.enqueueCancelledByProvider(hold.orderLegId(), hold.id(), "DEPARTURE_CANCELLED", now));
    }

    /** Frees seats of holds that expired without confirmation; lazy expiry covers the gap between runs. */
    @Transactional
    public int sweepExpired(int limit) {
        Instant now = Instant.now(clock);
        List<UUID> expired = jdbc.queryForList("""
                UPDATE seat_holds SET status = 'EXPIRED', updated_at = ?
                WHERE id IN (SELECT id FROM seat_holds WHERE status = 'HELD' AND expires_at <= ?
                             ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING id
                """, UUID.class, Timestamp.from(now), Timestamp.from(now), limit);
        if (!expired.isEmpty()) {
            jdbc.update(con -> {
                var ps = con.prepareStatement("UPDATE seat_allocations SET state = 'FREED', expires_at = NULL WHERE hold_id = ANY (?) AND state = 'HELD'");
                ps.setArray(1, con.createArrayOf("uuid", expired.toArray()));
                return ps;
            });
        }
        return expired.size();
    }

    private void expireStaleHolds(UUID departureId, List<String> seats, Instant now) {
        List<UUID> stale = jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT DISTINCT hold_id FROM seat_allocations
                    WHERE departure_id = ? AND seat_code = ANY (?) AND state = 'HELD' AND expires_at <= ?
                    """);
            ps.setObject(1, departureId);
            ps.setArray(2, con.createArrayOf("varchar", seats.toArray()));
            ps.setTimestamp(3, Timestamp.from(now));
            return ps;
        }, (rs, i) -> rs.getObject(1, UUID.class));
        if (stale.isEmpty()) return;
        updateByIds("SELECT id FROM seat_holds WHERE id = ANY (?) ORDER BY id FOR UPDATE", stale);
        updateByIds("UPDATE seat_allocations SET state = 'FREED', expires_at = NULL WHERE hold_id = ANY (?) AND state = 'HELD'", stale);
        updateByIds("UPDATE seat_holds SET status = 'EXPIRED' WHERE id = ANY (?) AND status = 'HELD'", stale);
    }

    private void updateByIds(String sql, List<UUID> ids) {
        jdbc.execute(sql, (java.sql.PreparedStatement ps) -> {
            ps.setArray(1, ps.getConnection().createArrayOf("uuid", ids.toArray()));
            return ps.execute();
        });
    }

    private List<Long> insertAllocations(UUID departureId, List<String> seats, UUID holdId, String state, Instant expiresAt) {
        return jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO seat_allocations (departure_id, seat_code, hold_id, state, expires_at)
                    SELECT ?, seat, ?, ?, ? FROM unnest(?::varchar[]) AS seat
                    ON CONFLICT (departure_id, seat_code) WHERE state IN ('HELD','SOLD') DO NOTHING
                    RETURNING id
                    """);
            ps.setObject(1, departureId);
            ps.setObject(2, holdId);
            ps.setString(3, state);
            ps.setTimestamp(4, expiresAt == null ? null : Timestamp.from(expiresAt));
            ps.setArray(5, con.createArrayOf("varchar", seats.toArray()));
            return ps;
        }, (rs, i) -> rs.getLong(1));
    }

    private void deleteAllocations(List<Long> ids) {
        if (ids.isEmpty()) return;
        jdbc.update(con -> {
            var ps = con.prepareStatement("DELETE FROM seat_allocations WHERE id = ANY (?)");
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray()));
            return ps;
        });
    }

    private void free(UUID holdId) {
        jdbc.update("UPDATE seat_allocations SET state = 'FREED', expires_at = NULL WHERE hold_id = ? AND state IN ('HELD','SOLD')", holdId);
    }

    private void setStatus(UUID holdId, String status, Instant now) {
        jdbc.update("UPDATE seat_holds SET status = ?, updated_at = ? WHERE id = ?", status, Timestamp.from(now), holdId);
    }

    private Optional<Hold> lockDepartureThenHold(UUID holdRef) {
        if (holdRef == null) throw new InvalidCommand("hold reference is required");
        List<UUID> departure = jdbc.queryForList("SELECT departure_id FROM seat_holds WHERE id = ?", UUID.class, holdRef);
        if (departure.isEmpty()) return Optional.empty();
        jdbc.queryForList("SELECT id FROM departures WHERE id = ? FOR SHARE", UUID.class, departure.getFirst());
        return jdbc.query("""
                SELECT id, departure_id, order_leg_id, seat_codes, total_price, status, expires_at, refundable_amount
                FROM seat_holds WHERE id = ? FOR UPDATE
                """, HOLD, holdRef).stream().findFirst();
    }

    private CancellationPolicy policyOf(UUID holdId) {
        return jdbc.queryForObject("SELECT policy_code, policy_version FROM seat_holds WHERE id = ?",
                (rs, i) -> CancellationPolicy.find(rs.getString(1), rs.getInt(2))
                        .orElseThrow(() -> new IllegalStateException("Unknown captured cancellation policy")), holdId);
    }

    /**
     * Compares with the departure time, not the sales cutoff: a seat held in time can still be paid for.
     * The caller must already hold the departure lock taken by {@link #lockDepartureThenHold}.
     */
    private boolean departureStillRuns(UUID departureId, Instant now) {
        return jdbc.query("SELECT status, departure_at FROM departures WHERE id = ?",
                (rs, i) -> "SCHEDULED".equals(rs.getString(1)) && rs.getTimestamp(2).toInstant().isAfter(now), departureId)
                .stream().findFirst().orElse(false);
    }

    private Optional<SellableDeparture> sellable(UUID departureId, Instant now, boolean lock) {
        if (departureId == null) throw new InvalidCommand("departureId is required");
        List<SellableDeparture> rows = jdbc.query("""
                SELECT d.id, d.status, d.departure_at, d.seat_price, d.layout_code, d.policy_code, d.policy_version,
                       (r.status = 'APPROVED' AND r.active) AS route_public
                FROM departures d JOIN routes r ON r.id = d.route_id
                WHERE d.id = ?""" + (lock ? " FOR SHARE OF d" : ""),
                (rs, i) -> new SellableDeparture(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(),
                        rs.getLong(4), rs.getString(5), rs.getString(6), rs.getInt(7), rs.getBoolean(8)), departureId);
        return rows.stream().findFirst()
                .filter(d -> "SCHEDULED".equals(d.status()) && d.departureAt().isAfter(now.plus(properties.salesCutoff())) && d.routePublic());
    }

    private List<String> seats(List<String> requested, SeatLayout layout) {
        if (requested == null || requested.isEmpty()) throw new InvalidCommand("At least one seat is required");
        if (requested.size() > properties.maxSeatsPerHold()) throw new InvalidCommand("Too many seats in one hold");
        LinkedHashSet<String> unique = new LinkedHashSet<>(requested);
        if (unique.size() != requested.size()) throw new InvalidCommand("Duplicate seat codes");
        for (String seat : unique) if (!layout.hasSeat(seat)) throw new InvalidCommand("Unknown seat " + seat);
        return List.copyOf(unique);
    }

    private Quote currentQuote(SellableDeparture departure, int seatCount, Instant now) {
        return new Quote(departure.seatPrice(), Math.multiplyExact(departure.seatPrice(), seatCount), "VND",
                departure.policyCode(), departure.policyVersion(), now.plus(properties.quoteTtl()));
    }

    private static boolean matches(Quote offered, Quote current, Instant now) {
        return offered.expiresAt() != null && offered.expiresAt().isAfter(now)
                && offered.unitPrice() == current.unitPrice() && offered.totalPrice() == current.totalPrice()
                && "VND".equals(offered.currency()) && current.policyCode().equals(offered.policyCode())
                && offered.policyVersion() == current.policyVersion();
    }

    private static final RowMapper<Hold> HOLD = (rs, i) -> new Hold(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
            rs.getObject(3, UUID.class), Arrays.asList(rs.getString(4).split(",")), rs.getLong(5), rs.getString(6),
            rs.getTimestamp(7).toInstant(), (Long) rs.getObject(8));
}
