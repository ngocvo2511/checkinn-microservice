package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.*;
import java.util.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.DroppedNumberWordsTest.*;
import static com.example.aiagent.orchestration.PriceAndDayRangeFormatTest.*;
import static com.example.aiagent.orchestration.SpokenMillionCountAndDayTest.*;
import static com.example.aiagent.orchestration.SpokenPriceWordsTest.ascii;
import static org.assertj.core.api.Assertions.*;

/**
 * Right model answers the validator refused in the Phase 10 closing check (contract v4, scripted offline model, no provider):
 * <ul>
 *   <li>P1: "cao nhất X", "xuống còn X" and "X đổ lại" are a maximum, and "từ năm trăm đến tám trăm nghìn" is a range;</li>
 *   <li>P2: a correction without a negation is ignored instead of refusing the sentence, and its text counts as not reported.</li>
 * </ul>
 */
class ClosingFaultsTest {
    static String say(int n) { return SpokenPriceWordsTest.words(n); }
    /** The draft for the accentless sentence; a place name keeps its accents in the value. */
    static String noAccents(String draft) { return plain(draft).replace("\"range\"", "\"RANGE\"").replace("\"min\"", "\"MIN\"").replace("\"approximate\"", "\"APPROXIMATE\"").replace("\"refine\"", "\"REFINE\""); }
    static final String NIGHT = " một đêm";
    static final Map<String, Long> AMOUNTS = new LinkedHashMap<>();
    static {
        for (int n = 150; n <= 900; n += 250) { AMOUNTS.put(say(n) + " nghìn", n * 1000L); AMOUNTS.put(say(n) + " ngàn", n * 1000L); AMOUNTS.put(n + "k", n * 1000L); AMOUNTS.put(n + " nghìn", n * 1000L); }
        for (int n = 1; n <= 9; n += 2) {
            AMOUNTS.put(say(n) + " triệu", n * M); AMOUNTS.put(n + " triệu", n * M); AMOUNTS.put(say(n) + " triệu rưỡi", n * M + 500_000); AMOUNTS.put(n + ".500.000 đồng", n * M + 500_000);
            AMOUNTS.put(n + ",5 triệu", n * M + 500_000); AMOUNTS.put(say(n) + " triệu hai trăm nghìn", n * M + 200_000);
            for (var tenth : Map.of("hai", 2, "tư", 4, "năm", 5, "tám", 8).entrySet()) { AMOUNTS.put(say(n) + " triệu " + tenth.getKey(), n * M + tenth.getValue() * 100_000L); AMOUNTS.put(n + " triệu " + tenth.getKey(), n * M + tenth.getValue() * 100_000L); }
        }
    }
    /** Accented and accentless, the whole phrase as span and the amount alone. */
    static void max(String text, String phrase, String amount, long value) {
        for (String span : List.of(phrase, amount)) {
            assertThat(result(HUE + text, draft(price("MAX", span, value)))).as(text + " | " + span).isEqualTo("{maxPrice=" + value + "}");
            assertThat(result(ascii(HUE + text), noAccents(draft(price("MAX", span, value))))).as(ascii(text) + " | " + span).isEqualTo("{maxPrice=" + value + "}");
        }
    }
    static void asked(String text, String draft) {
        assertThat(result(HUE + text, draft)).as(text).isEqualTo("ASK");
        assertThat(result(ascii(HUE + text), noAccents(draft))).as(ascii(text)).isEqualTo("ASK");
    }

    // ------------------------------------------------------------------ P1a
    @Test void wordsRightAtTheAmountAreAMaximum() {
        AMOUNTS.forEach((amount, value) -> {
            max("cao nhất " + amount + NIGHT, "cao nhất " + amount, amount, value);
            max("giá cao nhất " + amount + " mỗi đêm thôi", "giá cao nhất " + amount + " mỗi đêm", amount, value);
            max("xuống còn " + amount + NIGHT + " nha", "xuống còn " + amount + NIGHT, amount, value);
            max(amount + " đổ lại" + NIGHT, amount + " đổ lại", amount, value);
            max(amount + NIGHT + " đổ lại", amount + NIGHT + " đổ lại", amount, value);
            max(amount + "/đêm đổ lại", amount + "/đêm đổ lại", amount, value);
            for (long wrong : new long[]{value * 10, value + 100_000, value - 50_000}) asked("cao nhất " + amount + NIGHT, draft(price("MAX", "cao nhất " + amount, wrong)));
            for (String kind : List.of("MIN", "APPROXIMATE")) asked("cao nhất " + amount + NIGHT, draft(price(kind, "cao nhất " + amount, value)));
        });
    }
    @Test void punctuationAnotherMeaningOrAMinimumWordIsNoMaximum() {
        AMOUNTS.forEach((amount, value) -> {
            for (String text : List.of("được đánh giá cao nhất, " + amount + NIGHT, "đánh giá cao nhất " + amount + NIGHT, "điểm cao nhất " + amount + NIGHT, "ở tầng cao nhất " + amount + NIGHT,
                    "cao nhất. " + amount + NIGHT, "xuống còn - " + amount + NIGHT, amount + NIGHT + ", đổ lại đây", "từ " + amount + " đổ lại" + NIGHT, "cao nhất " + amount + " trở lên" + NIGHT,
                    "tối thiểu " + amount + " đổ lại" + NIGHT, "cao nhất là phòng " + amount + NIGHT, "cao nhất có thể, giá " + amount + NIGHT))
                for (String span : List.of(amount, amount + NIGHT, "cao nhất " + amount, "cao nhất, " + amount, "từ " + amount, amount + " đổ lại", amount + " trở lên"))
                    if (text.contains(span)) asked(text, draft(price("MAX", span, value)));
        });
        for (String text : List.of("một triệu đó lại rẻ một đêm", "1 triệu đỗ lại một đêm", "xương còn 1 triệu một đêm")) refused(HUE + text, draft(price("MAX", text.contains("một triệu") ? "một triệu" : "1 triệu", M)));
        refused(HUE + "giá mỗi đêm tối đa 1 triệu năm đó lại", draft(price("MAX", "tối đa 1 triệu năm", 1_500_000)));
    }
    @Test void anotherPriceOrAMinimumWordOfAnotherSpan() {
        accepted(HUE + "từ 10/3/2027 đến 12/3/2027, cao nhất 1 triệu tư một đêm", draft(price("MAX", "cao nhất 1 triệu tư", 1_400_000) + "," + stay("từ 10/3/2027 đến 12/3/2027", "2027-03-10", "2027-03-12")),
                Map.of("maxPrice", "1400000", "checkIn", "2027-03-10", "checkOut", "2027-03-12"));
        accepted(HUE + "từ 10/3/2027 đến 12/3/2027, cao nhất 1 triệu tư một đêm", draft(price("MAX", "cao nhất 1 triệu tư", 1_400_000) + "," + stay("10/3/2027 đến 12/3/2027", "2027-03-10", "2027-03-12")),
                Map.of("maxPrice", "1400000", "checkIn", "2027-03-10", "checkOut", "2027-03-12"));
        for (String text : List.of("từ 800 nghìn, cao nhất 1 triệu một đêm", "từ tám trăm nghìn, cao nhất 1 triệu một đêm", "giảm từ hai triệu xuống còn 1 triệu một đêm"))
            for (String span : List.of("1 triệu", text.contains("cao nhất") ? "cao nhất 1 triệu" : "xuống còn 1 triệu")) asked(text, draft(price("MAX", span, M)));
        asked("cao nhất 2, 3 triệu một đêm", draft(price("MAX", "3 triệu", 3 * M)));
        asked("cao nhất hai, ba triệu một đêm", draft(price("MAX", "ba triệu", 3 * M)));
        asked("cao nhất 1 triệu", draft(price("MAX", "cao nhất 1 triệu", M))); // no price scope
    }

    // ------------------------------------------------------------------ P1b
    @Test void aBareFirstAmountInWordsSharesTheUnit() {
        for (String unit : List.of("nghìn", "ngàn", "triệu")) for (int a = 1; a <= 950; a += a < 10 ? 1 : a < 100 ? 13 : 100) for (int b = 1; b <= 950; b += b < 10 ? 3 : b < 100 ? 10 : 100) {
            if (unit.equals("triệu") && b > 40) continue;
            long scale = unit.equals("triệu") ? M : 1000;
            boolean unsure = a < 10 && b >= 10 && (b % 100 == 0 || b % 10 == 0 && a * 10 < b);
            String range = say(a) + " đến " + say(b) + " " + unit, expected = a >= b || unsure ? "ASK" : "{maxPrice=" + b * scale + ", minPrice=" + a * scale + "}";
            for (String text : List.of("từ " + range + NIGHT, "trong khoảng " + range + " mỗi đêm", "giá " + range.replace("đến", "tới") + "/đêm"))
                for (long first : new long[]{a * scale, a * scale * 100}) {
                    String span = text.startsWith("giá") ? range.replace("đến", "tới") : text.startsWith("từ") ? "từ " + range : range, draft = draft(price("RANGE", span, first, b * scale));
                    if (first >= b * scale) continue;
                    String wanted = first == a * scale ? expected : "ASK";
                    assertThat(result(HUE + text, draft)).as(text).isEqualTo(wanted);
                    var accentless = assertThat(result(ascii(HUE + text), noAccents(draft))).as(ascii(text));
                    if (b / 10 == 8) accentless.isIn(wanted, "ASK"); else accentless.isEqualTo(wanted); // "tam muoi" may be "tầm mười"
                }
        }
    }
    @Test void aFirstAmountThatMayLeaveOutHundredsIsNotGuessed() {
        for (String[] text : new String[][]{{"từ năm đến tám trăm nghìn", "5000", "500000", "800000"}, {"từ 5 đến 800 nghìn", "5000", "500000", "800000"}, {"từ 5 đến tám trăm nghìn", "5000", "500000", "800000"},
                {"5-800k", "5000", "500000", "800000"}, {"từ tám trăm đến một triệu", "800000", "800000000", "1000000"}, {"từ 800 đến 1 triệu", "800000", "800000000", "1000000"},
                {"từ hai đến ba mươi triệu", "2000000", "20000000", "30000000"}})
            for (int first : new int[]{1, 2}) asked(text[0] + NIGHT, draft(price("RANGE", text[0], Long.parseLong(text[first]), Long.parseLong(text[3]))));
        for (Object[] kept : new Object[][]{{"từ 5 đến 20 triệu", 5 * M, 20 * M}, {"từ 500 đến 800 nghìn", 500_000L, 800_000L}, {"từ 1 đến 1,5 triệu", M, 1_500_000L}, {"500-800k", 500_000L, 800_000L}, {"từ hai đến ba triệu rưỡi", 2 * M, 3_500_000L},
                {"từ 8 đến 12 triệu", 8 * M, 12 * M}, {"từ 5 nghìn đến 800 nghìn", 5000L, 800_000L}, {"tầm năm trăm đến tám trăm nghìn", 500_000L, 800_000L}, {"từ năm mươi đến tám trăm nghìn", 50_000L, 800_000L}})
            for (String night : List.of(NIGHT, " một phòng một đêm"))
                accepted(HUE + kept[0] + night, draft(price("RANGE", (String) kept[0], (long) kept[1], (long) kept[2])), Map.of("minPrice", "" + kept[1], "maxPrice", "" + kept[2]));
    }
    @Test void aCutOrDoubledRangeIsAsked() {
        asked("từ hai mươi lăm đến ba mươi triệu một đêm", draft(price("RANGE", "lăm đến ba mươi triệu", 5 * M, 30 * M)));
        asked("từ mười hai đến mười lăm triệu một đêm", draft(price("RANGE", "hai đến mười lăm triệu", 2 * M, 15 * M)));
        asked("từ hai ba trăm đến tám trăm nghìn một đêm", draft(price("RANGE", "ba trăm đến tám trăm nghìn", 300_000, 800_000)));
        asked("từ hai, ba trăm đến tám trăm nghìn một đêm", draft(price("RANGE", "ba trăm đến tám trăm nghìn", 300_000, 800_000)));
        for (String kind : List.of("MAX", "MIN")) for (String span : List.of("từ năm trăm đến tám trăm nghìn", "tám trăm nghìn", "đến tám trăm nghìn"))
            asked("từ năm trăm đến tám trăm nghìn một đêm", draft(price(kind, span, 800_000)));
    }

    // ------------------------------------------------------------------ P2
    static String fix(String slots, String more, String... corrections) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{" + slots.replaceFirst("^,", "") + "}" + (more.isEmpty() ? "" : "," + more) + ",\"corrections\":["
                + Stream.of(corrections).map(c -> "{\"span\":\"" + c + "\"}").collect(Collectors.joining(",")) + "]}";
    }
    static String count(String field, int value, String span) { return slot(field, "" + value, span); }
    static void both(String sentence, String draft, String expected) {
        assertThat(result(sentence, draft)).as(sentence).isEqualTo(expected);
        assertThat(result(ascii(sentence), noAccents(draft))).as(ascii(sentence)).isEqualTo(expected);
    }
    @Test void aCorrectionWithoutANegationIsIgnoredNextToAValue() {
        both("Thôi nâng lên tối đa hai triệu rưỡi một đêm đi", fix("", price("MAX", "tối đa hai triệu rưỡi một đêm", 2_500_000), "Thôi"), "{maxPrice=2500000}");
        both("Nhóm mình thành năm người lớn, ba phòng nhé", fix(count("adults", 5, "năm người lớn") + count("rooms", 3, "ba phòng"), "", "Nhóm mình thành"), "{adults=5, rooms=3}");
        both("Ba mẹ mình cũng đi nữa, thành bốn người lớn, hai phòng nhé", fix(count("adults", 4, "bốn người lớn") + count("rooms", 2, "hai phòng"), "", "Ba mẹ mình cũng đi nữa, thành"), "{adults=4, rooms=2}");
        both("Đổi lại thành ba phòng nhé", fix(count("rooms", 3, "ba phòng"), "", "Đổi lại thành ba phòng"), "{rooms=3}"); // the number is reported as the rooms
        both("Không phải hai phòng, ba phòng nhé", fix(count("rooms", 3, "ba phòng"), "", "Không phải hai phòng"), "{rooms=3}"); // a real correction, as before
        both("Thôi, không phải hai phòng, ba phòng nhé", fix(count("rooms", 3, "ba phòng"), "", "Thôi", "không phải hai phòng"), "{rooms=3}");
    }
    @Test void theIgnoredTextCountsAsNotReported() {
        String rooms = count("rooms", 3, "ba phòng");
        for (String[] c : new String[][]{{"Đổi từ hai phòng thành ba phòng", "Đổi từ hai phòng"}, {"Đổi từ 2 phòng thành ba phòng", "Đổi từ 2 phòng"}, {"Ba phòng à, đổi thành một phòng đi", "đổi thành một phòng"},
                {"Ba phòng à, đổi thành hai đi", "đổi thành hai"}, {"Ba phòng, thêm hai người lớn", "thêm hai người lớn"}, {"Đổi ngày mai, ba phòng nhé", "Đổi ngày mai"}, {"Đổi sang 12/3/2027, ba phòng nhé", "Đổi sang 12/3/2027"},
                {"Đổi sang Đà Nẵng, ba phòng nhé", "Đổi sang Đà Nẵng"}, {"Đổi thành một triệu một đêm, ba phòng nhé", "Đổi thành một triệu một đêm"}, {"Đổi chỗ có hồ bơi, ba phòng nhé", "Đổi chỗ có hồ bơi"},
                {"Ba con mình cũng đi, thành ba phòng", "Ba con mình cũng đi, thành"}, {"Hai vợ chồng thôi, ba phòng nhé", "Hai vợ chồng thôi"}})
            both(c[0], fix(rooms.replace("ba phòng", c[0].startsWith("Ba phòng") ? "Ba phòng" : "ba phòng"), "", c[1]), "ASK");
        refused("Đổi sang Quy Nhơn, ba phòng nhé", fix(rooms, "", "Đổi sang Quy Nhơn")); // a place no list knows, told by its capitals
        refused("Ba phòng thôi, Quy Nhơn nhé", fix(count("rooms", 3, "Ba phòng"), "", "Quy Nhơn"));
    }
    @Test void withoutAnyValueOrWithAWrongOneItStillAsks() {
        for (String text : List.of("Nhóm mình thành", "Thôi nâng lên", "sửa lại nhé")) {
            var outcome = validate(fix("", "", text), text);
            assertThat(outcome.reason()).isEqualTo("CORRECTION_WITHOUT_NEGATION");
        }
        assertThat(validate("{\"action\":\"RESET\",\"intent\":\"REFINE\",\"resetSpan\":\"Bỏ hết bộ lọc\",\"corrections\":[{\"span\":\"Thôi\"}]}", "Thôi Bỏ hết bộ lọc").reason()).isEqualTo("CORRECTION_WITHOUT_NEGATION");
        refused("sua lai thanh ba phong, sau nguoi lon nhe", fix(count("rooms", 3, "ba phong") + slot("starRatings", "[4]", "sau"), "", "sua lai")); // SPOKEN-030
        refused("sua lai thanh ba phong, sau nguoi lon nhe", fix(count("rooms", 3, "ba phong"), "", "sua lai"));
        refused("Nhóm mình thành năm người lớn", fix(count("adults", 4, "năm người lớn"), "", "Nhóm mình thành"));
    }
}
