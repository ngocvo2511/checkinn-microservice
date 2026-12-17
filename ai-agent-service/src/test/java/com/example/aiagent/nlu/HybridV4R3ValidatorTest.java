package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 4 (prompt v4-r3), offline: the model only reports what was said (an op, a target, a reference); code reads
 * the amount, direction, boundary and ordinal back from the span, computes the new value from the criteria in state, and
 * asks again whenever it cannot (no base, a value out of range, a span that does not say what the model claims).
 */
class HybridV4R3ValidatorTest {
    static final String PRICED = "{\"cityName\":\"Huế\",\"minPrice\":500000,\"maxPrice\":1000000}";
    static String priceOp(String op, String field, long amount, String span) {
        return draft("REFINE", "\"operations\":[{\"op\":\"" + op + "\",\"field\":\"" + field + "\",\"amountVnd\":" + amount + ",\"span\":\"" + span + "\"}]");
    }
    static String shift(int amount, String target, String span) {
        return draft("REFINE", "\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":" + amount + ",\"target\":\"" + target + "\",\"span\":\"" + span + "\"}]");
    }

    // ------------------------------------------------------------ relative price (R128)
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "nâng giá tối đa lên thêm 300k nhé|ADD|maxPrice|300000|nâng giá tối đa lên thêm 300k|1300000",
            "giảm giá tối đa bớt 200 nghìn|SUBTRACT|maxPrice|200000|giảm giá tối đa bớt 200 nghìn|800000",
            "tăng mức tối thiểu thêm 100k|ADD|minPrice|100000|tăng mức tối thiểu thêm 100k|600000",
            "hạ giá tối thiểu xuống bớt 0,2 triệu|SUBTRACT|minPrice|200000|hạ giá tối thiểu xuống bớt 0,2 triệu|300000"})
    void relativePriceIsComputedByCodeFromTheConfirmedValue(String sentence, String op, String field, long amount, String span, String expected) {
        var outcome = validate(priceOp(op, field, amount, span), sentence, criteria(PRICED));
        accepted(outcome);
        assertThat(value(outcome, field)).isEqualTo(expected);
        assertThat(outcome.patch()).containsOnlyKeys(field);
    }
    @Test void relativePriceWithoutABaseAsksAgain() {
        var outcome = validate(priceOp("ADD", "maxPrice", 300000, "tăng giá tối đa thêm 300k"), "tăng giá tối đa thêm 300k", criteria("{\"cityName\":\"Huế\"}"));
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(outcome.reason()).isEqualTo(ExtractionValidator.BASE_MISSING);
    }
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // amount the span does not state
            "tăng giá tối đa thêm 300k|ADD|300001|NUMBER_MISMATCH",
            // direction the words contradict, no direction word, or both
            "tăng giá tối đa thêm 300k|SUBTRACT|300000|PRICE_DIRECTION",
            "giá tối đa 300k|ADD|300000|PRICE_DIRECTION",
            "tăng rồi giảm giá tối đa 300k|ADD|300000|PRICE_DIRECTION",
            // a new value ("còn X") is a price, never a difference
            "giảm giá tối đa còn 300k|SUBTRACT|300000|PRICE_DIRECTION",
            // the result must stay positive
            "giảm giá tối đa bớt 1 triệu|SUBTRACT|1000000|INVALID_VALUE"})
    void relativePriceTheSpanDoesNotSupportIsRefused(String span, String op, long amount, String reason) {
        var outcome = validate(priceOp(op, "maxPrice", amount, span), span, criteria(PRICED));
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(outcome.reason()).isEqualTo(reason);
    }
    @Test void relativeMaxPriceKeepsTheExclusiveReferenceMarker() {
        var outcome = validate(priceOp("SUBTRACT", "maxPrice", 100000, "giảm giá tối đa bớt 100k"), "giảm giá tối đa bớt 100k",
                criteria("{\"cityName\":\"Huế\",\"maxPrice\":1000000,\"referencePriceExclusive\":true}"));
        accepted(outcome);
        assertThat(value(outcome, "maxPrice")).isEqualTo("900000");
        assertThat(value(outcome, "referencePriceExclusive")).isEqualTo("true");
    }
    @Test void minAboveMaxAfterTheChangeIsInvalidCriteria() {
        var outcome = validate(priceOp("ADD", "minPrice", 600000, "tăng giá tối thiểu thêm 600k"), "tăng giá tối thiểu thêm 600k", criteria(PRICED));
        assertThat(outcome.kind()).isIn(ExtractionValidator.Kind.INVALID_CRITERIA, ExtractionValidator.Kind.REJECTED);
    }
    @Test void anAbsolutePriceAndAChangeOfTheSameBoundConflict() {
        var outcome = validate(draft("REFINE", "\"price\":{\"kind\":\"MAX\",\"span\":\"tối đa 900k\",\"amounts\":[900000]},"
                        + "\"operations\":[{\"op\":\"ADD\",\"field\":\"maxPrice\",\"amountVnd\":100000,\"span\":\"tăng thêm 100k\"}]"),
                "tối đa 900k, à tăng thêm 100k", criteria(PRICED));
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }
    @Test void priceOperationNeedsAmountVndAndNoCount() {
        assertThatThrownBy(() -> HybridExtraction.parseV4(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"maxPrice\",\"amount\":3,\"span\":\"x\"}]")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HybridExtraction.parseV4(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"adults\",\"amount\":1,\"amountVnd\":1,\"span\":\"x\"}]")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HybridExtraction.parseV4(draft("REFINE", "\"operations\":[{\"op\":\"ADD\",\"field\":\"adults\",\"amount\":1,\"target\":\"CHECK_IN\",\"span\":\"x\"}]")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------ one-boundary shift (R124/R127)
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "cho mình nhận phòng sớm hơn 1 ngày|1|CHECK_IN|nhận phòng sớm hơn 1 ngày|2027-03-19|2027-03-22",
            "chỉ dời ngày trả phòng muộn hơn một hôm|1|CHECK_OUT|dời ngày trả phòng muộn hơn một hôm|2027-03-20|2027-03-23",
            "trả phòng sớm hơn 1 ngày|1|CHECK_OUT|trả phòng sớm hơn 1 ngày|2027-03-20|2027-03-21",
            "đổi cả ngày nhận và trả phòng sớm hơn 2 ngày|2|STAY|đổi cả ngày nhận và trả phòng sớm hơn 2 ngày|2027-03-18|2027-03-20"})
    void oneBoundaryMovesAndTheOtherIsKept(String sentence, int amount, String target, String span, String in, String out) {
        var outcome = validate(shift(amount, target, span), sentence, criteria(BASE));
        accepted(outcome);
        assertThat(outcome.patch().get("checkIn").value().asText()).isEqualTo(in);
        assertThat(outcome.patch().get("checkOut").value().asText()).isEqualTo(out);
    }
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // check-in reaching check-out
            "nhận phòng muộn hơn 2 ngày|2|CHECK_IN|INVALID_VALUE",
            // boundary the words do not name
            "nhận phòng sớm hơn 1 ngày|1|CHECK_OUT|SHIFT_TARGET_MISMATCH",
            "dời lại 1 ngày|1|CHECK_IN|SHIFT_TARGET_MISMATCH"})
    void aShiftTheSpanDoesNotSupportIsRefused(String span, int amount, String target, String reason) {
        var outcome = validate(shift(amount, target, span), span, criteria(BASE));
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(outcome.reason()).isEqualTo(reason);
    }
    @Test void aOneBoundaryShiftWithoutBothDatesAsksAgain() {
        var outcome = validate(shift(1, "CHECK_OUT", "trả phòng muộn hơn 1 ngày"), "trả phòng muộn hơn 1 ngày", criteria("{\"cityName\":\"Huế\",\"checkIn\":\"2027-03-20\"}"));
        assertThat(outcome.reason()).isEqualTo(ExtractionValidator.BASE_MISSING);
    }

    // ------------------------------------------------------------ reset (R118)
    @Test void resetAloneIsAResetAndResetWithContentIsRefused() {
        var reset = validate("{\"action\":\"RESET\",\"intent\":\"SEARCH\",\"resetSpan\":\"xóa hết làm lại\"}", "xóa hết làm lại từ đầu nha", criteria(BASE));
        assertThat(reset.kind()).isEqualTo(ExtractionValidator.Kind.RESET);
        assertThat(reset.patch()).isEmpty();
        var withCity = validate("{\"action\":\"RESET\",\"intent\":\"SEARCH\",\"resetSpan\":\"xóa hết\"," + city("Huế").replaceFirst("^", "\"slots\":{") + "}}",
                "xóa hết, tìm ở Huế", criteria(BASE));
        assertThat(withCity.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThatThrownBy(() -> HybridExtraction.parseV4("{\"action\":\"RESET\",\"intent\":\"SEARCH\"}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HybridExtraction.parseV3("{\"action\":\"RESET\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[]}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------ item references
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"cái thứ hai|2", "khách sạn đầu tiên|1", "số 3|3", "cái thứ tư|4", "thứ nhất|1", "cái thứ 5|5",
            "cái thứ hai và thứ ba|-1", "cái đó|-1"})
    void ordinalsAreReadFromTheSpanByCode(String span, int expected) {
        assertThat(ExtractionValidator.ordinalIn(ExtractionValidator.normalize(span))).isEqualTo(expected);
    }
    @Test void aQuestionCarriesItsTargetAndAWrongOrdinalIsRefused() {
        var ok = validate(draft("REVIEWS", "\"target\":{\"kind\":\"ORDINAL\",\"ordinal\":2,\"span\":\"cái thứ hai\"}"), "đánh giá của cái thứ hai sao", criteria(BASE));
        assertThat(ok.kind()).isEqualTo(ExtractionValidator.Kind.QUESTION);
        assertThat(ok.refs().target().ordinal()).isEqualTo(2);
        var wrong = validate(draft("REVIEWS", "\"target\":{\"kind\":\"ORDINAL\",\"ordinal\":3,\"span\":\"cái thứ hai\"}"), "đánh giá của cái thứ hai sao", criteria(BASE));
        assertThat(wrong.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }
    @Test void compareNeedsTwoReferencesAndNothingElse() {
        var ok = validate(draft("SEARCH", "\"compare\":[{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"cái đầu tiên\"},{\"kind\":\"NAME\",\"span\":\"Synthetic B\"}]"),
                "so giúp cái đầu tiên với Synthetic B", criteria(BASE));
        assertThat(ok.kind()).isEqualTo(ExtractionValidator.Kind.COMPARE);
        assertThat(ok.refs().compare()).hasSize(2);
        var withCity = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"compare\":[{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"cái đầu tiên\"},{\"kind\":\"ORDINAL\",\"ordinal\":2,\"span\":\"cái thứ hai\"}]"),
                "so cái đầu tiên với cái thứ hai ở Huế", criteria(BASE));
        assertThat(withCity.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThatThrownBy(() -> HybridExtraction.parseV4(draft("SEARCH", "\"compare\":[{\"kind\":\"SELECTED\",\"span\":\"này\"},{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"thứ nhất\"}]")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void aStayChangeOfTheSelectedRoomKeepsTheSelection() {
        var outcome = validate(draft("REFINE", "\"target\":{\"kind\":\"SELECTED\",\"span\":\"phòng này\"},\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":1,\"span\":\"dời lại 1 ngày\"}]"),
                "phòng này dời lại 1 ngày", criteria(BASE));
        accepted(outcome);
        assertThat(outcome.refs().retainSelection()).isTrue();
        var withCity = validate(draft("REFINE", "\"target\":{\"kind\":\"SELECTED\",\"span\":\"phòng này\"},\"slots\":{" + city("Huế") + "}"),
                "phòng này nhưng ở Huế", criteria(BASE));
        assertThat(withCity.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }

    // ------------------------------------------------------------ existing booking (HOLD4-064)
    @Test void anExistingBookingAppliesNoCriteria() {
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"unsupported\":[{\"category\":\"EXISTING_BOOKING\",\"span\":\"Hủy giúp mình phòng đã đặt\"}]"),
                "Hủy giúp mình phòng đã đặt ở Huế", SearchCriteriaState.empty());
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(outcome.reason()).isEqualTo(ExtractionValidator.EXISTING_BOOKING);
        assertThat(outcome.patch()).isEmpty();
        assertThat(outcome.unsupported()).containsExactly(HybridExtraction.UnsupportedCategory.EXISTING_BOOKING);
        assertThatThrownBy(() -> HybridExtraction.parseV3("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[{\"category\":\"EXISTING_BOOKING\",\"span\":\"x\"}]}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(List.of(HybridExtraction.UnsupportedCategory.values())).contains(HybridExtraction.UnsupportedCategory.WRITE_ACTION);
    }
}
