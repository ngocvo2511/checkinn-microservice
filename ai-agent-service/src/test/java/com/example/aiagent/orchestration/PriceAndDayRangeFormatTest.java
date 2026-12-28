package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Four format faults that applied a wrong value without asking, on the regex fast path and in the HYBRID v4 validator (scripted
 * offline model, no provider):
 * <ul>
 *   <li>A: the zero after a decimal separator was lost ("1,05 triệu" and "1 triệu 50 nghìn" were 1.500.000);</li>
 *   <li>B: "1.500 nghìn" was 1.500 đồng; with nghìn/ngàn/k a group of exactly three digits is a thousands group;</li>
 *   <li>D: the fast path read "900.000 đồng" as 900 đồng; đồng/vnđ has no decimal part, as in {@link PriceExpressions#amounts};</li>
 *   <li>C: the validator dropped the first day of "5 đến 8/12/2026", so a stay from the 8th could be applied.</li>
 * </ul>
 * Values are read from the criteria after the turn, not from an intermediate text. Today is 2026-11-20.
 */
class PriceAndDayRangeFormatTest {
    static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC);
    static final String CITY = "\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}%s}";
    final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); f.clock.now.set(CLOCK.instant()); }
    @AfterEach void close() throws Exception { f.close(); }

    // ------------------------------------------------------------------ both paths
    static String draft(String more) { return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\"," + CITY.formatted("") + (more.isEmpty() ? "" : "," + more) + "}"; }
    static String price(String kind, String span, long... amounts) {
        return "\"price\":{\"kind\":\"" + kind + "\",\"span\":\"" + span + "\",\"amounts\":" + Arrays.toString(amounts) + "}";
    }
    static String stay(String span, String in, String out) {
        return "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"" + span + "\",\"checkIn\":\"" + in + "\"" + (out == null ? "" : ",\"checkOut\":\"" + out + "\"") + "}";
    }
    static String slotDraft(String field, String value, String span) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\"," + CITY.formatted(",\"" + field + "\":{\"value\":" + value + ",\"span\":\"" + span + "\",\"inferred\":false}") + "}";
    }
    static ExtractionValidator.Outcome validate(String draft, String sentence) {
        return ExtractionValidator.validate(HybridExtraction.parseV4(draft), sentence, SearchCriteriaState.empty(), CLOCK);
    }
    Map<String, SearchCriteriaState.Slot> criteria(String id) { return f.store.findById(id).map(s -> s.criteria().slots()).orElse(Map.of()); }
    AgentOrchestrator.Result deterministic(String id, String sentence) { return f.agent().turnVietnameseWithContext(id, 0, sentence, new AtomicBoolean()); }
    /** The sentence through HYBRID v4 with this draft; it must have reached the model. */
    AgentOrchestrator.Result model(String id, String sentence, String draft) {
        var result = f.hybridV4(u -> draft).turnVietnameseWithContext(id, 0, sentence, new AtomicBoolean());
        assertThat(result.budget().modelRequests()).as(sentence).isEqualTo(1);
        return result;
    }
    void priceIs(String id, String field, Long expected) {
        if (expected == null) assertThat(criteria(id)).as(id).doesNotContainKey(field);
        else { assertThat(criteria(id)).as(id).containsKey(field); assertThat(criteria(id).get(field).value().decimalValue()).as(id + " " + field).isEqualByComparingTo(BigDecimal.valueOf(expected)); }
    }
    static void validatorApplies(String sentence, String draft, Long min, Long max) {
        var outcome = validate(draft, sentence);
        assertThat(outcome.kind()).as(sentence + " " + outcome.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        for (var e : new HashMap<String, Long>() {{ put("minPrice", min); put("maxPrice", max); }}.entrySet())
            if (e.getValue() == null) assertThat(outcome.patch()).as(sentence).doesNotContainKey(e.getKey());
            else assertThat(outcome.patch().get(e.getKey()).value().decimalValue()).as(sentence + " " + e.getKey()).isEqualByComparingTo(BigDecimal.valueOf(e.getValue()));
    }

    // ------------------------------------------------------------------ A and B: prices
    /** text | the amount it states | an amount master read instead (0 = none; the value must not change). */
    static Stream<Arguments> amounts() {
        return Stream.of(
                Arguments.of("1,05 triệu", 1_050_000L, 1_500_000L), Arguments.of("1 triệu 50 nghìn", 1_050_000L, 1_500_000L),
                Arguments.of("một triệu năm mươi nghìn", 1_050_000L, 1_500_000L), Arguments.of("1 triệu 05 nghìn", 1_005_000L, 1_500_000L),
                Arguments.of("1,005 triệu", 1_005_000L, 1_500_000L), Arguments.of("10,05 triệu", 10_050_000L, 10_500_000L),
                Arguments.of("0,09 triệu", 90_000L, 900_000L), Arguments.of("2.05 triệu", 2_050_000L, 2_500_000L),
                // B
                Arguments.of("1.500 nghìn", 1_500_000L, 1_500L), Arguments.of("1.500 ngàn", 1_500_000L, 1_500L),
                Arguments.of("1.050 nghìn", 1_050_000L, 1_500L), Arguments.of("1,500 nghìn", 1_500_000L, 1_500L), Arguments.of("1.500 k", 1_500_000L, 1_500L),
                // D
                Arguments.of("900.000 đồng", 900_000L, 900L), Arguments.of("900,000 đồng", 900_000L, 900L), Arguments.of("900.000 vnđ", 900_000L, 900L),
                Arguments.of("900,000 vnđ", 900_000L, 900L), Arguments.of("90.000 vnd", 90_000L, 90L), Arguments.of("900000 đồng", 900_000L, 0L),
                // unchanged
                Arguments.of("1,25 triệu", 1_250_000L, 0L), Arguments.of("1,50 triệu", 1_500_000L, 0L), Arguments.of("1 triệu rưỡi", 1_500_000L, 0L),
                Arguments.of("1 triệu 200 nghìn", 1_200_000L, 0L), Arguments.of("1500 nghìn", 1_500_000L, 0L), Arguments.of("1,5 nghìn", 1_500L, 0L),
                Arguments.of("1.500 triệu", 1_500_000L, 0L), Arguments.of("0,500 nghìn", 500L, 0L));
    }
    @ParameterizedTest @MethodSource("amounts")
    void theStatedAmountIsAppliedInEveryDirectionOnBothPaths(String text, long amount, long wrong) {
        record Way(String word, String kind, String field) {}
        for (var way : List.of(new Way("tối đa", "MAX", "maxPrice"), new Way("dưới", "MAX", "maxPrice"), new Way("từ", "MIN", "minPrice"))) {
            String span = way.word() + " " + text + "/đêm", sentence = "khách sạn ở Huế " + span, id = way.kind() + way.word().length();
            deterministic(id, sentence);
            if (way.word().equals("từ") && !Character.isDigit(text.charAt(0))) {
                // known, unchanged: "từ" is also the number word "tư", so "từ một triệu ..." is refused as a whole and nothing is applied
                priceIs(id, way.field(), null); continue;
            }
            priceIs(id, way.field(), amount);
            validatorApplies(sentence, draft(price(way.kind(), span, amount)), way.field().equals("minPrice") ? amount : null, way.field().equals("maxPrice") ? amount : null);
            if (wrong > 0) assertThat(validate(draft(price(way.kind(), span, wrong)), sentence).reason()).as(sentence).isEqualTo("NUMBER_MISMATCH");
        }
        String floor = "tối thiểu " + text + "/đêm"; // only the model path reads "tối thiểu"
        model("floor", "khách sạn ở Huế " + floor, draft(price("MIN", floor, amount)));
        priceIs("floor", "minPrice", amount);
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"1.500k|1500000", "1.050k|1050000", "800k|800000", "1,05tr|1050000"})
    void aUnitWithoutASpaceIsReadOnBothPaths(String text, long amount) {
        String span = "tối đa " + text + "/đêm", sentence = "khách sạn ở Huế " + span;
        deterministic("det", sentence);
        priceIs("det", "maxPrice", amount);
        validatorApplies(sentence, draft(price("MAX", span, amount)), null, amount);
    }
    /** Forms the fast path does not read (digits after the unit, two thousands separators, "đ"): asked there, read back by the validator. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"1tr05|1050000", "1.050.000 đồng|1050000", "1.050.000đ|1050000"})
    void unspacedFormsAreReadByTheValidatorOnly(String text, long amount) {
        String span = "tối đa " + text + "/đêm", sentence = "khách sạn ở Huế " + span;
        assertThat(deterministic("det", sentence).answer().category()).isEqualTo("NLU_CLARIFICATION");
        priceIs("det", "maxPrice", null);
        model("v4", sentence, draft(price("MAX", span, amount)));
        priceIs("v4", "maxPrice", amount);
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"từ 1 triệu 50 nghìn đến 2,05 triệu|1050000|2050000", "từ 1.050 nghìn đến 1.500 nghìn|1050000|1500000", "từ 900 nghìn đến 1,05 triệu|900000|1050000",
            "từ 500.000 đồng đến 900.000 đồng|500000|900000", "từ 500,000 vnđ đến 900,000 vnđ|500000|900000", "từ 500.000 đồng đến 1,05 triệu|500000|1050000"})
    void bothBoundsOfARangeAreRead(String text, long min, long max) {
        String sentence = "khách sạn ở Huế " + text + "/đêm";
        deterministic("range", sentence);
        priceIs("range", "minPrice", min); priceIs("range", "maxPrice", max);
        validatorApplies(sentence, draft(price("RANGE", text + "/đêm", min, max)), min, max);
    }
    /** One unit for both amounts ("từ 1,05 đến 2,05 triệu"): the validator only. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"từ 1,05 đến 2,05 triệu|1050000|2050000", "từ 1.050 đến 1.500 nghìn|1050000|1500000", "1.050-1.500k|1050000|1500000"})
    void aSharedUnitFollowsTheSameRule(String text, long min, long max) {
        validatorApplies("khách sạn ở Huế " + text + "/đêm", draft(price("RANGE", text + "/đêm", min, max)), min, max);
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"tầm 1,05 triệu|1050000|840000|1260000", "khoảng 1 triệu 50 nghìn|1050000|840000|1260000", "tầm 1.500 nghìn|1500000|1200000|1800000"})
    void anApproximatePriceIsComputedFromTheStatedAmount(String text, long amount, long min, long max) {
        String sentence = "khách sạn ở Huế " + text + "/đêm";
        assertThat(deterministic("det", sentence).answer().category()).isEqualTo("NLU_CLARIFICATION");
        model("v4", sentence, draft(price("APPROXIMATE", text + "/đêm", amount)));
        priceIs("v4", "minPrice", min); priceIs("v4", "maxPrice", max);
    }
    @Test void aRelativePriceChangeReadsTheSameAmount() {
        var base = SearchCriteriaState.empty().update(patch("{\"cityName\":\"Huế\",\"maxPrice\":2000000}", SearchCriteriaState.Origin.USER_CONFIRMED), CLOCK);
        var outcome = ExtractionValidator.validate(HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"ADD\",\"field\":\"maxPrice\","
                + "\"amountVnd\":1050000,\"span\":\"thêm 1 triệu 50 nghìn\"}]}"), "tăng giá tối đa thêm 1 triệu 50 nghìn", base, CLOCK);
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(outcome.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("3050000");
    }

    /** D: an amount in đồng is whole; anything else is asked on both paths, whatever the model reports. */
    @ParameterizedTest @ValueSource(strings = {"900.5 đồng", "1.50 đồng", "1,5 vnđ", "900.00 đồng", "900.0000 đồng", "9000.000 đồng"})
    void aDecimalAmountInDongIsAsked(String text) {
        for (String word : List.of("tối đa", "dưới", "từ")) {
            String span = word + " " + text + "/đêm", sentence = "khách sạn ở Huế " + span, id = "dong" + word.length();
            assertThat(deterministic(id, sentence).answer().category()).as(sentence).isEqualTo("NLU_CLARIFICATION");
            assertThat(criteria(id)).as(sentence).isEmpty();
            for (long guess : new long[]{900, 901, 1, 2, 9_000, 90_000, 900_000, 9_000_000, 1_500, 150, 15})
                assertThat(validate(draft(price(word.equals("từ") ? "MIN" : "MAX", span, guess)), sentence).patch()).as(sentence + " " + guess).isEmpty();
        }
    }
    /** D: several groups, or one unit for two amounts, are asked on the fast path; no part of the number is ever read alone. */
    @ParameterizedTest @ValueSource(strings = {"tối đa 1.050.000 đồng", "tối đa 1.200.000 vnđ", "dưới 1,050,000 vnđ", "từ 1.050.000 đồng", "từ 500.000 đến 900.000 đồng",
            "từ 500,000 đến 900,000 vnđ", "từ 1.050.000 đồng đến 1.200.000 đồng", "tối thiểu 900.000 đồng"})
    void aPartOfAnAmountInDongIsNeverRead(String text) {
        assertThat(deterministic("groups", "khách sạn ở Huế " + text + "/đêm").answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(criteria("groups")).isEmpty();
    }
    /** Trap 1: two amounts glued together are asked, never read as their first part. */
    @ParameterizedTest @ValueSource(strings = {"1,2 triệu rưỡi", "1,05 triệu 500 nghìn", "1,05 triệu rưỡi", "1.2 triệu 50 nghìn"})
    void aDecimalAmountWithATailIsStillAsked(String text) {
        String span = "tối đa " + text + "/đêm", sentence = "khách sạn ở Huế " + span;
        assertThat(deterministic("tail", sentence).answer().category()).isIn("NLU_CLARIFICATION", "INVALID_NLU");
        priceIs("tail", "maxPrice", null);
        assertThat(PriceExpressions.amounts(VietnameseParser.normalize(text))).as(text).isNull();
        for (long guess : new long[]{1_200_000, 1_700_000, 1_050_000, 1_550_000, 1_250_000, 500_000, 2_500_000, 5_500_000})
            assertThat(validate(draft(price("MAX", span, guess)), sentence).patch()).as(text + " " + guess).isEmpty();
    }
    /** Trap 2: the shared replacement also serves stars, rooms and guests; a decimal count is never applied. */
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"3,5 sao|starRatings", "3,05 sao|starRatings", "4.5 sao|starRatings", "2,5 phòng|rooms", "2,05 phòng|rooms", "1,05 người lớn|adults", "1,05 trẻ em|children"})
    void aDecimalCountIsNeverApplied(String text, String field) {
        String sentence = "khách sạn ở Huế " + text;
        assertThat(deterministic("count", sentence).answer().category()).isIn("NLU_CLARIFICATION", "INVALID_NLU", "INVALID_CRITERIA");
        assertThat(criteria("count")).isEmpty();
        int whole = text.charAt(0) - '0'; // what a model could report: the whole part, or the next number up
        for (int guess : new int[]{whole, whole + 1}) if (guess != 5)
            assertThat(validate(slotDraft(field, field.equals("starRatings") ? "[" + guess + "]" : "" + guess, text), sentence).patch()).as(text + " " + guess).isEmpty();
    }
    // ------------------------------------------------------------------ price round trip
    private static final String[] WORDS = {"không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"};
    static String words(int n) {
        if (n >= 100) return WORDS[n / 100] + " trăm" + (n % 100 == 0 ? "" : (n % 100 < 10 ? " linh " : " ") + words(n % 100));
        if (n < 10) return WORDS[n];
        String tens = n < 20 ? "mười" : WORDS[n / 10] + " mươi"; int unit = n % 10;
        return tens + (unit == 0 ? "" : " " + (unit == 5 ? "lăm" : unit == 1 && n > 20 ? "mốt" : WORDS[unit]));
    }
    static String grouped(long n, char separator) { return String.format(Locale.ROOT, "%,d", n).replace(',', separator); }
    /** Many ways to write one amount; each states exactly that amount. */
    static List<String> writings(long vnd) {
        var out = new ArrayList<String>();
        long millions = vnd / 1_000_000, rest = vnd % 1_000_000, thousands = vnd / 1000;
        for (char c : new char[]{'.', ','}) {
            out.add(grouped(vnd, c) + " đồng"); out.add(grouped(vnd, c) + "đ"); out.add(grouped(vnd, c) + " vnd");
            if (rest % 1000 == 0) {
                String full = millions + "" + c + String.format("%03d", rest / 1000), shortest = full.replaceAll("0{1,2}$", "");
                for (String unit : List.of(" triệu", " tr", "tr")) { out.add(full + unit); out.add(shortest.matches(".*[.,]") ? shortest + "0" + unit : shortest + unit); }
            }
            if (vnd % 1000 == 0) for (String unit : List.of(" nghìn", " ngàn", " k", "k")) out.add(grouped(thousands, c) + unit);
            else if (vnd % 100 == 0) for (String unit : List.of(" nghìn", " ngàn", "k")) out.add(thousands + "" + c + vnd % 1000 / 100 + unit);
        }
        out.add(vnd + " đồng");
        if (vnd % 1000 == 0) for (String unit : List.of(" nghìn", " ngàn", "k")) out.add(thousands + unit);
        if (vnd % 1000 == 0 && vnd < 1_000_000) out.add(words((int) thousands) + " nghìn");
        if (millions > 0 && rest == 0) { out.add(millions + " triệu"); out.add(words((int) millions) + " triệu"); }
        if (millions > 0 && rest == 500_000) { out.add(millions + " triệu rưỡi"); out.add(words((int) millions) + " triệu rưỡi"); }
        if (millions > 0 && rest > 0 && rest % 1000 == 0) {
            out.add(millions + " triệu " + rest / 1000 + " nghìn"); out.add(millions + " triệu " + String.format("%03d", rest / 1000) + " nghìn");
            out.add(millions + " triệu " + rest / 1000 + " ngàn"); out.add(millions + " triệu " + rest / 1000 + "k");
            out.add(words((int) millions) + " triệu " + words((int) (rest / 1000)) + " nghìn");
        }
        return out;
    }
    /** Every amount written many ways reads back as itself or asks; never as another amount. */
    @Test void aWrittenAmountIsReadBackAsItselfOrAskedOnBothPaths() {
        var parser = VietnameseParser.reviewedDefaults();
        var read = new AtomicInteger(); var fast = new AtomicInteger(); var all = new AtomicInteger();
        var wrong = LongStream.of(5_000, 35_000, 133_300) // every 5.000 up to 1.500.000, then wider steps up to 20.000.000
                .flatMap(step -> LongStream.iterate(10_000, v -> v <= (step == 5_000 ? 1_500_000 : 20_000_000), v -> v + step)).distinct()
                .parallel().boxed().flatMap(vnd -> writings(vnd).stream().flatMap(text -> {
                    all.incrementAndGet(); var bad = new ArrayList<String>(); var stated = BigDecimal.valueOf(vnd);
                    String span = "tối đa " + text + "/đêm", sentence = "khách sạn ở Huế " + span;
                    var amount = PriceExpressions.money(VietnameseParser.normalize(span));
                    if (amount != null) { read.incrementAndGet(); if (amount.compareTo(stated) != 0) bad.add("validator " + text + " -> " + amount.toPlainString() + ", stated " + vnd); }
                    try {
                        var proposal = parser.extract(sentence, CLOCK); var max = proposal.fields().get("maxPrice");
                        if (proposal.clarification() == null) {
                            fast.incrementAndGet();
                            if (max == null || max.value().decimalValue().compareTo(stated) != 0) bad.add("fast path " + text + " -> " + max + ", stated " + vnd);
                        }
                    } catch (IllegalArgumentException asked) { /* the turn asks again */ }
                    return bad.stream();
                })).toList();
        assertThat(wrong).as(wrong.size() + " wrong of " + all).isEmpty();
        assertThat(read.get()).as("the check is not empty: read by the validator").isGreaterThan(all.get() * 9 / 10);
        assertThat(fast.get()).as("the check is not empty: read by the fast path").isGreaterThan(all.get() / 3);
    }

    // ------------------------------------------------------------------ C: "d đến d/M[/yyyy]"
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"5 đến 8/12/2026|false", "ngày 5 đến ngày 8/12/2026|false", "ngày 5 đến ngày 8 tháng 12 năm 2026|false",
            "từ ngày 5 đến 8/12/2026|false", "vào ngày 5 đến 8/12/2026|false", "5 đến 8/12|true", "ngày 5 đến ngày 8 tháng 12|true"})
    void aDayRangeWrittenWithDenKeepsBothDays(String text, boolean proposal) {
        String sentence = "khách sạn ở Huế " + text;
        var patch = validate(draft(stay(text, "2026-12-05", "2026-12-08")), sentence).patch();
        assertThat(patch).containsKeys("checkIn", "checkOut");
        for (var e : Map.of("checkIn", "2026-12-05", "checkOut", "2026-12-08").entrySet()) {
            assertThat(patch.get(e.getKey()).value().asText()).isEqualTo(e.getValue());
            assertThat(patch.get(e.getKey()).origin() == SearchCriteriaState.Origin.MODEL_PROPOSED).as("needs confirmation").isEqualTo(proposal);
        }
    }
    /** "5 đến 8/12/2026" alone is read by the fast path; after "vào ngày" the model reads it (since batch 3e). Both give the same stay. */
    @Test void theStayInTheCriteriaIsTheSameOnBothPaths() {
        deterministic("fast", "khách sạn ở Huế từ 5 đến 8/12/2026");
        model("v4", "khách sạn ở Huế vào ngày 5 đến 8/12/2026", draft(stay("ngày 5 đến 8/12/2026", "2026-12-05", "2026-12-08")));
        for (String id : List.of("fast", "v4")) {
            assertThat(criteria(id).get("checkIn").value().asText()).as(id).isEqualTo("2026-12-05");
            assertThat(criteria(id).get("checkOut").value().asText()).as(id).isEqualTo("2026-12-08");
        }
    }
    /** The dangerous side of C: a model that reported only the second day was accepted and the stay started on the 8th. */
    @ParameterizedTest @ValueSource(strings = {"5 đến 8/12/2026", "ngày 5 đến ngày 8/12/2026", "ngày 5 đến ngày 8 tháng 12 năm 2026", "5 đến 8/12", "2 người lớn 5 đến 8/12/2026"})
    void aDraftThatLostTheFirstDayIsRefused(String text) {
        String sentence = "khách sạn ở Huế " + text;
        assertThat(validate(draft(stay(text, "2026-12-08", null)), sentence).patch()).isEmpty();
    }
    @Test void aLostFirstDayNeverReachesTheCriteria() {
        String sentence = "khách sạn ở Huế vào ngày 5 đến 8/12/2026";
        assertThat(model("lost", sentence, draft(stay("ngày 5 đến 8/12/2026", "2026-12-08", null))).answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(criteria("lost")).isEmpty();
    }
    /** The recorded answer of the model for PROBE3E-014 (synthetic sentence), refused with DATE_MISMATCH before. */
    @Test void probe3e014IsAccepted() {
        var outcome = validate("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Đà Lạt\",\"span\":\"Đà Lạt\",\"inferred\":false}},"
                + stay("ngày 5 đến 8/10/2028", "2028-10-05", "2028-10-08") + "}", "Tìm khách sạn ở Đà Lạt vào ngày 5 đến 8/10/2028");
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(outcome.patch().get("checkIn").value().asText()).isEqualTo("2028-10-05");
        assertThat(outcome.patch().get("checkOut").value().asText()).isEqualTo("2028-10-08");
    }
    /** "-" and "đến" give the same stay for every pair of days, real or not, with and without the year. */
    @Test void aDashAndDenAreTheSameRange() {
        int stays = 0;
        for (var month = YearMonth.of(2026, 11); !month.isAfter(YearMonth.of(2027, 11)); month = month.plusMonths(1))
            for (int first = 1; first <= 31; first++) for (int last = 1; last <= 31; last++) for (String year : List.of("/" + month.getYear(), "")) {
                String end = last + "/" + month.getMonthValue() + year;
                var dash = RelativeDateResolver.absolute(first + "-" + end, TODAY);
                for (String text : List.of(first + " den " + end, "ngay " + first + " den ngay " + end, "tu " + first + " den " + end, "tu ngay " + first + " den " + end))
                    assertThat(RelativeDateResolver.absolute(text, TODAY)).as(text).isEqualTo(dash);
                if (first < last && last <= month.lengthOfMonth() && !year.isEmpty()) {
                    assertThat(dash).as(end).contains(new RelativeDateResolver.Stay(month.atDay(first), month.atDay(last), false)); stays++;
                }
            }
        assertThat(stays).isGreaterThan(5000);
    }
    /** Trap 3: "đến hết" stays the UNTIL_END_OF_DAY form (check-out the next day), also when the model sends ABSOLUTE 24..26. */
    @Test void untilTheEndOfADayIsUnchanged() {
        String text = "từ 24 đến hết 26/12", sentence = "khách sạn ở Huế " + text;
        String special = "\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"" + text + "\",\"relative\":\"UNTIL_END_OF_DAY\",\"firstDay\":24,\"lastDay\":26}";
        for (String draft : List.of(draft(stay(text, "2026-12-24", "2026-12-26")), draft(special))) {
            var outcome = validate(draft, sentence);
            assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
            assertThat(outcome.patch().get("checkIn").value().asText()).isEqualTo("2026-12-24");
            assertThat(outcome.patch().get("checkOut").value().asText()).isEqualTo("2026-12-27");
        }
    }
    /** Trap 4: a reversed range asks the stay again like "28-2/1/2027"; it is never guessed as 28 December. */
    @Test void aReversedRangeIsAskedAndNeverGuessed() {
        String text = "ngày 28 đến 2/1/2027", sentence = "khách sạn ở Huế vào " + text;
        assertThat(model("r1", sentence, draft(stay(text, "2027-01-28", "2027-01-02"))).answer().category()).isEqualTo("INVALID_CRITERIA");
        assertThat(model("r2", sentence, draft(stay(text, "2026-12-28", "2027-01-02"))).answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(model("r3", sentence, draft(stay(text, "2027-01-02", null))).answer().category()).isEqualTo("NLU_CLARIFICATION");
        for (String fast : List.of("28-2/1/2027", "từ 28 đến 2/1/2027")) {
            var asked = deterministic("f" + fast.length(), "khách sạn ở Huế " + fast);
            assertThat(asked.answer().category()).as(fast).isEqualTo("INVALID_CRITERIA");
            assertThat(asked.answer().message()).contains("xác nhận lại cặp ngày nhận và trả phòng");
        }
        for (String id : List.of("r1", "r2", "r3", "f11", "f18")) assertThat(criteria(id)).as(id).isEmpty();
    }
    /** Trap 5: "đến" of a price or next to a guest count. */
    @Test void denOfAPriceOrAGuestCountIsNotADayRange() {
        String price = "từ 1 đến 2 triệu/đêm", days = "5 đến 8/12/2026", sentence = "khách sạn ở Huế " + price + ", " + days;
        var outcome = validate(draft(price("RANGE", price, 1_000_000, 2_000_000) + "," + stay(days, "2026-12-05", "2026-12-08")), sentence);
        validatorApplies(sentence, draft(price("RANGE", price, 1_000_000, 2_000_000) + "," + stay(days, "2026-12-05", "2026-12-08")), 1_000_000L, 2_000_000L);
        assertThat(outcome.patch().get("checkIn").value().asText()).isEqualTo("2026-12-05");
        assertThat(outcome.patch().get("checkOut").value().asText()).isEqualTo("2026-12-08");
        // the whole phrase as the span
        assertThat(RelativeDateResolver.absolute("tu 1 den 2 trieu, 5 den 8/12/2026", TODAY)).contains(new RelativeDateResolver.Stay(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 8), false));
        assertThat(RelativeDateResolver.absolute("2 nguoi lon 5 den 8/12/2026", TODAY)).contains(new RelativeDateResolver.Stay(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 8), false));
        assertThat(RelativeDateResolver.absolute("2 nguoi lon den 8/12/2026", TODAY)).contains(new RelativeDateResolver.Stay(LocalDate.of(2026, 12, 8), null, false));
    }
    /** Trap 6: a day that does not exist. */
    @ParameterizedTest @ValueSource(strings = {"30 đến 31/11/2026", "30 đến 31/11", "28 đến 30/2/2027"})
    void aDayThatDoesNotExistIsAsked(String text) {
        String sentence = "khách sạn ở Huế " + text;
        for (String[] guess : new String[][]{{"2026-11-30", "2026-12-01"}, {"2026-11-30", null}, {"2027-02-28", "2027-03-02"}})
            assertThat(validate(draft(stay(text, guess[0], guess[1])), sentence).patch()).as(text).isEmpty();
        assertThat(deterministic("unreal", sentence).answer().category()).isIn("NLU_CLARIFICATION", "INVALID_NLU");
        assertThat(criteria("unreal")).isEmpty();
    }
    /** Full dates and the other link words read as before. */
    @Test void completeDatesAreUnchanged() {
        var both = new RelativeDateResolver.Stay(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26), false);
        assertThat(RelativeDateResolver.absolute("24/12/2026 den 26/12/2026", TODAY)).contains(both);
        assertThat(RelativeDateResolver.absolute("ngay 24/12/2026 den ngay 26/12/2026", TODAY)).contains(both);
        assertThat(RelativeDateResolver.absolute("24/12 den 26/12", TODAY)).contains(new RelativeDateResolver.Stay(both.checkIn(), both.checkOut(), true));
    }
}
