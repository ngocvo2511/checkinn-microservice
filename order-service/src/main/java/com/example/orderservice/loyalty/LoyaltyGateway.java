package com.example.orderservice.loyalty;

import com.example.orderservice.domain.Refund;
import com.example.orderservice.saga.LockedOrder;

/**
 * Points redemption for an order, backed by user-service loyalty commands (api-contract section 6). The saga calls
 * these inside the transaction of the transition that implies them, holding the order lock. Implementations must
 * only record durable work there (order_loyalty_commands rows) and never call user-service inline, because the
 * transition may still roll back.
 */
public interface LoyaltyGateway {

    /** Before payment (O6): reserve points for the order and set the order's discount once the reservation is held. */
    void reserve(LockedOrder locked, long points);

    /** The order became PAID with a HELD reservation. */
    void commit(LockedOrder locked);

    /** The order became EXPIRED or CANCELLED before payment with a HELD reservation. */
    void release(LockedOrder locked);

    /** A refund of a leg with allocated points was requested. */
    void returnPoints(LockedOrder locked, Refund refund);
}
