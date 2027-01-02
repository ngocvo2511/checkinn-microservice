package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.example.aiagent.tools.PersonalBookings;
import com.example.aiagent.tools.PersonalBookings.*;
import com.example.aiagent.tools.ToolId;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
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
 * Booking from a confirmation card through the real wiring and HTTP API. booking-service is {@link FakePersonalBookings} (one
 * booking per idempotency key, like the real one); the room reads use the loopback fixtures. No model, Gateway or real data.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s", "checkinn.agent.write.enabled=true", "checkinn.agent.write.booking-enabled=true",
        "spring.application.name=ai-agent-service-create-booking-test"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import({PublicApiHarness.Fakes.class, AgentApiCreateBookingTest.Bookings.class})
@ExtendWith(OutputCaptureExtension.class)
class AgentApiCreateBookingTest {
    static final String BASE = "/api/agent/conversations", POLICY_VERSION = "synthetic-policy-v1";
    static final String NAME = "Nguyen Thi Sentinel", EMAIL = "sentinel.guest@example.test", PHONE = "+84912345678";
    static final FakePersonalBookings FAKE = new FakePersonalBookings();
    @TestConfiguration(proxyBeanMethods = false)
    static class Bookings { @Bean @Primary PersonalBookings syntheticPersonalBookings() { return FAKE; } }
    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;
    @Autowired MeterRegistry meters;
    final List<String> issued = new CopyOnWriteArrayList<>();
    final List<String> responses = new CopyOnWriteArrayList<>();

    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() {
        PublicApiHarness.reset(); FAKE.reset(); issued.clear(); responses.clear();
        CLOCK.advance(ConversationCommitRules.MAX_TTL.plusMinutes(1));
    }

    // ------------------------------------------------------------------ helpers
    record Reply(int status, JsonNode json, String raw) {}
    record Card(String id, long revision, JsonNode view) { String confirmation() { return view.path("confirmationId").asText(); } }
    Reply call(RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        String raw = response.getContentAsString(StandardCharsets.UTF_8);
        responses.add(raw);
        return new Reply(response.getStatus(), JSON.readTree(raw), raw);
    }
    Reply send(String actor, String path, ObjectNode body) throws Exception {
        String t = token("VALID", actor); issued.add(t);
        return call(post(BASE + path).contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + t).content(body.toString()));
    }
    String create(String actor) throws Exception { return send(actor, "", JSON.createObjectNode()).json().path("conversationId").asText(); }
    Reply read(String actor, String id, long revision, String type, String reference) throws Exception {
        var body = JSON.createObjectNode().put("expectedRevision", revision).put("readType", type);
        if (reference != null) body.put("reference", reference);
        return send(actor, "/" + id + "/reads", body);
    }
    Reply message(String id, long revision, String text) throws Exception {
        return send("A", "/" + id + "/messages", JSON.createObjectNode().put("message", text).put("expectedRevision", revision));
    }
    static ObjectNode body(long revision, String confirmationId) {
        var body = JSON.createObjectNode().put("expectedRevision", revision).put("confirmationType", "CREATE_BOOKING").put("confirmationId", confirmationId)
                .put("acceptedCancellationPolicyVersion", POLICY_VERSION);
        body.putObject("contact").put("name", NAME).put("email", EMAIL).put("phone", PHONE);
        return body;
    }
    Reply confirm(Card card) throws Exception { return confirm("A", card, b -> { }); }
    Reply confirm(String actor, Card card, Consumer<ObjectNode> change) throws Exception {
        var body = body(card.revision(), card.confirmation()); change.accept(body);
        return send(actor, "/" + card.id() + "/confirmations", body);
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
    static JsonNode result(Reply r, String type) {
        for (var c : r.json().path("results")) if (c.path("type").asText().equals(type)) return c;
        throw new AssertionError(type + " in " + r.raw());
    }
    Reply availability(String id, String stay) throws Exception {
        var search = message(id, 0, "Tìm khách sạn ở Đà Lạt " + stay);
        ok(search, "GROUNDED");
        String hotel = null;
        for (var c : search.json().path("results")) if (c.path("reference").isTextual()) { hotel = c.path("reference").asText(); break; }
        var selected = send("A", "/" + id + "/selections", JSON.createObjectNode().put("expectedRevision", rev(search)).put("reference", hotel));
        var rooms = read("A", id, rev(selected), "ROOMS", null);
        var room = read("A", id, rev(rooms), "ROOM_DETAIL", result(rooms, "ROOM").path("reference").asText());
        var availability = read("A", id, rev(room), "AVAILABILITY", null);
        ok(availability, "GROUNDED");
        return availability;
    }
    static final String STAY = "từ 20/12/2026 đến 22/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.";
    Card card(String stay) throws Exception {
        String id = create("A");
        var availability = availability(id, stay);
        return card(read("A", id, rev(availability), "BOOKING_PREVIEW", result(availability, "AVAILABILITY").path("previewReference").asText()));
    }
    Card card() throws Exception { return card(STAY); }
    static Card card(Reply r) {
        ok(r, "NEED_CONFIRMATION");
        assertThat(r.json().path("requiredActions").toString()).contains("CONFIRM_CREATE_BOOKING").doesNotContain("CONFIRM_CANCEL_BOOKING");
        return new Card(r.json().path("conversationId").asText(), rev(r), r.json().path("pendingWrite"));
    }
    static String outcome(Reply r) { return r.json().path("writeResult").path("outcome").asText(); }
    String encoded(String id) { return ConversationStateCodec.encode("0".repeat(64), store.findById(id).orElseThrow()); }

    /** B4. The one thing the state must hold is the key of a card that can still be confirmed. */
    void assertNothingLeaked(String id, CapturedOutput output) {
        var keys = FAKE.posts.stream().map(p -> p.booking().idempotencyKey()).distinct().toList();
        var state = store.findById(id).orElseThrow();
        String encoded = encoded(id);
        var seen = new StringBuilder(output.getAll()).append(responses).append(state);
        for (var meter : meters.getMeters()) seen.append(meter.getId());
        for (String secret : List.of(NAME, EMAIL, PHONE, PHONE.substring(3))) {
            assertThat(seen.toString()).doesNotContain(secret);
            assertThat(encoded).doesNotContain(secret);
        }
        for (String token : issued) { assertThat(seen.toString()).doesNotContain(token); assertThat(encoded).doesNotContain(token); }
        boolean live = state.personal() != null && state.personal().pendingWrite() != null;
        for (String key : keys) {
            assertThat(seen.toString()).doesNotContain(key);
            if (!live) assertThat(encoded).doesNotContain(key);
        }
    }

    // ------------------------------------------------------------------ preview
    @Test void thePreviewReadsEverythingAgainShowsTheTotalAndWritesNothing() throws Exception {
        String id = create("A");
        var availability = availability(id, "từ 20/12/2026 đến 23/12/2026, 3 người lớn, 1 trẻ em, 2 phòng.");
        var shown = result(availability, "AVAILABILITY");
        assertThat(shown.path("bookingLink").isObject()).isTrue();
        DISPATCHES.clear();
        // The price changed after the availability card: the card shows what was read now.
        bodyOverride = (tool, query) -> tool == ToolId.A04 ? roomAt("812345.67") : null;
        var r = read("A", id, rev(availability), "BOOKING_PREVIEW", shown.path("previewReference").asText());
        var card = card(r);
        assertThat(DISPATCHES.stream().map(d -> d.path("tool").asText())).containsExactly("A04", "A05", "A10");
        assertThat(DISPATCHES).allMatch(d -> !d.path("authorizationPresent").asBoolean());
        assertThat(FAKE.calls).containsExactly("LIST:" + USERS.get("A"));
        var b = card.view().path("booking");
        assertThat(b.path("unitPrice").decimalValue()).isEqualByComparingTo("812345.67");
        assertThat(b.path("totalAmount").decimalValue()).isEqualByComparingTo("4874074.02"); // × 2 rooms × 3 nights
        assertThat(b.path("nights").asInt()).isEqualTo(3); assertThat(b.path("rooms").asInt()).isEqualTo(2);
        assertThat(b.path("adults").asInt()).isEqualTo(3); assertThat(b.path("children").asInt()).isEqualTo(1);
        assertThat(b.path("cancellationPolicyVersion").asText()).isEqualTo(POLICY_VERSION);
        assertThat(b.path("freeCancellationHours").asInt()).isEqualTo(24);
        assertThat(b.path("existingBooking").asText()).isEqualTo("NONE");
        assertThat(card.view().path("checkIn").asText()).isEqualTo("2026-12-20"); assertThat(card.view().path("checkOut").asText()).isEqualTo("2026-12-23");
        assertThat(card.view().path("hotelName").asText()).isNotBlank(); assertThat(card.view().path("roomName").asText()).isNotBlank();
        assertThat(java.time.Instant.parse(card.view().path("expiresAt").asText())).isEqualTo(CLOCK.instant().plus(Duration.ofMinutes(10)));
        String key = store.findById(id).orElseThrow().personal().pendingWrite().booking().idempotencyKey();
        assertThat(r.raw()).doesNotContain(key);
        assertThat(MODEL_CALLS.get()).isZero();
    }
    static String roomAt(String price) {
        return "{\"id\":\"" + R + "\",\"hotelId\":\"" + H + "\",\"name\":\"Phong synthetic\",\"basePrice\":" + price
                + ",\"capacity\":{\"adults\":2,\"children\":1},\"amenities\":[],\"isActive\":true,\"totalRooms\":20,\"createdAt\":\"2026-11-22T03:00:00Z\","
                + "\"updatedAt\":\"2026-11-22T03:00:00Z\",\"mediaAssets\":[],\"description\":null,\"textEncoding\":\"PLAIN_V1\"}";
    }

    @Test void anExistingBookingInTheSameDaysIsMentionedAndAnUnreadableListIsSaid() throws Exception {
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking("0b0b0b0b-0000-4000-8000-000000000001", "K", "CONFIRMED", BigDecimal.ZERO, false,
                LocalDate.of(2026, 12, 21)), FakePersonalBookings.preview("CANCELLABLE_NO_CHARGE", null));
        assertThat(card().view().path("booking").path("existingBooking").asText()).isEqualTo("OVERLAP");
        FAKE.reset();
        // It starts on the day the new stay ends, or it is cancelled: no overlap.
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking("0b0b0b0b-0000-4000-8000-000000000002", "K", "CONFIRMED", BigDecimal.ZERO, false,
                LocalDate.of(2026, 12, 22)), null);
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking("0b0b0b0b-0000-4000-8000-000000000003", "K", "CANCELLED", BigDecimal.ZERO, false,
                LocalDate.of(2026, 12, 20)), null);
        assertThat(card().view().path("booking").path("existingBooking").asText()).isEqualTo("NONE");
        FAKE.listStatus = Status.TIMEOUT;
        assertThat(card().view().path("booking").path("existingBooking").asText()).isEqualTo("NOT_CHECKED");
    }

    @Test void noCardWithoutARoomAConfirmedStayOrAFreeRoom() throws Exception {
        String id = create("A");
        var none = read("A", id, 0, "BOOKING_PREVIEW", null);
        ok(none, "SELECTION_REQUIRED");
        assertThat(none.json().path("outcome").asText()).isEqualTo("CLARIFICATION");
        error(read("A", id, rev(none), "BOOKING_PREVIEW", "ref_" + "B".repeat(32)), 409, "SELECTION_NOT_ADMITTED");

        String undated = create("A");
        var browse = message(undated, 0, "Tìm khách sạn ở Đà Lạt");
        String hotel = null;
        for (var c : browse.json().path("results")) if (c.path("reference").isTextual()) { hotel = c.path("reference").asText(); break; }
        assertThat(hotel).as(browse.raw()).isNotNull();
        var selected = send("A", "/" + undated + "/selections", JSON.createObjectNode().put("expectedRevision", rev(browse)).put("reference", hotel));
        var rooms = read("A", undated, rev(selected), "ROOMS", null);
        ok(read("A", undated, rev(rooms), "BOOKING_PREVIEW", result(rooms, "ROOM").path("reference").asText()), "NEED_DATES");

        for (String body : List.of("{\"available\":false,\"availableRooms\":0,\"checkedAt\":\"%s\"}", "{broken")) {
            String full = create("A");
            var availability = availability(full, STAY);
            bodyOverride = (tool, query) -> tool == ToolId.A05 ? body.formatted(CLOCK.instant()) : null;
            var r = read("A", full, rev(availability), "BOOKING_PREVIEW", result(availability, "AVAILABILITY").path("previewReference").asText());
            bodyOverride = null;
            ok(r, body.equals("{broken") ? "READ_UNAVAILABLE" : "ROOM_NOT_AVAILABLE");
            assertThat(r.json().path("pendingWrite").isObject()).isFalse();
        }
        assertThat(FAKE.calls).isEmpty();
    }

    /** The button must outlive the 30 s of the facts on the card, but not the criteria or 10 minutes. */
    @Test void thePreviewReferenceOutlivesTheFactsOnTheCardButNotTheCriteria() throws Exception {
        String id = create("A");
        var availability = availability(id, STAY);
        String reference = result(availability, "AVAILABILITY").path("previewReference").asText();
        CLOCK.advance(Duration.ofMinutes(5));
        var first = card(read("A", id, rev(availability), "BOOKING_PREVIEW", reference));
        error(read("B", create("B"), 0, "BOOKING_PREVIEW", reference), 409, "SELECTION_NOT_ADMITTED");
        CLOCK.advance(Duration.ofMinutes(5));
        error(read("A", id, first.revision(), "BOOKING_PREVIEW", reference), 409, "SELECTION_NOT_ADMITTED");

        String other = create("A");
        var shown = availability(other, STAY);
        var changed = message(other, rev(shown), "Tìm khách sạn ở Đà Lạt từ 26/12/2026 đến 28/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.");
        error(read("A", other, rev(changed), "BOOKING_PREVIEW", result(shown, "AVAILABILITY").path("previewReference").asText()), 409, "SELECTION_NOT_ADMITTED");
    }

    // ------------------------------------------------------------------ confirmation
    @Test void oneConfirmationCreatesOneBookingFromTheStoredCardAndARepeatedClickReplaysIt(CapturedOutput output) throws Exception {
        var card = card();
        var done = confirm(card);
        ok(done, "WRITE_RESULT");
        assertThat(outcome(done)).isEqualTo("CREATED");
        assertThat(done.json().path("writeResult").path("holdExpiresAt").asText()).isEqualTo(FakePersonalBookings.HOLD.toString());
        var link = done.json().path("writeResult").path("paymentLink");
        assertThat(link.path("path").asText()).isEqualTo("/booking/payment");
        assertThat(link.path("params").size()).isEqualTo(1);
        String bookingId = link.path("params").path("bookingId").asText();
        assertThat(FAKE.rows).containsOnlyKeys(bookingId);
        assertThat(done.raw().split(bookingId, -1)).as("the real ID appears in the payment link only").hasSize(2);
        assertThat(done.json().path("bookings").get(0).path("reference").asText()).matches(PublicAgentView.REFERENCE_PATTERN);
        assertThat(done.json().path("bookings").get(0).path("actions").toString()).contains("CANCEL");
        assertThat(done.json().path("pendingWrite").isObject()).isFalse();
        var post = FAKE.posts.getFirst();
        assertThat(post.contact()).isEqualTo(new Contact(NAME, EMAIL, PHONE));
        assertThat(post.booking()).isEqualTo(new NewBooking(post.booking().idempotencyKey(), H, R, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22),
                2, 0, 1, new BigDecimal("800000"), POLICY_VERSION));
        assertThat(FAKE.headers.getLast()).as("the caller's own token of this request").isEqualTo("Bearer " + issued.getLast());

        var again = confirm(card);
        ok(again, "WRITE_RESULT");
        assertThat(again.json().path("writeResult").path("replayed").asBoolean()).isTrue();
        assertThat(again.json().path("writeResult").path("paymentLink")).isEqualTo(link);
        assertThat(FAKE.posts).hasSize(1);

        var history = call(get(BASE + "/" + card.id()).header("Authorization", "Bearer " + token("VALID", "A")));
        assertThat(history.json().path("history").toString()).contains("Yêu cầu: Đặt trong chat", "Yêu cầu: Xác nhận đặt phòng").doesNotContain(bookingId);
        assertNothingLeaked(card.id(), output);
        assertThat(encoded(card.id())).as("the key is gone once the booking exists").doesNotContain(post.booking().idempotencyKey());

        // The new booking's card opens the existing cancellation flow.
        var cancel = read("A", card.id(), rev(done), "CANCEL_PREVIEW", done.json().path("bookings").get(0).path("reference").asText());
        ok(cancel, "NEED_CONFIRMATION");
        assertThat(cancel.json().path("requiredActions").toString()).contains("CONFIRM_CANCEL_BOOKING").doesNotContain("CONFIRM_CREATE_BOOKING");
    }

    @Test void twoTabsAtOnceStillSendOnePost() throws Exception {
        var card = card();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1); var replies = new ArrayList<Future<Reply>>();
            for (int i = 0; i < 4; i++) replies.add(pool.submit(() -> { start.await(); return confirm(card); }));
            start.countDown();
            int created = 0;
            for (var f : replies) {
                var r = f.get(20, TimeUnit.SECONDS);
                if (r.status() == 200) { assertThat(outcome(r)).isEqualTo("CREATED"); created++; }
                // A tab that read the card before the first one committed is refused by its revision instead of the lock.
                else error(r, 409, r.json().path("code").asText().equals("STALE_REVISION") ? "STALE_REVISION" : "SESSION_BUSY");
            }
            assertThat(created).isPositive();
        }
        assertThat(FAKE.posts).hasSize(1);
    }

    @ParameterizedTest @CsvSource({
            "REJECTED, NOT_CREATED_REJECTED", "UNAUTHENTICATED, NOT_CREATED_UNAUTHENTICATED", "FORBIDDEN, NOT_CREATED_FORBIDDEN",
            "KEY_RETIRED, NOT_CREATED_EXPIRED", "CONFLICT, NOT_CREATED_CONFLICT"})
    void aRefusalCreatesNothingAndEndsTheCard(CreateStatus status, String outcome, CapturedOutput output) throws Exception {
        var card = card();
        FAKE.createStatus = status;
        var r = confirm(card);
        ok(r, "WRITE_RESULT");
        assertThat(outcome(r)).isEqualTo(outcome);
        assertThat(r.json().path("message").asText()).doesNotContainIgnoringCase("đã tạo đơn").containsIgnoringCase("chưa");
        assertThat(r.json().path("pendingWrite").isObject()).isFalse();
        assertThat(r.json().path("writeResult").has("paymentLink")).isFalse();
        assertThat(r.json().path("suggestedReads").toString().contains("MY_BOOKINGS")).isEqualTo(status == CreateStatus.CONFLICT);
        assertThat(outcome(confirm(card))).isEqualTo(outcome);
        assertThat(FAKE.posts).hasSize(1);
        assertNothingLeaked(card.id(), output);
    }

    /** B2 and B3: BUSY and UNKNOWN reissue the card; every POST of it carries the same key and content. */
    @ParameterizedTest @CsvSource({"BUSY, false", "UNKNOWN, false", "UNKNOWN, true"})
    void anUnfinishedConfirmationReissuesTheCardWithTheSameKey(CreateStatus status, boolean applied, CapturedOutput output) throws Exception {
        var card = card();
        FAKE.createStatus = status; FAKE.createAppliesDespiteFailure = applied;
        var r = confirm(card);
        assertThat(outcome(r)).isEqualTo(status.name());
        assertThat(r.json().path("bookings").size()).as("never guesses which booking it was").isZero();
        assertThat(r.json().path("writeResult").has("paymentLink")).isFalse();
        if (status == CreateStatus.UNKNOWN) {
            assertThat(r.json().path("message").asText()).startsWith("Mình chưa biết đơn đã được tạo hay chưa");
            assertThat(r.json().path("suggestedReads").toString()).contains("MY_BOOKINGS");
        } else assertThat(r.json().path("message").asText()).contains("chưa có đơn nào được tạo");
        var next = card(r);
        assertThat(next.confirmation()).isNotEqualTo(card.confirmation());
        assertThat(next.view().path("booking")).isEqualTo(card.view().path("booking"));
        assertNothingLeaked(card.id(), output);

        var replay = confirm(card);
        assertThat(outcome(replay)).isEqualTo(status.name());
        assertThat(FAKE.posts).as("a used ID never posts again").hasSize(1);

        FAKE.createStatus = CreateStatus.CREATED;
        var done = confirm(next);
        assertThat(outcome(done)).isEqualTo("CREATED");
        assertThat(FAKE.posts).hasSize(2);
        assertThat(new HashSet<>(FAKE.posts)).as("same key, same content").hasSize(1);
        assertThat(FAKE.rows).hasSize(1);
        assertNothingLeaked(card.id(), output);
    }

    /** Another contact after an unknown outcome is other content under the same key: refused, never a second booking. */
    @Test void anotherContactAfterAnUnknownOutcomeCannotCreateASecondBooking() throws Exception {
        var card = card();
        FAKE.createStatus = CreateStatus.UNKNOWN; FAKE.createAppliesDespiteFailure = true;
        var next = card(confirm(card));
        FAKE.createStatus = CreateStatus.CREATED;
        var r = confirm("A", next, b -> ((ObjectNode) b.get("contact")).put("phone", "0987654321"));
        assertThat(outcome(r)).isEqualTo("NOT_CREATED_CONFLICT");
        assertThat(FAKE.rows).hasSize(1);
    }

    /** These answers say nothing about the first POST: the outcome stays unknown, and the card and its key stay usable. */
    @ParameterizedTest @EnumSource(value = CreateStatus.class, names = {"BUSY", "UNAUTHENTICATED", "FORBIDDEN"})
    void afterAnUnknownOutcomeALaterAnswerNeverSaysNothingWasCreated(CreateStatus later) throws Exception {
        var card = card();
        FAKE.createStatus = CreateStatus.UNKNOWN; FAKE.createAppliesDespiteFailure = true;
        var second = card(confirm(card));
        FAKE.createStatus = later; FAKE.createAppliesDespiteFailure = false;
        for (int i = 0; i < 2; i++) {
            var r = confirm(second);
            assertThat(outcome(r)).isEqualTo("UNKNOWN");
            assertThat(r.json().path("message").asText()).startsWith("Mình chưa biết đơn đã được tạo hay chưa");
            second = card(r);
        }
        FAKE.createStatus = CreateStatus.CREATED;
        assertThat(outcome(confirm(second))).isEqualTo("CREATED");
        assertThat(FAKE.rows).hasSize(1);
        assertThat(Set.copyOf(FAKE.posts)).as("same key and content every time").hasSize(1);
    }

    static List<java.util.function.UnaryOperator<CreatedBooking>> mismatches() {
        return List.of(
                c -> with(c, c.booking().hotelId(), c.booking().checkIn(), c.booking().rooms(), "PENDING", new BigDecimal("1600000.01")),
                c -> with(c, H2, c.booking().checkIn(), c.booking().rooms(), "PENDING", c.booking().totalAmount()),
                c -> with(c, H, c.booking().checkIn().minusDays(1), c.booking().rooms(), "PENDING", c.booking().totalAmount()),
                c -> with(c, H, c.booking().checkIn(), 2, "PENDING", c.booking().totalAmount()),
                c -> with(c, H, c.booking().checkIn(), 1, "CANCELLED", c.booking().totalAmount()),
                c -> new CreatedBooking(c.booking(), c.roomTypeId(), c.unitPrice().add(BigDecimal.ONE), c.holdExpiresAt()),
                c -> new CreatedBooking(c.booking(), H2, c.unitPrice(), c.holdExpiresAt()));
    }
    private static CreatedBooking with(CreatedBooking c, String hotel, LocalDate in, int rooms, String status, BigDecimal total) {
        var b = c.booking();
        return new CreatedBooking(new Booking(b.bookingId(), hotel, b.hotelName(), b.roomName(), in, b.checkOut(), b.adults(), b.children(), rooms, status,
                total, null, null, false), c.roomTypeId(), c.unitPrice(), c.holdExpiresAt());
    }
    @ParameterizedTest @MethodSource("mismatches")
    void a201ThatIsNotTheBookingOnTheCardIsUnknown(java.util.function.UnaryOperator<CreatedBooking> changed) throws Exception {
        var card = card();
        FAKE.createdAs = changed;
        var r = confirm(card);
        assertThat(outcome(r)).isEqualTo("UNKNOWN");
        assertThat(r.json().path("message").asText()).doesNotContain("Đã tạo đơn");
        card(r);
    }

    // ------------------------------------------------------------------ B5
    @Test void oldForeignOrMismatchedConfirmationsNeverPost() throws Exception {
        var card = card();
        error(confirm("A", card, b -> b.put("expectedRevision", card.revision() - 1)), 409, "STALE_REVISION");
        error(confirm("A", card, b -> b.put("confirmationId", "cf_" + "Z".repeat(22))), 409, "CONFIRMATION_NOT_ADMITTED");
        error(confirm("A", card, b -> b.put("acceptedCancellationPolicyVersion", "STANDARD_24H_V1")), 409, "CONFIRMATION_NOT_ADMITTED");
        error(confirm("B", card, b -> { }), 404, "NOT_FOUND");
        String foreign = create("B");
        error(confirm("B", new Card(foreign, 0, card.view()), b -> { }), 409, "CONFIRMATION_NOT_ADMITTED");
        // A booking card is not a cancellation card.
        error(send("A", "/" + card.id() + "/confirmations", JSON.createObjectNode().put("expectedRevision", card.revision())
                .put("confirmationType", "CANCEL_BOOKING").put("confirmationId", card.confirmation())), 409, "CONFIRMATION_NOT_ADMITTED");
        CLOCK.advance(PersonalState.BOOKING_TTL);
        error(confirm(card), 409, "CONFIRMATION_NOT_ADMITTED");
        assertThat(FAKE.posts).isEmpty(); assertThat(FAKE.count("DELETE")).isZero();
    }

    @Test void aCancellationCardCannotCreateABooking() throws Exception {
        FAKE.put(USERS.get("A"), FakePersonalBookings.booking("0b0b0b0b-0000-4000-8000-000000000001", "K", "PENDING", BigDecimal.ZERO, false,
                LocalDate.of(2026, 12, 25)), FakePersonalBookings.preview("CANCELLABLE_NO_CHARGE", null));
        String id = create("A");
        var list = read("A", id, 0, "MY_BOOKINGS", null);
        var preview = read("A", id, rev(list), "CANCEL_PREVIEW", list.json().path("bookings").get(0).path("reference").asText());
        error(confirm(new Card(id, rev(preview), preview.json().path("pendingWrite"))), 409, "CONFIRMATION_NOT_ADMITTED");
        assertThat(FAKE.posts).isEmpty();
    }

    @Test void theConfirmationBodyIsStrictAndErrorsDoNotRepeatTheContact(CapturedOutput output) throws Exception {
        var card = card();
        for (String field : List.of("unitPrice", "bookingId", "idempotencyKey", "roomTypeId", "userId"))
            error(confirm("A", card, b -> b.put(field, "1")), 400, "UNKNOWN_FIELD");
        error(confirm("A", card, b -> ((ObjectNode) b.get("contact")).put("note", "x")), 400, "UNKNOWN_FIELD");
        error(confirm("A", card, b -> b.remove("contact")), 400, "VALIDATION_ERROR");
        error(confirm("A", card, b -> b.remove("acceptedCancellationPolicyVersion")), 400, "VALIDATION_ERROR");
        for (var bad : Map.of("name", List.of("", " ", "x".repeat(256)), "email", List.of("", "khong-phai-email", "a@" + "b".repeat(260)),
                "phone", List.of("", "123", "0912 345 678", "+8491234567890123")).entrySet())
            for (String value : bad.getValue())
                error(confirm("A", card, b -> ((ObjectNode) b.get("contact")).put(bad.getKey(), value)), 400, "VALIDATION_ERROR");
        error(confirm("A", card, b -> ((ObjectNode) b.get("contact")).put("phone", 912345678)), 400, "VALIDATION_ERROR");
        assertThat(FAKE.posts).isEmpty();
        assertNothingLeaked(card.id(), output);
    }

    // ------------------------------------------------------------------ B1
    @ParameterizedTest @ValueSource(strings = {"đặt phòng này", "đặt phòng này cho mình", "xác nhận đặt", "ok đặt đi", "đồng ý", "Xác nhận đặt phòng", "có"})
    void textNeverConfirmsACard(String text) throws Exception {
        var card = card();
        var r = message(card.id(), card.revision(), text);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(FAKE.posts).isEmpty();
        assertThat(r.json().path("writeResult").isObject()).isFalse();
        assertThat(MODEL_CALLS.get()).isZero();
        if (rev(r) != card.revision()) error(confirm("A", card, b -> b.put("expectedRevision", rev(r))), 409, "CONFIRMATION_NOT_ADMITTED");
        assertThat(FAKE.posts).isEmpty();
    }

    /** What the answer to "đồng ý, đặt đi" tells the guest to do: check the room again, then open a new card from it. */
    @Test void aCardCanBeOpenedAgainAfterATypedAgreement() throws Exception {
        var card = card();
        var typed = message(card.id(), card.revision(), "đồng ý, đặt đi");
        assertThat(typed.status()).as(typed.raw()).isEqualTo(200);
        error(confirm("A", card, b -> b.put("expectedRevision", rev(typed))), 409, "CONFIRMATION_NOT_ADMITTED");
        var available = read("A", card.id(), rev(typed), "AVAILABILITY", null);
        ok(available, "GROUNDED");
        var again = card(read("A", card.id(), rev(available), "BOOKING_PREVIEW", result(available, "AVAILABILITY").path("previewReference").asText()));
        assertThat(again.confirmation()).isNotEqualTo(card.confirmation());
        assertThat(FAKE.posts).isEmpty();
        assertThat(outcome(confirm(again))).isEqualTo("CREATED");
        assertThat(FAKE.posts).hasSize(1);
    }

    @Test void onlyTheConfirmationFlowCallsCreate() throws Exception {
        var main = Path.of("src/main/java/com/example/aiagent");
        try (var files = Files.walk(main)) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file), name = file.getFileName().toString();
                if (text.contains("bookings.create(")) assertThat(name).isEqualTo("PersonalBookingFlows.java");
                if (text.contains("new HttpPost(") && text.contains("/api/bookings")) assertThat(name).isEqualTo("GatewayPersonalBookings.java");
                if (text.contains(".confirmCreate(")) assertThat(name).isEqualTo("PublicAgentApplication.java");
                if (text.contains(".confirmCreateBooking(")) assertThat(name).isEqualTo("AgentApiController.java");
                String folder = main.relativize(file).getName(0).toString();
                if (folder.equals("nlu") || folder.equals("model"))
                    assertThat(text).as(file.toString()).doesNotContain("CREATE_BOOKING", "BOOKING_PREVIEW", "confirmCreate", "bookingPreview", "PersonalBooking");
            }
        }
    }
}
