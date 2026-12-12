package com.example.aiagent.api;

import com.example.aiagent.orchestration.ReadType;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Phase 7: strict parsing of the typed READ body and the FILTERS confirmation shape. */
class AgentApiReadRequestsTest {
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static void invalid(String body, String code) {
        assertThatThrownBy(() -> AgentApiRequests.read(b(body))).as(body).isInstanceOfSatisfying(AgentApiRequests.Invalid.class, i -> assertThat(i.code()).isEqualTo(code));
    }
    @Test void readBodyIsAClosedTypeAndAnOptionalReference() {
        var plain = AgentApiRequests.read(b("{\"expectedRevision\":3,\"readType\":\"REVIEWS\"}"));
        assertThat(plain.readType()).isEqualTo(ReadType.REVIEWS);
        assertThat(plain.reference()).isNull();
        String ref = "ref_" + "a".repeat(32);
        assertThat(AgentApiRequests.read(b("{\"expectedRevision\":0,\"readType\":\"ROOMS\",\"reference\":\"" + ref + "\"}")).reference()).isEqualTo(ref);
        invalid("{\"expectedRevision\":0,\"readType\":\"BOOK\"}", "VALIDATION_ERROR");
        invalid("{\"expectedRevision\":0,\"readType\":1}", "VALIDATION_ERROR");
        invalid("{\"expectedRevision\":-1,\"readType\":\"ROOMS\"}", "VALIDATION_ERROR");
        invalid("{\"readType\":\"ROOMS\"}", "VALIDATION_ERROR");
        invalid("{\"expectedRevision\":0,\"readType\":\"ROOMS\",\"reference\":null}", "VALIDATION_ERROR");
        invalid("{\"expectedRevision\":0,\"readType\":\"ROOMS\",\"hotelId\":\"x\"}", "UNKNOWN_FIELD");
        invalid("{\"expectedRevision\":0,\"readType\":\"ROOMS\",\"userId\":\"x\"}", "UNKNOWN_FIELD");
        invalid("[]", "MALFORMED_JSON");
        invalid("", "MALFORMED_JSON");
    }
    @Test void filtersConfirmationIsExactCodeLists() {
        var c = (AgentApiRequests.FiltersConfirmation) AgentApiRequests.confirmation(b(
                "{\"expectedRevision\":4,\"confirmationType\":\"FILTERS\",\"filters\":{\"accommodationTypes\":[\"APARTMENT\"],\"amenityCodes\":[]}}"));
        assertThat(c.accommodationTypes()).containsExactly("APARTMENT");
        assertThat(c.amenityCodes()).isEmpty();
        for (String bad : new String[]{
                "{\"expectedRevision\":4,\"confirmationType\":\"FILTERS\",\"filters\":{\"accommodationTypes\":[],\"amenityCodes\":[]}}",
                "{\"expectedRevision\":4,\"confirmationType\":\"FILTERS\",\"filters\":{\"accommodationTypes\":[\"căn hộ\"],\"amenityCodes\":[]}}",
                "{\"expectedRevision\":4,\"confirmationType\":\"FILTERS\",\"filters\":{\"accommodationTypes\":[\"A\",\"A\"],\"amenityCodes\":[]}}",
                "{\"expectedRevision\":4,\"confirmationType\":\"FILTERS\",\"filters\":{\"accommodationTypes\":[\"A\"]}}",
                "{\"expectedRevision\":4,\"confirmationType\":\"FILTERS\",\"filters\":{\"accommodationTypes\":[\"A\"],\"amenityCodes\":[],\"origin\":\"USER_CONFIRMED\"}}"})
            assertThatThrownBy(() -> AgentApiRequests.confirmation(b(bad))).as(bad).isInstanceOf(AgentApiRequests.Invalid.class);
    }
}
