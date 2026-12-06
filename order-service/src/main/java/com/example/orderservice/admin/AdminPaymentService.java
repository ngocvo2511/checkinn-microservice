package com.example.orderservice.admin;

import com.example.orderservice.admin.AdminViews.PaymentResolution;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.refund.RefundRequester;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.saga.SagaTransitions;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/** A6: an admin settles a payment attempt parked as REVIEW_REQUIRED by the VNPay callback (api-contract 4.3, 5). */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminPaymentService {

    public static final String NOT_UNDER_REVIEW = "PAYMENT_NOT_UNDER_REVIEW";
    public static final String ALREADY_RESOLVED = "PAYMENT_ALREADY_RESOLVED";
    public static final String NOT_CAPTURED = "PAYMENT_NOT_CAPTURED";
    public static final String AMOUNT_MISMATCH = "PAYMENT_AMOUNT_MISMATCH";
    public static final String ORDER_NOT_PAYABLE = "ORDER_NOT_PAYABLE";
    public static final String CONFIRMED = "ADMIN_PAYMENT_CONFIRMED";
    public static final String REFUNDED = "ADMIN_PAYMENT_REFUNDED";

    /** Attempt-level review reasons recorded by OrderPaymentService. */
    static final String ATTEMPT_AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
    static final String ATTEMPT_TRANSACTION_NO_REUSED = "TRANSACTION_NO_REUSED";

    private final OrderLocks locks;
    private final OrderPaymentRepository payments;
    private final SagaEngine engine;
    private final SagaTransitions transitions;
    private final RefundRequester refunds;
    private final AttentionCauses causes;
    private final Clock clock;

    @Transactional
    public AdminViews.AdminPaymentResolution resolve(UUID orderId, UUID paymentId, String resolutionInput, String noteInput,
                                                     CurrentUser admin) {
        PaymentResolution resolution = parse(resolutionInput);
        String note = AdminRefundService.required("note", noteInput, 500);
        LockedOrder locked = locks.lock(orderId).orElseThrow(ApiException::notFound);
        OrderPayment payment = locked.payments().stream().filter(p -> p.getId().equals(paymentId)).findFirst()
                .orElseThrow(ApiException::notFound);
        if (payment.getResolution() != null) {
            if (resolution.name().equals(payment.getResolution()) && note.equals(payment.getResolutionNote())) {
                return view(locked, payment);
            }
            throw ApiException.conflict(ALREADY_RESOLVED, "This payment has already been resolved differently");
        }
        if (payment.getState() != PaymentState.REVIEW_REQUIRED) {
            throw ApiException.conflict(NOT_UNDER_REVIEW, "This payment is not under review");
        }
        boolean captured = captured(payment);
        UUID refundId = null;
        if (resolution == PaymentResolution.CONFIRM_PAID) {
            confirmPaid(locked, payment, captured);
        } else if (captured) {
            // Money was taken that does not pay for the order; it goes back like any late payment.
            payment.setState(PaymentState.SUCCEEDED);
            payment.setLate(true);
            refundId = refunds.requestLatePaymentRefund(locked, payment).getId();
            transitions.note(locked.order(), REFUNDED);
        } else {
            payment.setState(PaymentState.FAILED);
            transitions.note(locked.order(), REFUNDED);
        }
        payment.setResolution(resolution.name());
        payment.setResolutionNote(note);
        payment.setResolutionRefundId(refundId);
        payment.setResolvedAt(clock.instant());
        payment.setResolvedBy(admin.id());
        payments.save(payment);
        causes.clearIfResolved(locked);
        log.info("[ADMIN_PAYMENT_RESOLVED] order {} payment {} {} by admin {}", orderId, paymentId, resolution, admin.id());
        return view(locked, payment);
    }

    /** Exactly the normal success path of the callback; holds that lapsed meanwhile fail their Confirm as usual. */
    private void confirmPaid(LockedOrder locked, OrderPayment payment, boolean captured) {
        Order order = locked.order();
        if (!captured) throw ApiException.conflict(NOT_CAPTURED, "The provider never reported this payment as paid");
        if (ATTEMPT_AMOUNT_MISMATCH.equals(payment.getReviewReason())) {
            throw ApiException.conflict(AMOUNT_MISMATCH, "A payment of another amount can only be refunded");
        }
        if (order.getState() != OrderState.AWAITING_PAYMENT || payment.getAmount() != order.getNetAmount()) {
            throw ApiException.conflict(ORDER_NOT_PAYABLE, "The order cannot be paid by this attempt in its current state");
        }
        transitions.note(order, CONFIRMED);
        Instant now = clock.instant();
        for (OrderPayment other : locked.payments()) {
            if (other != payment && other.getState() == PaymentState.OPEN) {
                other.setState(PaymentState.EXPIRED);
                payments.save(other);
            }
        }
        payment.setState(PaymentState.SUCCEEDED);
        payment.setLate(false);
        if (payment.getPaidAt() == null) payment.setPaidAt(now);
        engine.paid(locked, payment);
    }

    /**
     * A provider success answer recorded on the attempt. A transaction number another attempt already succeeded with
     * is that attempt's money, not a second capture, and a second SUCCEEDED row could not hold it anyway.
     */
    private boolean captured(OrderPayment payment) {
        if (!"00".equals(payment.getResponseCode()) || !"00".equals(payment.getTransactionStatus())) return false;
        if (ATTEMPT_TRANSACTION_NO_REUSED.equals(payment.getReviewReason())) return false;
        if (payment.refundableAmount() <= 0) return false;
        String transactionNo = payment.getProviderTransactionNo();
        return transactionNo == null || payments.findByProviderTransactionNoAndState(transactionNo, PaymentState.SUCCEEDED)
                .filter(other -> !other.getId().equals(payment.getId())).isEmpty();
    }

    private static PaymentResolution parse(String value) {
        if (value == null || value.isBlank()) throw ApiException.invalid("resolution", "is required");
        try {
            return PaymentResolution.valueOf(value.trim());
        } catch (IllegalArgumentException unknown) {
            throw ApiException.invalid("resolution", "must be CONFIRM_PAID or REFUND");
        }
    }

    private static AdminViews.AdminPaymentResolution view(LockedOrder locked, OrderPayment payment) {
        Order order = locked.order();
        return new AdminViews.AdminPaymentResolution(order.getId(), payment.getId(),
                PaymentResolution.valueOf(payment.getResolution()), payment.getResolutionNote(),
                payment.getResolutionRefundId(), payment.getResolvedAt(), payment.getResolvedBy(), payment.getState(),
                payment.isLate(), order.getState(), !order.isNeedsReview());
    }
}
