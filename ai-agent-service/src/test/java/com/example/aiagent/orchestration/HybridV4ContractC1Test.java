package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static com.example.aiagent.orchestration.TargetedClosureControlsTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 contract C1 (prompt v4-r5) through the real orchestrator with a scripted offline model (plumbing only, nothing about
 * real model quality): code maps the group references to cards exactly as the retired grammar did (R026: cards 1 and 2; R027
 * and its literals: the shown pair, only when exactly two cards are shown), the SORT safety net lets a comparison through, and
 * "thêm N ngày" moves the stay. Card counts other than two are checked here with fixtures (the live catalog has two cards).
 */
class HybridV4ContractC1Test {
    static final String H2 = TargetedClosureControlsTest.H2, H3 = TargetedClosureControlsTest.H3, H4 = TargetedClosureControlsTest.H4;
    OrchestrationTest f;
    @BeforeEach void start() throws Exception { f = new OrchestrationTest(); f.start(); }
    @AfterEach void close() throws Exception { f.close(); }

    static String group(String kind, String span) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"compare\":[{\"kind\":\"" + kind + "\",\"span\":\"" + span + "\"}]}";
    }
    static String pairWithSort(int first, String firstSpan, int second, String secondSpan, String sortSpan) {
        return "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"compare\":[{\"kind\":\"ORDINAL\",\"ordinal\":" + first + ",\"span\":\"" + firstSpan
                + "\"},{\"kind\":\"ORDINAL\",\"ordinal\":" + second + ",\"span\":\"" + secondSpan + "\"}],\"unsupported\":[{\"span\":\"" + sortSpan + "\",\"category\":\"SORT\"}]}";
    }
    /** Sentences outside every comparison/shift grammar of the regex (they reach the model under v4 before and after C1). */
    static final Map<String, String> DRAFTS = Map.of(
            "so sánh 2 khách sạn đầu tiên giúp mình", group("FIRST_TWO", "2 khách sạn đầu tiên"),
            "hai cái vừa rồi cái nào tốt hơn", group("CURRENT_PAIR", "hai cái vừa rồi"),
            "so sánh cái thứ nhất với cái thứ hai xem cái nào rẻ hơn", pairWithSort(1, "cái thứ nhất", 2, "cái thứ hai", "cái nào rẻ hơn"),
            "đổi lịch thêm 2 ngày nhé", "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"SHIFT_DAYS\",\"field\":\"stay\",\"amount\":2,\"span\":\"đổi lịch thêm 2 ngày\"}]}");

    /** Browse over the given cards (each detail READ answered for its own hotel); returns the state revision. */
    long browsed(String id, ObjectNode... cards) {
        f.body = p -> p.contains("offers/page") ? page(cards)
                : f.fixtures.path("DETAIL").path("body").toString().replace(H, p.substring(p.lastIndexOf('/') + 1));
        var result = f.agent().turnVietnameseWithContext(id, 0, "Tìm khách sạn ở Đà Lạt.", new AtomicBoolean());
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(f.store.findById(id).orElseThrow().resultSet().entries()).hasSize(cards.length);
        return result.stateRevision();
    }
    AgentOrchestrator.Result compare(String id, long revision, String sentence) {
        return f.hybridV4(DRAFTS::get).turnVietnameseWithContext(id, revision, sentence, new AtomicBoolean());
    }
    static List<String> detailsRead(AgentOrchestrator.Result result) {
        return result.answer().facts().stream().filter(x -> x.toolId() == ToolId.A02).map(x -> x.values().path("hotelId").asText()).toList();
    }

    @ParameterizedTest @CsvSource(delimiter = '|', value = {"so sánh 2 khách sạn đầu tiên giúp mình", "hai cái vừa rồi cái nào tốt hơn",
            "so sánh cái thứ nhất với cái thứ hai xem cái nào rẻ hơn"})
    void withTwoCardsEveryFormComparesCardsOneAndTwo(String sentence) {
        long revision = browsed("two", card(H, 3, "800000"), card(H2, 3, "1000000"));
        int calls = f.model.get();
        var result = compare("two", revision, sentence);
        assertThat(f.model.get()).isEqualTo(calls + 1);
        assertThat(result.answer().category()).as(result.answer().message()).isIn("GROUNDED", "COMPARISON_PARTIAL");
        assertThat(detailsRead(result)).containsExactly(H, H2);
        assertThat(f.store.findById("two").orElseThrow().selection()).isNull(); // a comparison never selects
    }
    /**
     * Offline replay of the batch 2 probe (PROBE2-015, -016): the SORT net lets a name pair through the validator, but a name that
     * is not on the page, or one card named twice, is no pair of shown cards: asked again, nothing READ, nothing selected.
     */
    @Test void aNamePairThatIsNotTwoShownCardsAsksWithoutReading() {
        String shown = "Synthetic " + H.charAt(0);
        var pairs = List.of(List.of(shown, "Synthetic Zq"), List.of(shown, shown));
        for (int i = 0; i < pairs.size(); i++) {
            String id = "names" + i, first = pairs.get(i).get(0), second = pairs.get(i).get(1);
            long revision = browsed(id, card(H, 3, "800000"), card(H2, 3, "1000000"));
            String sentence = "Khách sạn \"" + first + "\" hay \"" + second + "\" rẻ hơn";
            String draft = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"compare\":[" + nameRef(first) + "," + nameRef(second)
                    + "],\"unsupported\":[{\"span\":\"rẻ hơn\",\"category\":\"SORT\"}]}";
            int http = f.http.get(), calls = f.model.get();
            var result = f.hybridV4(s -> draft).turnVietnameseWithContext(id, revision, sentence, new AtomicBoolean());
            assertThat(f.model.get()).as(sentence).isEqualTo(calls + 1);
            assertThat(result.answer().category()).as(sentence).isIn("NLU_CLARIFICATION", "SELECTION_REQUIRED");
            assertThat(f.http.get()).as(sentence).isEqualTo(http);
            assertThat(detailsRead(result)).isEmpty();
            assertThat(f.store.findById(id).orElseThrow().selection()).isNull();
        }
    }
    /** Dev run 2026-12-19 (C1D-003): the model may keep the user's quotes in a NAME span; the pair is still cards 1 and 2. */
    @Test void quotedNamesInANamePairStillCompareTheTwoCards() {
        long revision = browsed("quoted", card(H, 3, "800000"), card(H2, 3, "1000000"));
        String sentence = "Khách sạn \"Synthetic 1\" hay \"Synthetic 2\" cái nào rẻ hơn";
        String draft = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"compare\":[" + nameRef("\\\"Synthetic 1\\\"") + "," + nameRef("\\\"Synthetic 2\\\"") + "]}";
        var result = f.hybridV4(s -> draft).turnVietnameseWithContext("quoted", revision, sentence, new AtomicBoolean());
        assertThat(result.answer().category()).as(result.answer().message()).isIn("GROUNDED", "COMPARISON_PARTIAL");
        assertThat(detailsRead(result)).containsExactly(H, H2);
        assertThat(f.store.findById("quoted").orElseThrow().selection()).isNull();
    }
    @Test void firstTwoOfFourCardsAreCardsOneAndTwo() {
        long revision = browsed("four", card(H, 3, "800000"), card(H2, 3, "1000000"), card(H3, 3, "1200000"), card(H4, 3, "1300000"));
        var result = compare("four", revision, "so sánh 2 khách sạn đầu tiên giúp mình");
        assertThat(detailsRead(result)).containsExactly(H, H2);
    }
    @Test void theCurrentPairNeedsExactlyTwoCards() {
        long revision = browsed("pair4", card(H, 3, "800000"), card(H2, 3, "1000000"), card(H3, 3, "1200000"), card(H4, 3, "1300000"));
        int http = f.http.get();
        var four = compare("pair4", revision, "hai cái vừa rồi cái nào tốt hơn");
        assertThat(four.answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(f.http.get()).isEqualTo(http); // nothing READ
        long one = browsed("pair1", card(H, 3, "800000"));
        http = f.http.get();
        assertThat(compare("pair1", one, "hai cái vừa rồi cái nào tốt hơn").answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(f.http.get()).isEqualTo(http);
    }
    @Test void firstTwoWithOneCardIsASelectionFailure() {
        long revision = browsed("first1", card(H, 3, "800000"));
        int http = f.http.get();
        var result = compare("first1", revision, "so sánh 2 khách sạn đầu tiên giúp mình");
        assertThat(result.answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(f.http.get()).isEqualTo(http);
    }
    @Test void aGroupWithoutAnyResultIsASelectionFailure() {
        int http = f.http.get();
        var result = compare("none", 0, "hai cái vừa rồi cái nào tốt hơn");
        assertThat(result.answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(f.http.get()).isEqualTo(http);
    }
    @Test void thêmMovesBothDatesLater() {
        var result = f.agent().turn(f.request("shift", 0, PolicyExecutor.Intent.SEARCH, patch(
                "{\"cityName\":\"Synthetic\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0}",
                SearchCriteriaState.Origin.USER_CONFIRMED)));
        f.hybridV4(DRAFTS::get).turnVietnameseWithContext("shift", result.stateRevision(), "đổi lịch thêm 2 ngày nhé", new AtomicBoolean());
        var criteria = f.store.findById("shift").orElseThrow().criteria();
        assertThat(criteria.confirmed("checkIn").asText()).isEqualTo("2026-12-03");
        assertThat(criteria.confirmed("checkOut").asText()).isEqualTo("2026-12-05");
    }
}
