package com.example.orderservice.loyalty;

import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.saga.LockedOrder;

import java.util.UUID;

/**
 * Points redemption and earning for an order, backed by user-service loyalty commands (api-contract section 6). The
 * saga calls these inside the transaction of the transition that implies them, holding the order lock.
 * Implementations must only record durable work there (order_loyalty_commands rows) and never call user-service
 * inline, because the transition may still roll back; the LoyaltyDispatcher sends the rows afterwards.
 */
public interface LoyaltyGateway {

    /**
     * Before payment (O6): starts a new reservation for the order. The discount is only set once user-service
     * answers HELD; until then the order has no points. The caller has released any earlier reservation.
     *
     * @return the RESERVE command id
     */
    UUID reserve(LockedOrder locked, long points);

    /** The order became PAID with a HELD reservation. */
    void commit(LockedOrder locked);

    /**
     * Releases the order's current reservation: one that is HELD, or one whose RESERVE has not answered yet (it is
     * then released after that answer).
     */
    void release(LockedOrder locked);

    /**
     * A refund of a leg with allocated points succeeded.
     *
     * @return true when points still have to be returned; the refund-completed event is then published once they are
     */
    boolean returnPoints(LockedOrder locked, Refund refund);

    /** A confirmed leg was completed: earn points on its net allocation, once per leg. */
    void earn(LockedOrder locked, OrderLeg leg);
}
