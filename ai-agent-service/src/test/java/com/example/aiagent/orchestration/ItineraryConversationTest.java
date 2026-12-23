package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.itinerary.FakePlaces;
import com.example.aiagent.itinerary.GeneticPlanner;
import com.example.aiagent.itinerary.ItineraryPlanner;
import com.example.aiagent.itinerary.ItineraryService;
import com.example.aiagent.itinerary.Pace;
import com.example.aiagent.itinerary.PlanRequest;
import com.example.aiagent.itinerary.PlannerWeights;
import com.example.aiagent.itinerary.PlanningRejected;
import com.example.aiagent.itinerary.Rejections;
import com.example.aiagent.itinerary.Theme;
import com.example.aiagent.itinerary.TripCatalog;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.model.ProviderException;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Itinerary conversations through the real orchestrator and planner, over in-memory place data. */
class ItineraryConversationTest {

    private static final String REQUEST = "Lên lịch trình 3 ngày ở Đà Lạt từ 10/1/2027";

    private final OrchestrationTest base = new OrchestrationTest();
    private final FakePlaces places = new FakePlaces().city().sight("Chùa Linh Phước", Theme.RELIGIOUS, 1, 1).sight("Ga Đà Lạt", Theme.LANDMARK, 0.5, 0.2);
    private final FakeTripCatalog catalog = new FakeTripCatalog();
    private final List<PlanRequest> planned = new ArrayList<>();
    private final List<String> prompts = new ArrayList<>();
    private final AtomicInteger modelCalls = new AtomicInteger();
    private final ItineraryService service = new ItineraryService(places, new GeneticPlanner.Settings(30, 20, 0.2, 10, Duration.ofSeconds(1)), PlannerWeights.DEFAULT);
    private ItineraryPlanner planner = (request, budget) -> {
        planned.add(request);
        return service.plan(request, budget);
    };
    private AgentOrchestrator agent;
    private long revision;

    @BeforeEach
    void start() throws Exception {
        base.start();
        agent = agent(false, (request, control) -> {
            throw new AssertionError("no model in deterministic mode");
        });
    }

    @AfterEach
    void close() throws Exception {
        service.close();
        base.close();
    }

    private AgentOrchestrator agent(boolean hybrid, LlmProviderAdapter provider) {
        var limits = hybrid ? OrchestrationTest.limits().withNlu(AgentProperties.Nlu.HYBRID) : OrchestrationTest.limits();
        ItineraryPlanner delegate = (request, budget) -> planner.plan(request, budget);
        var flow = new ItineraryFlow(delegate, places, catalog, base.clock, hybrid, base.meters);
        var created = new AgentOrchestrator(limits, (request, control) -> {
            modelCalls.incrementAndGet();
            prompts.add(((UserMessage) request.messages().getLast()).singleText());
            return provider.generate(request, control);
        }, base.registry, base.store, base.clock, base.meters, null, 4, true, true, flow);
        base.agents.add(created);
        return created;
    }

    private AgentOrchestrator model(String answer) {
        return agent(true, (request, control) -> OrchestrationTest.text(answer));
    }

    private AgentOrchestrator.Result say(String message) {
        var result = agent.turnVietnameseWithContext("trip", revision, message, new AtomicBoolean());
        revision = result.stateRevision();
        return result;
    }

    private ConversationState state() {
        return base.store.findById("trip").orElseThrow();
    }

    private ItineraryState.Draft draft() {
        return state().itinerary().draft();
    }

    private List<String> stops() {
        return draft().plan().days().stream().flatMap(d -> d.stops().stream()).map(s -> s.name()).toList();
    }

    private void criteria(String json) {
        var state = base.store.findById("trip").orElse(null);
        try (var lease = base.store.begin("trip", state == null ? 0 : state.revision())) {
            var old = lease.state();
            lease.commit(new ConversationState(old.conversationId(), old.revision() + 1, old.totalMessages(), old.recentMessages(),
                    old.criteria().update(OrchestrationTest.patch(json, SearchCriteriaState.Origin.USER_PROVIDED), base.clock), old.evidence(), old.lastActivity(),
                    old.expiresAt(), old.selection(), old.resultSet(), old.confirmationEvents(), old.lastConfirmationAt(), null, old.personal(), old.itinerary()));
            revision = old.revision() + 1;
        }
    }

    private void select(String hotelId) {
        try (var lease = base.store.begin("trip", revision)) {
            var old = lease.state();
            var target = SelectedTarget.restore("trip", "evidence", hotelId, null, old.criteria().revision(), old.criteria().revision(), base.clock.instant());
            lease.commit(new ConversationState(old.conversationId(), old.revision() + 1, old.totalMessages(), old.recentMessages(), old.criteria(), old.evidence(),
                    old.lastActivity(), old.expiresAt(), target, old.resultSet(), old.confirmationEvents(), old.lastConfirmationAt(), null, old.personal(), old.itinerary()));
            revision = old.revision() + 1;
        }
    }

    // ------------------------------------------------------------------ a new itinerary
    @Test
    void plansACompleteRequest() {
        var result = say(REQUEST + ", thích thiên nhiên, đi thong thả");

        assertThat(result.answer().category()).isEqualTo("ITINERARY");
        assertThat(result.semantics().status()).isEqualTo(ResponseSemantics.Status.ANSWER);
        var request = planned.getFirst();
        assertThat(request.startDate()).isEqualTo("2027-01-10");
        assertThat(request.endDate()).isEqualTo("2027-01-12");
        assertThat(request.pace()).isEqualTo(Pace.RELAXED);
        assertThat(request.interests()).containsExactly(Theme.NATURE);
        assertThat(request.base().label()).isEqualTo("Đà Lạt");
        assertThat(result.answer().message()).startsWith("Lịch trình 3 ngày ở Đà Lạt, từ 10/01/2027 đến 12/01/2027, nhịp thong thả: "
                + draft().plan().totals().sights() + " điểm tham quan").contains("Mở để chỉnh và lưu");
        assertThat(modelCalls).hasValue(0);
        assertThat(state().criteria().slots()).as("hotel criteria are not touched").isEmpty();
    }

    @Test
    void asksForTheStartDateAndPlansOnceItIsGiven() {
        var question = say("lập lịch trình 3 ngày ở Huế");
        assertThat(question.answer().category()).isEqualTo("NEED_ITINERARY_DETAILS");
        assertThat(question.semantics().status()).isEqualTo(ResponseSemantics.Status.CLARIFICATION);
        assertThat(question.answer().message()).isEqualTo("Bạn bắt đầu đi từ ngày nào?");
        assertThat(planned).isEmpty();
        assertThat(draft()).isNull();

        assertThat(say("từ 10/1/2027").answer().category()).isEqualTo("ITINERARY");
        assertThat(draft().destination()).isEqualTo("Huế");
        assertThat(draft().plan().days()).hasSize(3);
    }

    @Test
    void asksForTheDestinationAndAcceptsABareName() {
        assertThat(say("lên lịch trình giúp mình").answer().message()).isEqualTo("Bạn muốn đi đâu? Bạn cho mình biết cả ngày bắt đầu và số ngày nhé.");
        assertThat(say("Bảo Lộc").answer().message()).isEqualTo("Bạn bắt đầu đi từ ngày nào và đi mấy ngày?");
        assertThat(say("10/1/2027").answer().message()).isEqualTo("Bạn đi mấy ngày?");
        assertThat(say("2 ngày").answer().category()).isEqualTo("ITINERARY");
        assertThat(draft().destination()).isEqualTo("Bảo Lộc");
    }

    @ParameterizedTest
    @ValueSource(strings = {"lịch trình Đà Lạt 1/1/2020 2 ngày", "lịch trình Đà Lạt từ 10/1/2027 đến 20/1/2027", "lịch trình một tuần ở Đà Lạt từ 10/1/2027",
            "lịch trình 3 ngày ở Đà Lạt tháng sau", "lịch trình 3 ngày ở Pleiku từ 10/1/2027", "lịch trình 3 ngày ở Atlantis từ 10/1/2027", "lịch trình 3 ngày ở Đà Nẵng và Huế từ 10/1/2027"})
    void asksInsteadOfPlanningWhenAValueCannotBeUsed(String message) {
        var result = say(message);
        assertThat(result.answer().category()).isEqualTo("NEED_ITINERARY_DETAILS");
        assertThat(result.answer().message()).isNotBlank();
        assertThat(planned).isEmpty();
    }

    @Test
    void asksWhichPlaceIsMeantAndContinuesWithTheAnswer() {
        places.sight("Chùa Linh Sơn", Theme.RELIGIOUS, 1, 2).sight("Chùa Linh Sơn Cổ Tự", Theme.RELIGIOUS, 2, 1).sight("Thiền viện Linh Sơn", Theme.RELIGIOUS, 2, 2);
        var question = say(REQUEST + ", nhất định phải ghé Linh Sơn và Ga Đà Lạt");
        assertThat(question.answer().category()).isEqualTo("NEED_ITINERARY_DETAILS");
        assertThat(question.answer().message()).contains("1. ", "2. ", "Chùa Linh Sơn Cổ Tự", "Thiền viện Linh Sơn");
        assertThat(planned).isEmpty();

        assertThat(say("Thiền viện Linh Sơn").answer().category()).isEqualTo("ITINERARY");
        assertThat(planned.getFirst().mustVisit()).containsExactly(FakePlaces.id("Thiền viện Linh Sơn"), FakePlaces.id("Ga Đà Lạt"));
        assertThat(planned.getFirst().dayCount()).isEqualTo(3);
    }

    @Test
    void saysWhichRequestedPlaceIsUnknownAndNeverShowsItAsAStop() {
        var result = say(REQUEST + ", phải ghé Lâu đài Mây");
        assertThat(result.answer().message()).contains("Mình không tìm thấy điểm tham quan \"Lâu đài Mây\" quanh đây.");
        assertThat(stops()).doesNotContain("Lâu đài Mây");
        assertThat(planned.getFirst().mustVisit()).isEmpty();
    }

    @Test
    void findsAPlaceOutsideTheTopCandidatesByName() {
        var id = UUID.randomUUID();
        catalog.named.add(new TripCatalog.NamedPlace(id, "Hầm rượu Cầu Đất", false, FakeTripCatalog.CENTRE));
        planner = (request, budget) -> {
            planned.add(request);
            return service.plan(request.with(request.endDate(), request.pace(), request.interests(), java.util.Set.of(), request.excluded(), true), budget);
        };
        say(REQUEST + ", phải ghé hầm rượu Cầu Đất");
        assertThat(planned.getFirst().mustVisit()).containsExactly(id);
    }

    // ------------------------------------------------------------------ context reuse
    @Test
    void reusesTheSelectedHotelAndTheConfirmedDates() {
        criteria("{\"cityName\":\"Đà Nẵng\",\"checkIn\":\"2027-01-10\",\"checkOut\":\"2027-01-12\"}");
        catalog.hotels.put(OrchestrationTest.H, new TripCatalog.Hotel("Khách sạn Sông Hàn", "Đà Nẵng", FakeTripCatalog.CENTRE));
        select(OrchestrationTest.H);

        var result = say("lên lịch trình cho mình");

        assertThat(result.answer().category()).isEqualTo("ITINERARY");
        assertThat(planned.getFirst().base().label()).isEqualTo("Khách sạn Sông Hàn");
        assertThat(planned.getFirst().startDate()).isEqualTo("2027-01-10");
        assertThat(planned.getFirst().endDate()).isEqualTo("2027-01-12");
        assertThat(result.answer().message()).contains("Khách sạn Sông Hàn", "ngày lưu trú bạn đã chọn", "10/01/2027");
    }

    @Test
    void doesNotUseAHotelInAnotherCity() {
        criteria("{\"cityName\":\"Đà Nẵng\"}");
        catalog.hotels.put(OrchestrationTest.H, new TripCatalog.Hotel("Khách sạn Sông Hàn", "Đà Nẵng", FakeTripCatalog.CENTRE));
        select(OrchestrationTest.H);
        var result = say("lên lịch trình 2 ngày ở Huế từ 10/1/2027");
        assertThat(planned.getFirst().base().label()).isEqualTo("Huế");
        assertThat(result.answer().message()).doesNotContain("Sông Hàn");
    }

    @Test
    void fallsBackToTheCentreWhenTheHotelCannotBeRead() {
        criteria("{\"cityName\":\"Đà Nẵng\"}");
        select(OrchestrationTest.H);
        assertThat(say("lên lịch trình 2 ngày từ 10/1/2027").answer().message()).contains("chưa đọc được khách sạn", "Mình dùng điểm đến Đà Nẵng");
        assertThat(planned.getFirst().base().label()).isEqualTo("Đà Nẵng");
    }

    // ------------------------------------------------------------------ adjustments
    @Test
    void removesAPlaceForGood() {
        say(REQUEST + ", phải ghé chùa Linh Phước");
        assertThat(stops()).contains("Chùa Linh Phước");

        say("bỏ chùa Linh Phước");
        assertThat(stops()).doesNotContain("Chùa Linh Phước");
        say("đi dày đặc hơn");
        assertThat(draft().request().pace()).isEqualTo(Pace.PACKED);
        assertThat(stops()).doesNotContain("Chùa Linh Phước");
        assertThat(draft().request().excluded()).contains(FakePlaces.id("Chùa Linh Phước"));
    }

    @Test
    void leavesTheDraftAloneWhenThePlaceIsNotInIt() {
        say(REQUEST);
        var before = draft();
        var result = say("bỏ Lâu đài Mây");
        assertThat(result.answer().message()).contains("không có \"Lâu đài Mây\"");
        assertThat(draft()).isEqualTo(before);
        assertThat(planned).hasSize(1);
    }

    @Test
    void changesDaysPaceInterestsAndMeals() {
        say(REQUEST);
        say("đổi thành 4 ngày");
        assertThat(draft().plan().days()).hasSize(4);
        say("bớt 1 ngày");
        assertThat(draft().plan().days()).hasSize(3);
        say("đi thong thả hơn");
        say("thích biển hơn");
        say("không cần bữa ăn");
        assertThat(draft().request().pace()).isEqualTo(Pace.RELAXED);
        assertThat(draft().request().interests()).containsExactly(Theme.BEACH);
        assertThat(draft().request().meals()).isFalse();
        assertThat(draft().request().startDate()).isEqualTo("2027-01-10");
        assertThat(say("đổi thành 9 ngày").answer().category()).isEqualTo("NEED_ITINERARY_DETAILS");
        assertThat(draft().plan().days()).hasSize(3);
    }

    @Test
    void addsAPlaceAndAsksWhenItsNameIsAmbiguous() {
        places.sight("Đồi chè A", Theme.NATURE, 3, 3).sight("Đồi chè B", Theme.NATURE, 3, 2);
        say(REQUEST);
        say("thêm Ga Đà Lạt");
        assertThat(draft().request().mustVisit()).containsExactly(FakePlaces.id("Ga Đà Lạt"));
        var kept = draft();
        assertThat(say("thêm đồi chè").answer().message()).contains("1. Đồi chè A", "2. Đồi chè B");
        assertThat(draft()).isEqualTo(kept);
        say("2");
        assertThat(draft().request().mustVisit()).containsExactly(FakePlaces.id("Ga Đà Lạt"), FakePlaces.id("Đồi chè B"));
    }

    @Test
    void startsANewItineraryForAnotherDestination() {
        say(REQUEST);
        say("bỏ chùa Linh Phước");
        say("lên lịch trình 2 ngày ở Huế từ 20/1/2027");
        assertThat(draft().destination()).isEqualTo("Huế");
        assertThat(draft().request().excluded()).isEmpty();
    }

    @Test
    void aQuestionAboutANewItineraryIsNotAnsweredOnTheOldDraft() {
        say(REQUEST);
        assertThat(say("lên lịch trình 9 ngày ở Huế từ 20/1/2027").answer().category()).isEqualTo("NEED_ITINERARY_DETAILS");
        assertThat(draft().destination()).isEqualTo("Đà Lạt");
        say("2 ngày");
        assertThat(draft().destination()).isEqualTo("Huế");
        assertThat(draft().request().startDate()).isEqualTo("2027-01-20");
        assertThat(draft().plan().days()).hasSize(2);
    }

    @Test
    void neverSavesATrip() {
        say(REQUEST);
        var before = draft();
        var result = say("lưu lịch trình này");
        assertThat(result.answer().message()).contains("không tự lưu", "Mở để chỉnh và lưu");
        assertThat(draft()).isEqualTo(before);
        assertThat(base.http).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tìm khách sạn ở Đà Nẵng", "bỏ giới hạn giá", "thêm hồ bơi", "đặt phòng này", "phòng này còn trống không"})
    void keepsHotelMessagesInTheHotelFlowAndTheDraftInTheConversation(String message) {
        say(REQUEST);
        var before = draft();
        var result = say(message);
        assertThat(result.answer().category()).doesNotContain("ITINERARY");
        assertThat(draft()).isEqualTo(before);
    }

    @Test
    void takesAnAmbiguousChangeOnlyRightAfterAnItineraryTurn() {
        say(REQUEST);
        say("thêm 1 ngày");
        assertThat(draft().plan().days()).hasSize(4);
        say("Tìm khách sạn ở Đà Nẵng");
        assertThat(say("thêm 1 ngày").answer().category()).doesNotContain("ITINERARY");
        assertThat(draft().plan().days()).hasSize(4);
        assertThat(say("bỏ chùa Linh Phước").answer().category()).isEqualTo("ITINERARY");
    }

    @Test
    void asksForTheNewDateWhenTheTripIsMoved() {
        say(REQUEST);
        var result = say("dời lịch trình muộn hơn 2 ngày");
        assertThat(result.answer().category()).isEqualTo("NEED_ITINERARY_DETAILS");
        assertThat(draft().plan().days()).hasSize(3);
        assertThat(say("đổi lịch trình sang từ 12/1/2027").answer().category()).isEqualTo("ITINERARY");
        assertThat(draft().request().startDate()).isEqualTo("2027-01-12");
        assertThat(draft().plan().days()).hasSize(3);
    }

    // ------------------------------------------------------------------ failures
    @ParameterizedTest
    @EnumSource(value = PlanningRejected.Code.class, names = "MALFORMED_JSON", mode = EnumSource.Mode.EXCLUDE)
    void turnsPlannerFailuresIntoSafeAnswers(PlanningRejected.Code code) {
        planner = (request, budget) -> {
            throw Rejections.of(code);
        };
        var result = say(REQUEST);
        boolean transientFailure = code == PlanningRejected.Code.PLANNER_BUSY || code == PlanningRejected.Code.PLACES_UNAVAILABLE;
        assertThat(result.answer().category()).isEqualTo(transientFailure ? "ITINERARY_UNAVAILABLE" : "NEED_ITINERARY_DETAILS");
        assertThat(RetryClassification.turn(result.answer().category(), result.semantics().status().name(), result.semantics().errors())).isEqualTo(transientFailure);
        assertThat(result.answer().message()).doesNotContain(code.name());
        assertThat(draft()).isNull();
    }

    @Test
    void aFailedPlaceReadKeepsThePreviousDraft() {
        say(REQUEST);
        var before = draft();
        places.unavailable = true;
        assertThat(say("đổi thành 4 ngày").answer().category()).isEqualTo("ITINERARY_UNAVAILABLE");
        assertThat(draft()).isEqualTo(before);
        catalog.down = true;
        assertThat(say("lịch trình 2 ngày ở Huế từ 10/1/2027").answer().category()).isEqualTo("ITINERARY_UNAVAILABLE");
    }

    @Test
    void stopsAtTheTurnDeadlineWithoutAnItinerary() {
        var limits = OrchestrationTest.limits(3, 6, 6, 2, Duration.ofMillis(700));
        ItineraryPlanner stuck = (request, budget) -> {
            assertThat(budget).isLessThan(Duration.ofMillis(700));
            try {
                Thread.sleep(5000);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            }
            throw Rejections.of(PlanningRejected.Code.PLANNER_BUSY);
        };
        agent = new AgentOrchestrator(limits, (request, control) -> null, base.registry, base.store, base.clock, base.meters, null, 4, true, true,
                new ItineraryFlow(stuck, places, catalog, base.clock, false, base.meters));
        base.agents.add(agent);
        var result = say(REQUEST);
        assertThat(result.answer().category()).isEqualTo("TURN_TIMEOUT");
        assertThat(RetryClassification.turn("TURN_TIMEOUT", result.semantics().status().name(), result.semantics().errors())).isTrue();
        assertThat(result.stateRevision()).isZero();
    }

    // ------------------------------------------------------------------ language model
    @Test
    void usesTheModelOnceForWordsTheRulesDoNotKnow() {
        agent = model("{\"destination\":{\"span\":\"Đà Lạt\"},\"days\":{\"value\":2,\"span\":\"2 ngày\"},\"pace\":{\"value\":\"RELAXED\",\"span\":\"lang thang cho chill\"},"
                + "\"interests\":[{\"theme\":\"VIEWPOINT\",\"span\":\"ngồi nhìn đồi\"},{\"theme\":\"BEACH\",\"span\":\"bãi biển đẹp\"}],\"include\":[{\"span\":\"Lâu đài Mây\"}]}");
        say("lịch trình 2 ngày ở Đà Lạt từ 10/1/2027, lang thang cho chill, ngồi nhìn đồi, gọi mình 0912345678");
        assertThat(modelCalls).hasValue(1);
        assertThat(planned.getFirst().pace()).isEqualTo(Pace.RELAXED);
        assertThat(planned.getFirst().interests()).as("a theme whose words are not in the message is dropped").containsExactly(Theme.VIEWPOINT);
        assertThat(planned.getFirst().mustVisit()).isEmpty();
        assertThat(state().recentMessages().getLast().text()).as("an invented name never reaches the answer").doesNotContain("Lâu đài Mây");
        assertThat(prompts.getFirst()).doesNotContain("0912345678");
    }

    @Test
    void doesNotCallTheModelForASentenceTheRulesUnderstand() {
        agent = model("{}");
        assertThat(say(REQUEST).answer().category()).isEqualTo("ITINERARY");
        say("đi thong thả hơn");
        assertThat(modelCalls).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "[]", "{\"itinerary\":[]}", "{\"days\":{\"value\":\"2\",\"span\":\"2 ngày\"}}", "{\"pace\":{\"value\":\"FAST\",\"span\":\"nhanh\"}}"})
    void ignoresAMalformedModelAnswer(String answer) {
        agent = model(answer);
        assertThat(say("lịch trình 2 ngày ở Đà Lạt từ 15/1/2027 lang thang cho chill").answer().category()).isEqualTo("ITINERARY");
        assertThat(planned.getFirst().startDate()).isEqualTo("2027-01-15");
        assertThat(planned.getFirst().dayCount()).isEqualTo(2);
        assertThat(modelCalls).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource(value = ProviderException.Category.class, names = {"TIMEOUT", "QUOTA_EXCEEDED", "UNAVAILABLE", "DISABLED"})
    void plansWithoutTheModelWhenItFails(ProviderException.Category category) {
        agent = agent(true, (request, control) -> {
            throw new ProviderException(category);
        });
        assertThat(say("lịch trình 2 ngày ở Đà Lạt từ 15/1/2027 lang thang cho chill").answer().category()).isEqualTo("ITINERARY");
        assertThat(modelCalls).hasValue(1);
    }

    // ------------------------------------------------------------------ switch and storage
    @Test
    void answersAsBeforeWhenSwitchedOff() {
        var off = new AgentOrchestrator(OrchestrationTest.limits(), (request, control) -> null, base.registry, base.store, base.clock, base.meters);
        base.agents.add(off);
        var result = off.turnVietnameseWithContext("off", 0, REQUEST, new AtomicBoolean());
        assertThat(result.answer().category()).doesNotContain("ITINERARY");
        assertThat(base.store.findById("off").map(ConversationState::itinerary)).isEmpty();
        assertThat(planned).isEmpty();
    }

    @Test
    void survivesStorageWithinTheSizeLimit() {
        places.sight("Đồi chè A", Theme.NATURE, 3, 3).sight("Đồi chè B", Theme.NATURE, 3, 2);
        say("Lên lịch trình 5 ngày ở Đà Lạt từ 10/1/2027, đi dày đặc, thích thiên nhiên");
        say("thêm đồi chè");
        var state = state();
        assertThat(state.itinerary().pending()).isNotNull();
        String stored = ConversationStateCodec.encode("a".repeat(64), state);
        assertThat(stored.length()).isLessThan(100_000).isLessThan(RedisConversationStore.MAX_STATE_BYTES);
        var restored = ConversationStateCodec.decode(stored, "trip").state();
        assertThat(restored.itinerary()).isEqualTo(state.itinerary());
        assertThat(restored).isEqualTo(state);
        assertThat(stored.toLowerCase()).doesNotContain("bearer", "authorization");
    }

    @Test
    void readsStatesStoredBeforeItinerariesExisted() {
        criteria("{\"cityName\":\"Đà Nẵng\"}");
        String stored = ConversationStateCodec.encode("a".repeat(64), state());
        assertThat(stored).doesNotContain("itinerary");
        assertThat(ConversationStateCodec.decode(stored, "trip").state().itinerary()).isNull();
    }

    @Test
    void publishesTheDraftWithItsRequest() throws Exception {
        say(REQUEST);
        var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(PublicAgentView.snapshot(state(), "SNAPSHOT", base.clock));
        assertThat(json.path("itinerary").path("request").path("startDate").asText()).isEqualTo("2027-01-10");
        assertThat(json.path("itinerary").path("plan").path("days")).hasSize(3);
        say("bỏ chùa Linh Phước");
        assertThat(PlanRequest.fromJson(json.path("itinerary").path("request"))).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Quảng trường Lâm Viên", "Ngôi nhà quái dị", "Vườn quốc gia Bidoup", "Chợ đêm Đà Lạt"})
    void removesAStopWhoseNameLooksLikeOtherWords(String name) {
        places.sight(name, Theme.LANDMARK, 0.2, 0.1);
        say(REQUEST);
        say("thêm " + name);
        assertThat(stops()).contains(name);
        assertThat(say("bỏ " + name).answer().category()).isEqualTo("ITINERARY");
        assertThat(stops()).doesNotContain(name);
    }

    @Test
    void aRefusedMessageStaysRefusedWithAKnownName() {
        places.sight("Quảng trường Lâm Viên", Theme.LANDMARK, 0.2, 0.1);
        say(REQUEST);
        say("thêm Quảng trường Lâm Viên");
        assertThat(say("bỏ qua Quảng trường Lâm Viên").answer().category()).doesNotContain("ITINERARY");
        assertThat(stops()).contains("Quảng trường Lâm Viên");
    }
}
