package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
import static org.assertj.core.api.Assertions.*;

/** "đồng ý, đặt đi" typed under a booking card: the words book nothing, and the answer says how to get the card back. */
class BookingCardTypedAgreementTest {
    private static final String ID = "agreement", AGREED = "đồng ý, đặt đi";
    private static final String BOOK = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"unsupported\":[{\"span\":\"đặt đi\",\"category\":\"WRITE_ACTION\"}]}";
    private static final String BEACH = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"unsupported\":[{\"span\":\"gần biển\",\"category\":\"DISTANCE\"}]}";
    private final OrchestrationTest f = new OrchestrationTest();
    @BeforeEach void start() throws Exception { f.start(); }
    @AfterEach void close() throws Exception { f.close(); }

    private static AgentProperties limits(boolean booking) {
        var p = OrchestrationTest.limits();
        return new AgentProperties(p.enabled(), p.provider(), p.modelId(), p.apiKeyEnvironmentVariable(), p.modelTimeout(), p.toolTimeout(), p.turnDeadline(),
                p.httpAttempts(), p.toolProposals(), p.modelRequests(), p.toolRounds(), p.automaticRetries(), p.logPayloads(), p.nlu(), p.conversationStore(),
                new AgentProperties.Write(true, booking));
    }
    /** A conversation whose last turn left a card of this type. */
    private void card(String type, int seconds) {
        try (var lease = f.store.begin(ID, 0)) {
            var s = lease.state();
            var booking = type.equals("CREATE_BOOKING") ? new PersonalState.NewBooking("7d7d7d7d-0000-4000-8000-000000000001", H, R, 2, 0, 1, 2, new BigDecimal("800000"),
                    new BigDecimal("1600000"), "STANDARD_24H_V1", "14:00", "Asia/Ho_Chi_Minh", 24, "NONE", false) : null;
            var card = new PersonalState.PendingWrite("cf_" + "a".repeat(22), type, booking == null ? H : null, booking == null ? "x" : null, 1,
                    f.clock.instant().plusSeconds(seconds), "Khách sạn", "Phòng", "2026-12-20", "2026-12-22", booking == null ? "CANCELLABLE_NO_CHARGE" : "READY",
                    null, "VND", null, booking);
            lease.commit(new ConversationState(ID, 1, 2, List.of(new ConversationState.Message(true, "Yêu cầu: Đặt trong chat"), new ConversationState.Message(false, "Thẻ")),
                    s.criteria(), s.evidence(), f.clock.instant(), s.expiresAt(), s.selection(), s.resultSet(), s.confirmationEvents(), s.lastConfirmationAt(), null,
                    PersonalState.of(null).withPending(card), s.itinerary()));
        }
    }
    private String answer(String draft, boolean booking, String sentence) {
        var result = f.hybridV4(u -> draft, limits(booking)).turnVietnameseWithContext(ID, 1, sentence, new AtomicBoolean());
        assertThat(result.answer().category()).isEqualTo("UNSUPPORTED");
        assertThat(result.stateRevision()).isEqualTo(2);
        var state = f.store.findById(ID).orElseThrow();
        var card = PersonalState.of(state.personal()).pendingWrite();
        assertThat(card == null || !card.live(state, f.clock)).as("the card can no longer be confirmed").isTrue();
        return result.answer().message();
    }

    @Test void theAnswerLeadsBackToTheCard() {
        card("CREATE_BOOKING", 600);
        assertThat(answer(BOOK, true, AGREED)).isEqualTo("Mình không đặt phòng qua tin nhắn. Thẻ xác nhận vừa rồi đã đóng; bạn tìm và chọn lại phòng, "
                + "bấm \"Đặt trong chat\" để mở thẻ mới, rồi bấm nút trên thẻ để đặt.");
    }
    @Test void withoutABookingCardTheAnswerStaysAsItWas() {
        card("CREATE_BOOKING", 600);
        assertThat(answer(BOOK, false, AGREED)).as("booking in the chat is off").startsWith("Mình chưa hỗ trợ đặt, hủy hoặc thanh toán");
    }
    @Test void aCancellationCardIsNotABookingCard() {
        card("CANCEL_BOOKING", 300);
        assertThat(answer(BOOK, true, AGREED)).startsWith("Mình chưa hỗ trợ đặt, hủy hoặc thanh toán");
    }
    @Test void anExpiredCardIsNotMentioned() {
        card("CREATE_BOOKING", 0);
        assertThat(answer(BOOK, true, AGREED)).startsWith("Mình chưa hỗ trợ đặt, hủy hoặc thanh toán");
    }
    @Test void anotherUnsupportedWishKeepsItsOwnAnswer() {
        card("CREATE_BOOKING", 600);
        assertThat(answer(BEACH, true, "gần biển")).startsWith("Mình chưa hỗ trợ khoảng cách/vị trí");
    }
}
