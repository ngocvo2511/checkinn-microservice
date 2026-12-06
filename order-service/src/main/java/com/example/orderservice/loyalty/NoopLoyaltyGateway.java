package com.example.orderservice.loyalty;

import com.example.orderservice.domain.Refund;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.web.ApiException;
import lombok.extern.slf4j.Slf4j;

/**
 * Placeholder until the user-service loyalty client exists. No order can hold points without it, so commit and
 * release have nothing to do; reserving is refused rather than faking a discount.
 */
@Slf4j
public class NoopLoyaltyGateway implements LoyaltyGateway {

    @Override
    public void reserve(LockedOrder locked, long points) {
        throw ApiException.unavailable("DEPENDENCY_UNAVAILABLE", "Loyalty points cannot be applied to orders yet");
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
    public void returnPoints(LockedOrder locked, Refund refund) {
        log.warn("[ORDER_LOYALTY_NOOP] points return skipped for order {}", locked.id());
    }
}
