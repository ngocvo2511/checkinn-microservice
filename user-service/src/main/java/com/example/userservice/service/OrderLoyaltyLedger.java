package com.example.userservice.service;

import static com.example.userservice.dto.order.OrderLoyaltyErrorCode.*;

import com.example.userservice.dto.order.*;
import com.example.userservice.exception.OrderLoyaltyException;
import com.example.userservice.model.*;
import com.example.userservice.repository.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Order-service loyalty commands. Each mutation runs in one transaction that takes the correlation lock, then the
 * account lock (the booking order), and writes its receipt under "order:" + commandId. Rates are read by the caller
 * before the transaction starts.
 */
@Service
@RequiredArgsConstructor
public class OrderLoyaltyLedger {
    static final String ORDER_USE = "ORDER_USE";
    static final String ORDER_RETURN_ENTRY = "ORDER_RETURN";
    static final String ORDER_EARN_ENTRY = "ORDER_EARN";
    static final String ORDER_HELD_INDEX = "points_reservations_order_held";
    private static final BigDecimal MAX_DISCOUNT_SHARE = new BigDecimal("0.5");
    private static final List<String> BOOKING_COMMAND_TYPES = List.of("EARN", "USE", "CANCEL");

    private final LoyaltyPointsRepository accounts;
    private final PointsTransactionRepository ledger;
    private final LoyaltyCommandRepository commands;
    private final PointsReservationRepository reservations;
    private final LoyaltyCommandLock lock;

    public record Result<T>(T body, boolean replayed) {}

    /** True when the command is a replay or will be refused as a second command, so no rate needs to be read. */
    @Transactional(readOnly = true)
    public boolean isDecided(UUID commandId, UUID correlation, OrderLoyaltyCommandType type) {
        return commands.existsById(key(commandId)) || commands.findByBookingIdAndCommandType(correlation, type.name()).isPresent();
    }

    @Transactional(readOnly = true)
    public OrderPointsReservationResponse get(UUID reservationId) {
        return response(orderReservation(reservationId));
    }

    @Transactional
    public Result<OrderPointsReservationResponse> reserve(OrderPointsReserveRequest request, BigDecimal redemptionRate) {
        lock.acquire(request.reservationId(), request.userId());
        Instant deadline = request.holdExpiresAt().truncatedTo(ChronoUnit.MILLIS);
        var replay = commands.findById(key(request.commandId()));
        if (replay.isPresent()) {
            requireSameInput(replay.get(), OrderLoyaltyCommandType.ORDER_RESERVE, request.reservationId(), request.orderId(),
                    request.userId(), request.pointsToUse(), BigDecimal.valueOf(request.orderAmount()));
            var held = orderReservation(request.reservationId());
            if (!deadline.equals(held.getHoldExpiresAt())) throw idempotencyConflict();
            return new Result<>(response(held), true);
        }
        requireNoOtherCommand(request.reservationId(), OrderLoyaltyCommandType.ORDER_RESERVE);
        if (reservations.existsById(request.reservationId())
                || commands.existsByBookingIdAndCommandTypeIn(request.reservationId(), BOOKING_COMMAND_TYPES)) {
            throw idempotencyConflict();
        }
        if (!deadline.isAfter(Instant.now())) throw new OrderLoyaltyException(HOLD_DEADLINE_PASSED, "Hold deadline has passed");
        if (reservations.existsByOrderIdAndState(request.orderId(), PointsReservationState.COMMITTED)) {
            throw new OrderLoyaltyException(ORDER_POINTS_ALREADY_COMMITTED, "Order already paid with points");
        }
        if (reservations.existsByOrderIdAndState(request.orderId(), PointsReservationState.HELD)) throw orderAlreadyHeld();
        if (redemptionRate == null || redemptionRate.signum() <= 0) {
            throw new OrderLoyaltyException(DEPENDENCY_UNAVAILABLE, "Points conversion rate unavailable");
        }
        requireUnambiguousAccount(request.userId());
        BigDecimal orderAmount = BigDecimal.valueOf(request.orderAmount());
        long points = orderAmount.multiply(MAX_DISCOUNT_SHARE).divide(redemptionRate, 0, RoundingMode.DOWN)
                .min(BigDecimal.valueOf(request.pointsToUse())).longValueExact();
        if (points <= 0) throw new OrderLoyaltyException(INVALID_REQUEST, "Order amount too small to redeem points");
        if (points > spendable(account(request.userId()))) {
            throw new OrderLoyaltyException(INSUFFICIENT_POINTS, "Insufficient points");
        }
        BigDecimal discount = redemptionRate.multiply(BigDecimal.valueOf(points)).setScale(0, RoundingMode.DOWN);
        var held = PointsReservation.builder().bookingId(request.reservationId()).userId(request.userId())
                .correlationType(ReservationCorrelation.ORDER).orderId(request.orderId())
                .requestedPoints(request.pointsToUse()).totalAmount(orderAmount).points(points).discountAmount(discount)
                .redemptionRate(redemptionRate).state(PointsReservationState.HELD).holdExpiresAt(deadline)
                .nextCheckAt(deadline).returnedPoints(0L).build();
        try {
            reservations.saveAndFlush(held);
        } catch (DataIntegrityViolationException violation) {
            if (isOrderHeldViolation(violation)) throw orderAlreadyHeld();
            throw violation;
        }
        receipt(request.commandId(), OrderLoyaltyCommandType.ORDER_RESERVE, request.reservationId(), request.orderId(),
                request.userId(), request.pointsToUse(), orderAmount, points, discount);
        return new Result<>(response(held), false);
    }

    /** Allowed after holdExpiresAt: a payment accepted at the deadline must still be honoured. */
    @Transactional
    public Result<OrderPointsReservationResponse> commit(UUID reservationId, OrderPointsCommitRequest request) {
        lock.acquire(reservationId, request.userId());
        var replay = commands.findById(key(request.commandId()));
        if (replay.isPresent()) {
            requireSameInput(replay.get(), OrderLoyaltyCommandType.ORDER_COMMIT, reservationId, request.orderId(),
                    request.userId(), request.points(), BigDecimal.valueOf(request.discountAmount()));
            return new Result<>(response(orderReservation(reservationId)), true);
        }
        var held = orderReservation(reservationId);
        requireNoOtherCommand(reservationId, OrderLoyaltyCommandType.ORDER_COMMIT);
        requireOwner(held, request.userId(), request.orderId());
        if (!request.points().equals(held.getPoints())
                || BigDecimal.valueOf(request.discountAmount()).compareTo(held.getDiscountAmount()) != 0) {
            throw new OrderLoyaltyException(RESERVATION_MISMATCH, "Points or discount differ from the reservation");
        }
        if (held.getState() == PointsReservationState.CANCELLED) {
            throw new OrderLoyaltyException(RESERVATION_RELEASED, "Reservation was released");
        }
        if (held.getState() != PointsReservationState.HELD) throw idempotencyConflict();
        var account = account(request.userId());
        account.setUsedPoints(Math.addExact(account.getUsedPoints(), held.getPoints()));
        saveAccount(account);
        held.setState(PointsReservationState.COMMITTED);
        reservations.save(held);
        append(request.userId(), request.orderId(), ORDER_USE, held.getPoints(), "Used points for order");
        receipt(request.commandId(), OrderLoyaltyCommandType.ORDER_COMMIT, reservationId, request.orderId(), request.userId(),
                request.points(), BigDecimal.valueOf(request.discountAmount()), held.getPoints(), held.getDiscountAmount());
        return new Result<>(response(held), false);
    }

    @Transactional
    public Result<OrderPointsReservationResponse> release(UUID reservationId, OrderPointsReleaseRequest request) {
        lock.acquire(reservationId, request.userId());
        var replay = commands.findById(key(request.commandId()));
        if (replay.isPresent()) {
            requireSameInput(replay.get(), OrderLoyaltyCommandType.ORDER_RELEASE, reservationId, request.orderId(),
                    request.userId(), null, null);
            return new Result<>(response(orderReservation(reservationId)), true);
        }
        var held = orderReservation(reservationId);
        requireNoOtherCommand(reservationId, OrderLoyaltyCommandType.ORDER_RELEASE);
        requireOwner(held, request.userId(), request.orderId());
        if (held.getState() == PointsReservationState.COMMITTED) {
            throw new OrderLoyaltyException(RESERVATION_COMMITTED, "Reservation is committed; return points per refund");
        }
        if (held.getState() != PointsReservationState.HELD) throw idempotencyConflict();
        held.setState(PointsReservationState.CANCELLED);
        reservations.save(held);
        receipt(request.commandId(), OrderLoyaltyCommandType.ORDER_RELEASE, reservationId, request.orderId(), request.userId(),
                null, null, held.getPoints(), null);
        return new Result<>(response(held), false);
    }

    /** The refund command is the correlation; the reservation lock still serializes returns against its total. */
    @Transactional
    public Result<OrderPointsReturnResponse> returnPoints(UUID reservationId, OrderPointsReturnRequest request) {
        lock.acquire(reservationId, request.userId());
        BigDecimal discount = BigDecimal.valueOf(request.discountAmount());
        var replay = commands.findById(key(request.commandId()));
        if (replay.isPresent()) {
            requireSameInput(replay.get(), OrderLoyaltyCommandType.ORDER_RETURN, request.refundCommandId(),
                    returnParent(reservationId, request.legId()), request.userId(), request.points(), discount);
            var held = orderReservation(reservationId);
            requireOwner(held, request.userId(), request.orderId());
            return new Result<>(returnResponse(request, held, replay.get().getResultPoints()), true);
        }
        var held = orderReservation(reservationId);
        requireNoOtherCommand(request.refundCommandId(), OrderLoyaltyCommandType.ORDER_RETURN);
        requireOwner(held, request.userId(), request.orderId());
        if (held.getState() != PointsReservationState.COMMITTED) {
            throw new OrderLoyaltyException(RESERVATION_NOT_COMMITTED, "Only committed points can be returned");
        }
        long returned = Math.addExact(held.getReturnedPoints(), request.points());
        if (returned > held.getPoints()) {
            throw new OrderLoyaltyException(RETURN_EXCEEDS_REDEEMED, "Return exceeds the redeemed points");
        }
        var account = account(request.userId());
        if (account.getUsedPoints() < request.points()) {
            throw new OrderLoyaltyException(ACCOUNT_RECONCILIATION_REQUIRED, "Ledger and account disagree; reconciliation required");
        }
        account.setUsedPoints(Math.subtractExact(account.getUsedPoints(), request.points()));
        saveAccount(account);
        held.setReturnedPoints(returned);
        reservations.save(held);
        append(request.userId(), request.orderId(), ORDER_RETURN_ENTRY, -request.points(), "Returned points for order refund");
        receipt(request.commandId(), OrderLoyaltyCommandType.ORDER_RETURN, request.refundCommandId(),
                returnParent(reservationId, request.legId()), request.userId(), request.points(), discount, request.points(), discount);
        return new Result<>(returnResponse(request, held, request.points()), false);
    }

    @Transactional
    public Result<OrderPointsEarnResponse> earn(UUID legId, OrderPointsEarnRequest request, BigDecimal earnRate) {
        lock.acquire(legId, request.userId());
        BigDecimal netAmount = BigDecimal.valueOf(request.netAmount());
        var replay = commands.findById(key(request.commandId()));
        if (replay.isPresent()) {
            requireSameInput(replay.get(), OrderLoyaltyCommandType.ORDER_EARN, legId, request.orderId(), request.userId(),
                    null, netAmount);
            return new Result<>(new OrderPointsEarnResponse(request.commandId(), request.orderId(), legId,
                    replay.get().getResultPoints()), true);
        }
        requireNoOtherCommand(legId, OrderLoyaltyCommandType.ORDER_EARN);
        long earned = 0;
        if (netAmount.signum() > 0) {
            if (earnRate == null || earnRate.signum() <= 0) {
                throw new OrderLoyaltyException(DEPENDENCY_UNAVAILABLE, "Points conversion rate unavailable");
            }
            requireUnambiguousAccount(request.userId());
            earned = netAmount.divide(earnRate, 0, RoundingMode.DOWN).longValueExact();
        }
        if (earned > 0) {
            var account = account(request.userId());
            account.setTotalPoints(Math.addExact(account.getTotalPoints(), earned));
            saveAccount(account);
            append(request.userId(), request.orderId(), ORDER_EARN_ENTRY, earned, "Earned points for order");
        }
        // A zero-point receipt still marks the leg as settled so a later rate change cannot pay it.
        receipt(request.commandId(), OrderLoyaltyCommandType.ORDER_EARN, legId, request.orderId(), request.userId(),
                null, netAmount, earned, null);
        return new Result<>(new OrderPointsEarnResponse(request.commandId(), request.orderId(), legId, earned), false);
    }

    private PointsReservation orderReservation(UUID reservationId) {
        return reservations.findById(reservationId).filter(PointsReservation::isOrderReservation)
                .orElseThrow(() -> new OrderLoyaltyException(RESERVATION_NOT_FOUND, "Reservation not found"));
    }

    private void requireOwner(PointsReservation held, UUID userId, UUID orderId) {
        if (!held.getUserId().equals(userId) || !held.getOrderId().equals(orderId)) {
            throw new OrderLoyaltyException(RESERVATION_MISMATCH, "Reservation belongs to another order or user");
        }
    }

    private void requireNoOtherCommand(UUID correlation, OrderLoyaltyCommandType type) {
        if (commands.findByBookingIdAndCommandType(correlation, type.name()).isPresent()) throw idempotencyConflict();
    }

    private void requireSameInput(LoyaltyCommand previous, OrderLoyaltyCommandType type, UUID correlation, Object parent,
                                  UUID userId, Long points, BigDecimal amount) {
        boolean same = type.name().equals(previous.getCommandType()) && correlation.equals(previous.getBookingId())
                && parent.toString().equals(previous.getParentRef()) && userId.equals(previous.getUserId())
                && Objects.equals(points, previous.getInputPoints())
                && (amount == null ? previous.getInputAmount() == null
                        : previous.getInputAmount() != null && amount.compareTo(previous.getInputAmount()) == 0);
        if (!same) throw idempotencyConflict();
    }

    private void requireUnambiguousAccount(UUID userId) {
        if (ledger.hasAmbiguousEarningOrUse(userId) || accounts.findAllByUserId(userId).size() > 1) {
            throw new OrderLoyaltyException(ACCOUNT_RECONCILIATION_REQUIRED, "Account requires reconciliation");
        }
    }

    private LoyaltyPoints account(UUID userId) {
        var found = accounts.findAllByUserId(userId);
        if (found.size() > 1) throw new OrderLoyaltyException(ACCOUNT_RECONCILIATION_REQUIRED, "Account requires reconciliation");
        return found.isEmpty() ? LoyaltyPoints.builder().userId(userId).totalPoints(0L).usedPoints(0L).availablePoints(0L).build()
                : found.getFirst();
    }

    private long spendable(LoyaltyPoints account) {
        return Math.subtractExact(Math.subtractExact(account.getTotalPoints(), account.getUsedPoints()),
                reservations.sumHeldByUserId(account.getUserId()));
    }

    private void saveAccount(LoyaltyPoints account) {
        account.setAvailablePoints(Math.subtractExact(account.getTotalPoints(), account.getUsedPoints()));
        accounts.save(account);
    }

    private void append(UUID userId, UUID orderId, String type, long points, String description) {
        ledger.save(PointsTransaction.builder().userId(userId).bookingId(orderId).transactionType(type).points(points)
                .description(description).build());
    }

    private void receipt(UUID commandId, OrderLoyaltyCommandType type, UUID correlation, Object parent, UUID userId,
                         Long inputPoints, BigDecimal inputAmount, long resultPoints, BigDecimal resultAmount) {
        commands.save(LoyaltyCommand.builder().commandKey(key(commandId)).bookingId(correlation).commandType(type.name())
                .parentRef(parent.toString()).userId(userId).inputPoints(inputPoints).inputAmount(inputAmount)
                .resultPoints(resultPoints).resultAmount(resultAmount).build());
    }

    private static String key(UUID commandId) { return "order:" + commandId; }

    /** Returns record the leg too, so a replayed refund command for another leg is a conflict, not a stored result. */
    static String returnParent(UUID reservationId, UUID legId) { return reservationId + "|" + legId; }

    public static boolean isOrderHeldViolation(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.hibernate.exception.ConstraintViolationException violation
                    && ORDER_HELD_INDEX.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
        }
        return false;
    }

    private static OrderLoyaltyException idempotencyConflict() {
        return new OrderLoyaltyException(IDEMPOTENCY_CONFLICT, "Command conflicts with an earlier command");
    }

    private static OrderLoyaltyException orderAlreadyHeld() {
        return new OrderLoyaltyException(ORDER_HAS_HELD_RESERVATION, "Order already has held points");
    }

    private static OrderPointsReservationResponse response(PointsReservation held) {
        return new OrderPointsReservationResponse(held.getBookingId(), held.getOrderId(), held.getUserId(), held.getPoints(),
                held.getDiscountAmount().setScale(0, RoundingMode.DOWN).longValueExact(), held.getRedemptionRate(),
                held.getHoldExpiresAt(), held.getState().name(), held.getReturnedPoints());
    }

    private static OrderPointsReturnResponse returnResponse(OrderPointsReturnRequest request, PointsReservation held, long returned) {
        return new OrderPointsReturnResponse(request.commandId(), held.getBookingId(), request.refundCommandId(), returned,
                held.getReturnedPoints(), held.getPoints());
    }
}
