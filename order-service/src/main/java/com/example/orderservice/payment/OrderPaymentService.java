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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
@RequiredArgsConstructor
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

    private final OrderLocks locks;
    private final OrderPaymentRepository payments;
    private final SagaEngine engine;
    private final RefundRequester refunds;
    private final OrderVnPayProperties vnpay;
    private final Clock clock;

    @Transactional
    public PaymentLink createVnPay(UUID orderId, CurrentUser user, String clientIp) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        if (order.getState() != OrderState.AWAITING_PAYMENT || order.getNetAmount() <= 0) {
            throw ApiException.conflict("ORDER_NOT_PAYABLE", "The order cannot be paid in its current state");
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
     */
    @Transactional
    public CallbackResult handle(VnPayCallback callback) {
        UUID orderId = payments.findOrderIdByTxnRef(callback.txnRef()).orElse(null);
        if (orderId == null) return CallbackResult.of(NOT_FOUND, "Order not found");
        LockedOrder locked = locks.require(orderId);
        Order order = locked.order();
        OrderPayment payment = locked.payments().stream().filter(p -> p.getTxnRef().equals(callback.txnRef())).findFirst()
                .orElseThrow();

        if (callback.providerAmount() != Math.multiplyExact(payment.getAmount(), 100L)) {
            if (payment.getState() == PaymentState.OPEN) {
                payment.setState(PaymentState.REVIEW_REQUIRED);
                payment.setReviewReason("AMOUNT_MISMATCH");
            }
            log.warn("[ORDER_PAYMENT_AMOUNT_MISMATCH] order {} payment {}", orderId, payment.getId());
            return result(INVALID_AMOUNT, "Invalid amount", locked, payment);
        }
        if (decided(payment)) return result(ALREADY_PROCESSED, "Order already confirmed", locked, payment);

        payment.setResponseCode(callback.responseCode());
        payment.setTransactionStatus(callback.transactionStatus());
        payment.setBankCode(callback.bankCode());
        if (!callback.success()) {
            if (payment.getState() == PaymentState.OPEN) payment.setState(PaymentState.FAILED);
            return result(CONFIRMED, "Confirm Success", locked, payment);
        }
        Optional<OrderPayment> reused = payments.findByProviderTransactionNoAndState(callback.transactionNo(), PaymentState.SUCCEEDED)
                .filter(other -> !other.getId().equals(payment.getId()));
        if (reused.isPresent()) {
            payment.setState(PaymentState.REVIEW_REQUIRED);
            payment.setReviewReason("TRANSACTION_NO_REUSED");
            log.warn("[ORDER_PAYMENT_TXN_REUSED] order {} payment {}", orderId, payment.getId());
            return result(UNKNOWN_ERROR, "Transaction already used", locked, payment);
        }

        boolean current = payment.getState() == PaymentState.OPEN && order.getState() == OrderState.AWAITING_PAYMENT
                && payment.getAmount() == order.getNetAmount();
        payment.setState(PaymentState.SUCCEEDED);
        payment.setProviderTransactionNo(callback.transactionNo());
        payment.setPaidAt(callback.payDate() != null ? callback.payDate() : clock.instant());
        if (current) {
            engine.paid(locked, payment);
            log.info("[ORDER_PAID] order {} payment {}", orderId, payment.getId());
        } else {
            // Money for an order that can no longer use it (expired, cancelled, superseded attempt): never confirm.
            payment.setLate(true);
            refunds.requestLatePaymentRefund(locked, payment);
            log.warn("[ORDER_LATE_PAYMENT] order {} in {} payment {}", orderId, order.getState(), payment.getId());
        }
        return result(CONFIRMED, "Confirm Success", locked, payment);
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
