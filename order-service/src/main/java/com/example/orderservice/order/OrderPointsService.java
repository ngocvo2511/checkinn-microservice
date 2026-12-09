package com.example.orderservice.order;

import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.loyalty.LoyaltyCommands;
import com.example.orderservice.loyalty.LoyaltyDispatcher;
import com.example.orderservice.loyalty.LoyaltyGateway;
import com.example.orderservice.repository.OrderLoyaltyCommandRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * O6/O7. The change is recorded under the order lock, the loyalty commands are sent right after commit with no
 * lock held, and the answer is read back. A command that got no answer stays queued under the same id (503 to the
 * guest); its later answer is applied by the dispatcher only if the order can still take it.
 */
@Service
public class OrderPointsService {

    static final Set<OrderState> REMOVABLE = EnumSet.of(OrderState.AWAITING_PAYMENT, OrderState.NEEDS_REPLACEMENT);

    private final OrderLocks locks;
    private final LoyaltyGateway loyalty;
    private final LoyaltyCommands records;
    private final LoyaltyDispatcher dispatcher;
    private final OrderLoyaltyCommandRepository commands;
    private final AllocationLedger ledger;
    private final OrderQueryService queries;
    private final TransactionTemplate tx;

    public OrderPointsService(OrderLocks locks, LoyaltyGateway loyalty, LoyaltyCommands records, LoyaltyDispatcher dispatcher,
                              OrderLoyaltyCommandRepository commands, AllocationLedger ledger, OrderQueryService queries,
                              PlatformTransactionManager transactionManager) {
        this.locks = locks;
        this.loyalty = loyalty;
        this.records = records;
        this.dispatcher = dispatcher;
        this.commands = commands;
        this.ledger = ledger;
        this.queries = queries;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public OrderViews.OrderDetail apply(UUID orderId, long points, CurrentUser user) {
        if (points < 1) throw ApiException.invalid("points", "must be 1 or more");
        UUID reserve = tx.execute(status -> recordReserve(orderId, points, user));
        if (reserve == null) return tx.execute(status -> queries.detail(orderId, user));
        dispatcher.dispatchOrder(orderId);
        return tx.execute(status -> outcome(orderId, reserve, user));
    }

    public OrderViews.OrderDetail remove(UUID orderId, CurrentUser user) {
        boolean recorded = Boolean.TRUE.equals(tx.execute(status -> recordRemoval(orderId, user)));
        if (recorded) dispatcher.dispatchOrder(orderId);
        return tx.execute(status -> queries.detail(orderId, user));
    }

    /** @return the RESERVE command to wait for, or null when the points asked for are already held */
    private UUID recordReserve(UUID orderId, long points, CurrentUser user) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        if (order.getState() != OrderState.AWAITING_PAYMENT) {
            throw ApiException.conflict("ORDER_NOT_AWAITING_PAYMENT", "Points can only be applied while the order awaits payment");
        }
        requireNoPayment(locked);
        if (order.getPointsState() == PointsState.HELD && order.getPointsUsed() == points) return null;
        UUID current = order.getPointsReservationId();
        if (current != null && records.find(LoyaltyCommandKind.RELEASE, current).isEmpty()) {
            var pending = records.pendingReserve(orderId, current);
            if (pending.isPresent() && pending.get().getPoints() == points) return pending.get().getCommandId();
        }
        releaseCurrent(locked);
        return loyalty.reserve(locked, points);
    }

    private boolean recordRemoval(UUID orderId, CurrentUser user) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        if (!REMOVABLE.contains(locked.order().getState())) {
            throw ApiException.conflict("ORDER_NOT_AWAITING_PAYMENT", "Points can only be removed before payment");
        }
        requireNoPayment(locked);
        return releaseCurrent(locked);
    }

    /** Releases a held reservation (and its discount) or one still being placed; false when there is none. */
    private boolean releaseCurrent(LockedOrder locked) {
        Order order = locked.order();
        UUID current = order.getPointsReservationId();
        if (current == null || records.find(LoyaltyCommandKind.RELEASE, current).isPresent()) return false;
        boolean held = order.getPointsState() == PointsState.HELD;
        if (!held && records.pendingReserve(order.getId(), current).isEmpty()) return false;
        loyalty.release(locked);
        if (held) {
            order.setPointsState(PointsState.RELEASED);
            order.setPointsUsed(0);
            order.setDiscountAmount(0);
            ledger.reprice(locked);
        }
        return true;
    }

    private static void requireNoPayment(LockedOrder locked) {
        if (locked.openPayment().isPresent() || locked.hasCapturedPaymentUnderReview()) {
            throw ApiException.conflict("PAYMENT_IN_PROGRESS", "A payment of this order is in progress");
        }
    }

    private OrderViews.OrderDetail outcome(UUID orderId, UUID reserveCommandId, CurrentUser user) {
        OrderViews.OrderDetail detail = queries.detail(orderId, user);
        OrderLoyaltyCommand reserve = commands.findByCommandId(reserveCommandId).orElseThrow();
        return switch (reserve.getStatus()) {
            case SUCCEEDED -> {
                if (detail.state() != OrderState.AWAITING_PAYMENT) {
                    throw ApiException.conflict("ORDER_NOT_AWAITING_PAYMENT", "The order no longer awaits payment");
                }
                if (detail.points() == null && detail.payments().stream().anyMatch(p -> p.state() == PaymentState.OPEN)) {
                    throw ApiException.conflict("PAYMENT_IN_PROGRESS", "A payment was started before the points were reserved");
                }
                yield detail;
            }
            case FAILED -> throw refused(reserve.getLastError());
            case REVIEW_REQUIRED -> throw ApiException.conflict("POINTS_RECONCILIATION_REQUIRED",
                    "The points balance needs to be reconciled before points can be applied");
            case PENDING -> throw ApiException.unavailable("DEPENDENCY_UNAVAILABLE",
                    "The loyalty service did not answer; the points will be applied if it accepts them");
        };
    }

    private static ApiException refused(String code) {
        return switch (code == null ? "" : code) {
            case "INSUFFICIENT_POINTS" -> ApiException.conflict("INSUFFICIENT_POINTS", "Not enough points available");
            case "HOLD_DEADLINE_PASSED", "ORDER_POINTS_ALREADY_COMMITTED" ->
                    ApiException.conflict("ORDER_NOT_AWAITING_PAYMENT", "Points can no longer be applied to this order");
            default -> ApiException.conflict("POINTS_RECONCILIATION_REQUIRED",
                    "The points balance needs to be reconciled before points can be applied");
        };
    }
}
