package com.example.aiagent.nlu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static org.assertj.core.api.Assertions.*;

/** A generic accommodation type ("khách sạn") is dropped from a v4 draft; everything else the draft reports stays. */
class HybridV4GenericTypeTest {
    private static final String GENERIC = "\"accommodationTypes\":[{\"span\":\"khách sạn\"}]";

    /** The draft with the generic type gives the outcome of the same draft without it. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "ACCEPTED|khách sạn ở Huế không quá 1tr/đêm|SEARCH|\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}},\"price\":{\"kind\":\"MAX\",\"span\":\"không quá 1tr/đêm\",\"amounts\":[1000000]}",
            "ACCEPTED|khách sạn 3 sao trở lên ở Huế|SEARCH|\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}},\"starsAtLeast\":{\"value\":3,\"span\":\"3 sao trở lên\"}",
            "ACCEPTED|khách sạn Huế thứ 6 tuần sau|SEARCH|\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"thứ 6 tuần sau\",\"relative\":\"WEEKDAY\",\"weekday\":\"FRIDAY\",\"week\":\"NEXT\"}",
            "ACCEPTED|khách sạn Huế ngày 2 đến ngày 5 tháng sau|SEARCH|\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}},\"stay\":{\"kind\":\"RELATIVE\",\"span\":\"ngày 2 đến ngày 5 tháng sau\",\"relative\":\"DAY_OF_NEXT_MONTH\",\"firstDay\":2,\"lastDay\":5}",
            "ACCEPTED|tìm khách sạn, dời lịch thêm 3 ngày|REFINE|\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":3,\"span\":\"dời lịch thêm 3 ngày\"}]",
            "COMPARE|so sánh hai khách sạn đầu tiên|SEARCH|\"compare\":[{\"kind\":\"FIRST_TWO\",\"span\":\"hai khách sạn đầu tiên\"}]",
            // still refused: the wrong amount is read back by code
            "REJECTED|khách sạn ở Huế không quá 1tr/đêm|SEARCH|\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}},\"price\":{\"kind\":\"MAX\",\"span\":\"không quá 1tr/đêm\",\"amounts\":[1500000]}"})
    void genericTypeChangesNothingElse(ExtractionValidator.Kind kind, String sentence, String intent, String body) {
        var without = validate(draft(intent, body), sentence, criteria(BASE));
        var with = validate(draft(intent, body + "," + GENERIC), sentence, criteria(BASE));
        assertThat(with.kind()).as(with.reason()).isEqualTo(kind);
        assertThat(with).isEqualTo(without);
        without.patch().keySet().forEach(key -> assertThat(value(with, key)).as(key).isEqualTo(value(without, key)));
    }
    @Test void aRealTypeNextToAGenericOneIsKept() {
        var outcome = validate(draft("SEARCH", "\"slots\":{" + city("Huế") + "},\"price\":{\"kind\":\"MAX\",\"span\":\"không quá 1tr/đêm\",\"amounts\":[1000000]},"
                + "\"accommodationTypes\":[{\"span\":\"khách sạn\"},{\"span\":\"homestay\"}]"), "khách sạn hoặc homestay ở Huế không quá 1tr/đêm");
        accepted(outcome);
        assertThat(value(outcome, "maxPrice")).isEqualTo("1000000");
        assertThat(outcome.accommodationTypes()).containsExactly("homestay");
    }
}
