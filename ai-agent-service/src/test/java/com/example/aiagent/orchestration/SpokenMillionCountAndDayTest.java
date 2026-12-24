package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.PriceAndDayRangeFormatTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * The approved extension of {@link PriceAndDayRangeFormatTest} (scripted offline model, no provider, today is 2026-11-20):
 * <ul>
 *   <li>E: "1 triệu 5" is 1.500.000 in the v4 validator, decided on the sentence; a number left next to an amount is refused;</li>
 *   <li>F: on the fast path a count right after punctuation ("…/đêm,2 phòng") is applied or the sentence is asked, never dropped;</li>
 *   <li>G: the validator keeps the first day of "5 tới 8/12/2026" and refuses "24 đến hết 26/12" reported as the 26th only.</li>
 * </ul>
 */
class SpokenMillionCountAndDayTest {
    final PriceAndDayRangeFormatTest h = new PriceAndDayRangeFormatTest();
    @BeforeEach void start() throws Exception { h.start(); }
    @AfterEach void close() throws Exception { h.close(); }
    static final String HUE = "khách sạn ở Huế ";
    static Map<String, String> values(Map<String, SearchCriteriaState.Slot> slots) {
        var out = new TreeMap<String, String>();
        slots.forEach((k, s) -> { if (!k.equals("cityName")) out.put(k, s.value().isNumber() ? s.value().decimalValue().stripTrailingZeros().toPlainString() : s.value().isTextual() ? s.value().asText() : s.value().toString()); });
        return out;
    }
    static String slot(String field, String value, String span) { return ",\"" + field + "\":{\"value\":" + value + ",\"span\":\"" + span + "\",\"inferred\":false}"; }
    static String draftWith(String slots, String more) { return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\"," + CITY.formatted(slots) + (more.isEmpty() ? "" : "," + more) + "}"; }
    static void refused(String sentence, String draft) {
        ExtractionValidator.Outcome outcome;
        try { outcome = validate(draft, sentence); } catch (IllegalArgumentException unreadable) { return; } // the turn answers INVALID_NLU, known and unchanged
        assertThat(outcome.kind()).as(sentence + " " + outcome.patch()).isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(outcome.patch()).as(sentence).isEmpty();
    }
    static void accepted(String sentence, String draft, Map<String, String> expected) {
        var outcome = validate(draft, sentence);
        assertThat(outcome.kind()).as(sentence + " " + outcome.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(values(outcome.patch())).as(sentence).isEqualTo(new TreeMap<>(expected));
    }

    // ------------------------------------------------------------------ E
    @Test void theTableOfFaultEEndsInTheCriteria() {
        String max = "tối đa 1 triệu 5/đêm", range = "từ 1 triệu 5 đến 2 triệu 5/đêm";
        assertThat(h.model("short", HUE + max, draft(price("MAX", max, 1_000_000))).answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(h.criteria("short")).isEmpty();
        h.model("right", HUE + max, draft(price("MAX", max, 1_500_000)));
        assertThat(values(h.criteria("right"))).isEqualTo(Map.of("maxPrice", "1500000"));
        h.model("range", HUE + range, draft(price("RANGE", range, 1_500_000, 2_500_000)));
        assertThat(values(h.criteria("range"))).isEqualTo(Map.of("minPrice", "1500000", "maxPrice", "2500000"));
        // rule 5: the fast path still asks
        assertThat(h.deterministic("fast", HUE + max).answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(h.criteria("fast")).isEmpty();
    }
    /** Rule 2 and 3: a tail that is not one digit 1-9 is never guessed and never dropped, in digits or in words. */
    @ParameterizedTest @ValueSource(strings = {"1 triệu 50", "1 triệu 200", "1 triệu 500", "1 triệu 05", "1 triệu 0", "1tr250", "1,5 triệu 5",
            "một triệu hai trăm", "một triệu năm mươi", "500 nghìn 5", "1 triệu 5%"})
    void anUnreadTailIsRefused(String text) {
        // known, unchanged: "từ" before a number word is also "tư", so "từ một triệu ..." is refused as a whole before any check
        for (String word : Character.isDigit(text.charAt(0)) ? List.of("tối đa", "từ", "tầm") : List.of("tối đa", "tầm")) for (String night : List.of("/đêm", " mỗi đêm", " một đêm", " 1 đêm"))
            for (String span : List.of(word + " " + text, word + " " + text + night)) for (long guess : new long[]{1_000_000, 1_500_000, 1_050_000, 1_200_000, 1_005_000, 1_400_000, 500_000})
                refused(HUE + word + " " + text + night, draft(price(word.equals("tối đa") ? "MAX" : word.equals("từ") ? "MIN" : "APPROXIMATE", span, guess)));
    }
    /** Fault H of {@link SpokenPriceWordsTest}: these three tails were refused with every draft; now the right one is read. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"một triệu năm|1500000", "một triệu tư|1400000", "một triệu 5|1500000"})
    void aTailAfterMillionsInWordsIsReadOrRefused(String text, long amount) {
        var near = PriceExpressions.range(BigDecimal.valueOf(amount));
        for (String word : List.of("tối đa", "tầm")) for (String night : List.of("/đêm", " mỗi đêm", " một đêm", " 1 đêm")) for (String span : List.of(word + " " + text, word + " " + text + night)) {
            boolean max = word.equals("tối đa"); String sentence = HUE + word + " " + text + night;
            if (max || !night.equals(" 1 đêm")) accepted(sentence, draft(price(max ? "MAX" : "APPROXIMATE", span, amount)), max ? Map.of("maxPrice", "" + amount) : Map.of("minPrice", near.min().toPlainString(), "maxPrice", near.max().toPlainString()));
            for (long guess : new long[]{1_000_000, 1_500_000, 1_050_000, 1_200_000, 1_005_000, 1_400_000, 500_000}) if (guess != amount) refused(sentence, draft(price(max ? "MAX" : "APPROXIMATE", span, guess)));
        }
    }
    /** The span may stop before the tail, or another reported span may cover the whole sentence: the head is still never applied. */
    @ParameterizedTest @ValueSource(strings = {"1 triệu 5", "1 triệu 50", "một triệu năm"})
    void aTailOutsideThePriceSpanIsRefusedToo(String text) {
        String sentence = HUE + "tối đa " + text + "/đêm", head = text.substring(0, text.lastIndexOf(' '));
        refused(sentence, draft(price("MAX", "tối đa " + head, 1_000_000)));
        refused(sentence, "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"" + sentence + "\",\"inferred\":false}}," + price("MAX", "tối đa " + head, 1_000_000) + "}");
    }
    /** Rule 3: a unit of the price is not a leftover number. */
    @ParameterizedTest @ValueSource(strings = {"1 đêm", "một đêm", "/đêm", "1 phòng 1 đêm", "một phòng một đêm", "mỗi phòng mỗi đêm", "cho 1 phòng 1 đêm", "một/đêm", "một / đêm"})
    void aPriceUnitIsNotALeftover(String unit) {
        for (var e : Map.of("1 triệu", 1_000_000L, "1 triệu 5", 1_500_000L, "1tr5", 1_500_000L, "900k", 900_000L, "hai triệu", 2_000_000L).entrySet()) {
            String span = "tối đa " + e.getKey() + (unit.startsWith("/") ? "" : " ") + unit;
            accepted(HUE + span, draft(price("MAX", span, e.getValue())), Map.of("maxPrice", e.getValue().toString()));
        }
    }
    /** Rule 4. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"1tr5|1500000", "1tr05|1050000", "1tr50|1500000", "2triệu5|2500000"})
    void gluedFormsAreUnchanged(String text, long amount) {
        String span = "tối đa " + text + "/đêm";
        accepted(HUE + span, draft(price("MAX", span, amount)), Map.of("maxPrice", "" + amount));
    }
    /** "X triệu Y" in every kind of price: the right draft is applied, the draft with only the millions is refused. */
    @Test void everySpokenMillionIsReadOrRefused() {
        record Kind(String kind, String text, List<Long> right, List<Long> heads, Map<String, String> applied) {}
        int checked = 0;
        for (int x : new int[]{1, 2, 10, 20}) for (int y = 1; y <= 9; y++) {
            long v = x * 1_000_000L + y * 100_000L, head = x * 1_000_000L, next = v + 1_000_000L; String t = x + " triệu " + y, n = (x + 1) + " triệu " + y;
            var near = PriceExpressions.range(BigDecimal.valueOf(v));
            var kinds = new ArrayList<Kind>();
            for (String w : List.of("tối đa ", "dưới ", "không quá ")) kinds.add(new Kind("MAX", w + t, List.of(v), List.of(head), Map.of("maxPrice", "" + v)));
            for (String w : List.of("từ ", "tối thiểu ", "trên ")) kinds.add(new Kind("MIN", w + t, List.of(v), List.of(head), Map.of("minPrice", "" + v)));
            for (String link : List.of(" đến ", " tới ", " - ", "-")) kinds.add(new Kind("RANGE", (link.contains("-") ? "" : "từ ") + t + link + n, List.of(v, next), List.of(head, head + 1_000_000), Map.of("minPrice", "" + v, "maxPrice", "" + next)));
            kinds.add(new Kind("RANGE", "từ " + x + " triệu đến " + n, List.of(head, next), List.of(head, head + 1_000_000), Map.of("minPrice", "" + head, "maxPrice", "" + next)));
            for (String w : List.of("tầm ", "khoảng ")) kinds.add(new Kind("APPROXIMATE", w + t, List.of(v), List.of(head), Map.of("minPrice", near.min().toPlainString(), "maxPrice", near.max().toPlainString())));
            for (var k : kinds) for (String night : List.of("/đêm", " mỗi đêm", " một đêm", " 1 đêm", "/đêm, 2 phòng")) {
                if (k.kind().equals("APPROXIMATE") && night.equals(" 1 đêm")) continue; // known, unchanged: "tầm 2 triệu 1 đêm" is asked, the digit after the amount
                String sentence = HUE + k.text() + night; boolean rooms = night.endsWith("phòng"); String unit = rooms ? "/đêm" : night;
                String slots = rooms ? slot("rooms", "2", "2 phòng") : ""; var applied = new HashMap<>(k.applied()); if (rooms) applied.put("rooms", "2");
                for (String span : List.of(k.text(), k.text() + unit)) {
                    accepted(sentence, draftWith(slots, price(k.kind(), span, k.right().stream().mapToLong(l -> l).toArray())), applied);
                    refused(sentence, draftWith(slots, price(k.kind(), span, k.heads().stream().mapToLong(l -> l).toArray())));
                    checked++;
                }
            }
        }
        assertThat(checked).isGreaterThan(4_000);
    }
    /** Traps 1 and 2: the digit belongs to a count or a date, also when the model cut its span after the digit. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"2 người lớn|adults|2|2", "2 phòng|rooms|2|2", "4 sao|starRatings|[4]|[4]", "3 trẻ em|children|3|3"})
    void aDigitOfACountIsNotPartOfTheAmount(String count, String field, String value, String applied) {
        for (String sentence : List.of(HUE + "mỗi đêm tối đa 1 triệu " + count, HUE + "tối đa 1 triệu " + count + " mỗi đêm")) for (String span : List.of("tối đa 1 triệu", "tối đa 1 triệu " + value.charAt(field.equals("starRatings") ? 1 : 0))) {
            long tenths = Character.digit(count.charAt(0), 10) * 100_000L;
            accepted(sentence, draftWith(slot(field, value, count), price("MAX", span, 1_000_000)), Map.of("maxPrice", "1000000", field, applied));
            refused(sentence, draftWith(slot(field, value, count), price("MAX", span, 1_000_000 + tenths)));
            refused(sentence, draft(price("MAX", span, 1_000_000 + tenths)));
            refused(sentence, draft(price("MAX", span, 1_000_000))); // the count was not reported
        }
    }
    @Test void aDigitOfADateOrOfNightsIsNotPartOfTheAmount() {
        String date = HUE + "mỗi đêm tối đa 1 triệu 5/12/2026", range = HUE + "mỗi đêm tối đa 1 triệu 5-8/12/2026", nights = HUE + "mỗi đêm tối đa 1 triệu 3 đêm từ 5/12/2026";
        for (String span : List.of("tối đa 1 triệu", "tối đa 1 triệu 5")) {
            accepted(date, draft(price("MAX", span, 1_000_000) + "," + stay("5/12/2026", "2026-12-05", null)), Map.of("maxPrice", "1000000", "checkIn", "2026-12-05"));
            accepted(range, draft(price("MAX", span, 1_000_000) + "," + stay("5-8/12/2026", "2026-12-05", "2026-12-08")), Map.of("maxPrice", "1000000", "checkIn", "2026-12-05", "checkOut", "2026-12-08"));
            refused(date, draft(price("MAX", span, 1_500_000) + "," + stay("5/12/2026", "2026-12-05", null)));
            refused(range, draft(price("MAX", span, 1_500_000) + "," + stay("5-8/12/2026", "2026-12-05", "2026-12-08")));
        }
        for (String span : List.of("tối đa 1 triệu", "tối đa 1 triệu 3")) {
            String stay = "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"5/12/2026\",\"checkIn\":\"2026-12-05\",\"nights\":3,\"nightsSpan\":\"3 đêm\"}";
            accepted(nights, draft(price("MAX", span, 1_000_000) + "," + stay), Map.of("maxPrice", "1000000", "checkIn", "2026-12-05", "checkOut", "2026-12-08"));
            refused(nights, draft(price("MAX", span, 1_300_000) + "," + stay));
        }
    }
    /** Trap 4. */
    @Test void aDayRangeAfterTuIsAskedNotReadAsAPrice() {
        String sentence = HUE + "mỗi đêm từ 1 triệu 5 đến 8/12/2026";
        for (String span : List.of("từ 1 triệu", "từ 1 triệu 5")) for (long amount : new long[]{1_000_000, 1_500_000})
            for (String stay : List.of(stay("5 đến 8/12/2026", "2026-12-05", "2026-12-08"), stay("đến 8/12/2026", "2026-12-08", null), stay("8/12/2026", "2026-12-08", null)))
                refused(sentence, draft(price("MIN", span, amount) + "," + stay));
        h.deterministic("t4", sentence); assertThat(h.criteria("t4")).isEmpty();
    }
    /** The relative price change reads the same amount, from the sentence too. */
    @Test void aRelativePriceChangeReadsTheSpokenMillion() {
        var base = SearchCriteriaState.empty().update(OrchestrationTest.patch("{\"cityName\":\"Huế\",\"maxPrice\":3000000}", SearchCriteriaState.Origin.USER_CONFIRMED), CLOCK);
        record Case(String sentence, String op, String span, long amount, String result) {}
        for (var c : List.of(new Case("tăng giá tối đa thêm 1 triệu 5", "ADD", "thêm 1 triệu 5", 1_500_000, "4500000"), new Case("tăng giá tối đa thêm 1 triệu 5", "ADD", "thêm 1 triệu 5", 1_000_000, null),
                new Case("tăng giá tối đa thêm 1 triệu 5 nữa", "ADD", "thêm 1 triệu 5 nữa", 1_500_000, "4500000"), new Case("giảm giá tối đa 1 triệu 5", "SUBTRACT", "giảm giá tối đa 1 triệu 5", 1_500_000, "1500000"),
                new Case("tăng giá tối đa thêm 1 triệu 5", "ADD", "thêm 1 triệu", 1_000_000, null), new Case("tăng giá tối đa thêm 1 triệu 50", "ADD", "thêm 1 triệu 50", 1_000_000, null),
                new Case("tăng giá tối đa thêm 1 triệu 2 phòng", "ADD", "thêm 1 triệu 2", 1_200_000, null), new Case("tăng giá tối đa thêm 1tr5", "ADD", "thêm 1tr5", 1_500_000, "4500000"))) {
            var outcome = ExtractionValidator.validate(HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"" + c.op() + "\",\"field\":\"maxPrice\",\"amountVnd\":"
                    + c.amount() + ",\"span\":\"" + c.span() + "\"}]}"), c.sentence(), base, CLOCK);
            assertThat(outcome.kind()).as(c + " " + outcome.reason()).isEqualTo(c.result() == null ? ExtractionValidator.Kind.REJECTED : ExtractionValidator.Kind.ACCEPTED);
            if (c.result() != null) assertThat(values(outcome.patch())).as(c.toString()).isEqualTo(Map.of("maxPrice", c.result()));
        }
    }

    // ------------------------------------------------------------------ F
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "tối đa 2 triệu/đêm,2 phòng,3 người lớn|maxPrice=2000000 rooms=2 adults=3", "tối đa 2 triệu/đêm,hai phòng|maxPrice=2000000 rooms=2", "4 sao,2 phòng|starRatings=[4] rooms=2",
            "2 phòng,3 người lớn|rooms=2 adults=3", "1 trẻ em,2 phòng|children=1 rooms=2", "tối đa 2 triệu/đêm.2 phòng|maxPrice=2000000 rooms=2",
            "tối đa 1,5 triệu/đêm,2 phòng|maxPrice=1500000 rooms=2", "2 phòng, 3 người lớn|rooms=2 adults=3"})
    void aCountAfterPunctuationIsApplied(String text, String expected) {
        h.deterministic("count", "Tìm " + HUE + text);
        var want = new TreeMap<String, String>(); for (String pair : expected.split(" ")) want.put(pair.split("=")[0], pair.split("=")[1]);
        assertThat(values(h.criteria("count"))).isEqualTo(want);
    }
    @ParameterizedTest @ValueSource(strings = {"5/12/2026,2 phòng", "2,5 phòng", "4 sao,2,5 phòng", "1,05 người lớn", "4 sao,1,5 trẻ em", "3,5 sao", "tối đa 2 triệu/đêm,2 phòng,2,5 người lớn", "4 sao/2 phòng",
            "tối đa 2 triệu-2 phòng một đêm", "tối đa 2 triệu/đêm,2 người", "tối đa 2 triệu/đêm,3 khách"})
    void aCountThatIsNotReadAsksTheWholeSentence(String text) {
        h.deterministic("ask", "Tìm " + HUE + text);
        assertThat(h.criteria("ask")).as(text).isEmpty();
    }
    /** Every "number + people / rooms" of the sentence is applied with its value, or nothing is. */
    @Test void noCountIsDroppedInAnyOrderOrSeparator() {
        record Part(String text, String field, String value) {}
        var groups = List.of(
                List.of(new Part("tối đa 2 triệu/đêm", "maxPrice", "2000000"), new Part("dưới 1,5 triệu/đêm", "maxPrice", "1500000"), new Part("từ 900.000 đồng/đêm", "minPrice", "900000")),
                List.of(new Part("4 sao", "starRatings", "[4]")), List.of(new Part("5/12/2026", "checkIn", "2026-12-05"), new Part("ngày mai", "checkIn", "2026-11-21")),
                List.of(new Part("2 phòng", "rooms", "2"), new Part("hai phòng", "rooms", "2"), new Part("12 phòng", "rooms", "12")),
                List.of(new Part("3 người lớn", "adults", "3"), new Part("bốn người lớn", "adults", "4")), List.of(new Part("1 trẻ em", "children", "1"), new Part("một trẻ em", "children", "1")));
        var parser = VietnameseParser.reviewedDefaults(); var applied = new AtomicInteger(); var asked = new AtomicInteger();
        var wrong = IntStream.range(1, 64).filter(mask -> Integer.bitCount(mask) > 1).parallel().boxed().flatMap(mask -> {
            var bad = new ArrayList<String>(); var picks = new ArrayList<List<Part>>(); picks.add(List.of());
            for (int g = 0; g < 6; g++) if ((mask >> g & 1) == 1) {
                var next = new ArrayList<List<Part>>();
                for (var pick : picks) for (var part : groups.get(g)) { var l = new ArrayList<>(pick); l.add(part); next.add(l); }
                picks.clear(); picks.addAll(next);
            }
            var random = new Random(mask);
            for (var pick : picks) for (int order = 0; order < 3; order++) {
                var parts = new ArrayList<>(pick); if (order > 0) Collections.shuffle(parts, random);
                for (String glue : List.of(", ", ",", ".", "; ", ";", " và ")) for (String lead : List.of(" ", glue)) {
                    String sentence = "Tìm khách sạn ở Huế" + lead + parts.stream().map(Part::text).collect(Collectors.joining(glue));
                    var got = new TreeMap<String, String>();
                    try {
                        var p = parser.extract(sentence, CLOCK);
                        if (p.clarification() != null) { asked.incrementAndGet(); continue; }
                        p.fields().forEach((k, c) -> { if (!k.equals("cityName")) got.put(k, c.value().isNumber() ? c.value().decimalValue().stripTrailingZeros().toPlainString() : c.value().isTextual() ? c.value().asText() : c.value().toString()); });
                    } catch (IllegalArgumentException | DateTimeException refused) { asked.incrementAndGet(); continue; }
                    var want = new TreeMap<String, String>(); parts.forEach(p -> want.put(p.field(), p.value()));
                    if (got.equals(want)) applied.incrementAndGet(); else bad.add(sentence + " -> " + got);
                }
            }
            return bad.stream();
        }).toList();
        assertThat(wrong).as(wrong.size() + " wrong, " + applied + " applied, " + asked + " asked").isEmpty();
        assertThat(applied.get()).as("asked " + asked).isGreaterThan(asked.get() * 4);
    }

    // ------------------------------------------------------------------ G
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"từ 5 tới 8/12/2026|false", "từ ngày 5 tới ngày 8/12/2026|false", "ngày 5 tới 8 tháng 12 năm 2026|false", "từ 5 tới 8/12|true", "ngày 5 tới ngày 8 tháng 12|true"})
    void aDayRangeWrittenWithToiKeepsBothDays(String text, boolean proposal) {
        accepted(HUE + text, draft(stay(text, "2026-12-05", "2026-12-08")), Map.of("checkIn", "2026-12-05", "checkOut", "2026-12-08"));
        assertThat(validate(draft(stay(text, "2026-12-05", "2026-12-08")), HUE + text).proposes()).isEqualTo(proposal);
        refused(HUE + text, draft(stay(text, "2026-12-08", null)));
    }
    @ParameterizedTest @ValueSource(strings = {"từ 24 đến hết 26/12/2026", "từ 24 tới hết 26/12/2026", "từ ngày 24 đến hết ngày 26/12/2026", "từ 24 đến hết 26/12", "từ 24 tới hết ngày 26 tháng 12"})
    void untilTheEndOfADayNeverLosesTheFirstDay(String text) {
        refused(HUE + text, draft(stay(text, "2026-12-26", null)));
        if (text.contains("tháng")) return; // known, unchanged: untilEndOfDay reads only d/M, so both days are asked here
        accepted(HUE + text, draft(stay(text, "2026-12-24", "2026-12-26")), Map.of("checkIn", "2026-12-24", "checkOut", "2026-12-27"));
        accepted(HUE + text, draft("\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"" + text + "\",\"relative\":\"UNTIL_END_OF_DAY\",\"firstDay\":24,\"lastDay\":26}"), Map.of("checkIn", "2026-12-24", "checkOut", "2026-12-27"));
    }
    @Test void aLostFirstDayNeverReachesTheCriteria() {
        for (String text : List.of("từ 5 tới 8/12/2026", "từ 5 đến hết 8/12/2026")) {
            assertThat(h.model("g" + text.length(), HUE + text, draft(stay(text, "2026-12-08", null))).answer().category()).isEqualTo("NLU_CLARIFICATION");
            assertThat(h.criteria("g" + text.length())).isEmpty();
        }
        h.model("both", HUE + "từ 5 tới 8/12/2026", draft(stay("từ 5 tới 8/12/2026", "2026-12-05", "2026-12-08")));
        assertThat(values(h.criteria("both"))).isEqualTo(Map.of("checkIn", "2026-12-05", "checkOut", "2026-12-08"));
        h.deterministic("fast", HUE + "từ 5 tới 8/12/2026"); assertThat(h.criteria("fast")).isEmpty(); // the fast path reads only "đến"
    }
    /** Every pair of days of 13 months: the last day alone is refused, and "tới" is "đến". */
    @Test void toiIsDenAndTheLastDayAloneIsRefused() {
        int ranges = 0;
        for (var month = YearMonth.of(2026, 11); !month.isAfter(YearMonth.of(2027, 11)); month = month.plusMonths(1))
            for (int first = 1; first <= 31; first++) for (int last = 1; last <= 31; last++) for (String year : List.of("/" + month.getYear(), "")) {
                String end = last + "/" + month.getMonthValue() + year;
                for (String day : List.of("", "ngày ")) for (String het : List.of("", "hết ")) {
                    String den = day + first + " đến " + het + day + end, toi = day + first + " tới " + het + day + end;
                    var a = RelativeDateResolver.absolute(VietnameseParser.normalize(den), TODAY); var b = RelativeDateResolver.absolute(VietnameseParser.normalize(toi), TODAY);
                    assertThat(b).as(toi).isEqualTo(a);
                    if (!het.isEmpty()) assertThat(a).as(den).isEmpty(); else if (a.isPresent()) assertThat(a.get().checkOut()).as(den).isNotNull();
                    assertThat(RelativeDateResolver.untilEndOfDay(first, last, VietnameseParser.normalize(toi), TODAY)).as(toi).isEqualTo(RelativeDateResolver.untilEndOfDay(first, last, VietnameseParser.normalize(den), TODAY));
                    if (last > month.lengthOfMonth() || (first + last) % 9 != 0) continue; // the whole validator on a part of them (stay() refuses exactly what the resolver above does not read as that stay)
                    var only = month.atDay(last); if (year.isEmpty() && only.isBefore(TODAY)) only = only.plusYears(1);
                    for (String text : List.of(den, toi)) { refused(HUE + text, draft(stay(text, only.toString(), null))); ranges++; }
                }
            }
        assertThat(ranges).isGreaterThan(5_000);
    }
    /** Traps 5 and 6: "tối", "tuần tới" and "tới" as the arrival are not a range. */
    @Test void theOtherMeaningsOfToiAreUnchanged() {
        record Case(String sentence, String span, String slots, Map<String, String> expected) {}
        for (var c : List.of(
                new Case("khách sạn ở Huế 2 phòng, tới 8/12/2026", "tới 8/12/2026", slot("rooms", "2", "2 phòng"), Map.of("rooms", "2", "checkIn", "2026-12-08")),
                new Case("khách sạn ở Huế 3 người lớn tới 8/12/2026", "3 người lớn tới 8/12/2026", slot("adults", "3", "3 người lớn"), Map.of("adults", "3", "checkIn", "2026-12-08")),
                new Case("3 người lớn tới Huế 8/12/2026", "tới Huế 8/12/2026", slot("adults", "3", "3 người lớn"), Map.of("adults", "3", "checkIn", "2026-12-08")),
                new Case("khách sạn ở Huế ngày 5 tối 8/12/2026", "ngày 5 tối 8/12/2026", "", Map.of("checkIn", "2026-12-08")),
                new Case("khách sạn ở Huế tối 8/12/2026", "tối 8/12/2026", "", Map.of("checkIn", "2026-12-08"))))
            accepted(c.sentence(), draftWith(c.slots(), stay(c.span(), "2026-12-08", null)), c.expected());
        for (var e : Map.of("tối nay", "TODAY", "tối mai", "TOMORROW").entrySet())
            accepted(HUE + e.getKey(), draft("\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"" + e.getKey() + "\",\"relative\":\"" + e.getValue() + "\"}"), Map.of("checkIn", e.getValue().equals("TODAY") ? "2026-11-20" : "2026-11-21"));
        accepted(HUE + "thứ 6 tuần tới", draft("\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 6 tuần tới\",\"relative\":\"WEEKDAY\",\"weekday\":\"FRIDAY\",\"week\":\"NEXT\"}"), Map.of("checkIn", "2026-11-27"));
        accepted(HUE + "từ 5 đến 8 tháng tới", draft("\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"từ 5 đến 8 tháng tới\",\"relative\":\"DAY_OF_NEXT_MONTH\",\"firstDay\":5,\"lastDay\":8}"), Map.of("checkIn", "2026-12-05", "checkOut", "2026-12-08"));
        assertThat(validate(draft(stay("3 người tới Huế 8/12/2026", "2026-12-03", "2026-12-08")), "3 người tới Huế 8/12/2026").patch()).isEmpty();
    }
}
