package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 contract C1 (prompt v4-r5), offline: the three gaps the batch 2 probe found in contract v4.
 * <ul>
 *   <li>group references FIRST_TWO / CURRENT_PAIR in {@code compare}: strict parse and a span read back by code;</li>
 *   <li>the SORT safety net: the quality a comparison asks about never refuses a valid compare that stands alone;</li>
 *   <li>"thêm N ngày" shifts the stay later (as R127), while "ở thêm N đêm" stays nights and "thêm 200 nghìn" a price.</li>
 * </ul>
 */
class HybridV4R5ContractTest {
    static String ordinal(int n, String span) { return "{\"kind\":\"ORDINAL\",\"ordinal\":" + n + ",\"span\":\"" + span + "\"}"; }
    static String name(String span) { return "{\"kind\":\"NAME\",\"span\":\"" + span + "\"}"; }
    static String group(String kind, String span) { return "{\"kind\":\"" + kind + "\",\"span\":\"" + span + "\"}"; }
    static String compare(String... refs) { return "\"compare\":[" + String.join(",", refs) + "]"; }
    static String sort(String span) { return "{\"span\":\"" + span + "\",\"category\":\"SORT\"}"; }
    static String unsupported(String... items) { return "\"unsupported\":[" + String.join(",", items) + "]"; }
    static String shift(int amount, String target, String span) {
        return draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":" + amount
                + (target == null ? "" : ",\"target\":\"" + target + "\"") + ",\"span\":\"" + span + "\"}]");
    }
    static void rejected(ExtractionValidator.Outcome outcome, String reason) {
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(outcome.reason()).isEqualTo(reason);
        assertThat(outcome.patch()).isEmpty();
    }

    // ------------------------------------------------------------ revision and parse
    @Test void revisionAndSchemaCarryTheGroupKinds() throws Exception {
        assertThat(HybridExtraction.PROMPT_REVISION_V4).isEqualTo("v4-r10");
        var schema = JSON.readTree(HybridExtraction.schemaV4());
        assertThat(schema.at("/properties/compare/minItems").asInt()).isEqualTo(1);
        assertThat(schema.at("/properties/compare/maxItems").asInt()).isEqualTo(2);
        assertThat(schema.at("/$defs/itemRef/properties/kind/enum").toString()).contains("FIRST_TWO").contains("CURRENT_PAIR");
    }
    @Test void aGroupReferenceStandsAloneWithoutAnOrdinal() {
        var first = HybridExtraction.parseV4(draft("SEARCH", compare(group("FIRST_TWO", "hai khách sạn đầu tiên")))).v4();
        assertThat(first.compare()).singleElement().extracting(HybridExtraction.ItemRef::kind).isEqualTo(HybridExtraction.RefKind.FIRST_TWO);
        var pair = HybridExtraction.parseV4(draft("SEARCH", compare(group("CURRENT_PAIR", "hai khách sạn vừa tìm")))).v4();
        assertThat(pair.compare()).singleElement().extracting(HybridExtraction.ItemRef::kind).isEqualTo(HybridExtraction.RefKind.CURRENT_PAIR);
    }
    @ParameterizedTest
    @ValueSource(strings = {
            // a group next to another reference, two groups, or an ordinal on a group
            "\"compare\":[{\"kind\":\"FIRST_TWO\",\"span\":\"hai khách sạn đầu tiên\"},{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"thứ nhất\"}]",
            "\"compare\":[{\"kind\":\"CURRENT_PAIR\",\"span\":\"hai khách sạn đó\"},{\"kind\":\"FIRST_TWO\",\"span\":\"hai khách sạn đầu tiên\"}]",
            "\"compare\":[{\"kind\":\"FIRST_TWO\",\"ordinal\":2,\"span\":\"hai khách sạn đầu tiên\"}]",
            // one ORDINAL/NAME alone, three items, an empty list
            "\"compare\":[{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"thứ nhất\"}]",
            "\"compare\":[{\"kind\":\"NAME\",\"span\":\"A\"},{\"kind\":\"NAME\",\"span\":\"B\"},{\"kind\":\"NAME\",\"span\":\"C\"}]",
            "\"compare\":[]",
            // a group is never a question target
            "\"target\":{\"kind\":\"CURRENT_PAIR\",\"span\":\"hai khách sạn đó\"}"})
    void malformedGroupReferencesAreRefusedByTheParser(String body) {
        assertThatThrownBy(() -> HybridExtraction.parseV4(draft("SEARCH", body))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void theV4R5ExamplesGiveTheIntendedOutcome() {
        var ex = HybridV4R4FewShotTest.examples();
        var pair = validate(ex.get("so sánh giá của khách sạn số 2 với số 1 xem cái nào đắt hơn"), "so sánh giá của khách sạn số 2 với số 1 xem cái nào đắt hơn", criteria(BASE));
        assertThat(pair.kind()).as(pair.reason()).isEqualTo(ExtractionValidator.Kind.COMPARE);
        assertThat(pair.refs().compare()).extracting(HybridExtraction.ItemRef::ordinal).containsExactly(2, 1);
        var first = validate(ex.get("so sánh 2 khách sạn đầu tiên giúp mình"), "so sánh 2 khách sạn đầu tiên giúp mình", criteria(BASE));
        assertThat(first.kind()).as(first.reason()).isEqualTo(ExtractionValidator.Kind.COMPARE);
        var current = validate(ex.get("hai cái vừa rồi cái nào tốt hơn"), "hai cái vừa rồi cái nào tốt hơn", criteria(BASE));
        assertThat(current.kind()).as(current.reason()).isEqualTo(ExtractionValidator.Kind.COMPARE);
        var shifted = validate(ex.get("đổi lịch thêm 3 ngày nhé"), "đổi lịch thêm 3 ngày nhé", criteria(BASE));
        accepted(shifted);
        assertThat(value(shifted, "checkIn")).isEqualTo("\"2027-03-23\"");
        assertThat(value(shifted, "checkOut")).isEqualTo("\"2027-03-25\"");
    }

    // ------------------------------------------------------------ group span read-back
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "FIRST_TWO|hai khách sạn đầu tiên|false", "FIRST_TWO|2 khách sạn đầu tiên|false", "FIRST_TWO|hai cái đầu tiên|false",
            "FIRST_TWO|khách sạn đầu tiên|true", "FIRST_TWO|hai khách sạn vừa tìm|true", "FIRST_TWO|ba khách sạn đầu tiên|true",
            "CURRENT_PAIR|hai khách sạn vừa tìm|false", "CURRENT_PAIR|hai khách sạn đó|false", "CURRENT_PAIR|hai khách sạn vừa rồi|false",
            "CURRENT_PAIR|khách sạn nào|false", "CURRENT_PAIR|hai cái này|false", "CURRENT_PAIR|hai khách sạn|true", "CURRENT_PAIR|hai khách sạn đầu tiên|true",
            "ORDINAL|thứ nhất|false", "NAME|Synthetic A|false"})
    void groupSpansAreReadBackByCode(HybridExtraction.RefKind kind, String span, boolean mismatch) {
        assertThat(ExtractionValidator.groupMismatch(new HybridExtraction.ItemRef(kind, kind == HybridExtraction.RefKind.ORDINAL ? 1 : null, span)))
                .isEqualTo(mismatch);
    }
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "So sánh hai khách sạn đầu tiên|FIRST_TWO|hai khách sạn đầu tiên",
            "So sánh hai khách sạn vừa tìm|CURRENT_PAIR|hai khách sạn vừa tìm",
            "So sánh hai khách sạn đó|CURRENT_PAIR|hai khách sạn đó",
            "Khách sạn nào phù hợp hơn?|CURRENT_PAIR|Khách sạn nào"})
    void aGroupComparisonIsAComparison(String sentence, String kind, String span) {
        var outcome = validate(draft("SEARCH", compare(group(kind, span))), sentence, criteria(BASE));
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.COMPARE);
        assertThat(outcome.refs().compare()).singleElement().extracting(r -> r.kind().name()).isEqualTo(kind);
        assertThat(outcome.patch()).isEmpty();
    }
    @Test void aGroupWhoseSpanLacksItsWordsAsksAgain() {
        rejected(validate(draft("SEARCH", compare(group("FIRST_TWO", "hai khách sạn"))), "So sánh hai khách sạn vừa tìm", criteria(BASE)), "NUMBER_MISMATCH");
        rejected(validate(draft("SEARCH", compare(group("CURRENT_PAIR", "hai khách sạn đầu tiên"))), "So sánh hai khách sạn đầu tiên", criteria(BASE)), "NUMBER_MISMATCH");
        rejected(validate(draft("SEARCH", compare(group("FIRST_TWO", "ba khách sạn đầu tiên"))), "So sánh ba khách sạn đầu tiên", criteria(BASE)), "NUMBER_MISMATCH");
    }
    @Test void aGroupNextToACriterionAsksAgain() {
        rejected(validate(draft("SEARCH", "\"slots\":{" + city("Đà Lạt") + "}," + compare(group("FIRST_TWO", "hai khách sạn đầu tiên"))),
                "So sánh hai khách sạn đầu tiên ở Đà Lạt", criteria(BASE)), "COMPARE_WITH_CONTENT");
    }

    // ------------------------------------------------------------ SORT safety net
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // the probe sentences PROBE2-011, -013, -014 with the SORT item v4-r4 really returned
            "So sánh giá và đánh giá của khách sạn thứ hai với thứ nhất|thứ hai|2|thứ nhất|1|So sánh giá và đánh giá",
            "Khách sạn \"\"Synthetic A\"\" hay \"\"Synthetic B\"\" rẻ hơn?|Synthetic A|0|Synthetic B|0|rẻ hơn",
            "Khách sạn Synthetic B hay Synthetic A rẻ hơn?|Synthetic B|0|Synthetic A|0|rẻ hơn",
            "So sánh khách sạn số 1 và số 2, cái nào đắt hơn|số 1|1|số 2|2|cái nào đắt hơn"})
    void aComparisonQualityReportedAsSortDoesNotRefuseTheComparison(String sentence, String first, int n1, String second, int n2, String sortSpan) {
        String a = n1 == 0 ? name(first) : ordinal(n1, first), b = n2 == 0 ? name(second) : ordinal(n2, second);
        var outcome = validate(draft("SEARCH", compare(a, b) + "," + unsupported(sort(sortSpan))), sentence, criteria(BASE));
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.COMPARE);
        assertThat(outcome.refs().compare()).hasSize(2);
        assertThat(outcome.unsupported()).isEmpty();
        assertThat(outcome.unsupportedParts()).isEmpty(); // dropped without a note, as R029/R030 ignored "rẻ hơn"
    }
    @Test void theNetAlsoCoversAGroupComparison() {
        var outcome = validate(draft("SEARCH", compare(group("CURRENT_PAIR", "hai khách sạn vừa tìm")) + "," + unsupported(sort("giá và đánh giá"))),
                "So sánh giá và đánh giá của hai khách sạn vừa tìm", criteria(BASE));
        assertThat(outcome.kind()).as(outcome.reason()).isEqualTo(ExtractionValidator.Kind.COMPARE);
    }
    @Test void sortWithoutACompareIsStillUnsupported() {
        var outcome = validate(draft("SEARCH", unsupported(sort("sắp xếp theo giá rẻ nhất"))), "sắp xếp theo giá rẻ nhất", criteria(BASE));
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(outcome.unsupported()).containsExactly(HybridExtraction.UnsupportedCategory.SORT);
    }
    @Test void sortNextToAnotherUnsupportedItemKeepsTheCurrentRules() {
        var amenity = validate(draft("SEARCH", compare(ordinal(1, "thứ nhất"), ordinal(2, "thứ hai")) + ","
                        + unsupported(sort("rẻ hơn"), "{\"span\":\"view biển\",\"category\":\"AMENITY\"}")),
                "So sánh khách sạn thứ nhất và thứ hai, cái nào rẻ hơn và có view biển", criteria(BASE));
        assertThat(amenity.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(amenity.patch()).isEmpty();
        var distance = validate(draft("SEARCH", compare(ordinal(1, "thứ nhất"), ordinal(2, "thứ hai")) + ","
                        + unsupported(sort("rẻ hơn"), "{\"span\":\"gần biển\",\"category\":\"DISTANCE\"}")),
                "So sánh khách sạn thứ nhất và thứ hai, cái nào rẻ hơn và gần biển", criteria(BASE));
        assertThat(distance.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        var write = validate(draft("SEARCH", compare(ordinal(1, "thứ nhất"), ordinal(2, "thứ hai")) + ","
                        + unsupported(sort("rẻ hơn"), "{\"span\":\"đặt luôn\",\"category\":\"WRITE_ACTION\"}")),
                "So sánh khách sạn thứ nhất và thứ hai cái nào rẻ hơn rồi đặt luôn", criteria(BASE));
        assertThat(write.kind()).isNotEqualTo(ExtractionValidator.Kind.COMPARE);
        assertThat(write.patch()).isEmpty();
    }
    @Test void sortNextToACriterionAsksAgain() {
        rejected(validate(draft("SEARCH", "\"slots\":{" + city("Đà Lạt") + "}," + compare(ordinal(1, "thứ nhất"), ordinal(2, "thứ hai")) + "," + unsupported(sort("rẻ hơn"))),
                "So sánh khách sạn thứ nhất và thứ hai ở Đà Lạt, cái nào rẻ hơn", criteria(BASE)), "COMPARE_WITH_CONTENT");
    }
    @Test void aSortSpanOutsideTheSentenceRefusesTheDraft() {
        rejected(validate(draft("SEARCH", compare(ordinal(1, "thứ nhất"), ordinal(2, "thứ hai")) + "," + unsupported(sort("rẻ hơn"))),
                "So sánh khách sạn thứ nhất và thứ hai", criteria(BASE)), "SPAN_NOT_IN_SENTENCE");
    }

    // ------------------------------------------------------------ "thêm" in a date shift
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // BASE stay 2027-03-20 .. 2027-03-22
            "Dời lịch thêm 2 ngày||Dời lịch thêm 2 ngày|2|2027-03-22|2027-03-24",
            "Đổi cả chuyến đi thêm hai ngày||Đổi cả chuyến đi thêm hai ngày|2|2027-03-22|2027-03-24",
            "Trả phòng thêm 1 ngày|CHECK_OUT|Trả phòng thêm 1 ngày|1|2027-03-20|2027-03-23",
            "Nhận phòng thêm 1 ngày|CHECK_IN|Nhận phòng thêm 1 ngày|1|2027-03-21|2027-03-22",
            "Dời lịch muộn hơn 3 ngày||Dời lịch muộn hơn 3 ngày|3|2027-03-23|2027-03-25",
            "Đổi cả ngày nhận và trả phòng sớm hơn 1 ngày||Đổi cả ngày nhận và trả phòng sớm hơn 1 ngày|1|2027-03-19|2027-03-21"})
    void thêmShiftsTheStayLater(String sentence, String target, String span, int amount, String in, String out) {
        var outcome = validate(shift(amount, target == null || target.isEmpty() ? null : target, span), sentence, criteria(BASE));
        accepted(outcome);
        assertThat(value(outcome, "checkIn")).isEqualTo("\"" + in + "\"");
        assertThat(value(outcome, "checkOut")).isEqualTo("\"" + out + "\"");
    }
    @Test void stayingLongerIsNeverAShift() {
        rejected(validate(shift(2, null, "ở thêm 2 ngày"), "ở thêm 2 ngày", criteria(BASE)), "INVALID_VALUE");
        rejected(validate(shift(1, null, "ở thêm 1 đêm"), "ở thêm 1 đêm", criteria(BASE)), "INVALID_VALUE");
        rejected(validate(shift(1, "CHECK_OUT", "trả phòng thêm 1 đêm"), "trả phòng thêm 1 đêm", criteria(BASE)), "INVALID_VALUE"); // no ngày/hôm
        var nights = validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"nights\",\"amount\":1,\"span\":\"ở thêm 1 đêm\"}]"), "ở thêm 1 đêm", criteria(BASE));
        accepted(nights);
        assertThat(value(nights, "checkIn")).isEqualTo("\"2027-03-20\"");
        assertThat(value(nights, "checkOut")).isEqualTo("\"2027-03-23\"");
    }
    @Test void thêmWithMoneyIsAPriceNeverAShift() {
        assertThatThrownBy(() -> HybridExtraction.parseV4(shift(200, null, "thêm 200 nghìn"))).isInstanceOf(IllegalArgumentException.class);
        var money = validate(shift(20, "CHECK_OUT", "trả phòng thêm 20 nghìn"), "trả phòng thêm 20 nghìn", criteria(BASE));
        assertThat(money.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED); // UNREPORTED_PRICE, and no ngày/hôm unit either
        assertThat(money.patch()).isEmpty();
        var price = validate(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"maxPrice\",\"amountVnd\":200000,\"span\":\"tăng thêm 200 nghìn\"}]"),
                "giá tối đa tăng thêm 200 nghìn", criteria(HybridV4R3ValidatorTest.PRICED));
        accepted(price);
        assertThat(value(price, "maxPrice")).isEqualTo("1200000");
    }
    @Test void aShiftWithoutDatesOrWithBothDirectionsAsksAgain() {
        rejected(validate(shift(2, null, "Dời lịch thêm 2 ngày"), "Dời lịch thêm 2 ngày", criteria("{\"cityName\":\"Huế\"}")), ExtractionValidator.BASE_MISSING);
        rejected(validate(shift(1, null, "muộn hơn hay sớm hơn 1 ngày"), "muộn hơn hay sớm hơn 1 ngày", criteria(BASE)), "INVALID_VALUE");
        rejected(validate(shift(2, null, "thêm 2 ngày"), "thêm 2 ngày", SearchCriteriaState.empty()), "INVALID_VALUE");
        // "thêm" alone, without a move verb or a boundary word (R127 needed one), says neither shift nor stay longer
        rejected(validate(shift(2, null, "thêm 2 ngày"), "thêm 2 ngày nữa", criteria(BASE)), "INVALID_VALUE");
        // another later word keeps its meaning (the v4-r4 example "lùi thêm")
        accepted(validate(shift(2, null, "lùi thêm 2 ngày"), "lùi thêm 2 ngày", criteria(BASE)));
    }
    /** Next to an earlier word "thêm" only intensifies it, as before C1 (offline replay: ADV10H5-085 of the batch 2 run). */
    @Test void thêmNextToAnEarlierWordStaysEarlier() {
        var stay = validate(shift(1, null, "sớm hơn thêm 1 ngày"), "sớm hơn thêm 1 ngày", criteria(BASE));
        accepted(stay);
        assertThat(value(stay, "checkIn")).isEqualTo("\"2027-03-19\"");
        assertThat(value(stay, "checkOut")).isEqualTo("\"2027-03-21\"");
        var in = validate(shift(2, "CHECK_IN", "nhận phòng sớm thêm 2 hôm"), "nhận phòng sớm thêm 2 hôm", criteria(BASE));
        accepted(in);
        assertThat(value(in, "checkIn")).isEqualTo("\"2027-03-18\"");
        assertThat(value(in, "checkOut")).isEqualTo("\"2027-03-22\"");
    }
}
