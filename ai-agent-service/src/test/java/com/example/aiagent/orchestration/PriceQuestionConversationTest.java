package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.CatalogCities;
import com.example.aiagent.nlu.PriceQuestion;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/** What a conversation still holds after the agent asked whether a price is per night; the drafts are answers Gemini gave. */
class PriceQuestionConversationTest {
    private static final String OWNER = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String TRIP = "Tìm khách sạn ở Hà Nội từ 10/02/2027 đến 12/02/2027 cho 2 người lớn 1 phòng, ";
    private static final Map<String, String> HANOI = Map.of("cityName", "Hà Nội", "checkIn", "2027-02-10", "checkOut", "2027-02-12", "adults", "2", "rooms", "1");
    private static final String GROUP = "\"adults\":{\"value\":2,\"span\":\"2 người lớn\",\"inferred\":false},\"rooms\":{\"value\":1,\"span\":\"1 phòng\",\"inferred\":false}";
    private static final String NOTHING = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\"}";
    private static final String TOTAL = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"unsupported\":[{\"span\":\"tổng cả chuyến\",\"category\":\"OTHER\"}]}";
    private static final String TAKEN_BACK = "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"REMOVE\",\"field\":\"price\",\"span\":\"bỏ giá đi\"}]}";

    private final OrchestrationTest f = new OrchestrationTest();
    private final ArrayDeque<String> drafts = new ArrayDeque<>();
    private PublicAgentApplication app;
    private String id;
    private long revision;

    @BeforeEach void start() throws Exception { f.start(); f.clock.now.set(Instant.parse("2027-01-02T03:00:00Z")); }
    @AfterEach void close() throws Exception { f.close(); }

    private static String hanoi(String kind, String price) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Hà Nội\",\"span\":\"Hà Nội\",\"inferred\":false}," + GROUP + "},"
                + "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"từ 10/02/2027 đến 12/02/2027\",\"checkIn\":\"2027-02-10\",\"checkOut\":\"2027-02-12\"},"
                + "\"price\":{\"kind\":\"" + kind + "\",\"span\":\"" + price + "\",\"amounts\":[350000]}}";
    }
    /** Each answer is used once; a turn without one is a turn whose model call failed. */
    private void open(AgentProperties.Nlu nlu, String... answers) {
        drafts.addAll(List.of(answers));
        var properties = limits().withNlu(nlu);
        var agent = new AgentOrchestrator(properties, (request, control) -> {
            if (nlu == AgentProperties.Nlu.DETERMINISTIC) throw new AssertionError("DETERMINISTIC calls no model");
            if (drafts.isEmpty()) throw new ProviderException(ProviderException.Category.UNAVAILABLE);
            return text(drafts.poll());
        }, f.registry, f.store, f.clock, f.meters, null, 4, true, true, null, false, true, () -> new CatalogCities(List.of("Hà Nội", "Đà Lạt", "Huế", "Hội An")));
        f.agents.add(agent);
        app = new PublicAgentApplication(properties, agent, f.store, f.clock);
        id = app.create(OWNER).conversationId();
        revision = 0;
    }
    private PublicAgentView.Conversation say(String sentence) {
        var view = app.message(OWNER, id, revision, sentence);
        revision = view.revision();
        return view;
    }
    private Map<String, String> held() {
        var held = new TreeMap<String, String>();
        f.store.findById(id).orElseThrow().criteria().slots().forEach((key, slot) -> held.put(key, key.endsWith("Price")
                ? slot.value().decimalValue().stripTrailingZeros().toPlainString() : slot.value().isTextual() ? slot.value().textValue() : slot.value().toString()));
        return held;
    }
    private static Map<String, String> and(Map<String, String> stated, String... more) {
        var all = new TreeMap<>(stated);
        for (int i = 0; i < more.length; i += 2) all.put(more[i], more[i + 1]);
        return all;
    }

    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "dưới 350k/đêm | 350000", "mỗi đêm | 350000", "một phòng mỗi đêm nhé | 350000", "đúng rồi | 350000", "Đúng rồi. | 350000", "350k một đêm | 350000",
            "350 nghìn/đêm | 350000", "tối đa 400k/đêm | 400000"})
    void theAnswerToThePriceQuestionCompletesTheFirstSentence(String answer, String price) {
        for (String model : new String[]{"HYBRID", "FAILED", "DETERMINISTIC"}) {
            drafts.clear();
            if (model.equals("HYBRID")) open(AgentProperties.Nlu.HYBRID, hanoi("MAX", "dưới 350 nghìn"));
            else open(model.equals("FAILED") ? AgentProperties.Nlu.HYBRID : AgentProperties.Nlu.DETERMINISTIC);
            var asked = say(TRIP + "dưới 350 nghìn");
            assertThat(asked.message()).as(model).isEqualTo("Bạn muốn dưới 350.000đ cho một phòng mỗi đêm? Nếu đúng, bạn gửi: dưới 350k/đêm."
                    + " Hiện chưa lọc theo tổng tiền cả chuyến đi." + PriceQuestion.KEPT);
            assertThat(held()).as(model).isEqualTo(HANOI);
            var answered = say(answer);
            assertThat(held()).as(model).isEqualTo(and(HANOI, "maxPrice", price));
            assertThat(answered.status()).as(model).isEqualTo("NEED_OCCUPANCY"); // only the children were never mentioned
            assertThat(f.store.findById(id).orElseThrow().recentMessages().get(2).text()).as("the history keeps what was typed").isEqualTo(answer);
        }
    }

    @Test void anApproximatePriceIsKeptForTheAnswerToo() {
        open(AgentProperties.Nlu.HYBRID, hanoi("APPROXIMATE", "tầm 350 nghìn"),
                "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"price\":{\"kind\":\"APPROXIMATE\",\"span\":\"tầm 350 nghìn mỗi đêm\",\"amounts\":[350000]}}");
        assertThat(say(TRIP + "tầm 350 nghìn").message()).startsWith("Ngân sách này tính cho một phòng mỗi đêm hay tổng chuyến đi?");
        assertThat(held()).isEqualTo(HANOI);
        assertThat(say("mỗi đêm").message()).contains("280.000–420.000đ/đêm");
        assertThat(held()).isEqualTo(and(HANOI, "minPrice", "280000", "maxPrice", "420000"));
    }

    @ParameterizedTest @ValueSource(strings = {"tầm 350 nghìn", "ngân sách 350 nghìn", "giá 350 nghìn"})
    void aPriceWithoutDirectionKeepsTheRestWithoutAModelAnswer(String price) {
        for (var nlu : AgentProperties.Nlu.values()) {
            open(nlu);
            assertThat(say(TRIP + price).message()).startsWith("Ngân sách này tính cho một phòng mỗi đêm hay tổng chuyến đi?");
            assertThat(held()).isEqualTo(HANOI);
            say("tối đa 350k/đêm");
            assertThat(held()).isEqualTo(and(HANOI, "maxPrice", "350000"));
        }
    }

    /** The model left the guests out of this sentence in both measured runs; code reads them, as it does without a model. */
    @Test void aDraftThatLeavesSomethingOutIsReplacedByTheReadingOfTheGrammar() {
        open(AgentProperties.Nlu.HYBRID, "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false},"
                + "\"starRatings\":{\"value\":[4],\"span\":\"4 sao\",\"inferred\":false}},\"price\":{\"kind\":\"MAX\",\"span\":\"2 triệu\",\"amounts\":[2000000]}}");
        say("Khách sạn Huế 4 sao cho 2 người lớn 1 phòng, ngân sách 2 triệu");
        assertThat(held()).isEqualTo(Map.of("cityName", "Huế", "starRatings", "[4]", "adults", "2", "rooms", "1"));
        say("tối đa 2 triệu/đêm");
        assertThat(held()).containsEntry("cityName", "Huế").containsEntry("starRatings", "[4]").containsEntry("adults", "2").containsEntry("maxPrice", "2000000");
    }

    @Test void datesOnlyTheModelReadsAreKept() {
        open(AgentProperties.Nlu.HYBRID, "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Đà Lạt\",\"span\":\"Đà Lạt\",\"inferred\":false}," + GROUP + "},"
                + "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"10-12/2/2027\",\"checkIn\":\"2027-02-10\",\"checkOut\":\"2027-02-12\"},"
                + "\"price\":{\"kind\":\"MAX\",\"span\":\"giá dưới 1 triệu\",\"amounts\":[1000000]}}");
        say("Mình muốn đi Đà Lạt 10-12/2/2027, 2 người lớn, 1 phòng, giá dưới 1 triệu thôi");
        assertThat(held()).isEqualTo(and(HANOI, "cityName", "Đà Lạt"));
        say("1 triệu một đêm");
        assertThat(held()).isEqualTo(and(HANOI, "cityName", "Đà Lạt", "maxPrice", "1000000"));
    }

    @Test void aTripTotalIsRefusedInWordsAndThePriceCanStillBeAnswered() {
        for (var nlu : AgentProperties.Nlu.values()) {
            drafts.clear();
            if (nlu == AgentProperties.Nlu.HYBRID) open(nlu, hanoi("MAX", "dưới 350 nghìn"), TOTAL); else open(nlu);
            say(TRIP + "dưới 350 nghìn");
            assertThat(say("tổng cả chuyến").message()).startsWith(PriceQuestion.REMINDER);
            assertThat(held()).isEqualTo(HANOI);
            say("mỗi đêm");
            assertThat(held()).isEqualTo(and(HANOI, "maxPrice", "350000"));
        }
    }

    @Test void takingThePriceBackSearchesWithTheRest() {
        open(AgentProperties.Nlu.HYBRID, hanoi("MAX", "dưới 350 nghìn"), TAKEN_BACK);
        say(TRIP + "dưới 350 nghìn");
        var view = say("bỏ giá đi, cứ tìm bình thường");
        assertThat(view.status()).isEqualTo("NEED_OCCUPANCY");
        assertThat(view.message()).startsWith(AgentOrchestrator.UNFILTERED_PRICE_NOTE);
        assertThat(held()).isEqualTo(HANOI);
    }

    @Test void goingOnWithoutAnAnswerSaysThatThePriceIsNotUsed() {
        open(AgentProperties.Nlu.HYBRID, hanoi("MAX", "dưới 350 nghìn"));
        say(TRIP + "dưới 350 nghìn");
        assertThat(say("2 người lớn, không có trẻ em, 1 phòng").message()).startsWith(AgentOrchestrator.UNFILTERED_PRICE_NOTE);
        assertThat(held()).isEqualTo(and(HANOI, "children", "0"));
        assertThat(say("3 người lớn, không có trẻ em, 1 phòng").message()).doesNotContain(AgentOrchestrator.UNFILTERED_PRICE_NOTE);
    }

    @ParameterizedTest @ValueSource(strings = {"tổng chứ không phải mỗi đêm", "400k một đêm", "không phải 350k một đêm", "350k cả chuyến, mỗi đêm ít hơn"})
    void anUnclearAnswerNeverBecomesAPrice(String answer) {
        for (var nlu : AgentProperties.Nlu.values()) {
            drafts.clear();
            if (nlu == AgentProperties.Nlu.HYBRID) open(nlu, hanoi("MAX", "dưới 350 nghìn"), NOTHING); else open(nlu);
            say(TRIP + "dưới 350 nghìn");
            say(answer);
            assertThat(held()).isEqualTo(HANOI);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"mỗi đêm", "đúng rồi"})
    void withoutAPriceQuestionTheSameWordsMeanNothing(String words) {
        open(AgentProperties.Nlu.HYBRID, NOTHING);
        say("Tìm khách sạn ở Huế");
        say(words);
        assertThat(held()).isEqualTo(Map.of("cityName", "Huế"));
    }

    @Test void twoPricesOrAnUnknownWishKeepNothing() {
        for (String sentence : new String[]{TRIP + "dưới 350 nghìn, tối đa 500 nghìn", TRIP + "có hồ bơi, dưới 350 nghìn", TRIP + "tối đa 1 triệu tư"}) {
            open(AgentProperties.Nlu.DETERMINISTIC);
            say(sentence);
            assertThat(held()).as(sentence).isEmpty();
        }
    }
}
