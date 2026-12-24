package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningRejected.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlanRequestTest {

    private static final String START = "\"base\":{\"latitude\":11.94,\"longitude\":108.45},\"startDate\":\"2027-01-10\"";

    private static byte[] body(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void minimalRequestGetsTheDefaults() {
        var request = PlanRequest.parse(body("{" + START + ",\"endDate\":\"2027-01-12\"}"));

        assertThat(request.dayCount()).isEqualTo(3);
        assertThat(request.pace()).isEqualTo(Pace.BALANCED);
        assertThat(request.meals()).isTrue();
        assertThat(request.dayStart()).isEqualTo(480);
        assertThat(request.dayEnd()).isEqualTo(1260);
        assertThat(request.radiusKm()).isEqualTo(20);
    }

    @Test
    void jsonRoundTrips() {
        var request = PlanRequest.parse(body("{\"base\":{\"latitude\":11.94,\"longitude\":108.45,\"label\":\"Đà Lạt\"},\"startDate\":\"2027-01-10\","
                + "\"endDate\":\"2027-01-11\",\"firstDayStart\":\"10:30\",\"lastDayEnd\":\"12:00\",\"pace\":\"PACKED\",\"interests\":[\"NATURE\",\"BEACH\"],"
                + "\"mustVisitPlaceIds\":[\"11111111-1111-4111-8111-111111111111\"],\"meals\":false,\"radiusKm\":12.5}"));

        assertThat(PlanRequest.fromJson(request.toJson())).isEqualTo(request);
        assertThat(request.days()).extracting(PlanningProblem.Day::start).containsExactly(630, 480);
        assertThat(request.days()).extracting(PlanningProblem.Day::end).containsExactly(1260, 720);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "\"endDate\":\"2027-01-15\"|endDate",
            "\"endDate\":\"2027-01-09\"|endDate",
            "\"endDate\":\"2027-02-30\"|endDate",
            "\"endDate\":\"2027-01-10\",\"dayStart\":\"8:00\"|dayStart",
            "\"endDate\":\"2027-01-10\",\"dayEnd\":\"07:00\"|dayEnd",
            "\"endDate\":\"2027-01-10\",\"firstDayStart\":\"12:00\",\"lastDayEnd\":\"11:00\"|firstDayStart",
            "\"endDate\":\"2027-01-11\",\"lastDayEnd\":\"07:00\"|lastDayEnd",
            "\"endDate\":\"2027-01-10\",\"pace\":\"FAST\"|pace",
            "\"endDate\":\"2027-01-10\",\"interests\":[\"SHOPPING\"]|interests",
            "\"endDate\":\"2027-01-10\",\"radiusKm\":80|radiusKm",
            "\"endDate\":\"2027-01-10\",\"mustVisitPlaceIds\":[\"x\"]|mustVisitPlaceIds",
            "\"endDate\":\"2027-01-10\",\"mustVisitPlaceIds\":[\"11111111-1111-4111-8111-111111111111\"],\"excludedPlaceIds\":[\"11111111-1111-4111-8111-111111111111\"]|mustVisitPlaceIds",
            "\"endDate\":\"2027-01-10\",\"userId\":\"x\"|userId"
    })
    void invalidFieldsAreNamed(String rest, String field) {
        assertThatThrownBy(() -> PlanRequest.parse(body("{" + START + "," + rest + "}"))).isInstanceOfSatisfying(PlanningRejected.class, r -> {
            assertThat(r.code()).isEqualTo(Code.VALIDATION_ERROR);
            assertThat(r.fields()).containsOnlyKeys(field);
        });
    }

    @Test
    void elevenMustVisitPlacesAreTooMany() {
        var ids = new StringBuilder();
        for (int i = 0; i < 11; i++) ids.append(i == 0 ? "" : ",").append("\"").append(java.util.UUID.randomUUID()).append("\"");
        assertThatThrownBy(() -> PlanRequest.parse(body("{" + START + ",\"endDate\":\"2027-01-10\",\"mustVisitPlaceIds\":[" + ids + "]}")))
                .isInstanceOfSatisfying(PlanningRejected.class, r -> assertThat(r.fields()).containsOnlyKeys("mustVisitPlaceIds"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"{|MALFORMED_JSON", "[]|MALFORMED_JSON", "{} {}|MALFORMED_JSON", "{}|VALIDATION_ERROR"})
    void malformedBodies(String json, Code code) {
        assertThatThrownBy(() -> PlanRequest.parse(body(json))).isInstanceOfSatisfying(PlanningRejected.class, r -> assertThat(r.code()).isEqualTo(code));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "[]", "[{\"date\":\"2027-01-11\",\"stops\":[]}]",
            "[{\"date\":\"2027-01-10\",\"stops\":[{\"placeId\":\"x\",\"kind\":\"SIGHT\"}]}]",
            "[{\"date\":\"2027-01-10\",\"stops\":[{\"placeId\":\"11111111-1111-4111-8111-111111111111\",\"kind\":\"SIGHT\"},{\"placeId\":\"11111111-1111-4111-8111-111111111111\",\"kind\":\"SIGHT\"}]}]",
            "[{\"date\":\"2027-01-10\",\"stops\":[{\"placeId\":\"11111111-1111-4111-8111-111111111111\",\"kind\":\"SIGHT\",\"mealType\":\"LUNCH\"}]}]"
    })
    void invalidOrders(String days) {
        assertThatThrownBy(() -> PlanRequest.parseEvaluation(body("{" + START + ",\"endDate\":\"2027-01-10\",\"days\":" + days + "}")))
                .isInstanceOfSatisfying(PlanningRejected.class, r -> assertThat(r.fields()).containsOnlyKeys("days"));
    }
}
