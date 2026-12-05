package com.example.orderservice.payment;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VnPayUtilTest {

    private static final OrderVnPayProperties PROPERTIES = new OrderVnPayProperties("TMN1", "secret", "https://pay.test", "https://r.test",
            "2.1.0", Duration.ofMinutes(15), Duration.ofMinutes(1));

    @Test
    void hmacSha512MatchesTheKnownVector() {
        assertThat(VnPayUtil.hmacSHA512("key", "The quick brown fox jumps over the lazy dog")).isEqualTo(
                "b42af09057bac1e2d41708e48a902e09b5ff7f12ab428a4fe86653c73dd248fb82f948a549f7b791a5b41915ee4d1ec3935357e4e2317250d0372afa2ebeeb3a");
    }

    @Test
    void queryIsSortedEncodedAndSkipsEmptyValues() {
        Map<String, String> params = new HashMap<>();
        params.put("vnp_TxnRef", "abc");
        params.put("vnp_Amount", "100");
        params.put("vnp_OrderInfo", "Thanh toan don hang");
        params.put("vnp_Empty", "");
        assertThat(VnPayUtil.buildQuery(params)).isEqualTo("vnp_Amount=100&vnp_OrderInfo=Thanh+toan+don+hang&vnp_TxnRef=abc");
    }

    @Test
    void datesUseTheVnPayFormat() {
        LocalDateTime now = LocalDateTime.of(2027, 1, 1, 7, 5, 9);
        assertThat(VnPayUtil.getCreateDate(now)).isEqualTo("20270101070509");
        assertThat(VnPayUtil.getExpireDate(now, 15)).isEqualTo("20270101072009");
    }

    private static Map<String, String> signed(Map<String, String> query, String secret) {
        Map<String, String> result = new HashMap<>(query);
        result.put("vnp_SecureHash", VnPayUtil.hmacSHA512(secret, VnPayUtil.buildQuery(query)));
        return result;
    }

    private static Map<String, String> success() {
        Map<String, String> query = new HashMap<>();
        query.put("vnp_TmnCode", "TMN1");
        query.put("vnp_TxnRef", "ref1");
        query.put("vnp_Amount", "500000000");
        query.put("vnp_ResponseCode", "00");
        query.put("vnp_TransactionStatus", "00");
        query.put("vnp_TransactionNo", "14000001");
        query.put("vnp_PayDate", "20270101071000");
        return query;
    }

    @Test
    void callbacksAreVerifiedBeforeTheyAreRead() {
        VnPayCallback.Parsed parsed = VnPayCallback.parse(signed(success(), "secret"), PROPERTIES);
        assertThat(parsed).isInstanceOfSatisfying(VnPayCallback.Parsed.Valid.class, valid -> {
            assertThat(valid.callback().success()).isTrue();
            assertThat(valid.callback().providerAmount()).isEqualTo(500_000_000L);
            assertThat(valid.callback().payDate()).isEqualTo(java.time.Instant.parse("2027-01-01T00:10:00Z"));
        });
        assertThat(VnPayCallback.parse(signed(success(), "other"), PROPERTIES))
                .isEqualTo(new VnPayCallback.Parsed.Invalid(VnPayCallback.Rejection.BAD_SIGNATURE));
        Map<String, String> wrongMerchant = success();
        wrongMerchant.put("vnp_TmnCode", "OTHER");
        assertThat(VnPayCallback.parse(signed(wrongMerchant, "secret"), PROPERTIES))
                .isEqualTo(new VnPayCallback.Parsed.Invalid(VnPayCallback.Rejection.MALFORMED));
        Map<String, String> successWithoutTransaction = success();
        successWithoutTransaction.put("vnp_TransactionNo", "0");
        assertThat(VnPayCallback.parse(signed(successWithoutTransaction, "secret"), PROPERTIES))
                .isEqualTo(new VnPayCallback.Parsed.Invalid(VnPayCallback.Rejection.MALFORMED));
    }

    @Test
    void theSignatureComparisonIgnoresHexCaseButNothingElse() {
        Map<String, String> upper = signed(success(), "secret");
        upper.put("vnp_SecureHash", upper.get("vnp_SecureHash").toUpperCase(java.util.Locale.ROOT));
        assertThat(VnPayCallback.parse(upper, PROPERTIES)).isInstanceOf(VnPayCallback.Parsed.Valid.class);

        Map<String, String> truncated = signed(success(), "secret");
        truncated.put("vnp_SecureHash", truncated.get("vnp_SecureHash").substring(1));
        assertThat(VnPayCallback.parse(truncated, PROPERTIES))
                .isEqualTo(new VnPayCallback.Parsed.Invalid(VnPayCallback.Rejection.BAD_SIGNATURE));
    }
}
