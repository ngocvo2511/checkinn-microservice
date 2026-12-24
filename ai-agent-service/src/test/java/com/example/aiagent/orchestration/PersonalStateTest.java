package com.example.aiagent.orchestration;

import com.example.aiagent.tools.UserBearer;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 8 storage and isolation invariants: personal state round-trips through the Redis codec without any credential,
 * a state stored before Phase 8 still decodes, references are conversation-scoped and expire, and no NLU/model code can
 * reach the personal commands or the write.
 */
class PersonalStateTest {
    static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final String BOOKING = "0d0d0d0d-0000-4000-8000-000000000001";

    static ConversationState state(String id, long revision, PersonalState personal) {
        return new ConversationState(id, revision, 2, List.of(new ConversationState.Message(true, "Yêu cầu: Đơn của tôi")),
                SearchCriteriaState.empty(), List.of(), NOW, NOW.plus(Duration.ofMinutes(30)), null, null, List.of(), null, null, personal, null);
    }
    static PersonalState personal(long revision) {
        var pending = new PersonalState.PendingWrite("cf_" + "a".repeat(22), "CANCEL_BOOKING", BOOKING, "CANCELLABLE_FULL_REFUND_REQUEST|1600000|-",
                revision, NOW.plusSeconds(300), "Khách sạn tổng hợp", "Phòng tổng hợp", "2026-12-25", "2026-12-27", "CANCELLABLE_FULL_REFUND_REQUEST",
                new BigDecimal("1600000.00"), "VND", NOW.plus(Duration.ofDays(10)));
        var receipt = new PersonalState.WriteReceipt("cf_" + "b".repeat(22), "CANCEL_BOOKING", "CANCELLED", null, null, NOW);
        return new PersonalState(List.of(new PersonalState.BookingRef(BOOKING, revision, NOW.plusSeconds(600))), pending, List.of(receipt));
    }

    @Test void personalStateRoundTripsThroughTheCodecWithoutACredential() {
        var bearer = UserBearer.of("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJzeW50aGV0aWMifQ.c3ludGhldGljLXNpZ25hdHVyZQ");
        var original = state("conv-1", 3, personal(3));
        String encoded = ConversationStateCodec.encode("0".repeat(64), original);
        var decoded = ConversationStateCodec.decode(encoded, "conv-1").state();
        assertThat(decoded.personal()).isEqualTo(original.personal());
        assertThat(encoded).doesNotContain("eyJ").doesNotContain("Bearer");
        assertThat(CredentialLeakDetector.noCredential(encoded)).isTrue();
        assertThat(bearer.toString()).isEqualTo("UserBearer[redacted]");
        assertThat(String.valueOf(decoded.personal())).doesNotContain(BOOKING).doesNotContain("1600000");
    }

    @Test void aStateStoredBeforePhase8DecodesWithoutPersonalStateAndKeepsItsBytes() {
        var legacy = state("conv-2", 1, null);
        String encoded = ConversationStateCodec.encode("0".repeat(64), legacy);
        assertThat(encoded).doesNotContain("\"personal\"");
        assertThat(ConversationStateCodec.decode(encoded, "conv-2").state().personal()).isNull();
    }

    @Test void referencesAreConversationScopedAndExpire() {
        var p = personal(3);
        var state = state("conv-3", 3, p);
        String ref = PersonalState.reference("conv-3", p.bookings().getFirst());
        assertThat(p.resolve(state, ref, CLOCK)).contains(BOOKING);
        assertThat(p.resolve(state("conv-other", 3, p), ref, CLOCK)).as("another conversation").isEmpty();
        assertThat(p.resolve(state, ref, Clock.fixed(NOW.plusSeconds(601), ZoneOffset.UTC))).as("expired").isEmpty();
        assertThat(p.resolve(state, "ref_" + "x".repeat(32), CLOCK)).isEmpty();
    }

    @Test void pendingWriteIsLiveOnlyAtItsRevisionAndBeforeExpiry() {
        var p = personal(3);
        assertThat(p.pendingWrite().live(state("c", 3, p), CLOCK)).isTrue();
        assertThat(p.pendingWrite().live(state("c", 4, p), CLOCK)).as("any newer turn").isFalse();
        assertThat(p.pendingWrite().live(state("c", 3, p), Clock.fixed(NOW.plusSeconds(300), ZoneOffset.UTC))).isFalse();
    }

    @Test void receiptsAreBoundedAndClearThePendingWrite() {
        var p = personal(3);
        for (int i = 0; i < 20; i++) p = p.withReceipt(new PersonalState.WriteReceipt("cf_" + String.format("%022d", i), "CANCEL_BOOKING", "CANCELLED", null, null, NOW));
        assertThat(p.receipts()).hasSize(PersonalState.MAX_RECEIPTS);
        assertThat(p.pendingWrite()).isNull();
    }

    /** No path from text or model output to a personal command or the write: NLU/model code never names them. */
    @Test void nluAndModelCodeCannotReachPersonalCommands() throws Exception {
        var main = Path.of("src/main/java/com/example/aiagent");
        for (String pkg : List.of("nlu", "model")) {
            try (var files = Files.walk(main.resolve(pkg))) {
                for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    String text = Files.readString(file);
                    assertThat(text).as(file.toString()).doesNotContain("PersonalBooking", "CANCEL_BOOKING", "CANCEL_PREVIEW", "MY_BOOKINGS",
                            "BOOKING_DETAIL", "UserBearer", "confirmCancel");
                }
            }
        }
        for (var intent : com.example.aiagent.nlu.HybridExtraction.Intent.values())
            if (intent.question()) assertThat(ReadType.valueOf(intent.name()).personal()).as(intent.name()).isFalse();
        // The only caller of the write is the confirmation command.
        try (var files = Files.walk(main)) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file);
                if (text.contains("bookings.cancel(")) assertThat(file.getFileName().toString()).isEqualTo("PersonalBookingFlows.java");
            }
        }
    }
}
