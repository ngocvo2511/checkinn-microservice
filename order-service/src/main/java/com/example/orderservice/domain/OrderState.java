package com.example.orderservice.domain;

import java.util.EnumSet;
import java.util.Set;

public enum OrderState {
    HOLDING, NEEDS_REPLACEMENT, AWAITING_PAYMENT, PAID, CONFIRMING, CONFIRMED, PARTIALLY_CONFIRMED, COMPENSATING,
    EXPIRED, FAILED, CANCELLED, REFUNDED;

    /** After these the guest has nothing left to do and the order's trip items may be checked out again. */
    public static final Set<OrderState> FINAL = EnumSet.of(EXPIRED, FAILED, CANCELLED, REFUNDED);

    public boolean isFinal() {
        return FINAL.contains(this);
    }
}
