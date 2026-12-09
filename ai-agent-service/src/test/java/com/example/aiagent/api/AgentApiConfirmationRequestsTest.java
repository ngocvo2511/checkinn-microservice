package com.example.aiagent.api;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.*;

/** Phase 4 /confirmations shapes: exact keys per confirmationType; OCCUPANCY contract unchanged. */
class AgentApiConfirmationRequestsTest {
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    @Test void parsesEachClosedShape() {
        assertThat(AgentApiRequests.confirmation(b("{\"expectedRevision\":3,\"confirmationType\":\"OCCUPANCY\",\"occupancy\":{\"adults\":2,\"children\":0,\"rooms\":1}}")))
                .isEqualTo(new AgentApiRequests.OccupancyConfirmation(3, 2, 0, 1));
        assertThat(AgentApiRequests.confirmation(b("{\"expectedRevision\":4,\"confirmationType\":\"STAY_DATES\",\"stay\":{\"checkIn\":\"2026-12-05\",\"checkOut\":\"2026-12-06\"}}")))
                .isEqualTo(new AgentApiRequests.StayDatesConfirmation(4, "2026-12-05", "2026-12-06"));
        assertThat(AgentApiRequests.confirmation(b("{\"expectedRevision\":5,\"confirmationType\":\"DESTINATION\",\"destination\":{\"cityName\":\"Sa Pa\"}}")))
                .isEqualTo(new AgentApiRequests.DestinationConfirmation(5, "Sa Pa"));
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "{\"expectedRevision\":1,\"confirmationType\":\"STAY_DATES\",\"stay\":{\"checkIn\":\"2026-12-05\"}}|VALIDATION_ERROR",
            "{\"expectedRevision\":1,\"confirmationType\":\"STAY_DATES\",\"stay\":{\"checkIn\":\"2026-12-05\",\"checkOut\":\"2026-02-30\"}}|VALIDATION_ERROR",
            "{\"expectedRevision\":1,\"confirmationType\":\"STAY_DATES\",\"stay\":{\"checkIn\":\"05/12/2026\",\"checkOut\":\"2026-12-06\"}}|VALIDATION_ERROR",
            "{\"expectedRevision\":1,\"confirmationType\":\"STAY_DATES\",\"stay\":{\"checkIn\":\"2026-12-05\",\"checkOut\":\"2026-12-06\",\"origin\":\"USER_CONFIRMED\"}}|UNKNOWN_FIELD",
            "{\"expectedRevision\":1,\"confirmationType\":\"STAY_DATES\",\"stay\":{\"checkIn\":\"2026-12-05\",\"checkOut\":\"2026-12-06\"},\"userId\":\"x\"}|UNKNOWN_FIELD",
            "{\"expectedRevision\":1,\"confirmationType\":\"DESTINATION\",\"destination\":{\"cityName\":\"\"}}|VALIDATION_ERROR",
            "{\"expectedRevision\":1,\"confirmationType\":\"DESTINATION\",\"destination\":{\"cityId\":\"x\"}}|UNKNOWN_FIELD",
            "{\"expectedRevision\":-1,\"confirmationType\":\"DESTINATION\",\"destination\":{\"cityName\":\"Huế\"}}|VALIDATION_ERROR",
            "{\"expectedRevision\":1,\"confirmationType\":\"OTHER\",\"occupancy\":{\"adults\":2,\"children\":0,\"rooms\":1}}|VALIDATION_ERROR",
            "{\"expectedRevision\":1,\"confirmationType\":\"DESTINATION\",\"confirmationType\":\"STAY_DATES\"}|MALFORMED_JSON"})
    void rejectsEverythingElse(String body, String code) {
        assertThatThrownBy(() -> AgentApiRequests.confirmation(b(body)))
                .isInstanceOfSatisfying(AgentApiRequests.Invalid.class, e -> assertThat(e.code()).isEqualTo(code));
    }
}
