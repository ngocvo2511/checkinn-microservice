package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static com.example.aiagent.nlu.HybridExtraction.UnsupportedCategory.*;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static org.assertj.core.api.Assertions.*;

/** Wishes without an exact filter become preferences only when preference search is on; every other rule stays. */
class PreferenceExtractionTest {
    static final String SAMPLE = "tìm khách sạn yên tĩnh gần biển, có ban công ngắm hoàng hôn, phù hợp nghỉ dưỡng và có bàn làm việc";
    static final String SAMPLE_PARTS = unsupported("yên tĩnh|AMENITY", "gần biển|DISTANCE", "ban công ngắm hoàng hôn|AMENITY", "nghỉ dưỡng|OTHER")
            + ",\"amenities\":[{\"span\":\"bàn làm việc\"}]";

    static String unsupported(String... items) {
        var out = new StringJoiner(",", "\"unsupported\":[", "]");
        for (String item : items) { var p = item.split("\\|"); out.add("{\"span\":\"" + p[0] + "\",\"category\":\"" + p[1] + "\"}"); }
        return out.toString();
    }
    static ExtractionValidator.Outcome on(String raw, String sentence) {
        return ExtractionValidator.validate(HybridExtraction.parseV4(raw), sentence, SearchCriteriaState.empty(), CLOCK, true);
    }

    @Test void sampleSentenceKeepsEveryWishInTheGuestsWords() {
        var outcome = on(draft("SEARCH", SAMPLE_PARTS), SAMPLE);
        accepted(outcome);
        assertThat(outcome.preferences()).containsExactly("yên tĩnh", "gần biển", "ban công ngắm hoàng hôn");
        assertThat(outcome.amenities()).containsExactly("bàn làm việc");
        assertThat(outcome.unsupportedParts()).isEmpty();
    }
    @Test void wishesAloneAreASearchEvenWhenTheModelAsksToClarify() {
        String body = unsupported("yên tĩnh|AMENITY", "gần biển|DISTANCE");
        for (String raw : List.of(draft("SEARCH", body), draft("SEARCH", body).replace("CRITERIA", "CLARIFY"))) {
            var outcome = on(raw, "chỗ nào yên tĩnh gần biển");
            accepted(outcome);
            assertThat(outcome.preferences()).containsExactly("yên tĩnh", "gần biển");
            assertThat(outcome.patch()).isEmpty();
        }
    }
    @Test void filtersInTheSameSentenceStillApply() {
        var outcome = on(draft("SEARCH", "\"slots\":{" + city("Đà Nẵng") + "},\"price\":{\"kind\":\"MAX\",\"span\":\"dưới 1 triệu\",\"amounts\":[1000000]},"
                + unsupported("yên tĩnh|AMENITY", "gần biển|DISTANCE")), "khách sạn ở Đà Nẵng dưới 1 triệu mỗi đêm, yên tĩnh gần biển");
        accepted(outcome);
        assertThat(value(outcome, "maxPrice")).isEqualTo("1000000");
        assertThat(outcome.patch()).containsKey("cityName");
        assertThat(outcome.preferences()).containsExactly("yên tĩnh", "gần biển");
    }
    @Test void aSortRequestIsStillNamedAsNotApplied() {
        var outcome = on(draft("SEARCH", unsupported("rẻ nhất|SORT", "gần biển|DISTANCE")), "khách sạn rẻ nhất gần biển");
        accepted(outcome);
        assertThat(outcome.preferences()).containsExactly("gần biển");
        assertThat(outcome.unsupportedParts()).containsExactly("rẻ nhất");
        assertThat(on(draft("SEARCH", unsupported("rẻ nhất|SORT")), "khách sạn rẻ nhất").kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
    }
    @Test void existingBookingsAndActionsRunNoPreferenceSearch() {
        var booked = on(draft("SEARCH", unsupported("phòng tôi đã đặt|EXISTING_BOOKING", "gần biển|DISTANCE")), "xem phòng tôi đã đặt gần biển");
        assertThat(booked.reason()).isEqualTo(ExtractionValidator.EXISTING_BOOKING);
        assertThat(booked.preferences()).isEmpty();
        var action = on(draft("SEARCH", unsupported("gửi email|WRITE_ACTION", "gần biển|DISTANCE")), "gửi email khách sạn gần biển");
        assertThat(action.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(action.unsupported()).containsExactly(WRITE_ACTION, DISTANCE);
    }
    @Test void unreadNumbersAndDatesAreStillAskedAgain() {
        assertThat(on(draft("SEARCH", unsupported("gần biển|DISTANCE")), "gần biển cho 3 người lớn").reason()).isEqualTo("UNREPORTED_NUMBER");
        assertThat(on(draft("SEARCH", unsupported("gần biển|DISTANCE")), "gần biển cuối tuần sau").reason()).isEqualTo(ExtractionValidator.UNREPORTED_DATE);
    }
    @Test void theTripMoodAloneIsNoSearch() {
        var outcome = on(draft("SEARCH", unsupported("nghỉ dưỡng|OTHER")), "đi nghỉ dưỡng");
        assertThat(outcome.kind()).isNotEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(outcome.preferences()).isEmpty();
    }
    /** Trip purposes and time phrases come as OTHER: they never order a search and leave the outcome as with the flag off. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"tìm chỗ ở Huế đi thăm ông bà|đi thăm ông bà", "tìm chỗ ở Huế dịp Noel|dịp Noel", "tìm chỗ ở Huế để săn mây|săn mây",
            "tìm chỗ ở Huế cho cả nhà|cả nhà"})
    void otherItemsAreNeverWishes(String sentence, String span) {
        String raw = draft("SEARCH", "\"slots\":{" + city("Huế") + "}," + unsupported(span + "|OTHER"));
        var outcome = on(raw, sentence);
        assertThat(outcome.preferences()).isEmpty();
        assertThat(outcome).usingRecursiveComparison().isEqualTo(validate(raw, sentence));
        String both = draft("SEARCH", "\"slots\":{" + city("Huế") + "}," + unsupported(span + "|OTHER", "yên tĩnh|AMENITY"));
        assertThat(on(both, sentence + ", yên tĩnh").preferences()).containsExactly("yên tĩnh");
    }
    @Test void aQuestionAboutAHotelStatesNoWish() {
        var outcome = on(draft("HOTEL_DETAIL", unsupported("gần biển|DISTANCE")), "chỗ đó có gần biển không");
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.QUESTION);
        assertThat(outcome.preferences()).isEmpty();
    }
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "khách sạn ngắm hoàng hôn|ngắm hoàng hôn|true", "khách sạn ngay sát biển|ngay sát biển|true", "không gian yên tĩnh|không gian yên tĩnh|true",
            "không khí trong lành|không khí trong lành|true", "phòng không ồn|không ồn|true", "bờ biển đẹp|bờ biển đẹp|true", "yên tĩnh về đêm|yên tĩnh về đêm|true",
            "cách biển 500m|cách biển 500m|false", "không cần gần biển|gần biển|false", "không cần gần biển|không cần gần biển|false",
            "bỏ gần biển đi|gần biển|false", "đừng gần chợ|gần chợ|false"})
    void onlyWordsAnOrderByMeaningCanHonourAreWishes(String sentence, String span, boolean wish) {
        assertThat(ExtractionValidator.wish(span, sentence)).isEqualTo(wish);
    }
    /** The two patterns of master 4ed2d85d, kept here only as the reference for the word lists that replaced them. */
    private static final Pattern OLD_REFUSAL = Pattern.compile("(?iu)(?<!\\p{L})(?:không|khong|ko|đừng|chẳng|bỏ|khỏi|tránh)(?:\\s+(?:cần|can|muốn|muon|thích|thich|phải|phai|có|co|ở|o))*$");
    private static final Pattern OLD_STARTS_REFUSED = Pattern.compile("(?iu)^(?:không|khong|ko|đừng|chẳng|bỏ|khỏi|tránh)\\s+(?:cần|can|muốn|muon|thích|thich|phải|phai|có|co|gần|gan|ở|o)(?!\\p{L})");
    @Test void theRefusalWordListsReadWhatThePatternsRead() {
        var refusals = List.of("không", "khong", "KHÔNG", "Ko", "đừng", "dung", "chẳng", "bỏ", "bo", "khỏi", "tránh", "tranh", "xkhông", "không,", "(không", "3không", "k", "");
        var links = List.of("", "cần", "can", "muốn", "muon", "thích", "thich", "phải", "phai", "có", "co", "ở", "o", "Cần", "cần phải", "muốn  ở", "có\tcần", "cần,", "cầnx",
                "gần", "gan", "quá", "cần không", "có 2", "o2", "được cần");
        var wishes = List.of("gần biển", "gan bien", "yên tĩnh", "yen tinh", "view núi", "ở trung tâm", "cần thang máy", "có ban công", "co ban cong", "khí trong lành", "ồn", "on", "gần, biển", "gầnbiển");
        int refused = 0, checked = 0;
        for (String lead : List.of("", "mình ", "phòng đẹp, ", "Huế.", "ở Huế thì ", "\u00a0", "không ", "x\n"))
            for (String refusal : refusals) for (String link : links) for (String gap : List.of(" ", "\u2003", "\n", "")) for (String wish : wishes) {
                String before = lead + refusal + " " + link + gap, own = refusal + " " + link + gap + wish, sentence = before + wish;
                assertThat(ExtractionValidator.endsRefused(before)).as("[%s]", before).isEqualTo(OLD_REFUSAL.matcher(before.stripTrailing()).find());
                for (String span : List.of(own.strip(), wish, (link + " " + wish).strip())) {
                    assertThat(ExtractionValidator.startsRefused(span)).as("[%s]", span).isEqualTo(OLD_STARTS_REFUSED.matcher(span).find());
                    if (ExtractionValidator.endsRefused(before) || ExtractionValidator.startsRefused(span)) refused++;
                    checked++;
                }
                int at = sentence.toLowerCase(Locale.ROOT).indexOf(wish.toLowerCase(Locale.ROOT));
                boolean old = !OLD_STARTS_REFUSED.matcher(wish).find() && (at < 0 || !OLD_REFUSAL.matcher(sentence.substring(0, at).stripTrailing()).find());
                assertThat(ExtractionValidator.wish(wish, sentence)).as("[%s] in [%s]", wish, sentence).isEqualTo(old);
            }
        assertThat(checked).isGreaterThan(100_000);
        assertThat(refused).as("both answers are covered").isBetween(checked / 20, checked * 19 / 20);
    }
    @Test void offKeepsEveryOutcome() {
        var cases = Map.of(draft("SEARCH", SAMPLE_PARTS), SAMPLE,
                draft("SEARCH", unsupported("yên tĩnh|AMENITY")), "chỗ nào yên tĩnh",
                draft("SEARCH", "\"slots\":{" + city("Huế") + "}," + unsupported("gần chợ|DISTANCE", "nghỉ dưỡng|OTHER")), "ở Huế gần chợ, nghỉ dưỡng");
        cases.forEach((raw, sentence) -> assertThat(validate(raw, sentence).preferences()).as(sentence).isEmpty());
        assertThat(validate(draft("SEARCH", SAMPLE_PARTS), SAMPLE).unsupportedParts()).containsExactly("yên tĩnh", "gần biển", "ban công ngắm hoàng hôn");
        assertThat(validate(draft("SEARCH", unsupported("yên tĩnh|AMENITY")), "chỗ nào yên tĩnh").kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
    }
}
