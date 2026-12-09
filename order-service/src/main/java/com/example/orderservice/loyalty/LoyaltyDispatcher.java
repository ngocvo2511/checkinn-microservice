package com.example.orderservice.loyalty;

import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.repository.OrderLoyaltyCommandRepository;
import com.example.orderservice.saga.CommandIds;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaEngine;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Sends order_loyalty_commands to user-service with the SagaDispatcher lease pattern: claim under the order lock
 * (attempts + 1, next_attempt_at = now + lease), call with no transaction, then apply the answer under the order lock
 * only if the row is still PENDING with the claimed attempt. Every resend uses the same command id and input, which
 * user-service deduplicates; an unknown outcome is retried for as long as it takes (D14).
 *
 * <p>Commands of one order that touch the same reservation are sent in dependency order: nothing follows a RESERVE
 * that has not answered (a release or commit could otherwise miss a reservation that is created later), a RETURN
 * waits for its COMMIT, and a new RESERVE waits for the release of the previous reservation, which user-service
 * would otherwise refuse as ORDER_HAS_HELD_RESERVATION.
 */
@Slf4j
@Component
public class LoyaltyDispatcher {

    static final Set<String> RESERVE_REFUSALS = Set.of("INSUFFICIENT_POINTS", "HOLD_DEADLINE_PASSED",
            "ORDER_POINTS_ALREADY_COMMITTED", "ACCOUNT_RECONCILIATION_REQUIRED");

    private record Claim(UUID id, int attempt, LoyaltyRequest request) {}

    private final OrderLoyaltyCommandRepository commands;
    private final LoyaltyCommands records;
    private final OrderLocks locks;
    private final AllocationLedger ledger;
    private final SagaEngine engine;
    private final OrderEvents events;
    private final UserLoyaltyClient client;
    private final TransactionTemplate transactions;
    private final OrderSagaProperties properties;
    private final LoyaltyProperties loyaltyProperties;
    private final Clock clock;

    public LoyaltyDispatcher(OrderLoyaltyCommandRepository commands, LoyaltyCommands records, OrderLocks locks,
                             AllocationLedger ledger, SagaEngine engine, OrderEvents events, UserLoyaltyClient client,
                             PlatformTransactionManager transactionManager, OrderSagaProperties properties,
                             LoyaltyProperties loyaltyProperties, Clock clock) {
        this.commands = commands;
        this.records = records;
        this.locks = locks;
        this.ledger = ledger;
        this.engine = engine;
        this.events = events;
        this.client = client;
        this.transactions = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.loyaltyProperties = loyaltyProperties;
        this.clock = clock;
    }

    /** @return the number of commands sent */
    public int dispatchDue() {
        List<UUID> due = commands.findDueIds(LoyaltyCommandStatus.PENDING, clock.instant(), PageRequest.of(0, properties.batchSize()));
        int sent = 0;
        for (UUID id : due) {
            try {
                if (dispatch(id, false)) sent++;
            } catch (RuntimeException failed) {
                log.error("[ORDER_LOYALTY_DISPATCH_FAILED] command {}: {}", id, failed.getClass().getSimpleName(), failed);
            }
        }
        return sent;
    }

    /**
     * Sends the order's pending commands now, ignoring backoff, each at most once, so a guest request can answer
     * with user-service's decision. A concurrent sender of the same command is harmless: the id is deduplicated and
     * only the answer of the latest claim is applied.
     */
    public void dispatchOrder(UUID orderId) {
        Set<UUID> tried = new HashSet<>();
        boolean sent;
        do {
            sent = false;
            List<UUID> pending = transactions.execute(status -> commands.findByOrderIdAndStatus(orderId, LoyaltyCommandStatus.PENDING)
                    .stream().sorted(Comparator.comparing(OrderLoyaltyCommand::getKind)).map(OrderLoyaltyCommand::getId).toList());
            for (UUID id : pending) {
                if (tried.contains(id)) continue;
                if (dispatch(id, true)) {
                    tried.add(id);
                    sent = true;
                    break;
                }
            }
        } while (sent);
    }

    public boolean dispatch(UUID id, boolean ignoreBackoff) {
        Claim claim = transactions.execute(status -> claim(id, ignoreBackoff));
        if (claim == null) return false;
        LoyaltyCallResult result;
        try {
            result = client.send(claim.request());
        } catch (RuntimeException unexpected) {
            result = new LoyaltyCallResult.Unknown(unexpected.getClass().getSimpleName());
        }
        LoyaltyCallResult answer = result;
        try {
            transactions.executeWithoutResult(status -> complete(claim, answer));
        } catch (RuntimeException applyFailed) {
            log.error("[ORDER_LOYALTY_APPLY_FAILED] command {}: {}", id, applyFailed.getClass().getSimpleName(), applyFailed);
            transactions.executeWithoutResult(status -> parkAfterApplyFailure(claim, applyFailed));
        }
        return true;
    }

    private Claim claim(UUID id, boolean ignoreBackoff) {
        UUID orderId = commands.findOrderIdById(id).orElse(null);
        if (orderId == null) return null;
        LockedOrder locked = locks.require(orderId);
        OrderLoyaltyCommand command = commands.findById(id).orElseThrow();
        Instant now = clock.instant();
        if (command.getStatus() != LoyaltyCommandStatus.PENDING) return null;
        if (!ignoreBackoff && command.getNextAttemptAt().isAfter(now)) return null;
        if (blocked(command, records.of(orderId), generations(locked.order()))) return null;
        if (command.getKind() == LoyaltyCommandKind.RESERVE && locked.order().getExpiresAt() == null) {
            review(locked, command, "NO_EXPIRY");
            commands.save(command);
            return null;
        }
        command.setAttempts(command.getAttempts() + 1);
        command.setNextAttemptAt(now.plus(properties.lease()));
        commands.save(command);
        return new Claim(id, command.getAttempts(), request(locked, command));
    }

    /** Generation of each reservation the order has had; a reservation id is derived from it, never stored with it. */
    static Map<UUID, Integer> generations(Order order) {
        Map<UUID, Integer> generations = new HashMap<>();
        for (int generation = 1; generation <= order.getPointsGeneration(); generation++) {
            generations.put(CommandIds.pointsReservation(order.getId(), generation), generation);
        }
        return generations;
    }

    /**
     * A RESERVE waits only for releases of older reservations: a newer one's RELEASE waits for this RESERVE, so
     * waiting on it too would leave both pending forever.
     */
    static boolean blocked(OrderLoyaltyCommand command, List<OrderLoyaltyCommand> ofOrder, Map<UUID, Integer> generations) {
        UUID reservation = command.getReservationRef();
        int generation = generations.getOrDefault(reservation, 0);
        return ofOrder.stream()
                .filter(other -> other.getStatus() == LoyaltyCommandStatus.PENDING && !other.getId().equals(command.getId()))
                .anyMatch(other -> switch (command.getKind()) {
                    case RELEASE, COMMIT -> other.getKind() == LoyaltyCommandKind.RESERVE
                            && Objects.equals(other.getReservationRef(), reservation);
                    case RETURN -> (other.getKind() == LoyaltyCommandKind.RESERVE || other.getKind() == LoyaltyCommandKind.COMMIT)
                            && Objects.equals(other.getReservationRef(), reservation);
                    case RESERVE -> other.getKind() == LoyaltyCommandKind.RELEASE
                            && generations.getOrDefault(other.getReservationRef(), Integer.MAX_VALUE) < generation;
                    case EARN -> false;
                });
    }

    private LoyaltyRequest request(LockedOrder locked, OrderLoyaltyCommand command) {
        Order order = locked.order();
        UUID user = order.getOwnerUserId();
        return switch (command.getKind()) {
            case RESERVE -> new LoyaltyRequest.Reserve(command.getCommandId(), user, order.getId(), command.getReservationRef(),
                    command.getPoints(), command.getAmount(), holdExpiresAt(order));
            case COMMIT -> new LoyaltyRequest.Commit(command.getCommandId(), user, order.getId(), command.getReservationRef(),
                    command.getPoints(), command.getAmount());
            case RELEASE -> new LoyaltyRequest.Release(command.getCommandId(), user, order.getId(), command.getReservationRef());
            case RETURN -> new LoyaltyRequest.Return(command.getCommandId(), user, order.getId(), command.getReservationRef(),
                    command.getLegId(), refund(locked, command).getCommandId(), command.getPoints(), command.getAmount());
            case EARN -> new LoyaltyRequest.Earn(command.getCommandId(), user, order.getId(), command.getLegId(), command.getAmount());
        };
    }

    /**
     * user-service compares holdExpiresAt on replay, so every resend must carry the same value. expiresAt is fixed
     * once the order awaits payment, which is the only state O6 records a RESERVE in; without it there is no stable
     * value to send, and a made-up one would turn the retry into IDEMPOTENCY_CONFLICT, so {@link #claim} parks such
     * a RESERVE for review instead of sending it.
     */
    private Instant holdExpiresAt(Order order) {
        return order.getExpiresAt().plus(loyaltyProperties.holdGrace());
    }

    private void complete(Claim claim, LoyaltyCallResult result) {
        LockedOrder locked = locks.require(commands.findOrderIdById(claim.id()).orElseThrow());
        OrderLoyaltyCommand command = commands.findById(claim.id()).orElseThrow();
        if (command.getStatus() != LoyaltyCommandStatus.PENDING || command.getAttempts() != claim.attempt()) return;
        switch (result) {
            case LoyaltyCallResult.Ok ok -> applied(locked, command, ok.body());
            case LoyaltyCallResult.Rejected rejected -> rejected(locked, command, rejected.code());
            case LoyaltyCallResult.Unknown unknown -> retry(locked, command, unknown.reason());
        }
        commands.save(command);
    }

    private void applied(LockedOrder locked, OrderLoyaltyCommand command, JsonNode body) {
        switch (command.getKind()) {
            case RESERVE -> {
                if ("HELD".equals(text(body, "state")) && command.getReservationRef().toString().equals(text(body, "reservationId"))) {
                    reserveHeld(locked, command, body.path("points").asLong(-1), body.path("discountAmount").asLong(-1));
                } else {
                    finish(command, LoyaltyCommandStatus.FAILED, "RESERVATION_NOT_HELD");
                }
            }
            case COMMIT -> {
                if ("COMMITTED".equals(text(body, "state"))) finish(command, LoyaltyCommandStatus.SUCCEEDED, null);
                else review(locked, command, "STATE_" + text(body, "state"));
            }
            case RELEASE -> finish(command, LoyaltyCommandStatus.SUCCEEDED, null);
            case RETURN -> {
                finish(command, LoyaltyCommandStatus.SUCCEEDED, null);
                Refund refund = refund(locked, command);
                if (refund.getState() == RefundState.SUCCEEDED) events.refundCompleted(locked, refund);
            }
            case EARN -> {
                command.setPoints(Math.max(0, body.path("earnedPoints").asLong(0)));
                finish(command, LoyaltyCommandStatus.SUCCEEDED, null);
            }
        }
    }

    /**
     * The discount is applied only if the reservation is still the one the guest wants and the order can still
     * change its amount (api-contract 6.2 replay semantics); otherwise the points are given back.
     */
    private void reserveHeld(LockedOrder locked, OrderLoyaltyCommand command, long points, long discount) {
        Order order = locked.order();
        UUID reservationId = command.getReservationRef();
        if (points != command.getPoints() || discount < 0) {
            review(locked, command, "RESERVE_ANSWER_MISMATCH");
            records.release(order.getId(), reservationId);
            return;
        }
        finish(command, LoyaltyCommandStatus.SUCCEEDED, null);
        boolean current = reservationId.equals(order.getPointsReservationId())
                && records.find(LoyaltyCommandKind.RELEASE, reservationId).isEmpty()
                && order.getState() == OrderState.AWAITING_PAYMENT && order.getPointsState() == PointsState.RELEASED
                && locked.openPayment().isEmpty() && !locked.hasCapturedPaymentUnderReview();
        if (!current) {
            records.release(order.getId(), reservationId);
            return;
        }
        order.setPointsUsed(points);
        order.setDiscountAmount(discount);
        order.setPointsState(PointsState.HELD);
        ledger.reprice(locked);
    }

    private void rejected(LockedOrder locked, OrderLoyaltyCommand command, String code) {
        switch (command.getKind()) {
            case RESERVE -> {
                if (RESERVE_REFUSALS.contains(code)) finish(command, LoyaltyCommandStatus.FAILED, code);
                else review(locked, command, code);
            }
            case RELEASE -> {
                // The reservation was never created (its RESERVE was refused): nothing is held.
                if ("RESERVATION_NOT_FOUND".equals(code)) finish(command, LoyaltyCommandStatus.SUCCEEDED, code);
                else review(locked, command, code);
            }
            case EARN -> {
                if ("ACCOUNT_RECONCILIATION_REQUIRED".equals(code)) retry(locked, command, code);
                else review(locked, command, code);
            }
            case COMMIT, RETURN -> review(locked, command, code);
        }
    }

    private void retry(LockedOrder locked, OrderLoyaltyCommand command, String reason) {
        command.setLastError(truncate(reason));
        boolean exhausted = command.getAttempts() >= properties.maxAttempts();
        command.setNextAttemptAt(clock.instant().plus(exhausted ? properties.retryMax() : properties.backoff(command.getAttempts())));
        if (exhausted) {
            engine.flagReview(locked, "LOYALTY_" + command.getKind() + "_RETRY_LIMIT");
            if (command.getAttempts() == properties.maxAttempts()) {
                log.warn("[ORDER_LOYALTY_RETRY_LIMIT] order {} command {} {} keeps retrying: {}", command.getOrderId(),
                        command.getCommandId(), command.getKind(), reason);
            }
        }
    }

    private void review(LockedOrder locked, OrderLoyaltyCommand command, String code) {
        command.setStatus(LoyaltyCommandStatus.REVIEW_REQUIRED);
        command.setLastError(truncate(code));
        engine.flagReview(locked, "LOYALTY_" + command.getKind() + "_" + code);
        log.warn("[ORDER_LOYALTY_REVIEW_REQUIRED] order {} command {} {}: {}", command.getOrderId(), command.getCommandId(),
                command.getKind(), code);
    }

    private void finish(OrderLoyaltyCommand command, LoyaltyCommandStatus status, String code) {
        command.setStatus(status);
        command.setLastError(code);
        command.setCompletedAt(clock.instant());
    }

    private void parkAfterApplyFailure(Claim claim, RuntimeException failure) {
        LockedOrder locked = locks.require(commands.findOrderIdById(claim.id()).orElseThrow());
        OrderLoyaltyCommand command = commands.findById(claim.id()).orElseThrow();
        if (command.getStatus() != LoyaltyCommandStatus.PENDING || command.getAttempts() != claim.attempt()) return;
        review(locked, command, "APPLY_FAILED " + failure.getClass().getSimpleName());
        commands.save(command);
    }

    private static Refund refund(LockedOrder locked, OrderLoyaltyCommand command) {
        return locked.refunds().stream().filter(r -> r.getId().equals(command.getRefundId())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Loyalty command " + command.getId() + " lost its refund"));
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String truncate(String value) {
        if (value == null) return null;
        return value.length() > 500 ? value.substring(0, 500) : value;
    }
}
