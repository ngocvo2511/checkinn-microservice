package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.ProviderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.UserMessage;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 4 (prompt v4-r3) through the real orchestrator with a scripted offline model (plumbing only, nothing about
 * real model quality): item references map to the cards this session rendered (never a guessed identity, never a selection),
 * an existing-booking request applies nothing and offers MY_BOOKINGS, reset and relative changes are computed by code, and a
 * model failure keeps the regex answer.
 */
class HybridV4R3OrchestrationTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String A = "11111111-1111-4111-8111-111111111111", B = "22222222-2222-4222-8222-222222222222";
    final OrchestrationTest f = new OrchestrationTest();
    final List<AgentOrchestrator> mine = new ArrayList<>();
    final List<String> paths = new CopyOnWriteArrayList<>();
    @BeforeEach void start() throws Exception {
        f.start();
        var fallback = f.body;
        f.body = path -> { paths.add(path); return fallback.apply(path); };
    }
    @AfterEach void close() throws Exception { mine.forEach(AgentOrchestrator::close); f.close(); }

    /** The scripted model answers by the utterance it receives; null = provider failure. */
    AgentOrchestrator agent(java.util.function.Function<String, String> byUtterance) {
        var agent = new AgentOrchestrator(limits().withNlu(AgentProperties.Nlu.HYBRID), (request, control) -> {
            String utterance;
            try { utterance = JSON.readTree(((UserMessage) request.messages().getLast()).singleText()).path("utterance").asText(); }
            catch (Exception e) { throw new AssertionError(e); }
            String next = byUtterance.apply(utterance);
            if (next == null) throw new ProviderException(ProviderException.Category.UNAVAILABLE);
            return text(next);
        }, f.registry, f.store, f.clock, f.meters, null, AgentOrchestrator.DEFAULT_MAX_CONCURRENT_MODEL_CALLS, true, true);
        mine.add(agent);
        return agent;
    }
    AgentOrchestrator.Result turn(AgentOrchestrator agent, String id, long revision, String message) {
        return agent.turnVietnameseWithContext(id, revision, message, new AtomicBoolean());
    }
    /** A grounded search over the two synthetic cards (A then B); returns the state revision. */
    long searched(AgentOrchestrator agent, String id) {
        var result = agent.turn(f.request(id, 0, PolicyExecutor.Intent.SEARCH, full()));
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        var state = f.store.findById(id).orElseThrow();
        assertThat(state.resultSet()).isNotNull();
        assertThat(state.resultSet().entries()).extracting(ResultSetReferences.Identity::hotelId).containsExactly(A, B);
        paths.clear();
        return result.stateRevision();
    }
    static String question(String intent, String target) { return "{\"action\":\"CRITERIA\",\"intent\":\"" + intent + "\",\"target\":" + target + "}"; }
    boolean read(String hotelId) { return paths.stream().anyMatch(p -> p.contains(hotelId) && !p.contains("offers/page")); }

    @Test void anOrdinalTargetReadsThatCardOnlyAndNeverSelectsIt() {
        var agent = agent(u -> question("HOTEL_DETAIL", "{\"kind\":\"ORDINAL\",\"ordinal\":2,\"span\":\"cái thứ hai\"}"));
        long revision = searched(agent, "ordinal");
        var result = turn(agent, "ordinal", revision, "cho mình xem thông tin cái thứ hai");
        // the synthetic DETAIL fixture always describes card A, so card B's READ is dispatched but cannot ground here
        assertThat(result.answer().category()).as(result.answer().message()).isNotIn("SELECTION_REQUIRED", "NLU_CLARIFICATION");
        assertThat(read(B)).as(paths.toString()).isTrue();
        assertThat(read(A)).as(paths.toString()).isFalse();
        assertThat(f.store.findById("ordinal").orElseThrow().selection()).as("a model reference is never a selection").isNull();
    }
    @Test void aNameTargetMatchingExactlyOneCardIsUsedAndAnAmbiguousNameAsks() {
        var agent = agent(u -> u.contains("Synthetic B")
                ? question("HOTEL_DETAIL", "{\"kind\":\"NAME\",\"span\":\"Synthetic B\"}")
                : question("HOTEL_DETAIL", "{\"kind\":\"NAME\",\"span\":\"Synthetic\"}"));
        long revision = searched(agent, "name");
        var ambiguous = turn(agent, "name", revision, "xem giúp mình Synthetic có gì");
        assertThat(ambiguous.answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(paths).isEmpty();
        var one = turn(agent, "name", ambiguous.stateRevision(), "xem giúp mình Synthetic B có gì");
        assertThat(one.answer().category()).as(one.answer().message()).isNotIn("SELECTION_REQUIRED", "NLU_CLARIFICATION");
        assertThat(read(B)).isTrue();
        assertThat(read(A)).isFalse();
    }
    @Test void aTargetOutOfRangeOrWithoutResultsOrForARoomAsks() {
        var agent = agent(u -> u.contains("phòng") ? question("ROOM_DETAIL", "{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"cái thứ nhất\"}")
                : question("REVIEWS", "{\"kind\":\"ORDINAL\",\"ordinal\":5,\"span\":\"cái thứ 5\"}"));
        var none = turn(agent, "none", 0, "đánh giá của cái thứ 5 ra sao");
        assertThat(none.answer().category()).isEqualTo("SELECTION_REQUIRED");
        long revision = searched(agent, "range");
        var out = turn(agent, "range", revision, "đánh giá của cái thứ 5 ra sao");
        assertThat(out.answer().category()).isEqualTo("SELECTION_REQUIRED");
        var room = turn(agent, "range", out.stateRevision(), "phòng của cái thứ nhất rộng không");
        assertThat(room.answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(paths).as("no READ with a guessed target").isEmpty();
    }
    @Test void compareMapsBothReferencesToCards() {
        var agent = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"compare\":[{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"cái đầu tiên\"},{\"kind\":\"NAME\",\"span\":\"Synthetic B\"}]}");
        long revision = searched(agent, "compare");
        var result = turn(agent, "compare", revision, "so giúp cái đầu tiên với Synthetic B");
        assertThat(result.answer().category()).as(result.answer().message()).isNotIn("SELECTION_REQUIRED", "NLU_CLARIFICATION");
        assertThat(f.store.findById("compare").orElseThrow().selection()).isNull();
        var same = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"compare\":[{\"kind\":\"ORDINAL\",\"ordinal\":2,\"span\":\"cái thứ hai\"},{\"kind\":\"NAME\",\"span\":\"Synthetic B\"}]}");
        long again = searched(same, "same");
        assertThat(turn(same, "same", again, "so cái thứ hai với Synthetic B").answer().category()).isEqualTo("SELECTION_REQUIRED");
    }
    @Test void anExistingBookingAppliesNothingAndOffersMyBookings() {
        var agent = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}},"
                + "\"unsupported\":[{\"category\":\"EXISTING_BOOKING\",\"span\":\"Hủy giúp mình phòng đã đặt\"}]}");
        var result = turn(agent, "booking", 0, "Hủy giúp mình phòng đã đặt ở Huế");
        assertThat(result.answer().category()).isEqualTo("UNSUPPORTED");
        assertThat(result.answer().message()).isEqualTo(AgentOrchestrator.EXISTING_BOOKING_ANSWER);
        assertThat(result.suggestedReads()).containsExactlyInAnyOrder(ReadType.MY_BOOKINGS, ReadType.CANCELLATION_POLICY);
        assertThat(f.store.findById("booking").map(s -> s.criteria().slots()).orElse(Map.of())).isEmpty();
        assertThat(paths).isEmpty();
    }
    @Test void resetClearsEveryCriterionLikeTheResolver() {
        var agent = agent(u -> "{\"action\":\"RESET\",\"intent\":\"SEARCH\",\"resetSpan\":\"bỏ hết tiêu chí cũ đi\"}");
        long revision = searched(agent, "reset");
        var result = turn(agent, "reset", revision, "bỏ hết tiêu chí cũ đi nha");
        assertThat(result.answer().message()).contains("Đã xóa tiêu chí tìm kiếm");
        assertThat(f.store.findById("reset").orElseThrow().criteria().slots()).isEmpty();
    }
    @Test void aRelativePriceIsAddedToTheValueInState() {
        var agent = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"operations\":[{\"op\":\"ADD\",\"field\":\"maxPrice\",\"amountVnd\":300000,\"span\":\"nâng giá tối đa lên thêm 300k\"}]}");
        var first = agent.turn(f.request("price", 0, PolicyExecutor.Intent.SEARCH,
                patch("{\"cityName\":\"Synthetic\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0,\"maxPrice\":1000000}", SearchCriteriaState.Origin.USER_CONFIRMED)));
        turn(agent, "price", first.stateRevision(), "nâng giá tối đa lên thêm 300k nhé");
        assertThat(f.store.findById("price").orElseThrow().criteria().confirmed("maxPrice").decimalValue()).isEqualByComparingTo("1300000");
    }
    @Test void aModelFailureKeepsTheRegexQuestion() {
        var agent = agent(u -> null);
        long revision = searched(agent, "fail");
        var result = turn(agent, "fail", revision, "cho mình xem đánh giá cái kia với");
        assertThat(result.answer().category()).isIn("NLU_CLARIFICATION", "SELECTION_REQUIRED");
        assertThat(paths).isEmpty();
        assertThat(f.meters.counter("agent.nlu.hybrid", "outcome", "MODEL_FAILED").count()).isEqualTo(1.0);
    }
}
