package com.example.orderservice.payment;

import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.refund.RefundRequester;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** One VNPay payment per order (O8) and its signature-verified return/IPN callbacks (O9, O10). */
@Slf4j
@Service
public class OrderPaymentService {

    public record PaymentLink(UUID paymentId, String paymentUrl, long amount, Instant expiresAt, boolean created) {}

    /** rspCode is VNPay's IPN answer; outcome and orderState are what the return page shows. */
    public record CallbackResult(String rspCode, String message, UUID orderId, UUID paymentId, String outcome,
                                 OrderState orderState) {
        static CallbackResult of(String rspCode, String message) {
            return new CallbackResult(rspCode, message, null, null, null, null);
        }
    }

    public static final String CONFIRMED = "00";
    public static final String NOT_FOUND = "01";
    public static final String ALREADY_PROCESSED = "02";
    public static final String INVALID_AMOUNT = "04";
    public static final String INVALID_SIGNATURE = "97";
    public static final String UNKNOWN_ERROR = "99";

    public static final String PAYMENT_REVIEW_REQUIRED = "PAYMENT_REVIEW_REQUIRED";

    /** The PAID transition failed after the provider took the money; the callback is recorded in a new transaction. */
    private static final class PaidTransitionFailed extends RuntimeException {
        PaidTransitionFailed(RuntimeException cause) {
            super(cause);
        }
    }

    private final OrderLocks locks;
    private final OrderPaymentRepository payments;
    private final SagaEngine engine;
    private final RefundRequester refunds;
    private final OrderVnPayProperties vnpay;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public OrderPaymentService(OrderLocks locks, OrderPaymentRepository payments, SagaEngine engine, RefundRequester refunds,
                               OrderVnPayProperties vnpay, PlatformTransactionManager transactionManager, Clock clock) {
        this.locks = locks;
        this.payments = payments;
        this.engine = engine;
        this.refunds = refunds;
        this.vnpay = vnpay;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Transactional
    public PaymentLink createVnPay(UUID orderId, CurrentUser user, String clientIp) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        if (order.getState() != OrderState.AWAITING_PAYMENT || order.getNetAmount() <= 0) {
            throw ApiException.conflict("ORDER_NOT_PAYABLE", "The order cannot be paid in its current state");
        }
        if (locked.hasCapturedPaymentUnderReview()) {
            throw ApiException.conflict("PAYMENT_IN_PROGRESS", "A payment of this order is under review");
        }
        Instant now = clock.instant();
        if (order.getExpiresAt() == null || order.getExpiresAt().minus(vnpay.minimumRemaining()).isBefore(now)) {
            throw ApiException.conflict("ORDER_EXPIRED", "The payment window of this order has closed");
        }
        if (!vnpay.configured()) {
            throw ApiException.unavailable("PAYMENT_PROVIDER_UNAVAILABLE", "Payment provider is not configured");
        }
        Optional<OrderPayment> open = locked.openPayment();
        if (open.isPresent()) {
            OrderPayment current = open.get();
            if (current.getExpiresAt().isAfter(now) && current.getAmount() == order.getNetAmount()) {
                return link(current, false, clientIp, now);
            }
            current.setState(PaymentState.EXPIRED);
            // Flushed now: Hibernate inserts before it updates, and only one OPEN attempt may exist.
            payments.saveAndFlush(current);
        }
        OrderPayment payment = new OrderPayment();
        payment.setOrderId(order.getId());
        payment.setTxnRef(payment.getId().toString().replace("-", ""));
        payment.setAmount(order.getNetAmount());
        payment.setState(PaymentState.OPEN);
        Instant linkExpiry = now.plus(vnpay.linkTtl());
        payment.setExpiresAt((order.getExpiresAt().isBefore(linkExpiry) ? order.getExpiresAt() : linkExpiry)
                .truncatedTo(ChronoUnit.SECONDS));
        payments.save(payment);
        locked.payments().add(payment);
        log.info("[ORDER_PAYMENT_CREATED] order {} payment {}", order.getId(), payment.getId());
        return link(payment, true, clientIp, now);
    }

    private PaymentLink link(OrderPayment payment, boolean created, String clientIp, Instant now) {
        Map<String, String> params = new HashMap<>();
        params.put("vnp_Version", vnpay.version());
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", vnpay.tmnCode());
        params.put("vnp_Amount", Long.toString(Math.multiplyExact(payment.getAmount(), 100L)));
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", payment.getTxnRef());
        params.put("vnp_OrderInfo", "Thanh toan don hang " + payment.getOrderId());
        params.put("vnp_OrderType", "other");
        params.put("vnp_ReturnUrl", vnpay.returnUrl());
        params.put("vnp_IpAddr", clientIp == null || clientIp.isBlank() ? "127.0.0.1" : clientIp);
        params.put("vnp_Locale", "vn");
        params.put("vnp_CreateDate", VnPayUtil.getCreateDate(LocalDateTime.ofInstant(now, VnPayCallback.VNPAY_ZONE)));
        params.put("vnp_ExpireDate", VnPayUtil.getCreateDate(LocalDateTime.ofInstant(payment.getExpiresAt(), VnPayCallback.VNPAY_ZONE)));
        String query = VnPayUtil.buildQuery(params);
        String url = vnpay.payUrl() + "?" + query + "&vnp_SecureHash=" + VnPayUtil.hmacSHA512(vnpay.hashSecret(), query);
        return new PaymentLink(payment.getId(), url, payment.getAmount(), payment.getExpiresAt(), created);
    }

    /**
     * Applies a verified callback. Return and IPN share this path, so whichever arrives first records the result and
     * the other gets the stored one; neither can apply it twice.
     *
     * <p>If the order cannot be moved to PAID, the success is still recorded (attempt REVIEW_REQUIRED, order
     * flagged) and answered 00 like any recorded result, so VNPay stops retrying; replays then get 02.
     */
    public CallbackResult handle(VnPayCallback callback) {
        try {
            return transactions.execute(status -> apply(callback));
        } catch (PaidTransitionFailed failed) {
            log.error("[ORDER_PAYMENT_APPLY_FAILED] txnRef {}: {}", callback.txnRef(),
                    failed.getCause().getClass().getSimpleName(), failed.getCause());
            return transactions.execute(status -> recordUnappliedSuccess(callback));
        }
    }

    private CallbackResult recordUnappliedSuccess(VnPayCallback callback) {
        UUID orderId = payments.findOrderIdByTxnRef(callback.txnRef()).orElseThrow();
        LockedOrder locked = locks.require(orderId);
        OrderPayment payment = attempt(locked, callback);
        if (decided(payment)) return result(ALREADY_PROCESSED, "Order already confirmed", locked, payment);
        recordProviderAnswer(payment, callback);
        payment.setProviderTransactionNo(callback.transactionNo());
        payment.setPaidAt(callback.payDate() != null ? callback.payDate() : clock.instant());
        review(locked, payment, "PAID_TRANSITION_FAILED", PAYMENT_REVIEW_REQUIRED);
        return result(CONFIRMED, "Confirm Success", locked, payment);
    }

    private CallbackResult apply(VnPayCallback callback) {
        UUID orderId = payments.findOrderIdByTxnRef(callback.txnRef()).orElse(null);
        if (orderId == null) return CallbackResult.of(NOT_FOUND, "Order not found");
        LockedOrder locked = locks.require(orderId);
        Order order = locked.order();
        OrderPayment payment = attempt(locked, callback);

        if (callback.providerAmount() != Math.multiplyExact(payment.getAmount(), 100L)) {
            if (!decided(payment)) {
                recordProviderAnswer(payment, callback);
                // A signed success for another amount means money may have moved; someone has to look at it.
                if (callback.success()) {
                    payment.setProviderTransactionNo(callback.transactionNo());
                    payment.setPaidAt(callback.payDate() != null ? callback.payDate() : clock.instant());
                    payment.setCapturedAmount(callback.providerAmount() / 100);
                    review(locked, payment, "AMOUNT_MISMATCH", "PAYMENT_AMOUNT_MISMATCH");
                } else {
                    payment.setState(PaymentState.REVIEW_REQUIRED);
                    payment.setReviewReason("AMOUNT_MISMATCH");
                }
            }
            log.warn("[ORDER_PAYMENT_AMOUNT_MISMATCH] order {} payment {}", orderId, payment.getId());
            return result(INVALID_AMOUNT, "Invalid amount", locked, payment);
        }
        if (decided(payment)) return result(ALREADY_PROCESSED, "Order already confirmed", locked, payment);

        recordProviderAnswer(payment, callback);
        if (!callback.success()) {
            if (payment.getState() == PaymentState.OPEN) payment.setState(PaymentState.FAILED);
            return result(CONFIRMED, "Confirm Success", locked, payment);
        }
        Optional<OrderPayment> reused = payments.findByProviderTransactionNoAndState(callback.transactionNo(), PaymentState.SUCCEEDED)
                .filter(other -> !other.getId().equals(payment.getId()));
        if (reused.isPresent()) {
            review(locked, payment, "TRANSACTION_NO_REUSED", "PAYMENT_TRANSACTION_NO_REUSED");
            log.warn("[ORDER_PAYMENT_TXN_REUSED] order {} payment {}", orderId, payment.getId());
            return result(UNKNOWN_ERROR, "Transaction already used", locked, payment);
        }

        boolean current = payment.getState() == PaymentState.OPEN && order.getState() == OrderState.AWAITING_PAYMENT
                && payment.getAmount() == order.getNetAmount();
        payment.setProviderTransactionNo(callback.transactionNo());
        payment.setPaidAt(callback.payDate() != null ? callback.payDate() : clock.instant());
        if (current) {
            try {
                engine.paid(locked, payment);
            } catch (RuntimeException failed) {
                throw new PaidTransitionFailed(failed);
            }
            payment.setState(PaymentState.SUCCEEDED);
            log.info("[ORDER_PAID] order {} payment {}", orderId, payment.getId());
        } else {
            // Money for an order that can no longer use it (expired, cancelled, superseded attempt): never confirm.
            payment.setState(PaymentState.SUCCEEDED);
            payment.setLate(true);
            refunds.requestLatePaymentRefund(locked, payment);
            log.warn("[ORDER_LATE_PAYMENT] order {} in {} payment {}", orderId, order.getState(), payment.getId());
        }
        return result(CONFIRMED, "Confirm Success", locked, payment);
    }

    private static OrderPayment attempt(LockedOrder locked, VnPayCallback callback) {
        return locked.payments().stream().filter(p -> p.getTxnRef().equals(callback.txnRef())).findFirst().orElseThrow();
    }

    private static void recordProviderAnswer(OrderPayment payment, VnPayCallback callback) {
        payment.setResponseCode(callback.responseCode());
        payment.setTransactionStatus(callback.transactionStatus());
        payment.setBankCode(callback.bankCode());
    }

    private void review(LockedOrder locked, OrderPayment payment, String paymentReason, String orderReason) {
        payment.setState(PaymentState.REVIEW_REQUIRED);
        payment.setReviewReason(paymentReason);
        engine.flagReview(locked, orderReason);
    }

    /** An attempt that already has a provider answer; an EXPIRED attempt without one may still receive it. */
    private static boolean decided(OrderPayment payment) {
        return switch (payment.getState()) {
            case OPEN -> false;
            case EXPIRED -> payment.getResponseCode() != null;
            case SUCCEEDED, FAILED, REVIEW_REQUIRED -> true;
        };
    }

    private static CallbackResult result(String rspCode, String message, LockedOrder locked, OrderPayment payment) {
        String outcome = switch (payment.getState()) {
            case SUCCEEDED -> "SUCCEEDED";
            case REVIEW_REQUIRED -> "REVIEW_REQUIRED";
            case OPEN, FAILED, EXPIRED -> "FAILED";
        };
        return new CallbackResult(rspCode, message, locked.id(), payment.getId(), outcome, locked.order().getState());
    }
}
