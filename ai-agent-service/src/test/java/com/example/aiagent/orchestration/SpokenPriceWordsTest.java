package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.*;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.util.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.PriceAndDayRangeFormatTest.*;
import static com.example.aiagent.orchestration.SpokenMillionCountAndDayTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Prices and counts written in words (scripted offline model, no provider, today is 2026-11-20):
 * <ul>
 *   <li>H: "1 triệu tư" was applied as 1.000.000 by the fast path; it asks, and the validator reads X triệu + one digit word as X,Y triệu;</li>
 *   <li>I: "800 nghìn một phòng", "từ một triệu", "tầm hai triệu" threw; words give the result of digits, or a question;</li>
 *   <li>J: "1 triệu 200 ngàn" and "1 triệu 200k" are "1 triệu 200 nghìn".</li>
 * </ul>
 */
class SpokenPriceWordsTest {
    final PriceAndDayRangeFormatTest h = new PriceAndDayRangeFormatTest();
    @BeforeEach void start() throws Exception { h.start(); }
    @AfterEach void close() throws Exception { h.close(); }
    static final VietnameseParser PARSER = VietnameseParser.reviewedDefaults();
    static final List<String> UNITS = List.of("không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín");
    /** 1–999 as spoken. */
    static String words(int n) {
        if (n >= 100) return UNITS.get(n / 100) + " trăm" + (n % 100 == 0 ? "" : n % 100 < 10 ? " lẻ " + UNITS.get(n % 10) : " " + words(n % 100));
        if (n < 10) return UNITS.get(n);
        String tens = n < 20 ? "mười" : UNITS.get(n / 10) + " mươi";
        return n % 10 == 0 ? tens : tens + " " + (n % 10 == 5 ? "lăm" : UNITS.get(n % 10));
    }
    /** The fast path: the applied values, or "ASK", or "THROW" (the turn answers INVALID_NLU). */
    static String fast(String sentence) {
        try {
            var p = PARSER.extract(VietnameseExtraction.literalUtterance(sentence), CLOCK);
            if (p.clarification() != null) return "ASK";
            var out = new TreeMap<String, String>();
            p.fields().forEach((k, c) -> { if (!k.equals("cityName")) out.put(k, c.value().isNumber() ? c.value().decimalValue().stripTrailingZeros().toPlainString() : c.value().isTextual() ? c.value().asText() : c.value().toString()); });
            return out.toString();
        } catch (IllegalArgumentException | DateTimeException refused) { return "THROW"; }
    }
    static String ascii(String text) { return VietnameseParser.normalize(text); }

    // ------------------------------------------------------------------ J
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"1 triệu 200 ngàn|1200000|true", "1 triệu 50 ngàn|1050000|true", "1 triệu 200k|1200000|false",
            "1 triệu 200 k|1200000|false", "1tr200k|1200000|false", "1tr 200k|1200000|false", "1tr50 ngàn|1050000|false", "1tr50 k|1050000|false", "1 triệu hai trăm ngàn|1200000|true"})
    void thousandsAfterMillions(String text, long amount, boolean fastReads) {
        String max = "tối đa " + text + "/đêm", near = "tầm " + text + "/đêm";
        String read = fast("Tìm " + HUE + max);
        if (fastReads) assertThat(read).isEqualTo("{maxPrice=" + amount + "}"); else assertThat(read).isIn("ASK", "{maxPrice=" + amount + "}");
        accepted(HUE + max, draft(price("MAX", max, amount)), Map.of("maxPrice", "" + amount));
        for (long wrong : new long[]{1_000_000, 1_500_000, 200_000, 50_000}) refused(HUE + max, draft(price("MAX", max, wrong)));
        var range = PriceExpressions.range(BigDecimal.valueOf(amount));
        accepted(HUE + near, draft(price("APPROXIMATE", near, amount)), Map.of("minPrice", range.min().toPlainString(), "maxPrice", range.max().toPlainString()));
        refused(HUE + near, draft(price("APPROXIMATE", near, 1_000_000)));
        String floor = "tối thiểu " + text + "/đêm"; // the fast path leaves "tối thiểu" to the model
        h.model("j", HUE + floor, draft(price("MIN", floor, amount)));
        assertThat(values(h.criteria("j"))).isEqualTo(Map.of("minPrice", "" + amount));
    }
    @ParameterizedTest @ValueSource(strings = {"1,05 triệu 500 ngàn", "1,05 triệu 500k", "1,05tr500k", "1,2 triệu 5 ngàn"})
    void aDecimalMillionNeverTakesThousands(String text) {
        String max = "tối đa " + text + "/đêm";
        assertThat(fast("Tìm " + HUE + max)).isIn("ASK", "THROW");
        for (long guess : new long[]{1_050_000, 1_550_000, 5_500_000, 500_000, 1_200_000, 1_205_000}) refused(HUE + max, draft(price("MAX", max, guess)));
    }
}
