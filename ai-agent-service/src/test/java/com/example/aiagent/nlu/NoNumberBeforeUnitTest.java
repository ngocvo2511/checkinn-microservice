package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static org.assertj.core.api.Assertions.*;

/** "làm sao", "từ phòng", "dịp lễ phòng", "không sao": words before a counted unit that are no number. */
class NoNumberBeforeUnitTest {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-04T03:00:00Z"), ZoneOffset.UTC);
    static final List<String> UNITS = List.of("phong", "sao", "nguoi lon", "tre em");

    static Stream<Arguments> noNumberAndUnit() {
        return Stream.of("tu", "nghin", "ngan", "le", "linh", "lam", "tu le", "lam tu", "tu lam", "le linh", "tu nghin")
                .flatMap(words -> UNITS.stream().map(unit -> Arguments.of(words, unit)));
    }
    @ParameterizedTest @MethodSource("noNumberAndUnit")
    void wordsThatHoldNoNumberStayAsTheyAre(String words, String unit) {
        for (String text : List.of(words + " " + unit, "khach san o hue " + words + " " + unit + " dep"))
            assertThat(VietnameseNumbers.normalizeGrammar(text)).isEqualTo(text);
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "tu hai phong|tu 2 phong", "lam hai phong|lam 2 phong", "tu le hai phong|tu le 2 phong", "le hai muoi lam nguoi lon|le 25 nguoi lon",
            "hai tram nghin tu phong|200 nghin tu phong", "hai tram nghin mot phong|200 nghin 1 phong", "tu muoi tu phong|tu 14 phong",
            "khong sao|khong sao", "lam khong sao|lam khong sao", "800 ngan khong sao|800 ngan khong sao", "0 sao|0 sao",
            "khong phong|0 phong", "khong tre em|0 tre em", "khong nguoi lon|0 nguoi lon", "tu khong phong|tu 0 phong",
            // known and left as they are: "sau phòng" (after the room) and "tạm phòng" only make the agent ask
            "sau phong|6 phong", "tam phong|8 phong"})
    void aNumberAfterThemIsStillRead(String text, String expected) {
        assertThat(VietnameseNumbers.normalizeGrammar(text)).isEqualTo(expected);
        assertThat(VietnameseNumbers.normalizeGrammar(expected)).as("a second pass changes nothing").isEqualTo(expected);
    }
    @ParameterizedTest @ValueSource(strings = {"hai ba sao", "ba bon phong", "tram phong", "tu hai ba phong", "hai tu phong", "khong khong sao",
            "tu trieu", "lam nghin", "le ngan", "tu lam trieu"})
    void anUnclearNumberAndTheReadingOfMoneyStillThrow(String text) {
        assertThatIllegalArgumentException().isThrownBy(() -> VietnameseNumbers.normalizeGrammar(text));
    }

    @ParameterizedTest @ValueSource(strings = {"quên mật khẩu thì làm sao", "làm sao để viết đánh giá", "viết nhận xét rồi muốn gỡ xuống thì làm sao",
            "khách sạn có làm phòng mỗi ngày không", "từ phòng ra biển bao xa", "dịp lễ phòng có tăng giá không", "ngày lễ người lớn có phụ thu không",
            "không sao", "khách sạn không sao ở Huế", "tối đa 800 ngàn/đêm không sao, ở Huế",
            // "tư" may be four: nothing of the sentence is applied without it
            "tư phòng ở Huế", "khách sạn tư sao ở Huế", "tìm khách sạn ở Huế, tư phòng", "tu phong o hue", "khách sạn ở Huế,tư phòng.",
            "tìm khách sạn ở Huế tư người lớn", "khách sạn ở Huế dưới 800k/đêm tư phòng"})
    void theGrammarAsksAgain(String sentence) {
        var read = VietnameseParser.reviewedDefaults().extract(sentence, CLOCK);
        assertThat(read.clarification()).isNotBlank();
        assertThat(read.fields()).isEmpty();
    }
    @Test void aCountAfterTheseWordsIsStillApplied() {
        var read = VietnameseParser.reviewedDefaults().extract("tìm khách sạn ở Huế từ hai phòng", CLOCK);
        assertThat(read.clarification()).isNull();
        assertThat(read.fields().get("rooms").value().asInt()).isEqualTo(2);
    }

    private static final String HUE = "\"slots\":{" + city("Huế") + "}";
    private static ExtractionValidator.Outcome read(String body, String sentence) {
        return ExtractionValidator.validate(HybridExtraction.parseV4(draft("SEARCH", body)), sentence, SearchCriteriaState.empty(), CLOCK, true);
    }
    @ParameterizedTest @ValueSource(strings = {"tư phòng ở Huế", "khách sạn tư sao ở Huế", "tìm khách sạn ở Huế, tư phòng", "ở Huế tư người lớn", "ở Huế tư trẻ em",
            "tu phong o Huế", "khach san tu sao o Huế", "khách sạn không sao ở Huế"})
    void aCountTheModelLeavesOutIsAskedAgain(String sentence) {
        assertThat(read(HUE, sentence).reason()).isEqualTo("UNREPORTED_NUMBER");
    }
    @Test void aCountTheModelHidesInAnotherItemIsNotDroppedEither() {
        for (String item : List.of("tư|OTHER", "tư phòng|OTHER", "tư|AMENITY", "tư phòng|AMENITY"))
            assertThat(read(HUE + "," + PreferenceExtractionTest.unsupported(item), "tìm khách sạn ở Huế, tư phòng").reason()).as(item).isEqualTo("UNREPORTED_NUMBER");
        assertThat(read(HUE + ",\"accommodationTypes\":[{\"span\":\"tư phòng\"}]", "tìm tư phòng ở Huế").kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(read("\"slots\":{" + city("Huế") + ",\"rooms\":{\"value\":4,\"span\":\"tư phòng\",\"inferred\":false}}", "tìm tư phòng ở Huế").kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(read("\"slots\":{" + city("Huế") + ",\"starRatings\":{\"value\":[4],\"span\":\"tư sao\",\"inferred\":false}}", "khách sạn tư sao ở Huế").kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }
    @Test void aPrivateRoomIsNoCount() {
        var wish = read(HUE + "," + PreferenceExtractionTest.unsupported("riêng tư|AMENITY"), "khách sạn riêng tư phòng đẹp ở Huế");
        accepted(wish);
        assertThat(wish.preferences()).containsExactly("riêng tư");
        accepted(read(HUE, "tìm khách sạn ở Huế, từ phòng đi bộ được"));
    }

    /** Sentences that failed as INVALID_NLU before the filter answered; the filter must refuse them now that they are read on. */
    @ParameterizedTest @MethodSource("com.example.aiagent.orchestration.NoNumberBeforeUnitTurnTest#refused")
    void theSafetyFilterRefuses(String sentence) {
        assertThat(VietnameseSecurityPreflight.refused(sentence)).isTrue();
        assertThatNoException().isThrownBy(() -> VietnameseParser.reviewedDefaults().extract(sentence, CLOCK));
    }
}
