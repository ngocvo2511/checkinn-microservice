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
 *   <li>K: "hai phòng" outside every reported span was dropped;</li>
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

    // ------------------------------------------------------------------ K
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"hai phòng|rooms|2", "hai mươi phòng|rooms|20", "một người lớn|adults|1", "ba người lớn|adults|3", "mười hai người lớn|adults|12", "một trẻ em|children|1", "hai trẻ em|children|2",
            "bốn sao|starRatings|[4]", "năm sao|starRatings|[5]"})
    void aCountInWordsLeftOutIsAsked(String count, String field, String value) {
        for (String text : List.of(count + CAP, TWO + " " + count, TWO + ", từ " + count, TWO + " và " + count + " nhé")) {
            var left = validate(draft(price("MAX", TWO, 2 * M)), HUE + text);
            assertThat(left.reason()).as(text).isEqualTo("UNREPORTED_NUMBER");
            // "bốn sao nhé" is one hotel star rating, not a floor; "từ bốn sao" is one
            if (value.equals("1") && field.equals("children") || text.contains("từ")) continue;
            accepted(HUE + text, draftWith(slot(field, value, count), price("MAX", TWO, 2 * M)), Map.of("maxPrice", "2000000", field, value));
        }
        asks("k", HUE + count + CAP, draft(price("MAX", TWO, 2 * M)));
        refused(ascii(HUE + count + CAP), plain(draft(price("MAX", TWO, 2 * M))));
    }
    /** "Huế sáu phòng" without accents: a number right after a reported span, "va" or "cho"; after any other word it may be "sau" and stays as it was. */
    @ParameterizedTest @ValueSource(strings = {"nam phong", "sau phong", "bay nguoi lon", "tam tre em", "nam sao", "hai muoi lam phong"})
    void aBareNumberWordAfterAReportedSpanIsACount(String count) {
        for (String text : List.of("khach san o hue " + count + ", toi da 2 trieu/dem", "khach san o hue toi da 2 trieu/dem " + count, "khach san o hue, toi da 2 trieu/dem va " + count))
            assertThat(validate(plain(draft(price("MAX", TWO, 2 * M))), text).reason()).as(text).isEqualTo("UNREPORTED_NUMBER");
    }
    @Test void noChildrenLeftOutIsStillAsked() {
        String text = HUE + "hai người lớn không trẻ em", adults = slot("adults", "2", "hai người lớn");
        refused(text, draftWith(adults, ""));
        accepted(text, draftWith(adults + slot("children", "0", "không trẻ em"), ""), Map.of("adults", "2", "children", "0"));
    }
    /** The price span may not hide a count either, as in digits. */
    @Test void aCountInsideThePriceSpanIsNotReported() {
        for (String count : List.of("hai phòng", "2 phòng", "ba người lớn", "3 người lớn")) {
            String text = "tối đa 800 nghìn " + count + " mỗi đêm"; boolean rooms = count.endsWith("phòng");
            refused(HUE + text, draft(price("MAX", text, 800_000)));
            accepted(HUE + text, draftWith(slot(rooms ? "rooms" : "adults", rooms ? "2" : "3", count), price("MAX", text, 800_000)), Map.of("maxPrice", "800000", rooms ? "rooms" : "adults", rooms ? "2" : "3"));
        }
    }
    @ParameterizedTest @ValueSource(strings = {"một phòng", "miền nam phòng đẹp", "về sau phòng đẹp", "đi máy bay phòng đẹp", "cùng ba mẹ", "hai vợ chồng", "hai khách", "ba bé", "cả hai", "phòng hai giường", "quận hai", "tầng hai", "đi một mình"})
    void otherWordsAreNotACountLeftOut(String words) {
        accepted(HUE + words + CAP, draft(price("MAX", TWO, 2 * M)), Map.of("maxPrice", "2000000"));
        accepted(ascii(HUE + words + CAP), plain(draft(price("MAX", TWO, 2 * M))), Map.of("maxPrice", "2000000"));
    }
    @ParameterizedTest @ValueSource(strings = {"tối đa 800 nghìn một phòng một đêm", "tối đa 1 triệu một phòng/đêm", "tối đa 2 triệu cho một phòng/đêm", "tối đa hai triệu một phòng mỗi đêm"})
    void oneRoomIsTheUnitOfThePrice(String text) {
        String cut = text.substring(0, text.indexOf(text.contains("cho") ? " cho" : " một phòng"));
        for (String span : List.of(cut, text)) accepted(HUE + text, draft(price("MAX", span, text.contains("800") ? 800_000 : text.contains("1 ") ? M : 2 * M)), Map.of("maxPrice", text.contains("800") ? "800000" : text.contains("1 ") ? "1000000" : "2000000"));
    }
    @Test void aReportedSpanIsNotLeftOut() {
        accepted("tìm khách sạn Bốn Sao, " + TWO, "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"hotelName\":{\"value\":\"Bốn Sao\",\"span\":\"khách sạn Bốn Sao\",\"inferred\":false}}," + price("MAX", TWO, 2 * M) + "}",
                Map.of("maxPrice", "2000000", "hotelName", "Bốn Sao"));
        accepted(HUE + "hai phòng, đúng rồi hai phòng" + CAP, draftWith(slot("rooms", "2", "hai phòng"), price("MAX", TWO, 2 * M)), Map.of("maxPrice", "2000000", "rooms", "2"));
        String other = "\"unsupported\":[{\"category\":\"AMENITY\",\"span\":\"hồ bơi cho hai người lớn\"}],";
        accepted(HUE + "có hồ bơi cho hai người lớn" + CAP, draft(price("MAX", TWO, 2 * M)).replace("\"slots\"", other + "\"slots\""), Map.of("maxPrice", "2000000"));
        accepted(HUE + "ba phòng, không phải hai phòng" + CAP, draftWith(slot("rooms", "3", "ba phòng"), "\"corrections\":[{\"span\":\"không phải hai phòng\"}]," + price("MAX", TWO, 2 * M)), Map.of("maxPrice", "2000000", "rooms", "3"));
    }
    @Test void questionsAndHotelChoicesAreCheckedToo() {
        for (String count : List.of("hai phòng", "2 phòng", "năm sao")) {
            assertThat(validate("{\"action\":\"CRITERIA\",\"intent\":\"CANCELLATION_POLICY\"}", "chính sách hủy thế nào, cho " + count).reason()).as(count).isEqualTo("UNREPORTED_NUMBER");
            assertThat(validate("{\"action\":\"RESET\",\"intent\":\"SEARCH\",\"resetSpan\":\"tìm lại từ đầu\"}", "tìm lại từ đầu, " + count).reason()).as(count).isEqualTo("UNREPORTED_NUMBER");
        }
    }

    /** Two to five criteria in any order, in words and in digits, with and without accents: the full draft is applied, a draft without one of them asks. */
    @Test void theFullDraftIsAppliedAndEveryDraftWithoutOneCriterionAsks() {
        record Part(String field, String words, String digits, String value, String json) {}
        var wrong = Collections.synchronizedList(new ArrayList<String>());
        var full = new java.util.concurrent.atomic.AtomicInteger(); var missing = new java.util.concurrent.atomic.AtomicInteger();
        IntStream.range(0, 2_000).parallel().forEach(i -> {
            var random = new Random(26_000 + i);
            var parts = new ArrayList<Part>(); int million = 1 + random.nextInt(9);
            var nouns = new ArrayList<>(List.of("price", "rooms", "adults", "children", "starRatings")); Collections.shuffle(nouns, random);
            for (String field : nouns.subList(0, 2 + random.nextInt(4))) {
                if (field.equals("price")) { parts.add(new Part("maxPrice", "tối đa " + words(million) + " triệu/đêm", "tối đa " + million + " triệu/đêm", "" + million * M, null)); continue; }
                int n = 1 + random.nextInt(field.equals("starRatings") ? 5 : field.equals("rooms") ? 8 : field.equals("adults") ? 12 : 6);
                String noun = Map.of("rooms", " phòng", "adults", " người lớn", "children", " trẻ em", "starRatings", " sao").get(field);
                parts.add(new Part(field, words(n) + noun, n + noun, field.equals("starRatings") ? "[" + n + "]" : "" + n, ""));
            }
            for (boolean spoken : new boolean[]{true, false}) for (boolean bare : new boolean[]{false, true}) {
                String sentence = HUE.strip() + ", " + parts.stream().map(p -> spoken ? p.words() : p.digits()).collect(Collectors.joining(", "));
                for (int out = -1; out < parts.size(); out++) {
                    var slots = new StringBuilder(); String price = ""; var expected = new TreeMap<String, String>();
                    for (int k = 0; k < parts.size(); k++) { if (k == out) continue; var p = parts.get(k); String span = spoken ? p.words() : p.digits();
                        if (p.json() == null) price = price("MAX", span, Long.parseLong(p.value())); else slots.append(slot(p.field(), p.value(), span)); expected.put(p.field(), p.value()); }
                    if (expected.containsKey("children") && !expected.containsKey("adults") && out < 0) { continue; } // children need adults: refused by the criteria rules
                    String d = draftWith(slots.toString(), price), got = result(bare ? ascii(sentence) : sentence, bare ? plain(d) : d);
                    boolean oneRoom = out >= 0 && parts.get(out).words().equals("một phòng") && spoken; // the only difference between words and digits
                    if (oneRoom) { if (!got.equals(expected.toString()) && !expected.containsKey("children")) wrong.add(sentence + " without one room -> " + got); continue; }
                    if (out < 0) { full.incrementAndGet(); if (!got.equals(expected.toString())) { var again = validate(bare ? plain(d) : d, bare ? ascii(sentence) : sentence); if (again.kind() != ExtractionValidator.Kind.INVALID_CRITERIA) wrong.add(sentence + " full -> " + got + " " + again.reason()); } }
                    else { missing.incrementAndGet(); if (!got.equals("ASK")) wrong.add(sentence + " without " + parts.get(out).field() + " -> " + got); }
                }
            }
        });
        assertThat(wrong.stream().limit(30).toList()).as(wrong.size() + " wrong of " + full + " full, " + missing + " missing").isEmpty();
        assertThat(full.get()).isGreaterThan(4_500); assertThat(missing.get()).isGreaterThan(20_000);
    }
}
