package com.example.orderservice.payment;

import com.example.orderservice.domain.OrderState;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Slf4j
@RestController
@RequiredArgsConstructor
public class OrderPaymentController {

    public record PaymentLinkResponse(UUID paymentId, String paymentUrl, long amount, Instant expiresAt) {}

    public record ReturnResponse(UUID orderId, UUID paymentId, String outcome, OrderState orderState) {}

    private final OrderPaymentService payments;
    private final OrderVnPayProperties vnpay;

    @PostMapping("/api/orders/{orderId}/payments/vnpay")
    public ResponseEntity<PaymentLinkResponse> create(@PathVariable UUID orderId, HttpServletRequest request) {
        OrderPaymentService.PaymentLink link = payments.createVnPay(orderId, CurrentUser.require(), clientIp(request));
        return ResponseEntity.status(link.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new PaymentLinkResponse(link.paymentId(), link.paymentUrl(), link.amount(), link.expiresAt()));
    }

    @GetMapping("/api/orders/payments/vnpay/return")
    public ReturnResponse vnpayReturn(@RequestParam Map<String, String> query) {
        if (!vnpay.configured()) throw ApiException.unavailable("PAYMENT_PROVIDER_UNAVAILABLE", "Payment provider is not configured");
        if (!(VnPayCallback.parse(query, vnpay) instanceof VnPayCallback.Parsed.Valid valid)) throw invalidCallback();
        OrderPaymentService.CallbackResult result = payments.handle(valid.callback());
        return switch (result.rspCode()) {
            case OrderPaymentService.CONFIRMED, OrderPaymentService.ALREADY_PROCESSED ->
                    new ReturnResponse(result.orderId(), result.paymentId(), result.outcome(), result.orderState());
            case OrderPaymentService.NOT_FOUND -> throw new ApiException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found", null);
            default -> throw invalidCallback();
        };
    }

    /** VNPay always gets HTTP 200 with its own RspCode; a non-2xx answer would only make it retry. */
    @GetMapping("/api/orders/payments/vnpay/ipn")
    public Map<String, String> vnpayIpn(@RequestParam Map<String, String> query) {
        if (!vnpay.configured()) return rsp(OrderPaymentService.UNKNOWN_ERROR, "Payment provider is not configured");
        VnPayCallback.Parsed parsed = VnPayCallback.parse(query, vnpay);
        if (parsed instanceof VnPayCallback.Parsed.Invalid invalid) {
            return invalid.rejection() == VnPayCallback.Rejection.BAD_SIGNATURE
                    ? rsp(OrderPaymentService.INVALID_SIGNATURE, "Invalid signature")
                    : rsp(OrderPaymentService.UNKNOWN_ERROR, "Invalid request");
        }
        try {
            OrderPaymentService.CallbackResult result = payments.handle(((VnPayCallback.Parsed.Valid) parsed).callback());
            return rsp(result.rspCode(), result.message());
        } catch (RuntimeException failed) {
            log.error("[ORDER_IPN_FAILED] {}", failed.getClass().getSimpleName(), failed);
            return rsp(OrderPaymentService.UNKNOWN_ERROR, "Unknown error");
        }
    }

    private static Map<String, String> rsp(String code, String message) {
        return Map.of("RspCode", code, "Message", message);
    }

    private static ApiException invalidCallback() {
        return ApiException.badRequest("INVALID_CALLBACK", "Invalid payment callback");
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",")[0].trim();
        String realIp = request.getHeader("X-Real-IP");
        return realIp != null && !realIp.isBlank() ? realIp.trim() : request.getRemoteAddr();
    }
}
