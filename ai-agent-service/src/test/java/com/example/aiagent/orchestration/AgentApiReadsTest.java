package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Phase 7 typed READ command {@code POST /api/agent/conversations/{id}/reads} through the real Spring wiring and HTTP API
 * (Agent ON, FAKE planner that fails on any model call, loopback synthetic READ server; no Gateway, Redis or Gemini).
 * Covers each read type with and without a target, references (search card, room card, expired), revision/owner
 * rejections, strict body validation, and the cancellation-policy suggestion on a refused WRITE request.
 * Own Spring context (distinct property set): its conversations must not count against other API classes' owner caps.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s", "spring.application.name=ai-agent-service-reads-test"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
class AgentApiReadsTest {
    static final String BASE = "/api/agent/conversations";
    @Autowired MockMvc mvc;
    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void restore() { PublicAgentApiAcceptanceTest.restore(); }
    @BeforeEach void isolate() { PublicApiHarness.reset(); }

    record Reply(int status, JsonNode json) {}
    Reply call(RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8)));
    }
    static String bearer(String actor) { return "Bearer " + token("VALID", actor); }
    String create(String actor) throws Exception {
        var r = call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", bearer(actor)));
        assertThat(r.status()).isEqualTo(201);
        return r.json().path("conversationId").asText();
    }
    Reply message(String id, long revision, String text) throws Exception {
        return call(post(BASE + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer("A"))
                .content(JSON.createObjectNode().put("message", text).put("expectedRevision", revision).toString()));
    }
    Reply select(String id, long revision, String reference) throws Exception {
        return call(post(BASE + "/" + id + "/selections").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer("A"))
                .content(JSON.createObjectNode().put("expectedRevision", revision).put("reference", reference).toString()));
    }
    Reply read(String actor, String id, long revision, String type, String reference) throws Exception {
        var body = JSON.createObjectNode().put("expectedRevision", revision).put("readType", type);
        if (reference != null) body.put("reference", reference);
        return readRaw(actor, id, body.toString());
    }
    Reply readRaw(String actor, String id, String body) throws Exception {
        return call(post(BASE + "/" + id + "/reads").contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer(actor)).content(body));
    }
    static List<String> tools() { return DISPATCHES.stream().map(d -> d.path("tool").asText()).toList(); }
    static List<String> sources(Reply r) { var out = new ArrayList<String>(); r.json().path("results").forEach(c -> out.add(c.path("source").asText())); return out; }
    static String reference(Reply r, String source) {
        for (var card : r.json().path("results")) if (card.path("source").asText().equals(source) && card.path("reference").isTextual()) return card.path("reference").asText();
        throw new AssertionError("No " + source + " reference in " + r.json());
    }
    static long rev(Reply r) { return r.json().path("revision").asLong(); }
    static void ok(Reply r, String status) {
        assertThat(r.status()).as(r.json().toString()).isEqualTo(200);
        assertThat(r.json().path("status").asText()).as(r.json().toString()).isEqualTo(status);
    }
    static void error(Reply r, int status, String code) {
        assertThat(r.status()).as(r.json().toString()).isEqualTo(status);
        assertThat(r.json().path("code").asText()).isEqualTo(code);
    }
    /** Browse search, then select the first search card (A02); returns the selection reply. */
    Reply searchAndSelect(String id) throws Exception {
        var search = message(id, 0, "Tìm khách sạn ở Đà Lạt");
        ok(search, "GROUNDED");
        var selected = select(id, rev(search), reference(search, "SEARCH_RESULT"));
        assertThat(selected.json().path("selection").path("type").asText()).as(selected.json().toString()).isEqualTo("HOTEL");
        return selected;
    }

    @Test void cancellationPolicyNeedsNoTargetAndIsLabelledGeneral() throws Exception {
        String id = create("A");
        var r = read("A", id, 0, "CANCELLATION_POLICY", null);
        ok(r, "GROUNDED");
        assertThat(sources(r)).containsExactly("GENERAL_POLICY");
        assertThat(r.json().path("results").get(0).path("type").asText()).isEqualTo("CANCELLATION_POLICY");
        assertThat(r.json().path("results").get(0).path("policyScope").asText()).isEqualTo("GENERAL_ONLY");
        assertThat(r.json().path("disclosures").toString()).contains("GENERAL_POLICY_ONLY").contains("READ_ONLY_NO_BOOKING_OR_HOLD");
        assertThat(tools()).containsExactly("A10");
        assertThat(rev(r)).isEqualTo(1);
        assertThat(r.json().path("ingressGeneration").isIntegralNumber()).isTrue();
        assertThat(MODEL_CALLS.get()).isZero();
    }

    @Test void targetedReadsWithoutATargetAskToSelectAndDispatchNothing() throws Exception {
        String id = create("A"); long revision = 0;
        for (String type : List.of("HOTEL_DETAIL", "ROOMS", "ROOM_DETAIL", "REVIEWS", "AVAILABILITY")) {
            var r = read("A", id, revision, type, null);
            ok(r, "SELECTION_REQUIRED");
            assertThat(r.json().path("requiredActions").toString()).contains("SELECT_FROM_RESULTS");
            assertThat(r.json().path("results").size()).isZero();
            revision = rev(r);
        }
        assertThat(DISPATCHES).isEmpty();
        assertThat(MODEL_CALLS.get()).isZero();
    }

    @Test void selectedHotelReadsRoomsReviewsAndDetailButNotARoomQuestion() throws Exception {
        String id = create("A");
        var selected = searchAndSelect(id);
        DISPATCHES.clear();
        var rooms = read("A", id, rev(selected), "ROOMS", null);
        ok(rooms, "GROUNDED");
        assertThat(sources(rooms)).containsOnly("ROOM_LIST");
        assertThat(tools()).containsExactly("A03");
        assertThat(rooms.json().path("selection").path("type").asText()).as("selection kept").isEqualTo("HOTEL");
        DISPATCHES.clear();
        var reviews = read("A", id, rev(rooms), "REVIEWS", null);
        ok(reviews, "GROUNDED");
        assertThat(sources(reviews)).containsOnly("REVIEW_SUMMARY");
        assertThat(tools()).containsExactly("A09");
        DISPATCHES.clear();
        var detail = read("A", id, rev(reviews), "HOTEL_DETAIL", null);
        ok(detail, "GROUNDED");
        assertThat(sources(detail)).containsOnly("HOTEL_DETAIL");
        assertThat(tools()).containsExactly("A02");
        DISPATCHES.clear();
        var room = read("A", id, rev(detail), "ROOM_DETAIL", null);
        ok(room, "SELECTION_REQUIRED");
        assertThat(DISPATCHES).isEmpty();
        assertThat(MODEL_CALLS.get()).isZero();
    }

    @Test void searchCardReferenceTargetsItsHotelAndDetailSelectsIt() throws Exception {
        String id = create("A");
        var search = message(id, 0, "Tìm khách sạn ở Đà Lạt");
        String card = reference(search, "SEARCH_RESULT");
        DISPATCHES.clear();
        var rooms = read("A", id, rev(search), "ROOMS", card);
        ok(rooms, "GROUNDED");
        assertThat(tools()).containsExactly("A03");
        // A search card names a hotel, never a room type.
        var room = read("A", id, rev(rooms), "ROOM_DETAIL", card);
        ok(room, "SELECTION_REQUIRED");
        DISPATCHES.clear();
        var detail = read("A", id, rev(room), "HOTEL_DETAIL", card);
        ok(detail, "GROUNDED");
        assertThat(tools()).containsExactly("A02");
        assertThat(detail.json().path("selection").path("type").asText()).isEqualTo("HOTEL");
    }

    @Test void roomCardReferenceReadsTheRoomAndAvailabilityStillNeedsDatesAndRooms() throws Exception {
        String id = create("A");
        var selected = searchAndSelect(id);
        var rooms = read("A", id, rev(selected), "ROOMS", null);
        String roomCard = reference(rooms, "ROOM_LIST");
        DISPATCHES.clear();
        var room = read("A", id, rev(rooms), "ROOM_DETAIL", roomCard);
        ok(room, "GROUNDED");
        assertThat(sources(room)).containsOnly("ROOM_DETAIL");
        assertThat(tools()).containsExactly("A04");
        assertThat(room.json().path("selection").path("type").asText()).as("room selected").isEqualTo("ROOM");
        DISPATCHES.clear();
        var availability = read("A", id, rev(room), "AVAILABILITY", null);
        assertThat(availability.status()).isEqualTo(200);
        assertThat(availability.json().path("status").asText()).isNotEqualTo("GROUNDED");
        assertThat(availability.json().path("requiredActions").toString()).contains("PROVIDE_DATES");
        assertThat(tools()).doesNotContain("A05");
    }

    @Test void availabilityWithConfirmedStayChecksTheSelectedRoom() throws Exception {
        String id = create("A");
        var search = message(id, 0, "Tìm khách sạn ở Đà Lạt từ 20/12/2026 đến 22/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.");
        ok(search, "GROUNDED");
        var selected = select(id, rev(search), reference(search, "SEARCH_RESULT"));
        var rooms = read("A", id, rev(selected), "ROOMS", null);
        var room = read("A", id, rev(rooms), "ROOM_DETAIL", reference(rooms, "ROOM_LIST"));
        ok(room, "GROUNDED");
        DISPATCHES.clear();
        var availability = read("A", id, rev(room), "AVAILABILITY", null);
        ok(availability, "GROUNDED");
        assertThat(sources(availability)).contains("AVAILABILITY_CHECK");
        assertThat(tools()).contains("A05");
    }

    @Test void expiredOrUnknownReferenceIsNotAdmittedLikeSelections() throws Exception {
        String id = create("A");
        var search = message(id, 0, "Tìm khách sạn ở Đà Lạt");
        String card = reference(search, "SEARCH_RESULT");
        error(read("A", id, rev(search), "ROOMS", "ref_" + "A".repeat(32)), 409, "SELECTION_NOT_ADMITTED");
        CLOCK.advance(Duration.ofSeconds(301));
        DISPATCHES.clear();
        error(read("A", id, rev(search), "ROOMS", card), 409, "SELECTION_NOT_ADMITTED");
        assertThat(DISPATCHES).isEmpty();
    }

    @Test void staleRevisionForeignOwnerAndInvalidBodiesAreRejected() throws Exception {
        String id = create("A");
        var first = read("A", id, 0, "CANCELLATION_POLICY", null);
        error(read("A", id, 0, "CANCELLATION_POLICY", null), 409, "STALE_REVISION");
        error(read("B", id, rev(first), "CANCELLATION_POLICY", null), 404, "NOT_FOUND");
        error(readRaw("A", id, "{\"expectedRevision\":1,\"readType\":\"BOOK_ROOM\"}"), 400, "VALIDATION_ERROR");
        error(readRaw("A", id, "{\"expectedRevision\":1,\"readType\":\"rooms\"}"), 400, "VALIDATION_ERROR");
        error(readRaw("A", id, "{\"expectedRevision\":1}"), 400, "VALIDATION_ERROR");
        error(readRaw("A", id, "{\"expectedRevision\":1,\"readType\":\"ROOMS\",\"hotelId\":\"" + H + "\"}"), 400, "UNKNOWN_FIELD");
        error(readRaw("A", id, "{\"expectedRevision\":1,\"readType\":\"ROOMS\",\"reference\":\"" + H + "\"}"), 400, "VALIDATION_ERROR");
        error(readRaw("A", id, "{\"expectedRevision\":1,\"readType\":\"ROOMS\",\"readType\":\"REVIEWS\"}"), 400, "MALFORMED_JSON");
        error(read("A", id, rev(first), "CANCELLATION_POLICY", "ref_" + "A".repeat(32)), 400, "INVALID_REQUEST");
        var unauthenticated = call(post(BASE + "/" + id + "/reads").contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedRevision\":1,\"readType\":\"CANCELLATION_POLICY\"}"));
        assertThat(unauthenticated.status()).isEqualTo(401);
    }

    @Test void refusedCancellationQuestionKeepsItsAnswerAndSuggestsTheGeneralPolicy() throws Exception {
        String id = create("A");
        var refused = message(id, 0, "Chính sách hủy phòng thế nào?");
        ok(refused, "UNSUPPORTED");
        assertThat(refused.json().path("message").asText()).as("refusal text unchanged").startsWith("Mình chỉ hỗ trợ tìm kiếm và xem thông tin khách sạn");
        assertThat(refused.json().path("suggestedReads").toString()).isEqualTo("[\"CANCELLATION_POLICY\",\"MY_BOOKINGS\"]");
        assertThat(DISPATCHES).as("A10 is never dispatched in the refused turn").isEmpty();
        var policy = read("A", id, rev(refused), "CANCELLATION_POLICY", null);
        ok(policy, "GROUNDED");
        assertThat(sources(policy)).containsExactly("GENERAL_POLICY");
        assertThat(policy.json().path("suggestedReads").size()).isZero();
        var booking = message(id, rev(policy), "Đặt phòng khách sạn này giúp tôi");
        ok(booking, "UNSUPPORTED");
        assertThat(booking.json().path("suggestedReads").toString()).isEqualTo("[\"CANCELLATION_POLICY\",\"MY_BOOKINGS\"]");
        var search = message(id, rev(booking), "Tìm khách sạn ở Đà Lạt");
        ok(search, "GROUNDED");
        assertThat(search.json().path("suggestedReads").size()).isZero();
        assertThat(MODEL_CALLS.get()).isZero();
    }
}
