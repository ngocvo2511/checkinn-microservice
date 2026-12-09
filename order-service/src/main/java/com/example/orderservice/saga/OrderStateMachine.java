package com.example.orderservice.saga;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.OrderState;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static com.example.orderservice.domain.LegState.CANCELLED;
import static com.example.orderservice.domain.LegState.CONFIRMED;
import static com.example.orderservice.domain.LegState.CONFIRM_FAILED;
import static com.example.orderservice.domain.LegState.DROPPED;
import static com.example.orderservice.domain.LegState.HELD;
import static com.example.orderservice.domain.LegState.HOLD_FAILED;
import static com.example.orderservice.domain.LegState.PENDING;
import static com.example.orderservice.domain.LegState.RELEASED;
import static com.example.orderservice.domain.OrderState.AWAITING_PAYMENT;
import static com.example.orderservice.domain.OrderState.COMPENSATING;
import static com.example.orderservice.domain.OrderState.CONFIRMING;
import static com.example.orderservice.domain.OrderState.EXPIRED;
import static com.example.orderservice.domain.OrderState.HOLDING;
import static com.example.orderservice.domain.OrderState.NEEDS_REPLACEMENT;
import static com.example.orderservice.domain.OrderState.PAID;
import static com.example.orderservice.domain.OrderState.PARTIALLY_CONFIRMED;
import static com.example.orderservice.domain.OrderState.REFUNDED;

/** The only transitions design D3 allows; anything else is a bug and is rejected. */
public final class OrderStateMachine {

    private static final Map<OrderState, Set<OrderState>> ORDER = new EnumMap<>(OrderState.class);
    private static final Map<LegState, Set<LegState>> LEG = new EnumMap<>(LegState.class);

    static {
        ORDER.put(HOLDING, EnumSet.of(NEEDS_REPLACEMENT, AWAITING_PAYMENT, EXPIRED, OrderState.CANCELLED));
        ORDER.put(NEEDS_REPLACEMENT, EnumSet.of(HOLDING, AWAITING_PAYMENT, EXPIRED, OrderState.CANCELLED));
        ORDER.put(AWAITING_PAYMENT, EnumSet.of(PAID, EXPIRED, OrderState.CANCELLED));
        ORDER.put(PAID, EnumSet.of(CONFIRMING));
        ORDER.put(CONFIRMING, EnumSet.of(OrderState.CONFIRMED, PARTIALLY_CONFIRMED, COMPENSATING));
        ORDER.put(OrderState.CONFIRMED, EnumSet.of(OrderState.CANCELLED));
        ORDER.put(PARTIALLY_CONFIRMED, EnumSet.of(OrderState.CANCELLED));
        ORDER.put(COMPENSATING, EnumSet.of(REFUNDED));

        LEG.put(PENDING, EnumSet.of(HELD, HOLD_FAILED));
        LEG.put(HELD, EnumSet.of(CONFIRMED, CONFIRM_FAILED, RELEASED));
        LEG.put(HOLD_FAILED, EnumSet.of(DROPPED));
        LEG.put(CONFIRMED, EnumSet.of(CANCELLED));
    }

    private OrderStateMachine() {
    }

    public static boolean allowed(OrderState from, OrderState to) {
        return ORDER.getOrDefault(from, Collections.emptySet()).contains(to);
    }

    public static boolean allowed(LegState from, LegState to) {
        return LEG.getOrDefault(from, Collections.emptySet()).contains(to);
    }

    public static void check(OrderState from, OrderState to) {
        if (!allowed(from, to)) throw new IllegalTransitionException("order", from, to);
    }

    public static void check(LegState from, LegState to) {
        if (!allowed(from, to)) throw new IllegalTransitionException("leg", from, to);
    }

    public static Set<OrderState> targets(OrderState from) {
        return Collections.unmodifiableSet(ORDER.getOrDefault(from, EnumSet.noneOf(OrderState.class)));
    }

    public static Set<LegState> targets(LegState from) {
        return Collections.unmodifiableSet(LEG.getOrDefault(from, EnumSet.noneOf(LegState.class)));
    }
}
