package com.example.orderservice.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * VNPay merchant settings for order payments. returnUrl is the frontend page that forwards the query to
 * /api/orders/payments/vnpay/return; the IPN URL is registered with VNPay as the gateway's
 * /api/orders/payments/vnpay/ipn. linkTtl caps one payment link; the order expiry caps it further.
 */
@ConfigurationProperties(prefix = "order.vnpay")
public record OrderVnPayProperties(
        String tmnCode,
        String hashSecret,
        @DefaultValue("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html") String payUrl,
        @DefaultValue("http://localhost:3000/orders/payment/return") String returnUrl,
        @DefaultValue("2.1.0") String version,
        @DefaultValue("15m") Duration linkTtl,
        @DefaultValue("1m") Duration minimumRemaining) {

    public boolean configured() {
        return tmnCode != null && !tmnCode.isBlank() && hashSecret != null && !hashSecret.isBlank();
    }
}
