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
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"1 triệu 200 ngàn|1200000|true", "một triệu hai trăm ngàn|1200000|true", "1 triệu 50 ngàn|1050000|true", "1 triệu 200k|1200000|false",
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
    /** Every "X triệu Y nghìn": "ngàn" and "k" give the same result, or a question for "k" on the fast path. */
    @Test void nganAndKGiveTheResultOfNghin() {
        int checked = 0;
        for (int x : new int[]{1, 2, 9, 10, 21}) for (int y : new int[]{1, 5, 10, 50, 99, 100, 105, 200, 250, 500, 999}) for (boolean spoken : new boolean[]{false, true}) {
            String head = spoken ? words(x) : "" + x, tail = spoken ? words(y) : "" + y; long amount = x * 1_000_000L + y * 1_000L;
            for (String way : List.of("MAX|tối đa ", "MIN|từ ", "MIN|tối thiểu ", "APPROXIMATE|tầm ")) {
                String kind = way.split("\\|")[0], word = way.split("\\|")[1], nghin = word + head + " triệu " + tail + " nghìn/đêm";
                var want = validate(draft(price(kind, nghin, amount)), HUE + nghin);
                assertThat(want.kind()).as(nghin + " " + want.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
                for (String unit : List.of(" ngàn", "k", " k")) {
                    if (spoken && unit.equals("k")) continue;
                    String text = nghin.replace(" nghìn", unit);
                    accepted(HUE + text, draft(price(kind, text, amount)), values(want.patch()));
                    refused(HUE + text, draft(price(kind, text, x * 1_000_000L)));
                    String read = fast("Tìm " + HUE + text);
                    if (unit.equals(" ngàn")) assertThat(read).as(text).isEqualTo(fast("Tìm " + HUE + nghin)); else assertThat(read).as(text).isIn("ASK", fast("Tìm " + HUE + nghin));
                    checked++;
                }
            }
        }
        assertThat(checked).isEqualTo(5 * 11 * 4 * 5);
    }

    // ------------------------------------------------------------------ I
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"tối đa 800 nghìn một phòng một đêm|tối đa 800 nghìn 1 phòng 1 đêm", "tối đa 800 ngàn một phòng một đêm|tối đa 800 ngàn 1 phòng 1 đêm",
            "tối đa 800 nghìn hai phòng mỗi đêm|tối đa 800 nghìn 2 phòng mỗi đêm", "tối đa hai trăm nghìn một phòng một đêm|tối đa 200 nghìn 1 phòng 1 đêm",
            "từ một triệu/đêm|từ 1 triệu/đêm", "từ hai triệu/đêm|từ 2 triệu/đêm", "từ năm trăm nghìn/đêm|từ 500 nghìn/đêm", "từ một triệu đến hai triệu/đêm|từ 1 triệu đến 2 triệu/đêm",
            "từ hai phòng|từ 2 phòng", "dịp lễ hai phòng|dịp lễ 2 phòng", "nghỉ lễ hai người lớn|nghỉ lễ 2 người lớn", "từ hai mươi tư triệu/đêm|từ 24 triệu/đêm", "hai mươi lăm phòng|25 phòng"})
    void wordsGiveTheResultOfDigits(String spoken, String digits) {
        for (String lead : List.of("Tìm " + HUE, HUE)) assertThat(fast(lead + spoken)).as(spoken).isNotEqualTo("THROW").isEqualTo(fast(lead + digits));
        assertThat(fast("tim khach san o hue " + ascii(spoken))).isEqualTo(fast("tim khach san o hue " + ascii(digits)));
    }
    @Test void theTableOfFaultIEndsInTheCriteria() {
        h.deterministic("floor", "Tìm " + HUE + "từ một triệu/đêm");
        assertThat(values(h.criteria("floor"))).isEqualTo(Map.of("minPrice", "1000000"));
        h.deterministic("range", "Tìm " + HUE + "từ một triệu đến hai triệu/đêm");
        assertThat(values(h.criteria("range"))).isEqualTo(Map.of("minPrice", "1000000", "maxPrice", "2000000"));
        h.deterministic("rooms", "Tìm " + HUE + "tối đa 800 nghìn hai phòng mỗi đêm");
        assertThat(values(h.criteria("rooms"))).isEqualTo(Map.of("maxPrice", "800000", "rooms", "2"));
        h.model("near", HUE + "tầm hai triệu/đêm", draft(price("APPROXIMATE", "tầm hai triệu/đêm", 2_000_000)));
        assertThat(values(h.criteria("near"))).isEqualTo(Map.of("minPrice", "1600000", "maxPrice", "2400000"));
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"hai triệu|2000000", "chín triệu|9000000", "mười triệu|10000000", "tám trăm nghìn|800000", "chín trăm nghìn|900000", "hai triệu rưỡi|2500000",
            "một triệu hai trăm nghìn|1200000", "hai triệu hai trăm năm mươi nghìn|2250000", "hai mươi tư triệu|24000000"})
    void anApproximatePriceInWordsIsReadByTheValidator(String text, long amount) {
        var range = PriceExpressions.range(BigDecimal.valueOf(amount));
        for (String span : List.of("tầm " + text, "tầm " + text + "/đêm")) {
            accepted(HUE + "tầm " + text + "/đêm", draft(price("APPROXIMATE", span, amount)), Map.of("minPrice", range.min().toPlainString(), "maxPrice", range.max().toPlainString()));
            for (long wrong : new long[]{1_000_000, amount / 1_000_000 * 1_000_000, 80_000_000, 200_000}) if (wrong != amount && wrong > 0) refused(HUE + "tầm " + text + "/đêm", draft(price("APPROXIMATE", span, wrong)));
        }
        assertThat(fast("Tìm " + HUE + "tầm " + text + "/đêm")).isEqualTo("ASK");
    }
    /** Trap 7: a count the model leaves out is asked, as in digits. */
    @ParameterizedTest @ValueSource(strings = {"tối đa 800 nghìn hai phòng mỗi đêm", "tối đa hai trăm nghìn hai mươi phòng mỗi đêm", "tối đa 2 triệu/đêm từ hai phòng", "tối đa 2 triệu/đêm dịp lễ ba người lớn", "tối đa 2 triệu/đêm, tầm hai phòng",
            "từ hai triệu/đêm, hai phòng", "ba người lớn, tối đa 2 triệu 200 ngàn/đêm", "tối đa 2tr200k/đêm hai phòng", "hai phòng, tầm hai triệu hai trăm nghìn/đêm"})
    void aCountInWordsLeftOutIsRefused(String text) {
        if (text.contains("tầm hai triệu")) {
            String near = "tầm hai triệu hai trăm nghìn/đêm";
            refused(HUE + text, draft(price("APPROXIMATE", near, 2_200_000)));
            accepted(HUE + text, draftWith(slot("rooms", "2", "hai phòng"), price("APPROXIMATE", near, 2_200_000)), Map.of("rooms", "2", "minPrice", "1760000", "maxPrice", "2640000"));
            return;
        }
        long amount = text.contains("800") ? 800_000 : text.contains("hai trăm") ? 200_000 : text.contains("200") ? 2_200_000 : text.contains("tư") ? 2_400_000 : 2_000_000;
        boolean min = text.startsWith("từ"), adults = text.contains("lớn"), twenty = text.contains("mươi");
        String span = (min ? "từ " : "tối đa ") + (text.contains("800") ? "800 nghìn" : text.contains("hai trăm") ? "hai trăm nghìn" : min ? "hai triệu/đêm" : text.contains("ngàn") ? "2 triệu 200 ngàn/đêm" : text.contains("k/") ? "2tr200k/đêm" : text.contains("tư") ? "2 triệu tư/đêm" : "2 triệu/đêm");
        String price = price(min ? "MIN" : "MAX", span, amount), field = adults ? "adults" : "rooms", value = adults ? "3" : twenty ? "20" : "2";
        refused(HUE + text, draft(price));
        accepted(HUE + text, draftWith(slot(field, value, adults ? "ba người lớn" : twenty ? "hai mươi phòng" : "hai phòng"), price), Map.of(min ? "minPrice" : "maxPrice", "" + amount, field, value));
    }
    @Test void anApproximateCountIsReadLikeDigits() {
        accepted(HUE + "tầm hai phòng", draftWith(slot("rooms", "2", "hai phòng"), ""), Map.of("rooms", "2"));
    }
    /** Trap 1: two or three million, never 3.000.000. */
    @ParameterizedTest @ValueSource(strings = {"tối đa hai ba triệu", "tối đa một hai triệu", "từ hai ba triệu", "tầm hai ba triệu", "tầm tám chín triệu", "tầm bảy tám trăm nghìn", "tối đa tám chín triệu"})
    void aPairOfNumbersIsNotAnAmount(String text) {
        assertThat(fast("Tìm " + HUE + text + "/đêm")).isIn("ASK", "THROW");
        for (String kind : List.of("MAX", "MIN", "APPROXIMATE")) for (long guess : new long[]{1_000_000, 2_000_000, 3_000_000, 2_500_000, 8_000_000, 9_000_000, 800_000, 23_000_000})
            refused(HUE + text + "/đêm", draft(price(kind, text + "/đêm", guess)));
    }
    /** Trap 8, and the parts of a sentence that already read a number. */
    @Test void writtenDatesAndLongNumbersAreUnchanged() {
        assertThat(fast("Tìm " + HUE + "ngày năm tháng mười hai năm hai nghìn không trăm hai mươi sáu")).isEqualTo("{checkIn=2026-12-05}");
        assertThat(fast("Tìm " + HUE + "tối đa hai mươi tư triệu/đêm")).isEqualTo("{maxPrice=24000000}");
        assertThat(fast("Tìm " + HUE + "hai mươi lăm phòng")).isEqualTo("{rooms=25}");
    }
    /** Price, rooms, adults, children and stars in words and in digits, in any order: the same result, or the words ask. Never another value. */
    @Test void wordsNeverGiveAnotherValueThanDigits() {
        var random = new Random(24); var prices = new ArrayList<String[]>();
        for (String way : List.of("tối đa ", "dưới ", "từ ", "không quá ")) for (int n : new int[]{1, 2, 4, 5, 8, 15, 24}) prices.add(new String[]{way + words(n) + " triệu", way + n + " triệu"});
        for (String way : List.of("tối đa ", "từ ")) for (int n : new int[]{200, 505, 800, 950}) for (String unit : List.of(" nghìn", " ngàn")) prices.add(new String[]{way + words(n) + unit, way + n + unit});
        prices.add(new String[]{"từ một triệu đến hai triệu", "từ 1 triệu đến 2 triệu"}); prices.add(new String[]{"tối đa hai triệu rưỡi", "tối đa 2 triệu rưỡi"});
        int same = 0, asked = 0, threw = 0; var wrong = new ArrayList<String>();
        for (int i = 0; i < 6_000; i++) {
            var spoken = new ArrayList<String>(); var digits = new ArrayList<String>(); var order = new ArrayList<Integer>();
            if (random.nextInt(4) > 0) { var p = prices.get(random.nextInt(prices.size())); String night = List.of("/đêm", " mỗi đêm", " một đêm", " một phòng một đêm").get(random.nextInt(4)); spoken.add(p[0] + night); digits.add(p[1] + night.replace("một phòng", "1 phòng").replace("một đêm", "1 đêm")); }
            for (String noun : List.of("phòng", "người lớn", "trẻ em", "sao")) if (random.nextInt(2) == 0) { int n = 1 + random.nextInt(noun.equals("sao") ? 5 : 25); spoken.add(words(n) + " " + noun); digits.add(n + " " + noun); }
            if (spoken.isEmpty()) continue;
            for (int k = 0; k < spoken.size(); k++) order.add(k); Collections.shuffle(order, random);
            String glue = List.of(" ", ", ", ",", " từ ", " và ").get(random.nextInt(5));
            String a = "Tìm " + HUE + order.stream().map(spoken::get).collect(Collectors.joining(glue)), b = "Tìm " + HUE + order.stream().map(digits::get).collect(Collectors.joining(glue));
            String got = fast(a), want = fast(b);
            if (got.equals(want)) same++; else if (got.equals("ASK")) asked++; else if (got.equals("THROW")) { threw++; assertThat(a).doesNotContain("nghìn một phòng"); } else wrong.add(a + " -> " + got + " / " + want);
        }
        assertThat(wrong).as(same + " same, " + asked + " asked, " + threw + " threw").isEmpty();
        assertThat(same).as(asked + " asked, " + threw + " threw").isGreaterThan(4_500);
    }
}
