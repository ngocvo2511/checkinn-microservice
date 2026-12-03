package com.example.tourservice.service;

import com.example.tourservice.config.TourProperties;
import com.example.tourservice.messaging.LegEventOutbox;
import com.example.tourservice.security.Actor;
import com.example.tourservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tour slot holds, confirmations, cancellations and the minimum-group-size decision.
 *
 * <p>Capacity is a pair of counters on the departure row. Every change is a conditional UPDATE guarded by
 * {@code held + sold + n <= capacity}, backed by a CHECK constraint, so concurrent holds can never overbook.
 * Every write path locks the departure before its holds, so the paths cannot deadlock each other.
 */
@Service
@RequiredArgsConstructor
public class SlotInventoryService {

    public enum HoldOutcome { HELD, CONFLICT, NOT_SELLABLE, PRICE_CHANGED }

    public enum ConfirmOutcome { CONFIRMED, HOLD_EXPIRED, CONFLICT }

    public enum ReleaseOutcome { RELEASED, ALREADY_CONFIRMED }

    public enum CancelOutcome { CANCELLED, NOT_CANCELLABLE }

    public enum Initiator { GUEST, COMPENSATION }

    public record Quote(long unitPrice, long totalPrice, String currency, String policyCode, int policyVersion,
                        Instant expiresAt) {}

    public record HoldCommand(UUID orderLegId, UUID ownerUserId, UUID departureId, int slots, Quote quote) {}

    public record HoldResult(HoldOutcome outcome, UUID holdRef, Instant expiresAt, Quote currentQuote) {}

    public record CancelResult(CancelOutcome outcome, long refundable) {}

    public record Finalized(int guaranteed, int cancelled) {}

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

    private record Hold(UUID id, UUID departureId, UUID orderLegId, int slots, long totalPrice, String status,
                        Instant expiresAt, Long refundable, String policyCode, int policyVersion) {}

    private record LockedDeparture(UUID id, UUID operatorId, String status, LocalDate startDate, LocalDate cutoffDate,
                                   long price, int capacity, int minGroupSize, int sold, String policyCode,
                                   int policyVersion, boolean tourPublic) {}

    private final JdbcTemplate jdbc;
    private final TourProperties properties;
    private final LegEventOutbox outbox;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Optional<Quote> quote(UUID departureId, int slots) {
        validSlots(slots);
        Instant now = Instant.now(clock);
        return departure(departureId, "").filter(d -> sellable(d, today())).map(d -> currentQuote(d, slots, now));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public HoldResult hold(HoldCommand command) {
        if (command.orderLegId() == null || command.ownerUserId() == null || command.departureId() == null)
            throw new InvalidCommand("orderLegId, ownerUserId and departureId are required");
        if (command.quote() == null) throw new InvalidCommand("quote is required");
        validSlots(command.slots());
        Instant now = Instant.now(clock);
        Optional<LockedDeparture> found = departure(command.departureId(), " FOR UPDATE OF d");
        if (found.isEmpty() || !sellable(found.get(), today())) return new HoldResult(HoldOutcome.NOT_SELLABLE, null, null, null);
        LockedDeparture departure = found.get();
        Quote current = currentQuote(departure, command.slots(), now);
        if (!matches(command.quote(), current, now)) return new HoldResult(HoldOutcome.PRICE_CHANGED, null, null, current);

        reclaimExpired(departure.id(), now);
        int taken = jdbc.update("""
                UPDATE tour_departures SET held = held + ?, updated_at = ?
                WHERE id = ? AND held + sold + ? <= capacity
                """, command.slots(), Timestamp.from(now), departure.id(), command.slots());
        if (taken == 0) return new HoldResult(HoldOutcome.CONFLICT, null, null, null);
        UUID holdId = UUID.randomUUID();
        Instant expiresAt = now.plus(properties.holdTtl());
        jdbc.update("""
                INSERT INTO tour_holds (id, departure_id, order_leg_id, owner_user_id, slots, unit_price, total_price,
                                        policy_code, policy_version, status, expires_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'HELD', ?, ?, ?)
                """, holdId, departure.id(), command.orderLegId(), command.ownerUserId(), command.slots(), current.unitPrice(),
                current.totalPrice(), current.policyCode(), current.policyVersion(), Timestamp.from(expiresAt),
                Timestamp.from(now), Timestamp.from(now));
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
        LockedDeparture departure = departure(hold.departureId(), "").orElseThrow();
        // Publication state is deliberately not checked: the guest may already have paid for this hold, so
        // hiding the tour afterwards must not turn the confirm into a refund.
        boolean running = !"CANCELLED".equals(departure.status()) && departure.startDate().isAfter(today());
        boolean live = "HELD".equals(hold.status()) && hold.expiresAt().isAfter(now);
        if (live && running) {
            jdbc.update("UPDATE tour_departures SET held = held - ?, sold = sold + ?, updated_at = ? WHERE id = ?",
                    hold.slots(), hold.slots(), Timestamp.from(now), hold.departureId());
            markConfirmed(hold.id(), now);
            return ConfirmOutcome.CONFIRMED;
        }
        if ("HELD".equals(hold.status())) {
            jdbc.update("UPDATE tour_departures SET held = held - ?, updated_at = ? WHERE id = ?", hold.slots(), Timestamp.from(now), hold.departureId());
            setStatus(hold.id(), "EXPIRED", now);
        }
        if (!running) return ConfirmOutcome.CONFLICT;
        // A payment can complete after the hold expired; re-take the slots if they are still free.
        int retaken = jdbc.update("""
                UPDATE tour_departures SET sold = sold + ?, updated_at = ?
                WHERE id = ? AND held + sold + ? <= capacity
                """, hold.slots(), Timestamp.from(now), hold.departureId(), hold.slots());
        if (retaken == 0) return ConfirmOutcome.HOLD_EXPIRED;
        markConfirmed(hold.id(), now);
        return ConfirmOutcome.CONFIRMED;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ReleaseOutcome release(UUID holdRef) {
        Optional<Hold> found = lockDepartureThenHold(holdRef);
        if (found.isEmpty()) return ReleaseOutcome.RELEASED;
        Hold hold = found.get();
        Instant now = Instant.now(clock);
        switch (hold.status()) {
            case "HELD" -> {
                jdbc.update("UPDATE tour_departures SET held = held - ?, updated_at = ? WHERE id = ?", hold.slots(), Timestamp.from(now), hold.departureId());
                setStatus(hold.id(), "RELEASED", now);
            }
            case "EXPIRED" -> setStatus(hold.id(), "RELEASED", now);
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
        LockedDeparture departure = departure(hold.departureId(), "").orElseThrow();
        long refundable;
        if (initiator == Initiator.COMPENSATION) {
            refundable = hold.totalPrice();
        } else {
            LocalDate today = today();
            if (!departure.startDate().isAfter(today)) return new CancelResult(CancelOutcome.NOT_CANCELLABLE, 0);
            CancellationPolicy policy = CancellationPolicy.find(hold.policyCode(), hold.policyVersion())
                    .orElseThrow(() -> new IllegalStateException("Unknown captured cancellation policy"));
            refundable = policy.guestRefundable(hold.totalPrice(), departure.startDate(), today);
        }
        jdbc.update("UPDATE tour_departures SET sold = sold - ?, updated_at = ? WHERE id = ?", hold.slots(), Timestamp.from(now), hold.departureId());
        jdbc.update("""
                UPDATE tour_holds SET status = 'CANCELLED', cancelled_at = ?, cancel_initiator = ?, refundable_amount = ?, updated_at = ?
                WHERE id = ?
                """, Timestamp.from(now), initiator.name(), refundable, Timestamp.from(now), hold.id());
        return new CancelResult(CancelOutcome.CANCELLED, refundable);
    }

    /** Operator or admin cancellation before the start date; every confirmed leg is refunded in full. */
    @Transactional
    public void cancelDeparture(Actor actor, UUID departureId, String reason) {
        String text = Text.required(reason, "reason", 1000);
        LockedDeparture departure = departure(departureId, " FOR UPDATE OF d").orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(departure.operatorId());
        if ("CANCELLED".equals(departure.status())) return;
        if (!departure.startDate().isAfter(today()))
            throw ApiException.conflict("DEPARTURE_STARTED", "A departure that has already started cannot be cancelled");
        cancelLocked(departure.id(), "DEPARTURE_CANCELLED", text, Instant.now(clock));
    }

    /**
     * Decides every open departure whose cutoff day has passed: guaranteed when enough slots are sold, otherwise
     * cancelled with a full refund for each booking. SKIP LOCKED plus the status change keep it once-only.
     *
     * <p>A departure that still has an unexpired hold is decided on a later run: that hold may already be paid,
     * and its confirmation can lift the departure over the minimum. No hold can start after the cutoff day, so
     * the delay is at most one hold lifetime.
     */
    @Transactional
    public Finalized finalizeDue(int limit) {
        Instant now = Instant.now(clock);
        LocalDate today = today();
        List<LockedDeparture> due = jdbc.query(SELECT_DEPARTURE + """
                 WHERE d.status = 'OPEN' AND d.cutoff_date < ?
                   AND NOT EXISTS (SELECT 1 FROM tour_holds h
                                   WHERE h.departure_id = d.id AND h.status = 'HELD' AND h.expires_at > ?)
                 ORDER BY d.cutoff_date LIMIT ? FOR UPDATE OF d SKIP LOCKED
                """, DEPARTURE, Date.valueOf(today), Timestamp.from(now), limit);
        int guaranteed = 0, cancelled = 0;
        for (LockedDeparture departure : due) {
            if (departure.sold() >= departure.minGroupSize()) {
                jdbc.update("""
                        UPDATE tour_departures SET status = 'GUARANTEED', finalized_at = ?, updated_at = ?, version = version + 1
                        WHERE id = ? AND status = 'OPEN'
                        """, Timestamp.from(now), Timestamp.from(now), departure.id());
                guaranteed++;
            } else {
                cancelLocked(departure.id(), "MIN_GROUP_NOT_MET", "Không đủ số khách tối thiểu", now);
                cancelled++;
            }
        }
        return new Finalized(guaranteed, cancelled);
    }

    /** Returns slots of holds that expired without confirmation; lazy reclaim covers the gap between runs. */
    @Transactional
    public int sweepExpired(int limit) {
        Instant now = Instant.now(clock);
        List<UUID> departures = jdbc.queryForList("""
                SELECT d.id FROM tour_departures d
                WHERE EXISTS (SELECT 1 FROM tour_holds h WHERE h.departure_id = d.id AND h.status = 'HELD' AND h.expires_at <= ?)
                LIMIT ? FOR UPDATE OF d SKIP LOCKED
                """, UUID.class, Timestamp.from(now), limit);
        int reclaimed = 0;
        for (UUID departureId : departures) reclaimed += reclaimExpired(departureId, now);
        return reclaimed;
    }

    private void cancelLocked(UUID departureId, String reasonCode, String reasonText, Instant now) {
        jdbc.update("UPDATE tour_holds SET status = 'RELEASED', updated_at = ? WHERE departure_id = ? AND status IN ('HELD','EXPIRED')",
                Timestamp.from(now), departureId);
        List<Hold> confirmed = jdbc.query("""
                UPDATE tour_holds SET status = 'CANCELLED', cancelled_at = ?, cancel_initiator = 'PROVIDER',
                       refundable_amount = total_price, updated_at = ?
                WHERE departure_id = ? AND status = 'CONFIRMED'
                RETURNING""" + HOLD_COLUMNS, HOLD, Timestamp.from(now), Timestamp.from(now), departureId);
        jdbc.update("""
                UPDATE tour_departures SET status = 'CANCELLED', held = 0, sold = 0, cancel_reason = ?, cancelled_at = ?,
                       finalized_at = coalesce(finalized_at, ?), updated_at = ?, version = version + 1
                WHERE id = ?
                """, reasonText, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now), departureId);
        confirmed.forEach(hold -> outbox.enqueueCancelledByProvider(hold.orderLegId(), hold.id(), reasonCode, now));
    }

    /** The caller must already hold the departure row lock. */
    private int reclaimExpired(UUID departureId, Instant now) {
        Integer slots = jdbc.queryForObject("""
                WITH stale AS (
                    UPDATE tour_holds SET status = 'EXPIRED', updated_at = ?
                    WHERE departure_id = ? AND status = 'HELD' AND expires_at <= ?
                    RETURNING slots)
                SELECT coalesce(sum(slots), 0)::int FROM stale
                """, Integer.class, Timestamp.from(now), departureId, Timestamp.from(now));
        if (slots != null && slots > 0)
            jdbc.update("UPDATE tour_departures SET held = held - ?, updated_at = ? WHERE id = ?", slots, Timestamp.from(now), departureId);
        return slots == null ? 0 : slots;
    }

    private Optional<Hold> lockDepartureThenHold(UUID holdRef) {
        if (holdRef == null) throw new InvalidCommand("hold reference is required");
        List<UUID> departure = jdbc.queryForList("SELECT departure_id FROM tour_holds WHERE id = ?", UUID.class, holdRef);
        if (departure.isEmpty()) return Optional.empty();
        jdbc.queryForList("SELECT id FROM tour_departures WHERE id = ? FOR UPDATE", UUID.class, departure.getFirst());
        return jdbc.query("SELECT" + HOLD_COLUMNS + " FROM tour_holds WHERE id = ? FOR UPDATE", HOLD, holdRef).stream().findFirst();
    }

    private void markConfirmed(UUID holdId, Instant now) {
        jdbc.update("UPDATE tour_holds SET status = 'CONFIRMED', confirmed_at = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(now), Timestamp.from(now), holdId);
    }

    private void setStatus(UUID holdId, String status, Instant now) {
        jdbc.update("UPDATE tour_holds SET status = ?, updated_at = ? WHERE id = ?", status, Timestamp.from(now), holdId);
    }

    private Optional<LockedDeparture> departure(UUID departureId, String lock) {
        if (departureId == null) throw new InvalidCommand("departureId is required");
        return jdbc.query(SELECT_DEPARTURE + " WHERE d.id = ?" + lock, DEPARTURE, departureId).stream().findFirst();
    }

    /** Bookable until the end of the cutoff day; the cutoff job decides the departure the day after. */
    private static boolean sellable(LockedDeparture d, LocalDate today) {
        return d.tourPublic() && "OPEN".equals(d.status()) && !today.isAfter(d.cutoffDate()) && d.startDate().isAfter(today);
    }

    private void validSlots(int slots) {
        if (slots < 1 || slots > properties.maxSlotsPerHold()) throw new InvalidCommand("slots is out of range");
    }

    private LocalDate today() {
        return LocalDate.ofInstant(Instant.now(clock), properties.zone());
    }

    private Quote currentQuote(LockedDeparture departure, int slots, Instant now) {
        return new Quote(departure.price(), Math.multiplyExact(departure.price(), slots), "VND",
                departure.policyCode(), departure.policyVersion(), now.plus(properties.quoteTtl()));
    }

    private static boolean matches(Quote offered, Quote current, Instant now) {
        return offered.expiresAt() != null && offered.expiresAt().isAfter(now)
                && offered.unitPrice() == current.unitPrice() && offered.totalPrice() == current.totalPrice()
                && "VND".equals(offered.currency()) && current.policyCode().equals(offered.policyCode())
                && offered.policyVersion() == current.policyVersion();
    }

    private static final String SELECT_DEPARTURE = """
            SELECT d.id, d.operator_id, d.status, d.start_date, d.cutoff_date, d.price, d.capacity, d.min_group_size, d.sold,
                   t.policy_code, t.policy_version, (t.status = 'APPROVED' AND t.active) AS tour_public
            FROM tour_departures d JOIN tours t ON t.id = d.tour_id
            """;

    private static final RowMapper<LockedDeparture> DEPARTURE = (rs, i) -> new LockedDeparture(rs.getObject(1, UUID.class),
            rs.getObject(2, UUID.class), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getDate(5).toLocalDate(), rs.getLong(6),
            rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getString(10), rs.getInt(11), rs.getBoolean(12));

    private static final String HOLD_COLUMNS =
            " id, departure_id, order_leg_id, slots, total_price, status, expires_at, refundable_amount, policy_code, policy_version";

    private static final RowMapper<Hold> HOLD = (rs, i) -> new Hold(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
            rs.getObject(3, UUID.class), rs.getInt(4), rs.getLong(5), rs.getString(6), rs.getTimestamp(7).toInstant(),
            (Long) rs.getObject(8), rs.getString(9), rs.getInt(10));
}
