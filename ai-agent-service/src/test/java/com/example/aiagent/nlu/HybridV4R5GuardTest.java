package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import org.junit.jupiter.api.Test;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 4, round v4-r5 (code only, prompt unchanged): two guards that turn a wrong apply into a question.
 * A: a hotel name without any letter once the accommodation noun is removed. B: a reviewed destination named in the
 * sentence that no reported span of the draft contains. Both apply to v3 and v4 drafts.
 */
class HybridV4R5GuardTest {
    static String slot(String key, String value, String span) {
        return "\"" + key + "\":{\"value\":\"" + value + "\",\"span\":\"" + span + "\",\"inferred\":false}";
    }
    static String v3(String slots) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + slots + "},\"stay\":null,\"unsupported\":[]}";
    }
    static ExtractionValidator.Outcome validateV3(String raw, String sentence) {
        return ExtractionValidator.validate(HybridExtraction.parseV3(raw), sentence, SearchCriteriaState.empty(),
                java.time.Clock.fixed(java.time.Instant.parse("2028-03-08T03:00:00Z"), java.time.ZoneOffset.UTC));
    }

    /** The seen holdout-v4 case ADV10H4-077, kept verbatim as a regression test. */
    @Test void adv10h4077IsAskedAgainInV4AndV3() {
        String raw = draft("SEARCH", "\"slots\":{" + slot("hotelName", "2025", "2025") + ",\"children\":{\"value\":0,\"span\":\"\",\"inferred\":false}}");
        var v4 = validate(raw, "Hotel 2025 ở Phú Quốc");
        assertThat(v4.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(v4.patch()).isEmpty();
        var v4Clean = validate(draft("SEARCH", "\"slots\":{" + slot("hotelName", "2025", "2025") + "}"), "Hotel 2025 ở Phú Quốc");
        assertThat(v4Clean.reason()).isEqualTo("HOTEL_NAME_NUMERIC");
        assertThat(validateV3(v3(slot("hotelName", "2025", "2025")), "Hotel 2025 ở Phú Quốc").reason()).isEqualTo("HOTEL_NAME_NUMERIC");
    }
    @Test void aNumericHotelNameWithItsCityIsStillAskedAgain() {
        String sentence = "khách sạn 1990 ở Đà Lạt";
        String raw = draft("SEARCH", "\"slots\":{" + slot("cityName", "Đà Lạt", "Đà Lạt") + "," + slot("hotelName", "khách sạn 1990", "khách sạn 1990") + "}");
        assertThat(validate(raw, sentence).reason()).isEqualTo("HOTEL_NAME_NUMERIC");
        assertThat(validateV3(v3(slot("cityName", "Đà Lạt", "Đà Lạt") + "," + slot("hotelName", "1990", "1990")), sentence).reason())
                .isEqualTo("HOTEL_NAME_NUMERIC");
    }
    @Test void aNameWithLettersIsNotStoppedByGuardA() {
        assertThat(ExtractionValidator.numericHotelName("Hotel 2025 Riverside")).isFalse();
        assertThat(ExtractionValidator.numericHotelName("Mường Thanh")).isFalse();
        assertThat(ExtractionValidator.numericHotelName("Hotel 2025")).isTrue();
        assertThat(ExtractionValidator.numericHotelName("khách sạn 123")).isTrue();
        var outcome = validate(draft("SEARCH", "\"slots\":{" + slot("hotelName", "Hotel 2025 Riverside", "Hotel 2025 Riverside") + "}"),
                "tìm khách sạn Hotel 2025 Riverside");
        assertThat(outcome.reason()).isNotEqualTo("HOTEL_NAME_NUMERIC");
    }
    @Test void aDestinationInsideTheReportedHotelNameIsNotStoppedByGuardB() {
        String sentence = "Khách sạn Mường Thanh Đà Nẵng";
        var outcome = validate(draft("SEARCH", "\"slots\":{" + slot("hotelName", "Mường Thanh Đà Nẵng", "Mường Thanh Đà Nẵng") + "}"), sentence);
        assertThat(outcome.reason()).isNotEqualTo("UNREPORTED_DESTINATION");
        assertThat(ExtractionValidator.unreportedDestination(ExtractionValidator.normalize(sentence),
                HybridExtraction.parseV4(draft("SEARCH", "\"slots\":{" + slot("hotelName", "Mường Thanh Đà Nẵng", "Mường Thanh Đà Nẵng") + "}")))).isFalse();
    }
    @Test void anOldDestinationInsideACorrectionIsNotStopped() {
        String raw = draft("REFINE", "\"slots\":{" + slot("cityName", "Đà Nẵng", "Đà Nẵng") + "},\"corrections\":[{\"span\":\"không phải Huế\"}]");
        var outcome = validate(raw, "không phải Huế mà Đà Nẵng", criteria(BASE));
        assertThat(outcome.reason()).isNotEqualTo("UNREPORTED_DESTINATION");
        accepted(outcome);
        assertThat(value(outcome, "cityName")).isEqualTo("\"Đà Nẵng\"");
    }
    @Test void aQuestionWithoutFilterContentIsNotStopped() {
        var outcome = validate(draft("HOTEL_DETAIL", "\"target\":{\"kind\":\"SELECTED\",\"span\":\"ở Vũng Tàu\"}"), "ở Vũng Tàu có hồ bơi không", criteria(BASE));
        assertThat(outcome.reason()).isNotEqualTo("UNREPORTED_DESTINATION");
        var bare = validate(draft("HOTEL_DETAIL", ""), "ở Vũng Tàu có hồ bơi không", criteria(BASE));
        assertThat(bare.reason()).isNotEqualTo("UNREPORTED_DESTINATION");
    }
    @Test void aDroppedDestinationIsAskedAgain() {
        String sentence = "tìm ở Huế, 2 người lớn";
        var v4 = validate(draft("SEARCH", "\"slots\":{\"adults\":{\"value\":2,\"span\":\"2 người lớn\",\"inferred\":false}}"), sentence);
        assertThat(v4.reason()).isEqualTo("UNREPORTED_DESTINATION");
        var v3 = validateV3(v3("\"adults\":{\"value\":2,\"span\":\"2 người lớn\",\"inferred\":false}"), sentence);
        assertThat(v3.reason()).isEqualTo("UNREPORTED_DESTINATION");
    }
}
