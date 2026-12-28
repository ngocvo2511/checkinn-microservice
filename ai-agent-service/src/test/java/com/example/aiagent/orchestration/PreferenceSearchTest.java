package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.CatalogCities;
import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.tools.ToolRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/** Preference search from the sentence to the Gateway request and the answer, with a scripted model and a local backend. */
class PreferenceSearchTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String OWNER = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    static final String SECOND = "77777777-7777-4777-8777-777777777777", SECOND_ROOM = "88888888-8888-4888-8888-888888888888";
    static final String DESCRIPTION = "Mô tả bí mật: ban công nhìn ra hoàng hôn";
    final OrchestrationTest f = new OrchestrationTest();
    final List<AgentOrchestrator> agents = new ArrayList<>();
    final List<Map<String, String>> searches = new CopyOnWriteArrayList<>();
    final Deque<String> model = new ConcurrentLinkedDeque<>();
    HttpServer server; ToolRegistry registry;
    CatalogCities cities = CatalogCities.NONE;
    volatile String locations = "[]"; volatile String textSearchError; volatile boolean allDown;

    @BeforeEach void start() throws Exception {
        f.start();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var uri = exchange.getRequestURI(); String path = uri.getPath(), body; int status = 200;
            if (path.contains("offers/page")) {
                var query = query(uri); searches.add(query);
                boolean text = query.containsKey("q");
                if (allDown || text && textSearchError != null) {
                    status = 503; body = "{\"status\":503,\"code\":\"" + (textSearchError == null ? "DEPENDENCY_UNAVAILABLE" : textSearchError) + "\"}";
                } else body = page(text);
            } else if (path.contains("locations")) body = locations;
            else if (path.contains("accommodation-types")) body = "[{\"code\":\"HOTEL\",\"label\":\"Khách sạn\",\"active\":true}]";
            else if (path.contains("amenity-catalog")) body = "[{\"code\":\"POOL\",\"label\":\"Hồ bơi\",\"active\":true}]";
            else {
                var detail = (ObjectNode) f.fixtures.path("DETAIL").path("body").deepCopy();
                if (path.endsWith(SECOND)) detail.put("id", SECOND);
                body = detail.put("description", DESCRIPTION).toString();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        registry = new ToolRegistry(true, URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(1), Duration.ofSeconds(5), f.clock);
    }
    @AfterEach void close() throws Exception { agents.forEach(AgentOrchestrator::close); registry.close(); server.stop(0); f.close(); }

    static Map<String, String> query(URI uri) {
        return Arrays.stream(uri.getRawQuery().split("&")).map(p -> p.split("=", 2))
                .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8), (a, b) -> a + "," + b, TreeMap::new));
    }
    /** Two cards; a text search answers in the other order and carries the ranking fields. */
    String page(boolean text) {
        var page = (ObjectNode) f.fixtures.path("PAGE").path("body").deepCopy();
        var first = (ObjectNode) page.path("content").get(0);
        ((ObjectNode) first.path("hotel")).put("description", DESCRIPTION);
        for (String key : List.of("checkIn", "checkOut", "checkedAt", "availableRooms")) ((ObjectNode) first.path("offer")).putNull(key);
        var second = first.deepCopy();
        ((ObjectNode) second.path("hotel")).put("id", SECOND).put("name", "Khách sạn thứ hai");
        ((ObjectNode) second.path("offer")).put("roomTypeId", SECOND_ROOM);
        if (second.path("reviews").has("hotelId")) ((ObjectNode) second.path("reviews")).put("hotelId", SECOND);
        for (var room : second.path("hotel").path("roomTypes")) ((ObjectNode) room).put("id", SECOND_ROOM);
        var content = page.putArray("content");
        for (var row : text ? List.of(second, first) : List.of(first, second)) content.add(row);
        if (text) for (int i = 0; i < 2; i++)
            ((ObjectNode) content.get(i)).putObject("match").put("rank", i + 1).put("score", 0.9).putArray("sources").add("HOTEL");
        page.put("page", 0).put("size", 5).put("totalElements", 2).put("totalPages", 1).put("sort", text ? "RELEVANCE" : "DEFAULT");
        if (text) page.putObject("search").put("mode", "HYBRID").put("reranked", true).put("indexRevision", 1).put("modelVersion", "m");
        return page.toString();
    }
    PublicAgentApplication app(boolean enabled) {
        var props = limits().withNlu(AgentProperties.Nlu.HYBRID);
        var agent = new AgentOrchestrator(props, (request, control) -> {
            String next = model.poll(); if (next == null) throw new AssertionError("Unexpected model call");
            return text(next);
        }, registry, f.store, f.clock, f.meters, null, 4, true, true, null, false, enabled, () -> cities);
        agents.add(agent);
        return new PublicAgentApplication(props, agent, f.store, f.clock);
    }
    static String wishes(String intent, String slots, String... wishes) {
        var items = new StringJoiner(",", "[", "]");
        for (String w : wishes) items.add("{\"span\":\"" + w + "\",\"category\":\"AMENITY\"}");
        return "{\"action\":\"CRITERIA\",\"intent\":\"" + intent + "\",\"slots\":{" + slots + "},\"unsupported\":" + items + "}";
    }
    static String city(String name) { return "\"cityName\":{\"value\":\"" + name + "\",\"span\":\"" + name + "\",\"inferred\":false}"; }
    SearchCriteriaState criteria(String id) { return f.store.findById(id).orElseThrow().criteria(); }

    @Test void wishesWithoutADestinationListHotelsEverywhere() {
        var app = app(true); String id = app.create(OWNER).conversationId();
        model.add(wishes("SEARCH", "", "yên tĩnh", "gần biển"));
        var view = app.message(OWNER, id, 0, "chỗ nào yên tĩnh gần biển vậy");
        assertThat(view.status()).as(view.message()).isEqualTo("GROUNDED");
        assertThat(searches).singleElement().satisfies(q -> assertThat(q).containsEntry("q", "yên tĩnh, gần biển").doesNotContainKeys("sort", "cityName"));
        assertThat(view.results()).extracting(PublicAgentView.Card::hotelId).startsWith(SECOND);
        assertThat(view.missingCriteria()).doesNotContain("DESTINATION");
        assertThat(view.criteria().preferences()).containsExactly("yên tĩnh", "gần biển");
        assertThat(view.message()).contains("\"yên tĩnh\", \"gần biển\"").contains("chưa xác minh").contains("thành phố")
                .doesNotContain("hoàng hôn").doesNotContain(DESCRIPTION);
    }
    @Test void refiningKeepsWishesAndANewDestinationDropsThem() {
        var app = app(true); String id = app.create(OWNER).conversationId();
        model.add(wishes("SEARCH", city("Đà Nẵng"), "yên tĩnh"));
        var first = app.message(OWNER, id, 0, "chỗ nghỉ ở Đà Nẵng nào yên tĩnh vậy");
        assertThat(searches.getLast()).containsEntry("q", "yên tĩnh").containsEntry("cityName", "Đà Nẵng");
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"price\":{\"kind\":\"MAX\",\"span\":\"dưới 3 triệu\",\"amounts\":[3000000]}}");
        var cheaper = app.message(OWNER, id, first.revision(), "dưới 3 triệu mỗi đêm thôi");
        model.clear();
        assertThat(searches.getLast()).as(cheaper.message()).containsEntry("q", "yên tĩnh").containsEntry("maxPrice", "3000000");
        model.add(wishes("REFINE", "", "gần biển"));
        var more = app.message(OWNER, id, cheaper.revision(), "gần biển nữa nhé");
        assertThat(searches.getLast()).containsEntry("q", "yên tĩnh, gần biển");
        var hue = app.message(OWNER, id, more.revision(), "Tìm khách sạn ở Huế");
        assertThat(searches.getLast()).containsEntry("cityName", "Huế").doesNotContainKey("q");
        assertThat(hue.criteria().preferences()).isNull();
        assertThat(hue.message()).doesNotContain("yên tĩnh");
    }
    @Test void anotherCityDropsTheOldPriceAndSaysSoWhateverTheFlag() {
        for (boolean enabled : new boolean[] {true, false}) {
            var app = app(enabled); String id = app.create(OWNER).conversationId();
            var first = app.message(OWNER, id, 0, "Tìm khách sạn ở Đà Nẵng tối đa 3 triệu mỗi đêm");
            assertThat(searches.getLast()).as(first.message()).containsEntry("cityName", "Đà Nẵng").containsKey("maxPrice");
            assertThat(first.criteria().maxPrice()).isEqualByComparingTo("3000000");
            var hue = app.message(OWNER, id, first.revision(), "Tìm khách sạn ở Huế");
            assertThat(searches.getLast()).containsEntry("cityName", "Huế").doesNotContainKeys("minPrice", "maxPrice");
            assertThat(hue.criteria().maxPrice()).isNull();
            assertThat(hue.message()).contains("bỏ mức giá của lần tìm trước");
            var again = app.message(OWNER, id, hue.revision(), "Tìm khách sạn ở Đà Nẵng tối đa 2 triệu mỗi đêm");
            assertThat(searches.getLast()).containsEntry("cityName", "Đà Nẵng").containsKey("maxPrice");
            assertThat(again.criteria().maxPrice()).isEqualByComparingTo("2000000");
            assertThat(again.message()).doesNotContain("bỏ mức giá");
        }
    }
    @Test void aCatalogCityNeedsNoModelCall() {
        cities = new CatalogCities(List.of("Đà Nẵng", "Hội An", "Hải Phòng"));
        var app = app(true); String id = app.create(OWNER).conversationId();
        var first = app.message(OWNER, id, 0, "Tìm khách sạn ở Đà Nẵng tối đa 3 triệu mỗi đêm");
        var hoiAn = app.message(OWNER, id, first.revision(), "tìm khách sạn ở Hội An");
        assertThat(hoiAn.status()).as(hoiAn.message()).isEqualTo("GROUNDED");
        assertThat(searches.getLast()).containsEntry("cityName", "Hội An").doesNotContainKey("maxPrice");
        assertThat(hoiAn.message()).contains("bỏ mức giá của lần tìm trước").doesNotContain("zqcity");
        var bare = app.message(OWNER, id, hoiAn.revision(), "khách sạn Hải Phòng");
        assertThat(bare.status()).as("the same question as for a reviewed city").isEqualTo(
                app.message(OWNER, id, bare.revision(), "khách sạn Đà Nẵng").status()).isEqualTo("NEED_DATES");
        var haiPhong = app.message(OWNER, id, bare.revision() + 1, "tìm khách sạn Hải Phòng");
        assertThat(searches.getLast()).containsEntry("cityName", "Hải Phòng").doesNotContainKey("rooms");
        assertThat(haiPhong.criteria().cityName()).isEqualTo("Hải Phòng");
        model.add(wishes("SEARCH", city("Huế"), "yên tĩnh"));
        app.message(OWNER, id, haiPhong.revision(), "ở Huế chỗ nào yên tĩnh vậy");
        assertThat(searches.getLast()).containsEntry("cityName", "Huế").containsEntry("q", "yên tĩnh");
        assertThat(model).isEmpty();
    }
    @Test void aCityTheModelReadIsTakenFromTheCatalogNames() {
        cities = new CatalogCities(List.of("Hội An", "Cần Thơ"));
        var app = app(true); String id = app.create(OWNER).conversationId();
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + city("hoi an") + "}}");
        var view = app.message(OWNER, id, 0, "tìm khách sạn ở hoi an");
        assertThat(searches.getLast()).as(view.message()).containsEntry("cityName", "Hội An");
        assertThat(view.criteria().cityName()).isEqualTo("Hội An");
        model.add(wishes("SEARCH", city("Cần Thơ"), "yên tĩnh"));
        var wish = app.message(OWNER, id, view.revision(), "ở Cần Thơ chỗ nào yên tĩnh vậy");
        assertThat(searches.getLast()).as(wish.message()).containsEntry("cityName", "Cần Thơ").containsEntry("q", "yên tĩnh");
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + city("hoi an") + "},\"amenities\":[{\"span\":\"hồ bơi\"}]}");
        model.add("{\"choices\":[{\"kind\":\"AMENITY\",\"phrase\":\"hồ bơi\",\"code\":\"POOL\"}]}");
        var pool = app.message(OWNER, id, wish.revision(), "ở hoi an chỗ nào có hồ bơi vậy");
        assertThat(pool.message()).isNotEqualTo(AgentOrchestrator.CATALOG_DESTINATION_FIRST);
        assertThat(pool.criteria().cityName()).as(pool.message()).isEqualTo("Hội An");
    }
    @Test void onlyAnotherCityDropsThePrice() {
        var price = Map.of("cityName", place("Đà Nẵng"), "minPrice", amount(500_000), "maxPrice", amount(800_000),
                "referencePriceExclusive", new SearchCriteriaState.Slot(JSON.getNodeFactory().booleanNode(true), SearchCriteriaState.Origin.USER_PROVIDED));
        var before = SearchCriteriaState.empty().update(price, f.clock);
        assertThat(before.update(Map.of("cityName", place("Huế")), f.clock).slots()).containsOnlyKeys("cityName");
        assertThat(before.update(Map.of("cityName", place("da nang")), f.clock).slots()).containsKeys("minPrice", "maxPrice", "referencePriceExclusive");
        assertThat(before.update(Map.of("starRatings", new SearchCriteriaState.Slot(JSON.createArrayNode().add(4), SearchCriteriaState.Origin.USER_PROVIDED)), f.clock)
                .slots()).containsKeys("minPrice", "maxPrice", "referencePriceExclusive");
        var raised = before.update(Map.of("cityName", place("Huế"), "minPrice", amount(1_000_000)), f.clock);
        assertThat(raised.slots()).containsOnlyKeys("cityName", "minPrice");
        var firstCity = SearchCriteriaState.empty().update(Map.of("maxPrice", amount(800_000)), f.clock).update(Map.of("cityName", place("Huế")), f.clock);
        assertThat(firstCity.slots()).containsOnlyKeys("cityName", "maxPrice");
        var named = before.update(Map.of("hotelName", place("Pilgrimage")), f.clock);
        assertThat(named.slots()).containsKeys("minPrice", "maxPrice");
    }
    static SearchCriteriaState.Slot place(String value) { return new SearchCriteriaState.Slot(TextNode.valueOf(value), SearchCriteriaState.Origin.USER_PROVIDED); }
    static SearchCriteriaState.Slot amount(long value) { return new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(value), SearchCriteriaState.Origin.USER_PROVIDED); }
    @Test void aFacilityOutsideTheCatalogueBecomesAWishAndAKnownOneStaysAFilter() {
        var app = app(true); String id = app.create(OWNER).conversationId();
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + city("Huế") + "},\"amenities\":[{\"span\":\"hồ bơi\"},{\"span\":\"bàn làm việc\"}]}");
        model.add("{\"choices\":[{\"kind\":\"AMENITY\",\"phrase\":\"bàn làm việc\",\"code\":null}]}");
        var view = app.message(OWNER, id, 0, "ở Huế chỗ nào có hồ bơi với bàn làm việc vậy");
        assertThat(view.status()).as(view.message()).isEqualTo("GROUNDED");
        assertThat(searches.getLast()).containsEntry("q", "bàn làm việc").containsEntry("amenityCodes", "POOL");
    }
    static final String PETS = "tìm khách sạn ở Đà Lạt cho mang theo thú cưng";
    static String other(String slots, String span) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + slots + "},\"unsupported\":[{\"span\":\"" + span + "\",\"category\":\"OTHER\"}]}";
    }
    @Test void aHotelAttributeTheModelTookForTheTripPurposeStillOrdersTheSearch() {
        for (String category : List.of("OTHER", "AMENITY")) {
            var app = app(true); String id = app.create(OWNER).conversationId();
            model.add(other(city("Đà Lạt"), "cho mang theo thú cưng").replace("OTHER", category));
            var view = app.message(OWNER, id, 0, PETS);
            assertThat(searches.getLast()).as(view.message()).containsEntry("cityName", "Đà Lạt").containsEntry("q", "cho mang theo thú cưng");
            assertThat(view.message()).contains("\"cho mang theo thú cưng\"");
        }
    }
    @Test void aHotelAttributeTheModelLeavesOutOrdersTheSearchOrIsAsked() {
        String leftOut = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + city("Đà Lạt") + "}}";
        for (String sentence : List.of(PETS, "tìm khách sạn ở Đà Lạt cho dẫn chó mèo theo")) {
            var app = app(true); String id = app.create(OWNER).conversationId();
            model.add(leftOut);
            var view = app.message(OWNER, id, 0, sentence);
            String attribute = sentence.equals(PETS) ? "thú cưng" : "chó mèo";
            assertThat(searches.getLast()).as(view.message()).containsEntry("cityName", "Đà Lạt").containsEntry("q", attribute);
            assertThat(view.message()).contains("\"" + attribute + "\"");
        }
        searches.clear();
        var off = app(false); String id = off.create(OWNER).conversationId();
        model.add(leftOut);
        assertThat(off.message(OWNER, id, 0, PETS).status()).isEqualTo("NLU_CLARIFICATION");
        assertThat(searches).isEmpty();
    }
    @Test void aRefusedOrLookAlikeAttributeIsNoWish() {
        for (String sentence : List.of("tìm khách sạn ở Đà Lạt, mình không mang theo thú cưng", "tìm khách sạn ở Đà Lạt mùa thu cũng được")) {
            var app = app(true); String id = app.create(OWNER).conversationId();
            model.add(other(city("Đà Lạt"), sentence.contains("mùa") ? "mùa thu cũng được" : "không mang theo thú cưng"));
            var view = app.message(OWNER, id, 0, sentence);
            assertThat(searches.getLast()).as(view.message()).containsEntry("cityName", "Đà Lạt").doesNotContainKey("q");
        }
    }
    @Test void anUnavailableTextSearchFallsBackInTheSameRoundAfterACatalogueRead() {
        for (String code : List.of("SEARCH_NOT_READY", "SEARCH_BUSY")) {
            textSearchError = code; searches.clear();
            var app = app(true); String id = app.create(OWNER).conversationId();
            model.add("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + city("Huế") + "},\"amenities\":[{\"span\":\"hồ bơi\"}],"
                    + "\"unsupported\":[{\"span\":\"yên tĩnh\",\"category\":\"AMENITY\"}]}");
            var view = app.message(OWNER, id, 0, "ở Huế chỗ nào có hồ bơi mà yên tĩnh vậy");
            assertThat(view.status()).as(view.message()).isEqualTo("GROUNDED");
            assertThat(view.outcome()).isEqualTo("ANSWER");
            assertThat(searches).hasSize(2);
            assertThat(searches.getLast()).doesNotContainKey("q").containsEntry("cityName", "Huế").containsEntry("sort", "DEFAULT");
            assertThat(view.message()).contains("chưa xếp được theo mong muốn \"yên tĩnh\"").doesNotContain("xếp theo mức phù hợp");
        }
    }
    @Test void withoutADestinationAnUnavailableTextSearchAsksForOneAndKeepsTheWish() {
        textSearchError = "SEARCH_NOT_READY";
        var app = app(true); String id = app.create(OWNER).conversationId();
        model.add(wishes("SEARCH", "", "yên tĩnh"));
        var view = app.message(OWNER, id, 0, "chỗ nào yên tĩnh vậy");
        assertThat(view.status()).isEqualTo("NEED_DESTINATION");
        assertThat(view.outcome()).isEqualTo("CLARIFICATION");
        assertThat(view.message()).contains("\"yên tĩnh\"").contains("tỉnh/thành phố");
        assertThat(searches).hasSize(1);
        textSearchError = null;
        app.message(OWNER, id, view.revision(), "Tìm khách sạn ở Huế");
        assertThat(searches.getLast()).containsEntry("q", "yên tĩnh").containsEntry("cityName", "Huế");
    }
    @Test void whenHotelServiceIsDownNothingIsInvented() {
        allDown = true;
        var app = app(true); String id = app.create(OWNER).conversationId();
        model.add(wishes("SEARCH", city("Huế"), "yên tĩnh"));
        var view = app.message(OWNER, id, 0, "ở Huế chỗ nào yên tĩnh vậy");
        assertThat(view.outcome()).isEqualTo("UNAVAILABLE");
        assertThat(view.results()).isEmpty();
    }
    @Test void cardsOfAPreferenceResultCanBeComparedAndOpened() {
        var app = app(true); String id = app.create(OWNER).conversationId();
        model.add(wishes("SEARCH", "", "yên tĩnh"));
        var list = app.message(OWNER, id, 0, "chỗ nào yên tĩnh vậy");
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"compare\":[{\"kind\":\"FIRST_TWO\",\"span\":\"2 khách sạn đầu tiên\"}]}");
        var compared = app.message(OWNER, id, list.revision(), "so sánh 2 khách sạn đầu tiên giúp mình");
        assertThat(compared.status()).as(compared.message()).isEqualTo("GROUNDED");
        assertThat(searches.getLast()).containsEntry("q", "yên tĩnh");
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"HOTEL_DETAIL\",\"target\":{\"kind\":\"ORDINAL\",\"ordinal\":2,\"span\":\"chỗ thứ 2\"}}");
        var detail = app.message(OWNER, id, compared.revision(), "chỗ thứ 2 thông tin ra sao");
        assertThat(detail.status()).as(detail.message()).isEqualTo("GROUNDED");
        assertThat(detail.selection().hotelId()).isEqualTo(H);
        assertThat(detail.message()).doesNotContain(DESCRIPTION).doesNotContain("yên tĩnh");
    }
    // ---- a selected hotel (F2)
    /** A list, then the first card opened by its button: the hotel is selected. */
    PublicAgentView.Conversation selected(PublicAgentApplication app, String id, String... wishes) {
        if (wishes.length > 0) model.add(wishes("SEARCH", city("Đà Nẵng"), wishes));
        var list = app.message(OWNER, id, 0, wishes.length > 0 ? "chỗ nghỉ ở Đà Nẵng nào " + String.join(" ", wishes) + " vậy" : "Tìm khách sạn ở Đà Nẵng");
        var card = list.results().getFirst();
        var view = app.select(OWNER, id, list.revision(), card.reference());
        assertThat(view.selection()).as(view.message()).isNotNull();
        return view;
    }
    @Test void wishesAloneKeepTheSelectedHotelAndAsk() {
        for (String[] held : new String[][] {{}, {"yên tĩnh"}}) {
            searches.clear();
            var app = app(true); String id = app.create(OWNER).conversationId();
            var open = selected(app, id, held); var before = criteria(id); int asked = searches.size();
            model.add(wishes("SEARCH", "", "view đẹp nhất"));
            var view = app.message(OWNER, id, open.revision(), "phòng nào view đẹp nhất");
            assertThat(view.status()).as(view.message()).isEqualTo("NLU_CLARIFICATION");
            assertThat(view.selection()).isEqualTo(open.selection());
            assertThat(criteria(id)).isEqualTo(before);
            assertThat(searches).hasSize(asked);
            assertThat(view.message()).containsOnlyOnce("\"view đẹp nhất\"").contains("danh sách phòng").contains("khách sạn khác").doesNotContain("yên tĩnh");
        }
    }
    @Test void aSortNextToTheWishIsNamedInTheSameQuestion() {
        var app = app(true); String id = app.create(OWNER).conversationId(); var open = selected(app, id);
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"unsupported\":[{\"span\":\"view biển\",\"category\":\"AMENITY\"},{\"span\":\"rẻ nhất\",\"category\":\"SORT\"}]}");
        var view = app.message(OWNER, id, open.revision(), "phòng nào view biển mà rẻ nhất vậy");
        assertThat(view.selection()).isEqualTo(open.selection());
        assertThat(view.message()).contains("\"view biển\", \"rẻ nhất\"").doesNotContain("tiêu chí còn lại");
    }
    @Test void aWishWithANewPlaceStillSearchesWhenAHotelIsSelected() {
        var app = app(true); String id = app.create(OWNER).conversationId(); var open = selected(app, id);
        model.add(wishes("SEARCH", city("Nha Trang"), "gần biển"));
        var view = app.message(OWNER, id, open.revision(), "ở Nha Trang chỗ nào gần biển vậy");
        assertThat(view.status()).as(view.message()).isEqualTo("GROUNDED");
        assertThat(searches.getLast()).containsEntry("q", "gần biển").containsEntry("cityName", "Nha Trang");
        assertThat(view.selection()).isNull();
    }
    @Test void anExpiredSelectionDoesNotStopTheSearch() {
        var app = app(true); String id = app.create(OWNER).conversationId(); var open = selected(app, id);
        f.clock.advance(Duration.ofSeconds(31));
        model.add(wishes("SEARCH", "", "yên tĩnh"));
        assertThat(app.message(OWNER, id, open.revision(), "chỗ nào yên tĩnh vậy").status()).isEqualTo("GROUNDED");
        assertThat(searches.getLast()).containsEntry("q", "yên tĩnh");
    }
    /** New dates keep the selected hotel; a wish next to them must not drop it. */
    @Test void aWishNextToNewDatesKeepsTheSelectedHotel() {
        var app = app(true); String id = app.create(OWNER).conversationId(); var open = selected(app, id);
        var day = java.time.LocalDate.now(f.clock).plusDays(20); var format = java.time.format.DateTimeFormatter.ofPattern("d/M/uuuu");
        String dates = day.format(format) + " đến " + day.plusDays(2).format(format);
        model.add("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"" + dates + "\",\"checkIn\":\"" + day + "\",\"checkOut\":\"" + day.plusDays(2)
                + "\"},\"unsupported\":[{\"span\":\"view biển\",\"category\":\"AMENITY\"}]}");
        var view = app.message(OWNER, id, open.revision(), "mình ở " + dates + " muốn view biển");
        assertThat(view.criteria().checkIn()).as(view.message()).isNotNull();
        assertThat(view.selection()).as(view.message()).isEqualTo(open.selection());
        assertThat(view.message()).containsOnlyOnce("\"view biển\"").contains("chưa dùng");
        assertThat(criteria(id).hasPreferences()).isFalse();
    }
    /** Held wishes change nothing about the selection: the same conversation without them ends each turn the same way. */
    @Test void heldWishesNeverDropASelectedHotel() {
        for (String next : List.of("khách sạn Đà Nẵng", "Tìm khách sạn ở Đà Nẵng", "có phòng nào không", "còn phòng không", "xem đánh giá", "2 người lớn", "dưới 3 triệu mỗi đêm")) {
            var kept = new ArrayList<Boolean>(); var usable = new ArrayList<Boolean>(); var status = new ArrayList<String>();
            for (String[] held : new String[][] {{}, {"yên tĩnh"}}) {
                model.clear();
                var app = app(true); String id = app.create(OWNER).conversationId(); var open = selected(app, id, held);
                for (int i = 0; i < 3; i++) model.add("{\"action\":\"CLARIFY\",\"intent\":\"SEARCH\"}");
                var view = app.message(OWNER, id, open.revision(), next);
                kept.add(open.selection().equals(view.selection()));
                status.add(open.selection().equals(view.selection()) ? view.status() : "-"); // no new list behind a kept selection
                usable.add(app.message(OWNER, id, view.revision(), "xem đánh giá").selection() != null);
                app.delete(OWNER, id);
            }
            assertThat(kept.get(1)).as(next).isEqualTo(kept.get(0));
            assertThat(status.get(1)).as(next).isEqualTo(status.get(0));
            assertThat(usable.get(1)).as(next).isEqualTo(usable.get(0));
        }
        model.clear();
    }
    // ---- where a wish went (F3)
    static final String VIEW = "\"view núi\"";
    PublicAgentView.Conversation say(boolean enabled, String sentence, String... replies) {
        model.clear(); model.addAll(List.of(replies));
        var app = app(enabled); String id = app.create(OWNER).conversationId();
        var view = app.message(OWNER, id, 0, sentence);
        assertThat(model).as(view.message()).isEmpty();
        held = criteria(id).preferences();
        return view;
    }
    List<String> held;
    static String wishAnd(String action, String rest) {
        return "{\"action\":\"" + action + "\",\"intent\":\"SEARCH\"" + (rest.isEmpty() ? "" : "," + rest) + ",\"unsupported\":[{\"span\":\"view núi\",\"category\":\"AMENITY\"}]}";
    }
    void unused(PublicAgentView.Conversation view) {
        assertThat(view.message()).containsOnlyOnce(VIEW).contains("chưa dùng").doesNotContain("đã ghi nhận");
        assertThat(held).isEmpty();
    }
    void noted(PublicAgentView.Conversation view) {
        assertThat(view.message()).containsOnlyOnce(VIEW).contains("đã ghi nhận").doesNotContain("chưa dùng mong muốn");
        assertThat(held).containsExactly("view núi");
    }
    @Test void aTypeOutsideTheCatalogueSaysTheWishWasNotUsed() {
        String type = "\"accommodationTypes\":[{\"span\":\"homestay\"}]";
        String reply = "{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"homestay\",\"code\":null}]}";
        var view = say(true, "homestay view núi ở Huế vậy", wishAnd("CRITERIA", "\"slots\":{" + city("Huế") + "}," + type), reply);
        assertThat(view.message()).contains("Danh mục không có loại hình");
        unused(view);
        unused(say(true, "homestay view núi ở Huế vậy", wishAnd("CRITERIA", "\"slots\":{" + city("Huế") + "}," + type), "not json"));
        // a facility the same turn finds outside the catalogue is a wish as well
        var facility = say(true, "homestay có bồn tắm ở Huế vậy", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + city("Huế") + "}," + type + ",\"amenities\":[{\"span\":\"bồn tắm\"}]}",
                "{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"homestay\",\"code\":null},{\"kind\":\"AMENITY\",\"phrase\":\"bồn tắm\",\"code\":null}]}");
        assertThat(facility.message()).containsOnlyOnce("\"bồn tắm\"").contains("chưa dùng");
    }
    @Test void aDestinationThatIsNotReadSaysTheWishWasNotUsed() {
        String place = "\"slots\":{" + city("Xứ Mây") + "}";
        unused(say(true, "ở Xứ Mây chỗ nào view núi vậy", wishAnd("CRITERIA", place)));
        locations = "[{\"id\":\"1\",\"name\":\"Xứ Mây\",\"type\":\"CITY\"},{\"id\":\"2\",\"name\":\"Xứ Mây Hai\",\"type\":\"CITY\"}]";
        unused(say(true, "ở Xứ Mây chỗ nào view núi vậy", wishAnd("CRITERIA", place)));
        unused(say(true, "ở Xứ Mây chỗ nào view núi có hồ bơi vậy", wishAnd("CRITERIA", place + ",\"amenities\":[{\"span\":\"hồ bơi\"}]")));
        locations = "broken";
        var down = say(true, "ở Xứ Mây chỗ nào view núi vậy", wishAnd("CRITERIA", place));
        assertThat(down.status()).isEqualTo("READ_UNAVAILABLE");
        unused(down);
    }
    /** Nothing of a refused draft is applied, but a wish it read word for word is not dropped without a word. */
    @Test void aRefusedDraftSaysTheWishWasNotUsed() {
        for (String reply : List.of(wishAnd("CLARIFY", "\"slots\":{" + city("Huế") + "}"), wishAnd("CRITERIA", ""), wishAnd("CRITERIA", "\"slots\":{\"adults\":{\"value\":4,\"span\":\"3 người lớn\",\"inferred\":false}}"))) {
            var view = say(true, "ở Huế cho 3 người lớn chỗ nào view núi vậy", reply);
            assertThat(view.status()).isNotEqualTo("GROUNDED");
            unused(view);
        }
        unused(say(true, "cuối tuần sau chỗ nào view núi vậy", wishAnd("CRITERIA", "")));
        var past = say(true, "từ 1/1/2020 đến 3/1/2020 chỗ nào view núi vậy", wishAnd("CRITERIA",
                "\"stay\":{\"kind\":\"ABSOLUTE\",\"span\":\"1/1/2020 đến 3/1/2020\",\"checkIn\":\"2020-01-01\",\"checkOut\":\"2020-01-03\"}"));
        unused(past);
    }
    @Test void aHeldWishIsNotedWhileTheTurnAsksSomethingElse() {
        noted(say(true, "2 vợ chồng muốn chỗ view núi ở Huế", wishAnd("CRITERIA", "\"slots\":{" + city("Huế") + ",\"adults\":{\"value\":2,\"span\":\"2 vợ chồng\",\"inferred\":true}}")));
        var dates = say(true, "chỗ view núi ở Huế cho 2 người lớn", wishAnd("CRITERIA", "\"slots\":{" + city("Huế") + ",\"adults\":{\"value\":2,\"span\":\"2 người lớn\",\"inferred\":false}}"));
        assertThat(dates.status()).isNotEqualTo("GROUNDED");
        noted(dates);
        allDown = true;
        noted(say(true, "ở Huế chỗ nào view núi vậy", wishAnd("CRITERIA", "\"slots\":{" + city("Huế") + "}")));
    }
    @Test void aRankedAnswerNamesTheWishOnceAndAMaskedPhoneIsNeverRepeated() {
        var view = say(true, "ở Huế chỗ nào view núi vậy, gọi 0912345678", wishAnd("CRITERIA", "\"slots\":{" + city("Huế") + "}"));
        assertThat(view.message()).containsOnlyOnce(VIEW).contains("xếp theo mức phù hợp").doesNotContain("0912345678").doesNotContain("đã ghi nhận");
    }
    @Test void moreWishesThanTheStateHoldsAreNamedAsNotUsed() {
        String[] six = {"yên tĩnh", "view núi", "gần chợ", "bồn tắm", "ban công", "lò sưởi"}; String five = wishes("SEARCH", "", Arrays.copyOf(six, 5));
        var view = say(true, "ở Huế chỗ nào " + String.join(", ", six) + " vậy", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{" + city("Huế") + "},\"amenities\":[{\"span\":\"lò sưởi\"}]," + five.substring(five.indexOf("\"unsupported\"")),
                "{\"choices\":[{\"kind\":\"AMENITY\",\"phrase\":\"lò sưởi\",\"code\":null}]}");
        assertThat(held).hasSize(5).doesNotContain("yên tĩnh");
        for (String wish : six) assertThat(view.message()).containsOnlyOnce("\"" + wish + "\"");
        assertThat(view.message()).contains("chưa dùng");
    }
    @Test void offNeverMentionsWishes() {
        var view = say(false, "ở Xứ Mây chỗ nào view núi vậy", wishAnd("CRITERIA", "\"slots\":{" + city("Xứ Mây") + "}"));
        assertThat(view.message()).doesNotContain("chưa dùng").doesNotContain("ghi nhận").startsWith(AgentOrchestrator.PARTIAL_UNSUPPORTED_MARKER);
    }
    @Test void offAnswersAsBefore() {
        var app = app(false); String id = app.create(OWNER).conversationId();
        model.add(wishes("SEARCH", "", "yên tĩnh"));
        var refused = app.message(OWNER, id, 0, "chỗ nào yên tĩnh vậy");
        assertThat(refused.status()).isEqualTo("UNSUPPORTED");
        assertThat(searches).isEmpty();
        model.add(wishes("SEARCH", city("Huế"), "yên tĩnh"));
        var partial = app.message(OWNER, id, refused.revision(), "ở Huế chỗ nào yên tĩnh vậy");
        assertThat(partial.message()).contains(AgentOrchestrator.PARTIAL_UNSUPPORTED_MARKER);
        assertThat(criteria(id).hasPreferences()).isFalse();
    }

    @Test void aProposalMayNotChangeOrDropTheWishes() {
        var patch = new HashMap<>(full());
        patch.put(SearchCriteriaState.PREFERENCES, SearchCriteriaState.preferences(null, List.of("yên tĩnh")));
        var expected = (ObjectNode) SearchCriteriaState.empty().update(patch, f.clock).searchArguments();
        for (var changed : List.of(expected.deepCopy().put("q", "gần biển"), expected.deepCopy().without("q"))) {
            var direct = f.direct(patch, limits());
            assertThat(direct.round(scope(PolicyExecutor.Intent.SEARCH), proposal("search_hotels", changed.toString())))
                    .extracting(PolicyExecutor.Outcome::category).containsExactly("CRITERIA_OR_EVIDENCE_MISMATCH");
        }
        assertThat(f.http).hasValue(0);
    }

    @Test void theStateKeepsAtMostFiveWishesWithinTheQueryLimit() throws Exception {
        var slot = SearchCriteriaState.preferences(null, List.of("a1", "A1", "b2", "c3", "d4", "e5", "f6"));
        assertThat(slot.value().toString()).isEqualTo("[\"b2\",\"c3\",\"d4\",\"e5\",\"f6\"]");
        var longest = SearchCriteriaState.preferences(null, List.of("x".repeat(150), "y".repeat(100), "z".repeat(100)));
        var state = SearchCriteriaState.empty().update(Map.of(SearchCriteriaState.PREFERENCES, longest), f.clock);
        assertThat(state.searchArguments().path("q").asText().length()).isBetween(2, 300);
        assertThat(state.promptJson().isEmpty()).isTrue();
        for (String bad : List.of("[]", "[\"x\"]", "[1]", "\"yên tĩnh\"", "[\"" + "x".repeat(101) + "\"]")) {
            var patch = Map.of(SearchCriteriaState.PREFERENCES, new SearchCriteriaState.Slot(JSON.readTree(bad), SearchCriteriaState.Origin.USER_PROVIDED));
            assertThatThrownBy(() -> SearchCriteriaState.empty().update(patch, f.clock)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void storedConversationsLoadWithAndWithoutWishes() {
        var city = new SearchCriteriaState.Slot(TextNode.valueOf("Huế"), SearchCriteriaState.Origin.USER_PROVIDED);
        var wishes = SearchCriteriaState.preferences(null, List.of("yên tĩnh", "gần biển"));
        for (var patch : List.of(Map.of("cityName", city), Map.of("cityName", city, SearchCriteriaState.PREFERENCES, wishes))) {
            var criteria = SearchCriteriaState.empty().update(patch, f.clock);
            String id = "c".repeat(22);
            var state = new ConversationState(id, 1, 0, List.of(), criteria, List.of(), f.clock.instant(), f.clock.instant().plusSeconds(60));
            var loaded = ConversationStateCodec.decode(ConversationStateCodec.encode("a".repeat(64), state), id).state();
            assertThat(loaded.criteria()).isEqualTo(criteria);
        }
    }
}
