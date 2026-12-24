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
            "một triệu hai trăm nghìn|1200000", "hai triệu hai trăm năm mươi nghìn|2250000", "hai triệu tư|2400000", "hai mươi tư triệu|24000000"})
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
            "từ hai triệu/đêm, hai phòng", "hai phòng, tối đa 2 triệu tư/đêm", "ba người lớn, tối đa 2 triệu 200 ngàn/đêm", "tối đa 2tr200k/đêm hai phòng", "hai phòng, tầm hai triệu hai trăm nghìn/đêm"})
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

    // ------------------------------------------------------------------ H
    @ParameterizedTest @ValueSource(strings = {"tối đa 1 triệu tư/đêm", "tối đa một triệu tư/đêm", "từ 1 triệu tư/đêm", "từ 1 triệu tư đến 2 triệu tư/đêm", "tối đa 800 nghìn tư/đêm", "tối đa 1 triệu tư nha, mỗi đêm",
            "tối đa 1 triệu tư hai phòng mỗi đêm", "tối đa 1 triệu tư 2 phòng mỗi đêm", "mỗi đêm từ 1 triệu tư đến 8/12/2026", "tối đa 1 triệu hai một phòng một đêm", "tối đa một triệu hai/đêm"})
    void theFastPathAsksASpokenTail(String text) {
        for (String sentence : List.of("Tìm " + HUE + text, ascii("Tìm " + HUE + text))) {
            assertThat(fast(sentence)).as(sentence).isEqualTo("ASK");
            var id = "h" + sentence.hashCode();
            assertThat(h.deterministic(id, sentence).answer().category()).isEqualTo("NLU_CLARIFICATION");
            assertThat(h.criteria(id)).isEmpty();
        }
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"tối đa 1 triệu/đêm từ 5/12/2026|{checkIn=2026-12-05, maxPrice=1000000}", "tối đa 2 triệu/đêm từ ngày mai|{checkIn=2026-11-21, maxPrice=2000000}",
            "mỗi đêm tối đa 1 triệu từ 5/12/2026|{checkIn=2026-12-05, maxPrice=1000000}", "mỗi đêm tối đa 1 triệu từ ngày 5/12/2026|{checkIn=2026-12-05, maxPrice=1000000}",
            "mỗi đêm tối đa 1 triệu từ 2 phòng|{maxPrice=1000000, rooms=2}"})
    void fromAfterAPriceIsNotFour(String text, String expected) {
        assertThat(fast("Tìm " + HUE + text)).isEqualTo(expected);
        if (!text.contains("từ 2")) assertThat(fast(ascii("Tìm " + HUE + text))).isEqualTo(expected);
    }
    @Test void theTableOfFaultHEndsInTheCriteriaThroughTheModel() {
        for (var e : Map.of("tối đa 1 triệu tư/đêm", 1_400_000L, "tối đa một triệu tư/đêm", 1_400_000L, "tối đa một triệu năm/đêm", 1_500_000L, "tối đa một triệu 5/đêm", 1_500_000L, "tối đa một triệu hai/đêm", 1_200_000L).entrySet()) {
            String id = "m" + e.getKey().hashCode();
            h.model(id, HUE + e.getKey(), draft(price("MAX", e.getKey(), e.getValue())));
            assertThat(values(h.criteria(id))).as(e.getKey()).isEqualTo(Map.of("maxPrice", "" + e.getValue()));
            h.model(id + "x", HUE + e.getKey(), draft(price("MAX", e.getKey(), 1_000_000)));
            assertThat(h.criteria(id + "x")).as(e.getKey()).isEmpty();
        }
    }
    /** X up to 30 (all of 1–30 were run once, see the report), Y 2–9, digits and words, with and without accents, every kind of price and every way a price ends. */
    @Test void everySpokenTailIsReadByTheValidatorAndAskedByTheFastPath() {
        record Kind(String kind, String word, String link) {}
        var kinds = List.of(new Kind("MAX", "tối đa ", null), new Kind("MAX", "dưới ", null), new Kind("MIN", "từ ", null), new Kind("MIN", "tối thiểu ", null), new Kind("APPROXIMATE", "tầm ", null), new Kind("RANGE", "từ ", " đến "));
        var ends = List.of("/đêm", " mỗi đêm", " một đêm", " một phòng một đêm", "/đêm, 2 phòng");
        var bad = IntStream.of(1, 2, 4, 5, 10, 15, 21, 24, 30).parallel().boxed().flatMap(x -> {
            var out = new ArrayList<String>();
            for (int y = 2; y <= 9; y++) for (boolean xWords : new boolean[]{false, true}) for (String tail : y == 4 ? List.of("bốn", "tư") : List.of(UNITS.get(y))) for (var kind : kinds) for (String end : ends) for (boolean plain : new boolean[]{false, true}) {
                long v = x * 1_000_000L + y * 100_000L, head = x * 1_000_000L;
                String text = kind.word() + (xWords ? words(x) : x) + " triệu " + tail + (kind.link() == null ? "" : kind.link() + (xWords ? words(x + 1) : x + 1) + " triệu " + tail);
                boolean rooms = end.endsWith("2 phòng"); String span = text + (rooms ? "/đêm" : end), sentence = HUE + text + end;
                if (plain) { if (kind.kind().equals("APPROXIMATE") && xWords) continue; /* "tam hai trieu" may be 8–2 or 82: not told apart without accents */ span = ascii(span); sentence = ascii(sentence); }
                String slots = rooms ? slot("rooms", "2", plain ? "2 phong" : "2 phòng") : "";
                var applied = new TreeMap<String, String>(); if (rooms) applied.put("rooms", "2");
                var near = PriceExpressions.range(BigDecimal.valueOf(v));
                switch (kind.kind()) { case "MAX" -> applied.put("maxPrice", "" + v); case "MIN" -> applied.put("minPrice", "" + v);
                    case "RANGE" -> { applied.put("minPrice", "" + v); applied.put("maxPrice", "" + (v + 1_000_000)); } default -> { applied.put("minPrice", near.min().toPlainString()); applied.put("maxPrice", near.max().toPlainString()); } }
                for (boolean right : new boolean[]{true, false}) {
                    long a = right ? v : head; String json = draftWith(slots, kind.link() == null ? price(kind.kind(), span, a) : price(kind.kind(), span, a, a + 1_000_000));
                    if (plain) json = json.replace("\"span\":\"Huế\"", "\"span\":\"hue\"");
                    String got;
                    try { var o = validate(json, sentence); got = o.kind() == ExtractionValidator.Kind.ACCEPTED ? values(o.patch()).toString() : "ASK"; } catch (IllegalArgumentException e) { got = "THROW"; }
                    if (!got.equals(right ? applied.toString() : "ASK")) out.add((right ? "right " : "head ") + sentence + " [" + span + "] -> " + got);
                }
                String read = fast((plain ? "tim " : "Tìm ") + sentence);
                if (!read.equals("ASK")) out.add("fast " + sentence + " -> " + read);
            }
            return out.stream();
        }).toList();
        assertThat(bad.stream().limit(40).toList()).as(bad.size() + " wrong").isEmpty();
    }
    /** Traps 2–4 and 6: the word belongs to what follows, also when the model cuts its span after it. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"hai phòng|rooms|2|2", "bốn sao|starRatings|[4]|[4]", "hai người lớn|adults|2|2", "hai trẻ em|children|2|2"})
    void aWordOfACountIsNotPartOfTheAmount(String count, String field, String value, String applied) {
        for (String sentence : List.of(HUE + "mỗi đêm tối đa 1 triệu " + count, HUE + "tối đa 1 triệu " + count + " mỗi đêm", HUE + "mỗi đêm tối đa một triệu " + count))
            for (String cut : List.of("", " " + count.split(" ")[0])) {
                String span = (sentence.contains("một triệu") ? "tối đa một triệu" : "tối đa 1 triệu") + cut;
                accepted(sentence, draftWith(slot(field, value, count), price("MAX", span, 1_000_000)), Map.of("maxPrice", "1000000", field, applied));
                refused(sentence, draftWith(slot(field, value, count), price("MAX", span, count.startsWith("bốn") ? 1_400_000 : 1_200_000)));
            }
    }
    @ParameterizedTest @ValueSource(strings = {"mỗi đêm tối đa 1 triệu ba đêm", "mỗi đêm tối đa 1 triệu năm 2026", "mỗi đêm tối đa 1 triệu năm đêm", "mỗi đêm tối đa 1 triệu từ 5/12/2026", "mỗi đêm từ 1 triệu tư đến 8/12/2026",
            "mỗi đêm tối đa 1 triệu tư nhân", "mỗi đêm tối đa 1 triệu từ", "tối đa 1 triệu một/đêm", "tối đa 1 triệu một đêm", "tối đa 1 triệu một phòng mỗi đêm", "tối đa 1 triệu, đường 4, mỗi đêm", "tối đa 1 triệu/đêm, phòng tư nhân", "tối đa 1 triệu/đêm, riêng tư", "tối đa 1 triệu/đêm thứ tư"})
    void aWordThatIsNotATenthIsNeverApplied(String text) {
        // without accents "1 trieu tu" at the end of the sentence is "1 triệu tư" (rule 3)
        for (String sentence : text.endsWith("từ") ? List.of(HUE + text) : List.of(HUE + text, ascii(HUE + text))) for (String cut : List.of("1 triệu", "1 triệu ba", "1 triệu năm", "1 triệu từ", "1 triệu tư", "1 triệu một"))
            for (String way : List.of("MAX|tối đa ", "MIN|từ ")) for (long guess : new long[]{1_300_000, 1_400_000, 1_500_000, 1_100_000}) {
                String span = way.substring(4) + cut;
                refused(sentence, draft(price(way.substring(0, 3), sentence.contains("ế") ? span : ascii(span), guess)).replace("\"span\":\"Huế\"", sentence.contains("ế") ? "\"span\":\"Huế\"" : "\"span\":\"hue\""));
            }
        assertThat(fast("Tìm " + HUE + text)).doesNotContain("Price=11").doesNotContain("Price=13").doesNotContain("Price=14").doesNotContain("Price=15");
    }
    @ParameterizedTest @ValueSource(strings = {"1 triệu một đêm", "1 triệu một phòng một đêm", "1 triệu một/đêm", "một triệu một đêm"})
    void oneIsTheUnitOfThePrice(String text) {
        accepted(HUE + "tối đa " + text, draft(price("MAX", "tối đa " + text, 1_000_000)), Map.of("maxPrice", "1000000"));
        assertThat(fast("Tìm " + HUE + "tối đa " + text)).doesNotContain("Price=11");
    }
    /** A tenth next to a full amount: only the first "triệu" is followed by a tenth. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"từ chín triệu tám đến mười triệu năm mươi ngàn|9800000|10050000", "từ tám triệu hai trăm năm mươi nghìn đến 28 triệu tư|8250000|28400000"})
    void aTenthAndThousandsInOneRange(String text, long min, long max) {
        for (String span : List.of(text, text + "/đêm")) accepted(HUE + text + "/đêm", draft(price("RANGE", span, min, max)), Map.of("minPrice", "" + min, "maxPrice", "" + max));
        refused(HUE + text + "/đêm", draft(price("RANGE", text, min / 1_000_000 * 1_000_000, max / 1_000_000 * 1_000_000)));
    }
    /** Rules 3–5: not guessed, and the millions alone are refused. */
    @ParameterizedTest @ValueSource(strings = {"một triệu một", "một triệu mốt", "một triệu lăm", "một triệu hai trăm", "một triệu năm mươi", "1 triệu hai trăm", "1 triệu tu", "một triệu năm nha", "một triệu tư nha", "1 triệu tư nhé", "một triệu hai rưỡi", "800 nghìn tư", "800 nghìn hai"})
    void anotherTailIsRefused(String text) {
        for (String word : List.of("tối đa", "từ", "tầm")) for (String span : List.of(text, text.substring(0, text.indexOf(' ', text.indexOf(' ') + 1)))) for (long guess : new long[]{1_000_000, 1_100_000, 1_200_000, 1_400_000, 1_500_000, 1_050_000, 800_000, 840_000}) {
            if (text.equals("một triệu một") && guess == 1_000_000) continue; // "một /đêm" is one night, as in digits
            refused(HUE + word + " " + text + "/đêm", draft(price(word.equals("tối đa") ? "MAX" : word.equals("từ") ? "MIN" : "APPROXIMATE", word + " " + span, guess)));
        }
    }
    /** Trap 10. */
    @Test void aRelativePriceChangeReadsTheSpokenTail() {
        var base = SearchCriteriaState.empty().update(OrchestrationTest.patch("{\"cityName\":\"Huế\",\"maxPrice\":3000000}", SearchCriteriaState.Origin.USER_CONFIRMED), CLOCK);
        record Case(String sentence, String op, String span, long amount, String result) {}
        for (var c : List.of(new Case("tăng giá tối đa thêm 1 triệu tư", "ADD", "thêm 1 triệu tư", 1_400_000, "4400000"), new Case("tăng giá tối đa thêm 1 triệu tư", "ADD", "thêm 1 triệu tư", 1_000_000, null),
                new Case("tăng giá tối đa thêm 1 triệu tư", "ADD", "thêm 1 triệu", 1_000_000, null), new Case("giảm giá tối đa một triệu tư", "SUBTRACT", "giảm giá tối đa một triệu tư", 1_400_000, "1600000"),
                new Case("giảm giá tối đa một triệu tư", "SUBTRACT", "giảm giá tối đa một triệu", 1_000_000, null), new Case("tăng giá tối đa thêm 1 triệu hai phòng", "ADD", "thêm 1 triệu hai", 1_200_000, null),
                new Case("tăng giá tối đa thêm 1 triệu 200 ngàn", "ADD", "thêm 1 triệu 200 ngàn", 1_200_000, "4200000"), new Case("tăng giá tối đa thêm 1 triệu 200k", "ADD", "thêm 1 triệu 200k", 1_200_000, "4200000"))) {
            var outcome = ExtractionValidator.validate(HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"" + c.op() + "\",\"field\":\"maxPrice\",\"amountVnd\":"
                    + c.amount() + ",\"span\":\"" + c.span() + "\"}]}"), c.sentence(), base, CLOCK);
            assertThat(outcome.kind()).as(c + " " + outcome.reason()).isEqualTo(c.result() == null ? ExtractionValidator.Kind.REJECTED : ExtractionValidator.Kind.ACCEPTED);
            if (c.result() != null) assertThat(values(outcome.patch())).as(c.toString()).isEqualTo(Map.of("maxPrice", c.result()));
        }
    }
}
