package com.example.orderservice.refund;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.saga.LockedOrder;

import java.util.Optional;

/**
 * Records refunds as REQUESTED commands for the refund pipeline, which executes them through RefundProvider and then
 * calls {@code OrderSagaService.refundSettled}. Callers hold the order lock; nothing here talks to a provider.
 */
public interface RefundRequester {

    /**
     * Reserves {@code amount} on the allocation and records the refund, keyed by (allocation, reason) so a repeated
     * request returns the existing refund. Empty when nothing is left to refund on the allocation.
     */
    Optional<Refund> requestLegRefund(LockedOrder locked, Allocation allocation, long amount, RefundReason reason);

    /**
     * Refund of everything a payment captured when it must not pay for the order (late, superseded or wrong
     * amount): the attempt amount, or less if the provider reported capturing less.
     */
    Refund requestLatePaymentRefund(LockedOrder locked, OrderPayment payment);
}
