package com.example.orderservice.payment;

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

/** A VNPay return/IPN query whose signature and shape were verified the same way booking-service does. */
public record VnPayCallback(String txnRef, String responseCode, String transactionStatus, long providerAmount,
                            String transactionNo, String bankCode, Instant payDate) {

    public enum Rejection { BAD_SIGNATURE, MALFORMED }

    public sealed interface Parsed {
        record Valid(VnPayCallback callback) implements Parsed {}

        record Invalid(Rejection rejection) implements Parsed {}
    }

    private static final DateTimeFormatter PAY_DATE = DateTimeFormatter.ofPattern("uuuuMMddHHmmss")
            .withResolverStyle(ResolverStyle.STRICT);
    static final ZoneOffset VNPAY_ZONE = ZoneOffset.ofHours(7);

    public boolean success() {
        return "00".equals(responseCode) && "00".equals(transactionStatus);
    }

    public static Parsed parse(Map<String, String> query, OrderVnPayProperties properties) {
        String secureHash = query.get("vnp_SecureHash");
        Map<String, String> signed = new HashMap<>(query);
        signed.remove("vnp_SecureHash");
        signed.remove("vnp_SecureHashType");
        String expected = VnPayUtil.hmacSHA512(properties.hashSecret(), VnPayUtil.buildQuery(signed));
        if (secureHash == null || !MessageDigest.isEqual(secureHash.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII),
                expected.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII))) {
            return new Parsed.Invalid(Rejection.BAD_SIGNATURE);
        }

        String txnRef = query.get("vnp_TxnRef");
        String responseCode = query.get("vnp_ResponseCode");
        String status = query.get("vnp_TransactionStatus");
        String amount = query.get("vnp_Amount");
        String transactionNo = query.get("vnp_TransactionNo");
        if (!properties.tmnCode().equals(query.get("vnp_TmnCode"))
                || txnRef == null || txnRef.isBlank()
                || responseCode == null || !responseCode.matches("[0-9]{2}")
                || status == null || !status.matches("[0-9]{2}")
                || amount == null || !amount.matches("[0-9]{1,15}")
                || transactionNo == null || !transactionNo.matches("[0-9]{1,15}")
                || ("00".equals(responseCode) && (!"00".equals(status) || "0".equals(transactionNo)))) {
            return new Parsed.Invalid(Rejection.MALFORMED);
        }
        Instant payDate = null;
        String rawPayDate = query.get("vnp_PayDate");
        if (rawPayDate != null) {
            if (!rawPayDate.matches("[0-9]{14}")) return new Parsed.Invalid(Rejection.MALFORMED);
            try {
                payDate = LocalDateTime.parse(rawPayDate, PAY_DATE).toInstant(VNPAY_ZONE);
            } catch (DateTimeException invalid) {
                return new Parsed.Invalid(Rejection.MALFORMED);
            }
        }
        return new Parsed.Valid(new VnPayCallback(txnRef, responseCode, status, Long.parseLong(amount), transactionNo,
                query.get("vnp_BankCode"), payDate));
    }
}
