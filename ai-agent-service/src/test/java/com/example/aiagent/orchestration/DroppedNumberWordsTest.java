package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.PriceAndDayRangeFormatTest.*;
import static com.example.aiagent.orchestration.SpokenMillionCountAndDayTest.*;
import static com.example.aiagent.orchestration.SpokenPriceWordsTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Number words the model leaves out or cuts are checked as strictly as digits (contract v4, scripted offline model, no provider):
 * <ul>
 *   <li>N: "1 triệu năm mới" (new year) was read as 1.500.000, because "mới" and "mỗi" are both "moi";</li>
 * </ul>
 */
class DroppedNumberWordsTest {
    final PriceAndDayRangeFormatTest h = new PriceAndDayRangeFormatTest();
    @BeforeEach void start() throws Exception { h.start(); }
    @AfterEach void close() throws Exception { h.close(); }
    static final String TWO = "tối đa 2 triệu/đêm", CAP = ", " + TWO;
    static final long M = 1_000_000;
    static String words(int n) { return SpokenPriceWordsTest.words(n); }
    static String plain(String draft) { return ascii(draft).replace("\"criteria\"", "\"CRITERIA\"").replace("\"search\"", "\"SEARCH\"").replace("\"max\"", "\"MAX\"").replace("cityname", "cityName")
            .replace("starratings", "starRatings").replace("\"value\":\"hue\"", "\"value\":\"Huế\""); }
    /** ACCEPTED with these values, or "ASK" (refused, also when the sentence cannot be read at all). */
    static String result(String sentence, String draft) {
        try { var o = validate(draft, sentence); return o.kind() == ExtractionValidator.Kind.ACCEPTED ? values(o.patch()).toString() : "ASK"; }
        catch (IllegalArgumentException unreadable) { return "ASK"; }
    }
    /** Through the orchestrator: a refused draft asks and leaves no criterion. */
    void asks(String id, String sentence, String draft) {
        sentence += ", hóng gió"; // words the fast path leaves to the model
        assertThat(h.model(id, sentence, draft).answer().category()).as(sentence).isEqualTo("NLU_CLARIFICATION");
        assertThat(h.criteria(id)).as(sentence).isEmpty();
    }

    // ------------------------------------------------------------------ N
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"giá mỗi đêm tối đa 1 triệu năm mới này|tối đa 1 triệu năm", "giá mỗi đêm tối đa 1 triệu 5 mới|tối đa 1 triệu 5", "giá mỗi đêm tối đa một triệu năm mới|tối đa một triệu năm",
            "giá mỗi đêm tối đa 1 triệu năm mới phòng đẹp|tối đa 1 triệu năm", "giá mỗi đêm tối đa 1 triệu năm chỗ mới này|tối đa 1 triệu năm"})
    void aNewYearIsNotATenth(String text, String span) {
        for (String cut : List.of(span, span + (text.contains("chỗ") ? " chỗ mới" : " mới"), span.substring(0, span.lastIndexOf(' '))))
            for (long guess : new long[]{1_500_000, M}) {
                refused(HUE + text, draft(price("MAX", cut, guess)));
                if (!text.endsWith("đẹp")) refused(ascii(HUE + text), plain(draft(price("MAX", cut, guess)))); // "moi phong" without accents may be "mỗi phòng"
            }
        asks("n", HUE + text, draft(price("MAX", span, 1_500_000)));
    }
    @ParameterizedTest @ValueSource(strings = {"tối đa 1 triệu 5 mỗi đêm", "tối đa một triệu năm mỗi đêm", "tối đa 1 triệu 5/mỗi đêm", "tối đa 1 triệu 5 cho mỗi đêm", "tối đa 1 triệu năm mỗi phòng mỗi đêm"})
    void eachNightStillEndsThePrice(String text) {
        String span = text.substring(0, text.indexOf(text.contains("năm") ? "năm" : "5") + (text.contains("năm") ? 3 : 1));
        for (String cut : List.of(span, text)) {
            accepted(HUE + text, draft(price("MAX", cut, 1_500_000)), Map.of("maxPrice", "1500000"));
            accepted(ascii(HUE + text), plain(draft(price("MAX", cut, 1_500_000))), Map.of("maxPrice", "1500000"));
            refused(HUE + text, draft(price("MAX", cut, M)));
        }
        accepted(HUE + "mỗi đêm tối đa 1 triệu 5 mỗi người", draft(price("MAX", "tối đa 1 triệu 5", 1_500_000)), Map.of("maxPrice", "1500000"));
    }
    @Test void theFastPathStillAsksTheNewYear() {
        for (String text : List.of("giá mỗi đêm tối đa 1 triệu năm mới này", "tối đa 1 triệu năm mới/đêm")) assertThat(fast("Tìm " + HUE + text)).isEqualTo("ASK");
    }
}
