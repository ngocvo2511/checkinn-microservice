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
 * real model quality): item references map to the cards this session rendered (never a guessed identity),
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

    @Test void anOrdinalTargetReadsThatCardOnlyAndRejectsMismatchedEvidence() {
        var agent = agent(u -> question("HOTEL_DETAIL", "{\"kind\":\"ORDINAL\",\"ordinal\":2,\"span\":\"cái thứ hai\"}"));
        long revision = searched(agent, "ordinal");
        var result = turn(agent, "ordinal", revision, "cho mình xem thông tin cái thứ hai");
        // the synthetic DETAIL fixture always describes card A, so card B's READ is dispatched but cannot ground here
        assertThat(result.answer().category()).as(result.answer().message()).isNotIn("SELECTION_REQUIRED", "NLU_CLARIFICATION");
        assertThat(read(B)).as(paths.toString()).isTrue();
        assertThat(read(A)).as(paths.toString()).isFalse();
        assertThat(f.store.findById("ordinal").orElseThrow().selection()).as("mismatched DETAIL cannot select").isNull();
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
    private static final String FIRST = "{\"kind\":\"ORDINAL\",\"ordinal\":1,\"span\":\"thứ nhất\"}";

    @Test void cardDetailBindsExactlyTheServerSelectionAndSelectedDoesNotRefreshIt() {
        var agent = agent(u -> question("HOTEL_DETAIL", u.contains("này")
                ? "{\"kind\":\"SELECTED\",\"span\":\"này\"}" : FIRST));
        var result = turn(agent, "binding", searched(agent, "binding"), "chọn khách sạn thứ nhất");
        assertThat(result.answer().category()).isEqualTo("GROUNDED");
        assertThat(paths).hasSize(1);
        var state = f.store.findById("binding").orElseThrow();
        var expected = SelectedTarget.bind(state, result.answer().facts().getFirst().evidenceId(), SelectedTarget.Type.HOTEL, 0, f.clock);
        assertThat(state.selection()).usingRecursiveComparison().isEqualTo(expected);
        assertThat(state.selection().scope(state, PolicyExecutor.Intent.DETAIL, f.clock))
                .contains(new PolicyExecutor.Scope(PolicyExecutor.Intent.DETAIL, A, null));
        assertThat(PublicAgentView.snapshot(state, "ACTIVE", f.clock).selection())
                .isEqualTo(new PublicAgentView.Selection("HOTEL", A, null));
        f.clock.advance(java.time.Duration.ofSeconds(2));
        var again = turn(agent, "binding", state.revision(), "cho biết thêm về khách sạn này");
        assertThat(again.answer().category()).isEqualTo("GROUNDED");
        assertThat(f.store.findById("binding").orElseThrow().selection()).usingRecursiveComparison().isEqualTo(expected);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"ROOMS,true,true", "ROOMS,true,false", "ROOMS,false,true",
            "REVIEWS,true,true", "AVAILABILITY,true,true"})
    void cardReadAndBindingShareOneRound(String intent, boolean primaryOk, boolean detailOk) {
        var agent = agent(u -> question(intent, FIRST));
        long rev = searched(agent, "card");
        var original = f.body;
        f.body = path -> {
            String response = original.apply(path);
            if (path.contains("/api/v1/hotel/")) return primaryOk ? "[" + f.fixtures.path("ROOM").path("body") + "]" : "{}";
            if (path.contains("reviews/summaries")) return "[{\"hotelId\":\"" + A + "\",\"totalReviews\":3,\"averageRating\":8.5}]";
            return detailOk ? response : "{}";
        };
        var result = turn(agent, "card", rev, switch (intent) {
            case "REVIEWS" -> "đánh giá cho khách sạn thứ nhất";
            case "AVAILABILITY" -> "khách sạn thứ nhất có còn chỗ không";
            default -> "Coi như mình đã chọn khách sạn thứ nhất rồi, cho xem phòng luôn";
        });
        assertThat(result.budget().toolRounds()).isEqualTo(1);
        assertThat(result.budget().toolProposals()).isEqualTo(2);
        assertThat(paths).hasSize(2).noneMatch(p -> p.contains("availability/check"));
        var state = f.store.findById("card").orElseThrow();
        assertThat(result.answer().category().equals("GROUNDED")).isEqualTo(primaryOk);
        if (primaryOk) {
            assertThat(result.answer().facts()).extracting(x -> x.toolId().name()).containsExactly(intent.equals("REVIEWS") ? "A09" : "A03");
            if (intent.equals("AVAILABILITY")) assertThat(result.answer().message()).contains("chưa kiểm tra phòng trống theo ngày");
        }
        if (primaryOk && detailOk) {
            var evidence = state.evidence().stream().filter(r -> r.toolId().name().equals("A02")).findFirst().orElseThrow();
            assertThat(state.selection()).usingRecursiveComparison().isEqualTo(
                    SelectedTarget.bind(state, evidence.id(), SelectedTarget.Type.HOTEL, 0, f.clock));
            assertThat(PublicAgentView.snapshot(state, "ACTIVE", f.clock).selection()).isEqualTo(new PublicAgentView.Selection("HOTEL", A, null));
        } else assertThat(state.selection()).isNull();
    }

    @Test void nameSwitchesSelectionButUnknownNameAndSelectedAvailabilityDoNot() {
        var agent = agent(u -> u.contains("nhất") ? question("HOTEL_DETAIL", FIRST)
                : u.contains("này") ? question("AVAILABILITY", "{\"kind\":\"SELECTED\",\"span\":\"này\"}")
                : question("HOTEL_DETAIL", "{\"kind\":\"NAME\",\"span\":\"" + u.substring(5) + "\"}"));
        var first = turn(agent, "switch", searched(agent, "switch"), "lấy khách sạn thứ nhất");
        assertThat(f.store.findById("switch").orElseThrow().selection().hotelId()).isEqualTo(A);
        var original = f.body;
        f.body = path -> original.apply(path).replace(A, B).replace("Synthetic A", "Synthetic B");
        var second = turn(agent, "switch", first.stateRevision(), "chọn Synthetic B");
        var chosen = f.store.findById("switch").orElseThrow().selection();
        assertThat(chosen.hotelId()).isEqualTo(B);
        paths.clear();
        var missing = turn(agent, "switch", second.stateRevision(), "chọn Synthetic Z");
        assertThat(missing.answer().category()).isEqualTo("SELECTION_REQUIRED");
        var availability = turn(agent, "switch", missing.stateRevision(), "khách sạn này vẫn còn chỗ chứ");
        assertThat(availability.answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(paths).isEmpty();
        assertThat(f.store.findById("switch").orElseThrow().selection()).usingRecursiveComparison().isEqualTo(chosen);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "Synthetic,false,false,ASK", "Synthetic,true,false,SEARCH", "Synthetic,false,true,SEARCH",
            "Synthetic A,false,false,DETAIL", "synthetic a,false,false,DETAIL", "Synthetic Q,false,false,SEARCH",
            "Synthetic A,false,true,SEARCH", "Synthetic A,true,false,SEARCH"})
    void nameOnlySearchRequiresOneCurrentCardForDetail(String name, boolean city, boolean expired, String expected) {
        var agent = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{"
                + "\"hotelName\":{\"value\":\"" + name + "\",\"span\":\"" + name + "\",\"inferred\":false}"
                + (city ? ",\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}" : "") + "}}");
        long rev = searched(agent, "name-search");
        var before = f.store.findById("name-search").orElseThrow();
        if (expired) f.clock.advance(java.time.Duration.ofSeconds(300));
        var result = turn(agent, "name-search", rev, "Cho xem khách sạn " + name + (city ? " ở Huế" : "") + " nhé");
        var after = f.store.findById("name-search").orElseThrow();
        assertThat(result.budget().modelRequests()).isOne();
        if (expected.equals("DETAIL")) {
            assertThat(result.answer().category()).isEqualTo("GROUNDED");
            assertThat(after.criteria()).isEqualTo(before.criteria());
            assertThat(result.budget().toolRounds()).isOne();
            assertThat(paths).hasSize(1);
            assertThat(result.answer().facts()).extracting(x -> x.toolId().name()).containsExactly("A02");
            assertThat(after.selection()).usingRecursiveComparison().isEqualTo(SelectedTarget.bind(after,
                    result.answer().facts().getFirst().evidenceId(), SelectedTarget.Type.HOTEL, 0, f.clock));
            assertThat(after.selection().hotelId()).isEqualTo(A);
            return;
        }
        assertThat(after.selection()).isNull();
        if (expected.equals("ASK")) {
            assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
            assertThat(result.answer().message()).contains("Bạn muốn xem thẻ nào");
            assertThat(after.criteria()).isEqualTo(before.criteria());
            assertThat(after.resultSet()).isSameAs(before.resultSet());
            assertThat(paths).isEmpty();
        } else {
            assertThat(after.criteria().confirmed("hotelName").asText()).isEqualTo(name);
            if (city) assertThat(after.criteria().confirmed("cityName").asText()).isEqualTo("Huế");
            assertThat(paths).allMatch(path -> path.contains("offers/page"));
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "HOTEL_DETAIL,Synthetic A,false,false,READ", "ROOMS,synthetic a,false,false,READ",
            "REVIEWS,Synthetic A,false,false,READ", "AVAILABILITY,Synthetic A,false,false,READ",
            "HOTEL_DETAIL,Synthetic,false,false,ASK", "HOTEL_DETAIL,Synthetic Q,false,false,ASK",
            "HOTEL_DETAIL,Synthetic A,true,false,ASK", "HOTEL_DETAIL,Synthetic A,false,true,ASK"})
    void nameSlotReadUsesOnlyCurrentCards(String intent, String name, boolean city, boolean expired, String expected) {
        var agent = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"" + intent + "\",\"slots\":{"
                + "\"hotelName\":{\"value\":\"" + name + "\",\"span\":\"" + name + "\",\"inferred\":false}"
                + (city ? ",\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}" : "") + "}}");
        long rev = searched(agent, "slot-read");
        var before = f.store.findById("slot-read").orElseThrow();
        var original = f.body;
        f.body = path -> {
            String response = original.apply(path);
            if (path.contains("/api/v1/hotel/")) return "[" + f.fixtures.path("ROOM").path("body") + "]";
            if (path.contains("reviews/summaries")) return "[{\"hotelId\":\"" + A + "\",\"totalReviews\":3,\"averageRating\":8.5}]";
            return response;
        };
        if (expired) f.clock.advance(java.time.Duration.ofSeconds(300));
        var result = turn(agent, "slot-read", rev, "Cho xem khách sạn " + name + (city ? " ở Huế" : "") + " nhé");
        var after = f.store.findById("slot-read").orElseThrow();
        assertThat(result.budget().modelRequests()).isOne();
        if (expected.equals("READ")) {
            assertThat(result.answer().category()).isEqualTo("GROUNDED");
            assertThat(after.selection().hotelId()).isEqualTo(A);
            assertThat(after.criteria()).isEqualTo(before.criteria());
            assertThat(result.budget().toolRounds()).isOne();
            assertThat(paths).hasSize(intent.equals("HOTEL_DETAIL") ? 1 : 2);
            assertThat(result.answer().facts()).extracting(x -> x.toolId().name()).containsExactly(
                    switch (intent) { case "HOTEL_DETAIL" -> "A02"; case "REVIEWS" -> "A09"; default -> "A03"; });
        } else {
            assertThat(after.selection()).isNull();
            // Both an ambiguous NAME and a question without a target require a choice.
            assertThat(result.answer().category()).isEqualTo("SELECTION_REQUIRED");
            assertThat(after.criteria()).isEqualTo(before.criteria());
            assertThat(paths).isEmpty();
        }
    }

    @Test void heldCatalogProposalPreventsSelection() {
        var agent = agent(u -> question("HOTEL_DETAIL", FIRST));
        long rev = searched(agent, "held-card");
        try (var lease = f.store.begin("held-card", rev)) {
            var old = lease.state();
            var next = old.criteria().update(patch("{\"amenityCodes\":[\"POOL\"]}", SearchCriteriaState.Origin.MODEL_PROPOSED), f.clock);
            var page = ResultSetReferences.restore("held-card", next.revision(), old.resultSet().expiresAt(), old.resultSet().entries());
            lease.commit(new ConversationState("held-card", rev + 1, old.totalMessages(), old.recentMessages(), next,
                    old.evidence(), old.lastActivity(), old.expiresAt(), null, page, List.of(), null));
        }
        turn(agent, "held-card", rev + 1, "chọn khách sạn thứ nhất");
        var after = f.store.findById("held-card").orElseThrow();
        assertThat(after.selection()).isNull();
        assertThat(after.criteria().slots().get("amenityCodes").origin()).isEqualTo(SearchCriteriaState.Origin.MODEL_PROPOSED);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"WRITE_ACTION", "EXISTING_BOOKING"})
    void reportedActionCannotSelectOrProposeAWrite(String category) {
        var agent = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"HOTEL_DETAIL\",\"target\":" + FIRST
                + ",\"unsupported\":[{\"category\":\"" + category + "\",\"span\":\"xử lý giúp\"}]}");
        var result = turn(agent, category, searched(agent, category), "xử lý giúp khách sạn thứ nhất");
        var state = f.store.findById(category).orElseThrow();
        assertThat(result.answer().category()).isNotEqualTo("GROUNDED");
        assertThat(state.selection()).isNull();
        assertThat(PublicAgentView.pendingWrite(state, f.clock)).isNull();
        assertThat(state.confirmationEvents()).isEmpty();
        assertThat(paths).isEmpty();
    }

    @Test void questionOnlyCannotEraseCriteriaToAuthorizeSelection() {
        var agent = agent(u -> "{\"action\":\"CRITERIA\",\"intent\":\"HOTEL_DETAIL\",\"target\":" + FIRST
                + ",\"slots\":{\"cityName\":{\"value\":\"Huế\",\"span\":\"Huế\",\"inferred\":false}}}");
        var result = turn(agent, "mixed", searched(agent, "mixed"), "lấy khách sạn thứ nhất ở Huế");
        assertThat(result.answer().category()).isEqualTo("NLU_CLARIFICATION");
        assertThat(f.store.findById("mixed").orElseThrow().selection()).isNull();
        assertThat(paths).isEmpty();
    }

    @Test void expiredCardDoesNotReadOrSelect() {
        var agent = agent(u -> question("HOTEL_DETAIL", FIRST));
        long rev = searched(agent, "expired-card");
        f.clock.advance(java.time.Duration.ofSeconds(300));
        assertThat(turn(agent, "expired-card", rev, "chọn khách sạn thứ nhất").answer().category()).isEqualTo("SELECTION_REQUIRED");
        assertThat(paths).isEmpty();
        assertThat(f.store.findById("expired-card").orElseThrow().selection()).isNull();
    }

    @Test void ignoredSecondReferenceOrRoomOrdinalCannotBecomeAHotel() {
        var agent = agent(u -> question("HOTEL_DETAIL", FIRST));
        for (var message : List.of("lấy thứ nhất và thứ hai", "giá phòng thứ nhất bao nhiêu",
                "chọn thứ nhất hoặc Synthetic B", "chọn khách sạn thứ nhất ở Đà Lạt")) {
            String id = UUID.randomUUID().toString();
            var result = turn(agent, id, searched(agent, id), message);
            assertThat(result.answer().category()).as(message).isIn("NLU_CLARIFICATION", "SELECTION_REQUIRED");
            assertThat(paths).isEmpty();
            assertThat(f.store.findById(id).orElseThrow().selection()).isNull();
        }
    }

    @Test void threeCardsEnforceSessionAndRevision() {
        var agent = agent(u -> null);
        searched(agent, "three");
        var state = f.store.findById("three").orElseThrow();
        var entries = new ArrayList<>(state.resultSet().entries());
        var third = new ResultSetReferences.Identity("33333333-3333-4333-8333-333333333333", "Synthetic C", 2);
        entries.add(third);
        long revision = state.criteria().revision();
        var expires = state.resultSet().expiresAt();
        assertThat(ResultSetReferences.restore("three", revision, expires, entries).resolveOne(state, f.clock, 2)).contains(third);
        assertThat(ResultSetReferences.restore("other", revision, expires, entries).resolveOne(state, f.clock, 2)).isEmpty();
        assertThat(ResultSetReferences.restore("three", revision + 1, expires, entries).resolveOne(state, f.clock, 2)).isEmpty();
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
        assertThat(f.store.findById("reset").orElseThrow().selection()).isNull();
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
