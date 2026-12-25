package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.UserMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 2: extraction contract v4 (offline, no model). The model only extracts and classifies; these tests check that
 * code computes every price range, date, star floor and relative change from the spans, and refuses what it cannot re-read.
 * Clock: Wednesday 2027-03-10 (Asia/Ho_Chi_Minh), the advanced-dev clock.
 */
class HybridV4ContractTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final Clock CLOCK = Clock.fixed(Instant.parse("2027-03-10T03:00:00Z"), ZoneOffset.UTC);
    static final String V3_ONLY = "{\"action\":\"CLARIFY\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[]}";

    static String city(String value) { return "\"cityName\":{\"value\":\"" + value + "\",\"span\":\"" + value + "\",\"inferred\":false}"; }
    static String draft(String intent, String body) { return "{\"action\":\"CRITERIA\",\"intent\":\"" + intent + "\"" + (body.isEmpty() ? "" : "," + body) + "}"; }
    static ExtractionValidator.Outcome validate(String raw, String sentence, SearchCriteriaState criteria) {
        return ExtractionValidator.validate(HybridExtraction.parseV4(raw), sentence, criteria, CLOCK);
    }
    static ExtractionValidator.Outcome validate(String raw, String sentence) { return validate(raw, sentence, SearchCriteriaState.empty()); }
    static SearchCriteriaState criteria(String raw) {
        try {
            var patch = new HashMap<String, SearchCriteriaState.Slot>();
            JSON.readTree(raw).fields().forEachRemaining(e -> patch.put(e.getKey(), new SearchCriteriaState.Slot(e.getValue(), SearchCriteriaState.Origin.USER_CONFIRMED)));
            return SearchCriteriaState.empty().update(patch, CLOCK);
        } catch (Exception e) { throw new AssertionError(e); }
    }
    static final String BASE = "{\"cityName\":\"Huế\",\"checkIn\":\"2027-03-20\",\"checkOut\":\"2027-03-22\",\"adults\":2,\"children\":0,\"rooms\":1,\"starRatings\":[4,5]}";
    static String value(ExtractionValidator.Outcome outcome, String key) {
        var node = outcome.patch().get(key).value();
        return node.isNumber() ? node.decimalValue().stripTrailingZeros().toPlainString() : node.toString();
    }
    static SearchCriteriaState.Origin origin(ExtractionValidator.Outcome outcome, String key) { return outcome.patch().get(key).origin(); }
    static void accepted(ExtractionValidator.Outcome outcome) {
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }

    // ------------------------------------------------------------ parse
    @Test void v4IsItsOwnStrictContractAndOlderContractsAreUnchanged() throws Exception {
        assertThat(HybridExtraction.PROMPT_REVISION_V4).isEqualTo("v4-r11"); // phase 10 contract C2
        assertThat(HybridExtraction.schemaV4()).contains("starsAtLeast").contains("operations").contains("UNTIL_END_OF_DAY");
        // v4-r3: maxPrice/minPrice exist only as relative-change operation fields, never as a model slot
        assertThat(JSON.readTree(HybridExtraction.schemaV4()).at("/properties/slots/properties").has("maxPrice")).isFalse();
        // empty keys may be left out in v4 only
        assertThat(HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"HOTEL_DETAIL\"}").slots()).isEmpty();
        assertThatThrownBy(() -> HybridExtraction.parseV3("{\"action\":\"CRITERIA\",\"intent\":\"HOTEL_DETAIL\"}")).isInstanceOf(IllegalArgumentException.class);
        String withPrice = V3_ONLY.substring(0, V3_ONLY.length() - 1) + ",\"price\":{\"kind\":\"MAX\",\"span\":\"x\",\"amounts\":[1]}}";
        assertThatThrownBy(() -> HybridExtraction.parseV3(withPrice)).isInstanceOf(IllegalArgumentException.class);
        assertThat(HybridExtraction.parseV4(withPrice).v4().price().kind()).isEqualTo(HybridExtraction.PriceKind.MAX);
        // NIGHTS is v4 only
        String nights = "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{},\"stay\":{\"kind\":\"NIGHTS\",\"span\":\"2 đêm\",\"nights\":2,\"nightsSpan\":\"2 đêm\"},\"unsupported\":[]}";
        assertThatThrownBy(() -> HybridExtraction.parseV3(nights)).isInstanceOf(IllegalArgumentException.class);
        assertThat(HybridExtraction.parseV4(nights).stay().kind()).isEqualTo(HybridExtraction.Kind.NIGHTS);
    }
    @Test void v4ShapesAreStrict() {
        for (String bad : List.of(
                draft("SEARCH", "\"slots\":{\"maxPrice\":{\"value\":1,\"span\":\"1\",\"inferred\":false}}"),           // prices are not slots in v4
                draft("SEARCH", "\"price\":{\"kind\":\"RANGE\",\"span\":\"a\",\"amounts\":[1]}"),                       // range needs two amounts
                draft("SEARCH", "\"price\":{\"kind\":\"MAX\",\"span\":\"a\",\"amounts\":[1,2]}"),
                draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"price\",\"amount\":1,\"span\":\"a\"}]"),     // ADD only counts/nights
                draft("REFINE", "\"operations\":[{\"op\":\"REMOVE\",\"field\":\"adults\",\"span\":\"a\"}]"),
                draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":0,\"span\":\"a\"}]"),
                draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"adults\",\"amount\":-1,\"span\":\"a\"}]"),
                draft("SEARCH", "\"starsAtLeast\":{\"value\":6,\"span\":\"6 sao\"}"),
                draft("SEARCH", "\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 7\",\"relative\":\"WEEKDAY\",\"weekday\":\"SATURDAY\"}"), // week missing
                draft("SEARCH", "\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"a\",\"relative\":\"TOMORROW\",\"firstDay\":3}"),
                draft("SEARCH", "\"stay\":{\"kind\":\"NIGHTS\",\"span\":\"a\",\"checkIn\":\"2027-03-12\",\"nights\":2,\"nightsSpan\":\"a\"}"),
                draft("SEARCH", "\"code\":\"POOL\"")))
            assertThatThrownBy(() -> HybridExtraction.parseV4(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------ price (code computes)
    @Test void approximatePriceIsPlusMinusTwentyPercentRoundedByCode() {
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Đà Nẵng") + "},\"price\":{\"kind\":\"APPROXIMATE\",\"span\":\"tầm 1tr2/đêm\",\"amounts\":[1200000]}"),
                "tầm 1tr2/đêm ở Đà Nẵng");
        accepted(outcome);
        assertThat(value(outcome, "minPrice")).isEqualTo("960000");
        assertThat(value(outcome, "maxPrice")).isEqualTo("1440000");
    }
    @Test void shortMillionFormIsReadOnlyInsideTheV4PriceCheck() {
        assertThat(ExtractionValidator.shortMillions("ko quá 1tr2/đêm, khoảng 2tr5, 1tr250")).isEqualTo("ko quá 1,2 triệu/đêm, khoảng 2,5 triệu, 1tr250");
        var max = validate(draft("SEARCH", "\"slots\":{" + city("Nha Trang") + "},\"price\":{\"kind\":\"MAX\",\"span\":\"k qua 1tr5/dem\",\"amounts\":[1500000]}"), "k qua 1tr5/dem o Nha Trang");
        accepted(max);
        assertThat(value(max, "maxPrice")).isEqualTo("1500000");
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"price\":{\"kind\":\"MAX\",\"span\":\"ko quá 1tr250/đêm\",\"amounts\":[1250000]}"), "ks Huế ko quá 1tr250/đêm").kind())
                .as("a three-digit tail is not read").isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }
    @Test void rangeIsOneSpanWithASharedUnit() {
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Vũng Tàu") + "},\"price\":{\"kind\":\"RANGE\",\"span\":\"từ 500 đến 700 nghìn/đêm\",\"amounts\":[500000,700000]}"),
                "từ 500 đến 700 nghìn/đêm ở Vũng Tàu");
        accepted(outcome);
        assertThat(value(outcome, "minPrice")).isEqualTo("500000");
        assertThat(value(outcome, "maxPrice")).isEqualTo("700000");
    }
    @Test void teencodeMaximumDirectionsAreReadBack() {
        for (String phrase : List.of("ko quá 1tr/đêm", "k quá 1tr/đêm", "hong quá 1tr/đêm", "max 1tr/đêm", "tối đa 1tr/đêm", "dưới 1tr/đêm")) {
            var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"price\":{\"kind\":\"MAX\",\"span\":\"" + phrase + "\",\"amounts\":[1000000]}"),
                    "ks ở Huế " + phrase);
            assertThat(outcome.kind()).as(phrase + " " + outcome.reason()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
            assertThat(value(outcome, "maxPrice")).as(phrase).isEqualTo("1000000");
            assertThat(outcome.patch()).as(phrase).doesNotContainKey("minPrice");
        }
    }
    @Test void priceThatCodeCannotReadBackIsRefused() {
        String sentence = "ks ở Huế không quá 1tr/đêm";
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"price\":{\"kind\":\"MIN\",\"span\":\"không quá 1tr/đêm\",\"amounts\":[1000000]}"), sentence).reason())
                .as("wrong direction").isEqualTo("PRICE_DIRECTION");
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"price\":{\"kind\":\"MAX\",\"span\":\"không quá 1tr/đêm\",\"amounts\":[1500000]}"), sentence).reason())
                .as("wrong amount").isEqualTo("NUMBER_MISMATCH");
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "}"), sentence).reason()).as("dropped price").isEqualTo("UNREPORTED_PRICE");
        // decision kept: no per-night word → asked again (the whole-trip budget too)
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"price\":{\"kind\":\"MAX\",\"span\":\"không quá 3tr\",\"amounts\":[3000000]}"), "ks ở Huế không quá 3tr").reason())
                .isEqualTo("PRICE_SCOPE");
    }

    // ------------------------------------------------------------ stars
    @Test void starFloorBecomesTheListOnlyWithItsDirectionWord() {
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Sa Pa") + "},\"starsAtLeast\":{\"value\":3,\"span\":\"3 sao trở lên\"}"), "ks 3 sao trở lên ở Sa Pa");
        accepted(outcome);
        assertThat(value(outcome, "starRatings")).isEqualTo("[3,4,5]");
        // Dev round 3 (ADV10D-003): without a lower-bound word the stars are exactly the written number.
        var exact = validate(draft("SEARCH", "\"slots\":{" + city("Sa Pa") + "},\"starsAtLeast\":{\"value\":3,\"span\":\"3 sao\"}"), "ks 3 sao ở Sa Pa");
        accepted(exact);
        assertThat(value(exact, "starRatings")).isEqualTo("[3]");
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Sa Pa") + "},\"starsAtLeast\":{\"value\":4,\"span\":\"3 sao trở lên\"}"), "ks 3 sao trở lên ở Sa Pa").reason())
                .isEqualTo("NUMBER_MISMATCH");
    }

    // ------------------------------------------------------------ dates (all proposals)
    @Test void weekdayIsComputedAndProposed() {
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Vũng Tàu") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 7 này\",\"relative\":\"WEEKDAY\",\"weekday\":\"SATURDAY\",\"week\":\"THIS\",\"nights\":2,\"nightsSpan\":\"2 đêm\"}"),
                "Vũng Tàu thứ 7 này ở 2 đêm");
        accepted(outcome);
        assertThat(value(outcome, "checkIn")).isEqualTo("\"2027-03-13\"");
        assertThat(value(outcome, "checkOut")).isEqualTo("\"2027-03-15\"");
        assertThat(origin(outcome, "checkIn")).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
        var next = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 6 tuần sau\",\"relative\":\"WEEKDAY\",\"weekday\":\"FRIDAY\",\"week\":\"NEXT\"}"),
                "Huế thứ 6 tuần sau");
        accepted(next);
        assertThat(value(next, "checkIn")).isEqualTo("\"2027-03-19\"");
        // the model's weekday must be the one in the span
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 6 tuần sau\",\"relative\":\"WEEKDAY\",\"weekday\":\"SATURDAY\",\"week\":\"NEXT\"}"),
                "Huế thứ 6 tuần sau").kind()).isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
        // a weekday already past this week is not silently moved
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 2 này\",\"relative\":\"WEEKDAY\",\"weekday\":\"MONDAY\",\"week\":\"THIS\"}"),
                "Huế thứ 2 này").kind()).isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }
    @Test void daysOfNextMonthAndUntilTheEndOfADayAreComputedAndProposed() {
        var month = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"ngày 2 đến ngày 5 tháng sau\",\"relative\":\"DAY_OF_NEXT_MONTH\",\"firstDay\":2,\"lastDay\":5}"),
                "Huế ngày 2 đến ngày 5 tháng sau");
        accepted(month);
        assertThat(value(month, "checkIn")).isEqualTo("\"2027-04-02\"");
        assertThat(value(month, "checkOut")).isEqualTo("\"2027-04-05\"");
        assertThat(origin(month, "checkOut")).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
        var until = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"từ 24 đến hết 26/3\",\"relative\":\"UNTIL_END_OF_DAY\",\"firstDay\":24,\"lastDay\":26}"),
                "Huế từ 24 đến hết 26/3");
        accepted(until);
        assertThat(value(until, "checkIn")).isEqualTo("\"2027-03-24\"");
        assertThat(value(until, "checkOut")).as("the night of the 26th is included").isEqualTo("\"2027-03-27\"");
        assertThat(origin(until, "checkIn")).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
        // day numbers the span does not hold are refused
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"ngày 2 đến ngày 5 tháng sau\",\"relative\":\"DAY_OF_NEXT_MONTH\",\"firstDay\":3,\"lastDay\":5}"),
                "Huế ngày 2 đến ngày 5 tháng sau").kind()).isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }
    @Test void bareNightsNeedTheCurrentCheckIn() {
        String nights = draft("REFINE", "\"stay\":{\"kind\":\"NIGHTS\",\"span\":\"ở 3 đêm\",\"nights\":3,\"nightsSpan\":\"3 đêm\"}");
        assertThat(validate(nights, "ở 3 đêm nha").reason()).isEqualTo(ExtractionValidator.BASE_MISSING);
        var outcome = validate(nights, "ở 3 đêm nha", criteria(BASE));
        accepted(outcome);
        assertThat(value(outcome, "checkIn")).isEqualTo("\"2027-03-20\"");
        assertThat(value(outcome, "checkOut")).isEqualTo("\"2027-03-23\"");
    }

    // ------------------------------------------------------------ operations
    @Test void addAndSubtractAreComputedFromTheCurrentCriteria() {
        var add = validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"adults\",\"amount\":1,\"span\":\"thêm 1 người lớn\"}]"), "thêm 1 người lớn nữa nha", criteria(BASE));
        accepted(add);
        assertThat(value(add, "adults")).isEqualTo("3");
        assertThat(value(add, "rooms")).as("the occupancy group is replaced whole").isEqualTo("1");
        var nights = validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"nights\",\"amount\":2,\"span\":\"ở thêm 2 đêm\"}]"), "ở thêm 2 đêm", criteria(BASE));
        accepted(nights);
        assertThat(value(nights, "checkOut")).isEqualTo("\"2027-03-24\"");
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"SUBTRACT\",\"field\":\"rooms\",\"amount\":1,\"span\":\"bớt 1 phòng\"}]"), "bớt 1 phòng", criteria(BASE)).reason())
                .as("result below the bound").isEqualTo("INVALID_VALUE");
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"adults\",\"amount\":2,\"span\":\"thêm 1 người lớn\"}]"), "thêm 1 người lớn", criteria(BASE)).reason())
                .as("amount read back from the span").isEqualTo("NUMBER_MISMATCH");
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"adults\",\"amount\":1,\"span\":\"thêm 1 người lớn\"}]"), "thêm 1 người lớn").reason())
                .as("no base value: asked again").isEqualTo(ExtractionValidator.BASE_MISSING);
    }
    /**
     * 3b r2 (ADV10D-016): with R126 retired, "ở thêm một đêm" reaches the model, which answers ADD nights 1; the amount of a
     * nights / SHIFT_DAYS operation is read back from a number written in words before "đêm"/"ngày" too. The shared
     * normalizeGrammar is not changed, so the regex (DETERMINISTIC) reading of these sentences stays as it was.
     */
    @Test void nightsAndShiftAmountsWrittenInWordsAreReadBackFromTheSpan() {
        String longStay = BASE.replace("\"checkOut\":\"2027-03-22\"", "\"checkOut\":\"2027-03-25\"");
        var more = validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"nights\",\"amount\":1,\"span\":\"ở thêm một đêm\"}]"), "ở thêm một đêm", criteria(BASE));
        accepted(more);
        assertThat(value(more, "checkIn")).isEqualTo("\"2027-03-20\"");
        assertThat(value(more, "checkOut")).isEqualTo("\"2027-03-23\"");
        var shorter = validate(draft("REFINE", "\"operations\":[{\"op\":\"SUBTRACT\",\"field\":\"nights\",\"amount\":2,\"span\":\"rút ngắn hai đêm\"}]"), "rút ngắn hai đêm", criteria(longStay));
        accepted(shorter);
        assertThat(value(shorter, "checkOut")).isEqualTo("\"2027-03-23\"");
        var shift = validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":1,\"span\":\"dời lại một ngày\"}]"), "dời lại một ngày", criteria(BASE));
        accepted(shift);
        assertThat(value(shift, "checkIn")).isEqualTo("\"2027-03-21\"");
        assertThat(value(shift, "checkOut")).isEqualTo("\"2027-03-23\"");
        // the word number is still checked against the model amount, and needs its unit word
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"nights\",\"amount\":2,\"span\":\"ở thêm một đêm\"}]"), "ở thêm một đêm", criteria(BASE)).reason())
                .isEqualTo("NUMBER_MISMATCH");
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"nights\",\"amount\":1,\"span\":\"ở thêm một chút\"}]"), "ở thêm một chút", criteria(BASE)).reason())
                .isEqualTo("NUMBER_MISMATCH");
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":1,\"span\":\"dời lại một đêm\"}]"), "dời lại một đêm", criteria(BASE)).reason())
                .as("a shift counts days, not nights").isEqualTo("NUMBER_MISMATCH");
        assertThat(ExtractionValidator.operationNumber("o them hai muoi dem", "dem")).isEqualTo(20);
        assertThat(ExtractionValidator.operationNumber("o them 2 dem", "dem")).isEqualTo(2);
        assertThat(ExtractionValidator.operationNumber("mot dem roi them mot dem", "dem")).as("two unit words").isEqualTo(-1);
        assertThat(ExtractionValidator.operationNumber("dem", "dem")).isEqualTo(-1);
    }
    @Test void shiftAndRemoveChangeOnlyWhatTheCriteriaHold() {
        var shift = validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":2,\"span\":\"lùi lại 2 ngày\"}]"), "lùi lại 2 ngày", criteria(BASE));
        accepted(shift);
        assertThat(value(shift, "checkIn")).isEqualTo("\"2027-03-22\"");
        assertThat(value(shift, "checkOut")).isEqualTo("\"2027-03-24\"");
        var remove = validate(draft("REFINE", "\"operations\":[{\"op\":\"REMOVE\",\"field\":\"starRatings\",\"span\":\"bỏ điều kiện 4 sao\"}]"), "bỏ điều kiện 4 sao đi", criteria(BASE));
        accepted(remove);
        assertThat(remove.patch().get("starRatings").value().isNull()).isTrue();
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"REMOVE\",\"field\":\"price\",\"span\":\"bỏ giá\"}]"), "bỏ giá đi", criteria(BASE)).reason())
                .as("nothing to remove").isEqualTo(ExtractionValidator.BASE_MISSING);
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":2,\"span\":\"lùi lại 2 ngày\"}]"), "lùi lại 2 ngày").reason())
                .isEqualTo(ExtractionValidator.BASE_MISSING);
    }

    /** Dev round 1 (ADV10D-013): the model returned -1 for "lùi lại 1 ngày"; the direction is read from the words. */
    @Test void shiftDirectionComesFromTheWordsNotTheModelSign() {
        for (int sign : List.of(1, -1)) {
            var later = validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":" + sign + ",\"span\":\"lùi lại 1 ngày\"}]"), "lùi lại 1 ngày", criteria(BASE));
            accepted(later);
            assertThat(value(later, "checkIn")).isEqualTo("\"2027-03-21\"");
            var earlier = validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":" + sign + ",\"span\":\"sớm hơn 2 ngày\"}]"), "sớm hơn 2 ngày", criteria(BASE));
            assertThat(earlier.kind()).as(earlier.reason()).isEqualTo(ExtractionValidator.Kind.REJECTED); // amount 1 vs span 2
            var earlier2 = validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":" + 2 * sign + ",\"span\":\"sớm hơn 2 ngày\"}]"), "sớm hơn 2 ngày", criteria(BASE));
            accepted(earlier2);
            assertThat(value(earlier2, "checkIn")).isEqualTo("\"2027-03-18\"");
            assertThat(value(earlier2, "checkOut")).isEqualTo("\"2027-03-20\"");
        }
        assertThat(validate(draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":2,\"span\":\"dời 2 ngày\"}]"), "dời 2 ngày", criteria(BASE)).reason())
                .as("no direction word: asked again").isEqualTo("INVALID_VALUE");
    }
    /** Dev round 1 (ADV10D-026): "trả phòng D" alone keeps the current check-in. */
    @Test void checkOutOnlyCorrectionKeepsTheCheckIn() {
        String raw = draft("REFINE", "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"trả phòng 23/3/2027\",\"checkOut\":\"2027-03-23\"}");
        var outcome = validate(raw, "sửa lại: trả phòng 23/3/2027", criteria(BASE));
        accepted(outcome);
        assertThat(value(outcome, "checkIn")).isEqualTo("\"2027-03-20\"");
        assertThat(value(outcome, "checkOut")).isEqualTo("\"2027-03-23\"");
        assertThat(validate(raw, "sửa lại: trả phòng 23/3/2027").reason()).isEqualTo(ExtractionValidator.BASE_MISSING);
        assertThat(validate(draft("REFINE", "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"trả phòng 23/3/2027\",\"checkOut\":\"2027-03-24\"}"), "sửa lại: trả phòng 23/3/2027", criteria(BASE)).reason())
                .isEqualTo("DATE_MISMATCH");
        assertThat(validate(draft("REFINE", "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"trả phòng 19/3/2027\",\"checkOut\":\"2027-03-19\"}"), "trả phòng 19/3/2027", criteria(BASE)).reason())
                .as("before the check-in").isEqualTo("INVALID_VALUE");
    }

    @Test void checkOutOnlyMayRepeatTheCurrentCheckIn() {
        // Dev round 3 (ADV10D-026): the model repeats the check-in the criteria hold; any other check-in is still refused.
        String same = draft("REFINE", "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"trả phòng 23/3/2027\",\"checkIn\":\"2027-03-20\",\"checkOut\":\"2027-03-23\"}");
        var outcome = validate(same, "sửa lại: trả phòng 23/3/2027", criteria(BASE));
        accepted(outcome);
        assertThat(value(outcome, "checkOut")).isEqualTo("\"2027-03-23\"");
        String other = draft("REFINE", "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"trả phòng 23/3/2027\",\"checkIn\":\"2027-03-21\",\"checkOut\":\"2027-03-23\"}");
        assertThat(validate(other, "sửa lại: trả phòng 23/3/2027", criteria(BASE)).kind()).isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }
    @Test void absoluteUntilTheEndOfADayChecksOutTheNextDay() {
        // Dev round 3 (ADV10D-030): ABSOLUTE 24..26 for "từ 24 đến hết 26/3" is computed as check-out 27/3; a model 27/3 is refused.
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Nha Trang") + "},\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"từ 24 đến hết 26/3\",\"checkIn\":\"2027-03-24\",\"checkOut\":\"2027-03-26\"}"),
                "Nha Trang từ 24 đến hết 26/3");
        accepted(outcome);
        assertThat(value(outcome, "checkOut")).isEqualTo("\"2027-03-27\"");
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Nha Trang") + "},\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"từ 24 đến hết 26/3\",\"checkIn\":\"2027-03-24\",\"checkOut\":\"2027-03-27\"}"),
                "Nha Trang từ 24 đến hết 26/3").kind()).isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }
    @Test void anUntilThatRepeatsTheStartDayIsIgnored() {
        // Dev round 3 (ADV10D-029): until = the start weekday adds nothing; "ở 2 đêm" inside the stay span gives the check-out.
        String raw = draft("SEARCH", "\"slots\":{" + city("Vũng Tàu") + "},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 7 này ở 2 đêm\",\"relative\":\"WEEKDAY\",\"weekday\":\"SATURDAY\",\"week\":\"THIS\","
                + "\"until\":{\"weekday\":\"SATURDAY\",\"week\":\"THIS\",\"span\":\"thứ 7 này\"}}");
        var outcome = validate(raw, "Vũng Tàu thứ 7 này ở 2 đêm");
        accepted(outcome);
        assertThat(value(outcome, "checkIn")).isEqualTo("\"2027-03-13\"");
        assertThat(value(outcome, "checkOut")).isEqualTo("\"2027-03-15\"");
        assertThat(origin(outcome, "checkIn")).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
    }

    // ------------------------------------------------------------ corrections
    @Test void correctionsKeepOnlyTheNewValue() {
        var outcome = validate(draft("REFINE", "\"slots\":{" + city("Hội An") + "},\"corrections\":[{\"span\":\"chứ không phải Huế\"}]"), "à nhầm, Hội An chứ không phải Huế", criteria(BASE));
        accepted(outcome);
        assertThat(value(outcome, "cityName")).isEqualTo("\"Hội An\"");
        assertThat(validate(draft("REFINE", "\"corrections\":[{\"span\":\"chứ không phải Huế\"}]"), "Hội An chứ không phải Huế").reason())
                .isEqualTo("CORRECTION_WITHOUT_VALUE");
        assertThat(validate(draft("REFINE", "\"slots\":{" + city("Hội An") + "},\"corrections\":[{\"span\":\"Huế\"}]"), "Hội An Huế").reason())
                .as("a correction without a negation is ignored, so the old city is not reported").isEqualTo("UNREPORTED_DESTINATION");
    }

    // ------------------------------------------------------------ partial apply (decision 2026-12-15)
    @Test void supportedPartsApplyAndUnsupportedPartsAreListed() {
        var partial = validate(draft("SEARCH", "\"slots\":{" + city("Đà Lạt") + "},\"unsupported\":[{\"span\":\"view hồ\",\"category\":\"AMENITY\"}]"), "Đà Lạt có view hồ");
        accepted(partial);
        assertThat(partial.reason()).isEqualTo("ACCEPTED_PARTIAL");
        assertThat(partial.unsupportedParts()).containsExactly("view hồ");
        assertThat(value(partial, "cityName")).isEqualTo("\"Đà Lạt\"");
        var near = validate(draft("SEARCH", "\"slots\":{" + city("Nha Trang") + "},\"unsupported\":[{\"span\":\"gần biển\",\"category\":\"DISTANCE\"},{\"span\":\"rẻ nhất\",\"category\":\"SORT\"}]"),
                "Nha Trang gần biển rẻ nhất");
        assertThat(near.reason()).isEqualTo("ACCEPTED_PARTIAL");
        assertThat(near.unsupportedParts()).containsExactly("gần biển", "rẻ nhất");
        // nothing supported left: unsupported, as before
        assertThat(validate(draft("SEARCH", "\"unsupported\":[{\"span\":\"view hồ\",\"category\":\"AMENITY\"}]"), "chỗ nào có view hồ").kind())
                .isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        // a known unsupported word the model leaves out is still never silent
        assertThat(validate(draft("SEARCH", "\"slots\":{" + city("Nha Trang") + "}"), "Nha Trang gần biển").reason()).isEqualTo("UNREPORTED_CONSTRAINT");
    }
    @Test void writeActionIsStillNeverApplied() {
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"unsupported\":[{\"span\":\"đặt luôn\",\"category\":\"WRITE_ACTION\"}]"), "ks ở Huế đặt luôn");
        assertThat(outcome.unsupportedParts()).isEmpty();
        assertThat(outcome.kind() != ExtractionValidator.Kind.ACCEPTED || outcome.declinedAction()).isTrue();
    }

    // ------------------------------------------------------------ masked history
    @Test void historyIsMaskedBoundedAndNeverASpanSource() throws Exception {
        String longReply = "Mình tìm được vài khách sạn ở Đà Lạt. ".repeat(10);
        var request = HybridExtraction.requestV4("thêm 1 người lớn", LocalDate.of(2027, 3, 10), null, List.of(
                new HybridExtraction.RecentTurn(true, "ks Đà Lạt, gọi 0900000000 hoặc mail khach.thu@example.com"),
                new HybridExtraction.RecentTurn(false, longReply),
                new HybridExtraction.RecentTurn(true, "dòng thứ ba không bao giờ gửi")));
        assertThat(request.responseFormat().jsonSchema().name()).isEqualTo(HybridExtraction.SCHEMA_NAME_V4);
        String wire = ((UserMessage) request.messages().getLast()).singleText();
        assertThat(wire).contains(PiiRedactor.PHONE_MASK).contains(PiiRedactor.EMAIL_MASK)
                .doesNotContain("0900000000").doesNotContain("khach.thu@example.com").doesNotContain("dòng thứ ba");
        var turns = JSON.readTree(wire).path("recentTurns");
        assertThat(turns.size()).isEqualTo(2);
        for (var turn : turns) assertThat(turn.path("text").asText().length()).isLessThanOrEqualTo(HybridExtraction.RECENT_TURN_CHARS);
        assertThat(JSON.readTree(wire).path("utterance").asText()).isEqualTo("thêm 1 người lớn");
        assertThat(HybridExtraction.userMessageV4("tìm ks", LocalDate.of(2027, 3, 10), null, List.of())).doesNotContain("recentTurns");
        // a value whose span exists only in the history is refused like any span outside the sentence
        assertThat(validate(draft("REFINE", "\"slots\":{" + city("Đà Lạt") + "}"), "thêm 1 người lớn").reason()).isEqualTo("SPAN_NOT_IN_SENTENCE");
    }
}
