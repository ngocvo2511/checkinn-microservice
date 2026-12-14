package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.tools.PersonalBookings;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Phase 8 personal booking commands through the real Spring wiring and HTTP API, write enabled: MY_BOOKINGS,
 * BOOKING_DETAIL, CANCEL_PREVIEW ({@code /reads}) and CANCEL_BOOKING ({@code /confirmations}). booking-service is the
 * synthetic {@link FakePersonalBookings} (authorizes by the bearer's {@code sub}); READ tools are the loopback fixtures.
 * No Gateway, Redis, model or real booking data. Unit/API evidence only, not full-stack.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s", "checkinn.agent.write.enabled=true", "spring.application.name=ai-agent-service-personal-test"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import({PublicApiHarness.Fakes.class, AgentApiPersonalBookingsTest.Bookings.class})
@ExtendWith(OutputCaptureExtension.class)
class AgentApiPersonalBookingsTest {
    static final String BASE = "/api/agent/conversations";
    static final FakePersonalBookings FAKE = new FakePersonalBookings();
    static final String UNPAID = "0b0b0b0b-0000-4000-8000-000000000001", PAID = "0b0b0b0b-0000-4000-8000-000000000002",
            LATE = "0b0b0b0b-0000-4000-8000-000000000003", ORDER = "0b0b0b0b-0000-4000-8000-000000000004",
            OTHER = "0b0b0b0b-0000-4000-8000-000000000005";

    @TestConfiguration(proxyBeanMethods = false)
    static class Bookings { @Bean @Primary PersonalBookings syntheticPersonalBookings() { return FAKE; } }

    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;
    final List<String> issued = new ArrayList<>();

    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() {
        PublicApiHarness.reset(); FAKE.reset(); issued.clear();
        CLOCK.advance(ConversationCommitRules.MAX_TTL.plusMinutes(1)); // earlier conversations expire: per-owner cap stays free
        LocalDate in = LocalDate.of(2026, 12, 25);
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking(UNPAID, "Khách sạn A tổng hợp", "PENDING", BigDecimal.ZERO, false, in),
                FakePersonalBookings.preview("CANCELLABLE_NO_CHARGE", null));
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking(PAID, "Khách sạn B tổng hợp", "CONFIRMED", new BigDecimal("1600000"), false, in.plusDays(3)),
                FakePersonalBookings.preview("CANCELLABLE_FULL_REFUND_REQUEST", new BigDecimal("1600000")));
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking(LATE, "Khách sạn C tổng hợp", "CONFIRMED", new BigDecimal("900000"), false, in.minusDays(3)),
                FakePersonalBookings.preview("REVIEW_REQUIRED", null));
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking(ORDER, "Khách sạn D tổng hợp", "CONFIRMED", new BigDecimal("500000"), true, in),
                FakePersonalBookings.preview("ORDER_BACKED", null));
        FAKE.put(USERS.get("B"), FakePersonalBookings.booking(OTHER, "Khách sạn E tổng hợp", "PENDING", BigDecimal.ZERO, false, in),
                FakePersonalBookings.preview("CANCELLABLE_NO_CHARGE", null));
    }

    // ------------------------------------------------------------------ HTTP helpers
    record Reply(int status, JsonNode json, String raw) {}
    Reply call(RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        String raw = response.getContentAsString(StandardCharsets.UTF_8);
        return new Reply(response.getStatus(), JSON.readTree(raw), raw);
    }
    String bearer(String actor) { String t = token("VALID", actor); issued.add(t); return "Bearer " + t; }
    String create(String actor) throws Exception {
        var r = call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", bearer(actor)));
        assertThat(r.status()).isEqualTo(201);
        return r.json().path("conversationId").asText();
    }
    Reply read(String actor, String id, long revision, String type, String reference) throws Exception {
        var body = JSON.createObjectNode().put("expectedRevision", revision).put("readType", type);
        if (reference != null) body.put("reference", reference);
        return call(post(BASE + "/" + id + "/reads").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer(actor)).content(body.toString()));
    }
    Reply confirm(String actor, String id, long revision, String confirmationId) throws Exception {
        return confirmRaw(actor, id, JSON.createObjectNode().put("expectedRevision", revision).put("confirmationType", "CANCEL_BOOKING")
                .put("confirmationId", confirmationId).toString());
    }
    Reply confirmRaw(String actor, String id, String body) throws Exception {
        return call(post(BASE + "/" + id + "/confirmations").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer(actor)).content(body));
    }
    Reply message(String actor, String id, long revision, String text) throws Exception {
        return call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer(actor))
                .content(JSON.createObjectNode().put("message", text).put("expectedRevision", revision).toString()));
    }
    static long rev(Reply r) { return r.json().path("revision").asLong(); }
    static void ok(Reply r, String status) {
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.json().path("status").asText()).as(r.raw()).isEqualTo(status);
    }
    static void error(Reply r, int status, String code) {
        assertThat(r.status()).as(r.raw()).isEqualTo(status);
        assertThat(r.json().path("code").asText()).as(r.raw()).isEqualTo(code);
    }
    static String ref(Reply r, String hotel) {
        for (var card : r.json().path("bookings")) if (card.path("hotelName").asText().equals(hotel)) return card.path("reference").asText();
        throw new AssertionError("No booking card for " + hotel + " in " + r.raw());
    }
    Reply myBookings(String id, long revision) throws Exception { var r = read("A", id, revision, "MY_BOOKINGS", null); ok(r, "MY_BOOKINGS"); return r; }
    Reply previewOf(String id, String hotel) throws Exception {
        var list = myBookings(id, 0);
        return read("A", id, rev(list), "CANCEL_PREVIEW", ref(list, hotel));
    }

    // ------------------------------------------------------------------ Phase 9B GET history
    @Test void theGetHistoryOfPersonalCommandsIsTheirFixedLabelsNeverBookingIdentities() throws Exception {
        String id = create("A");
        var list = myBookings(id, 0);
        String reference = ref(list, "Khách sạn A tổng hợp");
        var preview = read("A", id, rev(list), "CANCEL_PREVIEW", reference);
        assertThat(preview.status()).as(preview.raw()).isEqualTo(200);
        var snapshot = call(get(BASE + "/" + id).header("Authorization", bearer("A")));
        assertThat(snapshot.status()).isEqualTo(200);
        var history = snapshot.json().path("history");
        assertThat(history.size()).isEqualTo(4);
        assertThat(history.get(0).path("role").asText()).isEqualTo("USER");
        assertThat(history.get(0).path("text").asText()).isEqualTo("Yêu cầu: Đơn của tôi");
        assertThat(history.get(1).path("role").asText()).isEqualTo("ASSISTANT");
        assertThat(history.get(2).path("text").asText()).isEqualTo("Yêu cầu: Xem trước hủy đơn");
        assertThat(history.toString()).doesNotContain(reference, UNPAID, PAID, LATE, ORDER, OTHER, USERS.get("A"));
    }

    /**
     * Phase 9C: a typed personal request ("hủy đơn", phone number included) is a chat message: its USER line is the
     * masked sentence. The "Đơn của tôi" button that follows is a {@code /reads} command and keeps its fixed label.
     */
    @Test void aTypedPersonalRequestKeepsItsMaskedSentenceAndTheButtonKeepsItsLabel() throws Exception {
        String id = create("A");
        var typed = message("A", id, 0, "Hủy đơn đặt phòng của tôi, số 0933333333");
        ok(typed, "UNSUPPORTED");
        var list = myBookings(id, rev(typed));
        var snapshot = call(get(BASE + "/" + id).header("Authorization", bearer("A")));
        var history = snapshot.json().path("history");
        assertThat(history.size()).isEqualTo(4);
        assertThat(history.get(0).path("text").asText()).isEqualTo("Hủy đơn đặt phòng của tôi, số [SĐT]");
        assertThat(history.get(2).path("text").asText()).isEqualTo("Yêu cầu: Đơn của tôi");
        assertThat(history.get(3).path("text").asText()).isEqualTo(list.json().path("message").asText());
        assertThat(snapshot.raw()).doesNotContain("0933333333");
    }

    // ------------------------------------------------------------------ P01 / P02
    @Test void myBookingsListsOnlyTheCallersStandaloneBookingsWithOpaqueReferences(CapturedOutput output) throws Exception {
        String id = create("A");
        var r = myBookings(id, 0);
        assertThat(r.json().path("bookings").size()).isEqualTo(3);
        for (var card : r.json().path("bookings")) assertThat(card.path("reference").asText()).matches(PublicAgentView.REFERENCE_PATTERN);
        assertThat(r.raw()).doesNotContain(UNPAID, PAID, LATE, ORDER, OTHER, USERS.get("A"), "contactEmail", "contactPhone", "holdId");
        assertThat(r.json().path("disclosures").toString()).contains("ORDER_BOOKINGS_NOT_SHOWN");
        assertThat(FAKE.calls).containsExactly("LIST:" + USERS.get("A"));
        assertThat(FAKE.headers).as("the caller's own bearer of this request").containsExactly("Bearer " + issued.getLast());
        assertThat(DISPATCHES).as("no public READ tool").isEmpty();
        assertThat(MODEL_CALLS.get()).isZero();
        var paid = cardOf(r, "Khách sạn B tổng hợp");
        assertThat(paid.path("paymentState").asText()).isEqualTo("PAID");
        assertThat(paid.path("actions").toString()).contains("CANCEL");
        assertThat(cardOf(r, "Khách sạn A tổng hợp").path("paymentState").asText()).isEqualTo("UNPAID");
        assertNoCredentialStored(id, output);
    }
    static JsonNode cardOf(Reply r, String hotel) {
        for (var card : r.json().path("bookings")) if (card.path("hotelName").asText().equals(hotel)) return card;
        throw new AssertionError(hotel);
    }

    @Test void bookingDetailReadsOneCardByReferenceOnly() throws Exception {
        String id = create("A");
        var list = myBookings(id, 0);
        FAKE.calls.clear();
        var detail = read("A", id, rev(list), "BOOKING_DETAIL", ref(list, "Khách sạn A tổng hợp"));
        ok(detail, "BOOKING_DETAIL");
        assertThat(detail.json().path("bookings").size()).isEqualTo(1);
        assertThat(FAKE.calls).containsExactly("GET:" + UNPAID);
        error(read("A", id, rev(detail), "BOOKING_DETAIL", "ref_" + "B".repeat(32)), 409, "SELECTION_NOT_ADMITTED");
        error(read("A", id, rev(detail), "BOOKING_DETAIL", null), 400, "INVALID_REQUEST");
        error(read("A", id, rev(detail), "MY_BOOKINGS", ref(list, "Khách sạn A tổng hợp")), 400, "INVALID_REQUEST");
    }

    @Test void upstreamListFailureIsUnavailableNotAnEmptyList() throws Exception {
        String id = create("A");
        FAKE.listStatus = PersonalBookings.Status.TIMEOUT;
        var r = read("A", id, 0, "MY_BOOKINGS", null);
        ok(r, "READ_UNAVAILABLE");
        assertThat(r.json().path("bookings").size()).isZero();
        assertThat(r.json().path("errors").toString()).contains("BACKEND_TIMEOUT");
        assertThat(r.json().path("retryable").asBoolean()).isTrue();
        assertThat(r.json().path("message").asText()).doesNotContain("chưa có đơn");
    }

    @Test void expiredSessionAtBookingServiceIsA401WithoutCommit() throws Exception {
        String id = create("A");
        FAKE.listStatus = PersonalBookings.Status.UNAUTHENTICATED;
        error(read("A", id, 0, "MY_BOOKINGS", null), 401, "UNAUTHENTICATED");
        assertThat(store.findById(id).orElseThrow().revision()).isZero();
    }

    // ------------------------------------------------------------------ cancel: preview card -> confirmation -> DELETE once
    @Test void unpaidBookingIsCancelledOnceAndARepeatedClickReplaysTheRecordedOutcome(CapturedOutput output) throws Exception {
        String id = create("A");
        var card = previewOf(id, "Khách sạn A tổng hợp");
        ok(card, "NEED_CONFIRMATION");
        var pending = card.json().path("pendingWrite");
        assertThat(pending.path("confirmable").asBoolean()).isTrue();
        assertThat(pending.path("outcome").asText()).isEqualTo("CANCELLABLE_NO_CHARGE");
        assertThat(pending.path("refundAmount").isMissingNode()).isTrue();
        assertThat(card.json().path("requiredActions").toString()).contains("CONFIRM_CANCEL_BOOKING");
        assertThat(FAKE.count("DELETE")).as("the preview never writes").isZero();
        String confirmation = pending.path("confirmationId").asText();
        assertThat(confirmation).matches(PersonalState.CONFIRMATION_PATTERN);

        var done = confirm("A", id, rev(card), confirmation);
        ok(done, "WRITE_RESULT");
        assertThat(done.json().path("writeResult").path("outcome").asText()).isEqualTo("CANCELLED");
        assertThat(done.json().path("writeResult").path("refundRequested").asBoolean()).isFalse();
        assertThat(done.json().path("pendingWrite").isMissingNode() || done.json().path("pendingWrite").isNull()).isTrue();
        assertThat(FAKE.calls).containsSubsequence("PREVIEW:" + UNPAID, "DELETE:" + UNPAID);
        assertThat(FAKE.count("DELETE")).isEqualTo(1);

        // Double click / client retry with the same body: recorded outcome, no second DELETE.
        var again = confirm("A", id, rev(card), confirmation);
        ok(again, "WRITE_RESULT");
        assertThat(again.json().path("writeResult").path("replayed").asBoolean()).isTrue();
        assertThat(again.json().path("writeResult").path("outcome").asText()).isEqualTo("CANCELLED");
        assertThat(FAKE.count("DELETE")).isEqualTo(1);
        assertNoCredentialStored(id, output);
    }

    @Test void paidBookingShowsTheRefundRequestAmountAndCancellationCreatesTheRequest() throws Exception {
        String id = create("A");
        var card = previewOf(id, "Khách sạn B tổng hợp");
        ok(card, "NEED_CONFIRMATION");
        assertThat(card.json().path("pendingWrite").path("refundAmount").decimalValue()).isEqualByComparingTo("1600000");
        assertThat(card.json().path("pendingWrite").path("currency").asText()).isEqualTo("VND");
        assertThat(card.json().path("disclosures").toString()).contains("REFUND_PROCESSED_BY_ADMIN");
        assertThat(card.json().path("message").asText()).contains("quản trị viên");
        var done = confirm("A", id, rev(card), card.json().path("pendingWrite").path("confirmationId").asText());
        ok(done, "WRITE_RESULT");
        assertThat(done.json().path("writeResult").path("outcome").asText()).isEqualTo("CANCELLED");
        assertThat(done.json().path("writeResult").path("refundRequested").asBoolean()).isTrue();
        assertThat(done.json().path("writeResult").path("refundAmount").decimalValue()).isEqualByComparingTo("1600000");
        assertThat(FAKE.count("DELETE")).isEqualTo(1);
    }

    @Test void reviewRequiredAndOrderBookingsHaveNoConfirmButton() throws Exception {
        String id = create("A");
        var card = previewOf(id, "Khách sạn C tổng hợp");
        ok(card, "CANCELLATION_NOT_AVAILABLE_HERE");
        assertThat(card.json().path("pendingWrite").path("confirmable").asBoolean()).isFalse();
        assertThat(card.json().path("pendingWrite").path("confirmationId").isMissingNode()).isTrue();
        assertThat(card.json().path("requiredActions").toString()).doesNotContain("CONFIRM_CANCEL_BOOKING");
        error(confirm("A", id, rev(card), "cf_" + "A".repeat(22)), 409, "CONFIRMATION_NOT_ADMITTED");
        assertThat(FAKE.count("DELETE")).isZero();
    }

    @Test void previewChangedBetweenCardAndConfirmationNeverCancels() throws Exception {
        String id = create("A");
        var card = previewOf(id, "Khách sạn B tổng hợp");
        String first = card.json().path("pendingWrite").path("confirmationId").asText();
        // The free-cancellation window closed meanwhile.
        var row = FAKE.rows.get(PAID);
        FAKE.rows.put(PAID, new FakePersonalBookings.Row(row.owner(), row.booking(), FakePersonalBookings.preview("REVIEW_REQUIRED", null)));
        var changed = confirm("A", id, rev(card), first);
        ok(changed, "WRITE_RESULT");
        assertThat(changed.json().path("writeResult").path("outcome").asText()).isEqualTo("PREVIEW_CHANGED");
        assertThat(FAKE.count("DELETE")).isZero();

        // A different refund amount is a new card with a new confirmation ID; the old one is spent.
        var list = myBookings(id, rev(changed));
        FAKE.rows.put(PAID, new FakePersonalBookings.Row(row.owner(), row.booking(), FakePersonalBookings.preview("CANCELLABLE_FULL_REFUND_REQUEST", new BigDecimal("1600000"))));
        var fresh = read("A", id, rev(list), "CANCEL_PREVIEW", ref(list, "Khách sạn B tổng hợp"));
        String second = fresh.json().path("pendingWrite").path("confirmationId").asText();
        FAKE.rows.put(PAID, new FakePersonalBookings.Row(row.owner(), row.booking(), FakePersonalBookings.preview("CANCELLABLE_FULL_REFUND_REQUEST", new BigDecimal("1500000"))));
        var reissued = confirm("A", id, rev(fresh), second);
        ok(reissued, "NEED_CONFIRMATION");
        assertThat(reissued.json().path("writeResult").path("outcome").asText()).isEqualTo("PREVIEW_CHANGED");
        assertThat(reissued.json().path("pendingWrite").path("refundAmount").decimalValue()).isEqualByComparingTo("1500000");
        assertThat(reissued.json().path("pendingWrite").path("confirmationId").asText()).isNotEqualTo(second);
        assertThat(FAKE.count("DELETE")).isZero();
        var replay = confirm("A", id, rev(fresh), second);
        assertThat(replay.json().path("writeResult").path("outcome").asText()).isEqualTo("PREVIEW_CHANGED");
        assertThat(FAKE.count("DELETE")).isZero();
    }

    @Test void deleteTimeoutIsNeverResentAndIsReconciledByReadingTheBooking() throws Exception {
        String id = create("A");
        var card = previewOf(id, "Khách sạn A tổng hợp");
        FAKE.deleteStatus = PersonalBookings.Status.TIMEOUT;
        var unknown = confirm("A", id, rev(card), card.json().path("pendingWrite").path("confirmationId").asText());
        ok(unknown, "WRITE_RESULT");
        assertThat(unknown.json().path("writeResult").path("outcome").asText()).isEqualTo("UNKNOWN_STILL_ACTIVE");
        assertThat(unknown.json().path("message").asText()).contains("Chưa xác định").doesNotContain("Đã hủy");
        assertThat(FAKE.count("DELETE")).isEqualTo(1);
        assertThat(FAKE.calls.getLast()).isEqualTo("GET:" + UNPAID);

        // Lost response of an applied DELETE: the follow-up read observes CANCELLED; still a single DELETE.
        var card2 = previewOf2(id, rev(unknown), "Khách sạn B tổng hợp");
        FAKE.deleteAppliesDespiteFailure = true; FAKE.deleteStatus = PersonalBookings.Status.UNAVAILABLE;
        var observed = confirm("A", id, rev(card2), card2.json().path("pendingWrite").path("confirmationId").asText());
        assertThat(observed.json().path("writeResult").path("outcome").asText()).isEqualTo("CANCELLED_OBSERVED");
        assertThat(FAKE.calls.stream().filter(("DELETE:" + PAID)::equals).count()).isEqualTo(1);
    }
    Reply previewOf2(String id, long revision, String hotel) throws Exception {
        var list = myBookings(id, revision);
        return read("A", id, rev(list), "CANCEL_PREVIEW", ref(list, hotel));
    }

    @Test void expiredStaleOrForeignConfirmationsAreNotAdmitted() throws Exception {
        String id = create("A");
        var card = previewOf(id, "Khách sạn A tổng hợp");
        String confirmation = card.json().path("pendingWrite").path("confirmationId").asText();
        error(confirm("A", id, rev(card) - 1, confirmation), 409, "STALE_REVISION");
        error(confirm("A", id, rev(card), "cf_" + "Z".repeat(22)), 409, "CONFIRMATION_NOT_ADMITTED");
        // Another user can neither see the conversation nor use its reference/confirmation in their own.
        error(confirm("B", id, rev(card), confirmation), 404, "NOT_FOUND");
        String other = create("B");
        error(confirm("B", other, 0, confirmation), 409, "CONFIRMATION_NOT_ADMITTED");
        var list = myBookings(id, rev(card));
        error(read("B", other, 0, "CANCEL_PREVIEW", ref(list, "Khách sạn A tổng hợp")), 409, "SELECTION_NOT_ADMITTED");
        // Any newer turn makes the card stale.
        var fresh = read("A", id, rev(list), "CANCEL_PREVIEW", ref(list, "Khách sạn A tổng hợp"));
        CLOCK.advance(PersonalState.CONFIRMATION_TTL.plusSeconds(1));
        error(confirm("A", id, rev(fresh), fresh.json().path("pendingWrite").path("confirmationId").asText()), 409, "CONFIRMATION_NOT_ADMITTED");
        assertThat(FAKE.count("DELETE")).isZero();
    }

    /** A later chat turn keeps the conversation's booking references (only the pending card becomes stale). */
    @Test void bookingReferencesSurviveALaterChatTurn() throws Exception {
        String id = create("A");
        var list = myBookings(id, 0);
        String reference = ref(list, "Khách sạn A tổng hợp");
        var preview = read("A", id, rev(list), "CANCEL_PREVIEW", reference);
        ok(preview, "NEED_CONFIRMATION");
        var text = message("A", id, rev(preview), "Hủy đơn đặt phòng của tôi");
        assertThat(text.status()).as(text.raw()).isEqualTo(200);
        error(confirm("A", id, rev(text), preview.json().path("pendingWrite").path("confirmationId").asText()), 409, "CONFIRMATION_NOT_ADMITTED");
        var again = read("A", id, rev(text), "CANCEL_PREVIEW", reference);
        ok(again, "NEED_CONFIRMATION");
        assertThat(again.json().path("pendingWrite").path("confirmationId").asText()).isNotEqualTo(preview.json().path("pendingWrite").path("confirmationId").asText());
    }

    @Test void confirmationBodyIsStrict() throws Exception {
        String id = create("A");
        var card = previewOf(id, "Khách sạn A tổng hợp");
        String confirmation = card.json().path("pendingWrite").path("confirmationId").asText();
        error(confirmRaw("A", id, "{\"expectedRevision\":" + rev(card) + ",\"confirmationType\":\"CANCEL_BOOKING\",\"confirmationId\":\""
                + confirmation + "\",\"bookingId\":\"" + UNPAID + "\"}"), 400, "UNKNOWN_FIELD");
        error(confirmRaw("A", id, "{\"expectedRevision\":" + rev(card) + ",\"confirmationType\":\"CANCEL_BOOKING\",\"confirmationId\":\"" + UNPAID + "\"}"),
                400, "VALIDATION_ERROR");
        assertThat(FAKE.count("DELETE")).isZero();
    }

    // ------------------------------------------------------------------ free text never writes
    @Test void chatTextNeverReachesPersonalCallsOrTheWrite() throws Exception {
        String id = create("A");
        long revision = 0;
        for (String text : List.of("Hủy đơn đặt phòng của tôi", "Hủy booking giúp mình", "Đặt phòng khách sạn này giúp tôi", "Thanh toán đơn của tôi")) {
            var r = message("A", id, revision, text);
            ok(r, "UNSUPPORTED");
            assertThat(r.json().path("suggestedReads").toString()).contains("MY_BOOKINGS");
            assertThat(r.json().path("pendingWrite").isMissingNode() || r.json().path("pendingWrite").isNull()).isTrue();
            revision = rev(r);
        }
        assertThat(FAKE.calls).isEmpty();
        assertThat(MODEL_CALLS.get()).isZero();
    }

    // ------------------------------------------------------------------ booking handoff link
    /** A room picked from the room list (A03) without opening its detail still gets the link, priced from the list entry. */
    @Test void roomChosenFromTheListGetsTheBookingLinkWithoutRoomDetail() throws Exception {
        String id = create("A");
        var search = message("A", id, 0, "Tìm khách sạn ở Đà Lạt từ 20/12/2026 đến 22/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.");
        ok(search, "GROUNDED");
        String card = null;
        for (var c : search.json().path("results")) if (c.path("reference").isTextual()) { card = c.path("reference").asText(); break; }
        var selected = call(post(BASE + "/" + id + "/selections").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer("A"))
                .content(JSON.createObjectNode().put("expectedRevision", rev(search)).put("reference", card).toString()));
        var rooms = read("A", id, rev(selected), "ROOMS", null);
        JsonNode listed = null;
        for (var c : rooms.json().path("results")) if (c.path("source").asText().equals("ROOM_LIST")) { listed = c; break; }
        assertThat(listed).as(rooms.raw()).isNotNull();
        var picked = call(post(BASE + "/" + id + "/selections").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer("A"))
                .content(JSON.createObjectNode().put("expectedRevision", rev(rooms)).put("reference", listed.path("reference").asText()).toString()));
        assertThat(picked.status()).as(picked.raw()).isEqualTo(200);
        var availability = read("A", id, rev(picked), "AVAILABILITY", null);
        ok(availability, "GROUNDED");
        JsonNode link = null;
        for (var c : availability.json().path("results")) if (c.path("type").asText().equals("AVAILABILITY")) link = c.path("bookingLink");
        assertThat(link).as(availability.raw()).isNotNull();
        assertThat(link.path("params").path("roomId").asText()).isEqualTo(listed.path("roomTypeId").asText());
        assertThat(new BigDecimal(link.path("params").path("roomPrice").asText())).isEqualByComparingTo(listed.path("referencePrice").decimalValue());
    }

    @Test void availableRoomWithConfirmedStayGetsAServerBuiltBookingLink() throws Exception {
        String id = create("A");
        var search = message("A", id, 0, "Tìm khách sạn ở Đà Lạt từ 20/12/2026 đến 22/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.");
        ok(search, "GROUNDED");
        String card = null;
        for (var c : search.json().path("results")) if (c.path("reference").isTextual()) { card = c.path("reference").asText(); break; }
        var selected = call(post(BASE + "/" + id + "/selections").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer("A"))
                .content(JSON.createObjectNode().put("expectedRevision", rev(search)).put("reference", card).toString()));
        var rooms = read("A", id, rev(selected), "ROOMS", null);
        String roomRef = null;
        for (var c : rooms.json().path("results")) if (c.path("source").asText().equals("ROOM_LIST")) { roomRef = c.path("reference").asText(); break; }
        var room = read("A", id, rev(rooms), "ROOM_DETAIL", roomRef);
        assertThat(room.json().path("results").get(0).path("bookingLink").isMissingNode() || room.json().path("results").get(0).path("bookingLink").isNull())
                .as("no availability checked yet: no link").isTrue();
        var availability = read("A", id, rev(room), "AVAILABILITY", null);
        ok(availability, "GROUNDED");
        JsonNode link = null; JsonNode roomCard = room.json().path("results").get(0);
        for (var c : availability.json().path("results")) if (c.path("type").asText().equals("AVAILABILITY")) link = c.path("bookingLink");
        assertThat(link).as(availability.raw()).isNotNull();
        assertThat(link.path("path").asText()).isEqualTo("/booking");
        var params = link.path("params");
        assertThat(params.path("roomId").asText()).isEqualTo(roomCard.path("roomTypeId").asText());
        assertThat(params.path("hotelId").asText()).isEqualTo(roomCard.path("hotelId").asText());
        assertThat(new BigDecimal(params.path("roomPrice").asText())).isEqualByComparingTo(roomCard.path("referencePrice").decimalValue());
        assertThat(params.path("checkIn").asText()).isEqualTo("2026-12-20");
        assertThat(params.path("checkOut").asText()).isEqualTo("2026-12-22");
        assertThat(params.path("adults").asText()).isEqualTo("2");
        assertThat(params.path("children").asText()).isEqualTo("0");
        assertThat(params.path("quantity").asText()).isEqualTo("1");
        assertThat(params.path("hotelName").asText()).isNotBlank();
        assertThat(FAKE.calls).as("the agent never creates a booking").isEmpty();
    }

    // ------------------------------------------------------------------ credential hygiene
    void assertNoCredentialStored(String id, CapturedOutput output) {
        var state = store.findById(id).orElseThrow();
        String encoded = ConversationStateCodec.encode("0".repeat(64), state);
        for (String token : issued) {
            assertThat(encoded).doesNotContain(token);
            assertThat(output.getAll()).doesNotContain(token);
        }
        assertThat(CredentialLeakDetector.noCredential(encoded)).isTrue();
        assertThat(encoded).doesNotContain(UNPAID.substring(0, 0) + "Bearer");
        assertThat(String.valueOf(state)).doesNotContain("eyJ");
    }
}
