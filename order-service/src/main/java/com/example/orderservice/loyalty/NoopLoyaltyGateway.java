package com.example.orderservice.loyalty;

import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.web.ApiException;
import lombok.extern.slf4j.Slf4j;

import java.util.UUID;

/**
 * Used when order.loyalty.enabled is false. No order can hold points then, so commit, release and returns have
 * nothing to do; reserving is refused rather than faking a discount.
 */
@Slf4j
public class NoopLoyaltyGateway implements LoyaltyGateway {

    @Override
    public UUID reserve(LockedOrder locked, long points) {
        throw ApiException.unavailable("DEPENDENCY_UNAVAILABLE", "Loyalty points cannot be applied to orders");
    }

    @Override
    public void commit(LockedOrder locked) {
        log.warn("[ORDER_LOYALTY_NOOP] commit skipped for order {}", locked.id());
    }

    @Override
    public void release(LockedOrder locked) {
        log.warn("[ORDER_LOYALTY_NOOP] release skipped for order {}", locked.id());
    }

    @Override
    public boolean returnPoints(LockedOrder locked, Refund refund) {
        if (refund.getPointsReturned() > 0) log.warn("[ORDER_LOYALTY_NOOP] points return skipped for order {}", locked.id());
        return false;
    }

    @Override
    public void earn(LockedOrder locked, OrderLeg leg) {
        log.info("[ORDER_LOYALTY_NOOP] earn skipped for leg {}", leg.getId());
    }
}
