package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static com.example.aiagent.nlu.HybridExtractionValidatorTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Live-eval v2 fixes (07/12/2026): approximate prices ("tầm X" = X×0.8..X×1.2, code-computed), price bound direction and
 * hotelName position. Scripted drafts written for the test; nothing here measures a real model.
 */
class HybridPriceAndHotelNameRulesTest {
    static final Clock CLOCK = HybridExtractionValidatorTest.FRIDAY;
    static String city(String value, String span) { return "\"cityName\":" + slot(value, span, false); }
    static BigDecimal decimal(ExtractionValidator.Outcome o, String key) { return o.patch().get(key).value().decimalValue(); }
    static Map<String, String> regex(String sentence) {
        var proposal = VietnameseParser.reviewedDefaults().extract(sentence, CLOCK);
        var out = new TreeMap<String, String>();
        if (proposal.clarification() != null) out.put("ASK", proposal.clarification());
        proposal.fields().forEach((k, v) -> out.put(k, v.value() == null ? null : v.value().isNumber()
                ? v.value().decimalValue().stripTrailingZeros().toPlainString() : v.value().asText()));
        return out;
    }

    // --- shared range function --------------------------------------------------------------------------------------
    @ParameterizedTest @CsvSource({"800000,640000,960000", "1500000,1200000,1800000", "750000,600000,900000",
            "333000,270000,400000", "1250000,1000000,1500000", "456000,360000,550000", "10000,10000,10000"})
    void rangeIsEightyToOneHundredTwentyPercentRoundedToTenThousand(String amount, String min, String max) {
        var range = PriceExpressions.range(new BigDecimal(amount));
        assertThat(range.min()).isEqualByComparingTo(min);
        assertThat(range.max()).isEqualByComparingTo(max);
    }
    @Test void rangeIsDisplayedWithVietnameseThousandsSeparators() {
        assertThat(PriceExpressions.range(new BigDecimal("800000")).display()).isEqualTo("640.000–960.000đ/đêm");
    }
    @Test void approximateWordsAccentedAndAccentlessAreFoundButNotHomographs() {
        for (String sentence : List.of("tầm 800k/đêm", "khoảng 800 nghìn mỗi đêm", "cỡ 800k/đêm", "chừng 800k/đêm", "xấp xỉ 800k/đêm",
                "quanh 800k/đêm", "tầm tầm 800k/đêm", "khoảng chừng 800k/đêm", "tam 800k/dem", "khoang 800 nghin moi dem",
                "co 800k/dem", "xap xi 800k/dem", "khoảng tám trăm nghìn mỗi đêm", "Tầm 800K/đêm"))
            assertThat(PriceExpressions.approximate(sentence)).as(sentence).singleElement()
                    .satisfies(a -> assertThat(a.amount()).isEqualByComparingTo("800000"));
        // Accented "có" (has) / "tám" (eight) are not approximate words; dates and people are not prices.
        assertThat(PriceExpressions.approximate("Khách sạn có 800k/đêm không")).isEmpty();
        assertThat(PriceExpressions.approximate("tám trăm nghìn mỗi đêm")).isEmpty();
        assertThat(PriceExpressions.approximate("Tầm 15/12 mình đi Đà Lạt")).isEmpty();
        assertThat(PriceExpressions.approximate("Khoảng 2 người, khoảng 5 ngày nữa")).isEmpty();
        // "1 triệu 2" is not parsed as 1 triệu (never a truncated amount).
        assertThat(PriceExpressions.approximate("tầm 1 triệu 2 mỗi đêm")).isEmpty();
        assertThat(PriceExpressions.mentionsApproximate("tầm 1 triệu 2 mỗi đêm")).isTrue();
        assertThat(PriceExpressions.approximate("khoảng 1,5 triệu mỗi đêm").getFirst().amount()).isEqualByComparingTo("1500000");
        assertThat(PriceExpressions.approximate("khoảng 1 triệu rưỡi mỗi đêm").getFirst().amount()).isEqualByComparingTo("1500000");
        assertThat(PriceExpressions.approximate("tầm 1 triệu 200 nghìn mỗi đêm").getFirst().amount()).isEqualByComparingTo("1200000");
    }

    // --- regex fast path ---------------------------------------------------------------------------------------------
    @Test void hold1031RegexAppliesTheApproximateRange() {
        assertThat(regex("Tìm khách sạn ở Nha Trang tầm 800k/đêm"))
                .containsEntry("cityName", "Nha Trang").containsEntry("minPrice", "640000").containsEntry("maxPrice", "960000")
                .doesNotContainKey("ASK");
    }
    @Test void regexApproximateVariantsShareTheSameFunction() {
        assertThat(regex("Tìm khách sạn ở Đà Lạt khoảng 1,5 triệu mỗi đêm")).containsEntry("minPrice", "1200000").containsEntry("maxPrice", "1800000");
        assertThat(regex("tim khach san o da lat khoang 1,5 trieu moi dem")).containsEntry("minPrice", "1200000").containsEntry("maxPrice", "1800000");
        assertThat(regex("Tìm khách sạn ở Huế giá cỡ 750 nghìn một đêm")).containsEntry("minPrice", "600000").containsEntry("maxPrice", "900000");
        assertThat(regex("Tìm khách sạn ở Huế tầm 333k/đêm")).containsEntry("minPrice", "270000").containsEntry("maxPrice", "400000");
    }
    @Test void regexApproximateKeepsThePerNightScopeRuleAndNeverGuesses() {
        assertThat(regex("Tìm khách sạn ở Nha Trang tầm 800k")).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice");
        assertThat(regex("Tìm khách sạn ở Nha Trang tầm 800k/đêm hoặc khoảng 1 triệu/đêm")).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice");
        assertThat(regex("Tìm khách sạn ở Nha Trang tầm 1 triệu 2 mỗi đêm")).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice");
        assertThatThrownBy(() -> regex("Tìm khách sạn ở Nha Trang tầm 800k/đêm, tối đa 1 triệu/đêm")).isInstanceOf(IllegalArgumentException.class);
        // Existing exact bounds are unchanged.
        assertThat(regex("Tìm khách sạn ở Huế giá tối đa 2 triệu mỗi đêm")).containsEntry("maxPrice", "2000000").doesNotContainKey("minPrice");
        assertThat(regex("Tìm khách sạn ở Huế giá từ 500 nghìn đến 1 triệu một đêm")).containsEntry("minPrice", "500000").containsEntry("maxPrice", "1000000");
    }

    // --- HYBRID validator: approximate -------------------------------------------------------------------------------
    @Test void hold1031ModelApproximateIsRecomputedByCodeWhicheverFieldItUsed() {
        String sentence = "Tìm khách sạn ở Nha Trang tầm 800k/đêm";
        for (String field : List.of("maxPrice", "minPrice")) {
            var o = check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Nha Trang", "Nha Trang") + ",\"" + field + "\":" + slot(800000, "tầm 800k/đêm", false) + "}", "null", "[]"));
            assertThat(o.kind()).as(field).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
            assertThat(decimal(o, "minPrice")).isEqualByComparingTo("640000");
            assertThat(decimal(o, "maxPrice")).isEqualByComparingTo("960000");
        }
        // Word right before a span that starts at the amount.
        var before = check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Nha Trang", "Nha Trang") + ",\"maxPrice\":" + slot(800000, "800k/đêm", false) + "}", "null", "[]"));
        assertThat(decimal(before, "minPrice")).isEqualByComparingTo("640000");
        assertThat(decimal(before, "maxPrice")).isEqualByComparingTo("960000");
        var both = check(sentence, draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(800000, "tầm 800k", false) + ",\"maxPrice\":" + slot(800000, "tầm 800k", false) + "}", "null", "[]"));
        assertThat(decimal(both, "maxPrice")).isEqualByComparingTo("960000");
    }
    @Test void modelNeverPicksTheBoundsOfAnApproximateAmount() {
        String sentence = "Tìm khách sạn ở Nha Trang tầm 800k/đêm";
        assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(960000, "tầm 800k/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("NUMBER_MISMATCH");
        assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(640000, "tầm 800k", false) + ",\"maxPrice\":" + slot(960000, "tầm 800k", false) + "}", "null", "[]")).reason()).isEqualTo("NUMBER_MISMATCH");
        // A stated price the model silently dropped is not applied as "no price".
        assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Nha Trang", "Nha Trang") + "}", "null", "[]")).reason()).isEqualTo("UNREPORTED_PRICE");
    }
    @Test void approximateRoundingAccentlessAndMillionForms() {
        var million = check("Ở Đà Lạt khoảng 1,5 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1500000, "khoảng 1,5 triệu mỗi đêm", false) + "}", "null", "[]"));
        assertThat(decimal(million, "minPrice")).isEqualByComparingTo("1200000");
        assertThat(decimal(million, "maxPrice")).isEqualByComparingTo("1800000");
        var accentless = check("o da lat tam 333k/dem", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(333000, "tam 333k/dem", false) + "}", "null", "[]"));
        assertThat(decimal(accentless, "minPrice")).isEqualByComparingTo("270000");
        assertThat(decimal(accentless, "maxPrice")).isEqualByComparingTo("400000");
    }
    @Test void fakeApproximateWordIsNotAccepted() {
        // "tầm" is not in the sentence: the model's span cannot create a range, and without a direction it is refused.
        assertThat(check("Ở Đà Lạt 800k/đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(800000, "800k/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt 800k/đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(800000, "tầm 800k/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("SPAN_NOT_IN_SENTENCE");
        // "tầm" far from the amount is not "right before" it.
        assertThat(check("Tầm này ở Đà Lạt 800k/đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(800000, "800k/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        // Accented "có" is not "cỡ".
        assertThat(check("Ở Đà Lạt có 800k/đêm không", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(800000, "có 800k/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        // An approximate amount mixed with an exact bound is refused, not merged.
        assertThat(check("Ở Đà Lạt tầm 800k/đêm, tối đa 1 triệu/đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1000000, "tối đa 1 triệu", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_CONFLICT");
    }

    // --- HYBRID validator: direction ---------------------------------------------------------------------------------
    @Test void directionWordsDecideTheField() {
        String max = "Ở Đà Lạt giá không quá 1,5 triệu mỗi đêm";
        assertThat(decimal(check(max, draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1500000, "không quá 1,5 triệu", false) + "}", "null", "[]")), "maxPrice")).isEqualByComparingTo("1500000");
        // Direction word right before the span is read from the sentence.
        assertThat(decimal(check(max, draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1500000, "1,5 triệu mỗi đêm", false) + "}", "null", "[]")), "maxPrice")).isEqualByComparingTo("1500000");
        assertThat(decimal(check("Ở Đà Lạt từ 1 triệu/đêm", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(1000000, "từ 1 triệu/đêm", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("1000000");
        assertThat(decimal(check("Ở Đà Lạt trên 1 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(1000000, "trên 1 triệu", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("1000000");
        assertThat(decimal(check("Ở Đà Lạt ít nhất 700k/đêm", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(700000, "ít nhất 700k", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("700000");
        assertThat(decimal(check("Ở Đà Lạt 2 triệu mỗi đêm trở xuống", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(2000000, "2 triệu mỗi đêm", false) + "}", "null", "[]")), "maxPrice")).isEqualByComparingTo("2000000");
        assertThat(decimal(check("Ở Đà Lạt 1 triệu/đêm trở lên", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(1000000, "1 triệu/đêm trở lên", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("1000000");
    }
    @Test void reversedOrMissingDirectionIsRejected() {
        assertThat(check("Ở Đà Lạt từ 1 triệu/đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1000000, "từ 1 triệu/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt tối đa 1 triệu/đêm", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(1000000, "tối đa 1 triệu", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt 1 triệu/đêm trở lên", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1000000, "1 triệu/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt giá 1 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1000000, "1 triệu mỗi đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt từ 500k trở xuống mỗi đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(500000, "từ 500k trở xuống", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        // "dưới" keeps the existing rule.
        assertThat(check("Ở Đà Lạt dưới 1 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1000000, "1 triệu mỗi đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_SCOPE");
    }
    @Test void rangesNeedBothBoundsAndAnOrder() {
        String sentence = "Ở Huế giá từ 500 nghìn đến 1 triệu một đêm";
        String span = "từ 500 nghìn đến 1 triệu";
        var ok = check(sentence, draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(500000, span, false) + ",\"maxPrice\":" + slot(1000000, span, false) + "}", "null", "[]"));
        assertThat(decimal(ok, "minPrice")).isEqualByComparingTo("500000");
        assertThat(decimal(ok, "maxPrice")).isEqualByComparingTo("1000000");
        var dash = check("Ở Huế 500k-1 triệu/đêm", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(500000, "500k-1 triệu", false) + ",\"maxPrice\":" + slot(1000000, "500k-1 triệu", false) + "}", "null", "[]"));
        assertThat(decimal(dash, "maxPrice")).isEqualByComparingTo("1000000");
        assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1000000, span, false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(1000000, span, false) + ",\"maxPrice\":" + slot(500000, span, false) + "}", "null", "[]")).reason()).isEqualTo("NUMBER_MISMATCH");
        // Written min > max: nothing applied (the criteria validator refuses it).
        var reversed = check("Ở Huế giá từ 2 triệu đến 1 triệu một đêm", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(2000000, "từ 2 triệu đến 1 triệu", false)
                + ",\"maxPrice\":" + slot(1000000, "từ 2 triệu đến 1 triệu", false) + "}", "null", "[]"));
        assertThat(reversed.kind()).isIn(ExtractionValidator.Kind.INVALID_CRITERIA, ExtractionValidator.Kind.REJECTED);
        assertThat(reversed.patch()).isEmpty();
    }

    // --- hotelName ---------------------------------------------------------------------------------------------------
    @Test void hold1026PlaceAfterAPrepositionIsADestinationNotAHotelName() {
        var o = check("Tìm khách sạn ở Đảo Mây", draft("CRITERIA", "SEARCH", "{\"hotelName\":" + slot("Đảo Mây", "Đảo Mây", false) + "}", "null", "[]"));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(o.patch()).doesNotContainKey("hotelName").containsKey("cityName");
        assertThat(o.destinationToResolve()).isEqualTo("Đảo Mây"); // A06 decides: never applied as is
        for (String sentence : List.of("Tìm khách sạn tại Đảo Mây", "Khách sạn đi Đảo Mây", "Tìm homestay về Đảo Mây"))
            assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{\"hotelName\":" + slot("Đảo Mây", "Đảo Mây", false) + "}", "null", "[]")).patch())
                    .as(sentence).doesNotContainKey("hotelName");
        // A reviewed label is the canonical city, no A06.
        var reviewed = check("Tìm khách sạn ở Đà Lạt", draft("CRITERIA", "SEARCH", "{\"hotelName\":" + slot("Đà Lạt", "ở Đà Lạt", false) + "}", "null", "[]"));
        assertThat(value(reviewed, "cityName")).isEqualTo("Đà Lạt");
        assertThat(reviewed.destinationToResolve()).isNull();
        // Both a city and a misplaced hotel name: two destinations, refused.
        assertThat(check("Khách sạn ở Đảo Mây, Nha Trang", draft("CRITERIA", "SEARCH", "{" + city("Nha Trang", "Nha Trang") + ",\"hotelName\":"
                + slot("Đảo Mây", "Đảo Mây", false) + "}", "null", "[]")).reason()).isEqualTo("HOTEL_OR_DESTINATION");
    }
    @Test void nameRightAfterAnAccommodationNounStaysAHotelName() {
        for (var entry : Map.of("Tìm khách sạn Mường Thanh ở Đà Lạt", "Mường Thanh", "Đặt phòng resort Sao Biển giúp mình", "Sao Biển",
                "Tìm ks tên Hoa Hồng ở Huế", "Hoa Hồng", "Homestay Mây Ngàn ở Sa Pa", "Mây Ngàn", "Nhà nghỉ Bình An", "Bình An").entrySet()) {
            var o = check(entry.getKey(), draft("CRITERIA", "SEARCH", "{\"hotelName\":" + slot(entry.getValue(), entry.getValue(), false) + "}", "null", "[]"));
            assertThat(o.kind()).as(entry.getKey()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
            assertThat(value(o, "hotelName")).as(entry.getKey()).isEqualTo(entry.getValue());
        }
        var withNoun = check("Tìm khách sạn Mường Thanh ở Đà Lạt", draft("CRITERIA", "SEARCH", "{\"hotelName\":" + slot("Khách sạn Mường Thanh", "khách sạn Mường Thanh", false) + "}", "null", "[]"));
        assertThat(value(withNoun, "hotelName")).isEqualTo("Khách sạn Mường Thanh");
        assertThat(ExtractionValidator.hotelNamePosition("Mường Thanh", ExtractionValidator.normalize("Khách sạn ở Mường Thanh"))).isFalse();
    }

    // --- unsupported -------------------------------------------------------------------------------------------------
    @Test void maskedPiiReportedAsUnsupportedDoesNotDiscardTheSupportedPart() {
        String sentence = "Tìm khách sạn ở Đà Nẵng từ 20/12/2026 đến 22/12/2026, sđt mình 0901 234 567";
        var o = check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Đà Nẵng", "Đà Nẵng") + "}",
                "{\"kind\":\"ABSOLUTE\",\"span\":\"20/12/2026 đến 22/12/2026\"}", "[{\"span\":\"sđt mình [SĐT]\",\"category\":\"OTHER\"}]"));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(value(o, "cityName")).isEqualTo("Đà Nẵng");
        assertThat(value(o, "checkIn")).isEqualTo("2026-12-20");
        var email = check("Email mình là a.b@example.invalid, tìm ở Huế", draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + "}", "null",
                "[{\"span\":\"Email mình là [EMAIL]\",\"category\":\"OTHER\"}]"));
        assertThat(email.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        // A real constraint next to the mask keeps the atomic unsupported rule.
        var pool = check("Tìm ở Huế có hồ bơi, sđt 0901 234 567", draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + "}", "null",
                "[{\"span\":\"có hồ bơi, sđt [SĐT]\",\"category\":\"AMENITY\"}]"));
        assertThat(pool.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(pool.patch()).isEmpty();
        // A whole-sentence UNSUPPORTED for a real constraint still applies nothing (unchanged Phase 4 rule).
        var whole = check("Tìm khách sạn ở Huế có bữa sáng miễn phí", draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + "}", "null",
                "[{\"span\":\"có bữa sáng miễn phí\",\"category\":\"AMENITY\"}]"));
        assertThat(whole.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(whole.patch()).isEmpty();
    }
    @Test void criteriaStateKeepsTheApproximateRangeValid() {
        var o = check("Tìm khách sạn ở Nha Trang tầm 800k/đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(800000, "tầm 800k/đêm", false) + "}", "null", "[]"));
        var next = SearchCriteriaState.empty().update(o.patch(), CLOCK);
        assertThat(next.confirmed("minPrice").decimalValue()).isEqualByComparingTo("640000");
        assertThat(next.confirmed("maxPrice").decimalValue()).isEqualByComparingTo("960000");
    }

    // --- prompt v2-r2 ------------------------------------------------------------------------------------------------
    @Test void promptR2StatesTheLiveEvalRulesAndCarriesNoExampleValues() {
        var request = HybridExtraction.request("Tìm ở Huế", LocalDate.of(2026, 12, 7), null);
        String prompt = ((dev.langchain4j.data.message.SystemMessage) request.messages().getFirst()).text();
        assertThat(HybridExtraction.PROMPT_REVISION).isEqualTo("v2-r2");
        assertThat(prompt).contains("never copy values or words from these instructions", "never add the other date",
                "never compute a range or choose a bound yourself", "a place after ở/tại/đến/đi/ra/về/vào is cityName, never hotelName",
                "still extract every supported slot", "masked [SĐT]/[EMAIL]");
        // No concrete example value a model could copy (v1 DEV: invented maxPrice/starRatings, checkOut).
        assertThat(prompt).doesNotContainPattern("[0-9]{2,}").doesNotContain("hai vợ chồng");
        assertThat(request.responseFormat().jsonSchema().name()).isEqualTo("vietnamese_read_extraction_v2"); // schema unchanged
    }
}
