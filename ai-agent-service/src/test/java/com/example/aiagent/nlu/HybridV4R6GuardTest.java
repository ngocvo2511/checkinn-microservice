package com.example.aiagent.nlu;

import org.junit.jupiter.api.Test;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static com.example.aiagent.nlu.HybridV4R5GuardTest.slot;
import static com.example.aiagent.nlu.HybridV4R5GuardTest.v3;
import static com.example.aiagent.nlu.HybridV4R5GuardTest.validateV3;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 4, round v4-r6 (code only, prompt unchanged): guard C. A hotel name that, once the leading accommodation
 * noun is removed, is exactly the cityName the same draft reports or a reviewed destination label is a destination, not
 * a hotel; the sentence is asked again. Names with any other word are kept. Applies to v3 and v4 drafts.
 */
class HybridV4R6GuardTest {
    /** The seen holdout-v3 case HOLD3-035, with the draft the model returned in v4-r5. */
    @Test void hold3035IsAskedAgainInV4AndV3() {
        String sentence = "Khách sạn Vũng Tàu xấp xỉ 550 nghìn mỗi đêm";
        String raw = draft("SEARCH", "\"slots\":{" + slot("cityName", "Vũng Tàu", "Vũng Tàu") + "," + slot("hotelName", "Vũng Tàu", "Vũng Tàu")
                + "},\"price\":{\"kind\":\"APPROXIMATE\",\"span\":\"xấp xỉ 550 nghìn mỗi đêm\",\"amounts\":[550000]}");
        var v4 = validate(raw, sentence);
        assertThat(v4.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(v4.reason()).isEqualTo("HOTEL_NAME_IS_DESTINATION");
        assertThat(v4.patch()).isEmpty();
        assertThat(validateV3(v3(slot("cityName", "Vũng Tàu", "Vũng Tàu") + "," + slot("hotelName", "Vũng Tàu", "Vũng Tàu")), "Khách sạn Vũng Tàu").reason())
                .isEqualTo("HOTEL_NAME_IS_DESTINATION");
    }
    @Test void aReviewedLabelAloneAsHotelNameIsAskedAgain() {
        String sentence = "Khách sạn Đà Lạt giá dưới 1 triệu";
        String raw = draft("SEARCH", "\"slots\":{" + slot("hotelName", "Đà Lạt", "Đà Lạt") + "}");
        assertThat(validate(raw, sentence).reason()).isEqualTo("HOTEL_NAME_IS_DESTINATION");
        assertThat(validate(draft("SEARCH", "\"slots\":{" + slot("hotelName", "Khách sạn Đà Lạt", "Khách sạn Đà Lạt") + "}"), "Khách sạn Đà Lạt").reason())
                .isEqualTo("HOTEL_NAME_IS_DESTINATION");
        assertThat(validateV3(v3(slot("hotelName", "Đà Lạt", "Đà Lạt")), "Khách sạn Đà Lạt").reason()).isEqualTo("HOTEL_NAME_IS_DESTINATION");
    }
    @Test void namesWithOtherWordsAreNotBlocked() {
        var muongThanh = validate(draft("SEARCH", "\"slots\":{" + slot("hotelName", "Mường Thanh Đà Nẵng", "Mường Thanh Đà Nẵng") + "}"),
                "khách sạn Mường Thanh Đà Nẵng");
        assertThat(muongThanh.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(muongThanh.patch().get("hotelName").value().asText()).isEqualTo("Mường Thanh Đà Nẵng");
        var daewoo = validate(draft("SEARCH", "\"slots\":{" + slot("hotelName", "Hà Nội Daewoo", "Hà Nội Daewoo") + "}"), "Hotel Hà Nội Daewoo");
        assertThat(daewoo.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(daewoo.patch().get("hotelName").value().asText()).isEqualTo("Hà Nội Daewoo");
        assertThat(validateV3(v3(slot("hotelName", "Mường Thanh Đà Nẵng", "Mường Thanh Đà Nẵng")), "khách sạn Mường Thanh Đà Nẵng").kind())
                .isEqualTo(ExtractionValidator.Kind.ACCEPTED);
    }
    @Test void helperMatchesWholeNameOnly() {
        assertThat(ExtractionValidator.hotelNameIsDestination("Vũng Tàu Riverside", "Vũng Tàu")).isFalse();
        assertThat(ExtractionValidator.hotelNameIsDestination("Hotel Huế", null)).isTrue();
        assertThat(ExtractionValidator.hotelNameIsDestination("Gió Biển", "Gió Biển")).isTrue();
        assertThat(ExtractionValidator.hotelNameIsDestination("Gió Biển", null)).isFalse();
    }
}
