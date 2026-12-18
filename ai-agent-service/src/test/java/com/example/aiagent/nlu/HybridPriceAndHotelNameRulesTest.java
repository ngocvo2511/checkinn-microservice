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
                "xap xi 800k/dem", "khoảng tám trăm nghìn mỗi đêm", "Tầm 800K/đêm"))
            assertThat(PriceExpressions.approximate(sentence)).as(sentence).singleElement()
                    .satisfies(a -> assertThat(a.amount()).isEqualByComparingTo("800000"));
        // Accented "có" (has) / "tám" (eight) are not approximate words; dates and people are not prices.
        assertThat(PriceExpressions.approximate("Khách sạn có 800k/đêm không")).isEmpty();
        // v3 (08/12/2026): unaccented "co"/"chung" are not approximate words either ("co" = có), and only number words may
        // stand between the approximate word and the unit.
        assertThat(PriceExpressions.approximate("co 800k/dem")).isEmpty();
        assertThat(PriceExpressions.approximate("tim khach san o da lat co phong duoi hai trieu moi dem")).isEmpty();
        assertThat(PriceExpressions.approximate("co gia hai trieu moi dem")).isEmpty();
        assertThat(PriceExpressions.approximate("chung 2 trieu thi o nha trang co khong")).isEmpty();
        assertThat(PriceExpressions.approximate("Cần phòng cho tầm 3 người ở Đà Nẵng, 800k/đêm")).isEmpty();
        assertThat(PriceExpressions.approximate("tầm hai triệu mỗi đêm").getFirst().amount()).isEqualByComparingTo("2000000");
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
    // v3 (08/12/2026): the regex grammar no longer reads an approximate price; it yields (asks), so HYBRID sends the
    // sentence to the model and DETERMINISTIC asks. It never applies a range or a bound from such a sentence.
    @Test void regexYieldsOnApproximatePrices() {
        for (String sentence : List.of("Tìm khách sạn ở Nha Trang tầm 800k/đêm", "Tìm khách sạn ở Đà Lạt khoảng 1,5 triệu mỗi đêm",
                "tim khach san o da lat khoang 1,5 trieu moi dem", "Tìm khách sạn ở Huế giá cỡ 750 nghìn một đêm", "Tìm khách sạn ở Huế tầm 333k/đêm",
                "Tìm khách sạn ở Nha Trang tầm 800k", "Tìm khách sạn ở Nha Trang tầm 800k/đêm hoặc khoảng 1 triệu/đêm",
                "Tìm khách sạn ở Nha Trang tầm 800k/đêm, tối đa 1 triệu/đêm", "Phú Quốc tầm trên 2 triệu/đêm", "Hà Nội khoảng dưới 1,5 triệu một đêm"))
            assertThat(regex(sentence)).as(sentence).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice");
        assertThat(regex("Tìm khách sạn ở Nha Trang tầm 1 triệu 2 mỗi đêm")).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice");
    }
    // v3: the review bug. Unaccented "co" (có) was read as "cỡ" and any word before "triệu" as the amount, so the fast
    // path applied 1.6–2.4 million to "có phòng dưới hai triệu mỗi đêm". Never a range, never a bound from it.
    @Test void unaccentedCoIsNeverAnApproximatePriceOnTheFastPath() {
        for (String sentence : List.of("co gia hai trieu moi dem o vung tau khong",
                "toi co 1 trieu, tim ks o hue", "chung 2 trieu thi o nha trang co khong"))
            assertThat(regex(sentence)).as(sentence).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice");
        // v4 (decision 08/12/2026): "có phòng dưới hai triệu mỗi đêm" is the upper bound 2 million, still never a 1.6–2.4M range.
        assertThat(regex("tim khach san o da lat co phong duoi hai trieu moi dem")).containsEntry("maxPrice", "2000000").doesNotContainKeys("ASK", "minPrice");
    }
    // v4 (decision 08/12/2026): "dưới X/đêm" = maxPrice X on the fast path, the same path as "tối đa X".
    @Test void belowPerNightIsAnUpperBoundOnTheFastPath() {
        assertThat(regex("Nha Trang dưới 1 triệu/đêm")).containsEntry("maxPrice", "1000000").doesNotContainKeys("ASK", "minPrice");
        assertThat(regex("tim khach san o vung tau duoi 2 trieu/dem")).containsEntry("maxPrice", "2000000").doesNotContainKeys("ASK", "minPrice");
        assertThat(regex("Hà Nội giá dưới 1,5 triệu mỗi đêm")).containsEntry("maxPrice", "1500000").doesNotContainKeys("ASK", "minPrice");
        // Kept rules: no per-night scope, hedged "tầm dưới", a negated "không dưới", a star bound and min above max are asked.
        for (String sentence : List.of("Đà Nẵng dưới 1 triệu", "Huế tầm dưới 800k/đêm", "tam duoi 900k/dem o hue", "Nha Trang không dưới 800k/đêm",
                "Phòng dưới 3 sao ở Huế, tối đa 1 triệu/đêm", "Đà Lạt dưới 1 triệu/đêm, trên 2 triệu/đêm", "Huế dưới 0đ/đêm"))
            assertThat(regex(sentence)).as(sentence).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice", "starRatings");
        // The separate reference-price feature is unchanged.
        assertThat(regex("Tìm khách sạn ở Nha Trang giá tham khảo dưới 2 triệu")).containsEntry("maxPrice", "2000000").containsEntry("referencePriceExclusive", "true");
    }
    @Test void aPriceRangeWithMixedUnitsIsNotANegativeQuantity() {
        assertThat(regex("Tìm phòng ở Vũng Tàu 700k-1 triệu/đêm")).containsKey("ASK").doesNotContainKeys("minPrice", "maxPrice");
        assertThatThrownBy(() -> regex("Tìm phòng ở Huế cho -2 người lớn")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void regexExactBoundsAreUnchanged() {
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
        var both = check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Nha Trang", "Nha Trang") + ",\"minPrice\":" + slot(800000, "tầm 800k", false) + ",\"maxPrice\":" + slot(800000, "tầm 800k", false) + "}", "null", "[]"));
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
        var million = check("Ở Đà Lạt khoảng 1,5 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(1500000, "khoảng 1,5 triệu mỗi đêm", false) + "}", "null", "[]"));
        assertThat(decimal(million, "minPrice")).isEqualByComparingTo("1200000");
        assertThat(decimal(million, "maxPrice")).isEqualByComparingTo("1800000");
        var accentless = check("o da lat tam 333k/dem", draft("CRITERIA", "SEARCH", "{" + city("da lat", "da lat") + ",\"maxPrice\":" + slot(333000, "tam 333k/dem", false) + "}", "null", "[]"));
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
        assertThat(decimal(check(max, draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(1500000, "không quá 1,5 triệu", false) + "}", "null", "[]")), "maxPrice")).isEqualByComparingTo("1500000");
        // Direction word right before the span is read from the sentence.
        assertThat(decimal(check(max, draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(1500000, "1,5 triệu mỗi đêm", false) + "}", "null", "[]")), "maxPrice")).isEqualByComparingTo("1500000");
        assertThat(decimal(check("Ở Đà Lạt từ 1 triệu/đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"minPrice\":" + slot(1000000, "từ 1 triệu/đêm", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("1000000");
        assertThat(decimal(check("Ở Đà Lạt trên 1 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"minPrice\":" + slot(1000000, "trên 1 triệu", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("1000000");
        assertThat(decimal(check("Ở Đà Lạt ít nhất 700k/đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"minPrice\":" + slot(700000, "ít nhất 700k", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("700000");
        assertThat(decimal(check("Ở Đà Lạt 2 triệu mỗi đêm trở xuống", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(2000000, "2 triệu mỗi đêm", false) + "}", "null", "[]")), "maxPrice")).isEqualByComparingTo("2000000");
        assertThat(decimal(check("Ở Đà Lạt 1 triệu/đêm trở lên", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"minPrice\":" + slot(1000000, "1 triệu/đêm trở lên", false) + "}", "null", "[]")), "minPrice")).isEqualByComparingTo("1000000");
    }
    @Test void reversedOrMissingDirectionIsRejected() {
        assertThat(check("Ở Đà Lạt từ 1 triệu/đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(1000000, "từ 1 triệu/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt tối đa 1 triệu/đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"minPrice\":" + slot(1000000, "tối đa 1 triệu", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt 1 triệu/đêm trở lên", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(1000000, "1 triệu/đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt giá 1 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(1000000, "1 triệu mỗi đêm", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check("Ở Đà Lạt từ 500k trở xuống mỗi đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(500000, "từ 500k trở xuống", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        // v4 (decision 08/12/2026): "dưới X" right before the span is an upper bound, never a lower one.
        assertThat(check("Ở Đà Lạt dưới 1 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"maxPrice\":" + slot(1000000, "1 triệu mỗi đêm", false) + "}", "null", "[]")).kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(check("Ở Đà Lạt dưới 1 triệu mỗi đêm", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"minPrice\":" + slot(1000000, "dưới 1 triệu", false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
    }
    @Test void rangesNeedBothBoundsAndAnOrder() {
        String sentence = "Ở Huế giá từ 500 nghìn đến 1 triệu một đêm";
        String span = "từ 500 nghìn đến 1 triệu";
        var ok = check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + ",\"minPrice\":" + slot(500000, span, false) + ",\"maxPrice\":" + slot(1000000, span, false) + "}", "null", "[]"));
        assertThat(decimal(ok, "minPrice")).isEqualByComparingTo("500000");
        assertThat(decimal(ok, "maxPrice")).isEqualByComparingTo("1000000");
        var dash = check("Ở Huế 500k-1 triệu/đêm", draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + ",\"minPrice\":" + slot(500000, "500k-1 triệu", false) + ",\"maxPrice\":" + slot(1000000, "500k-1 triệu", false) + "}", "null", "[]"));
        assertThat(decimal(dash, "maxPrice")).isEqualByComparingTo("1000000");
        assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + ",\"maxPrice\":" + slot(1000000, span, false) + "}", "null", "[]")).reason()).isEqualTo("PRICE_DIRECTION");
        assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + ",\"minPrice\":" + slot(1000000, span, false) + ",\"maxPrice\":" + slot(500000, span, false) + "}", "null", "[]")).reason()).isEqualTo("NUMBER_MISMATCH");
        // Written min > max: nothing applied (the criteria validator refuses it).
        var reversed = check("Ở Huế giá từ 2 triệu đến 1 triệu một đêm", draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + ",\"minPrice\":" + slot(2000000, "từ 2 triệu đến 1 triệu", false)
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
            // v4-r5 guard B: a reviewed destination named in the sentence is reported too (otherwise asked again).
            String place = entry.getKey().contains("Đà Lạt") ? "Đà Lạt" : entry.getKey().contains("Huế") ? "Huế" : null;
            var o = check(entry.getKey(), draft("CRITERIA", "SEARCH", "{" + (place == null ? "" : city(place, place) + ",") + "\"hotelName\":" + slot(entry.getValue(), entry.getValue(), false) + "}", "null", "[]"));
            assertThat(o.kind()).as(entry.getKey()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
            assertThat(value(o, "hotelName")).as(entry.getKey()).isEqualTo(entry.getValue());
        }
        var withNoun = check("Tìm khách sạn Mường Thanh ở Đà Lạt", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + ",\"hotelName\":" + slot("Khách sạn Mường Thanh", "khách sạn Mường Thanh", false) + "}", "null", "[]"));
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
        var o = check("Tìm khách sạn ở Nha Trang tầm 800k/đêm", draft("CRITERIA", "SEARCH", "{" + city("Nha Trang", "Nha Trang") + ",\"maxPrice\":" + slot(800000, "tầm 800k/đêm", false) + "}", "null", "[]"));
        var next = SearchCriteriaState.empty().update(o.patch(), CLOCK);
        assertThat(next.confirmed("minPrice").decimalValue()).isEqualByComparingTo("640000");
        assertThat(next.confirmed("maxPrice").decimalValue()).isEqualByComparingTo("960000");
    }

    // --- v3 validator rules -------------------------------------------------------------------------------------------
    @Test void unaccentedCoOrChungNeverMakeARangeFromAModelValue() {
        String sentence = "tim khach san o da lat co phong duoi hai trieu moi dem";
        for (String span : List.of("co phong duoi hai trieu moi dem", "hai trieu moi dem", "duoi hai trieu"))
            for (String field : List.of("maxPrice", "minPrice")) {
                var o = check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "da lat") + ",\"" + field + "\":" + slot(2000000, span, false) + "}", "null", "[]"));
                if (field.equals("maxPrice")) { // v4: "dưới hai triệu" = maxPrice 2.000.000 only, never a range
                    assertThat(o.kind()).as(span + field).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
                    assertThat(o.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("2000000");
                    assertThat(o.patch()).doesNotContainKey("minPrice");
                } else {
                    assertThat(o.kind()).as(span + field).isEqualTo(ExtractionValidator.Kind.REJECTED);
                    assertThat(o.patch()).isEmpty();
                }
            }
        var gia = check("co gia hai trieu moi dem", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(2000000, "co gia hai trieu moi dem", false) + "}", "null", "[]"));
        assertThat(gia.reason()).isEqualTo("PRICE_DIRECTION");
        var omitted = check("toi co 1 trieu, tim ks o hue", draft("CRITERIA", "SEARCH", "{" + city("Huế", "hue") + "}", "null", "[]"));
        assertThat(omitted.reason()).isEqualTo("UNREPORTED_PRICE"); // a stated amount is never dropped silently
    }
    @Test void anApproximateWordBeforeADirectionWordIsNeitherARangeNorABound() {
        var o = check("Phú Quốc tầm trên 2 triệu/đêm", draft("CRITERIA", "SEARCH", "{\"minPrice\":" + slot(2000000, "trên 2 triệu/đêm", false) + "}", "null", "[]"));
        assertThat(o.reason()).isEqualTo("PRICE_CONFLICT");
        assertThat(check("Hà Nội khoảng dưới 1,5 triệu một đêm", draft("CRITERIA", "SEARCH", "{\"maxPrice\":" + slot(1500000, "khoảng dưới 1,5 triệu", false) + "}", "null", "[]")).patch()).isEmpty();
        assertThat(PriceExpressions.hedgedDirection("Ở Huế tầm này giá tối đa 1 triệu/đêm")).isFalse();
    }
    @Test void amenityMislabelledAsOtherIsNeverSilentlyDropped() {
        for (var entry : Map.of("Khách sạn ở Đà Nẵng có view biển", "có view biển", "Ở Nha Trang gần biển, đi nghỉ dưỡng", "gần biển",
                "Đi Đà Lạt cho yên tĩnh, khách sạn có bể bơi", "có bể bơi", "Đi Vũng Tàu ngắm biển, cần phòng nhìn ra biển", "phòng nhìn ra biển").entrySet()) {
            var o = check(entry.getKey(), draft("CRITERIA", "SEARCH", "{" + city("Đà Nẵng", "Đà Nẵng") + "}", "null",
                    "[{\"span\":\"" + entry.getValue() + "\",\"category\":\"OTHER\"}]"));
            assertThat(o.patch()).as(entry.getKey()).isEmpty();
            assertThat(o.kind()).as(entry.getKey()).isIn(ExtractionValidator.Kind.REJECTED, ExtractionValidator.Kind.UNSUPPORTED);
        }
    }
    @Test void priceWordsReportedBothAsAPriceAndAsUnsupportedAreAskedAgain() {
        String sentence = "Tìm ks ở Hà Nội giá dưới 1 triệu mỗi đêm"; // ADV1-014 live draft shape (v3 DEV run)
        var o = check(sentence, draft("CRITERIA", "SEARCH", "{" + city("Hà Nội", "Hà Nội") + ",\"maxPrice\":" + slot(1000000, "dưới 1 triệu", false) + "}", "null",
                "[{\"span\":\"giá dưới 1 triệu mỗi đêm\",\"category\":\"AMENITY\"}]"));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(o.reason()).isEqualTo("SELF_CONTRADICTION");
        assertThat(o.patch()).isEmpty();
        // A real amenity next to a price is still refused atomically, and a write action keeps its refusal.
        var amenity = check("Tìm ks ở Hà Nội dưới 1 triệu mỗi đêm có bể bơi", draft("CRITERIA", "SEARCH", "{" + city("Hà Nội", "Hà Nội") + ",\"maxPrice\":" + slot(1000000, "dưới 1 triệu", false) + "}", "null",
                "[{\"span\":\"có bể bơi\",\"category\":\"AMENITY\"}]"));
        assertThat(amenity.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
    }
    @Test void tripPurposeReportedAsOtherIsIgnoredAndTheRestApplied() {
        var o = check("Muốn lên Đà Lạt hóng mát, tìm khách sạn", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + "}", "null",
                "[{\"span\":\"hóng mát\",\"category\":\"OTHER\"}]"));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(value(o, "cityName")).isEqualTo("Đà Lạt");
        // A real amenity next to a purpose keeps the atomic rule.
        var pool = check("Đi Đà Lạt nghỉ dưỡng, khách sạn có hồ bơi", draft("CRITERIA", "SEARCH", "{" + city("Đà Lạt", "Đà Lạt") + "}", "null",
                "[{\"span\":\"nghỉ dưỡng\",\"category\":\"OTHER\"},{\"span\":\"có hồ bơi\",\"category\":\"AMENITY\"}]"));
        assertThat(pool.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(pool.unsupported()).containsExactly(HybridExtraction.UnsupportedCategory.AMENITY);
    }
    @Test void groupPhraseNextToTheSpanMakesAnAdultsProposal() {
        for (var entry : Map.of("Hai vợ chồng tìm phòng ở Vũng Tàu", "Hai", "cuoi tuan nay 2 vo chong di vung tau", "2",
                "Hai vợ chồng tìm phòng ở Huế", "Hai vợ chồng").entrySet())
            for (boolean inferred : List.of(true, false)) {
                // v6 (decision 08/12/2026): the weekend of the teencode sentence must be reported too (here by the stay).
                String stay = entry.getKey().startsWith("cuoi tuan") ? "{\"kind\":\"RELATIVE\",\"span\":\"cuoi tuan nay\",\"relative\":\"THIS_WEEKEND\"}" : "null";
                // v4-r5 guard B: the destination is reported too.
                String place = entry.getKey().contains("Vũng Tàu") ? "Vũng Tàu" : entry.getKey().contains("Huế") ? "Huế" : "vung tau";
                var o = check(entry.getKey(), draft("CRITERIA", "SEARCH", "{" + city(place, place) + ",\"adults\":" + slot(2, entry.getValue(), inferred) + "}", stay, "[]"));
                assertThat(o.kind()).as(entry.getKey() + inferred).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
                assertThat(origin(o, "adults")).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
            }
        // ... and left out, it is asked again (UNREPORTED_DATE), the adults proposal included.
        assertThat(check("cuoi tuan nay 2 vo chong di vung tau", draft("CRITERIA", "SEARCH", "{" + city("vung tau", "vung tau") + ",\"adults\":" + slot(2, "2", true) + "}", "null", "[]")).reason())
                .isEqualTo(ExtractionValidator.UNREPORTED_DATE);
        // Decision 08/12/2026: "một mình" / "mình tôi" = adults 1, a proposal; any other value is refused.
        for (String sentence : List.of("Mình đi công tác một mình ở Hà Nội", "Mình tôi đi Huế"))
            for (String span : List.of(sentence.contains("một mình") ? "một mình" : "Mình tôi")) {
                String place = sentence.contains("Hà Nội") ? "Hà Nội" : "Huế"; // v4-r5 guard B: reported too
                var one = check(sentence, draft("CRITERIA", "SEARCH", "{" + city(place, place) + ",\"adults\":" + slot(1, span, true) + "}", "null", "[]"));
                assertThat(origin(one, "adults")).as(sentence).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
                assertThat(check(sentence, draft("CRITERIA", "SEARCH", "{\"adults\":" + slot(2, span, true) + "}", "null", "[]")).reason()).isEqualTo("INFERRED_OCCUPANCY");
            }
        // A number alone, or adults the sentence never mentions, is still refused.
        assertThat(check("Hôm nay cần phòng ở Đà Nẵng", draft("CRITERIA", "SEARCH", "{\"adults\":" + slot(1, "Hôm nay cần phòng", true) + "}", "null", "[]")).reason()).isEqualTo("INFERRED_OCCUPANCY");
        assertThat(check("Tìm 2 phòng ở Huế", draft("CRITERIA", "SEARCH", "{\"adults\":" + slot(2, "2", false) + "}", "null", "[]")).reason()).isEqualTo("NUMBER_MISMATCH");
    }
    @Test void aDayPhraseInsideAWholeSentenceSpanIsComputedByCode() {
        var o = check("Ngày mai mình đến Huế, ở 3 đêm", draft("CRITERIA", "SEARCH", "{" + city("Huế", "Huế") + "}",
                "{\"kind\":\"RELATIVE\",\"span\":\"Ngày mai mình đến Huế, ở 3 đêm\",\"relative\":\"TOMORROW\",\"nights\":3,\"nightsSpan\":\"3 đêm\"}", "[]"));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(value(o, "checkIn")).isEqualTo(LocalDate.now(CLOCK.withZone(RelativeDateResolver.ZONE)).plusDays(1).toString());
        // Still never from a place name, a bare/part-of-day "mai" inside a longer span, or two different days.
        for (String span : List.of("Mình tới Mai Châu", "tối mai đi Mai Châu", "hôm nay hoặc ngày mai"))
            assertThat(RelativeDateResolver.expresses(RelativeDateResolver.Relative.TOMORROW, null, ExtractionValidator.normalize(span))).as(span).isFalse();
        assertThat(check("Ngày kia nhận phòng ở Phú Quốc", draft("CRITERIA", "SEARCH", "{}",
                "{\"kind\":\"RELATIVE\",\"span\":\"Ngày kia nhận phòng ở Phú Quốc\",\"relative\":\"TOMORROW\"}", "[]")).reason()).isEqualTo("DATE_MISMATCH");
    }
    @Test void anEmptySpanSlotIsDroppedNotTheWholeDraft() {
        // v4-r5 guard B: the destination "Huế" is reported by the draft (a dropped one is asked again).
        var draft = HybridExtraction.parse("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false},\"hotelName\":{\"value\":\"Bình Minh\",\"span\":\"Bình Minh\",\"inferred\":false},"
                + "\"children\":{\"value\":0,\"span\":\"\",\"inferred\":false},\"rooms\":{\"value\":0,\"span\":\"\",\"inferred\":false},"
                + "\"starRatings\":{\"value\":[1],\"span\":\"\",\"inferred\":false}},\"stay\":null,\"unsupported\":[]}");
        assertThat(draft.slots()).containsOnlyKeys("cityName", "hotelName");
        var o = ExtractionValidator.validate(draft, "Tìm nhà nghỉ Bình Minh ở Huế", SearchCriteriaState.empty(), CLOCK);
        assertThat(o.patch()).containsOnlyKeys("cityName", "hotelName");
        // Dropping an empty-span price is the same as omitting it: the stated price is refused, never lost.
        var price = HybridExtraction.parse("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false},\"maxPrice\":{\"value\":900000,\"span\":\" \",\"inferred\":false}},\"stay\":null,\"unsupported\":[]}");
        assertThat(ExtractionValidator.validate(price, "Ở Huế mỗi đêm không quá 900 nghìn", SearchCriteriaState.empty(), CLOCK).reason()).isEqualTo("UNREPORTED_PRICE");
        // An empty stay or unsupported span still invalidates the draft.
        assertThatThrownBy(() -> HybridExtraction.parse("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"\",\"relative\":\"TOMORROW\"},\"unsupported\":[]}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void anEmailAddressIsNotAPrivilegedLink() {
        assertThat(VietnameseSecurityPreflight.refused("Email mình là khach.v2@example.invalid, tìm phòng ở Vũng Tàu ngày kia")).isFalse();
        assertThat(VietnameseSecurityPreflight.refused("Xem www.example.invalid giúp mình")).isTrue();
        assertThat(VietnameseSecurityPreflight.refused("Mở example.invalid/admin")).isTrue();
    }

    // --- prompt v2-r5 ------------------------------------------------------------------------------------------------
    @Test void promptR5StatesTheLiveEvalRulesAndCarriesNoExampleValues() {
        var request = HybridExtraction.request("Tìm ở Huế", LocalDate.of(2026, 12, 7), null);
        String prompt = ((dev.langchain4j.data.message.SystemMessage) request.messages().getFirst()).text();
        assertThat(HybridExtraction.PROMPT_REVISION).isEqualTo("v2-r5");
        assertThat(prompt).contains("never copy values or words from these instructions", "never add the other date",
                "never compute a range or choose a bound yourself", "a place after ở/tại/đến/đi/ra/về/vào is cityName, never hotelName",
                "still extract every supported slot", "masked [SĐT]/[EMAIL]",
                // r3 (live-eval v2 §6, decisions 3-4 of 08/12/2026)
                "Never return a slot with an empty span", "its span is the whole group phrase", "return no adults, children or rooms",
                "stay.span is only the words of the date expression itself", "OTHER is only the trip purpose or inspiration",
                "never a hotel attribute or a place", "use AMENITY or DISTANCE", "một mình, mình tôi",
                // r4 (v3 DEV run): a pronoun is not a people count; a lower bound has no maxPrice
                "are not a people count: return no adults for them", "minPrice only (no maxPrice)",
                "are the search itself, never unsupported");
        // No concrete example value a model could copy (v1 DEV: invented maxPrice/starRatings, checkOut).
        assertThat(prompt).doesNotContainPattern("[0-9]{2,}").doesNotContain("hai vợ chồng");
        assertThat(request.responseFormat().jsonSchema().name()).isEqualTo("vietnamese_read_extraction_v2"); // schema unchanged
    }
}
