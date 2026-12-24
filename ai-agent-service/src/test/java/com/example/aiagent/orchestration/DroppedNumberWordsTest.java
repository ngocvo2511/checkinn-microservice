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
 *   <li>L: a span cut inside a number ("một triệu" of "một triệu hai trăm nghìn", "hai phòng" of "mười hai phòng") was applied;</li>
 *   <li>M: "hai, ba phòng" and "2,5 phòng" were read as their last number;</li>
 *   <li>O: "từ một triệu đến hai triệu" with only the minimum reported was applied without the maximum.</li>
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

    // ------------------------------------------------------------------ L
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"tối đa một triệu hai trăm nghìn/đêm|tối đa một triệu|1000000|1200000", "tối đa một triệu hai trăm ngàn/đêm|tối đa một triệu|1000000|1200000", "tối đa một triệu hai trăm nghìn/đêm|tối đa một triệu hai|1000000|1200000",
            "tối đa hai triệu năm trăm nghìn/đêm|tối đa hai triệu|2000000|2500000", "tối đa 1 triệu rưỡi/đêm|tối đa 1 triệu|1000000|1500000", "tối đa một triệu rưỡi/đêm|tối đa một triệu|1000000|1500000", "tối đa 1 triệu 200 nghìn/đêm|tối đa 1 triệu|1000000|1200000"})
    void anAmountCutByTheModelIsAsked(String text, String cut, long part, long whole) {
        asks("cut", HUE + text, draft(price("MAX", cut, part)));
        refused(ascii(HUE + text), plain(draft(price("MAX", cut, part))));
        refused(HUE + text, draft(price("MAX", cut, whole)));
        String full = text.substring(0, text.indexOf('/'));
        accepted(HUE + text, draft(price("MAX", full, whole)), Map.of("maxPrice", "" + whole));
        accepted(ascii(HUE + text), plain(draft(price("MAX", full, whole))), Map.of("maxPrice", "" + whole));
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"mười hai phòng|hai phòng|rooms|2", "hai mươi phòng|mươi phòng|rooms|10", "mười hai người lớn|hai người lớn|adults|2", "mười hai trẻ em, hai người lớn|hai trẻ em|children|2", "mười hai bé, hai người lớn|hai bé|children|2",
            "mười bốn sao|bốn sao|starRatings|[4]"})
    void aCountCutByTheModelIsAsked(String text, String cut, String field, String value) {
        String adults = text.contains(", hai người lớn") ? slot("adults", "2", "hai người lớn") : "";
        refused(HUE + text, draftWith(slot(field, value, cut) + adults, ""));
        refused(ascii(HUE + text), plain(draftWith(slot(field, value, cut) + adults, "")));
        refused(HUE + "mười bốn sao trở lên", draft("\"starsAtLeast\":{\"value\":4,\"span\":\"bốn sao trở lên\"}"));
    }
    @Test void aRelativeChangeCutByTheModelIsAsked() {
        var base = SearchCriteriaState.empty().update(OrchestrationTest.patch("{\"cityName\":\"Huế\",\"maxPrice\":3000000,\"adults\":2,\"rooms\":1}", SearchCriteriaState.Origin.USER_CONFIRMED), CLOCK);
        record Case(String sentence, String field, String amount, String span, boolean applied) {}
        for (var c : List.of(new Case("tăng thêm một triệu rưỡi", "maxPrice", "\"amountVnd\":1000000", "tăng thêm một triệu", false), new Case("tăng thêm một triệu rưỡi", "maxPrice", "\"amountVnd\":1500000", "tăng thêm một triệu rưỡi", true),
                new Case("tăng thêm một triệu hai trăm nghìn", "maxPrice", "\"amountVnd\":1000000", "tăng thêm một triệu", false), new Case("tăng thêm một, hai triệu", "maxPrice", "\"amountVnd\":2000000", "tăng thêm một, hai triệu", false),
                new Case("thêm mười hai phòng nữa", "rooms", "\"amount\":2", "hai phòng nữa", false), new Case("thêm hai phòng nữa", "rooms", "\"amount\":2", "thêm hai phòng nữa", true),
                new Case("thêm hai hoặc ba phòng", "rooms", "\"amount\":3", "thêm hai hoặc ba phòng", false))) {
            var outcome = ExtractionValidator.validate(HybridExtraction.parseV4("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"ADD\",\"field\":\"" + c.field() + "\"," + c.amount() + ",\"span\":\"" + c.span() + "\"}]}"), c.sentence(), base, CLOCK);
            assertThat(outcome.kind()).as(c + " " + outcome.reason()).isEqualTo(c.applied() ? ExtractionValidator.Kind.ACCEPTED : ExtractionValidator.Kind.REJECTED);
        }
    }
    /** Every place a model can cut an amount at a word: only the whole amount is applied. */
    @Test void onlyAWholeAmountIsApplied() {
        var texts = new LinkedHashMap<String, Long>();
        for (int x = 1; x <= 21; x++) for (boolean spoken : new boolean[]{true, false}) {
            String millions = (spoken ? words(x) : "" + x) + " triệu"; texts.put(millions, x * M); texts.put(millions + " rưỡi", x * M + 500_000);
            for (int y : new int[]{5, 15, 50, 99, 105, 200, 250, 500, 999}) for (String unit : List.of(" nghìn", " ngàn")) texts.put(millions + " " + (spoken ? words(y) : "" + y) + unit, x * M + y * 1_000L);
        }
        for (int y = 100; y < 1_000; y += 45) texts.put(words(y) + " nghìn", y * 1_000L);
        var whole = new java.util.concurrent.atomic.AtomicInteger();
        var wrong = Collections.synchronizedList(new ArrayList<String>());
        texts.entrySet().parallelStream().forEach(entry -> { String text = entry.getKey(); long amount = entry.getValue(); for (String word : List.of("tối đa ", "từ ")) for (boolean bare : new boolean[]{false, true}) {
            if (bare && text.contains("trăm tám")) continue; // "tam muoi nghin" may be "tầm mười nghìn" without accents: asked, as before
            String kind = word.equals("từ ") ? "MIN" : "MAX", sentence = HUE + word + text + "/đêm"; var tokens = (word + text).split(" ");
            for (int from = 0; from < tokens.length; from++) for (int to = from + 1; to <= tokens.length; to++) {
                String span = String.join(" ", Arrays.copyOfRange(tokens, from, to)); int lead = word.split(" ").length;
                var read = new TreeSet<Long>(List.of(amount));
                try { var own = PriceExpressions.money(ascii(span)); if (own != null) read.add(own.longValue()); } catch (RuntimeException notAnAmount) { /* nothing to read */ }
                for (long value : read) {
                    if (value <= 0) continue;
                    String d = draft(price(kind, span, value)), got = result(bare ? ascii(sentence) : sentence, bare ? plain(d).replace("\"min\"", "\"MIN\"") : d);
                    boolean full = (from == 0 || from == lead) && to == tokens.length && value == amount;
                    if (full) whole.incrementAndGet();
                    if (!got.equals(full ? "{" + kind.toLowerCase(Locale.ROOT) + "Price=" + amount + "}" : "ASK")) wrong.add(sentence + " [" + span + "] " + value + " -> " + got);
                }
            }
        } });
        assertThat(wrong.stream().limit(30).toList()).as(wrong.size() + " wrong, " + whole + " whole").isEmpty();
        assertThat(whole.get()).isGreaterThan(4_000);
    }
    /** The same for counts 1–99 in words. */
    @Test void onlyAWholeCountIsApplied() {
        var wrong = new ArrayList<String>(); int whole = 0;
        for (var noun : Map.of("phòng", "rooms", "người lớn", "adults", "trẻ em", "children").entrySet()) for (int n = 1; n <= 99; n++) for (boolean bare : new boolean[]{false, true}) {
            String text = words(n) + " " + noun.getKey(), adults = noun.getValue().equals("children") ? ", 2 người lớn" : ""; var tokens = text.split(" "); int number = words(n).split(" ").length;
            for (int from = 0; from < number; from++) {
                String span = String.join(" ", Arrays.copyOfRange(tokens, from, tokens.length));
                for (int value : new TreeSet<>(List.of(n, n % 10, 10, n % 10 + 10))) {
                    if (value < 1) continue;
                    String d = draftWith(slot(noun.getValue(), "" + value, span) + (adults.isEmpty() ? "" : slot("adults", "2", "2 người lớn")), "");
                    String got; try { var o = validate(bare ? plain(d) : d, bare ? ascii(HUE + text + adults) : HUE + text + adults); got = o.kind() == ExtractionValidator.Kind.REJECTED ? "ASK" : o.kind() == ExtractionValidator.Kind.INVALID_CRITERIA ? "LIMIT" : values(o.patch()).get(noun.getValue()); } catch (IllegalArgumentException e) { got = n > 20 && value == n && from == 0 ? "LIMIT" : "ASK"; } // the schema bounds counts too
                    boolean full = from == 0 && value == n; if (full) whole++;
                    if (full ? !got.equals("" + n) && !got.equals("LIMIT") : !got.equals("ASK")) wrong.add(text + " [" + span + "] " + value + " -> " + got);
                }
            }
        }
        assertThat(wrong.stream().limit(30).toList()).as(wrong.size() + " wrong").isEmpty();
        assertThat(whole).isEqualTo(3 * 99 * 2);
    }

    // ------------------------------------------------------------------ M
    @Test void oneOfTwoNumbersIsAsked() {
        for (String link : List.of(", ", ",", " hoặc ", " hay ", ", hoặc ")) for (int a = 1; a < 9; a++) for (boolean spoken : new boolean[]{true, false}) for (boolean bare : new boolean[]{false, true}) {
            String two = (spoken ? words(a) : "" + a) + link + (spoken ? words(a + 1) : "" + (a + 1));
            if (bare && spoken && a >= 5 && !link.contains("hoặc")) continue; // "hue nam, sau phong" may be "nam" (south), as in "mien nam, hai phong"
            for (int value : new int[]{a, a + 1}) {
                for (String unit : List.of(" phòng", " người lớn", " sao")) {
                    String field = unit.equals(" phòng") ? "rooms" : unit.equals(" sao") ? "starRatings" : "adults", v = unit.equals(" sao") ? "[" + value + "]" : "" + value;
                    if (unit.equals(" sao") && value > 5) continue;
                    for (String span : List.of(two + unit, (spoken ? words(a + 1) : "" + (a + 1)) + unit)) { String d = draftWith(slot(field, v, span), "");
                        assertThat(result(bare ? ascii(HUE + two + unit) : HUE + two + unit, bare ? plain(d) : d)).as(two + unit + " [" + span + "] " + value).isEqualTo("ASK"); }
                }
                if (link.equals(",") && !spoken) continue; // "2,3 triệu" is 2.300.000
                String d = draft(price("MAX", "tối đa " + two + " triệu", value * M)), sentence = HUE + "tối đa " + two + " triệu/đêm";
                assertThat(result(bare ? ascii(sentence) : sentence, bare ? plain(d) : d)).as(two + " triệu " + value).isEqualTo("ASK");
            }
        }
        asks("m1", HUE + "tối đa hai, ba triệu/đêm", draft(price("MAX", "tối đa hai, ba triệu", 3 * M)));
        asks("m2", HUE + "hai, ba phòng", draftWith(slot("rooms", "3", "ba phòng"), ""));
        refused(HUE + "2,5 phòng", draftWith(slot("rooms", "5", "2,5 phòng"), ""));
        refused(HUE + "2.5 phòng", draftWith(slot("rooms", "5", "2.5 phòng"), ""));
        refused(HUE + "4,5 sao", draftWith(slot("starRatings", "[5]", "4,5 sao"), ""));
    }
    @Test void aNumberWithItsOwnNounIsNotAChoice() {
        String rooms = slot("rooms", "3", "ba phòng");
        accepted(HUE + "mỗi đêm tối đa 2 triệu, ba phòng", draftWith(rooms, price("MAX", "tối đa 2 triệu", 2 * M)), Map.of("maxPrice", "2000000", "rooms", "3"));
        accepted(HUE + "mỗi đêm tối đa hai triệu, ba phòng", draftWith(rooms, price("MAX", "tối đa hai triệu", 2 * M)), Map.of("maxPrice", "2000000", "rooms", "3"));
        accepted(HUE + "mỗi đêm tối đa một triệu hai, ba phòng", draftWith(rooms, price("MAX", "tối đa một triệu hai", 1_200_000)), Map.of("maxPrice", "1200000", "rooms", "3"));
        accepted(HUE + "mỗi đêm tối đa 1 triệu 5, ba phòng", draftWith(rooms, price("MAX", "tối đa 1 triệu 5", 1_500_000)), Map.of("maxPrice", "1500000", "rooms", "3"));
        accepted(HUE + "hai phòng, ba người lớn", draftWith(slot("rooms", "2", "hai phòng") + slot("adults", "3", "ba người lớn"), ""), Map.of("adults", "3", "rooms", "2"));
        accepted(HUE + "4 sao hoặc 5 sao", draftWith(slot("starRatings", "[4,5]", "4 sao hoặc 5 sao"), ""), Map.of("starRatings", "[4,5]"));
        accepted(HUE + "ngày 5/12, ba phòng", draftWith(rooms, stay("ngày 5/12", "2026-12-05", null)), Map.of("checkIn", "2026-12-05", "rooms", "3"));
        accepted(HUE + "ngày 5/12,3 phòng", draftWith(slot("rooms", "3", "3 phòng"), stay("ngày 5/12", "2026-12-05", null)), Map.of("checkIn", "2026-12-05", "rooms", "3"));
        for (String place : List.of("quận hai", "tầng hai", "về sau", "miền nam")) {
            accepted(HUE + place + ", ba phòng", draftWith(rooms, ""), Map.of("rooms", "3"));
            accepted(ascii(HUE + place + ", ba phòng"), plain(draftWith(rooms, "")), Map.of("rooms", "3"));
        }
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"từ một triệu đến hai triệu|1000000|2000000", "1-2 triệu|1000000|2000000", "từ hai triệu tới ba triệu rưỡi|2000000|3500000", "từ hai triệu đến hai triệu rưỡi|2000000|2500000"})
    void aRangeIsNotAChoice(String text, long min, long max) {
        for (String span : List.of(text, text + "/đêm")) accepted(HUE + text + "/đêm", draft(price("RANGE", span, min, max)), Map.of("minPrice", "" + min, "maxPrice", "" + max));
    }
    @Test void anotherCountRightAfterTheAmountIsNotItsTail() {
        for (String head : List.of("một triệu", "1 triệu")) for (String[] c : new String[][]{{"hai phòng", "rooms"}, {"hai người lớn", "adults"}}) accepted(HUE + "mỗi đêm tối đa " + head + " " + c[0],
                draftWith(slot(c[1], "2", c[0]), price("MAX", "tối đa " + head, M)), Map.of("maxPrice", "1000000", c[1], "2"));
        accepted(HUE + "tối đa một triệu rưỡi/đêm, ba phòng", draftWith(slot("rooms", "3", "ba phòng"), price("MAX", "tối đa một triệu rưỡi", 1_500_000)), Map.of("maxPrice", "1500000", "rooms", "3"));
        accepted(HUE + "một triệu rưỡi trở xuống/đêm", draft(price("MAX", "một triệu rưỡi trở xuống", 1_500_000)), Map.of("maxPrice", "1500000"));
    }

    // ------------------------------------------------------------------ O
    @ParameterizedTest @CsvSource(delimiter = '|', value = {"từ một triệu đến hai triệu/đêm|MIN|từ một triệu|1000000", "tối thiểu một triệu, tối đa hai triệu/đêm|MAX|tối đa hai triệu|2000000", "tối thiểu một triệu, tối đa hai triệu/đêm|MIN|tối thiểu một triệu|1000000",
            "tối đa hai triệu, tối thiểu tám trăm nghìn/đêm|MAX|tối đa hai triệu|2000000", "tối thiểu một triệu hai trăm ngàn, tối đa 2 triệu/đêm|MAX|tối đa 2 triệu|2000000", "tối thiểu 1 triệu, tối đa một triệu rưỡi/đêm|MIN|tối thiểu 1 triệu|1000000",
            "từ một triệu đến một triệu tư/đêm|MIN|từ một triệu|1000000"})
    void anAmountInWordsLeftOutIsAsked(String text, String kind, String span, long amount) {
        String draft = draft(price(kind, span, amount));
        assertThat(validate(draft, HUE + text).reason()).isEqualTo("UNREPORTED_NUMBER");
        assertThat(validate(plain(draft).replace("\"min\"", "\"MIN\""), ascii(HUE + text)).reason()).isEqualTo("UNREPORTED_NUMBER");
        asks("o", HUE + text, draft);
    }
    @Test void anAmountInAnyReportedSpanIsNotLeftOut() {
        accepted(HUE + "tối đa hai triệu/đêm, đúng rồi tối đa hai triệu", draft(price("MAX", "tối đa hai triệu", 2 * M)), Map.of("maxPrice", "2000000"));
        accepted(HUE + "không phải một triệu, tối đa hai triệu/đêm", draft("\"corrections\":[{\"span\":\"không phải một triệu\"}]," + price("MAX", "tối đa hai triệu", 2 * M)), Map.of("maxPrice", "2000000"));
        refused(HUE + "không phải một triệu, tối đa hai triệu/đêm", draft(price("MAX", "tối đa hai triệu", 2 * M)));
        for (String amount : List.of("một triệu", "1 triệu")) {
            String pool = "\"unsupported\":[{\"category\":\"AMENITY\",\"span\":\"hồ bơi giá " + amount + "\"}],", text = HUE + "tối đa hai triệu/đêm, có hồ bơi giá " + amount;
            accepted(text, draft(price("MAX", "tối đa hai triệu", 2 * M)).replace("\"slots\"", pool + "\"slots\""), Map.of("maxPrice", "2000000"));
            refused(text, draft(price("MAX", "tối đa hai triệu", 2 * M)).replace("\"slots\"", pool.replace(" giá " + amount, "") + "\"slots\""));
        }
        for (String unit : List.of("một phòng một đêm", "một phòng/đêm")) for (String head : List.of("hai triệu", "800 nghìn", "tám trăm nghìn"))
            accepted(HUE + "tối đa " + head + " " + unit, draft(price("MAX", "tối đa " + head, head.contains("triệu") ? 2 * M : 800_000)), Map.of("maxPrice", head.contains("triệu") ? "2000000" : "800000"));
    }
    /** No number stands before the unit, so nothing certain was left out. */
    @ParameterizedTest @ValueSource(strings = {"vài triệu", "mấy triệu", "tiền triệu"})
    void aVagueAmountIsNotANumber(String vague) {
        accepted(HUE + "hai phòng, có " + vague + " trong túi", draftWith(slot("rooms", "2", "hai phòng"), ""), Map.of("rooms", "2"));
    }
    @Test void unaccentedDirectionWordsAreNotAnAmount() {
        accepted("khach san o hue tam 2 trieu/dem", plain(draft(price("APPROXIMATE", "tam 2 trieu", 2 * M))).replace("approximate", "APPROXIMATE"), Map.of("minPrice", "1600000", "maxPrice", "2400000"));
        accepted("khach san o hue tu mot trieu/dem", plain(draft(price("MIN", "tu mot trieu", M))).replace("\"min\"", "\"MIN\""), Map.of("minPrice", "1000000"));
    }
    @Test void aQuestionOrResetWithAnAmountIsAsInDigits() {
        for (String amount : List.of("năm trăm nghìn", "500 nghìn")) {
            assertThat(validate("{\"action\":\"CRITERIA\",\"intent\":\"CANCELLATION_POLICY\"}", "đặt cọc " + amount + " được không").reason()).as(amount).isEqualTo("UNREPORTED_NUMBER");
            assertThat(validate("{\"action\":\"RESET\",\"intent\":\"SEARCH\",\"resetSpan\":\"tìm lại từ đầu\"}", "tìm lại từ đầu, " + amount).reason()).as(amount).isEqualTo("UNREPORTED_NUMBER");
        }
    }
    /** Two prices A < B in words, digits or one of each: both are applied, a draft with only one of them asks. */
    @Test void twoPricesAreBothReportedOrAsked() {
        record Amount(String words, String digits, long value) {}
        var amounts = new ArrayList<Amount>();
        for (int y = 100; y < 1_000; y += 50) amounts.add(new Amount(words(y) + " nghìn", y + " nghìn", y * 1_000L));
        for (int x = 1; x <= 20; x++) {
            amounts.add(new Amount(words(x) + " triệu", x + " triệu", x * M)); amounts.add(new Amount(words(x) + " triệu rưỡi", x + " triệu rưỡi", x * M + 500_000));
            amounts.add(new Amount(words(x) + " triệu hai trăm nghìn", x + " triệu 200 nghìn", x * M + 200_000)); amounts.add(new Amount(words(x) + " triệu tư", x + " triệu 4", x * M + 400_000));
        }
        amounts.sort(Comparator.comparingLong(Amount::value));
        var wrong = Collections.synchronizedList(new ArrayList<String>()); var missing = new java.util.concurrent.atomic.AtomicInteger();
        IntStream.range(0, 1_500).parallel().forEach(i -> {
            var random = new Random(27_000 + i); int low = random.nextInt(amounts.size() - 1), high = low + 1 + random.nextInt(amounts.size() - low - 1);
            var a = amounts.get(low); var b = amounts.get(high); int mix = random.nextInt(3); boolean bare = random.nextBoolean();
            String min = mix == 1 ? a.digits() : a.words(), max = mix == 2 ? b.digits() : b.words();
            for (int form = 0; form < 4; form++) {
                String from = (form < 2 ? "từ " : "tối thiểu ") + min, to = form == 0 ? "đến " + max : form == 1 ? "tới " + max : "tối đa " + max;
                String sentence = HUE + (form < 2 ? from + " " + to : form == 2 ? from + ", " + to : to + ", " + from) + "/đêm";
                if (form < 2) {
                    String d = draft(price("RANGE", from + " " + to, a.value(), b.value()));
                    if (!bare && !result(sentence, d).equals("{maxPrice=" + b.value() + ", minPrice=" + a.value() + "}")) wrong.add(sentence + " full -> " + result(sentence, d));
                }
                for (String[] one : new String[][]{{"MIN", from, "" + a.value()}, {"MAX", to, "" + b.value()}, {"MIN", min, "" + a.value()}, {"MAX", max, "" + b.value()}}) {
                    String d = draft(price(one[0], one[1], Long.parseLong(one[2]))); missing.incrementAndGet();
                    String got = result(bare ? ascii(sentence) : sentence, bare ? plain(d).replace("\"min\"", "\"MIN\"") : d);
                    if (!got.equals("ASK")) wrong.add((bare ? ascii(sentence) : sentence) + " [" + one[1] + "] -> " + got);
                }
            }
        });
        assertThat(wrong.stream().limit(30).toList()).as(wrong.size() + " wrong of " + missing).isEmpty();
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
