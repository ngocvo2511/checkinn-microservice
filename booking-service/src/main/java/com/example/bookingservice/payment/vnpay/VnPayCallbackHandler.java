package com.example.bookingservice.payment.vnpay;

import com.example.bookingservice.payment.enums.PaymentMethod;
import com.example.bookingservice.payment.repository.PaymentRepository;
import com.example.bookingservice.payment.service.PaymentService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Verifies a VNPay return or IPN query once, the same way for both, before any payment state is touched. */
@Component
@RequiredArgsConstructor
public class VnPayCallbackHandler {
    public enum Rejection { NOT_CONFIGURED, BAD_SIGNATURE, MALFORMED, NOT_FOUND, WRONG_AMOUNT }

    public sealed interface Result {
        record Handled(PaymentService.CallbackOutcome outcome) implements Result {}
        record Rejected(Rejection rejection) implements Result {}
    }

    private static final DateTimeFormatter PAY_DATE = DateTimeFormatter.ofPattern("uuuuMMddHHmmss")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final ZoneOffset VNPAY_OFFSET = ZoneOffset.ofHours(7);

    private final PaymentService paymentService;
    private final VnPayProperties properties;
    private final PaymentRepository paymentRepository;

    /** Exceptions from applying a verified callback propagate; each endpoint maps them to its own response format. */
    public Result handle(Map<String, String> query) {
        if (isBlank(properties.getHashSecret()) || isBlank(properties.getTmnCode())) return rejected(Rejection.NOT_CONFIGURED);
        if (!validSignature(query)) return rejected(Rejection.BAD_SIGNATURE);

        String orderId = query.get("vnp_TxnRef");
        String responseCode = query.get("vnp_ResponseCode");
        String transactionNo = query.get("vnp_TransactionNo");
        String amount = query.get("vnp_Amount");
        String transactionStatus = query.get("vnp_TransactionStatus");
        if (!properties.getTmnCode().equals(query.get("vnp_TmnCode"))
                || orderId == null || orderId.isBlank()
                || responseCode == null || !responseCode.matches("[0-9]{2}")
                || transactionStatus == null || !transactionStatus.matches("[0-9]{2}")
                || amount == null || !amount.matches("[0-9]{1,12}")
                || transactionNo == null || !transactionNo.matches("[0-9]{1,15}")
                || ("00".equals(responseCode) && (!"00".equals(transactionStatus) || "0".equals(transactionNo)))) {
            return rejected(Rejection.MALFORMED);
        }
        Instant transactionAt = null;
        String payDate = query.get("vnp_PayDate");
        if (payDate != null) {
            if (!payDate.matches("[0-9]{14}")) return rejected(Rejection.MALFORMED);
            try {
                transactionAt = LocalDateTime.parse(payDate, PAY_DATE).toInstant(VNPAY_OFFSET);
            } catch (DateTimeException invalidDate) {
                return rejected(Rejection.MALFORMED);
            }
        }
        var payment = paymentRepository.findByVnpayOrderId(orderId).orElse(null);
        if (payment == null || payment.getMethod() != PaymentMethod.VNPAY) return rejected(Rejection.NOT_FOUND);
        if (payment.getAmount() == null || payment.getAmount().signum() <= 0
                || new BigDecimal(amount).compareTo(payment.getAmount().multiply(BigDecimal.valueOf(100))) != 0) {
            return rejected(Rejection.WRONG_AMOUNT);
        }
        return new Result.Handled(paymentService.handleVnPayCallback(orderId, responseCode, transactionNo, transactionAt));
    }

    private boolean validSignature(Map<String, String> query) {
        String secureHash = query.get("vnp_SecureHash");
        Map<String, String> signed = new HashMap<>(query);
        signed.remove("vnp_SecureHash");
        signed.remove("vnp_SecureHashType");
        String expected = VnPayUtil.hmacSHA512(properties.getHashSecret(), VnPayUtil.buildQuery(signed));
        return secureHash != null && MessageDigest.isEqual(
                secureHash.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII));
    }

    private static Result rejected(Rejection rejection) {
        return new Result.Rejected(rejection);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
