package com.example.aiagent.orchestration;

import com.example.aiagent.tools.PersonalBookings.*;
import com.example.aiagent.tools.UserBearer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;

/** The booking was sent and the conversation could not be stored: the answer still tells the truth, and the old card stays safe to use. */
class CreateBookingStoreFailureTest {
    static final Instant NOW = Instant.parse("2026-12-15T04:00:00Z");
    static final Clock AT = Clock.fixed(NOW, ZoneOffset.UTC);
    static final String A = USERS.get("A"), CF = "cf_" + "a".repeat(22), KEY = "7d7d7d7d-0000-4000-8000-000000000001";
    static final Contact CONTACT = new Contact("Nguyen Thi Sentinel", "sentinel.guest@example.test", "+84912345678");

    static PersonalState.PendingWrite pending(long revision) {
        return new PersonalState.PendingWrite(CF, "CREATE_BOOKING", null, null, revision, NOW.plusSeconds(600), "Khách sạn", "Phòng", "2026-12-20", "2026-12-22",
                "READY", null, "VND", null, new PersonalState.NewBooking(KEY, H, R, 2, 0, 1, 2, new BigDecimal("800000.50"), new BigDecimal("1600001.00"),
                        "STANDARD_24H_V1", "14:00", "Asia/Ho_Chi_Minh", 24, "OVERLAP", false));
    }
    final InMemoryConversationStore inner = new InMemoryConversationStore(AT);
    final FakePersonalBookings bookings = new FakePersonalBookings();
    RuntimeException refusal;
    final ConversationStore store = new ConversationStore() {
        public Optional<ConversationState> findById(String id) { return inner.findById(id); }
        public Lease begin(String id, long revision) { return inner.begin(id, revision); }
        public ConversationState create(String owner) { return inner.create(owner); }
        public Optional<ConversationState> findOwned(String id, String owner) { return inner.findOwned(id, owner); }
        public Lease beginOwnedMessage(String id, String owner, long revision, MessageIngress ingress) { return inner.beginOwnedMessage(id, owner, revision, ingress); }
        public Lease beginOwned(String id, String owner, long revision) {
            var lease = inner.beginOwned(id, owner, revision);
            return new Lease() {
                public ConversationState state() { return lease.state(); }
                public void commit(ConversationState state) { if (refusal != null) throw refusal; lease.commit(state); }
                public void commit(ConversationState state, BooleanSupplier cancelled) { if (refusal != null) throw refusal; lease.commit(state, cancelled); }
                public void close() { lease.close(); }
            };
        }
    };
    final PersonalBookingFlows flows = new PersonalBookingFlows(store, bookings, AT, new SimpleMeterRegistry(), true,
            (room, criteria, evidence, cancelled) -> List.of());

    String conversation() {
        var created = inner.create(A);
        try (var lease = inner.beginOwned(created.conversationId(), A, 0)) {
            var s = lease.state();
            lease.commit(new ConversationState(s.conversationId(), 1, s.totalMessages(), s.recentMessages(), s.criteria(), s.evidence(), s.lastActivity(),
                    s.expiresAt(), null, null, List.of(), null, null, PersonalState.empty().withPending(pending(1)), null));
        }
        return created.conversationId();
    }
    PublicAgentView.Conversation confirm(String id) {
        return flows.confirmCreate(A, id, 1, CF, CONTACT, "STANDARD_24H_V1", UserBearer.of(token("VALID", "A")));
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void aCreatedBookingIsReportedAndTheOldCardReturnsTheSameOne(boolean redisDown) {
        String id = conversation();
        refusal = redisDown ? new ConversationStoreUnavailable("COMMIT") : new TurnBudget.Stop("STATE_TOO_LARGE");
        var first = confirm(id);
        assertThat(first.writeResult().outcome()).isEqualTo("CREATED");
        assertThat(first.pendingWrite()).isNull();
        assertThat(inner.findById(id).orElseThrow().revision()).isEqualTo(1);

        refusal = null;
        var second = confirm(id);
        assertThat(second.writeResult().outcome()).isEqualTo("CREATED");
        assertThat(second.writeResult().paymentLink()).isEqualTo(first.writeResult().paymentLink());
        assertThat(bookings.posts).hasSize(2);
        assertThat(new HashSet<>(bookings.posts)).hasSize(1);
        assertThat(bookings.rows).hasSize(1);
    }

    @Test void anUnknownOutcomeKeepsTheOldCardOnScreen() {
        String id = conversation();
        refusal = new TurnBudget.Stop("STATE_TOO_LARGE");
        bookings.createStatus = CreateStatus.UNKNOWN; bookings.createAppliesDespiteFailure = true;
        var first = confirm(id);
        assertThat(first.writeResult().outcome()).isEqualTo("UNKNOWN");
        assertThat(first.pendingWrite().confirmationId()).isEqualTo(CF);
        refusal = null; bookings.createStatus = CreateStatus.CREATED;
        assertThat(confirm(id).writeResult().outcome()).isEqualTo("CREATED");
        assertThat(bookings.rows).hasSize(1);
    }

    @Test void theCardAndItsReceiptSurviveTheCodecAndPrintNothing() {
        var receipt = new PersonalState.WriteReceipt("cf_" + "b".repeat(22), "CREATE_BOOKING", "CREATED", null, null, NOW, "0d0d0d0d-0000-4000-8000-000000000001",
                NOW.plusSeconds(900));
        var noHold = new PersonalState.WriteReceipt("cf_" + "c".repeat(22), "CREATE_BOOKING", "CREATED", null, null, NOW, "0d0d0d0d-0000-4000-8000-000000000002", null);
        var personal = new PersonalState(List.of(), pending(3), List.of(receipt, noHold));
        var decoded = ConversationStateCodec.decode(ConversationStateCodec.encode("0".repeat(64), PersonalStateTest.state("conv-1", 3, personal)), "conv-1").state();
        assertThat(decoded.personal()).isEqualTo(personal);
        assertThat(personal.pendingWrite() + " " + personal.pendingWrite().booking() + " " + receipt + " " + CONTACT + " " + personal)
                .doesNotContain(KEY, "800000", "0d0d0d0d", "Sentinel", "+84");
    }

    /** The exact bytes the version before this feature wrote for a cancellation card and its receipt. */
    @Test void aCancellationStateKeepsItsBytesAndStillDecodes() throws Exception {
        var state = PersonalStateTest.state("conv-1", 3, PersonalStateTest.personal(3));
        String before = "{\"bookings\":[{\"bookingId\":\"0d0d0d0d-0000-4000-8000-000000000001\",\"issuedRevision\":3,\"expiresAt\":\"2026-12-14T03:10:00Z\"}],"
                + "\"pendingWrite\":{\"confirmationId\":\"cf_aaaaaaaaaaaaaaaaaaaaaa\",\"type\":\"CANCEL_BOOKING\",\"bookingId\":\"0d0d0d0d-0000-4000-8000-000000000001\","
                + "\"fingerprint\":\"CANCELLABLE_FULL_REFUND_REQUEST|1600000|-\",\"revision\":3,\"expiresAt\":\"2026-12-14T03:05:00Z\",\"hotelName\":\"Khách sạn tổng hợp\","
                + "\"roomName\":\"Phòng tổng hợp\",\"checkIn\":\"2026-12-25\",\"checkOut\":\"2026-12-27\",\"outcome\":\"CANCELLABLE_FULL_REFUND_REQUEST\","
                + "\"refundAmount\":\"1600000.00\",\"currency\":\"VND\",\"freeCancellationUntil\":\"2026-12-24T03:00:00Z\"},"
                + "\"receipts\":[{\"confirmationId\":\"cf_bbbbbbbbbbbbbbbbbbbbbb\",\"type\":\"CANCEL_BOOKING\",\"outcome\":\"CANCELLED\",\"refundAmount\":null,\"currency\":null,"
                + "\"at\":\"2026-12-14T03:00:00Z\"}]}";
        String encoded = ConversationStateCodec.encode("0".repeat(64), state);
        assertThat(encoded).contains("\"personal\":" + before);
        assertThat(ConversationStateCodec.decode(encoded, "conv-1").state().personal()).isEqualTo(state.personal());
    }
}
