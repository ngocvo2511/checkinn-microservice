package com.example.bookingservice.payment.controller;

import com.example.bookingservice.payment.dto.CreatePaymentRequest;
import com.example.bookingservice.payment.dto.PaymentResponse;
import com.example.bookingservice.payment.service.PaymentService;
import com.example.bookingservice.payment.dto.VnPayInitResponse;
import com.example.bookingservice.api.ApiErrorSupport;
import com.example.bookingservice.payment.vnpay.VnPayCallbackHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
@Slf4j
public class PaymentController {

    private final PaymentService paymentService;
    private final VnPayCallbackHandler callbackHandler;

    @PostMapping
    @PreAuthorize("@bookingAccess.canPay(authentication, #request.bookingId)")
    public ResponseEntity<?> createPayment(@jakarta.validation.Valid @RequestBody CreatePaymentRequest request) {
        try {
            PaymentResponse payment = paymentService.createPayment(request);
            return ResponseEntity.status(HttpStatus.CREATED).body(payment);
        } catch (IllegalArgumentException e) {
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Payment cannot be created for this booking");
        }
    }

    @PostMapping("/vnpay/create")
    @PreAuthorize("@bookingAccess.canPay(authentication, #bookingId)")
    public ResponseEntity<?> createVnPay(@RequestParam java.util.UUID bookingId, @RequestHeader(value = "X-Forwarded-For", required = false) String xff, @RequestHeader(value = "X-Real-IP", required = false) String xRealIp) {
        try {
            String clientIp = xff != null ? xff.split(",")[0].trim() : (xRealIp != null ? xRealIp : null);
            VnPayInitResponse resp = paymentService.initVnPayPayment(bookingId, clientIp);
            return ResponseEntity.ok(resp);
        } catch (IllegalArgumentException e) {
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Payment cannot be created for this booking");
        }
    }

    @GetMapping("/vnpay/return")
    public ResponseEntity<?> vnpayReturn(@RequestParam Map<String, String> queryParams) {
        try {
            return switch (callbackHandler.handle(queryParams)) {
                case VnPayCallbackHandler.Result.Handled handled -> ResponseEntity.ok(handled.outcome().payment());
                case VnPayCallbackHandler.Result.Rejected rejected -> switch (rejected.rejection()) {
                    case NOT_CONFIGURED -> ApiErrorSupport.respond(503, "Payment provider is not configured");
                    case NOT_FOUND -> ApiErrorSupport.respond(404, "Payment not found");
                    case BAD_SIGNATURE, MALFORMED, WRONG_AMOUNT -> ApiErrorSupport.respond(400, "Invalid payment callback");
                };
            };
        } catch (IllegalArgumentException e) {
            return ApiErrorSupport.respond(404, "Payment not found");
        }
    }

    /** VNPay always gets HTTP 200 with its own RspCode; any other answer only makes it retry. */
    @GetMapping("/vnpay/ipn")
    public Map<String, String> vnpayIpn(@RequestParam Map<String, String> queryParams) {
        try {
            return switch (callbackHandler.handle(queryParams)) {
                case VnPayCallbackHandler.Result.Handled handled -> handled.outcome().replay()
                        ? ipn("02", "Order already confirmed") : ipn("00", "Confirm Success");
                case VnPayCallbackHandler.Result.Rejected rejected -> switch (rejected.rejection()) {
                    case BAD_SIGNATURE -> ipn("97", "Invalid signature");
                    case NOT_FOUND -> ipn("01", "Order not found");
                    case WRONG_AMOUNT -> ipn("04", "Invalid amount");
                    case NOT_CONFIGURED, MALFORMED -> ipn("99", "Invalid request");
                };
            };
        } catch (RuntimeException failed) {
            log.error("[VNPAY_IPN_FAILED] type: {}", failed.getClass().getSimpleName());
            return ipn("99", "Unknown error");
        }
    }

    private static Map<String, String> ipn(String rspCode, String message) {
        return Map.of("RspCode", rspCode, "Message", message);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@bookingAccess.canReadPayment(authentication, #id)")
    public ResponseEntity<?> getPayment(@PathVariable java.util.UUID id) {
        try {
            PaymentResponse payment = paymentService.getPayment(id);
            return ResponseEntity.ok(payment);
        } catch (IllegalArgumentException e) {
            return com.example.bookingservice.api.ApiErrorSupport.respond(404, "Payment not found");
        }
    }

    @GetMapping("/booking/{bookingId}")
    @PreAuthorize("@bookingAccess.canRead(authentication, #bookingId)")
    public ResponseEntity<?> getPaymentByBookingId(@PathVariable java.util.UUID bookingId) {
        try {
            PaymentResponse payment = paymentService.getPaymentByBookingId(bookingId);
            return ResponseEntity.ok(payment);
        } catch (IllegalArgumentException e) {
            return com.example.bookingservice.api.ApiErrorSupport.respond(404, "Payment not found");
        }
    }

    @PostMapping("/{id}/refund")
    @PreAuthorize("@bookingAccess.isAdmin(authentication)")
    public ResponseEntity<?> refundPayment(@PathVariable java.util.UUID id) {
        try {
            PaymentResponse payment = paymentService.refundPayment(id);
            return ResponseEntity.ok(payment);
        } catch (IllegalArgumentException e) {
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Payment cannot be refunded in its current state");
        }
    }

    @PostMapping("/{bookingId}/confirm")
    @PreAuthorize("@bookingAccess.canManage(authentication, #bookingId)")
    public ResponseEntity<?> confirmHotelPayment(@PathVariable java.util.UUID bookingId) {
        try {
            PaymentResponse payment = paymentService.confirmHotelPayment(bookingId);
            return ResponseEntity.ok(payment);
        } catch (IllegalArgumentException e) {
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Payment cannot be confirmed in its current state");
        }
    }

    // Legacy internal callback kept via gRPC server
}
